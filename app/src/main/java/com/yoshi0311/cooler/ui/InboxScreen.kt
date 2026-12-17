package com.yoshi0311.cooler.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.R
import com.yoshi0311.cooler.data.MessageRow
import com.yoshi0311.cooler.data.dateLabel
import com.yoshi0311.cooler.data.nameOf
import com.yoshi0311.cooler.data.namesLine
import com.yoshi0311.cooler.data.sortKeyOf
import com.yoshi0311.cooler.data.stampLabel
import com.yoshi0311.cooler.data.net.ConnState
import com.yoshi0311.cooler.data.net.MessageSync
import com.yoshi0311.cooler.data.net.filesOf
import com.yoshi0311.cooler.data.toSummary
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.LocalDate

/** 메시지함: 쿨메신저의 메시지 관리함을 두 줄 카드 목록으로 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(vm: MessagesViewModel, writeVm: ComposeViewModel, state: ConnState, onOpen: (box: String, key: Long) -> Unit, onWrite: () -> Unit, onCompose: () -> Unit) {
    val q by vm.query.collectAsStateWithLifecycle()
    val rows by vm.rows.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val loadingOlder by vm.loadingOlder.collectAsStateWithLifecycle()
    val ended by vm.ended.collectAsStateWithLifecycle()
    val today = remember { LocalDate.now() }
    val listState = rememberLazyListState()
    val plain = q.plain       // 거르지 않은 목록일 때만 옛 쪽지를 더 부른다
    val hasRows by rememberUpdatedState(!rows.isNullOrEmpty())

    // 보낸메시지 탭을 처음 열 때(또는 그 뒤 PC 가 붙었을 때) 최신 50통
    LaunchedEffect(q.box, state) { vm.selectBox(q.box) }

    // 보낸메시지: 보이는 목록(앞 200통)의 수신 확인을 PC 에 물어 「미확인」을 단다. 목록이 바뀌거나 PC 가 붙을 때마다
    val unreadSent by vm.unreadSent.collectAsStateWithLifecycle()
    var recallKey by remember { mutableStateOf<Long?>(null) }
    var askRead by remember { mutableStateOf(false) }
    val pcUnread by vm.pcUnread.collectAsStateWithLifecycle()
    val recalling by vm.recalling.collectAsStateWithLifecycle()
    val sentKeys = remember(rows, q.box) { if (q.box == MessageSync.SENT) rows.orEmpty().take(200).map { it.key } else emptyList() }
    LaunchedEffect(sentKeys, state, refreshing) {
        if (state == ConnState.Ready && !refreshing) vm.checkSent(sentKeys)
    }

    // 맨 아래에 닿으면 옛 쪽지 더 불러오기. 닿은 상태나 통 수가 바뀔 때만 부르므로 실패해도 되풀이하지 않는다
    LaunchedEffect(q.box, plain, state) {
        if (!plain || state != ConnState.Ready) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            (info.totalItemsCount > 0 && last >= info.totalItemsCount - 3) to info.totalItemsCount
        }.distinctUntilChanged().collect { (atEnd, _) -> if (atEnd && hasRows) vm.loadOlder() }
    }

    // 검색어를 지우면 맨 위로. 목록은 조금 뒤에 바뀌므로 바뀐 뒤에 한 번 더 올린다
    var clears by remember { mutableIntStateOf(0) }
    LaunchedEffect(clears) {
        if (clears == 0) return@LaunchedEffect
        listState.scrollToItem(0)
        withTimeoutOrNull(1000) { snapshotFlow { rows }.drop(1).first() }
        listState.scrollToItem(0)
    }

    Column(Modifier.fillMaxSize().keyboardPadding()) {
        InboxHeader(q, state, onBox = { vm.selectBox(it) }, onFilter = { vm.query.value = q.copy(filter = it) }, onPeriod = { a, b -> vm.query.value = q.copy(from = a, to = b) }, onMarkRead = { askRead = true })
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { vm.refresh() }, modifier = Modifier.weight(1f).fillMaxWidth()) {
            val list = rows
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                if (list != null && list.isEmpty()) {
                    item(key = "empty") {
                        Box(Modifier.fillParentMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(
                                when {
                                    state == ConnState.Unpaired -> "설정에서 PC와 연동해 주세요"
                                    !plain -> "찾는 메시지가 없습니다"
                                    q.box == MessageSync.SENT -> "아직 보낸 메시지가 없습니다"
                                    else -> "아직 받은 메시지가 없습니다"
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else if (list != null) {
                    items(list, key = { it.key }) { row ->
                        MessageRowItem(
                            row, today, q, body = { vm.bodyOf(row.box, row.key) },
                            unconfirmed = row.box == MessageSync.SENT && row.key in unreadSent,
                            onRecall = { if (!recalling) recallKey = row.key },
                            onReply = { writeVm.startReply(row.key, onCompose) },
                            onForward = { writeVm.startForward(row.box, row.key, onCompose) },
                            onStar = { vm.toggleStar(row.box, row.key) },
                            onDelete = { vm.deleteLocal(row.box, row.key) },
                        ) { onOpen(row.box, row.key) }
                    }
                    if (plain && (loadingOlder || q.box in ended)) {
                        item(key = "foot") {
                            Text(
                                if (loadingOlder) "옛 메시지를 불러오는 중…" else "더 옛 메시지는 없습니다",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                            )
                        }
                    }
                }
            }
            // 내려가 있으면 「맨 위로」
            val down by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
            val scope = rememberCoroutineScope()
            if (down) Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).size(40.dp).clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.4f)).clickable { scope.launch { listState.animateScrollToItem(0) } },
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "맨 위로", tint = Color.White, modifier = Modifier.size(22.dp).rotate(90f)) }
        }
        if (q.scope == MEANING) {
            // 뜻 검색은 PC(꿀메신저PC)가 한다 — PC 가 꺼져 있거나 아직 쪽지를 다 읽어 두지 못했으면 그 까닭을 적는다
            val note by vm.ragNote.collectAsStateWithLifecycle()
            if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp))
        }
        SearchBar(q, onScope = { vm.query.value = q.copy(scope = it) }, onText = { if (it.isEmpty() && q.text.isNotEmpty()) clears++; vm.query.value = q.copy(text = it) }, onWrite = onWrite)
    }
    // 수신 처리 확인 창. 몇 건인지는 창을 연 그때의 목록으로 정한다(그사이 새로 온 것은 넣지 않는다)
    if (askRead) {
        val keys = remember { pcUnread }
        val unseen by produceState<Int?>(null, keys) { value = vm.phoneUnreadAmong(keys) }
        val found by produceState<List<MessageRow>?>(null, keys) { value = vm.recvRows(keys) }
        when {
            state != ConnState.Ready -> ConfirmDialog("수신 처리", "PC와 연결되어 있지 않습니다.", "확인", onConfirm = { askRead = false }, onDismiss = { askRead = false }, dismiss = null)
            keys.isEmpty() -> ConfirmDialog("수신 처리", "수신 처리할 메시지가 없습니다.\n(쿨메신저에서 모두 읽음입니다)", "확인", onConfirm = { askRead = false }, onDismiss = { askRead = false }, dismiss = null)
            else -> ReadConfirmDialog(
                keys.size, found, unseen, today,
                onConfirm = { askRead = false; vm.markReadOnPc(keys) }, onDismiss = { askRead = false },
            )
        }
    }
    recallKey?.let { k ->
        RecallDialog(null, onDismiss = { recallKey = null }) {
            recallKey = null
            vm.recall(k) { err -> if (err != null) vm.notify(err) }
        }
    }
}

/** 머리띠 한 줄: 흰 탭 「받은 메시지 | 보낸 메시지」 · 「전체 메시지 ▾」(받은 메시지에서만) · 연결 표시(오른쪽 끝) */
@Composable
private fun InboxHeader(q: InboxQuery, state: ConnState, onBox: (String) -> Unit, onFilter: (Int) -> Unit, onPeriod: (String, String) -> Unit, onMarkRead: () -> Unit) {
    // 높이·오른쪽 여백·세로 가운데는 HeaderBar 와 같게 — 화면을 오가도 연결 표시가 제자리에 있다. 탭만 바닥에 붙인다
    Row(Modifier.fillMaxWidth().background(HeaderBlue).statusBarsPadding().heightIn(min = HEADER_H).padding(start = 8.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.align(Alignment.Bottom).padding(top = 6.dp)) { BoxTab("받은 메시지", q.box == MessageSync.RECV) { onBox(MessageSync.RECV) } }
        Spacer(Modifier.width(4.dp))
        Box(Modifier.align(Alignment.Bottom).padding(top = 6.dp)) { BoxTab("보낸 메시지", q.box == MessageSync.SENT) { onBox(MessageSync.SENT) } }
        // 「전체 ▾」·달력·연결 표시는 한 줄에서 같은 높이·같은 글자 크기(연결 표시에 맞춘다)
        Row(Modifier.weight(1f).padding(start = 8.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            if (q.box == MessageSync.RECV) Box {
                var open by remember { mutableStateOf(false) }
                Text(
                    FILTERS[q.filter] + " ▾", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    modifier = Modifier.background(HeaderBlueDeep, RoundedCornerShape(4.dp)).clickable { open = true }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    FILTERS.forEachIndexed { i, label ->
                        DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onFilter(i) })
                    }
                }
            }
            // 기간: 달력 그림. 걸려 있으면 흰 바탕으로 눈에 띄게
            var period by remember { mutableStateOf(false) }
            val ranged = q.from.isNotEmpty() || q.to.isNotEmpty()
            Box(
                Modifier.padding(start = 6.dp).fillMaxHeight().aspectRatio(1.3f).background(if (ranged) Color.White else HeaderBlueDeep, RoundedCornerShape(4.dp))
                    .clickable { period = true }.padding(5.dp),
            ) { Icon(painterResource(R.drawable.ic_calendar_month), contentDescription = "기간", tint = if (ranged) HeaderBlueDeep else Color.White, modifier = Modifier.fillMaxSize()) }
            if (period) PeriodDialog(dayOf(q.from), dayOf(q.to), onDismiss = { period = false }) { a, b ->
                period = false
                onPeriod(a?.dayText().orEmpty(), b?.dayText().orEmpty())
            }
            // 수신 처리(받은 메시지에서만): 쿨메신저에서 아직 안 읽은 쪽지를 모두 읽음으로 — 상대에게 수신 확인이 간다
            if (q.box == MessageSync.RECV) Box(
                Modifier.padding(start = 6.dp).fillMaxHeight().aspectRatio(1.3f).background(HeaderBlueDeep, RoundedCornerShape(4.dp))
                    .clickable(onClick = onMarkRead).padding(4.dp),
            ) { Icon(painterResource(R.drawable.ic_check), contentDescription = "수신 처리", tint = Color.White, modifier = Modifier.fillMaxSize()) }
            Spacer(Modifier.weight(1f))
            StatePill(state)
        }
    }
}

@Composable
private fun BoxTab(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)
    Text(
        label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1,
        color = if (selected) MaterialTheme.colorScheme.onBackground else Color.White,
        modifier = Modifier.background(if (selected) MaterialTheme.colorScheme.background else HeaderBlueDeep, shape)
            .clickable(onClick = onClick).padding(horizontal = 9.dp, vertical = 5.dp),
    )
}

/** 찾는 글자가 든 곳마다 바탕을 칠한다(대소문자 안 가림) */
private fun marked(text: String, hit: String): AnnotatedString = buildAnnotatedString {
    append(text)
    if (hit.isEmpty()) return@buildAnnotatedString
    var i = text.indexOf(hit, ignoreCase = true)
    while (i >= 0) {
        addStyle(SpanStyle(background = Color(0xFFFFE08A), color = Color.Black), i, i + hit.length)
        i = text.indexOf(hit, i + hit.length, ignoreCase = true)
    }
}

/** 왼쪽으로 밀면 회신(받은 쪽지만), 오른쪽으로 밀면 전달 — 줄은 제자리로 돌아온다. 길게 누르면 별표·폰에서 지우기 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRowItem(row: MessageRow, today: LocalDate, q: InboxQuery, body: suspend () -> String, unconfirmed: Boolean, onRecall: () -> Unit, onReply: () -> Unit, onForward: () -> Unit, onStar: () -> Unit, onDelete: () -> Unit, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    SwipeRow(
        start = R.drawable.ic_forward to "전달", end = if (row.box == MessageSync.RECV) R.drawable.ic_reply to "회신" else null,
        onSwipe = { toLeft -> if (toLeft) onReply() else onForward() },
    ) {
        Box(Modifier.background(MaterialTheme.colorScheme.background)) {
            MessageRowCard(row, today, q, body, unconfirmed, onRecall, Modifier.combinedClickable(onClick = onClick, onLongClick = { menu = true }))
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(if (row.starred) "별표 풀기" else "별표") }, onClick = { menu = false; onStar() })
                DropdownMenuItem(text = { Text("폰에서 지우기") }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

/** 두 줄 카드: 이름(+받는 사람 요약)·날짜 / 제목·첨부 수. 안 읽은 것은 굵게 */
@Composable
private fun MessageRowCard(row: MessageRow, today: LocalDate, q: InboxQuery, body: suspend () -> String, unconfirmed: Boolean, onRecall: () -> Unit, modifier: Modifier) {
    // 찾는 중이면 맞은 글자를 칠한다: 내용 → 본문 조각, 제목 → 제목, 보낸사람 → 이름
    val hit = if (q.scope == MEANING) "" else q.text.trim()
    var open by remember(row.box, row.key) { mutableStateOf(false) }
    val sent = row.box == MessageSync.SENT
    val name = remember(row.sender, sent) { if (sent) namesLine(row.sender) else nameOf(row.sender) }
    val summary = remember(row.toLine, sent) { if (sent) "" else toSummary(row.toLine) }
    val fileCount = remember(row.filesJson) { filesOf(row.filesJson).size }
    val ink = if (row.unread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    val weight = if (row.unread) FontWeight.Bold else FontWeight.Normal
    Column(modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (row.starred) Ic(R.drawable.ic_star, StarYellow, Modifier.padding(end = 4.dp), size = 16.dp, desc = "별표")
                Text(
                    buildAnnotatedString {
                        append(marked(name.ifEmpty { "(이름 없음)" }, if (q.scope == 2) hit else ""))
                        if (summary.isNotEmpty()) withStyle(SpanStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal)) { append("  → $summary") }
                    },
                    color = ink, fontWeight = if (row.unread) FontWeight.Bold else FontWeight.Medium, fontSize = 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                // 보낸 쪽지를 아직 안 연 사람이 있으면 「미확인」(모두 열었으면 아무것도 없다). 누르면 그 왼쪽에 「발송 취소」
                if (unconfirmed) {
                    var armed by remember(row.key) { mutableStateOf(false) }
                    val grey = MaterialTheme.colorScheme.onSurfaceVariant
                    if (armed) Text(
                        "발송 취소", color = Color.White, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(end = 6.dp).background(Color(0x99000000), RoundedCornerShape(4.dp))
                            .clickable { armed = false; onRecall() }.padding(horizontal = 6.dp, vertical = 0.dp),
                    )
                    Text(
                        "미확인", color = grey, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(end = 8.dp).border(1.dp, grey, RoundedCornerShape(4.dp))
                            .clickable { armed = !armed }.padding(horizontal = 6.dp, vertical = 0.dp),
                    )
                }
                Text(dateLabel(row.at, today), color = ink, fontSize = 12.sp, fontWeight = weight)
            }
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    marked(row.title.ifBlank { "(제목 없음)" }, if (q.scope == 1) hit else ""), color = ink, fontWeight = weight, fontSize = 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (fileCount > 0) {
                    Ic(R.drawable.ic_attach, ink, Modifier.padding(start = 6.dp), size = 15.dp, desc = "첨부")
                    Text("$fileCount", color = ink, fontSize = 13.sp)
                }
                // 본문 펼치기·접기 — 테두리 없는 꺾쇠(⌄/⌃)
                Chevron(open, { open = !open }, MaterialTheme.colorScheme.onSurfaceVariant, Modifier.padding(start = 2.dp))
            }
            val soft = MaterialTheme.colorScheme.onSurfaceVariant
            if (open) {
                val text by produceState("", row.box, row.key) { value = body() }
                if (text.isNotEmpty()) Text(marked(text.trim(), if (q.scope == 0) hit else ""), color = soft, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 6.dp))
            } else if (row.snippet.isNotEmpty()) {
                val bit = remember(row.snippet) { row.snippet.replace(Regex("\\s+"), " ").trim() }
                Text(marked("… $bit …", hit), color = soft, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
    }
}

/** 아래 검색 줄의 세 칸(범위·입력칸·쓰기)이 함께 쓰는 높이 */
private val BAR_H = 38.dp

/** 아래 검색 줄: 범위 · 입력칸 · ✎. 폰에 저장된 것만 찾는다 */
@Composable
private fun SearchBar(q: InboxQuery, onScope: (Int) -> Unit, onText: (String) -> Unit, onWrite: () -> Unit) {
    val focus = LocalFocusManager.current
    val line = MaterialTheme.colorScheme.outline
    Column {
        HorizontalDivider(color = line)
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                var open by remember { mutableStateOf(false) }
                Text(
                    scopeLabel(q.scope, q.box) + " ▾", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
                    modifier = Modifier.height(BAR_H).border(1.dp, line, RoundedCornerShape(6.dp)).clickable { open = true }
                        .padding(horizontal = 8.dp).wrapContentHeight(),
                )
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    SCOPES.indices.forEach { i ->
                        DropdownMenuItem(text = { Text(scopeLabel(i, q.box)) }, onClick = { open = false; onScope(i) })
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            BasicTextField(
                value = q.text, onValueChange = onText, singleLine = true,
                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Row(
                        Modifier.height(BAR_H).border(1.dp, line, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(R.drawable.ic_search), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.weight(1f)) {
                            if (q.text.isEmpty()) Text(if (q.scope == MEANING) "예: 시험 감독 언제까지 바꿀 수 있지" else "메시지 검색", maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
                            inner()
                        }
                        if (q.text.isNotEmpty()) {
                            Icon(
                                painterResource(R.drawable.ic_close), contentDescription = "검색어 지우기", tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp).clickable { onText("") },
                            )
                        }
                    }
                },
            )
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(BAR_H).background(HeaderBlue, RoundedCornerShape(8.dp)).clickable(onClick = onWrite),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(R.drawable.ic_edit), contentDescription = "새 메시지 쓰기", tint = Color.White, modifier = Modifier.size(20.dp)) }
        }
    }
}

/**
 * 수신 처리 확인 창. 무엇을 처리하는지 한 줄에 한 건씩 `이름(시각)` 으로, 최근 것부터 늘어놓는다.
 * 같은 사람이 여러 번 보냈어도 따로따로 적는다. 폰에 없는 쪽지(옛것)는 줄 대신 건수만 적는다.
 * found 는 폰에서 찾는 동안 null
 */
@Composable
private fun ReadConfirmDialog(total: Int, found: List<MessageRow>?, unseen: Int?, today: LocalDate, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val lines = remember(found) { found.orEmpty().sortedByDescending { sortKeyOf(it.at) } }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("수신 처리") },
        text = {
            Column {
                Text("${total}건의 메시지를 수신 처리합니다.\n쿨메신저에서 읽음이 되어 보낸 사람에게 수신 확인이 갑니다.")
                if (found != null) {
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    // 목록만 스크롤되고 단추는 늘 보인다
                    LazyColumn(Modifier.heightIn(max = 240.dp)) {
                        items(lines, key = { it.key }) { r ->
                            Text("${nameOf(r.sender)}(${stampLabel(r.at, today)})", fontSize = 15.sp, modifier = Modifier.padding(vertical = 3.dp))
                        }
                        val missing = total - lines.size
                        if (missing > 0) item(key = "missing") {
                            Text("폰에 없는 옛 메시지 ${missing}건", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 3.dp))
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                }
                unseen?.takeIf { it > 0 }?.let {
                    Text("이 가운데 ${it}건은 폰에서도 아직 안 읽은 메시지입니다.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onConfirm) { Text("수신 처리") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("취소") } },
    )
}
