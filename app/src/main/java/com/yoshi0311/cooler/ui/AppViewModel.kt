package com.yoshi0311.cooler.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yoshi0311.cooler.data.MessageDao
import com.yoshi0311.cooler.data.MessageEntity
import com.yoshi0311.cooler.data.MessageRow
import com.yoshi0311.cooler.data.PairSettings
import com.yoshi0311.cooler.data.likeEscape
import com.yoshi0311.cooler.data.net.ConnState
import com.yoshi0311.cooler.data.net.Connection
import com.yoshi0311.cooler.data.net.MessageSync
import com.yoshi0311.cooler.data.net.RequestError
import com.yoshi0311.cooler.data.parsePairLink
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 메시지함의 고른 것들 */
data class InboxQuery(val box: String = MessageSync.RECV, val filter: Int = 0, val scope: Int = 0, val text: String = "")

val FILTERS = listOf("전체 메시지", "안 읽음", "첨부 있음", "별표")
val SCOPES = listOf("내용", "제목", "보낸사람")

/** 화면 전체가 함께 쓰는 상태(액티비티에 하나) */
@HiltViewModel
class AppViewModel @Inject constructor(
    private val conn: Connection,
    private val sync: MessageSync,
    private val dao: MessageDao,
    private val pair: PairSettings,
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
        .flatMapLatest { q -> dao.rows(q.box, q.filter, q.scope, likeEscape(q.text)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val refreshing = MutableStateFlow(false)
    val loadingOlder = MutableStateFlow(false)
    private var sentLoaded = false

    fun notify(text: String) { _notices.trySend(text) }

    fun onStart() = conn.connect()
    fun onStop() = conn.disconnect()

    /** 짝짓기 링크를 받아 저장하고 곧바로 붙는다. 링크가 틀리면 false */
    fun pairWith(link: String): Boolean {
        val parsed = parsePairLink(link)
        if (parsed == null) {
            notify("짝짓기 링크가 아닙니다")
            return false
        }
        pair.save(parsed)
        sentLoaded = false
        conn.reconnect()
        notify("PC와 짝지어졌습니다")
        return true
    }

    fun unpair() {
        pair.clear()
        conn.reconnect()
        notify("짝을 풀었습니다")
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

    fun message(box: String, key: Long): Flow<MessageEntity?> = dao.one(box, key)
    fun markRead(box: String, key: Long) { viewModelScope.launch { dao.markRead(box, key) } }
    fun toggleStar(box: String, key: Long) { viewModelScope.launch { dao.toggleStar(box, key) } }
}
