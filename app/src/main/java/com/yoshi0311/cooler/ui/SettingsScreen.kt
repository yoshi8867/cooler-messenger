package com.yoshi0311.cooler.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.data.net.ConnState

@Composable
fun SettingsScreen(vm: AppViewModel, state: ConnState) {
    val url by vm.serverUrl.collectAsStateWithLifecycle()
    val total by vm.total.collectAsStateWithLifecycle()
    // 링크에는 열쇠가 들어 있어 화면을 떠나면 남기지 않는다(rememberSaveable 을 쓰지 않음)
    var link by remember { mutableStateOf("") }
    var askClear by remember { mutableStateOf(false) }
    var askUnpair by remember { mutableStateOf(false) }
    val sub = MaterialTheme.colorScheme.onSurfaceVariant

    Column(Modifier.fillMaxSize().imePadding()) {
        HeaderBar { HeaderTitle("설정") }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Section("연결 상태")
            Text(state.sentence(), color = MaterialTheme.colorScheme.onSurface)
            Text("중계 서버  " + (url ?: "(없음)"), color = sub, fontSize = 13.sp)
            Text("앱이 화면에 있을 때만 연결합니다.", color = sub, fontSize = 13.sp)

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Section("PC와 짝짓기")
            Text("PC가 보여 주는 QR을 카메라로 찍으면 바로 짝지어집니다. 링크(cooler://pair?…)를 복사해 아래에 붙여 넣어도 됩니다.", color = sub, fontSize = 13.sp)
            OutlinedTextField(
                value = link, onValueChange = { link = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("cooler://pair?u=…&k=…") },
            )
            Button(onClick = { if (vm.pairWith(link)) link = "" }, enabled = link.isNotBlank()) { Text("짝짓기") }
            OutlinedButton(onClick = { askUnpair = true }, enabled = url != null) { Text("연결 끊기(짝 풀기)") }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Section("저장된 메시지")
            Text("폰에 ${total}통이 저장되어 있습니다.", color = MaterialTheme.colorScheme.onSurface)
            OutlinedButton(onClick = { askClear = true }, enabled = total > 0) { Text("모두 지우기") }
        }
    }

    if (askClear) {
        AlertDialog(
            onDismissRequest = { askClear = false },
            title = { Text("모두 지울까요?") },
            text = { Text("폰에 저장된 메시지 ${total}통과 읽음·별표 표시를 지웁니다. PC의 쿨메신저에 있는 메시지는 지워지지 않으며, 다시 연결하면 최근 것을 새로 받습니다.") },
            confirmButton = { TextButton(onClick = { askClear = false; vm.clearAll() }) { Text("지우기") } },
            dismissButton = { TextButton(onClick = { askClear = false }) { Text("취소") } },
        )
    }
    if (askUnpair) {
        AlertDialog(
            onDismissRequest = { askUnpair = false },
            title = { Text("짝을 풀까요?") },
            text = { Text("이 폰에서 중계 서버 주소와 열쇠를 지웁니다. 저장된 메시지는 남습니다. 다시 쓰려면 PC의 짝짓기 링크로 다시 짝지어야 합니다.") },
            confirmButton = { TextButton(onClick = { askUnpair = false; vm.unpair() }) { Text("짝 풀기") } },
            dismissButton = { TextButton(onClick = { askUnpair = false }) { Text("취소") } },
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface)
}
