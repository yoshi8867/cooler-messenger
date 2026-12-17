package com.yoshi0311.cooler.data.net

import com.yoshi0311.cooler.data.MessageDao
import com.yoshi0311.cooler.data.PairSettings
import com.yoshi0311.cooler.data.Wire
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.yoshi0311.cooler.data.MessageEntity
import com.yoshi0311.cooler.data.MessageRow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** PC 의 쪽지를 폰(Room)에 받아 둔다 */
@Singleton
class MessageSync @Inject constructor(private val conn: Connection, private val dao: MessageDao, private val pair: PairSettings) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()

    /** 보낸 메시지함을 이번 연동에서 한 번 받아 왔는가 — 연동을 바꾸거나 모두 지우면 다시 받는다(화면 쪽이 적는다) */
    var sentLoaded = false

    private val _ended = MutableStateFlow(emptySet<String>())
    /** 더 불러올 옛 쪽지가 없는 함 */
    val ended: StateFlow<Set<String>> = _ended

    private val _arrived = MutableSharedFlow<List<MessageEntity>>(extraBufferCapacity = 16)
    /** 방금 새로 들어온 받은 쪽지(밀려온 것, 또는 끊겼다 붙어 한꺼번에 받은 것). 첫 동기화는 내지 않는다 */
    val arrived: SharedFlow<List<MessageEntity>> = _arrived

    private val _pcRead = MutableSharedFlow<List<Long>>(extraBufferCapacity = 16)
    /** PC 쿨메신저에서 읽어서 폰에서도 방금 읽음으로 바꾼 받은 쪽지 번호들 */
    val pcRead: SharedFlow<List<Long>> = _pcRead

    private val _pcUnread = MutableStateFlow(emptyList<Long>())
    /** PC 쿨메신저에서 아직 안 읽은 받은 쪽지 번호(최신부터, 많아야 500) — 상대에게 수신 확인이 아직 안 간 것. 폰에서 읽었어도 들어 있다 */
    val pcUnreadKeys: StateFlow<List<Long>> = _pcUnread

    init {
        scope.launch {
            conn.state.collect { if (it == ConnState.Ready) runCatching { hello() } }
        }
        scope.launch {
            conn.pushes.collect { f ->
                if (f.optString("t") == "unread") {
                    runCatching { mutex.withLock { pcUnread(f) } }
                    return@collect
                }
                val m = f.optJSONObject("m")?.let { messageOf(it, RECV, unread = true) } ?: return@collect
                // PC 가 바로 앞에 민 쪽지 번호(prev)를 함께 준다. 내가 그것을 못 받았으면 사이가 빈 것 —
                // 이 쪽지만 넣으면 빈 곳이 영영 가려지므로, 넣지 않고 가진 데서부터 통째로 다시 받는다
                val have = runCatching { dao.maxKey(RECV) }.getOrNull() ?: 0L
                if (have > 0 && f.optLong("prev", 0L) > have) {
                    runCatching { hello() }
                    return@collect
                }
                if (runCatching { dao.upsert(listOf(m)) }.getOrDefault(0) > 0) _arrived.tryEmit(listOf(m))
            }
        }
    }

    init {
        // 밀어 준 쪽지가 길에서 사라져도 오래 모르고 있지 않게, 붙어 있는 동안 가끔 빠진 것이 없는지 묻는다
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(RECHECK_MS)
                if (conn.state.value == ConnState.Ready) runCatching { hello() }
            }
        }
    }

    /** 못 받은 받은 쪽지를 채운다. 아무것도 없는 첫 동기화(최근 200통)는 읽은 것으로 넣는다 */
    suspend fun hello() = mutex.withLock {
        // 다른 PC 와 연동했으면(열쇠가 바뀌었으면) 옛 PC 의 메시지는 버린다 — 번호 체계가 달라 섞이면 안 된다
        val room = pair.key()?.let { Wire.roomOf(it) }
        val moved = room != null && room != pair.dbRoom
        if (moved) {
            wipe()
            pair.dbRoom = room
        }
        val since = dao.maxKey(RECV) ?: 0L
        val frames = conn.request("hello", mapOf("since" to since))
        val list = messagesOf(frames, RECV, unread = since > 0)
        if (dao.upsert(list) > 0 && since > 0) _arrived.tryEmit(list.filter { it.key > since })
        frames.lastOrNull()?.optJSONObject("unread")?.let { pcUnread(it) }     // 옛 PC 는 주지 않는다
        // 한 번만: PC 가 글에 `(이모티콘)` 을 적어 주기 전에 받은 것들 — 최근 것을 다시 받아 내용만 고친다(읽음·별표는 그대로).
        // 그림뿐이라 "빈 쪽지"로 건너뛰었던 것은 이때 안 읽은 것으로 들어온다(알림은 울리지 않는다)
        if (pair.textVer < TEXT_VER) {
            if (since > 0) {
                dao.upsert(messagesOf(conn.request("hello", mapOf("since" to 0)), RECV, unread = true))
                runCatching { dao.upsert(messagesOf(conn.request("history", mapOf("box" to SENT, "before" to 0, "n" to PAGE)), SENT, unread = false)) }
            }
            pair.textVer = TEXT_VER
        }
        if (moved) runCatching {
            dao.upsert(messagesOf(conn.request("history", mapOf("box" to SENT, "before" to 0, "n" to PAGE)), SENT, unread = false))
        }
    }

    /**
     * PC 쿨메신저의 안 읽은 목록(`keys`, `from`)을 받았다 → 폰에서 안 읽은 것 가운데 거기 없는 것은 PC 에서 읽은 것이다:
     * 폰에서도 읽음으로 하고 [pcRead] 로 알려 알림을 치운다. 거꾸로(폰에서 읽은 것을 안 읽음으로)는 하지 않는다.
     * 부를 때 [mutex] 를 쥐고 있어야 한다(hello 와 섞이지 않게)
     */
    private suspend fun pcUnread(o: JSONObject) {
        val arr = o.optJSONArray("keys") ?: return
        val still = HashSet<Long>(arr.length()).apply { for (i in 0 until arr.length()) add(arr.optLong(i)) }
        _pcUnread.value = (0 until arr.length()).map { arr.optLong(it) }
        val read = dao.unreadKeys(o.optLong("from", 0L)).filter { it !in still }
        if (read.isEmpty()) return
        read.chunked(500).forEach { dao.markReadAll(it) }
        _pcRead.tryEmit(read)
    }

    /** 방금 PC 에서 수신 처리한 쪽지 — PC 의 다음 안 읽은 목록을 기다리지 않고 바로 빼고, 폰에서도 읽음으로 한다 */
    suspend fun pcReadDone(key: Long) {
        _pcUnread.update { it - key }
        runCatching { dao.markRead(RECV, key) }
        _pcRead.tryEmit(listOf(key))            // 알림이 떠 있으면 치운다
    }

    /** keys 가운데 폰에서도 아직 안 읽은 것의 수 */
    suspend fun phoneUnreadAmong(keys: List<Long>): Int {
        if (keys.isEmpty()) return 0
        val set = keys.toHashSet()
        return dao.unreadKeys(keys.min()).count { it in set }
    }

    /** keys 의 받은 쪽지 줄(폰에 있는 것만). 많아야 500개라 한 번에 묻는다 */
    suspend fun recvRows(keys: List<Long>): List<MessageRow> =
        if (keys.isEmpty()) emptyList() else keys.chunked(900).flatMap { dao.recvRows(it) }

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

    /**
     * 뜻으로 찾기 — PC 가 쪽지 벡터로 찾아 가까운 쪽지 번호(가까운 것부터)와 아직 못 읽어 둔 통 수를 준다.
     * 찾은 쪽지들도 함께 오므로 폰에 없던 옛 쪽지도 넣어 둔다(있던 것은 내용만 고친다 — 읽음·별표·지움은 그대로). 실패는 [RequestError]
     */
    suspend fun meaning(box: String, q: String): Pair<List<Long>, Int> {
        val frames = conn.request("rag", mapOf("box" to box, "q" to q.trim(), "n" to MEANING_TOP))
        mutex.withLock { dao.upsert(messagesOf(frames, box, unread = false)) }
        val last = frames.lastOrNull() ?: return emptyList<Long>() to 0
        val arr = last.optJSONArray("keys")
        val keys = (0 until (arr?.length() ?: 0)).map { arr!!.optLong(it) }
        return keys to last.optInt("left")
    }

    /** 보낸 쪽지 최신 50통 */
    suspend fun refreshSent() = mutex.withLock {
        dao.upsert(messagesOf(conn.request("history", mapOf("box" to SENT, "before" to 0, "n" to PAGE)), SENT, unread = false))
    }

    suspend fun clearAll() = mutex.withLock { wipe() }

    /** 받은·보낸 메시지를 모두 지운다 */
    private suspend fun wipe() {
        dao.clear()
        _ended.value = emptySet()
        _pcUnread.value = emptyList()
    }

    companion object {
        const val RECV = "recv"
        const val SENT = "sent"
        const val PAGE = 50
        /** 뜻으로 찾기에서 받는 쪽지 수 */
        const val MEANING_TOP = 20
        /** 메시지 글의 꼴 번호. 2 = 이모티콘이 든 쪽지는 글 끝에 `(이모티콘)` 이 붙는다(그림은 서식 보기에서) */
        const val TEXT_VER = 2
        const val RECHECK_MS = 5 * 60_000L
    }
}
