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
import com.yoshi0311.cooler.data.MessageEntity
import com.yoshi0311.cooler.data.nameOf
import com.yoshi0311.cooler.ui.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** 새 메시지 알림과 그 설정. 알림을 켜면 [KeepAliveService] 가 앱을 닫아도 연결을 붙들고 있는다 */
@Singleton
class Notifier @Inject constructor(@ApplicationContext private val ctx: Context, sync: MessageSync) {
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

    init {
        nm.createNotificationChannel(NotificationChannel(CH_MSG, "새 메시지", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_LINK, "연결 유지", NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel(CH_AGENT, "에이전트", NotificationManager.IMPORTANCE_HIGH))
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            sync.arrived.collect { if (_keepAlive.value) post(it) }
        }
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
        NotificationCompat.Builder(ctx, CH_LINK)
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

    /** 에이전트 알림(승인 요청·일 마침). 내용은 속봉투 안이라 잠금 전에는 모른다 — 늘 같은 자리 하나만 쓴다 */
    fun agentNotice(title: String, text: String) {
        val intent = Intent(ctx, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .setAction("open:agent").putExtra(EXTRA_AGENT, true)
        val n = NotificationCompat.Builder(ctx, CH_AGENT)
            .setSmallIcon(R.drawable.ic_notify).setContentTitle(title).setContentText(text)
            .setContentIntent(PendingIntent.getActivity(ctx, AGENT_ID, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true).setCategory(NotificationCompat.CATEGORY_REMINDER).build()
        runCatching { nm.notify(AGENT_ID, n) }
    }

    fun dismissAgent() { runCatching { nm.cancel(AGENT_ID) } }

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
            notify(SUMMARY_ID, "새 메시지 ${list.size}통", list.takeLast(3).reversed().joinToString(", ") { nameOf(it.sender) } + " 외", null, null)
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

    private fun notify(id: Int, title: String, text: String, big: String?, key: Long?, sub: String? = null) {
        val n = NotificationCompat.Builder(ctx, CH_MSG)
            .setSmallIcon(R.drawable.ic_notify).setContentTitle(title).setContentText(text)
            .setContentIntent(open(key)).setAutoCancel(true).setSubText(sub)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .apply { if (!big.isNullOrEmpty()) setStyle(NotificationCompat.BigTextStyle().bigText(big)) }
            .build()
        runCatching { nm.notify(id, n) }
    }

    companion object {
        const val EXTRA_KEY = "open_key"
        const val EXTRA_AGENT = "open_agent"
        private const val AGENT_ID = -3
        private const val CH_AGENT = "agent"
        const val LINK_ID = -1
        private const val SUMMARY_ID = -2
        private const val MANY = 3
        private const val BODY_MAX = 1500      // 펼친 알림에 다 나오지도 않는다 — 넉넉히 자른다
        private const val CH_MSG = "msg"
        const val CH_LINK = "link"
        private const val KEEP = "keep_alive"
        private const val SHOW = "notify_title"
    }
}
