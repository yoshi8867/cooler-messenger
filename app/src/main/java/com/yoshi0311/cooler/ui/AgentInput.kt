package com.yoshi0311.cooler.ui

import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.draw.rotate
import com.yoshi0311.cooler.data.net.AgUpload
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.ui.draw.clip
import com.yoshi0311.cooler.data.net.RequestError
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.rememberTextMeasurer
import android.widget.Toast
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yoshi0311.cooler.R
import com.yoshi0311.cooler.data.net.AgEv
import com.yoshi0311.cooler.data.net.AgModel
import kotlinx.coroutines.launch

/**
 * 경로 글(`Desktop/a/b/cherry/`)을 줄인 꼴들, 긴 것부터: 그대로 → 앞에서 한 칸씩 `../` 로(`../a/b/cherry/` … `../cherry/`)
 * → 지금 폴더 이름 끝을 한 글자씩 덜고 `..`(`../cherr..` … `../c..` — 적어도 한 글자는 남긴다)
 */
internal fun pathForms(p: String): List<String> {
    val parts = p.trimEnd('/').split('/')
    val last = parts.last()
    val pre = if (parts.size > 1) "../" else ""
    return listOf(p) +
        (1 until parts.size).map { "../" + parts.drop(it).joinToString("/") + "/" } +
        (1 until last.length).map { pre + last.dropLast(it) + ".." }
}

/**
 * 입력 줄 아래 작은 글씨 한 줄: 「폴더 · 상태 · 모델 ▾ ctx N%」(모델은 색이 달라 점 없이도 갈린다). 모델을 누르면 고를 수 있는 모델이 펼쳐진다(목록은 PC 의 claude 가 알려 준 것).
 * 폴더가 길어 한 줄에 안 들어가면 앞에서부터 한 칸씩 `../` 로 줄여 들어가는 데까지 보이고, 자리가 넓어지면 다시 펼친다. 폴더를 누르면 온 경로를 토스트로 보여 준다
 */
@Composable
internal fun StatusLine(path: String?, head: String, model: String, tail: String, term: Boolean, models: List<AgModel>, isCurrent: (AgModel) -> Boolean, onPick: (AgModel) -> Unit) {
    val dim = if (term) TermDim else MaterialTheme.colorScheme.onSurfaceVariant
    val font = if (term) Mono else null
    var open by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    // 폴더 칸에 남은 너비(avail)를 재어, 그 안에 들어가는 가장 긴 꼴([pathForms])을 고른다. 너비가 바뀌면(넓어져도) 다시 고른다
    val pathStyle = TextStyle(fontFamily = font, fontSize = 11.sp)
    val measurer = rememberTextMeasurer()
    var avail by remember { mutableStateOf(Int.MAX_VALUE) }
    val shown = remember(path, avail, term) {
        path?.let { p -> pathForms(p).let { fs -> fs.firstOrNull { measurer.measure(it, pathStyle, maxLines = 1, softWrap = false).size.width <= avail } ?: fs.last() } }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (path != null && shown != null) Text(shown, color = dim, style = pathStyle, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
            modifier = Modifier.weight(1f, fill = false)
                .layout { m, c -> if (c.maxWidth != avail) avail = c.maxWidth; val pl = m.measure(c); layout(pl.width, pl.height) { pl.place(0, 0) } }
                .clickable { Toast.makeText(ctx, path, Toast.LENGTH_SHORT).show() }.padding(vertical = 6.dp))
        Text((if (path != null) " · " else "") + "$head · ", color = dim, fontFamily = font, fontSize = 11.sp, maxLines = 1)
        Box {
            Text("$model ▾", color = if (term) TermAsk else MaterialTheme.colorScheme.primary, fontFamily = font, fontSize = 11.sp, maxLines = 1,
                modifier = Modifier.clickable { open = true }.padding(vertical = 6.dp))
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                if (models.isEmpty()) DropdownMenuItem(text = { Text("세션을 한 번 열면 고를 수 있습니다") }, onClick = { open = false }, enabled = false)
                val item: @Composable (AgModel) -> Unit = { m ->
                    DropdownMenuItem(text = { Text((if (isCurrent(m)) "✓ " else "") + m.name) }, onClick = { open = false; onPick(m) })
                }
                models.filter { !it.more }.forEach { item(it) }
                if (models.any { it.more } && models.any { !it.more }) HorizontalDivider()
                models.filter { it.more }.forEach { item(it) }
            }
        }
        if (tail.isNotEmpty()) Text(" $tail", color = dim, fontFamily = font, fontSize = 11.sp, maxLines = 1)
    }
}

/** 모델 이름을 짧게: `claude-fable-5-2` → `Fable 5.2`, `claude-haiku-4-5-20251001` → `Haiku 4.5`. 꼴이 다르면 그대로 */
internal fun modelLabel(id: String): String {
    val parts = id.substringBefore('[').removePrefix("claude-").split('-').filter { it.isNotEmpty() }
    val name = parts.takeWhile { it.toIntOrNull() == null }.joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
    if (name.isEmpty()) return id
    val ver = parts.dropWhile { it.toIntOrNull() == null }.takeWhile { it.length <= 2 && it.toIntOrNull() != null }.joinToString(".")
    return if (ver.isEmpty()) name else "$name $ver"
}

/**
 * 명령창 모양의 입력 줄: 테두리 상자 안에 「>」(왼쪽 위 — 첫 줄 옆)와 글, 보내기(⏎)는 오른쪽 아래(글이 여러 줄이어도 끝 줄 옆). 아래에 폴더 · 상태 한 줄.
 * 빈 칸에는 아무 안내도 적지 않는다. 자동완성(ghost = 맨 위 명령어의 남은 글자)이 있을 때만 그것이 친 글 뒤에 흐리게 이어 보이고 「tab」 단추가 나온다
 */
@Composable
internal fun TermInput(field: TextFieldValue, onField: (TextFieldValue) -> Unit, ghost: String, onComplete: () -> Unit, can: Boolean, status: @Composable () -> Unit, onSend: () -> Unit, plus: @Composable () -> Unit) {
    val style = TextStyle(color = TermText, fontFamily = Mono, fontSize = 15.sp, lineHeight = 21.sp)
    Column(Modifier.fillMaxWidth().keyboardPadding().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth().border(1.dp, if (can) TermOrange else TermLine, RoundedCornerShape(6.dp))) {
            Text(">", color = TermDim, fontFamily = Mono, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.align(Alignment.Top).padding(start = 10.dp, end = 8.dp, top = 12.dp))
            BasicTextField(
                value = field, onValueChange = onField, modifier = Modifier.weight(1f).padding(vertical = 12.dp), maxLines = 6,
                textStyle = style, cursorBrush = SolidColor(TermOrange),
                decorationBox = { inner ->
                    Box {
                        // 친 글 자리는 투명하게 깔아 자리만 맞추고, 그 뒤에 남은 글자를 흐리게
                        if (ghost.isNotEmpty()) Text(buildAnnotatedString {
                            withStyle(SpanStyle(color = Color.Transparent)) { append(field.text) }
                            withStyle(SpanStyle(color = TermDim)) { append(ghost) }
                        }, style = style, maxLines = 1)
                        inner()
                    }
                },
            )
            if (ghost.isNotEmpty()) Text("tab", color = TermAsk, fontFamily = Mono, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.Bottom).padding(vertical = 6.dp).border(1.dp, TermAsk, RoundedCornerShape(4.dp)).clickable(onClick = onComplete).padding(horizontal = 10.dp, vertical = 7.dp))
            // ＋ 와 ⏎ 를 한 줄로 묶어 위아래 가운데를 맞춘다
            Row(Modifier.align(Alignment.Bottom).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                plus()
                Text("⏎", color = if (can) TermBg else TermDim, fontFamily = Mono, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(6.dp).background(if (can) TermOrange else Color.Transparent, RoundedCornerShape(4.dp)).clickable(enabled = can, onClick = onSend).padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
        Box(Modifier.padding(start = 4.dp)) { status() }
    }
}

/** 입력 줄 왼쪽(명령창 모양은 ⏎ 왼쪽)의 ＋: 누르면 첨부 · 대화 압축 · 되돌리기가 펼쳐진다. 열려 있는 동안 ＋ 가 ×(45°)로 돈다 */
@Composable
internal fun PlusMenu(term: Boolean, calm: Boolean, onAttach: () -> Unit, onCompact: () -> Unit, onRewind: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val accent = if (term) TermOrange else MaterialTheme.colorScheme.primary
    val turn by animateFloatAsState(if (open) 45f else 0f, label = "plus")
    Box {
        Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClickLabel = "첨부·압축·되돌리기") { open = true }, contentAlignment = Alignment.Center) {
            Ic(R.drawable.ic_add, if (open) accent else if (term) TermDim else MaterialTheme.colorScheme.onSurfaceVariant, Modifier.rotate(turn), size = 24.dp, desc = "더 보기")
        }
        DropdownMenu(
            expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(14.dp),
            containerColor = if (term) TermBar else MaterialTheme.colorScheme.surfaceContainer,
            border = if (term) BorderStroke(1.dp, TermLine) else null,
        ) {
            val why = if (calm) null else "일하는 중에는 쓸 수 없어요"
            PlusItem(R.drawable.ic_attach, 45f, "파일 첨부", "PC로 올리고 경로를 넣어요", term, true) { open = false; onAttach() }
            PlusItem(R.drawable.ic_compress, 0f, "대화 압축", why ?: "/compact · 요약해서 컨텍스트 비우기", term, calm) { open = false; onCompact() }
            PlusItem(R.drawable.ic_history, 0f, "되돌리기", why ?: "이전 질문 시점으로 돌아가기", term, calm) { open = false; onRewind() }
        }
    }
}

/** ＋ 메뉴 한 줄: 둥근 네모 안의 아이콘(강조색), 제목과 작은 설명 */
@Composable
internal fun PlusItem(icon: Int, turn: Float, title: String, sub: String, term: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val accent = if (term) TermOrange else MaterialTheme.colorScheme.primary
    val fg = if (term) TermText else MaterialTheme.colorScheme.onSurface
    val dim = if (term) TermDim else MaterialTheme.colorScheme.onSurfaceVariant
    val a = if (enabled) 1f else 0.4f
    DropdownMenuItem(
        enabled = enabled, onClick = onClick, modifier = Modifier.widthIn(min = 248.dp),
        leadingIcon = {
            Box(Modifier.size(34.dp).background(accent.copy(alpha = 0.14f * a), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Ic(icon, accent.copy(alpha = a), Modifier.rotate(turn), size = 19.dp)
            }
        },
        text = {
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(title, color = fg.copy(alpha = a), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(sub, color = dim.copy(alpha = a), fontSize = 11.sp)
            }
        },
    )
}

/**
 * 되돌리기: 내가 보낸 질문들(최근 것이 위)을 카드로 보이고, 하나를 누르면 확인을 받는다. 되면 그 질문 바로 앞으로 돌아가(같은 세션)
 * 그 질문을 입력 줄에 다시 넣는다 — 고쳐서 다시 보내면 된다. 슬래시 명령은 고를 수 없고, 세션의 첫 질문도(그 앞이 없다) 고를 수 없다 —
 * 더 옛 이벤트가 PC 에 남아 있으면(older) 받아 둔 첫 질문은 세션의 첫 질문이 아니다
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RewindSheet(evs: List<AgEv>, older: Boolean, term: Boolean, onDismiss: () -> Unit, onRewind: suspend (AgEv, String) -> Unit) {
    class Turn(val you: AgEv, val tools: Int, val reply: String)
    val turns = remember(evs) {
        val starts = evs.indices.filter { evs[it].kind == "you" }
        starts.mapIndexed { k, i ->
            val part = evs.subList(i + 1, starts.getOrNull(k + 1) ?: evs.size)
            Turn(evs[i], part.count { it.kind == "tool" }, part.firstOrNull { it.kind == "text" }?.text.orEmpty().replace('\n', ' '))
        }.let { if (older) it else it.drop(1) }.filter { !it.you.text.trimStart().startsWith("/") }.reversed()
    }
    var pick by remember { mutableStateOf<Turn?>(null) }
    var what by remember { mutableStateOf("chat") }                 // 무엇을 되돌리나: chat(대화만) · code(코드만) · both(둘 다)
    var busy by remember { mutableStateOf(false) }
    var why by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val fg = if (term) TermText else MaterialTheme.colorScheme.onSurface
    val dim = if (term) TermDim else MaterialTheme.colorScheme.onSurfaceVariant
    val accent = if (term) TermOrange else MaterialTheme.colorScheme.primary
    val card = if (term) Color(0xFF2A2A2A) else MaterialTheme.colorScheme.surfaceContainerHigh
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = if (term) TermBar else MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).background(accent.copy(alpha = 0.14f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                    Ic(R.drawable.ic_history, accent, size = 20.dp)
                }
                Text("되돌리기", color = fg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 10.dp))
            }
            Text("고른 질문 바로 앞으로 돌아갑니다. 대화·코드 중 무엇을 되돌릴지는 다음 창에서 고릅니다.", color = dim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp, bottom = 14.dp))
            if (turns.isEmpty()) Text("되돌릴 질문이 없습니다. (첫 질문으로는 되돌릴 수 없어요 — 새 세션을 여세요)", color = dim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 20.dp))
            LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(turns, key = { _, t -> t.you.seq }) { k, t ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(card)
                            .clickable { pick = t; what = "chat"; why = null }.padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (k == 0) "마지막 질문" else "${k}개 전", color = accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (t.tools > 0) Text("도구 ${t.tools}번", color = dim, fontSize = 11.sp)
                        }
                        Text(t.you.text, color = fg, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                        if (t.reply.isNotEmpty()) Text("↳ " + t.reply, color = dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }
    pick?.let { t ->
        val k = turns.indexOf(t)
        AlertDialog(
            onDismissRequest = { if (!busy) pick = null },
            title = { Text("여기로 되돌릴까요?", fontSize = 17.sp) },
            text = {
                Column {
                    Text(t.you.text, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(10.dp))
                    val gone = if (k > 0) "이 질문과 그 뒤 질문 ${k}개, 그 답들이" else "이 질문과 그 답이"
                    Column(Modifier.padding(top = 6.dp)) {
                        listOf("chat" to "대화만", "code" to "코드만", "both" to "대화와 코드 모두").forEach { (v, label) ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = !busy) { what = v },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = what == v, onClick = { what = v }, enabled = !busy)
                                Text(label, fontSize = 14.sp)
                            }
                        }
                    }
                    Text(
                        when (what) {
                            "code" -> "PC 파일을 이 질문을 보내기 직전 상태로 돌립니다. 대화는 그대로 둡니다."
                            "both" -> "$gone 대화에서 빠지고, PC 파일도 이 질문을 보내기 직전 상태로 돌아갑니다. 질문은 입력창에 다시 들어갑니다."
                            else -> "$gone 대화에서 빠지고, 질문은 입력창에 다시 들어갑니다. PC에서 이미 바뀐 파일은 그대로 남습니다."
                        } + if (what != "chat") "\n에이전트가 편집 도구로 고친 파일만 돌아갑니다(명령으로 바꾼 파일은 그대로)." else "",
                        fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp),
                    )
                    why?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true; why = null
                    scope.launch {
                        try { onRewind(t.you, what); pick = null } catch (e: RequestError) { why = e.message } finally { busy = false }
                    }
                }) { Text(if (busy) "되돌리는 중…" else "되돌리기") }
            },
            dismissButton = { TextButton(onClick = { pick = null }, enabled = !busy) { Text("취소") } },
        )
    }
}

/** 글의 깜박이 자리(고른 글이 있으면 그 자리)에 s 를 넣고, 깜박이는 넣은 것 뒤로. 앞뒤가 글자에 붙으면 한 칸씩 띄운다 */
internal fun insertAtCursor(v: TextFieldValue, s: String): TextFieldValue {
    val a = v.selection.min.coerceIn(0, v.text.length)
    val b = v.selection.max.coerceIn(0, v.text.length)
    val pre = if (a > 0 && !v.text[a - 1].isWhitespace()) " " else ""
    val post = if (b < v.text.length && v.text[b].isWhitespace()) "" else " "
    val add = pre + s + post
    return TextFieldValue(v.text.substring(0, a) + add + v.text.substring(b), TextRange(a + add.length))
}

/** 올리는 중인 파일: 클립 · 이름 · 진행 막대 · 퍼센트 · 취소(×) */
@Composable
internal fun UploadChip(u: AgUpload, term: Boolean, onCancel: () -> Unit) {
    val fg = if (term) TermText else MaterialTheme.colorScheme.onSurface
    val dim = if (term) TermDim else MaterialTheme.colorScheme.onSurfaceVariant
    val frac = if (u.size > 0) (u.got.toFloat() / u.size).coerceIn(0f, 1f) else 0f
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Ic(R.drawable.ic_attach, dim, Modifier.rotate(45f), size = 16.dp)
        Text(u.name, color = fg, fontFamily = if (term) Mono else null, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.padding(start = 4.dp).weight(1f, fill = false).widthIn(max = 180.dp))
        LinearProgressIndicator(
            progress = { frac }, modifier = Modifier.padding(horizontal = 8.dp).weight(1f),
            color = if (term) TermOrange else MaterialTheme.colorScheme.primary, trackColor = if (term) TermLine else MaterialTheme.colorScheme.surfaceVariant,
        )
        Text("${(frac * 100).toInt()}%", color = dim, fontFamily = if (term) Mono else null, fontSize = 11.sp)
        Box(Modifier.size(36.dp).clickable(onClickLabel = "올리기 취소", onClick = onCancel), contentAlignment = Alignment.Center) {
            Ic(R.drawable.ic_close, dim, size = 18.dp, desc = "올리기 취소")
        }
    }
}
