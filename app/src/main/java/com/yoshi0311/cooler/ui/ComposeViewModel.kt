package com.yoshi0311.cooler.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yoshi0311.cooler.data.MessageDao
import com.yoshi0311.cooler.data.MessageEntity
import kotlinx.coroutines.flow.map
import com.yoshi0311.cooler.data.net.Connection
import com.yoshi0311.cooler.data.net.MessageSync
import com.yoshi0311.cooler.data.net.Notifier
import com.yoshi0311.cooler.data.net.Person
import com.yoshi0311.cooler.data.net.RequestError
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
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

/** 쓰기 화면(새 메시지·회신·전달)의 상태 — 쓰던 글은 다른 화면에서 시작해 이 화면에서 잇는다 */
@HiltViewModel
class ComposeViewModel @Inject constructor(
    private val conn: Connection,
    private val sync: MessageSync,
    private val dao: MessageDao,
    private val notifier: Notifier,
    private val notices: Notices,
) : ViewModel() {
    fun notify(text: String) = notices.say(text)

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
}
