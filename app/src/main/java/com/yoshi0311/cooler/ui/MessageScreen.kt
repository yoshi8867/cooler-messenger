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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import com.yoshi0311.cooler.R
import com.yoshi0311.cooler.data.MessageEntity
import com.yoshi0311.cooler.data.nameOf
import com.yoshi0311.cooler.data.namesOf
import com.yoshi0311.cooler.data.net.Fetch
import com.yoshi0311.cooler.data.net.FileFetcher
import com.yoshi0311.cooler.data.net.FileInfo
import com.yoshi0311.cooler.data.net.MessageSync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.yoshi0311.cooler.data.net.Person
import com.yoshi0311.cooler.data.net.filesOf
import com.yoshi0311.cooler.data.roleOf
import com.yoshi0311.cooler.data.sizeLabel

/** 메시지 읽기. 열면 읽음으로 바꾼다(폰 안에서만 — 쿨메신저에서는 그대로 안 읽음) */
@Composable
fun MessageScreen(vm: AppViewModel, box: String, key: Long, onBack: () -> Unit, onCompose: (mode: String, m: MessageEntity) -> Unit, onWrite: (Person) -> Unit, onHistory: (Person) -> Unit) {
    var who by remember { mutableStateOf<Person?>(null) }
    val favorites by vm.orgFavorites.collectAsStateWithLifecycle()
    val flow = remember(box, key) { vm.message(box, key) }
    val m by flow.collectAsStateWithLifecycle(initialValue = null)
    LaunchedEffect(box, key) { vm.markRead(box, key) }
    val ctx = LocalContext.current
    val fetches by vm.fetches.collectAsStateWithLifecycle()
    var askFile by remember { mutableStateOf<Pair<Int, FileInfo>?>(null) }   // 이동통신망에서 받을지 묻는 중

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HeaderBar {
            Ic(R.drawable.ic_arrow_back, Color.White, Modifier.clickable(onClick = onBack).padding(10.dp), size = 24.dp, desc = "뒤로")
            HeaderTitle("메시지", Modifier.weight(1f).padding(horizontal = 4.dp))
            Ic(
                if (m?.starred == true) R.drawable.ic_star else R.drawable.ic_star_outline, Color.White,
                Modifier.clickable { vm.toggleStar(box, key) }.padding(10.dp), size = 26.dp, desc = "별표",
            )
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            m?.let { MessageBody(it, fetches, onFile = { i, f -> if (vm.tapFile(box, key, i, f.size)) askFile = i to f }) { who = vm.personOf(it.sender) } }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceAround) {
            // 회신은 받은 쪽지에만. 전달은 보낸 쪽지도 된다(원문을 붙인 새 글 — 첨부는 따라가지 않는다).
            // 내선: 받은 쪽지는 보낸 사람, 보낸 쪽지는 받는 사람이 한 명일 때 그 사람
            val cur = m
            val sent = box == MessageSync.SENT
            val other = cur?.let { c -> if (!sent) vm.personOf(c.sender) else c.sender.split(';').filter { it.isNotBlank() }.singleOrNull()?.let { vm.personOf(it) } }
            listOf(
                Triple(R.drawable.ic_reply, "회신", cur != null && !sent),
                Triple(R.drawable.ic_forward, "전달", cur != null),
                Triple(R.drawable.ic_copy, "복사", cur != null),
                Triple(R.drawable.ic_call, "내선", other != null),
            ).forEachIndexed { i, (icon, label, on) ->
                val tint = if (on) HeaderBlueDeep else MaterialTheme.colorScheme.outline
                Row(
                    Modifier.clickable(enabled = on) {
                        val c = cur ?: return@clickable
                        when (i) {
                            0 -> onCompose(Draft.REPLY, c)
                            1 -> onCompose(Draft.FORWARD, c)
                            2 -> {
                                ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("메시지", c.text))
                                if (android.os.Build.VERSION.SDK_INT < 33) vm.notify("본문을 복사했습니다")   // 13부터는 안드로이드가 알아서 알려 준다
                            }
                            else -> {
                                val number = other?.let { vm.directOf(it) }.orEmpty()
                                if (number.isEmpty()) vm.notify("내선번호를 모릅니다 (설정 → 교사 연락처, 내선 앞 번호)") else ctx.openUri("tel:$number")
                            }
                        }
                    }.padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Ic(icon, tint, size = 19.dp)
                    Text("  $label", color = tint, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
            }
        }
    }
    askFile?.let { (i, f) ->
        AlertDialog(
            onDismissRequest = { askFile = null },
            title = { Text("이동통신망으로 받을까요?") },
            text = { Text(f.name + "  " + sizeLabel(f.size).ifEmpty { "(용량 모름)" } + "\n와이파이가 아니라서 데이터 요금이 나갈 수 있습니다.") },
            confirmButton = { TextButton(onClick = { askFile = null; vm.tapFile(box, key, i, f.size, sure = true) }) { Text("받기") } },
            dismissButton = { TextButton(onClick = { askFile = null }) { Text("취소") } },
        )
    }
    who?.let { p ->
        PersonSheet(p, p.id in favorites, vm.phoneOf(p), vm.directOf(p), vm.extOf(p), vm.dutyOf(p), onDismiss = { who = null }, onWrite = onWrite, onHistory = onHistory, onFavorite = { vm.toggleOrgFavorite(p.id) })
    }
}

@Composable
private fun MessageBody(m: MessageEntity, fetches: Map<String, Fetch>, onFile: (Int, FileInfo) -> Unit, onSender: () -> Unit) {
    val sent = m.box == MessageSync.SENT
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    val line = MaterialTheme.colorScheme.outline
    val files = remember(m.filesJson) { filesOf(m.filesJson) }
    val uri = LocalUriHandler.current

    SelectionContainer {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(m.title.ifBlank { "(제목 없음)" }, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            if (sent) {
                // 보낸 쪽지의 from 칸은 받는 사람들이다
                Text("받는사람 " + namesOf(m.sender).joinToString(", "), color = sub, fontSize = 13.sp)
            } else {
                val role = roleOf(m.sender)
                Text(
                    buildAnnotatedString {
                        append("보낸사람 ")
                        withStyle(SpanStyle(color = HeaderBlueDeep, fontWeight = FontWeight.SemiBold)) { append(nameOf(m.sender)) }
                        if (role.isNotEmpty()) append(" ($role)")
                        append(" ›")
                    },
                    color = sub, fontSize = 13.sp, modifier = Modifier.clickable(onClick = onSender),
                )
                if (m.toLine.isNotBlank()) Text("받는사람 " + m.toLine, color = sub, fontSize = 13.sp)
            }
            if (m.ccLine.isNotBlank()) Text("참조 " + m.ccLine, color = sub, fontSize = 13.sp)
            Text(m.at, color = sub, fontSize = 13.sp)
        }
    }
    HorizontalDivider(color = line)
    SelectionContainer {
        Text(m.text, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, lineHeight = 23.sp, modifier = Modifier.fillMaxWidth().padding(14.dp))
    }
    if (m.cut) {
        Text("(너무 길어 잘렸습니다 — PC에서 확인)", color = sub, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
    }
    if (m.link.isNotBlank()) {
        Text(
            m.link, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, textDecoration = TextDecoration.Underline,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp).clickable { runCatching { uri.openUri(m.link.trim()) } },
        )
    }
    files.forEachIndexed { i, f ->
        // 줄을 누르면: 받기 → (받는 중이면) 취소 → (다 받았으면) 열기
        val st = fetches[FileFetcher.id(m.box, m.key, i)]
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).border(1.dp, line, RoundedCornerShape(8.dp)).clickable { onFile(i, f) }.padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 이름이 두 줄이 되어도 아이콘·용량·받기가 글 덩어리의 한가운데에 오게: 줄 높이를 글자에 맞추고 위아래를 똑같이 둔다
            val even = TextStyle(lineHeight = 19.sp, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))
            Ic(R.drawable.ic_attach, sub, size = 17.dp)
            Spacer(Modifier.width(6.dp))
            Text(f.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, style = even, modifier = Modifier.weight(1f))
            val size = sizeLabel(f.size)
            if (size.isNotEmpty()) Text(size, color = sub, fontSize = 12.sp, style = even, modifier = Modifier.padding(start = 6.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                when (st) {
                    is Fetch.Running -> (if (st.size > 0) "${st.got * 100 / st.size}%" else "받는 중…") + " · 취소"
                    is Fetch.Done -> "열기"
                    is Fetch.Failed -> "다시 받기"
                    null -> "받기"
                },
                color = HeaderBlueDeep, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, style = even,
            )
        }
        if (st is Fetch.Failed) Text(st.why, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
    }
    Spacer(Modifier.height(16.dp))
}
