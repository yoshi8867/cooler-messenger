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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.mutableIntStateOf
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

private const val ONLINE = "온라인"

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
    vm: OrgViewModel, state: ConnState,
    onWrite: (Person) -> Unit, onHistory: (Person) -> Unit,
    onPick: ((List<Person>) -> Unit)? = null, picked: List<Person> = emptyList(), onClose: () -> Unit = {},
    onWriteMany: (List<Person>) -> Unit = {},
    onTimetable: (List<Person>) -> Unit = {}, pickTitle: String = "받는사람 고르기",
) {
    val groups by vm.orgGroups.collectAsStateWithLifecycle()
    val collapsed by vm.orgCollapsed.collectAsStateWithLifecycle()
    val refreshing by vm.orgRefreshing.collectAsStateWithLifecycle()
    val duties by vm.duties.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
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
        while (state == ConnState.Ready) { vm.refreshOrg(quiet = true); delay(600_000) }
    }

    val keep = onPick == null       // 조직도 탭(고르기 화면이 아님)

    // 태그: 조직도 탭에서 켠 것은 뷰모델에(교사 바텀시트에서 태그를 눌러 들어오게), 고르기 화면은 저마다 따로
    val tags by vm.tags.collectAsStateWithLifecycle()
    val tagMode by vm.tagMode.collectAsStateWithLifecycle()
    val tabSel by vm.orgTagSel.collectAsStateWithLifecycle()
    var pickSel by remember { mutableStateOf(emptyList<String>()) }
    val sel = (if (keep) tabSel else pickSel).filter { s -> tags.any { it.name == s } }
    val setSel: (List<String>) -> Unit = { if (keep) vm.orgTagSel.value = it else pickSel = it }
    var tagEditing by remember { mutableStateOf(false) }
    var tagOpen by rememberSaveable { mutableStateOf(sel.isNotEmpty()) }     // 태그 줄은 검색 줄의 태그 버튼으로 연다
    var tagDialog by remember { mutableStateOf<String?>(null) }     // "" 이면 새 태그, 아니면 그 태그 이름 바꾸기
    var tagging by remember { mutableStateOf(false) }               // 고른 사람들에게 태그 붙이기

    val q = text.trim()
    val shown = remember(groups, q, tags, sel, tagMode) {
        val byTag = tagFilter(tags, sel, tagMode)
        // 검색어가 태그 이름에 걸리면 그 태그를 가진 사람도 나온다
        val byText = if (q.isEmpty()) emptySet() else tags.filter { it.name.contains(q, true) }.flatMap { it.members }.toSet()
        groups
            .map { g -> g.copy(people = g.people.filter { p ->
                val key = vm.tagKey(p)
                (byTag == null || key in byTag) && (q.isEmpty() || p.matches(g.path, q) || key in byText)
            }) }
            .filter { it.people.isNotEmpty() }
    }
    val underOf = { path: String -> shown.filter { it.path == path || it.path.startsWith(path + PATH_SEP) }.flatMap { it.people }.distinctBy { it.id } }

    // 찾거나 태그로 거르는 중에는 다 편다
    val filtering = q.isNotEmpty() || sel.isNotEmpty()
    val rows = remember(shown, collapsed, filtering) { orgRows(shown, if (!filtering) collapsed else emptySet()) }

    // 마지막으로 보던 자리에서 시작하고, 스크롤이 멈출 때마다 적어 둔다(거르는 중의 자리는 적지 않는다)
    val start = remember { if (keep) vm.orgScroll else 0 to 0 }
    val listState = rememberLazyListState(start.first, start.second)
    val unfiltered by rememberUpdatedState(!filtering)
    if (keep) LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { moving ->
            if (!moving && unfiltered) vm.orgScroll = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }
    }

    // 검색어를 지우면 맨 위로
    var clears by remember { mutableIntStateOf(0) }
    LaunchedEffect(clears) { if (clears > 0) { listState.scrollToItem(0); if (keep) vm.orgScroll = 0 to 0 } }

    // 고르기 화면에는 아래 메뉴 띠가 없다 — 시스템 내비게이션 바만큼 올리지 않으면 검색 줄이 그 밑에 깔린다
    Column(Modifier.fillMaxSize().navigationBarsPadding().keyboardPadding()) {
        HeaderBar {
            if (onPick != null) {
                Ic(R.drawable.ic_close, Color.White, Modifier.clickable(onClick = onClose).padding(horizontal = 10.dp, vertical = 8.dp), desc = "닫기")
                HeaderTitle(pickTitle, Modifier.weight(1f))      // 「완료」는 아래 검색 줄 오른쪽에 — 한 손 엄지가 닿는 곳
            } else if (selecting) {
                Ic(R.drawable.ic_close, Color.White, Modifier.clickable(onClick = stopSelecting).padding(horizontal = 10.dp, vertical = 8.dp), desc = "고르기 끝내기")
                HeaderTitle("${chosen.size}명 선택", Modifier.weight(1f))
            } else {
                HeaderTitle("조직도", Modifier.weight(1f))
                StatePill(state, Modifier.clickable { vm.refreshOrg(quiet = false) })     // 눌러서 새로 받기
            }
        }
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { vm.refreshOrg(quiet = false) }, modifier = Modifier.weight(1f).fillMaxWidth()) {
            // 고르는 중에는 떠 있는 버튼이 마지막 줄을 가리지 않게 아래를 비운다
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = if (selecting) 72.dp else 0.dp)) {
                if (shown.isEmpty()) {
                    item(key = "empty") {
                        Box(Modifier.fillParentMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(
                                when {
                                    groups.isNotEmpty() -> "찾는 사람이 없습니다"
                                    state == ConnState.Unpaired -> "설정에서 PC와 연동해 주세요"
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
                            r, open = filtering || r.path !in collapsed,
                            mark = if (!marking) null else if (n == 0) R.drawable.ic_check_box_blank else if (n == under.size) R.drawable.ic_check_box else R.drawable.ic_check_box_some,
                            onMark = {
                                chosen = if (n == under.size) chosen.filterNot { c -> under.any { it.id == c.id } }
                                else chosen + under.filterNot { u -> chosen.any { it.id == u.id } }
                                if (selecting && chosen.isEmpty()) selecting = false
                            },
                            onHold = { hold(underOf(r.path)) },
                        ) { if (!filtering) vm.toggleOrgGroup(r.path) }      // 찾는 중에는 다 펴 보이니 눌러도 그대로 — 안 보이는 채로 기억만 뒤집히지 않게
                    }
                    else PersonRow(
                        p, r.depth, duty = duties[p.id]?.text,
                        checked = if (!marking) null else chosen.any { it.id == p.id },
                        onHold = { hold(listOf(p)) },
                        onSwipe = if (marking) null else ({ write -> if (write) onWrite(p) else onHistory(p) }),
                    ) { tap(p) }
                }
            }
            // 여러 명 고르는 중: 검색 줄 바로 위 오른쪽에 떠 있는 버튼
            if (selecting) Row(Modifier.align(Alignment.BottomEnd).padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // 둘 이상 골랐으면 함께 보는 시간표(같이 빈 시간 찾기)
                FloatButton(R.drawable.ic_tag, "태그") { tagging = true }
                if (chosen.size >= 2) FloatButton(R.drawable.ic_timetable, "시간표") { val list = chosen; stopSelecting(); onTimetable(list) }
                FloatButton(R.drawable.ic_mail, "메시지") { val list = chosen; stopSelecting(); onWriteMany(list) }
            }
        }
        // 고르는 중에 태그로 걸렀으면 보이는 사람을 한 번에 체크하거나 푼다
        val visible = if (marking && sel.isNotEmpty()) shown.flatMap { it.people }.distinctBy { it.id } else emptyList()
        val allIn = visible.isNotEmpty() && visible.all { v -> chosen.any { it.id == v.id } }
        OrgSearchBar(
            text, onText = { if (it.isEmpty() && text.isNotEmpty()) clears++; text = it }, done = if (onPick == null) null else "완료 (${chosen.size})", onDone = { onPick?.invoke(chosen) },
            tagOpen = tagOpen, onTagOpen = { if (tagOpen) { setSel(emptyList()); tagEditing = false }; tagOpen = !tagOpen },     // 닫으면 거르기도 푼다
        ) {
            TagBar(
                tags, sel, tagMode, tagEditing,
                onTap = { name -> if (tagEditing) tagDialog = name else setSel(tagTapped(sel, name, tagMode)) },
                onMode = { val m = vm.cycleTagMode(); if (m == com.yoshi0311.cooler.data.net.TagStore.ONE && sel.size > 1) setSel(listOf(sel.last())) },
                onEdit = { tagEditing = !tagEditing },
                onAdd = { tagDialog = "" },
                all = if (visible.isEmpty()) null else if (allIn) "${visible.size}명 모두 풀기" else "${visible.size}명 모두 선택",
                onAll = {
                    chosen = if (allIn) chosen.filterNot { c -> visible.any { it.id == c.id } } else chosen + visible.filterNot { v -> chosen.any { it.id == v.id } }
                    if (selecting && chosen.isEmpty()) selecting = false
                },
            )
        }
    }

    sheet?.let { p ->
        PersonSheet(
            vm, p, onDismiss = { sheet = null }, onWrite = onWrite, onHistory = onHistory, onTimetable = { onTimetable(listOf(it)) },
            onTag = { name -> sheet = null; text = ""; setSel(listOf(name)); tagOpen = true },
        )
    }
    if (tagging) TagAssignSheet(vm, chosen, onDismiss = { tagging = false })
    tagDialog?.let { name ->
        if (name.isEmpty()) TagNameDialog("새 태그", onDismiss = { tagDialog = null }, onSave = vm::addTag)
        else TagNameDialog("태그 이름 바꾸기", init = name, onDismiss = { tagDialog = null }, onSave = { vm.renameTag(name, it).also { ok -> if (ok && !keep) pickSel = pickSel.map { s -> if (s == name) it.trim() else s } } }, onDelete = { vm.deleteTag(name) })
    }
}

@Composable
private fun FloatButton(icon: Int?, label: String, onClick: () -> Unit) {
    Row(
        Modifier.shadow(6.dp, RoundedCornerShape(50)).background(HeaderBlueDeep, RoundedCornerShape(50)).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Ic(icon, Color.White, size = 20.dp)
        Text(if (icon != null) "  $label" else label, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

/**
 * 사람을 눌렀을 때 아래에서 올라오는 메뉴(쿨메신저 우클릭 메뉴에서 쓸 것만). 읽기 화면의 보낸사람에서도 쓴다.
 * 번호는 등록해 둔 개인 번호, 내선(앞 번호 + 내선), 업무분장 — 없으면 그 줄이 없다.
 * 메시지 버튼 줄 위에 그 사람의 태그. 태그를 누르면 [onTag](조직도를 그 태그로 거른다)
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PersonSheet(vm: OrgViewModel, p: Person, onDismiss: () -> Unit, onWrite: (Person) -> Unit, onHistory: (Person) -> Unit, onTimetable: ((Person) -> Unit)? = null, onTag: (String) -> Unit) {
    val ctx = LocalContext.current
    val phone = vm.phoneOf(p)
    val direct = vm.directOf(p)
    val ext = vm.extOf(p)
    val duty = vm.dutyOf(p)
    val srv = vm.duties.collectAsStateWithLifecycle().value[p.id]
    val tags by vm.tags.collectAsStateWithLifecycle()
    val mine = tags.filter { vm.tagKey(p) in it.members }
    var tagging by remember { mutableStateOf(false) }
    if (tagging) TagAssignSheet(vm, listOf(p), onDismiss = { tagging = false })
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusDot(p.st)
                Spacer(Modifier.width(8.dp))
                Text(p.name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("  " + listOf(p.dept, p.role).filter { it.isNotBlank() }.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // 이름 바로 아래 오늘 나이스 복무 — 조직도 줄은 하나만 보이니 여기서는 전부(결재 중이면 "(상신)"). 없으면 줄도 없다
            if (srv != null) androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            ) { srv.all.forEach { DutyChip(it) } }
            val card = MaterialTheme.colorScheme.surfaceContainerLow      // 밀리는 줄 뒤로 색 띠가 비치지 않게
            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                mine.forEach { t -> TagPill(t.name) { onDismiss(); onTag(t.name) } }
                TagPill("＋ 태그", neutral = true) { tagging = true }
            }
            Row(Modifier.fillMaxWidth()) {
                SheetItem(R.drawable.ic_edit, "메시지 보내기", modifier = Modifier.weight(1f)) { onDismiss(); onWrite(p) }
                SheetItem(R.drawable.ic_mail, "받은 메시지", modifier = Modifier.weight(1f)) { onDismiss(); onHistory(p) }
            }
            if (onTimetable != null) SheetItem(R.drawable.ic_timetable, "시간표") { onDismiss(); onTimetable(p) }
            // 번호 줄은 메시지함·조직도와 같은 손짓: 왼쪽으로 밀면 전화, (휴대전화는) 오른쪽으로 밀면 문자. 눌러도 전화
            if (direct.isNotEmpty()) SwipeRow(start = null, end = R.drawable.ic_call to "전화 걸기", onSwipe = { onDismiss(); ctx.openUri("tel:$direct") }) {
                Box(Modifier.background(card)) { SheetItem(R.drawable.ic_call, "내선번호  $direct", note = "← 전화", strong = ext.length.coerceAtMost(direct.length)) { onDismiss(); ctx.openUri("tel:$direct") } }
            }
            else if (ext.isNotEmpty()) SheetItem(R.drawable.ic_call, "내선번호 $ext  (설정에 내선 앞 번호를 적으면 걸 수 있습니다)", enabled = false) {}
            if (phone.isNotEmpty()) SwipeRow(
                start = R.drawable.ic_sms to "문자 보내기", end = R.drawable.ic_call to "전화 걸기",
                onSwipe = { toLeft -> onDismiss(); ctx.openUri(if (toLeft) "tel:$phone" else "smsto:$phone") },
            ) {
                Box(Modifier.background(card)) { SheetItem(R.drawable.ic_smartphone, "휴대전화  $phone", note = "문자 →  ← 전화") { onDismiss(); ctx.openUri("tel:$phone") } }
            }
            if (duty.isNotEmpty()) {
                var open by remember(p.id) { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { FoldMark(open) }
                    Spacer(Modifier.width(14.dp))
                    Text("업무분장", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                    Text(if (open) "접기" else "더 보기", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (open) Text(duty, Modifier.padding(start = 58.dp, end = 22.dp, bottom = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 21.sp)
            }
        }
    }
}

/** [strong] 은 굵게·밑줄로 보일 끝 글자 수(내선번호의 내선 부분) */
@Composable
private fun SheetItem(icon: Int, label: String, enabled: Boolean = true, note: String = "", strong: Int = 0, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) {
    val ink = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.clickable(enabled = enabled, onClick = onClick).padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Ic(icon, ink, size = 22.dp)
        Spacer(Modifier.width(14.dp))
        Text(
            androidx.compose.ui.text.buildAnnotatedString {
                append(label)
                if (strong > 0) addStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline), label.length - strong, label.length)
            },
            fontSize = 16.sp, color = ink, modifier = Modifier.weight(1f),
        )
        if (note.isNotEmpty()) Text(note, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val INDENT = 18.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderRow(r: OrgRow, open: Boolean, mark: Int? = null, onMark: () -> Unit = {}, onHold: () -> Unit = {}, onClick: () -> Unit) {
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).combinedClickable(onClick = onClick, onLongClick = onHold)) {
        Row(Modifier.padding(start = 10.dp + INDENT * r.depth, end = 12.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            FoldMark(open)
            Spacer(Modifier.width(8.dp))
            if (mark != null) CoolCheck(
                when (mark) { R.drawable.ic_check_box -> 1; R.drawable.ic_check_box_some -> 2; else -> 0 },
                Modifier.padding(end = 8.dp).clickable(onClick = onMark),
            )
            Text(r.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(r.count.toString(), color = sub, fontSize = 12.sp)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    }
}

/** 재실·부재중·로그오프 아이콘 */
@Composable
private fun StatusDot(st: String) {
    StatusIcon(st)
}

@Composable
private fun PersonRow(p: Person, depth: Int, duty: String? = null, checked: Boolean? = null, onHold: () -> Unit = {}, onSwipe: ((write: Boolean) -> Unit)? = null, onClick: () -> Unit) {
    val mail = R.drawable.ic_mail
    SwipeRow(
        start = if (onSwipe != null) mail to "받은 메시지" else null, end = if (onSwipe != null) mail to "메시지 보내기" else null,
        onSwipe = { toLeft -> onSwipe?.invoke(toLeft) },
    ) { PersonRowBody(p, depth, duty, checked, onHold, onClick) }
}

/** 나이스 복무 칩: 회색 테두리·회색 글씨, 작게, 양끝 둥근(스타디움) */
@Composable
fun DutyChip(text: String, modifier: Modifier = Modifier) {
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text, color = sub, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1,
        modifier = modifier.border(1.dp, sub.copy(alpha = 0.6f), androidx.compose.foundation.shape.RoundedCornerShape(50)).padding(horizontal = 7.dp, vertical = 1.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonRowBody(p: Person, depth: Int, duty: String?, checked: Boolean?, onHold: () -> Unit, onClick: () -> Unit) {
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).combinedClickable(onClick = onClick, onLongClick = onHold)) {
        Row(Modifier.padding(start = 16.dp + INDENT * depth, end = 14.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (checked != null) CoolCheck(if (checked) 1 else 0, Modifier.padding(end = 8.dp))
            StatusDot(p.st)
            Spacer(Modifier.width(8.dp))
            Text(p.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (p.st == "로그오프") sub else MaterialTheme.colorScheme.onSurface)
            // 내선은 사람 창에만 — 이 자리는 오늘 복무
            Text(
                if (p.role.isBlank()) "" else "  " + p.role,
                color = sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (duty != null) DutyChip(duty, Modifier.padding(start = 6.dp))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    }
}

/**
 * 아래 검색 줄. 입력칸 오른쪽에 같은 높이의 태그 버튼 — 누르면 입력칸 위에 태그 줄([tagRow])이 열린다.
 * [done] 이 있으면(고르기 화면) 그 오른쪽에 그 글자의 버튼을 둔다
 */
@Composable
private fun OrgSearchBar(
    text: String, onText: (String) -> Unit, done: String? = null, onDone: () -> Unit = {},
    tagOpen: Boolean, onTagOpen: () -> Unit, tagRow: @Composable () -> Unit,
) {
    val focus = LocalFocusManager.current
    val line = MaterialTheme.colorScheme.outline
    Column {
        HorizontalDivider(color = line)
        if (tagOpen) tagRow()
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = text, onValueChange = onText, singleLine = true,
                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                modifier = Modifier.weight(1f).fillMaxHeight(),
                decorationBox = { inner ->
                    Row(Modifier.heightIn(min = 40.dp).fillMaxHeight().border(1.dp, line, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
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
            // 태그 버튼: 입력칸과 같은 높이·테두리. 열려 있으면 채운다
            Box(
                Modifier.padding(start = 8.dp).fillMaxHeight().width(42.dp).clip(RoundedCornerShape(8.dp))
                    .then(if (tagOpen) Modifier.background(HeaderBlueDeep) else Modifier.border(1.dp, line, RoundedCornerShape(8.dp)))
                    .clickable(onClick = onTagOpen),
                contentAlignment = Alignment.Center,
            ) { Ic(R.drawable.ic_tag, if (tagOpen) Color.White else MaterialTheme.colorScheme.onSurfaceVariant, size = 20.dp, desc = "태그") }
            if (done != null) Box(
                Modifier.padding(start = 8.dp).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(HeaderBlueDeep).clickable(onClick = onDone).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { Text(done, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
        }
        Spacer(Modifier.height(0.dp))
    }
}
