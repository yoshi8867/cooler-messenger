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
    /** 알림에 제목을 보일까(끄면 보낸사람만) */
    val showTitle: StateFlow<Boolean> = _showTitle

    /** 앱 화면이 떠 있다 — 이때는 알림을 띄우지 않는다(목록이 바로 바뀐다) */
    @Volatile var appVisible = false

    init {
        nm.createNotificationChannel(NotificationChannel(CH_MSG, "새 메시지", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_LINK, "연결 유지", NotificationManager.IMPORTANCE_MIN))
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            sync.arrived.collect { if (_keepAlive.value && !appVisible) post(it) }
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
            .setSmallIcon(R.drawable.ic_mail)
            .setContentTitle("쿨러메신저 — " + when (state) {
                ConnState.Ready -> "PC 연결됨"
                ConnState.NoPc -> "PC 꺼짐"
                ConnState.Unpaired -> "짝짓기 안 됨"
                else -> "연결 중…"
            })
            .setContentIntent(open(null))
            .setOngoing(true).setSilent(true).build()

    private fun open(key: Long?): PendingIntent {
        val intent = Intent(ctx, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (key != null) intent.setAction("open:$key").putExtra(EXTRA_KEY, key)
        return PendingIntent.getActivity(ctx, (key ?: 0L).toInt(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** 알림 권한이 없으면 조용히 아무 일도 없다 */
    private fun post(list: List<MessageEntity>) {
        if (list.size > MANY) {      // 오래 끊겼다 붙으면 한꺼번에 온다 — 하나로 묶는다
            notify(SUMMARY_ID, "새 메시지 ${list.size}통", list.takeLast(3).reversed().joinToString(", ") { nameOf(it.sender) } + " 외", null)
        } else list.forEach { m ->
            notify(m.key.toInt(), nameOf(m.sender).ifEmpty { "새 메시지" }, if (_showTitle.value) m.title.ifBlank { "(제목 없음)" } else "새 메시지가 왔습니다", m.key)
        }
    }

    private fun notify(id: Int, title: String, text: String, key: Long?) {
        val n = NotificationCompat.Builder(ctx, CH_MSG)
            .setSmallIcon(R.drawable.ic_mail).setContentTitle(title).setContentText(text)
            .setContentIntent(open(key)).setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        runCatching { nm.notify(id, n) }
    }

    companion object {
        const val EXTRA_KEY = "open_key"
        const val LINK_ID = -1
        private const val SUMMARY_ID = -2
        private const val MANY = 3
        private const val CH_MSG = "msg"
        private const val CH_LINK = "link"
        private const val KEEP = "keep_alive"
        private const val SHOW = "notify_title"
    }
}
