package com.yoshi0311.cooler.data.net

import com.yoshi0311.cooler.data.MessageDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** PC 의 쪽지를 폰(Room)에 받아 둔다 */
@Singleton
class MessageSync @Inject constructor(private val conn: Connection, private val dao: MessageDao) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()

    private val _ended = MutableStateFlow(emptySet<String>())
    /** 더 불러올 옛 쪽지가 없는 함 */
    val ended: StateFlow<Set<String>> = _ended

    init {
        scope.launch {
            conn.state.collect { if (it == ConnState.Ready) runCatching { hello() } }
        }
        scope.launch {
            conn.pushes.collect { f ->
                val m = f.optJSONObject("m")?.let { messageOf(it, RECV, unread = true) } ?: return@collect
                runCatching { dao.upsert(listOf(m)) }
            }
        }
    }

    /** 못 받은 받은 쪽지를 채운다. 아무것도 없는 첫 동기화(최근 200통)는 읽은 것으로 넣는다 */
    suspend fun hello() = mutex.withLock {
        val since = dao.maxKey(RECV) ?: 0L
        val frames = conn.request("hello", mapOf("since" to since))
        dao.upsert(messagesOf(frames, RECV, unread = since > 0))
    }

    /** 가진 것보다 옛 쪽지를 더 받는다. 받은 함이 비어 있으면 hello 로 대신한다 */
    suspend fun loadOlder(box: String) {
        val before = dao.minKey(box)
        if (before == null) {
            if (box == RECV) hello() else refreshSent()
            return
        }
        mutex.withLock {
            val list = messagesOf(conn.request("history", mapOf("box" to box, "before" to before, "n" to PAGE)), box, unread = false)
            dao.upsert(list)
            if (list.isEmpty()) _ended.update { it + box }
        }
    }

    /** 보낸 쪽지 최신 50통 */
    suspend fun refreshSent() = mutex.withLock {
        dao.upsert(messagesOf(conn.request("history", mapOf("box" to SENT, "before" to 0, "n" to PAGE)), SENT, unread = false))
    }

    suspend fun clearAll() = mutex.withLock {
        dao.clear()
        _ended.value = emptySet()
    }

    companion object {
        const val RECV = "recv"
        const val SENT = "sent"
        const val PAGE = 50
    }
}
