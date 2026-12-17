package com.yoshi0311.cooler.data.net

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Base64
import com.yoshi0311.cooler.data.AgentKey
import com.yoshi0311.cooler.data.AgentKeyGone
import com.yoshi0311.cooler.data.AgentLocked
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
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
    /** ask: 「이 세션에서 계속 허용」으로 기억할 규칙(비었으면 그 선택을 내주지 않는다). asked: 그렇게 허용했으면 그 규칙 */
    val keep: String = "",
    /** init·done 에 실려 오는 모델 이름, done 에 실려 오는 컨텍스트 창을 쓴 비율(%). 없으면 ""·-1 */
    val model: String = "", val ctx: Int = -1,
    /** rewind: 되돌린 말의 seq — 이것부터 이 rewind 까지는 감춘다([visibleEvs]) */
    val to: Int = 0,
)

/** 되돌리기로 감춘 것을 뺀 이벤트들. rewind 이벤트(seq R, to T)는 T ≤ seq < R 을 감추고, 자신도 보이지 않는다 */
fun visibleEvs(evs: List<AgEv>): List<AgEv> {
    val cuts = evs.filter { it.kind == "rewind" }.map { it.to until it.seq }
    if (cuts.isEmpty()) return evs
    return evs.filter { e -> e.kind != "rewind" && cuts.none { e.seq in it } }
}

/**
 * 에이전트 탭의 바탕. PC 와는 쪽지 연결([Connection])의 `ag` 봉투 안에 [AgentKey] 로 한 번 더 싼 속봉투로 말한다.
 * 속봉투는 생체인증으로 잠금을 풀어야 싸고 풀 수 있다 — 잠긴 동안 온 것은 쌓아 뒀다가 풀리면 차례대로 연다.
 * 이벤트는 폰에 저장하지 않는다(PC 가 갖고 있다). 세션을 열 때 ag_log 로 끝의 [PAGE] 개만 묶음으로 받고,
 * 더 옛것은 [loadOlder] 로 거슬러 받는다. 앱이 살아 있는 동안은 받은 것을 쥐고 있다가 빠진 것만 받는다.
 * 상태는 모두 한 줄짜리 디스패처에서만 고친다(잠금 없이 차례가 지켜진다).
 */
/** 올리는 중인 파일 하나. size 는 바이트 */
data class AgUpload(val name: String, val got: Long, val size: Long)

/** 폰 파일(content://)의 (이름, 크기). 모르면 ""·-1 */
suspend fun uriMeta(ctx: Context, uri: Uri): Pair<String, Long> = withContext(Dispatchers.IO) {
    runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) null
            else c.getString(0).orEmpty() to (if (c.isNull(1)) -1L else c.getLong(1))
        }
    }.getOrNull() ?: ("" to -1L)
}

@Singleton
class AgentLink @Inject constructor(
    private val conn: Connection, private val key: AgentKey, private val notifier: Notifier,
    @ApplicationContext private val ctx: Context,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val one = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + one)

    private val _paired = MutableStateFlow(key.has())
    val paired: StateFlow<Boolean> = _paired
    private val _locked = MutableStateFlow(true)
    /** 생체인증 전(또는 [IDLE_MS] 동안 안 써서, 또는 열쇠의 시한이 지나 다시 잠김) */
    val locked: StateFlow<Boolean> = _locked
    private val _root = MutableStateFlow<String?>(null)
    /** PC 의 기본 폴더 이름(바탕화면이면 Desktop). null 이면 아직 목록을 못 받았다. 세션의 dir 은 여기서 본 상대 경로("" = 기본 폴더) */
    val root: StateFlow<String?> = _root
    private val _recent = MutableStateFlow<List<String>>(emptyList())
    /** 최근에 쓴 폴더(상대 경로, 최근 순) */
    val recent: StateFlow<List<String>> = _recent
    private val _dirs = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    /** 폴더 고르기: 받아 둔 (폴더 → 그 바로 아래 폴더 이름들). 한 번 받은 폴더는 DIR_TTL 동안 다시 묻지 않는다 */
    val dirs: StateFlow<Map<String, List<String>>> = _dirs
    private val dirAt = HashMap<String, Long>()
    private val _sessions = MutableStateFlow<List<AgSession>>(emptyList())
    val sessions: StateFlow<List<AgSession>> = _sessions
    private val _events = MutableStateFlow<Map<String, List<AgEv>>>(emptyMap())
    val events: StateFlow<Map<String, List<AgEv>>> = _events
    private val _older = MutableStateFlow<Set<String>>(emptySet())
    /** PC 에 더 옛 이벤트가 남아 있는 세션(화면 맨 위에 「이전 대화 더 보기」) */
    val older: StateFlow<Set<String>> = _older
    private val _fetching = MutableStateFlow<Set<String>>(emptySet())
    /** 지난 이벤트를 받는 중인 세션 */
    val fetching: StateFlow<Set<String>> = _fetching
    private val _cmds = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    /** 세션마다 먹히는 슬래시 명령어(init 이벤트) */
    val cmds: StateFlow<Map<String, List<String>>> = _cmds
    private val _models = MutableStateFlow<List<AgModel>>(emptyList())
    val models: StateFlow<List<AgModel>> = _models
    private val _perm = MutableStateFlow("")
    /** PC 의 권한 모드: ask(Default) · edits(Accept edits) · auto(Bypass permissions). "" 은 아직 모름(옛 PC) */
    val perm: StateFlow<String> = _perm
    /** 보고 있는 세션. null 이면 새 세션 쓰기 */
    val current = MutableStateFlow<String?>(null)
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val notices: SharedFlow<String> = _notices
    private val _upload = MutableStateFlow<AgUpload?>(null)
    /** 올리는 중인 파일(입력 줄 위에 진행 칩). null 이면 없음 */
    val upload: StateFlow<AgUpload?> = _upload
    private val _uploaded = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** 다 올린 파일의 PC 경로(다운로드\꿀메신저\…) — 화면이 입력 줄의 깜박이 자리에 넣는다 */
    val uploaded: SharedFlow<String> = _uploaded
    private var upJob: Job? = null
    private val pending = HashMap<String, CompletableDeferred<JSONObject>>()  // 답을 기다리는 속 요청(re → 답)

    private val waiting = ArrayDeque<String>()          // 잠긴 동안 온 속봉투
    private val logging = HashSet<String>()             // ag_log 를 기다리는 세션([logStart]·[logEnd] 로만 고친다)
    private val logBuf = HashMap<String, ArrayList<AgEv>>()   // ag_log 의 답이 오기 전에 온 묶음(ag_evs) — 답이 오면 한꺼번에 잇는다
    private val newReq = HashMap<String, String>()      // ag_new 요청 id → 폴더(답이 오면 그 세션으로 옮긴다)
    private val unseenDone = HashSet<String>()          // 「일을 마쳤습니다」 알림이 떠 있는 동안 일을 마친 세션 중 아직 끝을 안 본 것
    private var picked = false                         // 볼 세션(또는 새 세션)이 정해졌나 — 아니면 목록이 올 때 마지막에 쓴 세션을 연다
    private var usedAt = 0L                             // 마지막으로 사용자가 쓴 때(elapsedRealtime — 폰이 자는 동안도 간다)
    @Volatile private var jumpOnDone = false            // 내용 없는 「일 마침」 알림을 누르고 왔다 — 잠금을 풀고 연 done 의 세션으로 간다([onDone])
    private val drafts = HashMap<String, String>()      // 세션마다 입력 줄에 써 두고 아직 안 보낸 글(sid, 새 세션은 "") — 화면을 떠나도 남는다

    fun draft(sid: String?): String = synchronized(drafts) { drafts[sid.orEmpty()].orEmpty() }
    fun setDraft(sid: String?, text: String) = synchronized(drafts) { if (text.isEmpty()) drafts.remove(sid.orEmpty()) else drafts[sid.orEmpty()] = text }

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
        waiting.clear(); logEnd(null); newReq.clear(); unseenDone.clear()
        picked = false
        _root.value = null; _recent.value = emptyList(); _dirs.value = emptyMap(); dirAt.clear(); _sessions.value = emptyList(); _events.value = emptyMap(); _cmds.value = emptyMap(); _older.value = emptySet()
        current.value = null
    }

    /** 생체인증이 됐다 → 쌓인 것을 열고, 목록과 보고 있던 세션을 새로 받는다 */
    fun unlocked() = scope.launch {
        usedAt = SystemClock.elapsedRealtime()
        _locked.value = false
        drain()
        jumpOnDone = false                              // 쌓인 것 안에 done 이 없었으면 그냥 보던 세션
        if (_locked.value) return@launch
        act("ag_list")
        current.value?.let { catchUp(it) }
    }

    // ── 받기 ────────────────────────────────────────────────────────
    private fun onOuter(f: JSONObject) {
        val hint = f.optString("hint")
        val box = f.optString("box")
        if (box.isNotEmpty()) {
            waiting.addLast(box)
            if (!idleLock()) drain()
        }
        // 일 마침: 잠금이 풀려 있으면 방금 연 속봉투에서 [onDone] 이 내용이 든 알림을 띄웠다. 잠겨 있으면 내용을 모르니 알리기만 한다.
        // 앱을 보고 있는 동안에는 알림을 띄우지 않는다
        if (hint == "done" && !notifier.appVisible && _locked.value) notifier.agentNotice("에이전트가 일을 마쳤습니다", "꿀메신저에서 결과를 보세요", done = true)
        // 승인 요청: 잠금이 풀려 있으면 방금 연 속봉투에서 [onEv] 가 내용과 단추가 든 알림을 띄웠다. 잠겨 있으면 내용을 모르니 알리기만 한다
        if (hint == "ask" && !notifier.appVisible && _locked.value) notifier.agentNotice("에이전트가 권한을 요청합니다","꿀메신저를 열어 허용·거부를 골라 주세요")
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
        // 답을 기다리는 요청(파일 올리기)의 답·거절은 그쪽으로만 간다
        o.optString("re").ifEmpty { null }?.let { re -> pending.remove(re)?.let { it.complete(o); return } }
        when (o.optString("t")) {
            "ag_sessions" -> {
                _root.value = o.optString("root").ifEmpty { "PC" }
                _recent.value = o.optJSONArray("recent")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                val rows = o.optJSONArray("list")?.let { a ->
                    (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
                        AgSession(it.optString("sid"), it.optString("dir"), it.optString("name"), it.optString("state"), it.optInt("seq"), it.optLong("at"), it.optString("model"))
                    }
                }.orEmpty()
                _sessions.value = rows
                _perm.value = o.optString("perm")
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
                // 방금 연 세션으로 옮겨 간다(PC 가 made 로 알려 준다 — 한 폴더에 세션이 여럿일 수 있다)
                if (newReq.remove(o.optString("re")) != null) o.optString("made").ifEmpty { null }?.let { current.value = it }
            }
            "ag_ls" -> putDir(o)
            "ag_ev" -> onEv(o)
            "ag_evs" -> o.optJSONArray("evs")?.let { a ->
                val sid = o.optString("sid")
                val buf = logBuf.getOrPut(sid) { ArrayList() }
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { e -> buf.add(evOf(e)); cmdsOf(sid, e) }
            }
            "ag_log" -> onLog(o)
            "err" -> { newReq.remove(o.optString("re")); _notices.tryEmit(o.optString("why").ifEmpty { "PC가 거절했습니다" }) }
        }
    }

    private fun onEv(o: JSONObject) {
        val sid = o.optString("sid")
        val seq = o.optInt("seq")
        val list = _events.value[sid].orEmpty()
        val last = list.lastOrNull()?.seq ?: 0
        if (seq <= last) return                         // 이미 있다
        if (o.optString("kind") == "done") onDone(sid, o.optString("last"))     // 아래에서 빠진 것을 받으러 가더라도 알림은 지금

        // 사이가 빈다 → 빠진 데부터 다시 받는다. 다만 아무것도 없이 지난 것을 기다리는 중이면 이것을 첫 줄로 삼는다(답이 오면 그 앞이 붙는다)
        if (seq > last + 1 && !(list.isEmpty() && sid in logging)) {
            if (logStart(sid)) scope.launch { act("ag_log", "sid" to sid, "since" to last, "n" to PAGE) }
            return
        }
        val ev = evOf(o)
        _events.value = _events.value + (sid to list + ev)
        cmdsOf(sid, o)
        arrived(sid, ev)
    }

    private fun evOf(o: JSONObject) = AgEv(
        o.optInt("seq"), o.optString("kind"), o.optString("text"), o.optString("tool"), o.optString("brief"), o.optString("tid"),
        o.optBoolean("ok", true), o.optString("ask"), o.optLong("until"), o.optString("why"), o.optBoolean("allow"),
        o.optString("by"), o.optInt("turns"), o.optString("keep"),
        model =o.optString("model"), ctx = o.optDouble("ctx", -1.0).let { if (it.isNaN() || it < 0) -1 else Math.round(it).toInt() },
        to = o.optInt("to"),
    )

    /** init 이벤트에 실려 오는 슬래시 명령어 목록 */
    private fun cmdsOf(sid: String, o: JSONObject) {
        if (o.optString("kind") != "init") return
        val a = o.optJSONArray("cmds")
        _cmds.value = _cmds.value + (sid to (0 until (a?.length() ?: 0)).map { a!!.optString(it) })
    }

    /**
     * 세션이 일을 마쳤다(새로 온 done). 내용 없는 「일 마침」 알림을 누르고 들어와 잠금을 풀었으면 그 세션으로 옮겨 가고,
     * 앱을 보고 있지 않으면 세션 이름과 마지막 답(last — PC 가 done 에 실어 준다) 앞부분이 든 알림을 띄운다
     */
    private fun onDone(sid: String, last: String) {
        if (jumpOnDone) {
            jumpOnDone = false
            open(sid)
        } else if (!notifier.appVisible) {
            notifier.agentDone(sid, _sessions.value.firstOrNull { it.sid == sid }?.name.orEmpty(), last)
        }
        if (notifier.doneShown) unseenDone.add(sid)     // 이 세션의 끝을 보면 알림을 치운다([seen])
    }

    /** 알림을 눌러 에이전트 화면으로 왔다. sid 를 알면 그 세션을 열고, 모르면(잠겨 있어 내용 없는 알림) 잠금을 푼 뒤 들어오는 「일 마침」의 세션으로 간다 */
    fun fromNotice(sid: String) {
        if (sid.isNotEmpty()) { jumpOnDone = false; open(sid) } else jumpOnDone = _locked.value
    }

    /** 새 이벤트(가진 것보다 뒤의 것)가 들어왔다 → 알림과 세션 상태 */
    private fun arrived(sid: String, ev: AgEv) {
        when (ev.kind) {                                // 알림: 앱을 보고 있지 않을 때 온 승인 요청은 단추와 함께, 답이 났으면 치운다
            "ask" -> if (!notifier.appVisible && ev.until > System.currentTimeMillis()) notifier.agentAsk(sid, ev.ask, ev.tool, ev.brief, ev.until)
            "asked" -> notifier.dismissAgent()
        }
        val st = when (ev.kind) { "ask" -> "ask"; "asked", "you" -> "run"; "done" -> "idle"; "rewind" -> "off"; else -> null }
        if (st != null) _sessions.value = _sessions.value.map { if (it.sid == sid) it.copy(state = st, seq = ev.seq) else it }
        if (ev.model.isNotEmpty()) _sessions.value = _sessions.value.map { if (it.sid == sid && it.model != ev.model) it.copy(model = ev.model) else it }
    }

    /** ag_log 의 답: 그동안 온 묶음을 가진 것의 앞이나 뒤에 한꺼번에 잇는다(화면이 한 번에 채워진다) */
    private fun onLog(o: JSONObject) {
        val sid = o.optString("sid")
        val got = logBuf[sid].orEmpty()
        logEnd(sid)
        o.optJSONArray("cmds")?.let { a -> if (a.length() > 0) _cmds.value = _cmds.value + (sid to (0 until a.length()).map { a.optString(it) }) }
        val more = o.optBoolean("more")                 // 준 것보다 옛것이 PC 에 더 있다(옛 PC 는 말하지 않는다 — 그때는 전부 준 것이다)
        if (got.isEmpty()) {
            if (o.optInt("before") > 0 && !more) _older.value = _older.value - sid
            return
        }
        val cur = _events.value[sid].orEmpty()
        val lo = got.first().seq
        val merged = when {
            cur.isEmpty() || lo > cur.last().seq + 1 -> got     // 처음이거나 사이가 빈다(오래 떠나 있었다) → 새로 받은 것만. 그 앞은 「이전 대화 더 보기」로
            got.last().seq < cur.first().seq - 1 -> return      // 가진 것과 이어지지 않는 옛것 — 버린다
            else -> got.filter { it.seq < cur.first().seq } + cur + got.filter { it.seq > cur.last().seq }
        }
        _events.value = _events.value + (sid to merged)
        if (merged.first().seq == lo) _older.value = if (more) _older.value + sid else _older.value - sid
        val last = cur.lastOrNull()?.seq ?: 0
        got.forEach { if (it.seq > last) arrived(sid, it) }
    }

    private fun logStart(sid: String): Boolean {
        if (!logging.add(sid)) return false
        _fetching.value = logging.toSet()
        return true
    }

    /** 기다리던 ag_log 가 끝났다(답이 왔거나 못 보냈다). null 이면 전부 */
    private fun logEnd(sid: String?) {
        if (sid == null) { logging.clear(); logBuf.clear() } else { logging.remove(sid); logBuf.remove(sid) }
        _fetching.value = logging.toSet()
    }

    // ── 보내기 ──────────────────────────────────────────────────────
    /** 보고 있는 세션을 바꾼다(빠진 이벤트를 받는다) */
    fun open(sid: String?) {
        current.value = sid
        scope.launch { picked = true; if (sid != null) catchUp(sid) }
    }

    /**
     * 화면에서 그 세션이 일을 마친 끝(맨 아래)을 보았다. 「일을 마쳤습니다」 알림이 기다리던 세션을 다 보았으면 알림을 치운다 —
     * 알림을 누르지 않고 앱을 열어 봤어도 서랍에 남지 않게
     */
    fun seen(sid: String) = scope.launch {
        if (!notifier.doneShown) { unseenDone.clear(); return@launch }
        if (unseenDone.remove(sid) && unseenDone.isEmpty()) notifier.dismissDone()
    }

    private suspend fun catchUp(sid: String) {
        if (logStart(sid)) act("ag_log", "sid" to sid, "since" to (_events.value[sid]?.lastOrNull()?.seq ?: 0), "n" to PAGE)
    }

    /** 가진 것보다 옛 이벤트를 [PAGE] 개 더 받는다(「이전 대화 더 보기」) */
    fun loadOlder(sid: String) = scope.launch {
        val first = _events.value[sid]?.firstOrNull()?.seq ?: return@launch
        if (logStart(sid)) act("ag_log", "sid" to sid, "before" to first, "n" to PAGE)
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

    /** 대화 압축(/compact). 보통 말처럼 보낸다 — 답(요약했다는 것)은 이벤트로 온다 */
    fun compact(s: AgSession) = if (s.state == "off") resume(s, "/compact") else say(s.sid, "/compact")

    /**
     * 되돌리기: 내 말(you 이벤트의 seq) 바로 앞으로 되돌린다(같은 세션). what = chat(대화만) · code(PC 파일만) · both(둘 다).
     * 되면 그 말의 글(입력 줄에 다시 넣는다 — code 는 대화를 안 건드리니 빈 글), 막히면 RequestError(까닭).
     * 화면은 PC 가 보내는 rewind 이벤트로 그 말부터 뒤를 감춘다
     */
    suspend fun rewind(sid: String, seq: Int, what: String = "chat"): String =
        ask("ag_rewind", "sid" to sid, "seq" to seq, "what" to what).optString("text")
    /** 승인 요청에 답한다. always = 「이 세션에서 계속 허용」(그 요청의 keep 규칙을 세션이 끝날 때까지 묻지 않는다) */
    fun answer(sid: String, ask: String, allow: Boolean, always: Boolean = false) = scope.launch { act("ag_ok", "sid" to sid, "ask" to ask, "allow" to allow, "always" to always) }

    /** 승인 방식 바꾸기([perm]). 화면에는 바로 보이고, PC 가 답으로 주는 목록이 그것을 굳힌다 */
    fun setPerm(mode: String) = scope.launch {
        val before = _perm.value
        _perm.value = mode
        if (!act("ag_perm", "mode" to mode)) _perm.value = before
    }

    /** 알림의 「허용」·「거부」 단추. 그새 잠겼으면 보내지 못한다 — 앱을 열어 풀라고 알린다 */
    fun answerFromNotice(sid: String, ask: String, allow: Boolean) = scope.launch {
        act("ag_ok", "sid" to sid, "ask" to ask, "allow" to allow)
        if (_locked.value) notifier.agentNotice("잠금이 걸려 답을 보내지 못했습니다", "꿀메신저를 열어 지문으로 풀고 골라 주세요")
        else notifier.dismissAgent()
    }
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
        _older.value = _older.value - sid
        act("ag_del", "sid" to sid)
    }
    fun refresh() = scope.launch { act("ag_list") }
    /** 폴더 고르기: 그 폴더(상대 경로) 바로 아래 폴더들을 받는다 → [listing] */
    /** 폴더 목록을 묻는다. 받아 둔 지 DIR_TTL 이 안 됐으면 묻지 않는다(force = 「새로 고침」) */
    fun listDir(dir: String, force: Boolean = false) {
        val at = dirAt[dir]
        if (!force && at != null && SystemClock.elapsedRealtime() - at < DIR_TTL && dir in _dirs.value) return
        scope.launch { act("ag_ls", "dir" to dir) }
    }

    /** 새 폴더(dir 바로 아래 name). 되면 만든 이름, 막히면 RequestError(까닭) */
    suspend fun makeDir(dir: String, name: String): String {
        val o = ask("ag_mkdir", "dir" to dir, "name" to name)
        putDir(o)
        return o.optString("made")
    }

    /** 폴더 이름 바꾸기(dir 아래 from → to). 되면 새 이름. 옛 이름 아래로 받아 둔 목록은 버린다 */
    suspend fun renameDir(dir: String, from: String, to: String): String {
        val o = ask("ag_mvdir", "dir" to dir, "from" to from, "to" to to)
        val old = if (dir.isEmpty()) from else "$dir/$from"
        val gone = _dirs.value.keys.filter { it == old || it.startsWith("$old/") }
        gone.forEach { dirAt.remove(it) }
        _dirs.value = _dirs.value - gone.toSet()
        putDir(o)
        return o.optString("made")
    }

    private fun putDir(o: JSONObject) {
        val dir = o.optString("dir")
        dirAt[dir] = SystemClock.elapsedRealtime()
        _dirs.value = _dirs.value + (dir to (o.optJSONArray("subs")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()))
    }

    // ── 파일 올리기 ─────────────────────────────────────────────────
    /**
     * 고른 파일을 PC 의 다운로드\꿀메신저 에 올린다(docs/protocol.md 「파일 올리기」). 조각마다 PC 의 답을 받고 다음 것을 보낸다.
     * 다 올리면 PC 의 실제 경로가 [uploaded] 로 나간다. 한 번에 하나만.
     */
    fun upload(uri: Uri) = scope.launch {
        if (upJob?.isActive == true) { _notices.tryEmit("다른 파일을 올리는 중입니다"); return@launch }
        upJob = scope.launch { doUpload(uri) }
    }

    fun cancelUpload() { upJob?.cancel() }

    private suspend fun doUpload(uri: Uri) {
        var label = "파일"
        try {
            val path = put(uri) { name, got, size -> label = name; _upload.value = AgUpload(name, got, size) }
            _uploaded.tryEmit(path)
        } catch (e: RequestError) {
            _notices.tryEmit("$label 올리기 실패: ${e.message}")
        } finally {
            _upload.value = null
        }
    }

    /**
     * 쓰기 화면의 첨부: 폰 파일을 PC 의 다운로드\꿀메신저 에 올리고 PC 경로를 돌려준다. 발송을 누른 뒤에 부르므로
     * 그때의 파일 내용이 간다. 진행은 progress(이름, 올린 바이트, 크기). 막히면 RequestError
     */
    suspend fun uploadFile(uri: Uri, progress: (String, Long, Long) -> Unit): String = withContext(one) { put(uri, progress) }

    /** 쪽지에 붙일 파일들을 PC 에 맡기고 첨부 표를 받는다(ag_att). rows 는 {"dir","name"}(PC 파일) 또는 {"up":경로}(올린 것) */
    suspend fun attach(rows: List<Map<String, String>>): String =
        call("ag_att", "files" to org.json.JSONArray(rows.map { JSONObject(it) })).optString("att").ifEmpty { throw RequestError("PC가 첨부 표를 주지 않았습니다") }

    /** 올리기 한 건. 이 줄([one]) 위에서 돈다 */
    private suspend fun put(uri: Uri, progress: (String, Long, Long) -> Unit): String {
        val (name, known) = uriMeta(ctx, uri)
        val label = name.ifEmpty { "파일" }
        var up = ""
        var done = false
        var input: InputStream? = null
        try {
            input = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri) } ?: throw RequestError("파일을 열지 못했습니다")
            // 크기를 모르는 파일(일부 앱이 주는 것)은 한도까지 먼저 읽어 본다
            var whole: ByteArray? = null
            val size = if (known >= 0) known else withContext(Dispatchers.IO) { readUpTo(input, UP_MAX + 1) }.also { whole = it }.size.toLong()
            if (size > UP_MAX) throw RequestError("${UP_MAX / (1024 * 1024)}MB 까지만 보낼 수 있습니다")
            progress(label, 0, size)
            val r = ask("ag_up", "name" to label, "size" to size)
            val path = r.optString("path")
            if (r.optBoolean("end")) { done = true; return path }
            up = r.optString("up")
            val part = r.optInt("part", 96 * 1024).coerceIn(4 * 1024, 96 * 1024)
            var off = 0L
            while (off < size) {
                val chunk = withContext(Dispatchers.IO) {
                    whole?.copyOfRange(off.toInt(), minOf(size, off + part).toInt()) ?: readUpTo(input, minOf(part.toLong(), size - off).toInt())
                }
                if (chunk.isEmpty()) throw RequestError("파일이 읽는 중에 줄었습니다")
                val a = ask("ag_put", "up" to up, "off" to off, "data" to Base64.encodeToString(chunk, Base64.NO_WRAP))
                off += chunk.size
                progress(label, off, size)
                if (a.optBoolean("end")) break
            }
            if (off != size) throw RequestError("파일 크기가 맞지 않습니다")
            done = true
            return path
        } catch (e: java.io.IOException) {
            throw RequestError("파일을 읽지 못했습니다")
        } catch (e: SecurityException) {
            throw RequestError("파일을 읽을 권한이 없어졌습니다 — 다시 골라 주세요")
        } finally {
            withContext(NonCancellable) {
                runCatching { input?.close() }
                if (!done && up.isNotEmpty()) act("ag_up_cancel", "up" to up)      // PC 의 반쯤 받은 파일을 지운다
            }
        }
    }

    private fun readUpTo(input: InputStream, n: Int): ByteArray {
        val buf = java.io.ByteArrayOutputStream(minOf(n, 256 * 1024))
        val tmp = ByteArray(64 * 1024)
        while (buf.size() < n) {
            val k = input.read(tmp, 0, minOf(tmp.size, n - buf.size()))
            if (k < 0) break
            buf.write(tmp, 0, k)
        }
        return buf.toByteArray()
    }

    /** 밖([PcFiles])에서 쓰는 속 요청 — 상태를 고치는 한 줄 디스패처 위에서 [ask] 를 부른다 */
    suspend fun call(t: String, vararg kv: Pair<String, Any?>): JSONObject = withContext(one) { ask(t, *kv) }

    /** 속 요청을 보내고 그 답을 기다린다. PC 가 거절하면(err) 또는 답이 없으면 RequestError */
    private suspend fun ask(t: String, vararg kv: Pair<String, Any?>): JSONObject {
        val id = UUID.randomUUID().toString()
        val d = CompletableDeferred<JSONObject>()
        pending[id] = d
        try {
            if (!act(t, *kv, id = id)) throw RequestError("보내지 못했습니다")
            val r = withTimeoutOrNull(60_000) { d.await() } ?: throw RequestError("PC가 답하지 않습니다")
            if (r.optString("t") == "err") throw RequestError(r.optString("why").ifEmpty { "PC가 거절했습니다" }, fromPc = true)
            return r
        } finally {
            pending.remove(id)
        }
    }

    /** 속봉투로 싸서 보낸다. 잠겨 있으면 잠금 표시만 하고 말한다(누른 것은 다시 눌러야 한다) */
    private suspend fun act(t: String, vararg kv: Pair<String, Any?>, id: String = UUID.randomUUID().toString()): Boolean {
        val inner = JSONObject().put("t", t).put("id", id).put("ts", System.currentTimeMillis())
        kv.forEach { (k, v) -> inner.put(k, v ?: JSONObject.NULL) }
        val box = try {
            if (idleLock()) throw AgentLocked()
            if (t in USER_ACTS) usedAt = SystemClock.elapsedRealtime()
            key.seal(inner.toString())
        } catch (e: AgentLocked) {
            _locked.value = true
            logEnd(null)
            if (t != "ag_list" && t != "ag_log") _notices.tryEmit("잠금이 걸렸습니다 — 풀고 다시 눌러 주세요")
            return false
        } catch (e: AgentKeyGone) {
            unpair(); _notices.tryEmit(e.message!!)
            return false
        }
        return try {
            conn.request("ag", mapOf("box" to box))
            true
        } catch (e: RequestError) {
            if (t == "ag_log") kv.firstOrNull { it.first == "sid" }?.let { logEnd(it.second as String) }
            _notices.tryEmit(e.message ?: "보내지 못했습니다")
            false
        }
    }

    companion object {
        const val IDLE_MS = 30 * 60_000L
        /** 세션을 열 때, 그리고 「이전 대화 더 보기」 한 번에 받는 이벤트 수 */
        const val PAGE = 100
        /** 올릴 수 있는 파일 크기 한도(PC 의 UP_MAX 와 같다) */
        const val UP_MAX = 20 * 1024 * 1024
        /** 받아 둔 폴더 목록을 다시 묻지 않는 동안(10분). 그 사이 PC 에서 바뀐 것은 「새로 고침」으로 */
        private const val DIR_TTL = 10 * 60_000L
        private val USER_ACTS = setOf("ag_new", "ag_say", "ag_ok", "ag_stop", "ag_model", "ag_del", "ag_name", "ag_perm", "ag_ls", "ag_up", "ag_att", "ag_mkdir", "ag_mvdir", "ag_rewind",
            "fx_ls", "fx_find", "fx_info", "fx_get")     // PC 파일 받는 동안에는 잠기지 않는다(사용자가 시킨 일)
    }
}
