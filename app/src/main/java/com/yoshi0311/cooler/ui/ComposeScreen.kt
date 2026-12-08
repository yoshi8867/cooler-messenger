package com.yoshi0311.cooler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.data.nameOf
import com.yoshi0311.cooler.data.net.ConnState
import com.yoshi0311.cooler.data.net.Person
import com.yoshi0311.cooler.data.net.filesOf
import com.yoshi0311.cooler.data.roleOf

const val TITLE_MAX = 30        // 쿨메신저의 제목 한도
private const val QUOTE_SHOWN = 600

/** 쿨메신저의 메시지 전송 창. 새 메시지·회신·전달을 한 화면으로 — 쓰던 글은 [AppViewModel.draft] 에 있다 */
@Composable
fun ComposeScreen(vm: AppViewModel, state: ConnState, onPick: (cc: Boolean) -> Unit, onBack: () -> Unit) {
    val draft by vm.draft.collectAsStateWithLifecycle()
    val sending by vm.sending.collectAsStateWithLifecycle()
    val d = draft ?: return
    var confirm by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    val ink = MaterialTheme.colorScheme.onSurface
    val line = MaterialTheme.colorScheme.outline
    val field = TextStyle(color = ink, fontSize = 15.sp, lineHeight = 22.sp)

    val reply = d.mode == Draft.REPLY
    // 열리면 바로 본문부터 쓴다(제목은 없어도 된다)
    val bodyFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { bodyFocus.requestFocus() } }
    val toLabel = when {
        reply -> d.orig?.let { o -> nameOf(o.sender) + roleOf(o.sender).let { if (it.isEmpty()) "" else " ($it)" } }.orEmpty()
        else -> d.tos.joinToString(", ") { it.name }
    }
    val missing = when {
        toLabel.isEmpty() -> "받는사람을 골라 주세요"
        d.mode != Draft.FORWARD && d.body.isBlank() -> "내용을 적어 주세요"
        state != ConnState.Ready -> "PC와 연결되어 있지 않습니다"
        else -> null
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        HeaderBar {
            Text("✕", color = Color.White, fontSize = 20.sp, modifier = Modifier.clickable(onClick = onBack).padding(horizontal = 10.dp, vertical = 8.dp))
            HeaderTitle(when (d.mode) { Draft.REPLY -> "메시지 회신"; Draft.FORWARD -> "메시지 전달"; else -> "메시지 전송" })
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            LabeledRow("제 목") {
                BasicTextField(
                    value = d.title, onValueChange = { v -> vm.editDraft { it.copy(title = v.replace("\n", " ").take(TITLE_MAX)) } },
                    singleLine = true, textStyle = field, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), modifier = Modifier.weight(1f),
                )
                Text("${d.title.length}/$TITLE_MAX", color = sub, fontSize = 12.sp)
            }
            if (reply) {
                LabeledRow("받는사람") { Text(toLabel, color = ink, fontSize = 15.sp, modifier = Modifier.weight(1f)) }
            } else {
                PeopleRow("받는사람", d.tos, onAdd = { onPick(false) }, onRemove = vm::removePerson)
                PeopleRow("참 조", d.ccs, onAdd = { onPick(true) }, onRemove = vm::removePerson)
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 160.dp).padding(14.dp)) {
                if (d.body.isEmpty()) Text(if (d.mode == Draft.FORWARD) "덧붙일 말 (없어도 됨)" else "내용", color = sub, fontSize = 15.sp)
                BasicTextField(
                    value = d.body, onValueChange = { v -> vm.editDraft { it.copy(body = v) } },
                    textStyle = field, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), modifier = Modifier.fillMaxWidth().heightIn(min = 132.dp).focusRequester(bodyFocus),
                )
            }
            d.orig?.let { o ->
                HorizontalDivider(color = line)
                Text(
                    "${nameOf(o.sender)}님이 보낸글 >> ${o.at}\n" + o.text.take(QUOTE_SHOWN) + if (o.text.length > QUOTE_SHOWN) "…" else "",
                    color = sub, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.fillMaxWidth().padding(14.dp),
                )
                if (d.mode == Draft.FORWARD) filesOf(o.filesJson).forEach { f ->
                    Text("📎 ${f.name}  함께 전달", color = sub, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 3.dp))
                }
                if (reply) Text("회신하면 이 메시지는 쿨메신저에서 '읽음'이 됩니다.", color = sub, fontSize = 12.sp, modifier = Modifier.padding(14.dp))
            }
        }
        HorizontalDivider(color = line)
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (sending) "PC가 쿨메신저로 보내는 중… (3~8초)" else missing.orEmpty(), color = sub, fontSize = 12.sp, modifier = Modifier.weight(1f))
            val on = missing == null && !sending
            Text(
                if (sending) "보내는 중…" else "보내기", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, textAlign = TextAlign.Center,
                modifier = Modifier.background(if (on) HeaderBlueDeep else line, RoundedCornerShape(8.dp)).clickable(enabled = on) { confirm = true }
                    .padding(horizontal = 22.dp, vertical = 10.dp),
            )
        }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("보낼까요?") },
            text = { Text("$toLabel 에게 보냅니다." + (if (!reply && d.ccs.isNotEmpty()) "\n참조  " + d.ccs.joinToString(", ") { it.name } else "") + "\n\n" + "제목  ${d.title.ifBlank { "(없음)" }}\n본문  ${d.body.lines().count { it.isNotBlank() }}줄 · ${d.body.length}자") },
            confirmButton = { TextButton(onClick = { confirm = false; vm.send { err -> if (err == null) onBack() else failure = err } }) { Text("보내기") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("취소") } },
        )
    }
    failure?.let { why ->
        AlertDialog(
            onDismissRequest = { failure = null },
            title = { Text("보내지 못했습니다") },
            text = { Text("$why\n\n쓰신 글은 그대로 있습니다. 자동으로 다시 보내지 않습니다.") },
            confirmButton = { TextButton(onClick = { failure = null }) { Text("확인") } },
        )
    }
}

/** 받는사람·참조 칸: 고른 사람들(누르면 뺀다)과 「＋ 추가」 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeopleRow(label: String, people: List<Person>, onAdd: () -> Unit, onRemove: (Person) -> Unit) {
    val line = MaterialTheme.colorScheme.outline
    LabeledRow(label) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            people.forEach { p ->
                Text(
                    "${p.name}(${p.dept}) ✕", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp)).clickable { onRemove(p) }.padding(horizontal = 8.dp, vertical = 5.dp),
                )
            }
            Text(
                "＋ 추가", fontSize = 14.sp, color = HeaderBlueDeep,
                modifier = Modifier.border(1.dp, line, RoundedCornerShape(6.dp)).clickable(onClick = onAdd).padding(horizontal = 8.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
private fun LabeledRow(label: String, onClick: (() -> Unit)? = null, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.width(64.dp))
            content()
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
    }
}
