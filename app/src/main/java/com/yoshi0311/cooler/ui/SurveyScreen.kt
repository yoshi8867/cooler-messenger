package com.yoshi0311.cooler.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.R
import com.yoshi0311.cooler.data.net.ConnState
import com.yoshi0311.cooler.data.net.Survey
import com.yoshi0311.cooler.data.net.SurveyQ
import com.yoshi0311.cooler.data.net.dueLabel

/**
 * 받은 설문에 답하기. 설문 알림 쪽지(key)의 아래 줄 「설문」으로 들어온다.
 * 문항은 PC 가 쿨메신저에서 그 설문을 열어 읽어 주고, 고른 답도 PC 가 쿨메신저의 「설문완료」로 낸다 — PC 가 켜져 있어야 한다
 */
@Composable
fun SurveyScreen(vm: MessagesViewModel, key: Long, onBack: () -> Unit) {
    val all by vm.surveyUi.collectAsStateWithLifecycle()
    val ui = all?.takeIf { it.key == key }
    val conn by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(key, conn) { if (conn == ConnState.Ready) vm.openSurvey(key) }
    var askCancel by remember { mutableStateOf(false) }
    val s = ui?.survey
    val busy = ui?.busy == true
    val picks = ui?.picks.orEmpty()
    val note = ui?.note.orEmpty()
    val sub = MaterialTheme.colorScheme.onSurfaceVariant

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HeaderBar {
            Ic(R.drawable.ic_arrow_back, Color.White, Modifier.clickable(onClick = onBack).padding(horizontal = 10.dp, vertical = 8.dp), size = 24.dp, desc = "뒤로")
            HeaderTitle("설문", Modifier.weight(1f).padding(horizontal = 4.dp))
            Ic(
                R.drawable.ic_sync, Color.White,
                Modifier.clickable(enabled = !busy) { vm.openSurvey(key, force = true) }.padding(horizontal = 10.dp, vertical = 8.dp), size = 22.dp, desc = "다시 불러오기",
            )
        }
        if (s == null) {
            // 아직 못 읽었다: 읽는 중이거나, 못 읽은 까닭
            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.height(12.dp))
                    Text("PC 쿨메신저에서 설문을 여는 중…", color = sub, fontSize = 14.sp)
                } else {
                    Text(note.ifEmpty { "PC와 연결되면 볼 수 있습니다" }, color = sub, fontSize = 14.sp, textAlign = TextAlign.Center)
                    if (conn == ConnState.Ready) TextButton(onClick = { vm.openSurvey(key, force = true) }) { Text("다시 시도") }
                }
            }
        } else {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(s.title.ifBlank { "(제목 없음)" }, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        if (s.due.isNotBlank()) Text("마감 " + dueLabel(s.due), color = sub, fontSize = 13.sp)
                        if (s.flags.isNotBlank()) Text(s.flags, color = sub, fontSize = 13.sp)
                    }
                }
                when (s.state) {
                    Survey.DONE -> Text("응답을 냈습니다. 고치려면 「응답 취소」를 누른 뒤 다시 냅니다.", color = HeaderBlueDeep, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Survey.CLOSED -> Text("마감된 설문입니다.", color = sub, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
                if (s.desc.isNotBlank()) SelectionContainer {
                    Text(s.desc, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, lineHeight = 23.sp)
                }
                s.qs.forEachIndexed { i, q ->
                    QuestionCard(i + 1, q, picks, enabled = s.open && !busy) { id -> vm.pickSurvey(q, id) }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            // 못 낸 까닭(쿨메신저의 안내 글 포함)은 늘 보이게 버튼 줄 위에
            if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp))
            if (s.open || s.done) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (!busy) "" else if (s.open) "PC 쿨메신저로 내는 중…" else "응답을 취소하는 중…", color = sub, fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (s.open) Button(onClick = vm::answerSurvey, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = HeaderBlueDeep)) { Text("설문완료") }
                else OutlinedButton(onClick = { askCancel = true }, enabled = !busy) { Text("응답 취소") }
            }
        }
    }
    if (askCancel) ConfirmDialog(
        title = "응답을 취소할까요?",
        text = "낸 답이 PC 쿨메신저에서 취소됩니다. 마감 전이면 다시 낼 수 있습니다.",
        confirm = "응답 취소", onConfirm = { askCancel = false; vm.cancelSurvey() },
        onDismiss = { askCancel = false }, dismiss = "닫기",
    )
}

/** 문항 하나: 글과 보기들. 하나 고르기는 동그라미, 여럿 고르기는 네모 칸 */
@Composable
private fun QuestionCard(n: Int, q: SurveyQ, picks: Set<Long>, enabled: Boolean, onPick: (Long) -> Unit) {
    Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)).padding(vertical = 8.dp)) {
        SelectionContainer {
            Text("$n. ${q.text}", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        }
        // 개수를 정한 문항은 글 끝에 쿨메신저가 「(최대 2개 선택)」을 붙여 준다 — 정하지 않은 여럿 고르기만 따로 알린다
        if (q.multi && q.min == 0 && q.max == 0) Text("여러 개 고를 수 있습니다", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp))
        q.opts.forEach { o ->
            val on = o.id in picks
            Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onPick(o.id) }.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                // 누르는 것은 줄 전체다(칸만 누르게 하면 좁다). 낸 뒤에도 고른 것이 또렷이 보이게 흐리게 하지 않는다
                if (q.multi) Checkbox(checked = on, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = HeaderBlueDeep))
                else RadioButton(selected = on, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = HeaderBlueDeep))
                Spacer(Modifier.width(10.dp))
                Text(o.text, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, modifier = Modifier.weight(1f))
            }
        }
    }
}
