package com.yoshi0311.cooler.data.net

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 앱을 닫아도 중계 서버와의 연결을 붙들고 있는 포그라운드 서비스. 새 쪽지는 [MessageSync] 가 받아 [Notifier] 가 알린다.
 * ponytail: 폰을 껐다 켜면 앱을 한 번 열어야 다시 돈다(BOOT_COMPLETED 수신기 없음). 필요해지면 넣는다
 */
@AndroidEntryPoint
class KeepAliveService : Service() {
    @Inject lateinit var conn: Connection
    @Inject lateinit var notifier: Notifier
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        runCatching { ServiceCompat.startForeground(this, Notifier.LINK_ID, notifier.linkNotification(conn.state.value), type) }
            .onFailure { stopSelf(); return }
        conn.connect()
        val nm = getSystemService(NotificationManager::class.java)
        scope.launch { conn.state.collect { runCatching { nm.notify(Notifier.LINK_ID, notifier.linkNotification(it)) } } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        scope.cancel()
        if (!notifier.appVisible) conn.disconnect()
        super.onDestroy()
    }
}
