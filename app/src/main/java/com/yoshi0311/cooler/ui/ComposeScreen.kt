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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.R
import com.yoshi0311.cooler.data.hangulMatch
import com.yoshi0311.cooler.data.nameOf
import com.yoshi0311.cooler.data.net.ConnState
import com.yoshi0311.cooler.data.net.Person
import com.yoshi0311.cooler.data.net.filesOf
import com.yoshi0311.cooler.data.roleOf

const val TITLE_MAX = 30        // 쿨메신저의 제목 한도
private const val QUOTE_SHOWN = 600
/** 빈 칸의 안내 글(받는사람·참조의 「이름 · 초성」, 본문의 「내용」) 색 — 보조 글자색을 이만큼 흐리게 */
private const val HINT_ALPHA = 0.6f

/** 쿨메신저의 메시지 전송 창. 새 메시지·회신·전달을 한 화면으로 — 쓰던 글은 [AppViewModel.draft] 에 있다 */
@Composable
fun ComposeScreen(vm: AppViewModel, state: ConnState, onPick: (cc: Boolean) -> Unit, onBack: () -> Unit) {
    val draft by vm.draft.collectAsStateWithLifecycle()
    val sending by vm.sending.collectAsStateWithLifecycle()
    // 쓰던 글이 없으면(보내기에 성공했거나, 이 화면이 두 번 쌓였거나) 빈 화면으로 남지 않고 닫는다
    val d = draft ?: run { LaunchedEffect(Unit) { onBack() }; return }
    var failure by remember { mutableStateOf<String?>(null) }
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    val ink = MaterialTheme.colorScheme.onSurface
    val line = MaterialTheme.colorScheme.outline
    val field = TextStyle(color = ink, fontSize = 15.sp, lineHeight = 22.sp)

    val reply = d.mode == Draft.REPLY
    // 열리면 바로 본문부터 쓴다(제목은 없어도 된다)
    // 받는사람이 아직 없으면 받는사람 칸부터
    val bodyFocus = remember { FocusRequester() }
    val toFocus = remember { FocusRequester() }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { (if (!reply && d.tos.isEmpty()) toFocus else bodyFocus).requestFocus() } }
    val groups by vm.orgGroups.collectAsStateWithLifecycle()
    val everyone = remember(groups) { groups.flatMap { it.people }.distinctBy { it.id } }
    val tags by vm.tags.collectAsStateWithLifecycle()
    val tagNames = remember(tags) { tags.map { it.name } }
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

    Column(Modifier.fillMaxSize().navigationBarsPadding().keyboardPadding()) {
        HeaderBar {
            Ic(R.drawable.ic_close, Color.White, Modifier.clickable(onClick = onBack).padding(10.dp), desc = "닫기")
            HeaderTitle(when (d.mode) { Draft.REPLY -> "메시지 회신"; Draft.FORWARD -> "메시지 전달"; else -> "메시지 전송" })
        }
        // 칸 바깥(여백·빈 자리)을 눌러도 그 줄의 입력칸으로 간다 — 줄마다 따로 받고, 나머지 빈 곳은 본문
        Column(Modifier.weight(1f).fillMaxWidth().clickable(interactionSource = null, indication = null) { bodyFocus.requestFocus() }.verticalScroll(rememberScrollState())) {
            LabeledRow("제 목", onClick = { titleFocus.requestFocus() }) {
                BasicTextField(
                    value = d.title, onValueChange = { v -> vm.editDraft { it.copy(title = v.replace("\n", " ").take(TITLE_MAX)) } },
                    singleLine = true, textStyle = field, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), modifier = Modifier.weight(1f).focusRequester(titleFocus),
                )
                Text("${d.title.length}/$TITLE_MAX", color = sub, fontSize = 12.sp)
            }
            if (reply) {
                LabeledRow("받는사람") { Text(toLabel, color = ink, fontSize = 15.sp, modifier = Modifier.weight(1f)) }
            } else {
                PeopleRow("받는사람", d.tos, everyone, tagNames, toFocus, onAdd = { vm.addPerson(it, cc = false) }, onTag = { vm.addPeople(vm.tagPeople(it), cc = false) }, tagSize = { vm.tagPeople(it).size }, onOrg = { onPick(false) }, onRemove = vm::removePerson)
                PeopleRow("참 조", d.ccs, everyone, tagNames, null, onAdd = { vm.addPerson(it, cc = true) }, onTag = { vm.addPeople(vm.tagPeople(it), cc = true) }, tagSize = { vm.tagPeople(it).size }, onOrg = { onPick(true) }, onRemove = vm::removePerson)
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 160.dp).padding(14.dp)) {
                if (d.body.isEmpty()) Text("내용", color = sub.copy(alpha = HINT_ALPHA), fontSize = 15.sp)     // 받는사람·참조 칸의 안내 글과 같은 색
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
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Ic(R.drawable.ic_attach, sub, size = 15.dp)
                        Text(" ${f.name}  함께 전달", color = sub, fontSize = 13.sp)
                    }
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
                modifier = Modifier.background(if (on) HeaderBlueDeep else line, RoundedCornerShape(8.dp)).clickable(enabled = on) { vm.send { err -> failure = err } }
                    .padding(horizontal = 22.dp, vertical = 10.dp),
            )
        }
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

/**
 * 받는사람·참조 칸: 고른 사람들(누르면 뺀다) 뒤에 이름을 치는 칸. 치는 동안 맞는 사람이 아래에 알약 버튼으로 뜨고,
 * 누르면 들어간다("홍ㄱ"·"ㅎㄱㄷ"도 된다). 이름이 걸리는 태그도 앞에 뜨고, 누르면 그 태그의 사람들이 한꺼번에 들어간다.
 * 오른쪽 아이콘은 조직도에서 고르기
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeopleRow(
    label: String, people: List<Person>, everyone: List<Person>, tags: List<String>, focus: FocusRequester?,
    onAdd: (Person) -> Unit, onTag: (String) -> Unit, tagSize: (String) -> Int, onOrg: () -> Unit, onRemove: (Person) -> Unit,
) {
    val line = MaterialTheme.colorScheme.outline
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    val ink = MaterialTheme.colorScheme.onSurface
    val pill = RoundedCornerShape(50)
    var q by remember { mutableStateOf("") }
    val found = remember(q, everyone, people) {
        val t = q.trim()
        if (t.isEmpty()) emptyList() else everyone.filter { e -> people.none { it.id == e.id } && hangulMatch(e.name, t) }.take(8)
    }
    val foundTags = remember(q, tags) {
        val t = q.trim()
        if (t.isEmpty()) emptyList() else tags.filter { it.contains(t, true) || hangulMatch(it, t) }.map { it to tagSize(it) }.filter { it.second > 0 }.take(4)
    }
    val add = { p: Person -> onAdd(p); q = "" }
    val own = remember { FocusRequester() }
    val fr = focus ?: own
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clickable(interactionSource = null, indication = null) { fr.requestFocus() }.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = sub, fontSize = 13.sp, modifier = Modifier.width(64.dp))
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                people.forEach { p ->
                    Row(
                        Modifier.background(MaterialTheme.colorScheme.surfaceVariant, pill).clickable { onRemove(p) }.padding(start = 10.dp, end = 7.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(p.name, fontSize = 14.sp, color = ink)
                        Ic(R.drawable.ic_close, sub, Modifier.padding(start = 3.dp), size = 14.dp, desc = "빼기")
                    }
                }
                BasicTextField(
                    value = q, onValueChange = { q = it.replace("\n", "") }, singleLine = true,
                    textStyle = TextStyle(color = ink, fontSize = 15.sp), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { found.singleOrNull()?.let(add) }),      // 한 명만 남았으면 엔터로 넣는다
                    modifier = Modifier.width(110.dp).padding(vertical = 5.dp).focusRequester(fr),
                    decorationBox = { inner ->
                        Box { if (q.isEmpty()) Text("이름 · 초성", color = sub.copy(alpha = HINT_ALPHA), fontSize = 15.sp); inner() }
                    },
                )
            }
            Ic(R.drawable.ic_account_tree, HeaderBlueDeep, Modifier.clickable(onClick = onOrg).padding(8.dp), size = 22.dp, desc = "조직도에서 고르기")
        }
        if (found.isNotEmpty() || foundTags.isNotEmpty()) {
            FlowRow(Modifier.padding(start = 78.dp, end = 14.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                foundTags.forEach { (name, n) -> TagPill("# $name  ${n}명", colorKey = name) { onTag(name); q = "" } }
                found.forEach { p ->
                    Text(
                        buildAnnotatedString {
                            append(p.name)
                            withStyle(SpanStyle(color = sub, fontSize = 12.sp)) { append("  " + p.dept.ifBlank { p.role }) }
                        },
                        fontSize = 14.sp, color = ink, maxLines = 1,
                        modifier = Modifier.border(1.dp, HeaderBlueDeep, pill).clickable { add(p) }.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        } else if (q.isNotBlank()) {
            Text("찾는 사람이 없습니다", color = sub, fontSize = 12.sp, modifier = Modifier.padding(start = 78.dp, bottom = 10.dp))
        }
        HorizontalDivider(color = line)
    }
}

@Composable
private fun LabeledRow(label: String, onClick: (() -> Unit)? = null, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(interactionSource = null, indication = null, onClick = onClick) else Modifier)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.width(64.dp))
            content()
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
    }
}
