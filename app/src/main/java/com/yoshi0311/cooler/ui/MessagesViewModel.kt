package com.yoshi0311.cooler.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yoshi0311.cooler.data.MessageDao
import com.yoshi0311.cooler.data.MessageEntity
import com.yoshi0311.cooler.data.MessageRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import com.yoshi0311.cooler.data.likeEscape
import com.yoshi0311.cooler.data.net.ConnState
import com.yoshi0311.cooler.data.net.Fetch
import com.yoshi0311.cooler.data.net.FileFetcher
import com.yoshi0311.cooler.data.net.Connection
import com.yoshi0311.cooler.data.net.MessageSync
import com.yoshi0311.cooler.data.net.Notifier
import com.yoshi0311.cooler.data.net.RequestError
import com.yoshi0311.cooler.data.net.Survey
import com.yoshi0311.cooler.data.net.SurveyQ
import com.yoshi0311.cooler.data.net.surveyOf
import com.yoshi0311.cooler.data.net.toggled
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray
import javax.inject.Inject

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

/**
 * 설문 화면의 상태(설문 알림 쪽지 key 하나). survey 가 null 이면 아직 못 읽었다 — busy 면 PC 에 묻는 중, 아니면 note 가 까닭.
 * picks 는 지금 화면에서 골라 둔 보기들(아직 안 낸 것)
 */
data class SurveyUi(val key: Long, val survey: Survey? = null, val picks: Set<Long> = emptySet(), val busy: Boolean = false, val note: String = "")

val FILTERS = listOf("전체", "안 읽음", "첨부", "별표")
val SCOPES = listOf("내용", "제목", "발신자", "RAG")
/** 찾는 범위의 이름. 보낸 메시지함에서는 그 칸이 받는 사람이므로 「수신자」 */
fun scopeLabel(i: Int, box: String) = if (i == 2 && box == MessageSync.SENT) "수신자" else SCOPES[i]
/** SCOPES 의 「RAG」: 글자가 아니라 뜻이 가까운 메시지를 찾는다 — PC(꿀메신저PC)가 찾아 준다([MessageSync.meaning]) */
const val MEANING = 3

/** 메시지함(목록)과 쪽지 읽기 화면의 상태 */
@HiltViewModel
class MessagesViewModel @Inject constructor(
    private val conn: Connection,
    private val sync: MessageSync,
    private val dao: MessageDao,
    private val notifier: Notifier,
    private val fetcher: FileFetcher,
    private val body: com.yoshi0311.cooler.data.net.BodyStore,
    private val notices: Notices,
    private val tasks: TaskQueue,
) : ViewModel() {
    val state: StateFlow<ConnState> = conn.state
    val ended: StateFlow<Set<String>> = sync.ended

    fun notify(text: String) = notices.say(text)

    /** PC 쿨메신저에서 아직 안 읽은(상대에게 수신 확인이 안 간) 받은 쪽지 번호 */
    val pcUnread: StateFlow<List<Long>> = sync.pcUnreadKeys
    /** 그 가운데 폰에서도 아직 안 읽은 것의 수(수신 처리 확인 창에 적는다) */
    suspend fun phoneUnreadAmong(keys: List<Long>) = sync.phoneUnreadAmong(keys)
    /** 수신 처리 확인 창에 늘어놓을 줄(폰에 있는 것만) */
    suspend fun recvRows(keys: List<Long>) = sync.recvRows(keys)

    /** 받은 쪽지들을 수신 처리한다 — 대기열에 맡긴다(옛것부터) */
    fun markReadOnPc(keys: List<Long>) {
        if (keys.isNotEmpty()) tasks.add(TaskQueue.Read(keys.sorted()))
    }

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

    fun selectBox(box: String) {
        query.value = query.value.copy(box = box)
        if (box == MessageSync.SENT && !sync.sentLoaded && state.value == ConnState.Ready) {
            sync.sentLoaded = true
            viewModelScope.launch {
                try { sync.refreshSent() } catch (e: RequestError) { sync.sentLoaded = false; notify(e.message ?: "불러오지 못했습니다") }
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
                if (box == MessageSync.SENT) { sync.refreshSent(); sync.sentLoaded = true } else sync.hello()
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

    /** 설문 화면(한 번에 한 설문). 폰에 남기지 않는다 — 열 때마다 PC 가 쿨메신저에서 읽어 준다 */
    val surveyUi = MutableStateFlow<SurveyUi?>(null)

    /** 설문 알림 쪽지 key 의 설문을 PC 에 청한다. 이미 읽었거나 묻는 중이면 그대로 둔다(force 면 다시 읽는다 — 골라 둔 것은 버린다) */
    fun openSurvey(key: Long, force: Boolean = false) {
        val cur = surveyUi.value?.takeIf { it.key == key }
        if (cur?.busy == true || (!force && cur?.survey != null)) return
        surveyUi.value = SurveyUi(key, busy = true)
        surveyAsk(key, "survey", emptyMap(), null)
    }

    /** 보기 하나를 눌렀다 */
    fun pickSurvey(q: SurveyQ, id: Long) {
        val cur = surveyUi.value ?: return
        if (cur.busy || cur.survey?.open != true) return
        surveyUi.value = cur.copy(picks = toggled(cur.picks, q, id), note = "")
    }

    /** 고른 대로 낸다 — PC 가 쿨메신저에서 그 보기들을 고르고 「설문완료」를 누른다. 쿨메신저가 안 받아 주면 그 안내 글이 note 로 온다 */
    fun answerSurvey() {
        val cur = surveyUi.value ?: return
        val s = cur.survey ?: return
        if (cur.busy || !s.open) return
        s.problem(cur.picks)?.let { surveyUi.value = cur.copy(note = it); return }
        surveyUi.value = cur.copy(busy = true, note = "")
        surveyAsk(cur.key, "survey_answer", mapOf("picks" to JSONArray(cur.picks.toList())), "설문에 응답했습니다")
    }

    /** 낸 답을 물린다 — PC 가 쿨메신저의 「설문 취소」를 누른다. 다시 낼 수 있는 상태로 돌아온다 */
    fun cancelSurvey() {
        val cur = surveyUi.value ?: return
        if (cur.busy || cur.survey?.done != true) return
        surveyUi.value = cur.copy(busy = true, note = "")
        surveyAsk(cur.key, "survey_cancel", emptyMap(), "응답을 취소했습니다")
    }

    /** 설문 요청 셋은 모두 설문의 새 모습(`survey`)으로 답한다. 실패하면 화면은 그대로 두고 까닭만 적는다 */
    private fun surveyAsk(key: Long, t: String, more: Map<String, Any?>, said: String?) {
        viewModelScope.launch {
            try {
                val s = surveyOf(conn.request(t, mapOf("key" to key) + more).first())
                if (surveyUi.value?.key == key) surveyUi.value = SurveyUi(key, s, s.picked)
                said?.let(::notify)
            } catch (e: RequestError) {
                val cur = surveyUi.value
                if (cur?.key == key) surveyUi.value = cur.copy(busy = false, note = e.message ?: "PC에 묻지 못했습니다")
            }
        }
    }

    fun deleteLocal(box: String, key: Long) {
        viewModelScope.launch { dao.hide(box, key); notify("폰에서 지웠습니다 (쿨메신저에는 그대로 있습니다)") }
    }

    fun message(box: String, key: Long): Flow<MessageEntity?> = dao.one(box, key)
    fun markRead(box: String, key: Long) {
        if (box == MessageSync.RECV) notifier.dismiss(key)
        viewModelScope.launch { dao.markRead(box, key) }
    }
    fun toggleStar(box: String, key: Long) { viewModelScope.launch { dao.toggleStar(box, key) } }
}
