package com.yoshi0311.cooler.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.R
import com.yoshi0311.cooler.data.net.FILE_MAX
import com.yoshi0311.cooler.data.net.Fetch
import com.yoshi0311.cooler.data.net.FxDir
import com.yoshi0311.cooler.data.net.FxFile
import kotlinx.coroutines.delay

/** 이보다 크면(고른 것은 합계) 받기 전에 구글 드라이브로 보내기를 권한다 */
private const val BIG = 5L * 1024 * 1024
private val FolderYellow = Color(0xFFE8B931)

/**
 * 「PC 파일」: PC 의 에이전트 기본 폴더를 윈도 탐색기처럼 둘러본다. 위는 폴더, 아래는 파일(가운데 막대를 끌어 몫을 바꾼다),
 * 영역마다 정렬, 맨 아래 찾기(「하위 폴더까지」를 켜면 PC 가 찾는다). 파일을 누르면 받기 메뉴, 길게 누르면 여럿 고르기.
 * 에이전트 잠금 안에 있다 — 잠겨 있으면 지문부터.
 * onAttach 가 있으면 쓰기 화면의 「PC에서 고르기」: 파일을 누르면 고르고, 아래 「첨부」가 고른 것을 넘긴다(받기 메뉴는 없다)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PcFilesScreen(vm: PcFilesViewModel, onBack: () -> Unit, leaving: () -> Boolean = { false }, onAttach: ((List<FxFile>) -> Unit)? = null) {
    val attachMode = onAttach != null
    // 고르기는 이 화면을 열 때마다 새로(받기 화면에서 고르던 것이 섞이지 않게)
    DisposableEffect(attachMode) { if (attachMode) vm.clearPicked(); onDispose { if (attachMode) vm.clearPicked() } }
    val ctx = LocalContext.current
    val paired by vm.paired.collectAsStateWithLifecycle()
    val locked by vm.locked.collectAsStateWithLifecycle()
    val root by vm.root.collectAsStateWithLifecycle()
    val path by vm.path.collectAsStateWithLifecycle()
    val listing by vm.listing.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val found by vm.found.collectAsStateWithLifecycle()
    val finding by vm.finding.collectAsStateWithLifecycle()
    val dirOrder by vm.dirOrder.collectAsStateWithLifecycle()
    val fileOrder by vm.fileOrder.collectAsStateWithLifecycle()
    val split by vm.split.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val deep by vm.deep.collectAsStateWithLifecycle()
    val picked by vm.picked.collectAsStateWithLifecycle()
    val states by vm.states.collectAsStateWithLifecycle()
    val dim = MaterialTheme.colorScheme.onSurfaceVariant

    LaunchedEffect(Unit) { vm.notices.collect { vm.notify(it.first) } }
    // 잠겨 있으면 지문 창을 한 번 띄운다(취소하면 빈 곳을 눌러 다시)
    var prompted by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { prompted = false }
    val autoUnlock = {
        if (paired && locked && !prompted && !leaving()) { prompted = true; unlockAgent(ctx, { vm.unlocked() }, { vm.notify(it) }) }
    }
    LaunchedEffect(paired, locked) { if (!locked) prompted = false else autoUnlock() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.checkIdle(); autoUnlock() }
    LaunchedEffect(locked) { if (!locked) vm.go(path, force = true) }     // 받아 둔 목록을 먼저 보이고 새로 받는다
    // 「하위 폴더까지」: 치기를 멈추고 0.6초 뒤에 PC 에 묻는다
    LaunchedEffect(query, deep, path, locked) {
        if (deep && query.isNotBlank() && !locked) { delay(600); vm.find(query) } else if (query.isBlank()) vm.find("")
    }

    val picking = picked.isNotEmpty()
    BackHandler {
        when {
            picking -> vm.clearPicked()
            query.isNotEmpty() -> vm.query.value = ""
            !vm.up() -> onBack()
        }
    }

    // 지금 보일 것: 찾는 말이 있으면 거른 것(하위 폴더까지면 PC 가 찾은 것)
    val q = query.trim().lowercase()
    val deepMode = deep && q.isNotEmpty()
    val src = if (deepMode) found else listing
    val dirs = sortDirs(src?.dirs.orEmpty().filter { deepMode || q.isEmpty() || q in it.name.lowercase() }, dirOrder)
    val files = sortFiles(src?.files.orEmpty().filter { deepMode || q.isEmpty() || q in it.name.lowercase() }, fileOrder)

    var menu by remember { mutableStateOf<FxFile?>(null) }          // 누른 파일의 메뉴
    var bigAsk by remember { mutableStateOf<List<FxFile>?>(null) }  // 5MB 넘는 받기의 확인 창
    val startGet = { list: List<FxFile> ->
        val ok = list.filter { it.size <= FILE_MAX }
        if (ok.size < list.size) vm.notify("50MB가 넘는 ${list.size - ok.size}개는 받지 않습니다 (구글 드라이브로 보내기 준비 중)")
        if (ok.isNotEmpty()) { if (ok.sumOf { it.size } > BIG) bigAsk = ok else { vm.get(ok); vm.clearPicked() } }
    }

    Column(Modifier.fillMaxSize()) {
        HeaderBar {
            if (attachMode && !picking) {
                Ic(R.drawable.ic_arrow_back, Color.White, desc = "뒤로", size = 22.dp, modifier = Modifier.clickable { onBack() }.padding(vertical = 8.dp))
                Spacer(Modifier.width(12.dp))
                HeaderTitle("첨부할 PC 파일 고르기", Modifier.weight(1f))
                if (paired && !locked) Ic(R.drawable.ic_sync, Color.White, desc = "새로 고침", size = 22.dp, modifier = Modifier.clickable { vm.refresh() }.padding(8.dp))
            } else if (picking) {
                Ic(R.drawable.ic_close, Color.White, desc = "고르기 끝", size = 22.dp, modifier = Modifier.clickable { vm.clearPicked() }.padding(vertical = 8.dp))
                Spacer(Modifier.width(12.dp))
                HeaderTitle("${picked.size}개 · ${sizeText(picked.values.sumOf { it.size })}", Modifier.weight(1f))
                Text("전체 선택", color = Color.White, fontSize = 14.sp, modifier = Modifier.clickable { vm.pickAll(files) }.padding(8.dp))
            } else {
                Ic(R.drawable.ic_arrow_back, Color.White, desc = "뒤로", size = 22.dp, modifier = Modifier.clickable { onBack() }.padding(vertical = 8.dp))
                Spacer(Modifier.width(12.dp))
                HeaderTitle("PC 파일", Modifier.weight(1f))
                if (paired && !locked) Ic(R.drawable.ic_sync, Color.White, desc = "새로 고침", size = 22.dp, modifier = Modifier.clickable { vm.refresh() }.padding(8.dp))
            }
        }
        when {
            !paired -> Notice("에이전트와 연동해야 PC 파일을 볼 수 있습니다.\n\n꿀메신저PC의 설정 → 「에이전트 연동…」 QR을 찍어 주세요.")
            locked -> Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) { unlockAgent(ctx, { vm.unlocked() }, { vm.notify(it) }) })
            else -> Column(Modifier.fillMaxSize().imePadding()) {
                Crumbs(root ?: "PC", path) { vm.go(it) }
                if (loading || finding) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp)) else Spacer(Modifier.height(2.dp))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
                if (src?.cut == true) Text(
                    if (deepMode) "찾은 것이 많아 앞의 것만 보입니다 — 더 자세히 쳐 주세요" else "항목이 많아 앞의 것만 보입니다",
                    color = dim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                )
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val total = constraints.maxHeight.toFloat()
                    val density = LocalDensity.current
                    val topH = with(density) { (total * split).toDp() }
                    Column(Modifier.fillMaxSize()) {
                        // 위: 폴더
                        Column(Modifier.height(topH).fillMaxWidth()) {
                            PaneHead("폴더", dirs.size, listOf(FxSort.NAME, FxSort.DATE), dirOrder) { vm.sortDirs(it) }
                            LazyColumn(Modifier.weight(1f)) {
                                if (src == null) item { Text(if (deepMode) "찾는 중…" else "받는 중…", color = dim, modifier = Modifier.padding(12.dp)) }
                                else if (dirs.isEmpty()) item { Text(if (q.isEmpty()) "아래 폴더가 없습니다" else "맞는 폴더가 없습니다", color = dim, fontSize = 13.sp, modifier = Modifier.padding(12.dp)) }
                                items(dirs, key = { "d:" + it.path }) { d -> DirRow(d, deepMode, root) { vm.go(d.path) } }
                            }
                        }
                        // 가운데 막대: 끌면 위아래 몫이 바뀐다
                        Box(
                            Modifier.fillMaxWidth().height(14.dp).background(MaterialTheme.colorScheme.surfaceVariant)
                                .draggable(rememberDraggableState { dy -> vm.setSplit(vm.split.value + dy / total) }, Orientation.Vertical, onDragStopped = { vm.saveSplit() }),
                            contentAlignment = Alignment.Center,
                        ) { Box(Modifier.size(width = 36.dp, height = 4.dp).background(dim.copy(alpha = .5f), RoundedCornerShape(2.dp))) }
                        // 아래: 파일
                        Column(Modifier.weight(1f).fillMaxWidth()) {
                            PaneHead("파일", files.size, FxSort.entries, fileOrder) { vm.sortFiles(it) }
                            LazyColumn(Modifier.weight(1f)) {
                                if (src != null && files.isEmpty()) item { Text(if (q.isEmpty()) "파일이 없습니다" else "맞는 파일이 없습니다", color = dim, fontSize = 13.sp, modifier = Modifier.padding(12.dp)) }
                                items(files, key = { "f:" + it.id }) { f ->
                                    FileRow(
                                        f, states[f.id], picking, f.id in picked, deepMode, root,
                                        onClick = { if (picking || attachMode) vm.toggle(f) else menu = f },
                                        onLong = { vm.toggle(f) },
                                    )
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                if (attachMode && picking) Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Button(onClick = { onAttach!!(picked.values.toList()); vm.clearPicked(); onBack() }, modifier = Modifier.weight(1f)) {
                        Text("첨부 (${picked.size}개 · ${sizeText(picked.values.sumOf { it.size })})")
                    }
                }
                else if (picking) Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = { startGet(picked.values.toList()) }, modifier = Modifier.weight(1f)) { Text("폰으로 받기 (${picked.size})") }
                    OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.weight(1f)) { Text("구글 드라이브 · 준비 중", fontSize = 13.sp, maxLines = 1) }
                }
                else SearchBar(query, deep, onQuery = { vm.query.value = it }, onDeep = { vm.setDeep(it) }, onGo = { if (deep) vm.find(query) })
            }
        }
    }

    menu?.let { f ->
        val st = states[f.id]
        val close = { menu = null }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(f.name, fontSize = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    Text("${sizeText(f.size)} · ${dateText(f.m)}" + if (deepMode) " · ${dirLabel(f.dir, root)}" else "", color = dim, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))
                    when (st) {
                        is Fetch.Done -> {
                            MenuItem("열기") { close(); vm.open(f.id) }
                            MenuItem("공유") { close(); vm.share(f.id) }
                            MenuItem("다시 받기") { close(); startGet(listOf(f)) }
                        }
                        is Fetch.Running -> MenuItem("받기 취소", color = Danger) { close(); vm.cancel(f.id) }
                        else -> if (f.size > FILE_MAX) MenuItem("폰으로 받기 — 50MB가 넘어 받을 수 없습니다", enabled = false) {}
                            else MenuItem(if (st is Fetch.Failed) "이어 받기" else "폰으로 받기") { close(); startGet(listOf(f)) }
                    }
                    MenuItem("구글 드라이브로 보내기 · 준비 중", enabled = false) {}
                }
            },
            confirmButton = { TextButton(onClick = close) { Text("닫기") } },
        )
    }

    bigAsk?.let { list ->
        val total = list.sumOf { it.size }
        val close = { bigAsk = null }
        AlertDialog(
            onDismissRequest = close,
            title = { Text("큰 파일입니다", fontSize = 18.sp) },
            text = {
                Column {
                    Text(
                        (if (list.size == 1) list[0].name else "${list.size}개 파일") + " · ${sizeText(total)}\n\n" +
                            "폰으로 받으면 오래 걸릴 수 있습니다. 5MB가 넘는 파일은 구글 드라이브로 보내기를 권합니다.",
                        fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text("구글 드라이브로 보내기 · 준비 중") }
                }
            },
            confirmButton = { TextButton(onClick = { close(); vm.get(list); vm.clearPicked() }) { Text("그래도 폰으로 받기") } },
            dismissButton = { TextButton(onClick = close) { Text("취소") } },
        )
    }
}

/** 경로 줄: 기본 폴더 › 2026 › 학적 — 누르면 그 단계로 */
@Composable
private fun Crumbs(root: String, path: String, onGo: (String) -> Unit) {
    val parts = if (path.isEmpty()) emptyList() else path.split('/')
    val scroll = rememberScrollState()
    LaunchedEffect(path) { scroll.scrollTo(scroll.maxValue) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val label = if (root == "바탕 화면") "Desktop" else root
        Crumb(label, parts.isEmpty()) { onGo("") }
        parts.forEachIndexed { i, p ->
            Text(" › ", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
            Crumb(p, i == parts.lastIndex) { onGo(parts.take(i + 1).joinToString("/")) }
        }
    }
}

@Composable
private fun Crumb(text: String, last: Boolean, onClick: () -> Unit) {
    Text(
        text, fontSize = 14.sp, maxLines = 1,
        fontWeight = if (last) FontWeight.Bold else FontWeight.Normal,
        color = if (last) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
        modifier = Modifier.clickable(enabled = !last, onClick = onClick).padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

/** 영역 머리: 「폴더 12」와 정렬 단추들(누른 기준은 굵게 ↑↓, 다시 누르면 차례가 뒤집힌다) */
@Composable
private fun PaneHead(title: String, n: Int, sorts: List<FxSort>, order: FxOrder, onSort: (FxSort) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$title $n", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        sorts.forEach { s ->
            val on = s == order.by
            Text(
                s.label + if (on) (if (order.asc) "↑" else "↓") else "",
                fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable { onSort(s) }.padding(horizontal = 7.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun DirRow(d: FxDir, showWhere: Boolean, root: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Ic(R.drawable.ic_folder, FolderYellow, size = 22.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(d.name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (showWhere) Text(dirLabel(d.dir, root), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(dateText(d.m), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(f: FxFile, st: Fetch?, picking: Boolean, on: Boolean, showWhere: Boolean, root: String?, onClick: () -> Unit, onLong: () -> Unit) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLong)
            .background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = .10f) else Color.Transparent),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = if (picking) 2.dp else 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (picking) Checkbox(on, onCheckedChange = { onClick() }, modifier = Modifier.size(40.dp))
            TypeBadge(f.ext)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(f.name, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    sizeText(f.size) + "  ·  " + dateText(f.m) + if (showWhere) "  ·  " + dirLabel(f.dir, root) else "",
                    fontSize = 12.sp, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            when (st) {
                is Fetch.Done -> Text("✓", color = Color(0xFF2E7D32), fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(start = 6.dp))
                is Fetch.Failed -> Text("!", color = Danger, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(start = 6.dp))
                is Fetch.Running -> Text(if (st.size > 0) "${st.got * 100 / st.size}%" else "대기", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
                null -> Unit
            }
        }
        if (st is Fetch.Running && st.size > 0) LinearProgressIndicator(
            progress = { st.got.toFloat() / st.size }, modifier = Modifier.fillMaxWidth().height(2.dp).padding(horizontal = 12.dp),
        )
    }
}

/** 확장자 꼬리표: 한글 파랑 · 엑셀 초록 · 파워포인트 주황 · PDF 빨강 · 사진 보라 · 압축 갈색 · 그 밖은 회색 */
@Composable
private fun TypeBadge(ext: String) {
    val color = when (ext) {
        "hwp", "hwpx", "doc", "docx", "txt", "rtf" -> Color(0xFF2F6FD6)
        "xls", "xlsx", "csv", "cell" -> Color(0xFF1E8E4E)
        "ppt", "pptx", "show" -> Color(0xFFD9692B)
        "pdf" -> Color(0xFFD32F2F)
        "jpg", "jpeg", "png", "gif", "bmp", "webp", "heic" -> Color(0xFF8E44AD)
        "zip", "7z", "rar", "alz", "egg" -> Color(0xFF8D6E63)
        "mp4", "mov", "avi", "mkv", "mp3", "wav", "m4a" -> Color(0xFF00897B)
        else -> Color(0xFF8A8F98)
    }
    Box(Modifier.size(width = 34.dp, height = 22.dp).background(color, RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
        Text(ext.take(4).uppercase().ifEmpty { "—" }, color = Color.White, fontSize = if (ext.length > 3) 8.sp else 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun MenuItem(text: String, enabled: Boolean = true, color: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    Text(
        text, fontSize = 15.sp,
        color = if (enabled) color else MaterialTheme.colorScheme.onSurface.copy(alpha = .38f),
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(vertical = 11.dp),
    )
}

/** 맨 아래 찾기 줄과 「하위 폴더까지」 */
@Composable
private fun SearchBar(query: String, deep: Boolean, onQuery: (String) -> Unit, onDeep: (Boolean) -> Unit, onGo: () -> Unit) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            query, onQuery, singleLine = true, modifier = Modifier.weight(1f),
            placeholder = { Text(if (deep) "하위 폴더까지 이름 찾기" else "이 폴더에서 이름 찾기", fontSize = 14.sp) },
            leadingIcon = { Ic(R.drawable.ic_search, MaterialTheme.colorScheme.onSurfaceVariant) },
            trailingIcon = if (query.isEmpty()) null else {
                { IconButton(onClick = { onQuery("") }) { Ic(R.drawable.ic_close, MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp, desc = "지우기") } }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onGo() }),
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 15.sp),
        )
        Column(Modifier.padding(start = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Switch(deep, onDeep)
            Text("하위 폴더", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
