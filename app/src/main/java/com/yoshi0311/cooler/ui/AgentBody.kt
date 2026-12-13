package com.yoshi0311.cooler.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.background
import com.yoshi0311.cooler.data.net.visibleEvs
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.R
import com.yoshi0311.cooler.data.net.AgEv
import com.yoshi0311.cooler.data.net.AgSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun Body(
    vm: AgentViewModel, sess: AgSession?, raw: List<AgEv>, cmds: List<String>, root: String?, term: Boolean,
    older: Boolean, fetching: Boolean, guarded: (() -> Unit) -> Unit,
) {
    val ag = vm
    val evs = remember(raw) { visibleEvs(raw) }                     // 되돌리기로 감춘 것은 뺀다 — 같은 세션에서 그 자리부터 다시 이어 가는 것처럼 보인다
    val sid = sess?.sid
    // 글과 깜박이 자리를 함께 쥔다 — 자동완성으로 글을 갈아 끼울 때 깜박이를 글 끝으로 보내려고.
    // 써 두고 안 보낸 글은 세션마다 따로 남긴다(화면을 떠났다 오거나 다른 세션을 보고 와도 그대로)
    var field by remember(sid) { mutableStateOf(vm.draft(sid).let { TextFieldValue(it, TextRange(it.length)) }) }
    SideEffect { vm.setDraft(sid, field.text) }
    val input = field.text
    val setInput = { t: String -> field = TextFieldValue(t, TextRange(t.length)) }
    val list = remember(sid) { LazyListState() }
    val scope = rememberCoroutineScope()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val asked = remember(evs) { evs.filter { it.kind == "asked" }.associateBy { it.ask } }         // 승인 번호 → 답
    val ends = remember(evs) { evs.filter { it.kind == "tool_end" }.associateBy { it.tid } }       // 도구 번호 → 결과
    val dir = if (sess == null && root != null) vm.newDir ?: "" else null     // 새 세션을 열 폴더(고르지 않았으면 기본 폴더)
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
    else models.firstOrNull { it.value == vm.newModel }?.let { it.id.ifEmpty { it.value } }.orEmpty()
    val status: @Composable () -> Unit = {
        StatusLine(
            path = (sess?.dir ?: dir)?.let { dirLabel(it, root) }, head = sess?.let { stateLabel(it.state) } ?: "새 세션",
            model = modelLabel(modelId).ifEmpty { "기본 모델" }, tail = if (ctx >= 0) "ctx $ctx%" else "", term = term, models = models,
            isCurrent = { m -> if (sess == null) m.value == vm.newModel else m.value != "default" && m.id == modelId },
            onPick = { m -> if (sess == null) vm.newModel = m.value else guarded { ag.setModel(sess.sid, m.value) } },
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
        onRewind = { e, what -> ag.rewind(sess.sid, e.seq, what).also { t -> if (t.isNotEmpty()) setInput(t); rewinding = false } },
    )
    val send = {
        val text = input.trim()
        guarded {
            vm.send(sess, dir, text)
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
