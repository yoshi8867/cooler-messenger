package com.yoshi0311.cooler.ui

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.data.net.AgEv
import com.yoshi0311.cooler.data.net.AgSession
import com.yoshi0311.cooler.data.net.ConnState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 생체인증(강한 것만). 안드로이드 9 미만은 안 된다 */
fun unlockAgent(ctx: Context, onOk: () -> Unit, onFail: (String) -> Unit) {
    if (Build.VERSION.SDK_INT < 28) { onFail("안드로이드 9 이상에서만 됩니다"); return }
    val ex = ctx.mainExecutor
    val b = BiometricPrompt.Builder(ctx).setTitle("에이전트 잠금 풀기").setSubtitle("PC의 에이전트에 일을 시킬 수 있게 됩니다")
    if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    b.setNegativeButton("취소", ex) { _, _ -> }
    b.build().authenticate(CancellationSignal(), ex, object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = onOk()
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = onFail(errString?.toString() ?: "인증하지 못했습니다")
    })
}

private val TermBg = Color(0xFF1E1E1E)
private val TermText = Color(0xFFDDDDDD)
private val TermDim = Color(0xFF8A8A8A)
private val TermGreen = Color(0xFF7FC97F)
private val TermRed = Color(0xFFE57373)
private val TermYellow = Color(0xFFF2C94C)
private val Danger = Color(0xFFC62828)

@Composable
fun AgentScreen(vm: AppViewModel, conn: ConnState) {
    val ag = vm.agent
    val ctx = LocalContext.current
    val paired by ag.paired.collectAsStateWithLifecycle()
    val locked by ag.locked.collectAsStateWithLifecycle()
    val sessions by ag.sessions.collectAsStateWithLifecycle()
    val dirs by ag.dirs.collectAsStateWithLifecycle()
    val events by ag.events.collectAsStateWithLifecycle()
    val cmds by ag.cmds.collectAsStateWithLifecycle()
    val current by ag.current.collectAsStateWithLifecycle()
    var term by rememberSaveable { mutableStateOf(true) }       // 명령창 모양 / 채팅 모양
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { ag.notices.collect { vm.notify(it) } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { ag.checkIdle() }     // 탭을 열 때·앱으로 돌아올 때

    // 잠금이 걸린 채로 누른 것: 인증하고 나서 한다
    fun guarded(action: () -> Unit) {
        if (!locked) action() else unlockAgent(ctx, { ag.unlocked(); action() }, { vm.notify(it) })
    }

    val sess = sessions.firstOrNull { it.sid == current }
    ModalNavigationDrawer(
        drawerState = drawer, gesturesEnabled = paired && !locked,
        drawerContent = {
            ModalDrawerSheet(Modifier.widthIn(max = 320.dp)) {
                Column(Modifier.statusBarsPadding().padding(12.dp)) {
                    Text("새 세션", fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        dirs.forEach { d ->
                            OutlinedButton(onClick = { ag.open(null); newDir = d; scope.launch { drawer.close() } }) { Text(d) }
                        }
                    }
                    if (dirs.isEmpty()) Text("PC 설정(agent_dirs)에 작업 폴더가 없습니다", color = MaterialTheme.colorScheme.outline, fontSize = 13.sp)
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text("세션", fontWeight = FontWeight.Bold)
                    LazyColumn(Modifier.weight(1f)) {
                        items(sessions, key = { it.sid }) { s ->
                            Column(
                                Modifier.fillMaxWidth().clickable { ag.open(s.sid); scope.launch { drawer.close() } }
                                    .background(if (s.sid == current) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                                    .padding(vertical = 8.dp, horizontal = 6.dp),
                            ) {
                                Text(s.name.ifEmpty { "(이름 없음)" }, maxLines = 1, fontWeight = FontWeight.SemiBold)
                                Text("${s.dir} · ${stateLabel(s.state)} · ${ago(s.at)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    TextButton(onClick = { ag.unpair(); scope.launch { drawer.close() } }) { Text("에이전트 연동 해제", color = Danger) }
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            HeaderBar {
                if (paired && !locked) Text("☰", color = Color.White, fontSize = 22.sp, modifier = Modifier.clickable { scope.launch { drawer.open() } }.padding(end = 12.dp))
                HeaderTitle(sess?.name?.ifEmpty { null } ?: "에이전트", Modifier.weight(1f))
                if (paired && !locked) {
                    Text(if (term) "채팅" else "명령창", color = Color.White, fontSize = 13.sp,
                        modifier = Modifier.clickable { term = !term }.padding(horizontal = 8.dp, vertical = 4.dp))
                    // 긴급 정지: 누르면 곧바로 모든 세션을 끝낸다
                    Text("정지", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.background(Danger, RoundedCornerShape(4.dp)).clickable { guarded { ag.stopAll() } }.padding(horizontal = 10.dp, vertical = 4.dp))
                    Spacer(Modifier.size(8.dp))
                }
                StatePill(conn)
            }
            when {
                !paired -> Notice(
                    "PC의 Claude Code에 폰에서 일을 시키는 곳입니다.\n\n" +
                        "교무실 PC 꿀메신저PC의 설정 → 「에이전트 연동…」 QR을 폰 카메라로 찍어 주세요. " +
                        "열쇠는 이 폰의 지문(생체인증)에 묶여, 30분 동안 쓰지 않으면 다시 잠깁니다.",
                )
                locked -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("잠겨 있습니다", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("지문(생체인증)으로 풉니다. 30분 동안 쓰지 않으면 다시 잠깁니다.", color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(vertical = 12.dp))
                    Button(onClick = { unlockAgent(ctx, { ag.unlocked() }, { vm.notify(it) }) }) { Text("잠금 풀기") }
                }
                else -> Body(vm, sess, events[current].orEmpty(), cmds[current].orEmpty(), dirs, term, ::guarded)
            }
        }
    }
}

/** 새 세션을 열 폴더(서랍에서 고른 것). 화면을 돌려도 남게 밖에 둔다 */
private var newDir by mutableStateOf<String?>(null)

@Composable
private fun Body(vm: AppViewModel, sess: AgSession?, evs: List<AgEv>, cmds: List<String>, dirs: List<String>, term: Boolean, guarded: (() -> Unit) -> Unit) {
    val ag = vm.agent
    var input by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    LaunchedEffect(evs.size) { if (evs.isNotEmpty()) list.animateScrollToItem(evs.size - 1) }
    val answered = remember(evs) { evs.filter { it.kind == "asked" }.map { it.ask }.toSet() }
    val dir = if (sess == null) (newDir ?: dirs.firstOrNull()) else null

    Column(Modifier.fillMaxSize().background(if (term) TermBg else MaterialTheme.colorScheme.background)) {
        if (sess == null) {
            Notice(
                if (dirs.isEmpty()) "PC에서 세션 목록을 받는 중입니다…"
                else "새 세션 — 작업 폴더: ${dir}\n(왼쪽 위 ☰ 에서 폴더나 지난 세션을 고릅니다)",
                Modifier.weight(1f), color = if (term) TermDim else MaterialTheme.colorScheme.outline,
            )
        } else {
            SelectionContainer(Modifier.weight(1f)) {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(if (term) 2.dp else 8.dp)) {
                    items(evs, key = { it.seq }) { e ->
                        if (e.kind == "ask") AskCard(e, pending = e.ask !in answered && e.until > now, now = now, term = term) { allow -> guarded { ag.answer(sess.sid, e.ask, allow) } }
                        else if (term) TermLine(e) else ChatLine(e)
                    }
                }
            }
        }
        if (sess?.state == "off") {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("끝난 세션입니다", Modifier.weight(1f), color = if (term) TermDim else MaterialTheme.colorScheme.outline)
                Button(onClick = { guarded { ag.resume(sess, input.trim()); input = "" } }) { Text("이어 가기") }
            }
        }
        // 슬래시 명령어 고르기
        if (input.startsWith("/") && !input.contains(' ')) {
            val hits = cmds.filter { it.startsWith(input.drop(1)) }.take(12)
            if (hits.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                hits.forEach { c -> OutlinedButton(onClick = { input = "/$c " }) { Text("/$c", fontSize = 12.sp) } }
            }
        }
        Row(Modifier.fillMaxWidth().keyboardPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                input, { input = it }, Modifier.weight(1f), maxLines = 6,
                placeholder = { Text(if (sess == null) "무엇을 할까요? (첫 말로 세션을 엽니다)" else "말하기 — / 로 명령어") },
            )
            Spacer(Modifier.size(6.dp))
            val can = input.isNotBlank() && (sess == null && dir != null || sess != null && sess.state != "off")
            Button(onClick = {
                val text = input.trim()
                guarded {
                    if (sess == null) ag.newSession(dir!!, text) else ag.say(sess.sid, text)
                    input = ""
                }
            }, enabled = can) { Text("보내기") }
        }
    }
}

@Composable
private fun Notice(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.outline) {
    Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Text(text, color = color) }
}

/** 명령창 모양: 터미널의 Claude Code 처럼 */
@Composable
private fun TermLine(e: AgEv) {
    val mono = FontFamily.Monospace
    when (e.kind) {
        "you" -> Text("> " + e.text, color = HeaderBlue, fontFamily = mono, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
        "text" -> Text("● " + e.text, color = TermText, fontFamily = mono, fontSize = 13.sp)
        "tool" -> Text("⏺ ${e.tool}(${e.brief})", color = TermGreen, fontFamily = mono, fontSize = 12.sp, maxLines = 3)
        "tool_end" -> Text("  ⎿ " + e.brief.ifEmpty { if (e.ok) "끝" else "실패" }, color = if (e.ok) TermDim else TermRed, fontFamily = mono, fontSize = 12.sp, maxLines = 4)
        "asked" -> Text("  ⎿ " + askedLabel(e), color = if (e.allow) TermGreen else TermRed, fontFamily = mono, fontSize = 12.sp)
        "done" -> Text("─ 끝" + (if (e.turns > 0) " (${e.turns}턴)" else "") + (if (!e.ok) " · 오류" else ""), color = TermDim, fontFamily = mono, fontSize = 11.sp)
        "err" -> Text("✗ " + e.why, color = TermRed, fontFamily = mono, fontSize = 13.sp)
        else -> {}
    }
}

/** 채팅 모양: 내 말은 오른쪽, 에이전트 말은 왼쪽, 도구는 작은 줄 */
@Composable
private fun ChatLine(e: AgEv) {
    val outline = MaterialTheme.colorScheme.outline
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
        else -> {}
    }
}

/** 승인 요청. 기다리는 동안만 단추가 있다 — 시간이 지나면 PC 가 거부한다 */
@Composable
private fun AskCard(e: AgEv, pending: Boolean, now: Long, term: Boolean, onAnswer: (Boolean) -> Unit) {
    val fg = if (term) TermText else MaterialTheme.colorScheme.onSurface
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .background(if (term) Color(0xFF2D2A1E) else Color(0xFFFFF6D6), RoundedCornerShape(8.dp)).padding(10.dp),
    ) {
        Text("승인 요청 · ${e.tool}" + (if (e.why.isNotEmpty()) " (${e.why})" else ""), color = if (term) TermYellow else Color(0xFF8A6D00), fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Text(e.brief, color = fg, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
        if (pending) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${((e.until - now) / 1000).coerceAtLeast(0)}초 남음 (답이 없으면 거부)", color = if (term) TermDim else MaterialTheme.colorScheme.outline, fontSize = 12.sp, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { onAnswer(false) }) { Text("거부") }
            Spacer(Modifier.size(6.dp))
            Button(onClick = { onAnswer(true) }, colors = ButtonDefaults.buttonColors(containerColor = HeaderBlueDeep)) { Text("허용") }
        }
    }
}

private fun askedLabel(e: AgEv) = when {
    e.allow -> "허용함"
    e.by == "timeout" -> "시간이 지나 거부됨"
    e.by == "stop" -> "정지로 거부됨"
    else -> "거부함"
}

private fun stateLabel(s: String) = when (s) {
    "run" -> "일하는 중"; "ask" -> "승인 기다림"; "idle" -> "기다림"; else -> "끝남"
}

private fun ago(at: Long): String {
    val m = (System.currentTimeMillis() - at) / 60_000
    return when { m < 1 -> "방금"; m < 60 -> "${m}분 전"; m < 1440 -> "${m / 60}시간 전"; else -> "${m / 1440}일 전" }
}
