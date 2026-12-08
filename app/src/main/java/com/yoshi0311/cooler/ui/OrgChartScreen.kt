package com.yoshi0311.cooler.ui

import androidx.compose.foundation.background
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
import kotlinx.coroutines.delay

private const val ONLINE = "온라인"
private const val FAV_PATH = "★ 즐겨찾기"

/** 이름·초성, 또는 부서·담당·내선의 일부 */
private fun Person.matches(path: String, q: String) =
    hangulMatch(name, q) || role.contains(q, true) || path.contains(q, true) || (q.length >= 2 && ext.contains(q))

/**
 * 조직도: 쿨메신저의 나무를 접고 펴는 묶음 목록으로. 검색은 아래.
 * [onPick] 이 있으면 받는 사람 고르기 화면으로 쓴다: 사람을 눌러 여러 명을 체크하고 머리띠의 「완료」로 돌려준다.
 * [picked] 는 이미 골라 둔 사람들(체크된 채로 시작).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrgChartScreen(
    vm: AppViewModel, state: ConnState,
    onWrite: (Person) -> Unit, onHistory: (Person) -> Unit,
    onPick: ((List<Person>) -> Unit)? = null, picked: List<Person> = emptyList(), onClose: () -> Unit = {},
) {
    val groups by vm.orgGroups.collectAsStateWithLifecycle()
    val collapsed by vm.orgCollapsed.collectAsStateWithLifecycle()
    val favorites by vm.orgFavorites.collectAsStateWithLifecycle()
    val refreshing by vm.orgRefreshing.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    var onlineOnly by rememberSaveable { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<Person?>(null) }
    // ponytail: 화면을 돌리면 체크가 처음으로 돌아간다(remember). 거슬리면 뷰모델로 올린다
    var chosen by remember { mutableStateOf(picked) }
    val tap: (Person) -> Unit = { p ->
        if (onPick == null) sheet = p
        else chosen = if (chosen.any { it.id == p.id }) chosen.filterNot { it.id == p.id } else chosen + p
    }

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

    // 찾는 중에는 다 편다
    val rows = remember(shown, collapsed, q) { orgRows(shown, if (q.isEmpty()) collapsed else emptySet()) }

    Column(Modifier.fillMaxSize().imePadding()) {
        HeaderBar {
            if (onPick != null) {
                Text("✕", color = Color.White, fontSize = 20.sp, modifier = Modifier.clickable(onClick = onClose).padding(horizontal = 10.dp, vertical = 8.dp))
                HeaderTitle("받는사람 고르기", Modifier.weight(1f))
                Text(
                    "완료 (${chosen.size})", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                    modifier = Modifier.background(HeaderBlueDeep, RoundedCornerShape(6.dp)).clickable { onPick(chosen) }.padding(horizontal = 12.dp, vertical = 7.dp),
                )
            } else {
                HeaderTitle("조직도")
                Spacer(Modifier.width(10.dp))
                StatePill(state)
            }
        }
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { vm.refreshOrg(quiet = false) }, modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize()) {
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
                        val under = if (onPick == null) emptyList() else remember(shown, r.path) {
                            shown.filter { it.path == r.path || it.path.startsWith(r.path + PATH_SEP) }.flatMap { it.people }.distinctBy { it.id }
                        }
                        val n = under.count { u -> chosen.any { it.id == u.id } }
                        FolderRow(
                            r, open = q.isNotEmpty() || r.path !in collapsed,
                            mark = if (onPick == null) null else if (n == 0) "☐" else if (n == under.size) "☑" else "▣",
                            onMark = {
                                chosen = if (n == under.size) chosen.filterNot { c -> under.any { it.id == c.id } }
                                else chosen + under.filterNot { u -> chosen.any { it.id == u.id } }
                            },
                        ) { vm.toggleOrgGroup(r.path) }
                    }
                    else PersonRow(p, r.depth, p.id in favorites && r.path != FAV_PATH, checked = if (onPick == null) null else chosen.any { it.id == p.id }) { tap(p) }
                }
            }
        }
        OrgSearchBar(text, onlineOnly, onText = { text = it }, onOnline = { onlineOnly = !onlineOnly })
    }

    sheet?.let { p ->
        PersonSheet(p, p.id in favorites, onDismiss = { sheet = null }, onWrite = onWrite, onHistory = onHistory, onFavorite = { vm.toggleOrgFavorite(p.id) })
    }
}

/** 사람을 눌렀을 때 아래에서 올라오는 메뉴(쿨메신저 우클릭 메뉴에서 쓸 것만). 읽기 화면의 보낸사람에서도 쓴다 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonSheet(p: Person, favorite: Boolean, onDismiss: () -> Unit, onWrite: (Person) -> Unit, onHistory: (Person) -> Unit, onFavorite: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusDot(p.st)
                Spacer(Modifier.width(8.dp))
                Text(p.name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("  " + listOf(p.dept, p.role, p.st.takeIf { it != "?" }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SheetItem("✉  메시지 보내기") { onDismiss(); onWrite(p) }
            // ponytail: 내선 → 직통번호 규칙이 정해지면 다이얼 열기로 바꾼다. 지금은 번호만 보여 준다
            if (p.ext.isNotEmpty()) SheetItem("📞  내선 ${p.ext}", enabled = false) {}
            SheetItem("🗂  주고받은 메시지 보기") { onDismiss(); onHistory(p) }
            SheetItem(if (favorite) "☆  즐겨찾기에서 빼기" else "★  즐겨찾기에 추가") { onFavorite(); onDismiss() }
        }
    }
}

@Composable
private fun SheetItem(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label, fontSize = 16.sp,
        color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 22.dp, vertical = 14.dp),
    )
}

private val INDENT = 18.dp

@Composable
private fun FolderRow(r: OrgRow, open: Boolean, mark: String? = null, onMark: () -> Unit = {}, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onClick)) {
        Row(Modifier.padding(start = 12.dp + INDENT * r.depth, end = 12.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (open) "▾" else "▸", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.width(18.dp))
            Text(r.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(r.count.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            if (mark != null) Text(
                mark, fontSize = 20.sp, color = if (mark == "☐") MaterialTheme.colorScheme.onSurfaceVariant else HeaderBlueDeep,
                modifier = Modifier.clickable(onClick = onMark).padding(start = 14.dp),
            )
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
private fun PersonRow(p: Person, depth: Int, starred: Boolean, checked: Boolean? = null, onClick: () -> Unit) {
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(start = 16.dp + INDENT * depth, end = 14.dp, top = 11.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(p.st)
            Spacer(Modifier.width(10.dp))
            Text((if (starred) "★ " else "") + p.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (p.st == "로그오프") sub else MaterialTheme.colorScheme.onSurface)
            Text(
                "  " + listOf(p.role, p.tail).filter { it.isNotBlank() }.joinToString(" · "),
                color = sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (checked != null) Text(if (checked) "☑" else "☐", fontSize = 20.sp, color = if (checked) HeaderBlueDeep else sub, modifier = Modifier.padding(start = 8.dp))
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
