package com.yoshi0311.cooler.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.yoshi0311.cooler.R
import kotlinx.coroutines.launch

private val tabs: List<Triple<NavKey, String, Int>> = listOf(
    Triple(OrgChart, "조직도", R.drawable.ic_account_tree),
    Triple(Inbox, "메시지함", R.drawable.ic_mail),
    Triple(AgentTab, "에이전트", R.drawable.ic_terminal),
    Triple(Settings, "설정", R.drawable.ic_settings),
)

@Composable
fun MainNavigation(
    vm: AppViewModel, msgsVm: MessagesViewModel, writeVm: ComposeViewModel, orgVm: OrgViewModel,
    ttVm: TimetableViewModel, settingsVm: SettingsViewModel, agentVm: AgentViewModel, filesVm: PcFilesViewModel,
) {
    val backStack = rememberNavBackStack(OrgChart)
    val current = backStack.lastOrNull() ?: OrgChart
    val state by vm.state.collectAsStateWithLifecycle()
    val unread by vm.unreadCount.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    // 새 말이 오면 앞의 스낵바는 바로 걷고 보여 준다
    LaunchedEffect(Unit) {
        var showing: kotlinx.coroutines.Job? = null
        vm.notices.collect { text ->
            showing?.cancel()
            showing = launch { snackbar.showSnackbar(text) }
        }
    }
    // ponytail: 탭은 깊이 1. 첫 탭 위에 탭 하나만 올려 뒤로가기가 항상 첫 탭으로 오게
    fun goTab(key: NavKey) {
        if (current == key) return
        while (backStack.size > 1) backStack.removeLastOrNull()
        if (key != OrgChart) backStack.add(key)
    }
    // 쓰기 화면은 한 번만 쌓는다 — 목록에서 밀어 회신하면 밀기 한 번이 여러 번 불릴 수 있고, 같은 화면이 겹치면 보낸 뒤 빈 화면이 남는다
    fun openCompose() { if (backStack.lastOrNull() != Compose) backStack.add(Compose) }
    fun openTimetable(list: List<com.yoshi0311.cooler.data.net.Person>) { ttVm.ttPeople.value = list; if (backStack.lastOrNull() != TimetableView) backStack.add(TimetableView) }
    // 알림을 눌러 들어오면 메시지함 위에 그 쪽지를 연다
    val openAgent by vm.openAgent.collectAsStateWithLifecycle()
    LaunchedEffect(openAgent) { if (openAgent) { vm.openAgent.value = false; goTab(AgentTab) } }
    val open by vm.openRequest.collectAsStateWithLifecycle()
    LaunchedEffect(open) {
        val key = open ?: return@LaunchedEffect
        vm.openRequest.value = null
        while (backStack.size > 1) backStack.removeLastOrNull()
        backStack.add(Inbox)
        backStack.add(MessageView("recv", key))
    }
    // 알림의 「회신」으로 들어오면 메시지함 위에 그 쪽지의 회신 쓰기 화면을 연다
    val replyTo by vm.replyRequest.collectAsStateWithLifecycle()
    LaunchedEffect(replyTo) {
        val key = replyTo ?: return@LaunchedEffect
        vm.replyRequest.value = null
        while (backStack.size > 1) backStack.removeLastOrNull()
        backStack.add(Inbox)
        writeVm.replyFromNotice(key) { openCompose() }
    }
    // 쪽지·회신 알림을 눌러 들어와 메시지함으로 넘어갈 참인가. 에이전트 탭에 두고 나갔으면 그 화면이 잠깐 다시 살아나 지문 창을 띄우려 한다 — 그때는 띄우지 않게
    val leaving = { vm.openRequest.value != null || vm.replyRequest.value != null }
    val showTabs = current is OrgChart || current is Inbox || current is AgentTab || current is Settings
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),   // 머리띠·아래 띠는 각 화면이 스스로 비킨다
        // 아래 띠가 있으면 Scaffold가 그 위에 올려 준다. 없을 때(쓰기·쪽지 화면)는 안드로이드의 뒤로·홈 단추 자리와 자판에 가리지 않게 스스로 비킨다
        snackbarHost = {
            SnackbarHost(snackbar, if (showTabs) Modifier else Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)))
        },
        bottomBar = {
            if (showTabs) {
                // 아래 띠는 바탕색 그대로(안드로이드의 뒤로·홈 단추 자리와 이어 보이게), 위쪽에 경계선 하나
                androidx.compose.foundation.layout.Column {
                androidx.compose.material3.HorizontalDivider(color = androidx.compose.material3.MaterialTheme.colorScheme.outline)
                NavigationBar(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.background, tonalElevation = androidx.compose.ui.unit.Dp(0f)) {
                    tabs.forEach { (key, label, icon) ->
                        NavigationBarItem(
                            selected = current == key,
                            onClick = { goTab(key) },
                            icon = {
                                BadgedBox(badge = {
                                    if (key == Inbox && unread > 0) Badge { Text(if (unread > 99) "99+" else unread.toString()) }
                                }) { Icon(painterResource(icon), contentDescription = label) }
                            },
                            label = { Text(label) },
                        )
                    }
                }
                }
            }
        },
    ) { padding ->
      androidx.compose.foundation.layout.Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
        NavDisplay(
            backStack = backStack,
            onBack = { backStack.removeLastOrNull() },
            // 화면은 효과 없이 바로 바뀐다(뒤로 가기 손짓 때 줄어드는 것도 없앤다)
            transitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
            popTransitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
            predictivePopTransitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
            entryProvider = entryProvider {
                entry<OrgChart> {
                    OrgChartScreen(
                        orgVm, state,
                        onWrite = { p -> writeVm.startCompose(Draft.SEND, to = p); openCompose() },
                        // 받은·보낸 양쪽에서 이 사람 이름으로 거른 목록(보낸 쪽지의 from 칸은 받는 사람이다)
                        onHistory = { p -> msgsVm.query.value = InboxQuery(scope = 2, text = p.name); goTab(Inbox) },
                        onWriteMany = { list -> writeVm.startComposeTo(list); openCompose() },
                        onTimetable = { list -> openTimetable(list) },
                    )
                }
                entry<Inbox> { InboxScreen(msgsVm, writeVm, state, onOpen = { box, key -> backStack.add(MessageView(box, key)) }, onWrite = { writeVm.startCompose(Draft.SEND); openCompose() }, onCompose = { openCompose() }) }
                entry<Settings> { SettingsScreen(settingsVm, vm, ttVm, agentVm, state) }
                entry<AgentTab> { AgentScreen(agentVm, state, onFiles = { if (backStack.lastOrNull() != PcFilesView) backStack.add(PcFilesView) }, leaving = leaving) }
                entry<PcFilesView> { PcFilesScreen(filesVm, onBack = { backStack.removeLastOrNull() }, leaving = leaving) }
                entry<MessageView> { key ->
                    MessageScreen(
                        msgsVm, orgVm, key.box, key.key, onBack = { backStack.removeLastOrNull() },
                        onCompose = { mode, m -> if (mode == Draft.FORWARD) writeVm.startForward(m.box, m.key) { openCompose() } else { writeVm.startCompose(mode, orig = m); openCompose() } },
                        onWrite = { p -> writeVm.startCompose(Draft.SEND, to = p); openCompose() },
                        onHistory = { p -> msgsVm.query.value = InboxQuery(scope = 2, text = p.name); backStack.removeLastOrNull() },
                        onTimetable = { p -> openTimetable(listOf(p)) },
                        onTag = { name -> orgVm.orgTagSel.value = listOf(name); goTab(OrgChart) },
                        onSurvey = { k -> if (backStack.lastOrNull() !is SurveyView) backStack.add(SurveyView(k)) },
                    )
                }
                entry<SurveyView> { key -> SurveyScreen(msgsVm, key.key, onBack = { backStack.removeLastOrNull() }) }
                entry<Compose> {
                    ComposeScreen(
                        writeVm, orgVm, state, onPick = { cc -> writeVm.pickingCc = cc; backStack.add(PickPerson) },
                        onPickPc = { if (backStack.lastOrNull() != PickPcFiles) backStack.add(PickPcFiles) }, onBack = { backStack.removeLastOrNull() },
                    )
                }
                entry<PickPcFiles> { PcFilesScreen(filesVm, onBack = { backStack.removeLastOrNull() }, leaving = leaving, onAttach = { writeVm.addPcFiles(it) }) }
                entry<TimetableView> { TimetableScreen(ttVm, onBack = { backStack.removeLastOrNull() }, onPick = { backStack.add(PickTimetable) }) }
                entry<PickTimetable> {
                    OrgChartScreen(
                        orgVm, state, onWrite = {}, onHistory = {},
                        onPick = { list -> ttVm.ttPeople.value = list; backStack.removeLastOrNull() },
                        picked = ttVm.ttPeople.value, onClose = { backStack.removeLastOrNull() }, pickTitle = "교사 고르기",
                    )
                }
                entry<PickPerson> {
                    OrgChartScreen(
                        orgVm, state, onWrite = {}, onHistory = {},
                        onPick = { list -> writeVm.setPeople(list, writeVm.pickingCc); backStack.removeLastOrNull() },
                        picked = writeVm.draft.value?.let { if (writeVm.pickingCc) it.ccs else it.tos }.orEmpty(),
                        onClose = { backStack.removeLastOrNull() },
                    )
                }
            },
        )
        // 발송·수신 처리 대기열 — 어느 화면에서든 머리띠 바로 아래에 떠 있다
        TaskFloat(
            vm.tasks,
            onRetry = { f -> if (writeVm.restore(f)) { vm.tasks.clearFailed(); openCompose() } else vm.notify("쓰던 다른 글이 있습니다 — 그 글을 보내거나 비운 뒤 다시 눌러 주세요") },
            modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter).statusBarsPadding().padding(top = HEADER_H + 6.dp),
        )
      }
    }
}
