package com.yoshi0311.cooler.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yoshi0311.cooler.data.MessageDao
import com.yoshi0311.cooler.data.PairSettings
import kotlinx.coroutines.flow.flow
import com.yoshi0311.cooler.data.net.ConnState
import com.yoshi0311.cooler.data.net.Connection
import com.yoshi0311.cooler.data.net.MessageSync
import com.yoshi0311.cooler.data.net.Notifier
import com.yoshi0311.cooler.data.pairLinkProblem
import com.yoshi0311.cooler.data.parsePairLink
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 앱 뼈대의 상태(액티비티에 하나): PC 와의 연결·연동, 스낵바, 알림을 눌러 들어온 길 */
@HiltViewModel
class AppViewModel @Inject constructor(
    private val conn: Connection,
    private val sync: MessageSync,
    private val dao: MessageDao,
    private val pair: PairSettings,
    private val notifier: Notifier,
    private val tt: com.yoshi0311.cooler.data.net.TimetableStore,
    private val agent: com.yoshi0311.cooler.data.net.AgentLink,
    private val bus: Notices,
    /** 발송·수신 처리 대기열 — 뼈대가 떠 있는 표시로 보여 준다 */
    val tasks: TaskQueue,
) : ViewModel() {
    val state: StateFlow<ConnState> = conn.state
    val serverUrl: StateFlow<String?> = pair.url

    /** 스낵바로 보여 줄 말 */
    val notices: Flow<String> = bus.flow
    fun notify(text: String) = bus.say(text)

    val unreadCount = dao.unreadCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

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

    /** 알림(연결 유지)을 켰으면 화면을 떠나도 끊지 않는다. 대기열에 남은 일이 있어도 — 그때는 대기열이 다 끝낸 뒤 끊는다 */
    fun onStop() {
        notifier.appVisible = false
        if (!notifier.keepAlive.value && !tasks.busy) conn.disconnect()
    }

    /** 에이전트 연동 링크(cooler://agent?k=…) */
    fun agentPair(link: String) = notify(agent.pair(link))
    /** 에이전트 알림을 눌렀다 — 그 세션(sid, 모르면 "")으로 */
    fun agentFromNotice(sid: String) = agent.fromNotice(sid)

    /** 에이전트 알림을 눌러 들어왔다 → 에이전트 탭으로 */
    val openAgent = MutableStateFlow(false)

    /** 알림을 눌러 들어왔을 때 열 받은 쪽지 번호 */
    val openRequest = MutableStateFlow<Long?>(null)

    /** 알림의 「회신」을 눌렀다 → 그 쪽지의 회신 쓰기 화면을 연다 */
    val replyRequest = MutableStateFlow<Long?>(null)

    /** 연동 링크를 받아 저장하고 곧바로 붙는다. 링크가 틀리면 false */
    fun pairWith(link: String): Boolean {
        val parsed = parsePairLink(link)
        if (parsed == null) {
            notify("연동 링크가 아닙니다 — " + (pairLinkProblem(link) ?: "꼴이 다릅니다"))
            return false
        }
        pair.save(parsed)
        sync.sentLoaded = false
        conn.reconnect()
        notify("PC와 연동되었습니다")
        return true
    }

    fun unpair() {
        pair.clear()
        conn.reconnect()
        notify("연동을 해제했습니다")
    }
}
