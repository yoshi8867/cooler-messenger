package com.yoshi0311.cooler.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yoshi0311.cooler.data.net.ConnState

/** 아직 만들지 않은 화면 자리. 머리띠에 이름과 연결 상태만 보인다 */
@Composable
fun OrgChartScreen(state: ConnState) {
    Column(Modifier.fillMaxSize()) {
        HeaderBar {
            HeaderTitle("조직도")
            Spacer(Modifier.width(10.dp))
            StatePill(state)
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("조직도", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
