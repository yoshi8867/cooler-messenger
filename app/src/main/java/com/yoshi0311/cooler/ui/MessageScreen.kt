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
import com.yoshi0311.cooler.data.net.MessageSync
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
            m?.let { MessageBody(it) { who = vm.personOf(it.sender) } }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceAround) {
            // 회신·전달은 받은 쪽지에만 있다(PC 가 받은 쪽지 번호로 한다)
            val cur = m?.takeIf { box == MessageSync.RECV }
            val tint = if (cur != null) HeaderBlueDeep else MaterialTheme.colorScheme.outline
            listOf(Triple(R.drawable.ic_reply, "메시지 회신", Draft.REPLY), Triple(R.drawable.ic_forward, "전달", Draft.FORWARD), Triple(R.drawable.ic_call, "전화", null)).forEach { (icon, label, mode) ->
                Row(
                    Modifier.clickable(enabled = cur != null) {
                        val c = cur ?: return@clickable
                        if (mode != null) onCompose(mode, c)
                        else {
                            // 개인 번호가 있으면 그리로, 없으면 직통(내선 앞 번호 + 내선)
                            val p = vm.personOf(c.sender)
                            val number = vm.phoneOf(p).ifEmpty { vm.directOf(p) }
                            if (number.isEmpty()) vm.notify("등록된 번호가 없습니다 (설정 → 교사 연락처)") else ctx.openUri("tel:$number")
                        }
                    }.padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Ic(icon, tint, size = 19.dp)
                    Text("  $label", color = tint, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
            }
        }
    }
    who?.let { p ->
        PersonSheet(p, p.id in favorites, vm.phoneOf(p), vm.directOf(p), vm.extOf(p), vm.dutyOf(p), onDismiss = { who = null }, onWrite = onWrite, onHistory = onHistory, onFavorite = { vm.toggleOrgFavorite(p.id) })
    }
}

@Composable
private fun MessageBody(m: MessageEntity, onSender: () -> Unit) {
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
    files.forEach { f ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).border(1.dp, line, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Ic(R.drawable.ic_attach, sub, size = 17.dp)
            Text(" " + f.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            val size = sizeLabel(f.size)
            if (size.isNotEmpty()) Text(size, color = sub, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
            Spacer(Modifier.width(8.dp))
            // 다음 단계에서 살아난다 — 지금은 흐리게만
            Text("메일로 받기", color = sub.copy(alpha = 0.5f), fontSize = 12.sp)
        }
    }
    Spacer(Modifier.height(16.dp))
}
