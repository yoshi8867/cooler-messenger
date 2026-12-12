package com.yoshi0311.cooler.ui

import androidx.compose.material3.IconButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.R
import kotlinx.coroutines.launch

/**
 * 「새 세션」의 폴더 창: PC 의 기본 폴더에서 시작해 하위 폴더를 눌러 들어가고, 「세션 시작」으로 그 폴더에서 연다.
 * 「새 폴더」로 지금 폴더 아래에 만들고 곧장 그 안으로 들어간다(그대로 「세션 시작」이면 새 폴더에서). 폴더 옆 연필로 이름을 바꾼다.
 * 한 번 받은 폴더 목록은 폰에 받아 둔 것을 쓴다([AgentViewModel.listDir]) — PC 에서 바뀐 것은 「새로 고침」
 */
@Composable
internal fun FolderPicker(vm: AgentViewModel, root: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val ag = vm
    val scope = rememberCoroutineScope()
    var at by remember { mutableStateOf("") }
    val dirs by ag.dirs.collectAsStateWithLifecycle()
    LaunchedEffect(at) { ag.listDir(at) }
    val subs = dirs[at]
    // 이름 적는 창: null = 닫힘, first = 바꿀 폴더의 지금 이름(null 이면 새 폴더)
    var naming by remember { mutableStateOf<Pair<String?, String>?>(null) }
    var why by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dirLabel(at, root), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 16.sp) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { why = null; naming = null to "" }) {
                        Ic(R.drawable.ic_add, MaterialTheme.colorScheme.primary, size = 18.dp); Spacer(Modifier.size(4.dp)); Text("새 폴더")
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { ag.listDir(at, force = true) }) { Ic(R.drawable.ic_sync, dim, size = 20.dp, desc = "새로 고침") }
                }
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    if (at.isNotEmpty()) item(key = "..") {
                        Text("↑ 위로", color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.fillMaxWidth().clickable { at = at.substringBeforeLast('/', "") }.padding(vertical = 10.dp))
                    }
                    when {
                        subs == null -> item(key = "wait") { Text("받는 중…", color = dim, modifier = Modifier.padding(vertical = 10.dp)) }
                        subs.isEmpty() -> item(key = "none") { Text("아래 폴더가 없습니다", color = dim, modifier = Modifier.padding(vertical = 10.dp)) }
                        else -> items(subs, key = { it }) { name ->
                            Row(Modifier.fillMaxWidth().clickable { at = if (at.isEmpty()) name else "$at/$name" }, verticalAlignment = Alignment.CenterVertically) {
                                Text("📁  $name", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
                                IconButton(onClick = { why = null; naming = name to name }, modifier = Modifier.size(36.dp)) {
                                    Ic(R.drawable.ic_edit, dim, size = 18.dp, desc = "이름 바꾸기")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(at) }) { Text("세션 시작") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
    naming?.let { (old, text) ->
        val ok = text.isNotBlank() && text.trim() != old && !busy
        val submit = {
            busy = true; why = null
            scope.launch {
                try {
                    val name = text.trim()
                    if (old == null) {
                        val made = ag.makeDir(at, name)
                        at = if (at.isEmpty()) made else "$at/$made"     // 만든 폴더 안으로 — 그대로 「세션 시작」이면 거기서
                    } else ag.renameDir(at, old, name)
                    naming = null
                } catch (e: com.yoshi0311.cooler.data.net.RequestError) {
                    why = e.message
                } finally { busy = false }
            }
            Unit
        }
        AlertDialog(
            onDismissRequest = { if (!busy) naming = null },
            title = { Text(if (old == null) "새 폴더" else "폴더 이름 바꾸기", fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(
                        text, { naming = old to it }, singleLine = true, enabled = !busy,
                        placeholder = { Text("폴더 이름") }, isError = why != null,
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (ok) submit() }),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    )
                    why?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
                }
            },
            confirmButton = { TextButton(onClick = submit, enabled = ok) { Text(if (busy) "보내는 중…" else if (old == null) "만들기" else "바꾸기") } },
            dismissButton = { TextButton(onClick = { naming = null }, enabled = !busy) { Text("취소") } },
        )
    }
}
