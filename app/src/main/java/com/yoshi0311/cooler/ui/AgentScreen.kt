package com.yoshi0311.cooler.ui

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.material3.IconButton
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.R
import com.yoshi0311.cooler.data.net.ConnState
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

// 명령창 모양의 색 — 윈도우 명령창(검은 바탕, 밝은 회색 글씨)에 터미널 Claude Code 의 주황·연보라
internal val TermBg = Color(0xFF0C0C0C)
internal val TermText = Color(0xFFD4D4D4)
internal val TermDim = Color(0xFF8A8A8A)
internal val TermLine = Color(0xFF4A4A4A)
internal val TermBar = Color(0xFF1F1F1F)      // 명령창의 제목 줄
internal val TermGreen = Color(0xFF4EBA65)
internal val TermRed = Color(0xFFFF6B80)
internal val TermOrange = Color(0xFFD97757)
internal val TermAsk = Color(0xFFB1B9F9)
internal val Mono = FontFamily.Monospace
internal val Danger = Color(0xFFC62828)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AgentScreen(vm: AgentViewModel, conn: ConnState, onFiles: () -> Unit = {}, leaving: () -> Boolean = { false }) {
    val ag = vm
    val ctx = LocalContext.current
    val paired by ag.paired.collectAsStateWithLifecycle()
    val locked by ag.locked.collectAsStateWithLifecycle()
    val sessions by ag.sessions.collectAsStateWithLifecycle()
    val root by ag.root.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }               // 「새 세션」의 폴더 창
    val events by ag.events.collectAsStateWithLifecycle()
    val cmds by ag.cmds.collectAsStateWithLifecycle()
    val older by ag.older.collectAsStateWithLifecycle()
    val fetching by ag.fetching.collectAsStateWithLifecycle()
    val current by ag.current.collectAsStateWithLifecycle()
    val perm by ag.perm.collectAsStateWithLifecycle()
    var term by rememberSaveable { mutableStateOf(true) }       // 명령창 모양 / 채팅 모양
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { ag.notices.collect { vm.notify(it) } }
    // 잠겨 있으면 「잠금 풀기」를 누르지 않아도 지문 창을 바로 띄운다 — 탭을 열 때·앱으로 돌아올 때·쓰다가 잠겼을 때 한 번씩.
    // 취소하면 다시 띄우지 않는다(빈 화면을 누르면 다시 뜬다). 탭이나 앱을 나갔다 오면 다시 띄운다.
    // 쪽지 알림을 눌러 돌아온 것처럼 곧 다른 화면으로 넘어갈 참이면(leaving) 띄우지 않는다 — 이 화면이 잠깐 다시 보일 뿐이다
    var prompted by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { prompted = false }
    val autoUnlock = {
        if (paired && locked && !prompted && !leaving() && Build.VERSION.SDK_INT >= 28) {
            prompted = true
            unlockAgent(ctx, { ag.unlocked() }, { vm.notify(it) })
        }
    }
    LaunchedEffect(paired, locked) { if (!locked) prompted = false else autoUnlock() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { ag.checkIdle(); autoUnlock() }     // 탭을 열 때·앱으로 돌아올 때

    // 잠금이 걸린 채로 누른 것: 인증하고 나서 한다
    fun guarded(action: () -> Unit) {
        if (!locked) action() else unlockAgent(ctx, { ag.unlocked(); action() }, { vm.notify(it) })
    }

    val sess = sessions.firstOrNull { it.sid == current }
    var renaming by remember { mutableStateOf<String?>(null) }      // 세션 이름을 고치는 중이면 그 글
    renaming?.let { text ->
        val done = { renaming = null }
        AlertDialog(
            onDismissRequest = done,
            title = { Text("세션 이름") },
            text = {
                OutlinedTextField(
                    text, { renaming = it.take(60) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    // 오른쪽 ×: 글을 한 번에 비운다(글이 있을 때만)
                    trailingIcon = if (text.isEmpty()) null else {
                        { IconButton(onClick = { renaming = "" }) { Ic(R.drawable.ic_close, MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp, desc = "지우기") } }
                    },
                )
            },
            confirmButton = {
                TextButton(enabled = text.isNotBlank() && sess != null, onClick = { val name = text.trim(); done(); sess?.let { s -> guarded { ag.rename(s.sid, name) } } }) { Text("저장") }
            },
            dismissButton = { TextButton(onClick = done) { Text("취소") } },
        )
    }
    ModalNavigationDrawer(
        drawerState = drawer, gesturesEnabled = paired && !locked,
        drawerContent = {
            ModalDrawerSheet(Modifier.widthIn(max = 320.dp)) {
                Column(Modifier.statusBarsPadding().padding(12.dp)) {
                    // 새 세션: 누르면 폴더 창이 뜬다 — 타고 내려가(또는 새 폴더를 만들어) 「세션 시작」
                    val pick = { d: String -> ag.open(null); vm.newDir = d; scope.launch { drawer.close() } }
                    if (root == null) Text("PC에서 폴더 정보를 받는 중입니다…", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        OutlinedButton(onClick = { picking = true }) { Text("＋ 새 세션") }
                    }
                    if (picking) FolderPicker(vm, root.orEmpty(), onDismiss = { picking = false }) { d -> picking = false; pick(d) }
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    // 권한 모드(Claude Code 의 permission mode): PC 에 하나 — 모든 세션에 곧바로 먹는다. 옛 PC(모름)는 고르지 못한다.
                    // 접고 펼 수 있다 — 접으면 제목 줄에 지금 모드만 보인다(처음엔 접혀 있다)
                    var permOpen by rememberSaveable { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().clickable { permOpen = !permOpen }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("권한 모드", fontWeight = FontWeight.Bold)
                        val curName = PERM_MODES.firstOrNull { it.first == perm }?.second
                        if (curName != null) Text(
                            " · $curName", fontSize = 14.sp, color = if (perm == "auto") Danger else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, modifier = Modifier.weight(1f),
                        ) else Spacer(Modifier.weight(1f))
                        Chevron(permOpen, { permOpen = !permOpen }, MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!permOpen) Unit
                    else if (perm.isEmpty()) Text("PC의 꿀메신저PC를 새 판으로 바꾸면 고를 수 있습니다", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else PERM_MODES.forEach { (v, name, note) ->
                        Row(
                            Modifier.fillMaxWidth().clickable { if (perm != v) guarded { ag.setPerm(v) } }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = perm == v, onClick = { if (perm != v) guarded { ag.setPerm(v) } })
                            Column(Modifier.weight(1f)) {
                                Text(name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (v == "auto") Danger else MaterialTheme.colorScheme.onSurface)
                                Text(note, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 16.sp)
                            }
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text("세션", fontWeight = FontWeight.Bold)
                    // 길게 누른 줄에만 휴지통이 뜬다. 휴지통을 누르면 지우고, 다른 데를 누르거나 서랍을 닫으면 사라진다
                    var held by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(drawer.isClosed) { if (drawer.isClosed) held = null }
                    LazyColumn(Modifier.weight(1f)) {
                        items(sessions, key = { it.sid }) { s ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .combinedClickable(
                                        onClick = { if (held != null) held = null else { ag.open(s.sid); scope.launch { drawer.close() } } },
                                        onLongClick = { held = s.sid },
                                    )
                                    .background(if (s.sid == current || s.sid == held) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                                    .padding(vertical = 8.dp, horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(s.name.ifEmpty { "(이름 없음)" }, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                    Text("${dirLabel(s.dir, root)} · ${stateLabel(s.state)} · ${ago(s.at)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (s.sid == held) Ic(
                                    R.drawable.ic_delete, Danger, desc = "세션 지우기", size = 22.dp,
                                    modifier = Modifier.clickable { held = null; guarded { ag.delete(s.sid) } }.padding(8.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            // 머리띠는 명령창 모양일 때도 다른 화면과 같은 테마 색
            HeaderBar {
                if (paired && !locked) Text("☰", color = Color.White, fontSize = 22.sp, modifier = Modifier.clickable { scope.launch { drawer.open() } }.padding(end = 12.dp))
                Text(
                    sess?.name?.ifEmpty { null } ?: "에이전트", color = Color.White,
                    fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    // 세션 이름을 누르면 고친다(처음에는 첫 말의 앞머리가 이름이다)
                    modifier = Modifier.weight(1f).clickable(enabled = sess != null && paired && !locked) { renaming = sess?.name.orEmpty() },
                )
                if (paired && !locked) {
                    // PC 파일 둘러보기(따로 화면)
                    Ic(R.drawable.ic_folder, Color.White, desc = "PC 파일", size = 20.dp, modifier = Modifier.clickable { onFiles() }.padding(horizontal = 4.dp, vertical = 8.dp))
                    Spacer(Modifier.size(6.dp))
                    // 모양 바꾸기: 지금 모양(cmd / chat)을 적는다. 정지와 같은 꼴이되 머리띠 바탕에 묻히게 흰빛을 살짝만
                    Text(if (term) "cmd" else "chat", color = Color.White.copy(alpha = .8f), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        modifier = Modifier.background(Color.White.copy(alpha = .12f), RoundedCornerShape(4.dp)).clickable { term = !term }.padding(horizontal = 6.dp, vertical = 2.dp))
                    Spacer(Modifier.size(6.dp))
                    // 긴급 정지: 누르면 곧바로 모든 세션을 끝낸다. 글자 크기·안쪽 여백은 옆의 연결 표시(StatePill)와 같게 — 높이가 맞는다
                    Text("정지", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        modifier = Modifier.background(Danger, RoundedCornerShape(4.dp)).clickable { guarded { ag.stopAll() } }.padding(horizontal = 6.dp, vertical = 2.dp))
                    Spacer(Modifier.size(6.dp))
                }
                StatePill(conn)
            }
            when {
                !paired -> Notice(
                    "PC의 Claude Code에 폰에서 일을 시키는 곳입니다.\n\n" +
                        "교무실 PC 꿀메신저PC의 설정 → 「에이전트 연동…」 QR을 폰 카메라로 찍어 주세요. " +
                        "열쇠는 이 폰의 지문(생체인증)에 묶여, 30분 동안 쓰지 않으면 다시 잠깁니다.",
                )
                // 잠겨 있으면 빈 화면 — 지문 창은 저절로 뜬다. 취소했으면 빈 곳을 눌러 다시 띄운다
                locked -> Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) { unlockAgent(ctx, { ag.unlocked() }, { vm.notify(it) }) })
                else -> Body(vm, sess, events[current].orEmpty(), cmds[current].orEmpty(), root, term, older = current in older, fetching = current in fetching, ::guarded)
            }
        }
    }
}

/**
 * 세션 폴더(기본 폴더에서 본 상대 경로)를 경로 글로 — 기본 폴더 이름부터, 끝에 「/」: "" → `Desktop/`, "dev" → `Desktop/dev/`.
 * 기본 폴더는 바탕화면이다(한글 윈도우의 OneDrive 「바탕 화면」도 Desktop 으로 적는다)
 */
internal fun dirLabel(d: String, root: String?): String {
    val top = (root ?: "Desktop").let { if (it == "바탕 화면") "Desktop" else it }
    return if (d.isEmpty()) "$top/" else "$top/$d/"
}
