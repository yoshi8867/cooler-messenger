package com.yoshi0311.cooler.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import com.yoshi0311.cooler.data.net.AgentLink
import com.yoshi0311.cooler.data.net.FxFile
import com.yoshi0311.cooler.data.net.uriMeta
import dagger.hilt.android.qualifiers.ApplicationContext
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
    /** 붙인 파일. 전달은 원문의 첨부가 따로 따라간다 */
    val files: List<Att> = emptyList(),
) {
    companion object { const val SEND = "send"; const val REPLY = "reply"; const val FORWARD = "forward" }
}

/**
 * 쓰는 글에 붙인 파일. 폰 파일은 주소만 쥐고 있다가 보내기를 누른 뒤에 읽어 올린다(그때의 내용이 간다).
 * PC 파일은 에이전트 기본 폴더에서 본 자리(dir 은 상대 경로). size 는 고를 때의 바이트(모르면 -1)
 */
sealed class Att {
    abstract val name: String
    abstract val size: Long
    data class Phone(val uri: String, override val name: String, override val size: Long) : Att()
    data class Pc(val dir: String, override val name: String, override val size: Long) : Att()
}

/** 한 통에 붙이는 파일 합계 한도(PC 의 ATT_MAX), 파일 수 한도(ATT_N) */
const val ATT_MAX = 50L * 1024 * 1024
const val ATT_N = 20

/** 쓰기 화면(새 메시지·회신·전달)의 상태 — 쓰던 글은 다른 화면에서 시작해 이 화면에서 잇는다 */
@HiltViewModel
class ComposeViewModel @Inject constructor(
    private val conn: Connection,
    private val sync: MessageSync,
    private val dao: MessageDao,
    private val notifier: Notifier,
    private val notices: Notices,
    private val queue: TaskQueue,
    private val link: AgentLink,
    @ApplicationContext private val app: Context,
) : ViewModel() {
    fun notify(text: String) = notices.say(text)

    // ponytail: 쓰던 글은 앱이 살아 있는 동안만 남는다. 앱이 죽어도 남기려면 prefs 에 적는다
    val draft = MutableStateFlow<Draft?>(null)
    private var sendId: String? = null      // 답을 못 들은 발송은 같은 id 로 다시 보낸다(PC 가 두 번 보내지 않게)

    /** 쓰기 화면을 열기 전에 부른다. 새 메시지는 쓰던 글이 있으면 이어 쓴다(받는 사람만 바꿈) */
    fun startCompose(mode: String, orig: MessageEntity? = null, to: Person? = null) {
        val d = draft.value
        if (mode == Draft.SEND && d?.mode == Draft.SEND && (d.body.isNotBlank() || d.title.isNotBlank() || d.files.isNotEmpty() || to == null)) {
            if (to != null) addPerson(to, cc = false)
            return
        }
        val title = when (mode) {
            Draft.REPLY -> "RE: " + orig?.title.orEmpty()
            Draft.FORWARD -> "FW: " + orig?.title.orEmpty()
            else -> ""
        }
        d?.files?.forEach { if (it is Att.Phone) release(it.uri) }       // 버리는 글에 붙였던 폰 파일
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

    /** 에이전트 연동·잠금 — 파일 붙이기는 에이전트 속봉투로 한다 */
    val agentPaired = link.paired
    val agentLocked = link.locked
    fun agentUnlocked() = link.unlocked()

    /** 폰에서 고른 파일들을 붙인다. 읽을 권한을 붙잡아 둔다(보낼 때 읽는다) */
    fun addPhoneFiles(uris: List<Uri>) = viewModelScope.launch {
        val add = uris.mapNotNull { u ->
            runCatching { app.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val (name, size) = uriMeta(app, u)
            when {
                size > AgentLink.UP_MAX -> { notify("${name.ifEmpty { "파일" }}: 폰 파일은 ${AgentLink.UP_MAX / (1024 * 1024)}MB 까지 붙일 수 있습니다"); release(u.toString()); null }
                else -> Att.Phone(u.toString(), name.ifEmpty { "파일" }, size)
            }
        }
        addFiles(add)
    }

    /** PC 파일 화면에서 고른 것들을 붙인다 */
    fun addPcFiles(list: List<FxFile>) = addFiles(list.map { Att.Pc(it.dir, it.name, it.size) })

    private fun addFiles(add: List<Att>) {
        val d = draft.value ?: return
        val have = d.files
        val fresh = add.filter { a -> have.none { it == a } }
        val room = fresh.take((ATT_N - have.size).coerceAtLeast(0))
        if (room.size < fresh.size) notify("파일은 ${ATT_N}개까지 붙일 수 있습니다")
        val total = (have + room).sumOf { it.size.coerceAtLeast(0) }
        if (total > ATT_MAX) {
            notify("붙이는 파일은 합쳐서 ${ATT_MAX / (1024 * 1024)}MB 까지입니다")
            room.forEach { if (it is Att.Phone) release(it.uri) }
            return
        }
        editDraft { it.copy(files = it.files + room) }
    }

    fun removeFile(a: Att) {
        if (a is Att.Phone) release(a.uri)
        editDraft { it.copy(files = it.files - a) }
    }

    private fun release(uri: String) {
        runCatching { app.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** 보낸다 — 대기열([TaskQueue])에 맡기고 쓰던 글을 비운다(쓰기 화면은 닫힌다). 실패하면 대기열이 글을 쥐고 「다시 쓰기」를 띄운다 */
    fun send() {
        val d = draft.value ?: return
        val id = sendId ?: UUID.randomUUID().toString()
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
        queue.add(TaskQueue.Send(d, fields, id))
        draft.value = null
        sendId = null
    }

    /** 보내지 못한 글을 되살린다(대기열의 「다시 쓰기」). 쓰던 다른 글이 있으면 덮지 않고 false */
    fun restore(f: TaskQueue.Failed): Boolean {
        val d = draft.value
        if (d != null && (d.body.isNotBlank() || d.title.isNotBlank() || d.tos.isNotEmpty() || d.files.isNotEmpty())) return false
        draft.value = f.draft
        sendId = f.id
        return true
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
                draft.value?.files?.forEach { if (it is Att.Phone) release(it.uri) }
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
