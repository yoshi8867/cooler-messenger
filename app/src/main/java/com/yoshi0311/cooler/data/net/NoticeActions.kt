package com.yoshi0311.cooler.data.net

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.yoshi0311.cooler.data.MessageDao
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 알림에 달린 단추 가운데 앱을 열지 않고 끝나는 것들: 메시지 「읽음」, 에이전트 승인 「허용」·「거부」.
 * (메시지 「회신」은 쓰기 화면을 여는 것이라 [com.yoshi0311.cooler.ui.MainActivity] 가 받는다.)
 */
class NoticeActions : BroadcastReceiver() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun dao(): MessageDao
        fun notifier(): Notifier
        fun agent(): AgentLink
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        val deps = EntryPointAccessors.fromApplication(ctx.applicationContext, Deps::class.java)
        when (intent.action) {
            READ -> {
                val key = intent.getLongExtra(KEY, -1L).takeIf { it >= 0 } ?: return
                deps.notifier().dismiss(key)
                val pending = goAsync()                 // 디비에 적을 때까지 프로세스를 붙든다
                CoroutineScope(Dispatchers.IO).launch {
                    try { deps.dao().markRead(MessageSync.RECV, key) } finally { pending.finish() }
                }
            }
            ANSWER -> {
                val sid = intent.getStringExtra(SID) ?: return
                val ask = intent.getStringExtra(ASK) ?: return
                deps.agent().answerFromNotice(sid, ask, intent.getBooleanExtra(ALLOW, false))
            }
        }
    }

    companion object {
        const val READ = "com.yoshi0311.cooler.notice.READ"
        const val ANSWER = "com.yoshi0311.cooler.notice.ANSWER"
        const val KEY = "key"
        const val SID = "sid"
        const val ASK = "ask"
        const val ALLOW = "allow"
    }
}
