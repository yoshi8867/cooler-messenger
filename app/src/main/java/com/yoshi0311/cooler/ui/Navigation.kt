package com.yoshi0311.cooler.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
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
    Triple(Settings, "설정", R.drawable.ic_settings),
)

@Composable
fun MainNavigation(vm: AppViewModel) {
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
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),   // 머리띠·아래 띠는 각 화면이 스스로 비킨다
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (current !is MessageView) {
                NavigationBar {
                    tabs.forEach { (key, label, icon) ->
                        NavigationBarItem(
                            selected = current == key,
                            // ponytail: 탭은 깊이 1. 첫 탭 위에 탭 하나만 올려 뒤로가기가 항상 첫 탭으로 오게
                            onClick = { if (current != key) { while (backStack.size > 1) backStack.removeLastOrNull(); if (key != OrgChart) backStack.add(key) } },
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
        },
    ) { padding ->
        NavDisplay(
            backStack = backStack,
            onBack = { backStack.removeLastOrNull() },
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
            entryProvider = entryProvider {
                entry<OrgChart> { OrgChartScreen(state) }
                entry<Inbox> { InboxScreen(vm, state, onOpen = { box, key -> backStack.add(MessageView(box, key)) }) }
                entry<Settings> { SettingsScreen(vm, state) }
                entry<MessageView> { key -> MessageScreen(vm, key.box, key.key, onBack = { backStack.removeLastOrNull() }) }
            },
        )
    }
}
