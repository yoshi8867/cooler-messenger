package com.yoshi0311.cooler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.R
import com.yoshi0311.cooler.data.Timetable
import com.yoshi0311.cooler.data.TtCell
import com.yoshi0311.cooler.data.TtTable
import com.yoshi0311.cooler.data.net.Duty
import com.yoshi0311.cooler.data.net.Person
import com.yoshi0311.cooler.data.net.RequestError
import com.yoshi0311.cooler.data.net.SrvDay
import java.time.LocalDate

/**
 * 조직도의 사람들에게 컴시간의 표를 짝짓는다. [chosen] 은 전에 골라 둔 것([Person.id] → 컴시간 이름).
 * 돌려주는 것: 사람마다의 표(컴시간에 없으면 null), 그리고 같은 이름이 여럿이라 골라야 하는 첫 사람과 후보들
 */
fun matchTimetable(people: List<Person>, who: List<TtTable>, chosen: Map<String, String>): Pair<List<TtTable?>, Pair<Person, List<String>>?> {
    var ask: Pair<Person, List<String>>? = null
    val tables = people.map { p ->
        val want = chosen[p.id]
        val found = who.filter { it.ask == (want ?: p.name) }
        when {
            found.size <= 1 -> found.firstOrNull()
            else -> found.firstOrNull { it.name == want } ?: found.firstOrNull { it.name == p.name } ?: null.also { if (ask == null) ask = p to found.map { it.name } }
        }
    }
    return tables to ask
}

private val WEEKDAYS = listOf("월", "화", "수", "목", "금")
private val SHADES = listOf(0xFFFFE08A, 0xFFA9D6FF, 0xFFB9E8B0, 0xFFFFBFC9, 0xFFD7C2FF, 0xFFFFCC99, 0xFF9FE3DC, 0xFFE2E2A0, 0xFFC9D3E0, 0xFFF3B6E6).map { Color(it) }
private val DOT = Color(0xFFE53935)
private val LEGEND = 30.dp        // 범례의 이름 칸과 조직도 버튼의 높이

/**
 * 주간 시간표 화면. 한 명이면 그 사람의 표, 여럿이면 한 표에 겹쳐 본다(함께 빈 시간 찾기).
 * 사람들은 [TimetableViewModel.ttPeople]. [onPick] 은 조직도에서 사람을 더 고르러 가기
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimetableScreen(vm: TimetableViewModel, onBack: () -> Unit, onPick: () -> Unit) {
    val people by vm.ttPeople.collectAsStateWithLifecycle()
    val chosen by vm.ttNames.collectAsStateWithLifecycle()
    var week by rememberSaveable { mutableStateOf<Int?>(null) }
    val book by vm.ttBook.collectAsStateWithLifecycle()
    val srvDays by vm.srvDays.collectAsStateWithLifecycle()
    val srvHours by vm.srvHours.collectAsStateWithLifecycle()
    val groups by vm.orgGroups.collectAsStateWithLifecycle()
    var error by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }                  // 주 고르는 창
    var off by remember { mutableStateOf(emptySet<String>()) }        // 범례에서 꺼 둔 사람
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var bells by remember { mutableStateOf(Bells.load(ctx)) }          // 교시 시각 묶음들과 고른 것
    var bellOpen by remember { mutableStateOf(false) }
    val asks = people.map { chosen[it.id] ?: it.name }.distinct()
    // 넣어 둔 것으로 바로 그리고, 그 사이 PC 에 달라진 것만 묻는다(넣어 둔 것이 있으면 실패해도 조용히 둔다)
    LaunchedEffect(Unit) {
        try { vm.refreshTimetable() } catch (e: RequestError) { error = e.message ?: "불러오지 못했습니다" }
    }
    val d = remember(book, asks, week) { book?.timetable(asks, week) }
    val (tables, asking) = remember(people, d, chosen) { matchTimetable(people, d?.who.orEmpty(), chosen) }
    val many = people.size > 1
    val soft = MaterialTheme.colorScheme.onSurfaceVariant

    Column(Modifier.fillMaxSize()) {
        HeaderBar {
            Ic(R.drawable.ic_arrow_back, Color.White, Modifier.clickable(onClick = onBack).padding(horizontal = 10.dp, vertical = 8.dp), desc = "뒤로")
            HeaderTitle(if (many) "시간표 ${people.size}명" else (people.firstOrNull()?.name ?: "") + " 시간표", Modifier.weight(1f))
            if (d != null && d.weeks.isNotEmpty()) {
                // 주 넘기기: ◀ 12/7-12/12 ▶ (세모는 Material 아이콘). 가운데를 누르면 주 고르는 창
                Ic(R.drawable.ic_arrow_left, if (d.week > 0) Color.White else Color.White.copy(alpha = 0.3f), Modifier.clickable(enabled = d.week > 0) { week = d.week - 1 }.padding(horizontal = 2.dp, vertical = 4.dp), size = 32.dp, desc = "앞 주")
                Text(weekLabel(d.weeks[d.week]), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { picking = true }.padding(vertical = 8.dp))
                Ic(R.drawable.ic_arrow_right, if (d.week < d.weeks.lastIndex) Color.White else Color.White.copy(alpha = 0.3f), Modifier.clickable(enabled = d.week < d.weeks.lastIndex) { week = d.week + 1 }.padding(horizontal = 2.dp, vertical = 4.dp), size = 32.dp, desc = "다음 주")
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 8.dp).navigationBarsPadding()) {
            // 처음 한 번(넣어 둔 것이 없을 때)만 기다린다
            if (d == null && error.isNotEmpty()) Text(error, Modifier.padding(vertical = 10.dp), color = soft, fontSize = 14.sp)
            else if (d == null) Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("  시간표를 받는 중…", color = soft, fontSize = 14.sp)
            }
            val monday = d?.let { runCatching { LocalDate.parse(it.weeks[it.week]) }.getOrNull() }
            // (요일, 교시) → 그 칸에 수업이 있는 (사람 번호, 칸)들. 꺼 둔 사람은 뺀다
            val at = remember(tables, off, people) {
                tables.flatMapIndexed { i, t -> if (t == null || people[i].id in off) emptyList() else t.cells.map { (it.day to it.period) to (i to it) } }.groupBy({ it.first }, { it.second })
            }
            val bell = bells.first[bells.second]
            val shown = maxOf(7, at.keys.maxOfOrNull { it.second } ?: 0)
            // 나이스 복무: (요일, 교시) → (사람 번호, 글자)들, 요일 → 어느 교시에도 못 놓는 것들. 꺼 둔 사람은 뺀다
            val duty = remember(people, off, monday, srvDays, srvHours, groups, bell, shown) {
                dutyCells(people, off, monday, srvDays, srvHours, groups.flatMap { it.people } + people, bell.times().take(shown))
            }
            TtGrid(monday, at, duty.first, duty.second, many, people, bell) { bellOpen = true }
            // 범례: 색 × 이름(누르면 그 사람을 끄고 켠다)과 사람 더 고르기
            FlowRow(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (many) people.forEachIndexed { i, p ->
                    val on = p.id !in off
                    Text(
                        p.name + if (tables.getOrNull(i) == null && d != null) " (없음)" else "",
                        fontSize = 13.sp, color = if (on) Color(0xFF1B1B1B) else soft, textDecoration = if (on) TextDecoration.None else TextDecoration.LineThrough,
                        modifier = Modifier.background(if (on) SHADES[i % SHADES.size] else Color.Transparent, RoundedCornerShape(6.dp))
                            .border(1.dp, if (on) Color.Transparent else MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                            .clickable { off = if (on) off + p.id else off - p.id }.height(LEGEND).padding(horizontal = 9.dp).wrapContentHeight(Alignment.CenterVertically),
                    )
                }
                // 이름들과 같은 높이
                Box(
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)).clickable(onClick = onPick).height(LEGEND).padding(horizontal = 9.dp),
                    contentAlignment = Alignment.Center,
                ) { Ic(R.drawable.ic_account_tree, MaterialTheme.colorScheme.onSurface, size = 20.dp, desc = "교사 고르기") }
            }
            if (d != null) Text(
                "빨간 점은 기본 시간표와 달라진 곳입니다 — 생긴 수업(교체·보강) 또는 사라진 수업. 컴시간알리미가 ${d.saved}에 받은 것.\n" +
                    "복무(나이스)는 PC가 받아 둔 날만 보입니다 — 받을 때마다 그날부터 그 주 금요일까지. 걸치는 교시마다 적고, 결재 중이면 ?.",
                Modifier.padding(top = 10.dp), color = soft, fontSize = 11.sp, lineHeight = 15.sp,
            )
        }
    }

    if (bellOpen) BellDialog(bells.first, bells.second, onDismiss = { bellOpen = false }) { list, pick -> bells = list to pick; Bells.save(ctx, list, pick) }
    if (picking && d != null) WeekPicker(d, onDismiss = { picking = false }) { week = it; picking = false }

    // 컴시간에 같은 이름이 여럿: 누구인지 한 번 고르면 기억한다(설정에서 지울 수 있다)
    asking?.let { (p, names) ->
        AlertDialog(
            onDismissRequest = onBack,
            title = { Text("${p.name} — 누구인가요?") },
            text = {
                Column {
                    Text(listOf(p.dept, p.role).filter { it.isNotBlank() }.joinToString(" · ") + "\n컴시간에 같은 이름이 여럿입니다. 한 번 고르면 기억합니다.", color = soft, fontSize = 13.sp)
                    names.forEach { n ->
                        Text(n, fontSize = 16.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth().clickable { vm.setTtName(p.id, n) }.padding(vertical = 12.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = onBack) { Text("닫기") } },
        )
    }
}

/** `12/7-12/12` — 그 주의 월요일부터 토요일 */
private fun weekLabel(monday: String): String {
    val m = runCatching { LocalDate.parse(monday) }.getOrNull() ?: return monday
    val e = m.plusDays(5)
    return "${m.monthValue}/${m.dayOfMonth}-${e.monthValue}/${e.dayOfMonth}"
}

/** 주 고르기: 죽 내려 보며 고른다. 오늘이 든 주는 색을 달리하고, 지금 보는 주는 굵게 */
@Composable
private fun WeekPicker(d: Timetable, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val state = androidx.compose.foundation.lazy.rememberLazyListState((d.week - 3).coerceAtLeast(0))
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        androidx.compose.material3.Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(vertical = 12.dp)) {
                Text("주 고르기", Modifier.padding(horizontal = 18.dp, vertical = 6.dp), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 420.dp), state = state) {
                    items(d.weeks.size) { i ->
                        val now = i == d.now
                        Row(
                            Modifier.fillMaxWidth().background(if (now) HeaderBlue.copy(alpha = 0.18f) else Color.Transparent).clickable { onPick(i) }.padding(horizontal = 18.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(weekLabel(d.weeks[i]), fontSize = 16.sp, fontWeight = if (i == d.week) FontWeight.Bold else FontWeight.Normal, color = if (now) HeaderBlueDeep else MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                            Text(listOfNotNull("이번 주".takeIf { now }, "보는 중".takeIf { i == d.week }).joinToString(" · "), fontSize = 12.sp, color = if (now) HeaderBlueDeep else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 그 주([monday]) 날마다 받아 둔 복무를 사람들에게 붙여 칸에 놓는다.
 * → ((요일, 교시) → (사람 번호, 글자)들, 요일 → 어느 교시에도 못 놓는 (사람 번호, 글자)들). 받아 두지 않은 날은 비어 있다
 */
private fun dutyCells(
    people: List<Person>, off: Set<String>, monday: LocalDate?, days: Map<String, SrvDay>, hours: String,
    everyone: List<Person>, times: List<Pair<Int, Int>>,
): Pair<Map<Pair<Int, Int>, List<Pair<Int, String>>>, Map<Int, List<Pair<Int, String>>>> {
    val cells = HashMap<Pair<Int, Int>, MutableList<Pair<Int, String>>>()
    val rest = HashMap<Int, MutableList<Pair<Int, String>>>()
    if (monday == null) return cells to rest
    val (s, e) = Duty.hours(hours) ?: Duty.hours(Duty.DEFAULT_HOURS)!!
    for (d in 1..5) {
        val ymd = monday.plusDays(d - 1L).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
        val day = days[ymd] ?: continue
        val matched = Duty.match(day.items, everyone)
        people.forEachIndexed { i, p ->
            if (p.id in off) return@forEachIndexed
            val sl = Duty.slots(matched[p.id] ?: return@forEachIndexed, ymd, times, s, e)
            sl.at.forEach { (per, ts) -> ts.forEach { cells.getOrPut(d to per) { mutableListOf() } += i to it } }
            sl.rest.forEach { rest.getOrPut(d) { mutableListOf() } += i to it }
        }
    }
    return cells to rest
}

private val DUTY_INK = Color(0xFF8D4E00)    // 한 명 보기의 복무 글자

/** 여럿 보기의 카드 한 장: 사람 색 바탕에 「이름 수업」 또는 「이름 복무」. 칸이 좁으면 글씨를 줄인다(10sp → 최소 5sp) */
@Composable
private fun TtCard(text: String, shade: Color, modifier: Modifier = Modifier) {
    androidx.compose.foundation.text.BasicText(
        text, maxLines = 1, softWrap = false,
        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 5.sp, maxFontSize = 10.sp, stepSize = 0.5.sp),
        style = TextStyle(textAlign = TextAlign.Center, color = Color(0xFF1B1B1B)),
        modifier = modifier.fillMaxWidth().background(shade, RoundedCornerShape(3.dp)).padding(horizontal = 1.dp, vertical = 1.dp),
    )
}

/** 한 칸의 복무들: 여럿 보기는 사람 색 카드, 한 명 보기는 글자만 */
@Composable
private fun DutyLines(list: List<Pair<Int, String>>, many: Boolean, people: List<Person>) {
    list.forEach { (i, t) ->
        if (many) TtCard(people[i].name + " " + t, SHADES[i % SHADES.size], Modifier.padding(horizontal = 2.dp))
        else Text(t, fontSize = 12.sp, lineHeight = 14.sp, color = DUTY_INK, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

private val NOW_CLASS = Color(0xFFFFE680)   // 지금 수업 중인 칸
private val NOW_NEXT = Color(0xFFFFF4C2)    // 쉬는 시간·점심에 다음 수업 칸

/**
 * 맨 윗줄은 「교시 · 월12/7 …」(날짜는 작게), 첫 칸은 1~7(8교시 수업이 있으면 8까지). 빈 시간은 바탕 그대로, 수업은 흰 칸.
 * 4교시와 5교시 사이에는 선 없는 얇은 빈 줄(점심), 오늘의 열에는 굵은 테두리
 */
@Composable
private fun TtGrid(
    monday: LocalDate?, at: Map<Pair<Int, Int>, List<Pair<Int, TtCell>>>,
    duty: Map<Pair<Int, Int>, List<Pair<Int, String>>>, dutyRest: Map<Int, List<Pair<Int, String>>>,
    many: Boolean, people: List<Person>, bell: Bell, onBell: () -> Unit,
) {
    val times = bell.times()
    val line = MaterialTheme.colorScheme.outline
    val ink = MaterialTheme.colorScheme.onSurface
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val strong = HeaderBlueDeep
    // 30초마다 지금 시각을 다시 본다(날이 바뀌면 오늘 열도 따라 옮겨 간다)
    val clock by androidx.compose.runtime.produceState(java.time.LocalDateTime.now()) {
        while (true) { kotlinx.coroutines.delay(30_000); value = java.time.LocalDateTime.now() }
    }
    val today = clock.toLocalDate()
    val todayCol = (1..5).firstOrNull { monday?.plusDays(it - 1L) == today } ?: 0
    val last = maxOf(7, at.keys.maxOfOrNull { it.second } ?: 0)
    // 지금 교시(수업 중) 또는 쉬는 시간·점심·조회 전이면 다가올 교시. 오늘 열이 없거나 마지막 교시가 끝났으면 0
    val m = clock.hour * 60 + clock.minute
    val nowP = if (todayCol == 0) 0 else times.take(last).indexOfFirst { m < it.second } + 1
    val inClass = nowP > 0 && m >= times[nowP - 1].first
    val side = 30.dp
    val blank = MaterialTheme.colorScheme.surfaceVariant            // 빈 시간의 바탕(앱 바탕이 흰색이라 수업 칸과 가려 보이게)
    Column(
        Modifier.background(blank).border(1.dp, line).drawWithContent {
            drawContent()
            if (todayCol > 0) {
                val w = (size.width - side.toPx()) / 5
                val t = 2.5.dp.toPx()
                drawRect(strong, topLeft = Offset(side.toPx() + w * (todayCol - 1) + t / 2, t / 2), size = Size(w - t, size.height - t), style = Stroke(t))
            }
        },
    ) {
        Row(Modifier.fillMaxWidth().height(34.dp)) {
            // 「교시」를 누르면 교시 시각 창
            Box(Modifier.width(side).fillMaxHeight().border(0.5.dp, line).clickable(onClick = onBell), contentAlignment = Alignment.Center) { Text("교시", fontSize = 11.sp, color = strong, textDecoration = TextDecoration.Underline) }
            WEEKDAYS.forEachIndexed { i, w ->
                val day = monday?.plusDays(i.toLong())
                val now = i + 1 == todayCol
                Box(Modifier.weight(1f).fillMaxHeight().border(0.5.dp, line), contentAlignment = Alignment.Center) {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontSize = 14.sp, fontWeight = if (now) FontWeight.Bold else FontWeight.SemiBold)) { append(w) }
                            if (day != null) withStyle(SpanStyle(fontSize = 10.sp)) { append("${day.monthValue}/${day.dayOfMonth}") }
                        },
                        textAlign = TextAlign.Center, color = if (now) strong else ink,
                    )
                }
            }
        }
        // 어느 교시에도 못 놓는 복무(기간 비공개·수업 시간 밖) — 있을 때만 머리 아래 한 줄
        if (dutyRest.isNotEmpty()) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 26.dp)) {
            Box(Modifier.width(side).fillMaxHeight().border(0.5.dp, line), contentAlignment = Alignment.Center) { Text("그 밖", fontSize = 9.sp, color = soft) }
            for (day in 1..5) {
                val list = dutyRest[day].orEmpty()
                Box(Modifier.weight(1f).fillMaxHeight().border(0.5.dp, line).background(if (list.isEmpty()) blank else Color.White)) {
                    Column(Modifier.align(Alignment.Center).padding(vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        DutyLines(list, many, people)
                    }
                }
            }
        }
        for (p in 1..last) {
            if (p == bell.after + 1) Box(Modifier.fillMaxWidth().height(8.dp))          // 점심 — 열 사이 선이 없다(고른 교시 시각의 점심 자리)
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 46.dp)) {
                // 지금(또는 다음) 교시는 번호 칸을 파란 바탕 흰 글자로
                val hot = p == nowP
                Box(Modifier.width(side).fillMaxHeight().border(0.5.dp, line).background(if (hot) strong else Color.Transparent), contentAlignment = Alignment.Center) {
                    // 교시 번호 아래에 시작 시각(고른 교시 시각 묶음에서)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$p", fontSize = 13.sp, color = if (hot) Color.White else soft, fontWeight = if (hot) FontWeight.Bold else null)
                        times.getOrNull(p - 1)?.let { Text(hm(it.first), fontSize = 9.sp, lineHeight = 10.sp, color = if (hot) Color.White else soft) }
                    }
                }
                for (day in 1..5) {
                    val here = at[day to p].orEmpty()
                    val busy = duty[day to p].orEmpty()
                    // 수업이나 복무가 하나라도 있으면 흰 칸(공강이 아니다). 사라진 수업만 있는 칸은 빈 시간 바탕 그대로
                    // 오늘 열의 지금 교시 칸은 노랑 — 수업 중이면 진하게, 쉬는 시간·점심에 다음 교시면 옅게
                    val fill = if (hot && day == todayCol) (if (inClass) NOW_CLASS else NOW_NEXT) else if (here.any { !it.second.gone } || busy.isNotEmpty()) Color.White else blank
                    Box(Modifier.weight(1f).fillMaxHeight().border(0.5.dp, line).background(fill)) {
                        // 여럿 보기의 카드는 칸 위쪽부터 쌓는다(한 명 보기의 글자는 가운데)
                        Column(Modifier.align(if (many) Alignment.TopCenter else Alignment.Center).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            here.forEach { (i, c) ->
                                // 여럿 보기: 수업마다 카드. 통상과 달라진 것은 그 카드 오른쪽 위에 빨간 점 —
                                // 생긴 수업은 그 사람 색 카드에, 사라진 수업은 흰 카드에 줄 그은 글씨로
                                if (many) Box(Modifier.padding(horizontal = 2.dp).fillMaxWidth()) {
                                    // 이름과 수업을 한 줄에. 칸이 좁으면 넘치지 않게 글씨를 줄인다(10sp → 최소 5sp)
                                    androidx.compose.foundation.text.BasicText(
                                        people[i].name + " " + c.label, maxLines = 1, softWrap = false,
                                        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 5.sp, maxFontSize = 10.sp, stepSize = 0.5.sp),
                                        style = TextStyle(textAlign = TextAlign.Center, color = if (c.gone) soft else Color(0xFF1B1B1B), textDecoration = if (c.gone) TextDecoration.LineThrough else TextDecoration.None),
                                        modifier = Modifier.fillMaxWidth()
                                            .then(if (c.gone) Modifier.background(Color.White, RoundedCornerShape(3.dp)).border(0.5.dp, line, RoundedCornerShape(3.dp)) else Modifier.background(SHADES[i % SHADES.size], RoundedCornerShape(3.dp)))
                                            .padding(horizontal = 1.dp, vertical = 1.dp),
                                    )
                                    if (c.changed || c.gone) Box(Modifier.align(Alignment.TopEnd).padding(2.dp).size(5.dp).background(DOT, CircleShape))
                                }
                                else if (!c.gone) Text(c.label, fontSize = 13.sp, lineHeight = 15.sp, color = Color(0xFF1B1B1B), textAlign = TextAlign.Center)
                            }
                            // 복무는 수업 다음에 — 여럿 보기는 수업 카드와 같은 사람 색 카드, 한 명 보기는 글자만
                            DutyLines(busy, many, people)
                        }
                        // 한 명 보기: 통상과 달라진 칸(수업이 생겼거나 사라졌거나)의 오른쪽 위에 빨간 점
                        if (!many && here.any { it.second.changed || it.second.gone }) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(6.dp).background(DOT, CircleShape))
                    }
                }
            }
        }
    }
}
