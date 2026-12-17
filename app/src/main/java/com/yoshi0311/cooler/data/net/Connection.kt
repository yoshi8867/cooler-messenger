package com.yoshi0311.cooler.data.net

import com.yoshi0311.cooler.data.PairSettings
import com.yoshi0311.cooler.data.Wire
import com.yoshi0311.cooler.data.wsUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

enum class ConnState {
    /** 연동 안 됨 */
    Unpaired,
    /** 중계 서버에 붙는 중 */
    Connecting,
    /** 서버에는 붙었는데 PC 가 없음 */
    NoPc,
    /** PC 와 이어짐 */
    Ready,
    /** 끊김 — 다시 시도 중 */
    Retrying,
}

/** 요청 실패. message 는 사용자에게 그대로 보여 줄 수 있는 한국어 문장(PC 가 준 `why` 포함) */
class RequestError(why: String, /** PC 가 거절한 것(`err` 답). false 면 끊김·무응답이라 PC 가 했는지 모른다 */ val fromPc: Boolean = false) : Exception(why)

/**
 * 중계 서버와의 웹소켓 한 줄. docs/protocol.md 대로 봉투를 싸고 푼다.
 * 화면이 보이는 동안만 붙어 있는다(MainActivity 의 onStart/onStop 이 connect/disconnect 를 부른다).
 * 열쇠와 쪽지 내용은 어디에도 찍지 않는다.
 */
@Singleton
class Connection @Inject constructor(private val pair: PairSettings) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = OkHttpClient.Builder().pingInterval(25, TimeUnit.SECONDS).build()

    private val _state = MutableStateFlow(idle())
    val state: StateFlow<ConnState> = _state

    private val _pushes = MutableSharedFlow<JSONObject>(extraBufferCapacity = 64)
    /** PC 가 요청 없이 보낸 `msg` 프레임(새 쪽지) */
    val pushes: SharedFlow<JSONObject> = _pushes

    private val _agPushes = MutableSharedFlow<JSONObject>(extraBufferCapacity = 512)
    /** PC 가 요청 없이 보낸 `ag` 프레임(에이전트 속봉투 — [AgentLink] 가 푼다) */
    val agPushes: SharedFlow<JSONObject> = _agPushes

    private val _neisPushes = MutableSharedFlow<JSONObject>(extraBufferCapacity = 16)
    /** PC 가 요청 없이 보낸 `certpw_ask`(인증서 암호 물음)·`srv`(나이스 복무 받기 결과) — [NeisSrv] 가 받는다 */
    val neisPushes: SharedFlow<JSONObject> = _neisPushes

    private val pending = ConcurrentHashMap<String, Channel<JSONObject>>()
    private val lock = Any()
    private var wanted = false
    private var socket: WebSocket? = null
    private var key: ByteArray? = null
    private var retry: Job? = null
    private var delaySec = FIRST_DELAY

    private fun idle() = if (pair.url.value == null) ConnState.Unpaired else ConnState.Connecting

    /** 붙는다(이미 붙어 있으면 그대로) */
    fun connect() = synchronized(lock) {
        wanted = true
        if (socket == null) { delaySec = FIRST_DELAY; openLocked(ConnState.Connecting) }
    }

    /** 끊고, 다시 붙지 않는다 */
    fun disconnect() = synchronized(lock) {
        wanted = false
        closeLocked()
        _state.value = idle()
    }

    /** 연동 정보가 바뀌었을 때: 끊고 새 정보로 다시 붙는다 */
    fun reconnect() = synchronized(lock) {
        closeLocked()
        delaySec = FIRST_DELAY
        if (wanted) openLocked(ConnState.Connecting) else _state.value = idle()
    }

    private fun openLocked(showAs: ConnState) {
        closeLocked()
        val url = pair.url.value
        val k = pair.key()
        if (url == null || k == null) { _state.value = ConnState.Unpaired; return }
        key = k
        _state.value = showAs
        val req = try {
            Request.Builder().url(wsUrl(url, Wire.roomOf(k), pair.deviceId)).build()
        } catch (e: IllegalArgumentException) {      // 주소가 틀림 — 다시 해도 같으므로 시도하지 않는다
            _state.value = ConnState.Retrying
            return
        }
        socket = client.newWebSocket(req, Listener())
    }

    private fun closeLocked() {
        retry?.cancel()
        retry = null
        socket?.close(1000, null)
        socket = null
        failPending()
    }

    private fun failPending() {
        val waiting = pending.values.toList()
        pending.clear()
        waiting.forEach { it.close(RequestError("연결이 끊겼습니다.")) }
    }

    private fun lost(ws: WebSocket) = synchronized(lock) {
        if (ws !== socket) return@synchronized      // 이미 버린 연결
        socket = null
        failPending()
        if (!wanted) return@synchronized
        _state.value = ConnState.Retrying
        val wait = delaySec
        delaySec = (delaySec * 2).coerceAtMost(MAX_DELAY)
        retry = scope.launch {
            delay(wait * 1000)
            synchronized(lock) { if (wanted && socket == null) openLocked(ConnState.Retrying) }
        }
    }

    private inner class Listener : WebSocketListener() {
        private fun current(ws: WebSocket) = synchronized(lock) { ws === socket }

        override fun onOpen(webSocket: WebSocket, response: Response) = synchronized(lock) {
            if (webSocket === socket) { delaySec = FIRST_DELAY; _state.value = ConnState.NoPc }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (current(webSocket)) handle(text)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket)

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket)
    }

    private fun handle(text: String) {
        if (text.startsWith("{\"sys\"")) {            // 중계 서버가 하는 말 — 암호문이 아니다
            val sys = runCatching { JSONObject(text).getJSONObject("sys") }.getOrNull() ?: return
            if (sys.has("pc")) {
                val up = sys.optBoolean("pc")
                _state.value = if (up) ConnState.Ready else ConnState.NoPc
                if (!up) failPending()                // PC 가 나갔다 — 답은 오지 않는다. 30초 기다리게 두지 않는다
            }
            return
        }
        val k = key ?: return
        val obj = runCatching { JSONObject(Wire.open(k, "pc", text)) }.getOrNull() ?: return   // 못 푸는 것은 버린다
        if (!obj.isNull("re")) {
            pending[obj.optString("re")]?.trySend(obj)
        } else if (obj.optString("t") == "msg" || obj.optString("t") == "unread") {   // 새 쪽지, 쿨메신저의 안 읽은 목록
            _pushes.tryEmit(obj)
        } else if (obj.optString("t") == "ag") {
            _agPushes.tryEmit(obj)
        } else if (obj.optString("t") == "certpw_ask" || obj.optString("t") == "srv") {   // 자동 받기 결과도 srv 로 온다
            _neisPushes.tryEmit(obj)
        }
    }

    /**
     * PC 에 요청하고 답을 모아 돌려준다. `msgs` 답은 `more=false` 까지 여러 프레임, 그 밖은 한 프레임.
     * 실패(`err` 답, 끊김, 30초 동안 답 없음)는 [RequestError].
     * 같은 id 로 다시 부르면 PC 는 다시 실행하지 않고 전의 답을 준다(발송이 두 번 나가지 않게).
     * wait 는 답 한 프레임을 기다리는 한도(밀리초) — 파일을 붙인 발송처럼 PC 가 오래 걸리는 것만 늘린다.
     */
    suspend fun request(t: String, fields: Map<String, Any?> = emptyMap(), id: String = UUID.randomUUID().toString(), wait: Long = TIMEOUT_MS): List<JSONObject> {
        val ch = Channel<JSONObject>(Channel.UNLIMITED)
        val frame = synchronized(lock) {
            val ws = socket
            val k = key
            if (ws == null || k == null || _state.value != ConnState.Ready) throw RequestError("PC와 연결되어 있지 않습니다.")
            val obj = JSONObject().put("t", t).put("id", id).put("ts", System.currentTimeMillis())
            fields.forEach { (name, value) -> obj.put(name, value ?: JSONObject.NULL) }
            obj.put("zip", 1)       // 압축 봉투를 알아듣는다 — PC 는 그 뒤로 큰 것을 줄여 보낸다([Wire.open])
            pending[id] = ch
            ws to Wire.seal(k, "phone", obj.toString())
        }
        try {
            if (!frame.first.send(frame.second)) throw RequestError("요청을 보내지 못했습니다.")
            val out = ArrayList<JSONObject>()
            while (true) {
                val f = withTimeout(wait) { ch.receive() }
                val kind = f.optString("t")
                if (kind == "err") throw RequestError(f.optString("why").ifEmpty { "PC가 요청을 거절했습니다." }, fromPc = true)
                out += f
                if (kind != "msgs" || !f.optBoolean("more", false)) break
            }
            return out
        } catch (e: TimeoutCancellationException) {
            throw RequestError("PC가 답하지 않습니다.")
        } finally {
            pending.remove(id)
        }
    }

    private companion object {
        const val FIRST_DELAY = 2L
        const val MAX_DELAY = 60L
        const val TIMEOUT_MS = 30_000L
    }
}
