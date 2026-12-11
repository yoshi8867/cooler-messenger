package com.yoshi0311.cooler.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import com.yoshi0311.cooler.data.ContactStore
import com.yoshi0311.cooler.data.MessageDao
import com.yoshi0311.cooler.data.PendingContact
import com.yoshi0311.cooler.data.MessageEntity
import com.yoshi0311.cooler.data.MessageRow
import com.yoshi0311.cooler.data.PairSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import com.yoshi0311.cooler.data.likeEscape
import com.yoshi0311.cooler.data.nameOf
import com.yoshi0311.cooler.data.roleOf
import com.yoshi0311.cooler.data.net.ConnState
import com.yoshi0311.cooler.data.net.Fetch
import com.yoshi0311.cooler.data.net.FileFetcher
import com.yoshi0311.cooler.data.net.Connection
import com.yoshi0311.cooler.data.net.MessageSync
import com.yoshi0311.cooler.data.net.Notifier
import com.yoshi0311.cooler.data.net.OrgStore
import com.yoshi0311.cooler.data.net.Person
import com.yoshi0311.cooler.data.net.RequestError
import com.yoshi0311.cooler.data.parsePairLink
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject

/** 쓰고 있는 글. mode 는 규약의 요청 이름 그대로 */
data class Draft(
    val mode: String, val orig: MessageEntity? = null,
    /** 받는사람·참조. 회신은 받는 사람이 원문의 보낸 사람으로 정해져 있어 둘 다 쓰지 않는다 */
    val tos: List<Person> = emptyList(), val ccs: List<Person> = emptyList(),
    val title: String = "", val body: String = "",
) {
    companion object { const val SEND = "send"; const val REPLY = "reply"; const val FORWARD = "forward" }
}

/** 메시지함의 고른 것들 */
data class InboxQuery(val box: String = MessageSync.RECV, val filter: Int = 0, val scope: Int = 0, val text: String = "", val from: String = "", val to: String = "") {
    /** 거르지도 찾지도 않는 그대로의 목록인가 */
    val plain get() = filter == 0 && text.isBlank() && from.isEmpty() && to.isEmpty()
}

/** 보낸 쪽지의 수신 확인 한 줄. at 이 비었으면 아직 안 열었다 */
data class Ack(val name: String, val cc: Boolean, val at: String)
/** 보낸 쪽지의 수신 확인. recall 은 아직 안 연 사람이 있어 회수할 수 있는가 */
data class Acks(val list: List<Ack>, val recall: Boolean) {
    val read get() = list.count { it.at.isNotEmpty() }
}

val FILTERS = listOf("전체", "안 읽음", "첨부", "별표")
val SCOPES = listOf("내용", "제목", "발신자", "RAG")
/** 찾는 범위의 이름. 보낸 메시지함에서는 그 칸이 받는 사람이므로 「수신자」 */
fun scopeLabel(i: Int, box: String) = if (i == 2 && box == MessageSync.SENT) "수신자" else SCOPES[i]
/** SCOPES 의 「RAG」: 글자가 아니라 뜻이 가까운 메시지를 찾는다 — PC(꿀메신저PC)가 찾아 준다([MessageSync.meaning]) */
const val MEANING = 3

/** 화면 전체가 함께 쓰는 상태(액티비티에 하나) */
@HiltViewModel
class AppViewModel @Inject constructor(
    private val conn: Connection,
    private val sync: MessageSync,
    private val dao: MessageDao,
    private val pair: PairSettings,
    private val org: OrgStore,
    private val notifier: Notifier,
    private val contacts: ContactStore,
    private val fetcher: FileFetcher,
    private val body: com.yoshi0311.cooler.data.net.BodyStore,
    private val tt: com.yoshi0311.cooler.data.net.TimetableStore,
    private val tagStore: com.yoshi0311.cooler.data.net.TagStore,
    /** 에이전트 탭(PC 의 Claude Code) */
    val agent: com.yoshi0311.cooler.data.net.AgentLink,
    private val backup: com.yoshi0311.cooler.data.Backup,
    private val updater: com.yoshi0311.cooler.data.Updater,
    @dagger.hilt.android.qualifiers.ApplicationContext private val app: android.content.Context,
) : ViewModel() {
    val state: StateFlow<ConnState> = conn.state
    val serverUrl: StateFlow<String?> = pair.url
    val ended: StateFlow<Set<String>> = sync.ended

    private val _notices = Channel<String>(Channel.BUFFERED)
    /** 스낵바로 보여 줄 말 */
    val notices: Flow<String> = _notices.receiveAsFlow()

    val unreadCount = dao.unreadCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val total = dao.count().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val query = MutableStateFlow(InboxQuery())

    /** null 은 아직 읽는 중 */
    @OptIn(ExperimentalCoroutinesApi::class)
    val rows: StateFlow<List<MessageRow>?> = query
        .flatMapLatest { q ->
            if (q.scope != MEANING || q.text.isBlank()) { ragNote.value = ""; dao.rows(q.box, q.filter, q.scope, likeEscape(q.text), q.text.trim(), q.from, q.to) }
            else flow {
                delay(500)                                      // 치는 동안은 기다린다
                ragNote.value = "PC에 묻는 중…"
                val keys = try {
                    val (keys, left) = sync.meaning(q.box, q.text)
                    ragNote.value = if (left > 0) "PC가 쪽지를 읽어 두는 중 — ${left}통 남음 (그동안은 일부만 찾습니다)" else ""
                    keys
                } catch (e: RequestError) {
                    ragNote.value = "뜻 검색은 PC가 합니다 — " + (e.message ?: "PC에 묻지 못했습니다")
                    emptyList()
                }
                val rank = keys.withIndex().associate { it.value to it.index }
                emitAll(dao.rowsOf(q.box, keys).map { rows -> rows.sortedBy { rank[it.key] } })     // 가까운 것부터(거르기는 무시)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 목록에서 「더 보기」로 펼칠 본문 */
    suspend fun bodyOf(box: String, key: Long): String = dao.get(box, key)?.text.orEmpty()

    /** 뜻으로 찾기(PC 가 한다)의 형편 — 묻는 중·PC 가 아직 읽어 두는 중·못 물음. 빈 글자면 할 말 없음 */
    val ragNote = MutableStateFlow("")

    val refreshing = MutableStateFlow(false)
    val loadingOlder = MutableStateFlow(false)
    private var sentLoaded = false

    fun notify(text: String) { _notices.trySend(text) }

    fun onStart() {
        notifier.appVisible = true
        conn.connect()
        notifier.startIfWanted()
        // 화면을 꺼 둔 사이 연결이 소리 없이 죽어 있을 수 있다(핑으로 알아채려면 1분쯤 걸린다) → 열자마자 물어보고, 답이 없으면 바로 다시 붙는다
        viewModelScope.launch {
            when (conn.state.value) {
                ConnState.Retrying -> conn.reconnect()
                ConnState.Ready -> if (runCatching { kotlinx.coroutines.withTimeout(5_000) { sync.hello() } }.exceptionOrNull() is kotlinx.coroutines.TimeoutCancellationException) conn.reconnect()
                else -> {}
            }
        }
        // 시간표: 넣어 둔 것을 미리 열어 두고, 붙으면 조용히 달라진 것만 받는다 — 시간표 화면이 열리자마자 차 있게
        viewModelScope.launch {
            tt.open()
            runCatching { kotlinx.coroutines.withTimeout(20_000) { conn.state.first { it == ConnState.Ready } }; tt.refresh() }
        }
    }

    /** 알림(연결 유지)을 켰으면 화면을 떠나도 끊지 않는다 */
    fun onStop() {
        notifier.appVisible = false
        if (!notifier.keepAlive.value) conn.disconnect()
    }

    val keepAlive = notifier.keepAlive
    val showTitle = notifier.showTitle
    fun setKeepAlive(on: Boolean) = notifier.setKeepAlive(on)
    fun setShowTitle(on: Boolean) = notifier.setShowTitle(on)

    /** 에이전트 연동 링크(cooler://agent?k=…) */
    fun agentPair(link: String) = notify(agent.pair(link))

    /** 에이전트 알림을 눌러 들어왔다 → 에이전트 탭으로 */
    val openAgent = MutableStateFlow(false)

    /** 알림을 눌러 들어왔을 때 열 받은 쪽지 번호 */
    val openRequest = MutableStateFlow<Long?>(null)
    /** 연결 유지 알림의 채널(설정에서 그 알림을 끄는 화면을 열 때 쓴다) */
    val linkChannel get() = notifier.linkChannel
    /** 알림의 「회신」을 눌렀다 → 그 쪽지의 회신 쓰기 화면을 연다 */
    val replyRequest = MutableStateFlow<Long?>(null)

    /** 연동 링크를 받아 저장하고 곧바로 붙는다. 링크가 틀리면 false */
    fun pairWith(link: String): Boolean {
        val parsed = parsePairLink(link)
        if (parsed == null) {
            notify("연동 링크가 아닙니다")
            return false
        }
        pair.save(parsed)
        sentLoaded = false
        conn.reconnect()
        notify("PC와 연동되었습니다")
        return true
    }

    fun unpair() {
        pair.clear()
        conn.reconnect()
        notify("연동을 해제했습니다")
    }

    fun clearAll() {
        viewModelScope.launch {
            sync.clearAll()
            sentLoaded = false
            notify("폰에 저장된 메시지를 모두 지웠습니다")
        }
    }

    fun selectBox(box: String) {
        query.value = query.value.copy(box = box)
        if (box == MessageSync.SENT && !sentLoaded && state.value == ConnState.Ready) {
            sentLoaded = true
            viewModelScope.launch {
                try { sync.refreshSent() } catch (e: RequestError) { sentLoaded = false; notify(e.message ?: "불러오지 못했습니다") }
            }
        }
    }

    /** 당겨서 새로고침 */
    fun refresh() {
        if (refreshing.value) return
        val box = query.value.box
        refreshing.value = true
        viewModelScope.launch {
            try {
                if (box == MessageSync.SENT) { sync.refreshSent(); sentLoaded = true } else sync.hello()
            } catch (e: RequestError) {
                notify(e.message ?: "불러오지 못했습니다")
            } finally {
                refreshing.value = false
            }
        }
    }

    /** 목록 맨 아래에 닿았을 때. 연결이 없으면 조용히 넘어간다 */
    fun loadOlder() {
        val box = query.value.box
        if (loadingOlder.value || state.value != ConnState.Ready || box in ended.value) return
        loadingOlder.value = true
        viewModelScope.launch {
            try { sync.loadOlder(box) } catch (e: RequestError) { notify(e.message ?: "불러오지 못했습니다") } finally { loadingOlder.value = false }
        }
    }

    val orgGroups = org.groups
    val orgCollapsed = org.collapsed
    val orgRefreshing = MutableStateFlow(false)
    fun toggleOrgGroup(path: String) = org.toggleCollapsed(path)

    // ── 교사 태그(docs/tags.md) ──
    val tags = tagStore.tags
    val tagMode = tagStore.mode
    /** 조직도 탭에서 켜 둔 태그(누른 차례). 고르기 화면은 저마다 따로 둔다 */
    val orgTagSel = MutableStateFlow<List<String>>(emptyList())
    private var dupFor: List<com.yoshi0311.cooler.data.net.OrgGroup>? = null
    private var dups = emptySet<String>()

    /** 태그에 적는 교사 열쇠: 이름. 조직도에 같은 이름이 둘 이상이면 이름|직위 (직위는 해마다 바뀌어 늘 쓰지는 않는다) */
    fun tagKey(p: Person): String {
        val g = org.groups.value
        if (g !== dupFor) {
            dupFor = g
            dups = g.flatMap { it.people }.distinctBy { it.id }.groupBy { it.name }.filterValues { it.size > 1 }.keys
        }
        return if (p.name in dups) p.id else p.name
    }

    /** 태그를 가진 사람들(조직도에 지금 있는 사람만) */
    fun tagPeople(name: String): List<Person> {
        val m = tags.value.firstOrNull { it.name == name }?.members ?: return emptyList()
        return org.groups.value.flatMap { it.people }.distinctBy { it.id }.filter { tagKey(it) in m }
    }

    fun addTag(name: String) = tagStore.add(name)
    fun setTag(name: String, people: List<Person>, on: Boolean) = tagStore.set(name, people.map(::tagKey), on)
    fun renameTag(old: String, new: String): Boolean =
        tagStore.rename(old, new).also { ok -> if (ok) orgTagSel.value = orgTagSel.value.map { if (it == old) new.trim() else it } }
    fun deleteTag(name: String) { tagStore.delete(name); orgTagSel.value = orgTagSel.value - name }
    fun cycleTagMode() = tagStore.cycleMode()
    var orgScroll: Pair<Int, Int>
        get() = org.scroll
        set(v) { org.scroll = v }

    val contactInfo = contacts.contacts
    val contactPending = contacts.pending
    val extPrefix = contacts.prefix
    fun setExtPrefix(text: String) = contacts.setPrefix(text)
    fun contactCandidates(name: String) = contacts.candidates(name)
    fun resolveContact(c: PendingContact, who: Person?) = contacts.resolve(c, who)
    fun importContacts(uri: Uri) { viewModelScope.launch { notify(contacts.importFrom(uri)) } }
    fun clearContacts() { contacts.clear(); notify("연락처를 모두 지웠습니다") }

    /** 앱 업데이트: 누를 때만 묻는다. 새 판이 있으면 newRelease 에 실어 확인 창을 띄운다 */
    val newRelease = MutableStateFlow<com.yoshi0311.cooler.data.Release?>(null)
    val updating = MutableStateFlow(false)
    fun checkUpdate() = runUpdate { updater.check()?.also { newRelease.value = it } ?: notify("최신 판입니다 (${com.yoshi0311.cooler.BuildConfig.VERSION_NAME})") }
    fun installUpdate(r: com.yoshi0311.cooler.data.Release) = runUpdate { newRelease.value = null; updater.install(r)?.let { notify(it) } }
    private fun runUpdate(block: () -> Unit) {
        if (updating.value) return
        updating.value = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching(block).onFailure { notify("업데이트 확인 실패: ${it.message}") }
            updating.value = false
        }
    }

    /** 자료 내보내기(쪽지 DB·설정·연락처 — 열쇠는 빼고) */
    fun exportData(uri: Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            notify(runCatching { app.contentResolver.openOutputStream(uri)!!.use { backup.export(it) } }
                .fold({ "자료를 내보냈습니다. 쪽지 본문이 들어 있으니 둘 곳에 유의해 주세요" }, { "내보내지 못했습니다: ${it.message}" }))
        }
    }

    /** 자료 들여오기. 갈아 끼운 뒤 앱을 다시 켠다(열려 있던 DB·설정을 버리려고) */
    fun importData(uri: Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val err = runCatching { app.contentResolver.openInputStream(uri)!!.use { backup.import(it) } }.getOrElse { "들여오지 못했습니다: ${it.message}" }
            if (err != null) { notify(err); return@launch }
            app.startActivity(android.content.Intent(app, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    /** 그 사람에게 걸 수 있는 번호들: 개인 번호, 직통(내선 앞 번호 + 내선). 내선은 가져온 것이 조직도 것보다 먼저다 */
    fun phoneOf(p: Person): String = contactInfo.value[p.id]?.phone.orEmpty()
    fun extOf(p: Person): String = contactInfo.value[p.id]?.ext.orEmpty().ifBlank { p.ext }
    fun dutyOf(p: Person): String = contactInfo.value[p.id]?.duty.orEmpty()
    fun directOf(p: Person): String = if (extOf(p).isBlank() || extPrefix.value.isBlank()) "" else extPrefix.value.trim() + extOf(p)

    /** 첨부 받기 상태. 열쇠는 [FileFetcher.id] */
    val fetches = fetcher.states

    /**
     * 첨부 줄을 눌렀다: 받는 중이면 취소, 받아 둔 것이면 열기, 아니면 받기(이어받기).
     * true 를 돌려주면 이동통신망이라 먼저 물어봐야 한다 — 그러라고 하면 sure = true 로 다시 부른다.
     */
    fun tapFile(box: String, key: Long, i: Int, size: Long?, sure: Boolean = false): Boolean {
        val id = FileFetcher.id(box, key, i)
        when (fetches.value[id]) {
            is Fetch.Running -> fetcher.cancel(id)
            is Fetch.Done -> fetcher.open(id)?.let(::notify)
            else -> {
                if (!sure && (size == null || size > 1_000_000) && fetcher.metered()) return true
                fetcher.start(box, key, i)
            }
        }
        return false
    }

    /** 읽기 화면: 서식(HTML) 보기를 켰는가, 글씨 배율 */
    val bodyHtml = body.html
    val bodyScale = body.scale
    fun setBodyHtml(on: Boolean) = body.setHtml(on)
    fun stepBodyScale(up: Boolean) = body.step(up)
    suspend fun bodyHtmlOf(box: String, key: Long): String = body.load(box, key)
    fun cachedBodyHtml(box: String, key: Long): String? = body.cached(box, key)

    /** 폰에 넣어 둔 시간표(전원 · 전 주). 화면은 이것으로 바로 그린다 */
    val ttBook = tt.book
    /** 시간표를 PC 에 물어 달라진 것만 받는다. 실패는 [RequestError] — 넣어 둔 것은 남는다 */
    suspend fun refreshTimetable() = tt.refresh()

    /** 시간표 화면에 올린 사람들 */
    val ttPeople = MutableStateFlow<List<Person>>(emptyList())
    val ttNames = contacts.ttNames
    fun setTtName(id: String, name: String?) = contacts.setTtName(id, name)

    /** 조직도 새로 받기. quiet 는 화면이 알아서 부르는 것(10분마다) — 돌림 표시도 실패 안내도 없다 */
    fun refreshOrg(quiet: Boolean) {
        if (orgRefreshing.value) return
        if (!quiet) orgRefreshing.value = true
        viewModelScope.launch {
            try { org.refresh() } catch (e: RequestError) { if (!quiet) notify(e.message ?: "불러오지 못했습니다") } finally { orgRefreshing.value = false }
        }
    }

    // ponytail: 쓰던 글은 앱이 살아 있는 동안만 남는다. 앱이 죽어도 남기려면 prefs 에 적는다
    val draft = MutableStateFlow<Draft?>(null)
    val sending = MutableStateFlow(false)
    private var sendId: String? = null      // 답을 못 들은 발송은 같은 id 로 다시 보낸다(PC 가 두 번 보내지 않게)

    /** 쓰기 화면을 열기 전에 부른다. 새 메시지는 쓰던 글이 있으면 이어 쓴다(받는 사람만 바꿈) */
    fun startCompose(mode: String, orig: MessageEntity? = null, to: Person? = null) {
        val d = draft.value
        if (mode == Draft.SEND && d?.mode == Draft.SEND && (d.body.isNotBlank() || d.title.isNotBlank() || to == null)) {
            if (to != null) addPerson(to, cc = false)
            return
        }
        val title = when (mode) {
            Draft.REPLY -> "RE: " + orig?.title.orEmpty()
            Draft.FORWARD -> "FW: " + orig?.title.orEmpty()
            else -> ""
        }
        draft.value = Draft(mode, orig, listOfNotNull(to), title = title.take(TITLE_MAX))
        sendId = null
    }

    /** 조직도에서 여러 명을 골라 쓰기 시작 */
    fun startComposeTo(list: List<Person>) {
        list.forEachIndexed { i, p -> if (i == 0) startCompose(Draft.SEND, to = p) else addPerson(p, cc = false) }
    }

    fun editDraft(change: (Draft) -> Draft) {
        draft.value = draft.value?.let(change)
        sendId = null
    }

    /** 받는 사람 고르기 화면이 어느 칸을 채우는 중인가 */
    var pickingCc = false

    /** 받는사람(또는 참조)에 더한다. 이미 어느 칸에든 있는 사람은 그 칸으로 옮긴다 */
    fun addPerson(p: Person, cc: Boolean) = editDraft { d ->
        val same = { x: Person -> x.id == p.id }
        val tos = d.tos.filterNot(same)
        val ccs = d.ccs.filterNot(same)
        if (cc) d.copy(tos = tos, ccs = ccs + p) else d.copy(tos = tos + p, ccs = ccs)
    }

    /** 고르기 화면의 「완료」: 그 칸을 고른 사람들로 바꾼다. 다른 칸에 있던 같은 사람은 뺀다 */
    fun setPeople(list: List<Person>, cc: Boolean) = editDraft { d ->
        val ids = list.map { it.id }.toSet()
        if (cc) d.copy(tos = d.tos.filterNot { it.id in ids }, ccs = list) else d.copy(tos = list, ccs = d.ccs.filterNot { it.id in ids })
    }

    /** 여러 명을 받는사람(또는 참조) 끝에 더한다. 이미 받는사람·참조 어디에든 든 사람은 건너뛴다 */
    fun addPeople(list: List<Person>, cc: Boolean) = editDraft { d ->
        val have = (d.tos + d.ccs).map { it.id }.toSet()
        val add = list.filter { it.id !in have }.distinctBy { it.id }
        if (cc) d.copy(ccs = d.ccs + add) else d.copy(tos = d.tos + add)
    }

    fun removePerson(p: Person) = editDraft { d -> d.copy(tos = d.tos - p, ccs = d.ccs - p) }

    /** 보낸다. 끝나면 done(실패 사유 또는 null). 성공하면 쓰던 글을 비우고 보낸함을 새로 받는다 */
    fun send(done: (String?) -> Unit) {
        val d = draft.value ?: return
        if (sending.value) return
        sending.value = true
        val id = sendId ?: UUID.randomUUID().toString().also { sendId = it }
        val fields = buildMap<String, Any?> {
            put("title", d.title.trim())
            put("body", d.body)
            if (d.mode != Draft.SEND) put("key", d.orig?.key)
            if (d.mode != Draft.REPLY) {
                // 한 명·참조 없음은 옛 꼴(to·dept) 그대로. 여럿이면 tos·ccs — 이를 모르는 PC 는 거절한다(일부에게만 가는 일이 없게)
                if (d.tos.size == 1 && d.ccs.isEmpty()) { put("to", d.tos[0].name); put("dept", d.tos[0].dept) }
                else { put("tos", people(d.tos)); if (d.ccs.isNotEmpty()) put("ccs", people(d.ccs)) }
            }
        }
        viewModelScope.launch {
            try {
                conn.request(d.mode, fields, id)
                draft.value = null
                sendId = null
                notify("보냈습니다")
                done(null)
                runCatching { sync.refreshSent() }
            } catch (e: RequestError) {
                if (e.fromPc) sendId = null       // PC 가 거절했다 — 같은 id 로는 같은 거절만 돌아온다
                done(e.message ?: "보내지 못했습니다")
            } finally {
                sending.value = false
            }
        }
    }

    /**
     * 목록에서 밀어 전달. 받은 쪽지는 PC 가 쿨메신저의 전달로 보낸다(첨부도 함께 간다).
     * ponytail: 보낸 쪽지는 PC 에 전달하는 길이 없어 원문을 붙인 새 메시지로 쓴다 — 첨부는 따라가지 않는다
     */
    fun startForward(box: String, key: Long, then: () -> Unit) {
        viewModelScope.launch {
            val m = dao.get(box, key) ?: return@launch
            if (box == MessageSync.RECV) startCompose(Draft.FORWARD, orig = m)
            else {
                draft.value = Draft(Draft.SEND, title = ("FW: " + m.title).take(TITLE_MAX), body = "\n\n----- 보낸글 ${m.at} -----\n${m.text}")
                sendId = null
            }
            then()
        }
    }

    private fun people(list: List<Person>) = JSONArray(list.map { JSONObject().put("to", it.name).put("dept", it.dept) })

    /** 목록에서 밀어 회신: 그 쪽지를 읽어 회신 글을 시작하고 then(쓰기 화면 열기) */
    fun startReply(key: Long, then: () -> Unit) {
        viewModelScope.launch {
            val m = dao.get(MessageSync.RECV, key) ?: return@launch
            startCompose(Draft.REPLY, orig = m)
            then()
        }
    }

    /** 알림의 「회신」: 그 알림을 치우고 회신 글을 시작한다 */
    fun replyFromNotice(key: Long, then: () -> Unit) {
        notifier.dismiss(key)
        startReply(key, then)
    }

    /** 보낸 쪽지를 누가 열었나 — PC 가 쿨메신저 보낸함의 수신 확인 기록을 읽어 준다. 실패는 [RequestError] */
    suspend fun acksOf(key: Long): Acks {
        val f = conn.request("acks", mapOf("key" to key)).first()
        val arr = f.optJSONArray("list") ?: JSONArray()
        val list = (0 until arr.length()).map { i -> arr.getJSONObject(i).let { Ack(it.optString("name"), it.optBoolean("cc"), it.optString("at")) } }
        return Acks(list, f.optBoolean("recall", list.any { it.at.isEmpty() })).also { markUnread(key, it.recall) }
    }

    /** 보낸 쪽지 가운데 아직 안 연 사람이 있는 것 — 목록의 「미확인」. PC 에 물어 본 것만 안다(폰에 남지 않는다) */
    val unreadSent = MutableStateFlow<Set<Long>>(emptySet())

    private fun markUnread(key: Long, unread: Boolean) {
        unreadSent.value = if (unread) unreadSent.value + key else unreadSent.value - key
    }

    /** 보낸메시지 목록에 보이는 쪽지들의 수신 확인을 PC 에 묻는다. PC 가 없으면 그대로 둔다 */
    suspend fun checkSent(keys: List<Long>) {
        if (keys.isEmpty()) return
        val f = try {
            conn.request("unread_sent", mapOf("keys" to JSONArray(keys))).first()
        } catch (e: RequestError) {
            return
        }
        val arr = f.optJSONArray("keys") ?: JSONArray()
        val unread = (0 until arr.length()).map { arr.getLong(it) }.toSet()
        unreadSent.value = unreadSent.value - keys.toSet() + unread
    }

    val recalling = MutableStateFlow(false)

    /** 보낸 쪽지 회수 — PC 가 쿨메신저의 「회수」를 누른다. 되면 폰에서도 지우고 done(null), 안 되면 done(까닭) */
    fun recall(key: Long, done: (String?) -> Unit) {
        if (recalling.value) return
        recalling.value = true
        viewModelScope.launch {
            try {
                val f = conn.request("recall", mapOf("key" to key)).first()
                dao.hide(MessageSync.SENT, key)
                markUnread(key, false)
                notify(f.optString("note").ifBlank { "발송을 취소했습니다" })
                done(null)
            } catch (e: RequestError) {
                done(e.message ?: "발송을 취소하지 못했습니다")
            } finally {
                recalling.value = false
            }
        }
    }

    fun deleteLocal(box: String, key: Long) {
        viewModelScope.launch { dao.hide(box, key); notify("폰에서 지웠습니다 (쿨메신저에는 그대로 있습니다)") }
    }

    /** 쪽지의 보낸사람(`이름:담당(아이디)`)을 조직도에서 찾는다. 없으면 이름·담당만 아는 사람 */
    fun personOf(sender: String): Person {
        val name = nameOf(sender)
        val role = roleOf(sender)
        val all = org.groups.value.flatMap { it.people }.filter { it.name == name }
        return all.firstOrNull { it.role == role } ?: all.firstOrNull() ?: Person(name, role, "", "", "?", "")
    }

    fun message(box: String, key: Long): Flow<MessageEntity?> = dao.one(box, key)
    fun markRead(box: String, key: Long) {
        if (box == MessageSync.RECV) notifier.dismiss(key)
        viewModelScope.launch { dao.markRead(box, key) }
    }
    fun toggleStar(box: String, key: Long) { viewModelScope.launch { dao.toggleStar(box, key) } }
}
