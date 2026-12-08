package com.yoshi0311.cooler.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.yoshi0311.cooler.R

private val tabs: List<Triple<NavKey, String, Int>> = listOf(
    Triple(OrgChart, "조직도", R.drawable.ic_account_tree),
    Triple(Inbox, "메시지함", R.drawable.ic_mail),
    Triple(Settings, "설정", R.drawable.ic_settings),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainNavigation() {
    val backStack = rememberNavBackStack(OrgChart)
    val current = backStack.lastOrNull() ?: OrgChart
    Scaffold(
        topBar = {
            // 머리띠: 쿨메신저 파랑
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEach { (key, label, icon) ->
                    NavigationBarItem(
                        selected = current == key,
                        // ponytail: 탭은 깊이 1. 첫 탭 위에 탭 하나만 올려 뒤로가기가 항상 첫 탭으로 오게
                        onClick = { if (current != key) { while (backStack.size > 1) backStack.removeLastOrNull(); if (key != OrgChart) backStack.add(key) } },
                        icon = { Icon(painterResource(icon), contentDescription = label) },
                        label = { Text(label) },
                    )
                }
            }
        },
    ) { padding ->
        NavDisplay(
            backStack = backStack,
            onBack = { backStack.removeLastOrNull() },
            modifier = Modifier.padding(padding),
            entryProvider = entryProvider {
                entry<OrgChart> { PlaceholderScreen("조직도") }
                entry<Inbox> { PlaceholderScreen("메시지함") }
                entry<Settings> { PlaceholderScreen("설정") }
            },
        )
    }
}
