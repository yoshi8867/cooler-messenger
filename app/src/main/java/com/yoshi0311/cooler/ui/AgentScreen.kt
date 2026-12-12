package com.yoshi0311.cooler.ui

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import com.yoshi0311.cooler.data.net.visibleEvs
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.R
import com.yoshi0311.cooler.data.net.AgEv
import com.yoshi0311.cooler.data.net.AgModel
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

// 명령창 모양의 색 — 윈도우 명령창(검은 바탕, 밝은 회색 글씨)에 터미널 Claude Code 의 주황·연보라
private val TermBg = Color(0xFF0C0C0C)
private val TermText = Color(0xFFD4D4D4)
private val TermDim = Color(0xFF8A8A8A)
private val TermLine = Color(0xFF4A4A4A)
private val TermBar = Color(0xFF1F1F1F)      // 명령창의 제목 줄
private val TermGreen = Color(0xFF4EBA65)
private val TermRed = Color(0xFFFF6B80)
private val TermOrange = Color(0xFFD97757)
private val TermAsk = Color(0xFFB1B9F9)
private val Mono = FontFamily.Monospace
private val Danger = Color(0xFFC62828)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AgentScreen(vm: AppViewModel, conn: ConnState) {
    val ag = vm.agent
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
    // 취소하면 다시 띄우지 않는다(빈 화면을 누르면 다시 뜬다). 탭이나 앱을 나갔다 오면 다시 띄운다
    var prompted by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { prompted = false }
    val autoUnlock = {
        if (paired && locked && !prompted && Build.VERSION.SDK_INT >= 28) {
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
                    val pick = { d: String -> ag.open(null); newDir = d; scope.launch { drawer.close() } }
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
            // 명령창 모양일 때는 머리띠도 명령창의 제목 줄처럼 어둡게
            val dark = term && paired && !locked
            HeaderBar(if (dark) TermBar else HeaderBlue) {
                if (paired && !locked) Text("☰", color = Color.White, fontSize = 22.sp, modifier = Modifier.clickable { scope.launch { drawer.open() } }.padding(end = 12.dp))
                Text(
                    sess?.name?.ifEmpty { null } ?: if (dark) "claude" else "에이전트", color = if (dark) TermText else Color.White,
                    fontSize = if (dark) 15.sp else 18.sp, fontWeight = FontWeight.Bold, fontFamily = if (dark) Mono else null,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    // 세션 이름을 누르면 고친다(처음에는 첫 말의 앞머리가 이름이다)
                    modifier = Modifier.weight(1f).clickable(enabled = sess != null && paired && !locked) { renaming = sess?.name.orEmpty() },
                )
                if (paired && !locked) {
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

/** 새 세션을 열 폴더(서랍에서 고른 것). 화면을 돌려도 남게 밖에 둔다 */
private var newDir by mutableStateOf<String?>(null)
private var newModel by mutableStateOf("")              // 새 세션에 쓸 모델([AgModel.value]). "" = claude 의 기본

/**
 * 세션 폴더(기본 폴더에서 본 상대 경로)를 경로 글로 — 기본 폴더 이름부터, 끝에 「/」: "" → `Desktop/`, "dev" → `Desktop/dev/`.
 * 기본 폴더는 바탕화면이다(한글 윈도우의 OneDrive 「바탕 화면」도 Desktop 으로 적는다)
 */
private fun dirLabel(d: String, root: String?): String {
    val top = (root ?: "Desktop").let { if (it == "바탕 화면") "Desktop" else it }
    return if (d.isEmpty()) "$top/" else "$top/$d/"
}

/**
 * 「새 세션」의 폴더 창: PC 의 기본 폴더에서 시작해 하위 폴더를 눌러 들어가고, 「세션 시작」으로 그 폴더에서 연다.
 * 「새 폴더」로 지금 폴더 아래에 만들고 곧장 그 안으로 들어간다(그대로 「세션 시작」이면 새 폴더에서). 폴더 옆 연필로 이름을 바꾼다.
 * 한 번 받은 폴더 목록은 폰에 받아 둔 것을 쓴다(AgentLink.listDir) — PC 에서 바뀐 것은 「새로 고침」
 */
@Composable
private fun FolderPicker(vm: AppViewModel, root: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val ag = vm.agent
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

@Composable
private fun Body(
    vm: AppViewModel, sess: AgSession?, raw: List<AgEv>, cmds: List<String>, root: String?, term: Boolean,
    older: Boolean, fetching: Boolean, guarded: (() -> Unit) -> Unit,
) {
    val ag = vm.agent
    val evs = remember(raw) { visibleEvs(raw) }                     // 되돌리기로 감춘 것은 뺀다 — 같은 세션에서 그 자리부터 다시 이어 가는 것처럼 보인다
    // 글과 깜박이 자리를 함께 쥔다 — 자동완성으로 글을 갈아 끼울 때 깜박이를 글 끝으로 보내려고
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val input = field.text
    val setInput = { t: String -> field = TextFieldValue(t, TextRange(t.length)) }
    val sid = sess?.sid
    val list = remember(sid) { LazyListState() }
    val scope = rememberCoroutineScope()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val asked = remember(evs) { evs.filter { it.kind == "asked" }.associateBy { it.ask } }         // 승인 번호 → 답
    val ends = remember(evs) { evs.filter { it.kind == "tool_end" }.associateBy { it.tid } }       // 도구 번호 → 결과
    val dir = if (sess == null && root != null) newDir ?: "" else null     // 새 세션을 열 폴더(고르지 않았으면 기본 폴더)
    val busy = sess?.state == "run"
    // 맨 위에 한 줄(더 옛것이 PC 에 있으면 「이전 대화 더 보기」, 아니면 명령창 모양의 환영 상자), 명령창 모양은 일하는 동안 맨 아래에 도는 표시가 한 줄 더 있다
    val head = if (older || term) 1 else 0
    val rows = head + evs.size + (if (term && busy) 1 else 0)
    val firstSeq = evs.firstOrNull()?.seq ?: 0
    val lastSeq = evs.lastOrNull()?.seq ?: 0
    // 맨 아래를 따라간다 — 손으로 올려 읽기 시작하면 멈추고(새 줄이 와도 끌고 가지 않는다), 맨 아래에 다시 닿으면 따라간다
    var follow by remember(sid) { mutableStateOf(true) }
    var unseen by remember(sid) { mutableStateOf(false) }           // 올려 읽는 동안 새 줄이 왔다
    LaunchedEffect(list) { list.interactionSource.interactions.collect { if (it is DragInteraction.Start) follow = false } }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (moving, below) -> if (!moving && !below) { follow = true; unseen = false } }
    }
    // 일을 마친 끝(맨 아래)을 화면에서 보았다 → 「일을 마쳤습니다」 알림을 치운다(알림을 직접 누르지 않았어도)
    val resumed = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    val ended = sess?.state == "idle" || evs.lastOrNull()?.kind == "done"
    LaunchedEffect(sid, lastSeq, ended, follow, resumed) { if (sid != null && ended && follow && resumed) ag.seen(sid) }
    val was = remember(sid) { intArrayOf(0, 0, 0) }                // 지난번의 [첫 이벤트 번호, 끝 이벤트 번호, 줄 수]
    // 옛것을 더 받아 앞에 붙었다 → 읽던 자리(그때의 첫 줄)를 그대로 둔다. 그리기 전에 정해야 새로 붙은 맨 위가 번쩍 보이지 않는다
    SideEffect {
        val f0 = was[0]
        if (f0 != 0 && firstSeq in 1 until f0) evs.indexOfFirst { it.seq == f0 }.let { if (it >= 0) list.requestScrollToItem(head + it) }
        was[0] = firstSeq
    }
    LaunchedEffect(sid, lastSeq, rows) {
        if (evs.isEmpty()) return@LaunchedEffect
        val l0 = was[1]
        val grew = lastSeq > l0 || rows == was[2] + 1               // 아래에 줄이 늘었다(위에 붙은 것·줄어든 것은 아니다)
        was[1] = lastSeq; was[2] = rows
        when {
            l0 == 0 -> list.scrollToItem(rows - 1)                  // 방금 열었다 — 훑어 내려가지 않고 바로 맨 아래
            !grew -> Unit
            !follow -> if (lastSeq > l0) unseen = true
            lastSeq - l0 > 3 -> list.scrollToItem(rows - 1)         // 한꺼번에 여럿(빠진 것을 받았다)
            else -> list.animateScrollToItem(rows - 1)
        }
    }
    val can = input.isNotBlank() && (sess != null || dir != null)
    // 입력 줄 아래 작은 글씨: 폴더 · 상태 · 모델(누르면 바꾼다) · 컨텍스트 창을 쓴 비율(PC 가 턴이 끝날 때마다 알려 준다 — 첫 턴이 끝나기 전에는 없다)
    val models by ag.models.collectAsStateWithLifecycle()
    val ctx = remember(evs) { evs.lastOrNull { it.ctx >= 0 }?.ctx ?: -1 }
    // 지금 모델: 세션이 있으면 PC 가 알려 준 진짜 이름, 새 세션이면 고른 것(없으면 기본)
    val modelId = if (sess != null) sess.model.ifEmpty { evs.lastOrNull { it.model.isNotEmpty() }?.model.orEmpty() }
    else models.firstOrNull { it.value == newModel }?.let { it.id.ifEmpty { it.value } }.orEmpty()
    val status: @Composable () -> Unit = {
        StatusLine(
            head = listOfNotNull((sess?.dir ?: dir)?.let { dirLabel(it, root) }, sess?.let { stateLabel(it.state) } ?: "새 세션").joinToString(" · "),
            model = modelLabel(modelId).ifEmpty { "기본 모델" }, tail = if (ctx >= 0) "ctx $ctx%" else "", term = term, models = models,
            isCurrent = { m -> if (sess == null) m.value == newModel else m.value != "default" && m.id == modelId },
            onPick = { m -> if (sess == null) newModel = m.value else guarded { ag.setModel(sess.sid, m.value) } },
        )
    }
    // 파일 올리기: 클립으로 고르면 PC 의 다운로드\꿀메신저 로 올리고, 다 올리면 그 경로를 `백틱`으로 감싸 깜박이 자리에 넣는다
    val uploading by ag.upload.collectAsStateWithLifecycle()
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) guarded { ag.upload(uri) } }
    val attach = { guarded { pickFile.launch(arrayOf("*/*")) } }
    LaunchedEffect(Unit) { ag.uploaded.collect { p -> field = insertAtCursor(field, "`$p`") } }
    // 대화 영역을 누르면 입력 줄에서 손을 뗀다(자판도 내린다). 끌어 올리기·글 고르기는 그대로 된다
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val dropFocus = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val up = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
            if ((up.position - down.position).getDistance() < viewConfiguration.touchSlop) { focus.clearFocus(); keyboard?.hide() }
        }
    }
    // ＋ 메뉴: 첨부 · 대화 압축(/compact) · 되돌리기. 압축·되돌리기는 세션이 쉬고 있을 때만(일하는 중이면 흐리게)
    val calm = sess != null && (sess.state == "idle" || sess.state == "off")
    var squeezing by remember(sid) { mutableStateOf(false) }        // 압축할까요?
    var rewinding by remember(sid) { mutableStateOf(false) }        // 되돌릴 질문 고르기
    val plus: @Composable () -> Unit = {
        PlusMenu(term, calm, onAttach = attach, onCompact = { squeezing = true }, onRewind = { rewinding = true })
    }
    if (squeezing && sess != null) AlertDialog(
        onDismissRequest = { squeezing = false },
        icon = { Ic(R.drawable.ic_compress, MaterialTheme.colorScheme.primary, size = 26.dp) },
        title = { Text("대화를 압축할까요?", fontSize = 17.sp) },
        text = {
            Text("지금까지의 대화를 요약해 컨텍스트를 비웁니다" + (if (ctx >= 0) " (지금 ctx $ctx%)" else "") + ".\n압축하기 전의 질문으로는 되돌릴 수 없게 됩니다.", fontSize = 14.sp)
        },
        confirmButton = { TextButton(onClick = { squeezing = false; guarded { ag.compact(sess) } }) { Text("압축") } },
        dismissButton = { TextButton(onClick = { squeezing = false }) { Text("취소") } },
    )
    if (rewinding && sess != null) RewindSheet(
        evs = evs, older = older, term = term, onDismiss = { rewinding = false },
        onRewind = { e -> ag.rewind(sess.sid, e.seq).also { t -> setInput(t); rewinding = false } },
    )
    val send = {
        val text = input.trim()
        guarded {
            // 멈춘 세션(정지를 눌렀거나 PC 를 다시 켰다)도 말을 보내면 그 대화를 이어서 연다 — 따로 누르는 것이 없다
            if (sess == null) ag.newSession(dir!!, text, newModel) else if (sess.state == "off") ag.resume(sess, text) else ag.say(sess.sid, text)
            setInput("")
        }
    }

    Column(Modifier.fillMaxSize().background(if (term) TermBg else MaterialTheme.colorScheme.background)) {
        if (sess == null) {
            if (term) Column(Modifier.weight(1f).fillMaxWidth().then(dropFocus).padding(horizontal = 10.dp)) {
                TermWelcome(dir?.let { dirLabel(it, root) })
                Text(
                    if (dir == null) "PC에서 세션 목록을 받는 중입니다…" else "첫 말을 보내면 이 폴더에서 새 세션이 열립니다.\n폴더·지난 세션은 왼쪽 위 ☰ 에서 고릅니다.",
                    color = TermDim, fontFamily = Mono, fontSize = 12.sp, lineHeight = 18.sp,
                )
            } else Notice(
                if (dir == null) "PC에서 세션 목록을 받는 중입니다…"
                else "새 세션 — 작업 폴더: ${dirLabel(dir, root)}\n(왼쪽 위 ☰ 에서 폴더나 지난 세션을 고릅니다)",
                Modifier.weight(1f).then(dropFocus),
            )
        } else {
            Box(Modifier.weight(1f).then(dropFocus)) {
                SelectionContainer(Modifier.fillMaxSize()) {
                    LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(if (term) 2.dp else 8.dp)) {
                        if (older) item(key = "older") {
                            Text(
                                if (fetching) "받는 중…" else "↑ 이전 대화 더 보기",
                                color = if (term) TermAsk else MaterialTheme.colorScheme.primary, fontFamily = if (term) Mono else null, fontSize = 13.sp, textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().clickable(enabled = !fetching) { ag.loadOlder(sess.sid) }.padding(vertical = 12.dp),
                            )
                        } else if (term) item(key = "welcome") { TermWelcome(dirLabel(sess.dir, root)) }
                        if (evs.isEmpty() && fetching) item(key = "fetching") {
                            Text("대화를 받는 중…", color = if (term) TermDim else MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = if (term) Mono else null, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
                        }
                        items(evs, key = { it.seq }) { e ->
                            if (e.kind == "ask") AskCard(e, asked[e.ask], now = now, term = term) { allow, always -> guarded { ag.answer(sess.sid, e.ask, allow, always) } }
                            else if (term) TermRow(e, ends[e.tid]) else ChatLine(e)
                        }
                        if (term && busy) item(key = "busy") { TermBusy() }
                    }
                }
                // 올려 읽는 중: 맨 아래로 가는 단추(그동안 새 줄이 왔으면 그렇게 적는다)
                if (!follow && list.canScrollForward) Text(
                    if (unseen) "↓ 새 내용" else "↓ 맨 아래",
                    color = if (term) TermBg else MaterialTheme.colorScheme.onPrimary, fontFamily = if (term) Mono else null, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)
                        .background(if (term) TermAsk else MaterialTheme.colorScheme.primary, RoundedCornerShape(50))
                        .clickable { follow = true; unseen = false; scope.launch { list.scrollToItem(rows - 1) } }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
        // 슬래시 명령어 자동완성: 「/」 뒤에 친 글자로 시작하는 명령어들(다 친 것은 뺀다). 없으면 아무것도 보이지 않는다
        val typed = input.drop(1)
        val hits = if (input.startsWith("/") && !input.contains(' ')) cmds.filter { it.startsWith(typed) && it != typed }.take(if (term) 6 else 12) else emptyList()
        if (hits.isNotEmpty()) {
            // 명령창 모양: 터미널처럼 한 줄에 하나씩, 맨 위 것(「tab」으로 채워지는 것)만 밝게
            if (term) Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
                hits.forEachIndexed { i, c ->
                    Text("/$c", color = if (i == 0) TermAsk else TermDim, fontFamily = Mono, fontSize = 13.sp, fontWeight = if (i == 0) FontWeight.Bold else null,
                        modifier = Modifier.fillMaxWidth().clickable { setInput("/$c ") }.padding(vertical = 5.dp))
                }
            } else Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                hits.forEach { c -> OutlinedButton(onClick = { setInput("/$c ") }) { Text("/$c", fontSize = 12.sp) } }
            }
        }
        uploading?.let { UploadChip(it, term) { ag.cancelUpload() } }
        if (term) TermInput(
            field, { field = it }, ghost = hits.firstOrNull()?.drop(typed.length).orEmpty(), onComplete = { hits.firstOrNull()?.let { setInput("/$it ") } },
            can = can, status = status, onSend = send, plus = plus,
        )
        else Column(Modifier.fillMaxWidth().keyboardPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                plus()
                Spacer(Modifier.size(4.dp))
                OutlinedTextField(field, { field = it }, Modifier.weight(1f), maxLines = 6)
                Spacer(Modifier.size(6.dp))
                Button(onClick = send, enabled = can) { Text("보내기") }
            }
            Box(Modifier.padding(horizontal = 12.dp)) { status() }
        }
    }
}

/** 입력 줄 아래 작은 글씨 한 줄: 「폴더 · 상태 · 모델 ▾ · ctx N%」. 모델을 누르면 고를 수 있는 모델이 펼쳐진다(목록은 PC 의 claude 가 알려 준 것) */
@Composable
private fun StatusLine(head: String, model: String, tail: String, term: Boolean, models: List<AgModel>, isCurrent: (AgModel) -> Boolean, onPick: (AgModel) -> Unit) {
    val dim = if (term) TermDim else MaterialTheme.colorScheme.onSurfaceVariant
    val font = if (term) Mono else null
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$head · ", color = dim, fontFamily = font, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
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
        if (tail.isNotEmpty()) Text(" · $tail", color = dim, fontFamily = font, fontSize = 11.sp, maxLines = 1)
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
private fun TermInput(field: TextFieldValue, onField: (TextFieldValue) -> Unit, ghost: String, onComplete: () -> Unit, can: Boolean, status: @Composable () -> Unit, onSend: () -> Unit, plus: @Composable () -> Unit) {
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
private fun PlusMenu(term: Boolean, calm: Boolean, onAttach: () -> Unit, onCompact: () -> Unit, onRewind: () -> Unit) {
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
private fun PlusItem(icon: Int, turn: Float, title: String, sub: String, term: Boolean, enabled: Boolean, onClick: () -> Unit) {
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
private fun RewindSheet(evs: List<AgEv>, older: Boolean, term: Boolean, onDismiss: () -> Unit, onRewind: suspend (AgEv) -> Unit) {
    class Turn(val you: AgEv, val tools: Int, val reply: String)
    val turns = remember(evs) {
        val starts = evs.indices.filter { evs[it].kind == "you" }
        starts.mapIndexed { k, i ->
            val part = evs.subList(i + 1, starts.getOrNull(k + 1) ?: evs.size)
            Turn(evs[i], part.count { it.kind == "tool" }, part.firstOrNull { it.kind == "text" }?.text.orEmpty().replace('\n', ' '))
        }.let { if (older) it else it.drop(1) }.filter { !it.you.text.trimStart().startsWith("/") }.reversed()
    }
    var pick by remember { mutableStateOf<Turn?>(null) }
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
            Text("고른 질문 바로 앞으로 돌아갑니다. 질문은 입력창에 다시 넣어 드려요.", color = dim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp, bottom = 14.dp))
            if (turns.isEmpty()) Text("되돌릴 질문이 없습니다. (첫 질문으로는 되돌릴 수 없어요 — 새 세션을 여세요)", color = dim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 20.dp))
            LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(turns, key = { _, t -> t.you.seq }) { k, t ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(card)
                            .clickable { pick = t; why = null }.padding(horizontal = 14.dp, vertical = 12.dp),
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
                    Text(
                        (if (k > 0) "이 질문과 그 뒤 질문 ${k}개, 그 답들이" else "이 질문과 그 답이") + " 대화에서 빠지고, 질문은 입력창에 다시 들어갑니다.\nPC에서 이미 바뀐 파일은 그대로 남습니다.",
                        fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp),
                    )
                    why?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true; why = null
                    scope.launch {
                        try { onRewind(t.you); pick = null } catch (e: RequestError) { why = e.message } finally { busy = false }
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
private fun UploadChip(u: AgUpload, term: Boolean, onCancel: () -> Unit) {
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

/** 터미널에서 claude 를 켜면 맨 위에 뜨는 환영 상자 */
@Composable
private fun TermWelcome(dir: String?) {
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
private fun TermBusy() {
    var i by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(160); i++ } }
    Text(BUSY[i % BUSY.size] + " 일하는 중… (멈추려면 위의 「정지」)", color = TermOrange, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp, bottom = 6.dp))
}

private val BUSY = listOf("·", "+", "*", "+")

@Composable
private fun Notice(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Text(text, color = color) }
}

/**
 * 명령창 모양: 터미널의 Claude Code 처럼 — 내 말은 「> 」, 에이전트의 말·도구는 「● 」(도구는 됐으면 초록, 안 됐으면 빨강).
 * 도구의 결과(end)는 늦게 와도 그 도구 줄 바로 아래 「⎿ 」에 붙인다(도구 여럿이 한꺼번에 돌면 이벤트 차례가 섞인다)
 */
@Composable
private fun TermRow(e: AgEv, end: AgEv?) {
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

private val TOOL_ARG = Regex(""""(?:file_path|notebook_path|path|pattern|url|query|description|prompt|skill)":\s*"((?:[^"\\]|\\.)*)""")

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
private fun Dot(color: Color, content: @Composable () -> Unit) {
    Row(Modifier.padding(top = 6.dp)) {
        Text("● ", color = color, fontFamily = Mono, fontSize = 13.sp, lineHeight = 19.sp)
        content()
    }
}

/** 채팅 모양: 내 말은 오른쪽, 에이전트 말은 왼쪽, 도구는 작은 줄 */
@Composable
private fun ChatLine(e: AgEv) {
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
private fun AskCard(e: AgEv, answer: AgEv?, now: Long, term: Boolean, onAnswer: (allow: Boolean, always: Boolean) -> Unit) {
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
private val PERM_MODES = listOf(
    Triple("ask", "Default", "도구를 쓸 때마다 허락을 요청합니다"),
    Triple("edits", "Accept edits", "파일 편집은 바로 하고, 셸 명령은 허락을 요청합니다"),
    Triple("auto", "Bypass permissions", "허락을 요청하지 않습니다(.env 파일만 요청합니다). 폰을 잃으면 위험하니 잠깐만 쓰세요"),
)

private fun askedLabel(e: AgEv) = when {
    e.allow && e.keep.isNotEmpty() -> "허용함 · 이 세션에서 계속 (${e.keep})"
    e.allow -> "허용함"
    e.by == "timeout" -> "시간이 지나 거부됨"
    e.by == "stop" -> "정지로 거부됨"
    else -> "거부함"
}

private fun stateLabel(s: String) = when (s) {
    "run" -> "일하는 중"; "ask" -> "권한 요청 중"; "idle" -> "기다림"; else -> "멈춤"
}

private fun ago(at: Long): String {
    val m = (System.currentTimeMillis() - at) / 60_000
    return when { m < 1 -> "방금"; m < 60 -> "${m}분 전"; m < 1440 -> "${m / 60}시간 전"; else -> "${m / 1440}일 전" }
}
