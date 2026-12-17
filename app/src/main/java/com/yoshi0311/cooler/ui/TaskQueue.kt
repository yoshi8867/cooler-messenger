package com.yoshi0311.cooler.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.yoshi0311.cooler.data.net.AgentLink
import com.yoshi0311.cooler.data.net.Connection
import dagger.hilt.android.qualifiers.ApplicationContext
import com.yoshi0311.cooler.data.net.MessageSync
import com.yoshi0311.cooler.data.net.Notifier
import com.yoshi0311.cooler.data.net.RequestError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
    private val link: AgentLink,
    @ApplicationContext private val ctx: Context,
) {
    sealed class Task
    /** 쓰기 화면의 글 하나. id 는 PC 가 같은 발송을 두 번 하지 않게 하는 표 */
    class Send(val draft: Draft, val fields: Map<String, Any?>, val id: String) : Task()
    /** 받은 쪽지들을 쿨메신저에서 읽음으로(상대에게 수신 확인이 간다) */
    class Read(val keys: List<Long>) : Task()

    /** 지금 하는 일. total 이 0 이면 셀 것이 없는 일(발송). pct 면 done/total 을 % 로 보인다(파일 올리기 — KB 단위) */
    data class Running(val label: String, val done: Int = 0, val total: Int = 0, val stoppable: Boolean = false, val pct: Boolean = false)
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
        val label = when (t.draft.mode) { Draft.REPLY -> "회신 보내는 중"; Draft.FORWARD -> "전달하는 중"; else -> "메시지 보내는 중" }
        try {
            var fields = t.fields
            var wait = 30_000L
            val files = t.draft.files
            if (files.isNotEmpty()) {
                fields = fields + ("att" to attach(files))
                // PC 가 파일을 붙이고 쿨메신저가 올리는 동안 — 크기만큼 더 기다린다(PC 의 한도 SEND_FILE_WAIT 300초 + 붙이는 시간)
                wait = (60_000L + files.sumOf { it.size.coerceAtLeast(0) } / (1024 * 1024) * 8_000L).coerceAtMost(420_000L)
            }
            _running.value = Running(label + if (files.isEmpty()) "" else " · 첨부 ${files.size}개")
            conn.request(t.draft.mode, fields, t.id, wait)
            notices.say(if (t.draft.mode == Draft.FORWARD) "전달했습니다" else "보냈습니다")
            files.forEach { if (it is Att.Phone) releaseUri(it.uri) }
            runCatching { sync.refreshSent() }
        } catch (e: RequestError) {
            _failed.value = Failed(t.draft, if (e.fromPc) null else t.id, e.message ?: "보내지 못했습니다")
        }
    }

    /**
     * 붙일 파일을 PC 에 맡기고 첨부 표를 받는다. 폰 파일은 지금(보내기를 누른 뒤) 읽어 올리므로 그때의 내용이 간다.
     * 에이전트 속봉투로 하므로 에이전트 연동·잠금 풀림이 있어야 한다
     */
    private suspend fun attach(files: List<Att>): String {
        if (!link.paired.value) throw RequestError("파일을 붙이려면 에이전트 연동이 있어야 합니다", fromPc = true)
        // 보내기를 누르며 방금 잠금을 풀었으면 풀림이 닿기까지 잠깐 기다린다
        if (link.locked.value) withTimeoutOrNull(3_000) { link.locked.first { !it } }
        if (link.locked.value) throw RequestError("에이전트 잠금이 걸려 파일을 올리지 못했습니다 — 다시 쓰기에서 보내기를 눌러 잠금을 풀어 주세요", fromPc = true)
        val rows = ArrayList<Map<String, String>>()
        for ((i, a) in files.withIndex()) when (a) {
            is Att.Pc -> rows += mapOf("dir" to a.dir, "name" to a.name)
            is Att.Phone -> {
                val head = "파일 올리는 중 ${i + 1}/${files.size}"
                _running.value = Running(head)
                val path = try {
                    link.uploadFile(Uri.parse(a.uri)) { _, got, size ->
                        _running.value = Running(head, (got / 1024).toInt(), (size / 1024).toInt().coerceAtLeast(1), pct = true)
                    }
                } catch (e: RequestError) {
                    throw RequestError("${a.name}: ${e.message}", fromPc = true)
                }
                rows += mapOf("up" to path)
            }
        }
        _running.value = Running("첨부 확인 중")
        return link.attach(rows)
    }

    /** 보낸 뒤에는 폰 파일을 읽을 권한을 놓는다(앱이 쥘 수 있는 수에 한도가 있다) */
    private fun releaseUri(uri: String) {
        runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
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
