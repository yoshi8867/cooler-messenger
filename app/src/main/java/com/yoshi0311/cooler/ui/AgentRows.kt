package com.yoshi0311.cooler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yoshi0311.cooler.data.net.AgEv
import kotlinx.coroutines.delay

/** 터미널에서 claude 를 켜면 맨 위에 뜨는 환영 상자 */
@Composable
internal fun TermWelcome(dir: String?) {
    Column(Modifier.padding(vertical = 10.dp).border(1.dp, TermOrange, RoundedCornerShape(6.dp)).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(buildAnnotatedString {
            withStyle(SpanStyle(color = TermOrange)) { append("* ") }
            append("Welcome to ")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Claude Code") }
            append("!")
        }, color = TermText, fontFamily = Mono, fontSize = 14.sp)
        Text("/ 로 명령어 · 셸 명령은 폰에서 허락", color = TermDim, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        Text("cwd: " + (dir ?: "—") + " (PC)", color = TermDim, fontFamily = Mono, fontSize = 12.sp)
    }
}

/** 일하는 동안 맨 아래에서 도는 한 줄 */
@Composable
internal fun TermBusy() {
    var i by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(160); i++ } }
    Text(BUSY[i % BUSY.size] + " 일하는 중… (멈추려면 위의 「정지」)", color = TermOrange, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp, bottom = 6.dp))
}

internal val BUSY = listOf("·", "+", "*", "+")

@Composable
internal fun Notice(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Text(text, color = color) }
}

/**
 * 명령창 모양: 터미널의 Claude Code 처럼 — 내 말은 「> 」, 에이전트의 말·도구는 「● 」(도구는 됐으면 초록, 안 됐으면 빨강).
 * 도구의 결과(end)는 늦게 와도 그 도구 줄 바로 아래 「⎿ 」에 붙인다(도구 여럿이 한꺼번에 돌면 이벤트 차례가 섞인다)
 */
@Composable
internal fun TermRow(e: AgEv, end: AgEv?) {
    when (e.kind) {
        "you" -> Text("> " + e.text, color = TermDim, fontFamily = Mono, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
        "text" -> Dot(TermText) { Text(e.text, color = TermText, fontFamily = Mono, fontSize = 13.sp, lineHeight = 19.sp) }
        "tool" -> Column {
            Dot(when (end?.ok) { true -> TermGreen; false -> TermRed; null -> TermDim }) {
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(e.tool) }
                    withStyle(SpanStyle(color = TermDim)) { append("(" + toolArg(e.brief) + ")") }
                }, color = TermText, fontFamily = Mono, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (end != null) Row(Modifier.padding(start = 16.dp, top = 2.dp)) {
                Text("⎿  ", color = TermDim, fontFamily = Mono, fontSize = 12.sp, lineHeight = 17.sp)
                Text(end.brief.ifEmpty { if (end.ok) "끝" else "실패" }, color = if (end.ok) TermDim else TermRed, fontFamily = Mono, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
        "done" -> Text(if (e.ok) "* 끝" + (if (e.turns > 0) " · ${e.turns}턴" else "") else "x 오류로 끝났습니다", color = if (e.ok) TermDim else TermRed, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        "err" -> Text("x " + e.why, color = TermRed, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        "model" -> Text("  ⎿  모델: " + modelLabel(e.model), color = TermDim, fontFamily = Mono, fontSize = 12.sp)
        else -> {}
    }
}

internal val TOOL_ARG = Regex(""""(?:file_path|notebook_path|path|pattern|url|query|description|prompt|skill)":\s*"((?:[^"\\]|\\.)*)""")

/**
 * 도구 줄에 적을 인자. PC 는 셸 명령은 글자 그대로, 그 밖의 도구는 입력을 JSON 으로(200자에서 잘라) 준다 —
 * JSON 이면 파일 경로·찾을 말 같은 으뜸 인자 하나만 꺼낸다(터미널의 `Write(경로)` 처럼). 못 꺼내면 받은 그대로
 */
internal fun toolArg(brief: String): String {
    if (!brief.startsWith("{")) return brief
    val v = TOOL_ARG.find(brief)?.groupValues?.get(1) ?: return brief
    return v.replace("\\\\", "\\").replace("\\\"", "\"").replace("\\n", " ")
}

@Composable
internal fun Dot(color: Color, content: @Composable () -> Unit) {
    Row(Modifier.padding(top = 6.dp)) {
        Text("● ", color = color, fontFamily = Mono, fontSize = 13.sp, lineHeight = 19.sp)
        content()
    }
}

/** 채팅 모양: 내 말은 오른쪽, 에이전트 말은 왼쪽, 도구는 작은 줄 */
@Composable
internal fun ChatLine(e: AgEv) {
    val outline = MaterialTheme.colorScheme.onSurfaceVariant
    when (e.kind) {
        "you" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(e.text, color = Color.White, modifier = Modifier.widthIn(max = 300.dp).background(HeaderBlueDeep, RoundedCornerShape(12.dp)).padding(10.dp))
        }
        "text" -> Text(e.text, modifier = Modifier.widthIn(max = 320.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(10.dp))
        "tool" -> Text("🔧 ${e.tool} · ${e.brief}", color = outline, fontSize = 12.sp, maxLines = 2)
        "tool_end" -> if (!e.ok) Text("  실패: ${e.brief}", color = Danger, fontSize = 12.sp, maxLines = 3)
        "asked" -> Text(askedLabel(e), color = if (e.allow) outline else Danger, fontSize = 12.sp)
        "done" -> Text("— 끝" + if (!e.ok) " (오류)" else "", color = outline, fontSize = 11.sp)
        "err" -> Text(e.why, color = Danger)
        "model" -> Text("모델: " + modelLabel(e.model), color = outline, fontSize = 12.sp)
        else -> {}
    }
}

/** 승인 요청. 기다리는 동안만 단추가 있다 — 시간이 지나면 PC 가 거부한다 */
@Composable
internal fun AskCard(e: AgEv, answer: AgEv?, now: Long, term: Boolean, onAnswer: (allow: Boolean, always: Boolean) -> Unit) {
    val pending = answer == null && e.until > now
    val left = "${((e.until - now) / 1000).coerceAtLeast(0)}초 남음 (답이 없으면 거부)"
    // 「이 세션에서 계속 허용」: PC 가 묶을 규칙(keep)을 줄 때만 — 여러 명령을 잇거나 .env 를 읽는 것은 늘 묻는다
    val keepLabel = "이 세션에서 계속 허용 (${e.keep})"
    // 명령창 모양: 터미널의 권한 물음처럼 연보라 테두리 상자에 명령 전문, 아래에 고를 것(허용 · 계속 허용 · 거부)
    if (term) {
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).border(1.dp, if (pending) TermAsk else TermLine, RoundedCornerShape(6.dp)).padding(10.dp)) {
            Text("권한 요청 · ${e.tool}" + (if (e.why.isNotEmpty()) " (${e.why})" else ""), color = if (pending) TermAsk else TermDim, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(e.brief, color = TermText, fontFamily = Mono, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(vertical = 8.dp))
            if (pending) {
                Text("실행할까요?  $left", color = TermDim, fontFamily = Mono, fontSize = 12.sp)
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("1. 허용", color = TermBg, fontFamily = Mono, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.background(TermAsk, RoundedCornerShape(4.dp)).clickable { onAnswer(true, false) }.padding(horizontal = 18.dp, vertical = 9.dp))
                    if (e.keep.isNotEmpty()) Text("2. $keepLabel", color = TermText, fontFamily = Mono, fontSize = 14.sp,
                        modifier = Modifier.border(1.dp, TermAsk, RoundedCornerShape(4.dp)).clickable { onAnswer(true, true) }.padding(horizontal = 18.dp, vertical = 9.dp))
                    Text((if (e.keep.isNotEmpty()) "3" else "2") + ". 거부", color = TermText, fontFamily = Mono, fontSize = 14.sp,
                        modifier = Modifier.border(1.dp, TermLine, RoundedCornerShape(4.dp)).clickable { onAnswer(false, false) }.padding(horizontal = 18.dp, vertical = 9.dp))
                }
            } else {
                // 답이 난 뒤: 허용했는지 거부됐는지 한 줄
                val ok = answer?.allow == true
                Text("⎿  " + (answer?.let { askedLabel(it) } ?: "시간이 지나 거부됨"), color = if (ok) TermGreen else TermRed, fontFamily = Mono, fontSize = 12.sp)
            }
        }
        return
    }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).background(Color(0xFFFFF6D6), RoundedCornerShape(8.dp)).padding(10.dp),
    ) {
        Text("권한 요청 · ${e.tool}" + (if (e.why.isNotEmpty()) " (${e.why})" else ""), color = Color(0xFF8A6D00), fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Text(e.brief, color = Color(0xFF1B1B1B), fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
        if (pending) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(left, color = Color(0xFF6B6B6B), fontSize = 12.sp, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { onAnswer(false, false) }) { Text("거부") }
            Spacer(Modifier.size(6.dp))
            Button(onClick = { onAnswer(true, false) }, colors = ButtonDefaults.buttonColors(containerColor = HeaderBlueDeep)) { Text("허용") }
        }
        if (pending && e.keep.isNotEmpty()) TextButton(onClick = { onAnswer(true, true) }, modifier = Modifier.align(Alignment.End)) { Text(keepLabel, fontSize = 13.sp) }
        else if (!pending && answer?.keep?.isNotEmpty() == true) Text("허용함 · 이 세션에서 계속 (${answer.keep})", color = Color(0xFF6B6B6B), fontSize = 12.sp)
    }
}

/**
 * 권한 모드(값 · 이름 · 설명) — 이름은 Claude Code 의 permission mode(default · acceptEdits · bypassPermissions)를 따른다.
 * 값은 pc/honeypc/agent.py 의 PERMS 와 같다. 막아 둔 곳(꿀메신저PC 열쇠·로그인 정보)은 어느 것이든 막는다
 */
internal val PERM_MODES = listOf(
    Triple("ask", "Default", "도구를 쓸 때마다 허락을 요청합니다"),
    Triple("edits", "Accept edits", "파일 편집은 바로 하고, 셸 명령은 허락을 요청합니다"),
    Triple("auto", "Bypass permissions", "허락을 요청하지 않습니다(.env 파일만 요청합니다). 폰을 잃으면 위험하니 잠깐만 쓰세요"),
)

internal fun askedLabel(e: AgEv) = when {
    e.allow && e.keep.isNotEmpty() -> "허용함 · 이 세션에서 계속 (${e.keep})"
    e.allow -> "허용함"
    e.by == "timeout" -> "시간이 지나 거부됨"
    e.by == "stop" -> "정지로 거부됨"
    else -> "거부함"
}

internal fun stateLabel(s: String) = when (s) {
    "run" -> "일하는 중"; "ask" -> "권한 요청 중"; "idle" -> "기다림"; else -> "멈춤"
}

internal fun ago(at: Long): String {
    val m = (System.currentTimeMillis() - at) / 60_000
    return when { m < 1 -> "방금"; m < 60 -> "${m}분 전"; m < 1440 -> "${m / 60}시간 전"; else -> "${m / 1440}일 전" }
}
