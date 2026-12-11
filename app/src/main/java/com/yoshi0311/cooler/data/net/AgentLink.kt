package com.yoshi0311.cooler.data.net

import android.os.SystemClock
import com.yoshi0311.cooler.data.AgentKey
import com.yoshi0311.cooler.data.AgentKeyGone
import com.yoshi0311.cooler.data.AgentLocked
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** PC 에이전트 세션 하나(docs/protocol.md 의 ag_sessions 한 줄). state: run·ask·idle·off */
data class AgSession(val sid: String, val dir: String, val name: String, val state: String, val seq: Int, val at: Long, val model: String = "")

/** 고를 수 있는 모델 하나(ag_sessions 의 models). value = PC 에 보내는 값, id = 진짜 모델 이름(claude-…), more = 예전 모델 */
data class AgModel(val value: String, val name: String, val id: String, val more: Boolean)

/** 세션의 이벤트 하나(ag_ev). kind 마다 쓰는 칸만 찬다 */
data class AgEv(
    val seq: Int, val kind: String, val text: String = "", val tool: String = "", val brief: String = "", val tid: String = "",
    val ok: Boolean = true, val ask: String = "", val until: Long = 0, val why: String = "", val allow: Boolean = false,
    val by: String = "", val turns: Int = 0,
    /** init·done 에 실려 오는 모델 이름, done 에 실려 오는 컨텍스트 창을 쓴 비율(%). 없으면 ""·-1 */
    val model: String = "", val ctx: Int = -1,
)

/**
 * 에이전트 탭의 바탕. PC 와는 쪽지 연결([Connection])의 `ag` 봉투 안에 [AgentKey] 로 한 번 더 싼 속봉투로 말한다.
 * 속봉투는 생체인증으로 잠금을 풀어야 싸고 풀 수 있다 — 잠긴 동안 온 것은 쌓아 뒀다가 풀리면 차례대로 연다.
 * 이벤트는 폰에 저장하지 않는다(PC 가 세션마다 2000개를 갖고 있다 — 열 때 ag_log 로 받는다).
 * 상태는 모두 한 줄짜리 디스패처에서만 고친다(잠금 없이 차례가 지켜진다).
 */
@Singleton
class AgentLink @Inject constructor(private val conn: Connection, private val key: AgentKey, private val notifier: Notifier) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    private val _paired = MutableStateFlow(key.has())
    val paired: StateFlow<Boolean> = _paired
    private val _locked = MutableStateFlow(true)
    /** 생체인증 전(또는 [IDLE_MS] 동안 안 써서, 또는 열쇠의 시한이 지나 다시 잠김) */
    val locked: StateFlow<Boolean> = _locked
    private val _dirs = MutableStateFlow<List<String>>(emptyList())
    /** PC 가 허락한 작업 폴더 이름들 */
    val dirs: StateFlow<List<String>> = _dirs
    private val _sessions = MutableStateFlow<List<AgSession>>(emptyList())
    val sessions: StateFlow<List<AgSession>> = _sessions
    private val _events = MutableStateFlow<Map<String, List<AgEv>>>(emptyMap())
    val events: StateFlow<Map<String, List<AgEv>>> = _events
    private val _cmds = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    /** 세션마다 먹히는 슬래시 명령어(init 이벤트) */
    val cmds: StateFlow<Map<String, List<String>>> = _cmds
    private val _models = MutableStateFlow<List<AgModel>>(emptyList())
    val models: StateFlow<List<AgModel>> = _models
    /** 보고 있는 세션. null 이면 새 세션 쓰기 */
    val current = MutableStateFlow<String?>(null)
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val notices: SharedFlow<String> = _notices

    private val waiting = ArrayDeque<String>()          // 잠긴 동안 온 속봉투
    private val logging = HashSet<String>()             // ag_log 를 기다리는 세션
    private val newReq = HashMap<String, String>()      // ag_new 요청 id → 폴더(답이 오면 그 세션으로 옮긴다)
    private var picked = false                          // 볼 세션(또는 새 세션)이 정해졌나 — 아니면 목록이 올 때 마지막에 쓴 세션을 연다
    private var usedAt = 0L                             // 마지막으로 사용자가 쓴 때(elapsedRealtime — 폰이 자는 동안도 간다)

    /** 안 쓴 지 [IDLE_MS] 가 넘었으면 잠근다. PC 가 보내 오는 것은 쓴 것으로 치지 않는다(일하는 에이전트가 잠금을 미루지 못하게) */
    private fun idleLock(): Boolean {
        if (!_locked.value && SystemClock.elapsedRealtime() - usedAt > IDLE_MS) _locked.value = true
        return _locked.value
    }

    /** 화면이 보일 때마다 부른다 */
    fun checkIdle() { scope.launch { idleLock() } }

    init {
        scope.launch { conn.agPushes.collect { onOuter(it) } }
        scope.launch { conn.state.collect { if (it == ConnState.Ready && _paired.value && !_locked.value) act("ag_list") } }
    }

    // ── 연동 ────────────────────────────────────────────────────────
    /** 연동 링크를 받는다. 돌려주는 것은 사용자에게 보여 줄 말 */
    fun pair(link: String): String = try {
        if (!key.importLink(link)) "에이전트 연동 링크가 아닙니다"
        else { reset(); _paired.value = true; "에이전트와 연동했습니다 — 잠금을 풀면 쓸 수 있습니다" }
    } catch (e: IllegalStateException) {
        e.message ?: "열쇠를 넣지 못했습니다"
    }

    fun unpair() { key.clear(); reset(); _paired.value = false }

    private fun reset() = scope.launch {
        _locked.value = true
        waiting.clear(); logging.clear(); newReq.clear()
        picked = false
        _dirs.value = emptyList(); _sessions.value = emptyList(); _events.value = emptyMap(); _cmds.value = emptyMap()
        current.value = null
    }

    /** 생체인증이 됐다 → 쌓인 것을 열고, 목록과 보고 있던 세션을 새로 받는다 */
    fun unlocked() = scope.launch {
        usedAt = SystemClock.elapsedRealtime()
        _locked.value = false
        drain()
        if (_locked.value) return@launch
        act("ag_list")
        current.value?.let { catchUp(it) }
    }

    // ── 받기 ────────────────────────────────────────────────────────
    private fun onOuter(f: JSONObject) {
        when (f.optString("hint")) {
            // 앱을 보고 있는 동안에는 알림을 띄우지 않는다(승인 상자가 화면에 뜬다)
            "ask" -> if (!notifier.appVisible) notifier.agentNotice("에이전트가 승인을 기다립니다", "꿀메신저를 열어 허용·거부를 골라 주세요")
            "done" -> if (!notifier.appVisible) notifier.agentNotice("에이전트가 일을 마쳤습니다", "꿀메신저에서 결과를 보세요")
        }
        val box = f.optString("box")
        if (box.isEmpty()) return
        waiting.addLast(box)
        if (!idleLock()) drain()
    }

    private fun drain() {
        while (waiting.isNotEmpty()) {
            val text = try {
                key.open(waiting.first())
            } catch (e: AgentLocked) {
                _locked.value = true
                return
            } catch (e: AgentKeyGone) {
                unpair(); _notices.tryEmit(e.message!!)
                return
            } catch (e: Exception) {                    // 못 푸는 것은 버린다
                null
            }
            waiting.removeFirst()
            text?.let { runCatching { handle(JSONObject(it)) } }
        }
    }

    private fun handle(o: JSONObject) {
        when (o.optString("t")) {
            "ag_sessions" -> {
                _dirs.value = o.optJSONArray("dirs")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                val rows = o.optJSONArray("list")?.let { a ->
                    (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
                        AgSession(it.optString("sid"), it.optString("dir"), it.optString("name"), it.optString("state"), it.optInt("seq"), it.optLong("at"), it.optString("model"))
                    }
                }.orEmpty()
                _sessions.value = rows
                o.optJSONArray("models")?.let { a ->
                    val ms = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { AgModel(it.optString("v"), it.optString("n"), it.optString("id"), it.optBoolean("more")) }
                    if (ms.isNotEmpty()) _models.value = ms
                }
                // 앱을 켜고 처음 받은 목록: 고른 것이 없으면 마지막에 쓴 세션(목록 맨 위 — PC 가 최근 순으로 준다)을 띄운다
                if (!picked && current.value == null) rows.firstOrNull()?.let { s ->
                    picked = true
                    current.value = s.sid
                    scope.launch { catchUp(s.sid) }
                }
                newReq.remove(o.optString("re"))?.let { d -> rows.firstOrNull { it.dir == d && it.state != "off" }?.let { current.value = it.sid } }
            }
            "ag_ev" -> onEv(o)
            "ag_log" -> logging.remove(o.optString("sid"))
            "err" -> { newReq.remove(o.optString("re")); _notices.tryEmit(o.optString("why").ifEmpty { "PC가 거절했습니다" }) }
        }
    }

    private fun onEv(o: JSONObject) {
        val sid = o.optString("sid")
        val seq = o.optInt("seq")
        val list = _events.value[sid].orEmpty()
        val last = list.lastOrNull()?.seq ?: 0
        if (seq <= last) return                         // 이미 있다
        if (seq > last + 1) {                           // 사이가 빈다 → 빠진 데부터 다시 받는다
            if (logging.add(sid)) scope.launch { act("ag_log", "sid" to sid, "since" to last) }
            return
        }
        val ev = AgEv(
            seq, o.optString("kind"), o.optString("text"), o.optString("tool"), o.optString("brief"), o.optString("tid"),
            o.optBoolean("ok", true), o.optString("ask"), o.optLong("until"), o.optString("why"), o.optBoolean("allow"),
            o.optString("by"), o.optInt("turns"),
            model = o.optString("model"), ctx = o.optDouble("ctx", -1.0).let { if (it.isNaN() || it < 0) -1 else Math.round(it).toInt() },
        )
        _events.value = _events.value + (sid to list + ev)
        if (ev.kind == "init") {
            val a = o.optJSONArray("cmds")
            _cmds.value = _cmds.value + (sid to (0 until (a?.length() ?: 0)).map { a!!.optString(it) })
        }
        val st = when (ev.kind) { "ask" -> "ask"; "asked", "you" -> "run"; "done" -> "idle"; else -> null }
        if (st != null) _sessions.value = _sessions.value.map { if (it.sid == sid) it.copy(state = st, seq = seq) else it }
        if (ev.model.isNotEmpty()) _sessions.value = _sessions.value.map { if (it.sid == sid && it.model != ev.model) it.copy(model = ev.model) else it }
    }

    // ── 보내기 ──────────────────────────────────────────────────────
    /** 보고 있는 세션을 바꾼다(빠진 이벤트를 받는다) */
    fun open(sid: String?) {
        current.value = sid
        scope.launch { picked = true; if (sid != null) catchUp(sid) }
    }

    private suspend fun catchUp(sid: String) {
        if (logging.add(sid)) act("ag_log", "sid" to sid, "since" to (_events.value[sid]?.lastOrNull()?.seq ?: 0))
    }

    fun newSession(dir: String, text: String, model: String = "") = scope.launch {
        val id = UUID.randomUUID().toString()
        newReq[id] = dir
        act("ag_new", "dir" to dir, "text" to text, "model" to model, id = id)
    }

    /** 모델 바꾸기(value = [AgModel.value]). 열려 있는 세션은 다음 턴부터, 멈춘 세션은 이어 열 때부터 */
    fun setModel(sid: String, value: String) = scope.launch { act("ag_model", "sid" to sid, "model" to value) }

    fun resume(s: AgSession, text: String) = scope.launch {
        val id = UUID.randomUUID().toString()
        newReq[id] = s.dir
        act("ag_new", "dir" to s.dir, "resume" to s.sid, "text" to text, id = id)
    }

    fun say(sid: String, text: String) = scope.launch { act("ag_say", "sid" to sid, "text" to text) }
    fun answer(sid: String, ask: String, allow: Boolean) = scope.launch { act("ag_ok", "sid" to sid, "ask" to ask, "allow" to allow) }
    /** 긴급 정지: 모든 세션을 끝낸다 */
    fun stopAll() = scope.launch { act("ag_stop", "sid" to "*") }
    fun stop(sid: String) = scope.launch { act("ag_stop", "sid" to sid) }

    /** 세션 이름 바꾸기 — 화면에는 바로 고쳐 보이고, PC 가 답으로 주는 목록이 그것을 굳힌다 */
    fun rename(sid: String, name: String) = scope.launch {
        _sessions.value = _sessions.value.map { if (it.sid == sid) it.copy(name = name) else it }
        act("ag_name", "sid" to sid, "name" to name)
    }

    /** 세션 지우기(돌고 있으면 PC 가 멈추고 지운다). 보고 있던 것이면 새 세션 화면으로 간다 */
    fun delete(sid: String) = scope.launch {
        if (current.value == sid) { picked = true; current.value = null }
        _events.value = _events.value - sid
        _cmds.value = _cmds.value - sid
        act("ag_del", "sid" to sid)
    }
    fun refresh() = scope.launch { act("ag_list") }

    /** 속봉투로 싸서 보낸다. 잠겨 있으면 잠금 표시만 하고 말한다(누른 것은 다시 눌러야 한다) */
    private suspend fun act(t: String, vararg kv: Pair<String, Any?>, id: String = UUID.randomUUID().toString()) {
        val inner = JSONObject().put("t", t).put("id", id).put("ts", System.currentTimeMillis())
        kv.forEach { (k, v) -> inner.put(k, v ?: JSONObject.NULL) }
        val box = try {
            if (idleLock()) throw AgentLocked()
            if (t in USER_ACTS) usedAt = SystemClock.elapsedRealtime()
            key.seal(inner.toString())
        } catch (e: AgentLocked) {
            _locked.value = true
            logging.clear()
            if (t != "ag_list" && t != "ag_log") _notices.tryEmit("잠금이 걸렸습니다 — 풀고 다시 눌러 주세요")
            return
        } catch (e: AgentKeyGone) {
            unpair(); _notices.tryEmit(e.message!!)
            return
        }
        try {
            conn.request("ag", mapOf("box" to box))
        } catch (e: RequestError) {
            if (t == "ag_log") kv.firstOrNull { it.first == "sid" }?.let { logging.remove(it.second as String) }
            _notices.tryEmit(e.message ?: "보내지 못했습니다")
        }
    }

    companion object {
        const val IDLE_MS = 30 * 60_000L
        private val USER_ACTS = setOf("ag_new", "ag_say", "ag_ok", "ag_stop", "ag_model", "ag_del", "ag_name")
    }
}
