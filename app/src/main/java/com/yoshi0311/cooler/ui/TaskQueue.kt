package com.yoshi0311.cooler.ui

import com.yoshi0311.cooler.data.net.Connection
import com.yoshi0311.cooler.data.net.MessageSync
import com.yoshi0311.cooler.data.net.Notifier
import com.yoshi0311.cooler.data.net.RequestError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * PC 에 맡기는 오래 걸리는 일(발송·회신·전달, 수신 처리)을 넣은 차례대로 하나씩 하는 대기열.
 * 화면과 떨어져 돌아서, 맡겨 두고 다른 화면으로 가도 이어진다. 하는 동안은 뼈대가 떠 있는 표시([TaskFloat])로 보여 준다.
 * ponytail: 앱 프로세스가 죽으면 남은 일은 사라진다(이미 PC 에 간 발송은 PC 가 끝낸다)
 */
@Singleton
class TaskQueue @Inject constructor(
    private val conn: Connection,
    private val sync: MessageSync,
    private val notices: Notices,
    private val notifier: Notifier,
) {
    sealed class Task
    /** 쓰기 화면의 글 하나. id 는 PC 가 같은 발송을 두 번 하지 않게 하는 표 */
    class Send(val draft: Draft, val fields: Map<String, Any?>, val id: String) : Task()
    /** 받은 쪽지들을 쿨메신저에서 읽음으로(상대에게 수신 확인이 간다) */
    class Read(val keys: List<Long>) : Task()

    /** 지금 하는 일. total 이 0 이면 셀 것이 없는 일(발송) */
    data class Running(val label: String, val done: Int = 0, val total: Int = 0, val stoppable: Boolean = false)
    /** 보내지 못한 글 — 「다시 쓰기」로 되살린다. id 가 있으면 같은 표로 다시 보낸다(답을 못 들었을 뿐 PC 는 보냈을 수 있다) */
    data class Failed(val draft: Draft, val id: String?, val why: String)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ch = Channel<Task>(Channel.UNLIMITED)

    private val _running = MutableStateFlow<Running?>(null)
    val running: StateFlow<Running?> = _running
    private val _waiting = MutableStateFlow(0)
    /** 뒤에 기다리는 일 수 */
    val waiting: StateFlow<Int> = _waiting
    private val _failed = MutableStateFlow<Failed?>(null)
    val failed: StateFlow<Failed?> = _failed

    @Volatile private var stop = false

    /** 하는 일이나 기다리는 일이 있는가 — 있으면 앱을 닫아도 연결을 끊지 않는다 */
    val busy get() = _running.value != null || _waiting.value > 0

    init {
        scope.launch {
            for (t in ch) {
                _waiting.update { it - 1 }
                stop = false
                when (t) {
                    is Send -> send(t)
                    is Read -> read(t)
                }
                _running.value = null
                // 앱을 닫은 사이 끝났고 연결 유지도 꺼 두었으면, 붙들고 있던 연결을 이제 놓는다
                if (!busy && !notifier.appVisible && !notifier.keepAlive.value) conn.disconnect()
            }
        }
    }

    fun add(t: Task) {
        _waiting.update { it + 1 }
        ch.trySend(t)
    }

    /** 수신 처리를 지금 하는 데까지만 하고 멈춘다 */
    fun stopCurrent() { stop = true }

    fun clearFailed() { _failed.value = null }

    private suspend fun send(t: Send) {
        _running.value = Running(when (t.draft.mode) { Draft.REPLY -> "회신 보내는 중"; Draft.FORWARD -> "전달하는 중"; else -> "메시지 보내는 중" })
        try {
            conn.request(t.draft.mode, t.fields, t.id)
            notices.say(if (t.draft.mode == Draft.FORWARD) "전달했습니다" else "보냈습니다")
            runCatching { sync.refreshSent() }
        } catch (e: RequestError) {
            _failed.value = Failed(t.draft, if (e.fromPc) null else t.id, e.message ?: "보내지 못했습니다")
        }
    }

    private suspend fun read(t: Read) {
        val total = t.keys.size
        var ok = 0
        var skipped = 0
        var why: String? = null
        for ((i, k) in t.keys.withIndex()) {
            if (stop) { why = "멈췄습니다"; break }
            _running.value = Running("수신 처리", i, total, stoppable = true)
            try {
                conn.request("read", mapOf("key" to k))
                sync.pcReadDone(k)
                ok++
            } catch (e: RequestError) {
                val m = e.message.orEmpty()
                when {
                    !e.fromPc -> { why = m.ifEmpty { "PC와 연결이 끊겼습니다" }; break }
                    "모르는 요청" in m -> { why = "PC의 꿀메신저PC가 수신 처리를 모릅니다 — 꿀메신저PC를 새 판으로 바꿔 주세요"; break }
                    else -> skipped++        // 그 쪽지만 못 했다(관리함에서 못 찾음 등) — 다음 것은 한다
                }
            }
        }
        notices.say(buildString {
            append("수신 처리 ${ok}건")
            if (skipped > 0) append(" · 못 한 것 ${skipped}건")
            if (why != null) append(" · ").append(why)
        })
    }
}
