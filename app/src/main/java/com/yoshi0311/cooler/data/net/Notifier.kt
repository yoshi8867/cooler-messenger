package com.yoshi0311.cooler.data.net

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.yoshi0311.cooler.R
import com.yoshi0311.cooler.data.MessageDao
import com.yoshi0311.cooler.data.MessageEntity
import com.yoshi0311.cooler.data.nameOf
import com.yoshi0311.cooler.ui.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** 새 메시지 알림과 그 설정. 알림을 켜면 [KeepAliveService] 가 앱을 닫아도 연결을 붙들고 있는다 */
@Singleton
class Notifier @Inject constructor(@ApplicationContext private val ctx: Context, sync: MessageSync, dao: MessageDao) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val nm = ctx.getSystemService(NotificationManager::class.java)

    private val _keepAlive = MutableStateFlow(p.getBoolean(KEEP, false))
    /** 새 메시지 알림(연결 유지)을 켰는가 */
    val keepAlive: StateFlow<Boolean> = _keepAlive

    private val _showTitle = MutableStateFlow(p.getBoolean(SHOW, true))
    /** 알림에 제목·본문을 보일까(끄면 보낸사람만) */
    val showTitle: StateFlow<Boolean> = _showTitle

    /** 앱 화면이 떠 있다. 알림은 이때도 띄운다(보고 있어도 새 메시지가 온 줄 알게) */
    @Volatile var appVisible = false

    /**
     * 연결 유지 알림의 채널. 그 알림은 아이콘 뱃지에 세지 않는다 — 채널의 뱃지 설정은 만든 뒤 못 바꾸므로 뱃지를 끈 새 채널([CH_LINK])을 쓴다.
     * 다만 옛 채널의 알림을 사용자가 꺼 두었으면(설정의 「상주 표시 숨기기」) 그 선택을 지켜 옛 채널을 그대로 쓴다(꺼진 알림은 뱃지에도 없다).
     * 처음 한 번 정해서 적어 둔다
     */
    val linkChannel: String = p.getString(LINK_CH, null) ?: pickLinkChannel().also { p.edit().putString(LINK_CH, it).apply() }

    private fun pickLinkChannel(): String {
        val info = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
        if (info != null && info.firstInstallTime != info.lastUpdateTime) {     // 덮어 깐 것 — 옛 채널을 쓰던 폰일 수 있다
            // 같은 이름으로 만들면 있던 채널은 그대로이고, 지워졌던 채널은 옛 설정대로 되살아난다
            nm.createNotificationChannel(NotificationChannel(OLD_CH_LINK, "연결 유지", NotificationManager.IMPORTANCE_MIN))
            if (nm.getNotificationChannel(OLD_CH_LINK)?.importance == NotificationManager.IMPORTANCE_NONE) return OLD_CH_LINK
        }
        return CH_LINK
    }

    init {
        nm.createNotificationChannel(NotificationChannel(CH_MSG, "새 메시지", NotificationManager.IMPORTANCE_HIGH))
        if (linkChannel == CH_LINK) nm.createNotificationChannel(NotificationChannel(CH_LINK, "연결 유지", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        // 안 쓰는 쪽은 지운다. 그 채널로 포그라운드 서비스가 떠 있으면 못 지운다(예외) — 다음에 켤 때 지운다
        runCatching { nm.deleteNotificationChannel(if (linkChannel == CH_LINK) OLD_CH_LINK else CH_LINK) }
        nm.createNotificationChannel(NotificationChannel(CH_AGENT, "에이전트", NotificationManager.IMPORTANCE_HIGH))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            sync.arrived.collect { if (_keepAlive.value) post(it) }
        }
        scope.launch {      // PC 쿨메신저에서 읽은 쪽지 — 이미 띄운 알림을 치운다
            sync.pcRead.collect { keys -> keys.forEach { dismiss(it) } }
        }
        scope.launch {      // 안 읽은 메시지 수 → 앱 아이콘 뱃지. 다 읽었으면 「새 메시지 N통」 묶음 알림도 치운다
            dao.unreadCount().distinctUntilChanged().collect { n ->
                if (n == 0) runCatching { nm.cancel(SUMMARY_ID) }
                badge(n)
            }
        }
    }

    /**
     * 앱 아이콘 뱃지 숫자. 안드로이드 런처는 뱃지를 알림에서 센다(쪽지 알림 하나가 1, 묶음 알림은 그 통 수) — 읽으면 알림을 치워 줄어든다.
     * 삼성 런처 등에는 숫자를 직접 알리는 길(BADGE_COUNT_UPDATE)이 있어 알림이 없어도(꺼 두었거나 밀어 지웠어도) 안 읽은 수가 뜬다.
     * 받는 앱을 지정하지 않은 방송은 매니페스트 수신기에 닿지 않으므로(안드로이드 8부터) 그 방송을 받는 앱을 찾아 하나하나 지정해 보낸다 —
     * 수신기는 폰마다 런처(com.sec.android.app.launcher)에도, 뱃지 제공 앱(com.sec.android.provider.badge)에도 있다
     */
    private fun badge(n: Int) {
        val launcher = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.component?.className ?: return
        fun intent() = Intent(BADGE_ACTION)
            .putExtra("badge_count", n)
            .putExtra("badge_count_package_name", ctx.packageName)
            .putExtra("badge_count_class_name", launcher)
        val found = runCatching { ctx.packageManager.queryBroadcastReceivers(intent(), 0).map { it.activityInfo.packageName } }.getOrDefault(emptyList())
        val pkgs = (found + if (android.os.Build.MANUFACTURER.equals("samsung", ignoreCase = true)) BADGE_PKGS else emptyList()).distinct()
        pkgs.forEach { pkg -> runCatching { ctx.sendBroadcast(intent().setPackage(pkg)) } }
    }

    fun setKeepAlive(on: Boolean) {
        _keepAlive.value = on
        p.edit().putBoolean(KEEP, on).apply()
        if (on) startIfWanted() else ctx.stopService(Intent(ctx, KeepAliveService::class.java))
    }

    fun setShowTitle(on: Boolean) {
        _showTitle.value = on
        p.edit().putBoolean(SHOW, on).apply()
    }

    /** 알림이 켜져 있으면 연결 유지 서비스를 띄운다. 앱이 화면에 있을 때만 부른다(백그라운드에서는 못 띄운다) */
    fun startIfWanted() {
        if (_keepAlive.value) runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, KeepAliveService::class.java)) }
    }

    /** 연결 유지 서비스가 늘 달고 있는 조용한 알림 */
    fun linkNotification(state: ConnState): Notification =
        NotificationCompat.Builder(ctx, linkChannel)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("꿀메신저 — " + when (state) {
                ConnState.Ready -> "PC 연결됨"
                ConnState.NoPc -> "PC 꺼짐"
                ConnState.Unpaired -> "연동 안 됨"
                else -> "연결 중…"
            })
            .setContentIntent(open(null))
            .setOngoing(true).setSilent(true).build()

    private fun open(key: Long?): PendingIntent {
        val intent = Intent(ctx, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (key != null) intent.setAction("open:$key").putExtra(EXTRA_KEY, key)
        return PendingIntent.getActivity(ctx, (key ?: 0L).toInt(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** 에이전트 화면을 연다. sid 를 알면 그 세션으로(""이면 잠금을 푼 뒤 들어오는 「일 마침」의 세션으로 — [AgentLink.jumpOnDone]) */
    private fun openAgent(sid: String): PendingIntent {
        val intent = Intent(ctx, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .setAction("open:agent:$sid").putExtra(EXTRA_AGENT, true).putExtra(EXTRA_AGENT_SID, sid)
        return PendingIntent.getActivity(ctx, AGENT_ID, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun agentBuilder(title: String, text: String, sid: String = "") = NotificationCompat.Builder(ctx, CH_AGENT)
        .setSmallIcon(R.drawable.ic_notify).setContentTitle(title).setContentText(text)
        .setContentIntent(openAgent(sid)).setAutoCancel(true).setCategory(NotificationCompat.CATEGORY_REMINDER)

    /**
     * 「일을 마쳤습니다」 알림 — 잠금이 풀려 있어 내용을 읽을 수 있을 때. 세션 이름과 에이전트의 마지막 답 앞부분을 보이고, 누르면 그 세션으로 간다.
     * 잠금 화면에는(내용을 가리게 해 두었으면) 내용 없는 알림이 보인다
     */
    fun agentDone(sid: String, name: String, last: String) {
        val text = plainReply(last)
        val n = agentBuilder("일을 마쳤습니다" + if (name.isNotBlank()) " · ${name.trim()}" else "", text.replace(Regex("\\s+"), " ").ifEmpty { "꿀메신저에서 결과를 보세요" }, sid)
            .apply { if (text.isNotEmpty()) setStyle(NotificationCompat.BigTextStyle().bigText(text.take(BODY_MAX))) }
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(agentBuilder("에이전트가 일을 마쳤습니다", "꿀메신저에서 결과를 보세요").build())
            .build()
        doneShown = true
        runCatching { nm.notify(AGENT_ID, n) }
    }

    /** 에이전트 자리에 떠 있는 것이 「일을 마쳤습니다」 알림인가 — 그 세션의 끝을 앱에서 보면 치운다 */
    @Volatile var doneShown = false
        private set

    /** 에이전트 알림(승인 요청·일 마침). 내용은 속봉투 안이라 잠금 전에는 모른다 — 늘 같은 자리 하나만 쓴다 */
    fun agentNotice(title: String, text: String, done: Boolean = false) {
        doneShown = done
        runCatching { nm.notify(AGENT_ID, agentBuilder(title, text).build()) }
    }

    /** 「일을 마쳤습니다」 알림만 치운다(그새 승인 요청으로 바뀌었으면 둔다) */
    fun dismissDone() { if (doneShown) dismissAgent() }

    /**
     * 승인 요청 알림 — 잠금이 풀려 있어 내용을 읽을 수 있을 때. 무엇을 하려는지(도구·명령)를 보이고 「허용」·「거부」 단추를 단다.
     * 「허용」은 폰 화면 잠금을 풀어야 눌린다. 잠금 화면에는(내용을 가리게 해 두었으면) 내용 없는 알림이 보인다. 기다림 한도가 지나면 저절로 사라진다
     */
    fun agentAsk(sid: String, ask: String, tool: String, brief: String, until: Long) {
        fun answer(allow: Boolean) = PendingIntent.getBroadcast(
            ctx, if (allow) 1 else 2,
            Intent(ctx, NoticeActions::class.java).setAction(NoticeActions.ANSWER)
                .putExtra(NoticeActions.SID, sid).putExtra(NoticeActions.ASK, ask).putExtra(NoticeActions.ALLOW, allow),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = agentBuilder("권한 요청 · $tool", brief.replace(Regex("\\s+"), " "), sid)
            .setStyle(NotificationCompat.BigTextStyle().bigText(brief.take(BODY_MAX)))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(agentBuilder("에이전트가 권한을 요청합니다","꿀메신저를 열어 허용·거부를 골라 주세요").build())
            .setTimeoutAfter((until - System.currentTimeMillis()).coerceAtLeast(1000))
            .addAction(NotificationCompat.Action.Builder(0, "허용", answer(true)).setAuthenticationRequired(true).build())
            .addAction(NotificationCompat.Action.Builder(0, "거부", answer(false)).build())
            .build()
        doneShown = false
        runCatching { nm.notify(AGENT_ID, n) }
    }

    fun dismissAgent() { doneShown = false; runCatching { nm.cancel(AGENT_ID) } }

    /** 그 메시지를 앱에서 읽었다 → 알림 서랍에 남은 그 알림을 치운다 */
    fun dismiss(key: Long) { runCatching { nm.cancel(key.toInt()) } }

    /** PC 가 받은 때(`2026/12/10 08:22:29 …`)보다 한참 뒤에 폰에 왔으면 「N분 늦게 받음」 — 늦는 까닭이 전달인지 알림인지 가리려고 */
    private fun late(at: String): String? {
        val t = runCatching { java.time.LocalDateTime.parse(at.take(19), java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss")) }.getOrNull() ?: return null
        val sec = java.time.Duration.between(t, java.time.LocalDateTime.now()).seconds
        return if (sec in 90..86_400) (if (sec < 3600) "${sec / 60}분" else "${sec / 3600}시간") + " 늦게 받음" else null
    }

    /** 알림 권한이 없으면 조용히 아무 일도 없다 */
    private fun post(list: List<MessageEntity>) {
        if (list.size > MANY) {      // 오래 끊겼다 붙으면 한꺼번에 온다 — 하나로 묶는다
            notify(SUMMARY_ID, "새 메시지 ${list.size}통", list.takeLast(3).reversed().joinToString(", ") { nameOf(it.sender) } + " 외", null, null, count = list.size)
        } else list.forEach { m ->
            // 굵은 줄은 「보낸사람 · 제목」, 그 아래는 본문 — 접히면 첫 줄만, 펼치면 여러 줄
            val who = nameOf(m.sender).ifEmpty { "새 메시지" }
            if (!_showTitle.value) notify(m.key.toInt(), who, "새 메시지가 왔습니다", null, m.key, late(m.at))
            else {
                val body = m.text.trim().take(BODY_MAX)
                notify(m.key.toInt(), listOf(who, m.title.trim()).filter { it.isNotEmpty() }.joinToString(" · "), body.replace(Regex("\\s+"), " "), body, m.key, late(m.at))
            }
        }
    }

    /** count: 이 알림이 몇 통인가(런처 뱃지에 더해지는 수) */
    private fun notify(id: Int, title: String, text: String, big: String?, key: Long?, sub: String? = null, count: Int = 1) {
        val n = NotificationCompat.Builder(ctx, CH_MSG)
            .setSmallIcon(R.drawable.ic_notify).setContentTitle(title).setContentText(text).setNumber(count)
            .setContentIntent(open(key)).setAutoCancel(true).setSubText(sub)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .apply { if (!big.isNullOrEmpty()) setStyle(NotificationCompat.BigTextStyle().bigText(big)) }
            .apply {
                // 쪽지 하나짜리 알림에만: 「회신」은 그 쪽지의 회신 쓰기 화면을 열고, 「읽음」은 앱을 열지 않고 폰에서 읽은 것으로 한다
                if (key != null) {
                    val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    val reply = Intent(ctx, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .setAction("reply:$key").putExtra(EXTRA_REPLY, key)
                    val read = Intent(ctx, NoticeActions::class.java).setAction(NoticeActions.READ).putExtra(NoticeActions.KEY, key)
                    addAction(0, "회신", PendingIntent.getActivity(ctx, key.toInt(), reply, flags))
                    addAction(0, "읽음", PendingIntent.getBroadcast(ctx, key.toInt(), read, flags))
                }
            }
            .build()
        runCatching { nm.notify(id, n) }
    }

    companion object {
        const val EXTRA_KEY = "open_key"
        const val EXTRA_AGENT = "open_agent"
        const val EXTRA_AGENT_SID = "open_agent_sid"
        const val EXTRA_REPLY = "reply_key"
        private const val AGENT_ID = -3
        private const val CH_AGENT = "agent"
        const val LINK_ID = -1
        private const val SUMMARY_ID = -2
        private const val MANY = 3
        private const val BODY_MAX = 1500      // 펼친 알림에 다 나오지도 않는다 — 넉넉히 자른다
        private const val CH_MSG = "msg"
        private const val CH_LINK = "link_nobadge"
        private const val LINK_CH = "link_channel"
        private const val OLD_CH_LINK = "link"
        private const val BADGE_ACTION = "android.intent.action.BADGE_COUNT_UPDATE"
        private val BADGE_PKGS = listOf("com.sec.android.app.launcher", "com.sec.android.provider.badge")   // 삼성: 뱃지 숫자를 받는 앱들
        private const val KEEP = "keep_alive"
        private const val SHOW = "notify_title"
    }
}

/** 에이전트 답(마크다운)을 알림에 넣을 맨글로: 굵게·코드 표시·머리 기호·표 줄 긋기를 걷어 낸다 */
internal fun plainReply(s: String): String = s.lines()
    .filterNot { it.trim().matches(Regex("""\|?[\s:|-]*-{3,}[\s:|-]*\|?""")) }       // 표의 |---|---| 줄
    .joinToString("\n") { it.replace(Regex("""^\s{0,3}(#{1,6}|>)\s*"""), "").replace(Regex("""^\s*[-*]\s+"""), "· ") }
    .replace("**", "").replace("`", "")
    .replace(Regex("""\n{3,}"""), "\n\n")
    .trim()
