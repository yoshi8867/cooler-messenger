package com.yoshi0311.cooler.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.R
import com.yoshi0311.cooler.data.hangulMatch
import com.yoshi0311.cooler.data.net.ConnState
import com.yoshi0311.cooler.data.net.OrgGroup
import com.yoshi0311.cooler.data.net.OrgRow
import com.yoshi0311.cooler.data.net.PATH_SEP
import com.yoshi0311.cooler.data.net.orgRows
import com.yoshi0311.cooler.data.net.Person
import androidx.compose.animation.core.animate
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.draw.shadow
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** 이만큼 밀고 손을 떼야 넘어간다 */
private val SWIPE_GO = 150.dp

private const val ONLINE = "온라인"
private const val FAV_PATH = "즐겨찾기"

/** 이름·초성, 또는 부서·담당·내선의 일부 */
private fun Person.matches(path: String, q: String) =
    hangulMatch(name, q) || role.contains(q, true) || path.contains(q, true) || (q.length >= 2 && ext.contains(q))

/**
 * 조직도: 쿨메신저의 나무를 접고 펴는 묶음 목록으로. 검색은 아래.
 * 사람이나 묶음을 길게 누르면 체크박스가 켜져 여러 명을 골라 [onWriteMany] 로 한꺼번에 쓴다.
 * [onPick] 이 있으면 받는 사람 고르기 화면으로 쓴다: 처음부터 체크박스가 켜져 있고 머리띠의 「완료」로 돌려준다.
 * [picked] 는 이미 골라 둔 사람들(체크된 채로 시작).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrgChartScreen(
    vm: AppViewModel, state: ConnState,
    onWrite: (Person) -> Unit, onHistory: (Person) -> Unit,
    onPick: ((List<Person>) -> Unit)? = null, picked: List<Person> = emptyList(), onClose: () -> Unit = {},
    onWriteMany: (List<Person>) -> Unit = {},
) {
    val groups by vm.orgGroups.collectAsStateWithLifecycle()
    val collapsed by vm.orgCollapsed.collectAsStateWithLifecycle()
    val favorites by vm.orgFavorites.collectAsStateWithLifecycle()
    val refreshing by vm.orgRefreshing.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    var onlineOnly by rememberSaveable { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<Person?>(null) }
    var selecting by remember { mutableStateOf(false) }     // 길게 눌러 켠 여러 명 고르기
    val marking = onPick != null || selecting
    // ponytail: 화면을 돌리면 체크가 처음으로 돌아간다(remember). 거슬리면 뷰모델로 올린다
    var chosen by remember { mutableStateOf(picked) }
    val stopSelecting = { selecting = false; chosen = emptyList() }
    val tap: (Person) -> Unit = { p ->
        if (!marking) sheet = p
        else {
            chosen = if (chosen.any { it.id == p.id }) chosen.filterNot { it.id == p.id } else chosen + p
            if (selecting && chosen.isEmpty()) selecting = false
        }
    }
    // 길게 누르기: 체크박스를 켜고 그 줄(묶음이면 그 아래 모두)을 체크한다. 이미 켜져 있으면 누른 것과 같다
    val hold: (List<Person>) -> Unit = { list -> if (!marking && list.isNotEmpty()) { selecting = true; chosen = list } }
    BackHandler(selecting) { stopSelecting() }

    // 화면이 떠 있는 동안 1분마다 상태 갱신(처음 받기도 겸한다). 실패는 조용히 — 당겨서 새로고침만 말한다
    LaunchedEffect(state) {
        while (state == ConnState.Ready) { vm.refreshOrg(quiet = true); delay(60_000) }
    }

    val q = text.trim()
    val shown = remember(groups, favorites, q, onlineOnly) {
        val favs = groups.flatMap { it.people }.filter { it.id in favorites }.distinctBy { it.id }
        (if (favs.isEmpty() || q.isNotEmpty()) groups else listOf(OrgGroup("", FAV_PATH, favs)) + groups)
            .map { g -> g.copy(people = g.people.filter { (!onlineOnly || it.st == ONLINE) && (q.isEmpty() || it.matches(g.path, q)) }) }
            .filter { it.people.isNotEmpty() }
    }
    val underOf = { path: String -> shown.filter { it.path == path || it.path.startsWith(path + PATH_SEP) }.flatMap { it.people }.distinctBy { it.id } }

    // 찾는 중에는 다 편다
    val rows = remember(shown, collapsed, q) { orgRows(shown, if (q.isEmpty()) collapsed else emptySet()) }

    // 마지막으로 보던 자리에서 시작하고, 스크롤이 멈출 때마다 적어 둔다(거르는 중의 자리는 적지 않는다)
    val keep = onPick == null
    val start = remember { if (keep) vm.orgScroll else 0 to 0 }
    val listState = rememberLazyListState(start.first, start.second)
    val unfiltered by rememberUpdatedState(q.isEmpty() && !onlineOnly)
    if (keep) LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { moving ->
            if (!moving && unfiltered) vm.orgScroll = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        HeaderBar {
            if (onPick != null) {
                Ic(R.drawable.ic_close, Color.White, Modifier.clickable(onClick = onClose).padding(10.dp), desc = "닫기")
                HeaderTitle("받는사람 고르기", Modifier.weight(1f))
                HeaderButton("완료 (${chosen.size})") { onPick(chosen) }
            } else if (selecting) {
                Ic(R.drawable.ic_close, Color.White, Modifier.clickable(onClick = stopSelecting).padding(10.dp), desc = "고르기 끝내기")
                HeaderTitle("${chosen.size}명 선택", Modifier.weight(1f))
            } else {
                HeaderTitle("조직도")
                Spacer(Modifier.width(10.dp))
                StatePill(state)
            }
        }
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { vm.refreshOrg(quiet = false) }, modifier = Modifier.weight(1f).fillMaxWidth()) {
            // 고르는 중에는 떠 있는 「메시지 쓰기」가 마지막 줄을 가리지 않게 아래를 비운다
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = if (selecting) 72.dp else 0.dp)) {
                if (shown.isEmpty()) {
                    item(key = "empty") {
                        Box(Modifier.fillParentMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(
                                when {
                                    groups.isNotEmpty() -> "찾는 사람이 없습니다"
                                    state == ConnState.Unpaired -> "설정에서 PC와 짝지어 주세요"
                                    state == ConnState.Ready -> "조직도를 받는 중…"
                                    else -> "PC와 연결되면 조직도를 받아 옵니다"
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                itemsIndexed(rows, key = { i, r -> "$i:" + (r.person?.id ?: r.path) }) { _, r ->
                    val p = r.person
                    if (p == null) {
                        // 고르는 중에는 폴더에도 체크 칸: 그 아래 (지금 보이는) 모든 사람을 한 번에 켜고 끈다
                        val under = if (!marking) emptyList() else remember(shown, r.path) { underOf(r.path) }
                        val n = under.count { u -> chosen.any { it.id == u.id } }
                        FolderRow(
                            r, open = q.isNotEmpty() || r.path !in collapsed,
                            mark = if (!marking) null else if (n == 0) R.drawable.ic_check_box_blank else if (n == under.size) R.drawable.ic_check_box else R.drawable.ic_check_box_some,
                            onMark = {
                                chosen = if (n == under.size) chosen.filterNot { c -> under.any { it.id == c.id } }
                                else chosen + under.filterNot { u -> chosen.any { it.id == u.id } }
                                if (selecting && chosen.isEmpty()) selecting = false
                            },
                            onHold = { hold(underOf(r.path)) },
                        ) { vm.toggleOrgGroup(r.path) }
                    }
                    else PersonRow(
                        p, r.depth, p.id in favorites && r.path != FAV_PATH,
                        checked = if (!marking) null else chosen.any { it.id == p.id },
                        onHold = { hold(listOf(p)) },
                        onSwipe = if (marking) null else ({ write -> if (write) onWrite(p) else onHistory(p) }),
                    ) { tap(p) }
                }
            }
            // 여러 명 고르는 중: 검색 줄 바로 위 오른쪽에 떠 있는 버튼
            if (selecting) Row(
                Modifier.align(Alignment.BottomEnd).padding(14.dp).shadow(6.dp, RoundedCornerShape(50)).background(HeaderBlueDeep, RoundedCornerShape(50))
                    .clickable { val list = chosen; stopSelecting(); onWriteMany(list) }.padding(horizontal = 18.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Ic(R.drawable.ic_edit, Color.White, size = 20.dp)
                Text("  메시지 쓰기", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        }
        OrgSearchBar(text, onlineOnly, onText = { text = it }, onOnline = { onlineOnly = !onlineOnly })
    }

    sheet?.let { p ->
        PersonSheet(p, p.id in favorites, vm.phoneOf(p), vm.directOf(p), vm.extOf(p), vm.dutyOf(p), onDismiss = { sheet = null }, onWrite = onWrite, onHistory = onHistory, onFavorite = { vm.toggleOrgFavorite(p.id) })
    }
}

@Composable
private fun HeaderButton(label: String, onClick: () -> Unit) {
    Text(
        label, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
        modifier = Modifier.background(HeaderBlueDeep, RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

/**
 * 사람을 눌렀을 때 아래에서 올라오는 메뉴(쿨메신저 우클릭 메뉴에서 쓸 것만). 읽기 화면의 보낸사람에서도 쓴다.
 * [phone] 은 등록해 둔 개인 번호, [direct] 는 내선 앞 번호 + [ext], [duty] 는 업무분장. 없으면 빈 글
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonSheet(p: Person, favorite: Boolean, phone: String, direct: String, ext: String, duty: String, onDismiss: () -> Unit, onWrite: (Person) -> Unit, onHistory: (Person) -> Unit, onFavorite: () -> Unit) {
    val ctx = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusDot(p.st)
                Spacer(Modifier.width(8.dp))
                Text(p.name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("  " + listOf(p.dept, p.role, p.st.takeIf { it != "?" }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (duty.isNotEmpty()) Text(duty, Modifier.padding(horizontal = 22.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
            SheetItem(R.drawable.ic_edit, "메시지 보내기") { onDismiss(); onWrite(p) }
            if (phone.isNotEmpty()) {
                SheetItem(R.drawable.ic_call, "휴대전화  $phone") { onDismiss(); ctx.openUri("tel:$phone") }
                SheetItem(R.drawable.ic_sms, "문자 보내기") { onDismiss(); ctx.openUri("smsto:$phone") }
            }
            if (direct.isNotEmpty()) SheetItem(R.drawable.ic_call, "직통  $direct") { onDismiss(); ctx.openUri("tel:$direct") }
            else if (ext.isNotEmpty()) SheetItem(R.drawable.ic_call, "내선 $ext  (설정에 내선 앞 번호를 적으면 걸 수 있습니다)", enabled = false) {}
            SheetItem(R.drawable.ic_mail, "주고받은 메시지 보기") { onDismiss(); onHistory(p) }
            SheetItem(if (favorite) R.drawable.ic_star else R.drawable.ic_star_outline, if (favorite) "즐겨찾기에서 빼기" else "즐겨찾기에 추가") { onFavorite(); onDismiss() }
        }
    }
}

@Composable
private fun SheetItem(icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val ink = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Ic(icon, ink, size = 22.dp)
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 16.sp, color = ink)
    }
}

private val INDENT = 18.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderRow(r: OrgRow, open: Boolean, mark: Int? = null, onMark: () -> Unit = {}, onHold: () -> Unit = {}, onClick: () -> Unit) {
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).combinedClickable(onClick = onClick, onLongClick = onHold)) {
        Row(Modifier.padding(start = 10.dp + INDENT * r.depth, end = 12.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (mark != null) Ic(
                mark, if (mark == R.drawable.ic_check_box_blank) sub else HeaderBlueDeep,
                Modifier.padding(end = 6.dp).clickable(onClick = onMark), size = 24.dp,
            )
            Ic(R.drawable.ic_expand_more, sub, Modifier.rotate(if (open) 0f else -90f), size = 20.dp)
            Spacer(Modifier.width(2.dp))
            Text(r.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(r.count.toString(), color = sub, fontSize = 12.sp)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    }
}

/** 파랑=온라인, 주황=부재중, 회색=로그오프, 빈 동그라미=모름 */
@Composable
private fun StatusDot(st: String) {
    val gray = MaterialTheme.colorScheme.outline
    val m = Modifier.size(10.dp)
    when (st) {
        ONLINE -> Box(m.background(HeaderBlueDeep, CircleShape))
        "부재중" -> Box(m.background(Color(0xFFF0A030), CircleShape))
        "로그오프" -> Box(m.background(gray, CircleShape))
        else -> Box(m.border(1.5.dp, gray, CircleShape))
    }
}

@Composable
private fun PersonRow(p: Person, depth: Int, starred: Boolean, checked: Boolean? = null, onHold: () -> Unit = {}, onSwipe: ((write: Boolean) -> Unit)? = null, onClick: () -> Unit) {
    // 왼쪽으로 밀면 오른쪽에서 「메시지 보내기」가, 오른쪽으로 밀면 왼쪽에서 「받은 메시지」가 따라 나온다.
    // 손을 뗐을 때 SWIPE_GO 넘게 밀려 있으면 그리로 간다(넘으면 바탕이 파래진다). 덜 밀고 떼면 아무 일도 없다.
    // ponytail: 미는 빠르기(플링)는 안 본다 — 뗀 자리만 본다
    val go by rememberUpdatedState(onSwipe)
    var x by remember { mutableFloatStateOf(0f) }
    val limit = with(LocalDensity.current) { SWIPE_GO.toPx() }
    Box {
        if (x != 0f) Row(
            Modifier.matchParentSize().background(if (abs(x) >= limit) HeaderBlueDeep else Color(0xFF9AA3AD)).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (x > 0) Arrangement.Start else Arrangement.End,
        ) {
            if (x > 0) Ic(R.drawable.ic_mail, Color.White, size = 22.dp)
            Text(if (x > 0) "  받은 메시지" else "메시지 보내기  ", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (x < 0) Ic(R.drawable.ic_mail, Color.White, size = 22.dp)
        }
        Box(
            Modifier.offset { IntOffset(x.roundToInt(), 0) }.draggable(
                rememberDraggableState { d -> x += d }, Orientation.Horizontal, enabled = onSwipe != null,
                onDragStopped = {
                    if (abs(x) >= limit) go?.invoke(x < 0)
                    animate(x, 0f) { v, _ -> x = v }   // 덜 밀고 떼면 제자리로
                },
            )
        ) { PersonRowBody(p, depth, starred, checked, onHold, onClick) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonRowBody(p: Person, depth: Int, starred: Boolean, checked: Boolean?, onHold: () -> Unit, onClick: () -> Unit) {
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).combinedClickable(onClick = onClick, onLongClick = onHold)) {
        Row(Modifier.padding(start = 16.dp + INDENT * depth, end = 14.dp, top = 11.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            if (checked != null) Ic(if (checked) R.drawable.ic_check_box else R.drawable.ic_check_box_blank, if (checked) HeaderBlueDeep else sub, Modifier.padding(end = 10.dp), size = 24.dp)
            StatusDot(p.st)
            Spacer(Modifier.width(10.dp))
            if (starred) Ic(R.drawable.ic_star, StarYellow, Modifier.padding(end = 3.dp), size = 15.dp)
            Text(p.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (p.st == "로그오프") sub else MaterialTheme.colorScheme.onSurface)
            Text(
                "  " + listOf(p.role, p.tail).filter { it.isNotBlank() }.joinToString(" · "),
                color = sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    }
}

/** 아래 검색 줄: 「온라인만」 칩 · 입력칸 */
@Composable
private fun OrgSearchBar(text: String, onlineOnly: Boolean, onText: (String) -> Unit, onOnline: () -> Unit) {
    val focus = LocalFocusManager.current
    val line = MaterialTheme.colorScheme.outline
    Column {
        HorizontalDivider(color = line)
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "온라인만", fontSize = 13.sp, maxLines = 1,
                color = if (onlineOnly) Color.White else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .then(if (onlineOnly) Modifier.background(HeaderBlueDeep, RoundedCornerShape(6.dp)) else Modifier.border(1.dp, line, RoundedCornerShape(6.dp)))
                    .clickable(onClick = onOnline).padding(horizontal = 8.dp, vertical = 9.dp),
            )
            Spacer(Modifier.width(6.dp))
            BasicTextField(
                value = text, onValueChange = onText, singleLine = true,
                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Row(Modifier.border(1.dp, line, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_search), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.weight(1f)) {
                            if (text.isEmpty()) Text("이름 · 초성 · 부서 검색", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
                            inner()
                        }
                        if (text.isNotEmpty()) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = "검색어 지우기", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp).clickable { onText("") })
                        }
                    }
                },
            )
        }
        Spacer(Modifier.height(0.dp))
    }
}
