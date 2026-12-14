package com.yoshi0311.cooler.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import com.yoshi0311.cooler.R
import com.yoshi0311.cooler.data.MessageEntity
import com.yoshi0311.cooler.data.nameOf
import com.yoshi0311.cooler.data.namesOf
import com.yoshi0311.cooler.data.net.Fetch
import com.yoshi0311.cooler.data.net.FileFetcher
import com.yoshi0311.cooler.data.net.FileInfo
import com.yoshi0311.cooler.data.net.MessageSync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.yoshi0311.cooler.data.net.Person
import com.yoshi0311.cooler.data.net.filesOf
import com.yoshi0311.cooler.data.net.surveyNotice
import com.yoshi0311.cooler.data.roleOf
import com.yoshi0311.cooler.data.sizeLabel

/** 메시지 읽기. 열면 읽음으로 바꾼다(폰 안에서만 — 쿨메신저에서는 그대로 안 읽음) */
@Composable
fun MessageScreen(vm: MessagesViewModel, orgVm: OrgViewModel, box: String, key: Long, onBack: () -> Unit, onCompose: (mode: String, m: MessageEntity) -> Unit, onWrite: (Person) -> Unit, onHistory: (Person) -> Unit, onTimetable: (Person) -> Unit = {}, onTag: (String) -> Unit = {}, onSurvey: (Long) -> Unit = {}) {
    var who by remember { mutableStateOf<Person?>(null) }
    val flow = remember(box, key) { vm.message(box, key) }
    val m by flow.collectAsStateWithLifecycle(initialValue = null)
    LaunchedEffect(box, key) { vm.markRead(box, key) }
    val ctx = LocalContext.current
    val fetches by vm.fetches.collectAsStateWithLifecycle()
    var askFile by remember { mutableStateOf<Pair<Int, FileInfo>?>(null) }   // 이동통신망에서 받을지 묻는 중
    // 보낸 쪽지: 열면 수신 확인을 PC 에 물어 둔다(회수 버튼을 켤지 정하고, 「수신확인」을 누르면 바로 보이게). 못 물으면 까닭만 적어 둔다
    var acks by remember(box, key) { mutableStateOf<Acks?>(null) }
    var acksNote by remember(box, key) { mutableStateOf("") }
    var reloadAcks by remember(box, key) { mutableStateOf(0) }
    var showAcks by remember { mutableStateOf(false) }
    var askRecall by remember { mutableStateOf(false) }
    val recalling by vm.recalling.collectAsStateWithLifecycle()
    val conn by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(box, key, reloadAcks, conn) {
        if (box != MessageSync.SENT || conn != com.yoshi0311.cooler.data.net.ConnState.Ready) {
            if (box == MessageSync.SENT && acks == null) acksNote = "PC와 연결되면 볼 수 있습니다"
            return@LaunchedEffect
        }
        acksNote = "PC에 묻는 중…"
        try {
            acks = vm.acksOf(key)
            acksNote = ""
        } catch (e: com.yoshi0311.cooler.data.net.RequestError) {
            acksNote = e.message ?: "수신 확인을 받지 못했습니다"
        }
    }
    // 서식(HTML) 보기를 켜 두었으면 원문을 받아 온다. 못 받으면 일반 글로 보이고 까닭을 적는다
    val html by vm.bodyHtml.collectAsStateWithLifecycle()
    val scale by vm.bodyScale.collectAsStateWithLifecycle()
    // 받아 둔 것이 있으면 처음부터 그것으로 그린다(일반 글이 먼저 떴다가 바뀌지 않게)
    var page by remember(box, key) { mutableStateOf(if (html) vm.cachedBodyHtml(box, key) else null) }
    var note by remember(box, key) { mutableStateOf("") }
    var failed by remember(box, key) { mutableStateOf(false) }     // 서식 원문을 못 받았다 → 일반 글로
    LaunchedEffect(box, key, html) {
        if (!html || page != null) return@LaunchedEffect
        note = ""      // 받는 동안은 본문 자리에 스피너가 돈다
        try {
            page = vm.bodyHtmlOf(box, key)
            note = if (page.isNullOrBlank()) "이 메시지에는 서식 원문이 없습니다." else ""
        } catch (e: com.yoshi0311.cooler.data.net.RequestError) {
            failed = true
            note = "서식 원문을 받지 못했습니다 — " + (e.message ?: "PC와 연결되어야 합니다")
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HeaderBar {
            Ic(R.drawable.ic_arrow_back, Color.White, Modifier.clickable(onClick = onBack).padding(horizontal = 10.dp, vertical = 8.dp), size = 24.dp, desc = "뒤로")
            HeaderTitle("메시지", Modifier.weight(1f).padding(horizontal = 4.dp))
            Ic(
                if (m?.starred == true) R.drawable.ic_star else R.drawable.ic_star_outline, Color.White,
                Modifier.clickable { vm.toggleStar(box, key) }.padding(horizontal = 10.dp, vertical = 7.dp), size = 26.dp, desc = "별표",
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                m?.let {
                    MessageBody(
                        it, fetches, html, scale, page, note, waiting = html && page == null && !failed, onHtml = vm::setBodyHtml, onScale = vm::stepBodyScale,
                        onFile = { i, f -> if (vm.tapFile(box, key, i, f.size)) askFile = i to f },
                    ) { who = orgVm.personOf(it.sender) }
                }
                if (box == MessageSync.SENT) Spacer(Modifier.height(32.dp))     // 떠 있는 버튼에 끝 글이 가리지 않게
            }
            // 보낸 쪽지: 오른쪽 아래에 「수신 확인」(모두 열었다) 또는 「미확인」, 미확인이면 그 왼쪽에 「발송 취소」
            val a = acks
            if (box == MessageSync.SENT && m != null && a != null) Row(
                Modifier.align(Alignment.BottomEnd).padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                // HTML·−·+ 버튼과 같은 작은 회색 버튼
                if (a.recall) BodyButton("발송 취소") { if (!recalling) askRecall = true }
                BodyButton(if (a.recall) "미확인" else "수신 확인") { showAcks = true }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceAround) {
            // 회신은 받은 쪽지에만. 전달은 보낸 쪽지도 된다(원문을 붙인 새 글 — 첨부는 따라가지 않는다).
            // 내선: 받은 쪽지는 보낸 사람, 보낸 쪽지는 받는 사람이 한 명일 때 그 사람
            val cur = m
            val sent = box == MessageSync.SENT
            val other = cur?.let { c -> if (!sent) orgVm.personOf(c.sender) else c.sender.split(';').filter { it.isNotBlank() }.singleOrNull()?.let { orgVm.personOf(it) } }
            // 보낸 쪽지의 수신 확인·발송 취소는 본문 위에 떠 있는 버튼으로
            val acts = buildList {
                if (!sent) add(Act.REPLY to (cur != null))
                add(Act.FORWARD to (cur != null))
                add(Act.COPY to (cur != null))
                add(Act.CALL to (other != null))
                // 설문 알림 쪽지: 쿨메신저 본문이 「아래 '설문' 버튼을 누르면 …」이라고 하므로 여기에 그 버튼을 둔다
                if (!sent && cur != null && surveyNotice(cur.text)) add(Act.SURVEY to true)
            }
            acts.forEach { (act, on) ->
                val tint = if (on) HeaderBlueDeep else MaterialTheme.colorScheme.outline
                Row(
                    Modifier.clickable(enabled = on) {
                        val c = cur ?: return@clickable
                        when (act) {
                            Act.REPLY -> onCompose(Draft.REPLY, c)
                            Act.FORWARD -> onCompose(Draft.FORWARD, c)
                            Act.COPY -> {
                                ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("메시지", c.text))
                                if (android.os.Build.VERSION.SDK_INT < 33) vm.notify("본문을 복사했습니다")   // 13부터는 안드로이드가 알아서 알려 준다
                            }
                            Act.CALL -> {
                                val number = other?.let { orgVm.directOf(it) }.orEmpty()
                                if (number.isEmpty()) vm.notify("내선번호를 모릅니다 (설정 → 교사 연락처, 내선 앞 번호)") else ctx.openUri("tel:$number")
                            }
                            Act.SURVEY -> onSurvey(c.key)
                        }
                    }.padding(horizontal = if (acts.size > 4) 4.dp else 8.dp, vertical = 12.dp),     // 다섯 칸이면 좁혀서 한 줄에
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Ic(act.icon, tint, size = 19.dp)
                    Text((if (acts.size > 4) " " else "  ") + act.label, color = tint, fontWeight = FontWeight.SemiBold, fontSize = if (acts.size > 4) 14.sp else 15.sp)
                }
            }
        }
    }
    if (showAcks) AcksDialog(acks, acksNote, onReload = { reloadAcks++ }, onDismiss = { showAcks = false })
    if (askRecall) RecallDialog(acks, onDismiss = { askRecall = false }) {
        askRecall = false
        vm.recall(key) { err -> if (err == null) onBack() else vm.notify(err) }
    }
    askFile?.let { (i, f) ->
        ConfirmDialog(
            title = "이동통신망으로 받을까요?",
            text = f.name + "  " + sizeLabel(f.size).ifEmpty { "(용량 모름)" } + "\n와이파이가 아니라서 데이터 요금이 나갈 수 있습니다.",
            confirm = "받기", onConfirm = { askFile = null; vm.tapFile(box, key, i, f.size, sure = true) },
            onDismiss = { askFile = null },
        )
    }
    who?.let { p ->
        PersonSheet(orgVm, p, onDismiss = { who = null }, onWrite = onWrite, onHistory = onHistory, onTag = onTag, onTimetable = onTimetable)
    }
}

/** 읽기 화면 아래 줄의 버튼들 */
private enum class Act(val icon: Int, val label: String) {
    REPLY(R.drawable.ic_reply, "회신"),
    FORWARD(R.drawable.ic_forward, "전달"),
    COPY(R.drawable.ic_copy, "복사"),
    CALL(R.drawable.ic_call, "내선"),
    SURVEY(R.drawable.ic_survey, "설문"),
}

/** 보낸 쪽지의 수신 확인: 받는 사람·참조마다 연 시각, 안 연 사람은 「안 읽음」. 안 읽은 사람을 위로 */
@Composable
private fun AcksDialog(acks: Acks?, note: String, onReload: () -> Unit, onDismiss: () -> Unit) {
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (acks == null) "수신 확인" else "수신 확인 (${acks.list.size}명 중 ${acks.read}명 읽음)") },
        text = {
            if (acks == null) Text(note.ifEmpty { "PC에 묻는 중…" }, color = sub)
            else Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (note.isNotEmpty()) Text(note, color = sub, fontSize = 13.sp)
                acks.list.sortedBy { it.at.isNotEmpty() }.forEach { a ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(a.name + if (a.cc) " (참조)" else "", color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        if (a.at.isEmpty()) Text("안 읽음", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        else Text(ackTime(a.at), color = sub, fontSize = 13.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
        dismissButton = { TextButton(onClick = onReload) { Text("새로고침") } },
    )
}

/** 보낸 쪽지 발송 취소(쿨메신저의 「회수」)를 묻는 창 — 읽기 화면과 보낸메시지 목록이 함께 쓴다 */
@Composable
internal fun RecallDialog(acks: Acks?, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    ConfirmDialog(
        title = "발송을 취소할까요?",
        text = "아직 열어 보지 않은 사람에게서 사라지고, PC 쿨메신저의 보낸 메시지함과 이 폰에서도 지워집니다. " +
            "이미 열어 본 사람에게서는 취소되지 않습니다." +
            (acks?.let { "\n\n${it.list.size}명 중 ${it.read}명이 열어 보았습니다." } ?: ""),
        confirm = "발송 취소", onConfirm = onConfirm,
        onDismiss = onDismiss, dismiss = "닫기",
    )
}

/** '2026/12/11 12:42:06' → '12/11 12:42' */
private fun ackTime(at: String): String = if (at.length >= 16) at.substring(5, 16) else at

@Composable
private fun BodyButton(label: String, onClick: () -> Unit) {
    Text(
        label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
        modifier = Modifier.background(Color(0x99000000), RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 2.dp).widthIn(min = 14.dp),      // −, + 한 글자도 누를 만한 너비로
    )
}

private val STICKER = Regex("""https?://sticker\.coolmessenger\.com/[^"'\s>]*?/([A-Za-z]+_\d+)\.png""")

/**
 * 쿨메신저 이모티콘·스티커는 원문에 `<img src="https://sticker.coolmessenger.com/<묶음>/image_pack/<묶음>_001.png">` 로 들어 있다.
 * 바깥 그림은 불러오지 않으므로, 그 주소를 앱에 넣어 둔 같은 이름의 그림(assets/stickers/, tools/stickers.sh 로 받는다)으로 바꾼다.
 * 앱에 넣은 그림은 용량을 줄이려고 WebP 로 바꿔 둔 것이라 확장자만 다르다
 */
internal fun localStickers(html: String): String = STICKER.replace(html) { "stickers/" + it.groupValues[1] + ".webp" }

/** 본문 서식(HTML) 원문과 표 크게 보기 화면이 함께 쓰는 꾸밈 */
private const val BODY_CSS = "html,body{margin:0!important;padding:0!important}#cool{padding:14px;word-break:break-word;font-size:15px}" +
    "table{border-collapse:collapse}td,th{padding:2px 4px}img{max-width:100%;height:auto}" +
    // 표는 그 자리에서만 좌우로 민다. 칸 안 글이 한 글자씩 꺾이지 않게 낱말 단위로 줄을 바꾼다
    ".tw{position:relative}.ts{overflow-x:auto}.ts td,.ts th{word-break:keep-all}" +
    // 표 크게 보기 단추 — 표를 밀어도 따라가지 않고 보이는 칸의 오른쪽 아래에 떠 있다
    ".tmax{position:absolute;right:4px;bottom:4px;width:26px;height:26px;line-height:26px;text-align:center;border-radius:6px;" +
    "background:rgba(0,0,0,.35);color:#fff!important;text-decoration:none;font-size:15px}"

private const val TABLE_URL = "cooler-table:"

/** wrapTables 의 결과: 고친 원문과, 크게 보기 단추를 단 표들(단추의 번호 = 이 목록의 차례) */
internal class Tables(val html: String, val big: List<String>)

private val TABLE_TAG = Regex("""<(/?)table\b[^>]*>""", RegexOption.IGNORE_CASE)
private val ROW_TAG = Regex("""<(/?)(table|tr|td|th)\b[^>]*>""", RegexOption.IGNORE_CASE)
private val COLSPAN = Regex("""colspan\s*=\s*["']?(\d+)""", RegexOption.IGNORE_CASE)

/** 표의 첫 줄 칸 수(합친 칸은 그만큼 센다). 칸 안에 든 표의 칸은 세지 않는다 */
internal fun tableCols(t: String): Int {
    var depth = 0
    var rows = 0
    var cols = 0
    for (m in ROW_TAG.findAll(t)) {
        val close = m.groupValues[1].isNotEmpty()
        when (m.groupValues[2].lowercase()) {
            "table" -> if (close) depth-- else depth++
            "tr" -> if (depth == 1) { if (close) { if (rows == 1) return cols } else if (++rows == 2) return cols }
            else -> if (depth == 1 && !close && rows == 1) cols += COLSPAN.find(m.value)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 100) ?: 1
        }
    }
    return cols
}

/**
 * 맨 바깥 표마다 가로 스크롤 틀을 씌운다(표 안의 표는 그대로). 열이 둘 이상인 표에는 크게 보기 단추도 단다 —
 * 칸 하나짜리 표는 글을 상자처럼 두르려고 쓰는 일이 많아서 뺀다. 스크립트를 끈 채로 되게 단추는 링크(cooler-table:N)다.
 * 닫히지 않은 표는 건드리지 않는다
 */
internal fun wrapTables(html: String): Tables {
    val out = StringBuilder()
    val big = ArrayList<String>()
    var depth = 0
    var open = -1
    var copied = 0
    for (m in TABLE_TAG.findAll(html)) {
        if (m.groupValues[1].isEmpty()) {
            if (depth++ == 0) open = m.range.first
        } else if (depth > 0 && --depth == 0) {
            val t = html.substring(open, m.range.last + 1)
            out.append(html, copied, open).append("<div class=\"tw\"><div class=\"ts\">").append(t).append("</div>")
            if (tableCols(t) >= 2) { out.append("<a class=\"tmax\" href=\"$TABLE_URL${big.size}\">⛶</a>"); big += t }
            out.append("</div>")
            copied = m.range.last + 1
        }
    }
    out.append(html, copied, html.length)
    return Tables(out.toString(), big)
}

private fun bodyPage(inner: String, head: String = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">", css: String = "") =
    "<html><head>$head<style>$BODY_CSS$css</style></head><body><div id=\"cool\">$inner</div></body></html>"

/** 본문용 웹뷰: 스크립트·바깥 자원·파일 접근은 막고, 링크는 바깥 앱으로 연다. 표 크게 보기 링크는 onTable 로 */
private fun bodyWebView(ctx: android.content.Context, onTable: (Int) -> Unit) = android.webkit.WebView(ctx).apply {
    setBackgroundColor(0)
    settings.javaScriptEnabled = false
    settings.blockNetworkLoads = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.setSupportZoom(true)
    settings.builtInZoomControls = true
    settings.displayZoomControls = false
    webViewClient = object : android.webkit.WebViewClient() {
        override fun shouldOverrideUrlLoading(view: android.webkit.WebView, request: android.webkit.WebResourceRequest): Boolean {
            val u = request.url
            val s = u.toString()
            if (s.startsWith(TABLE_URL)) s.removePrefix(TABLE_URL).toIntOrNull()?.let(onTable)
            else if (u.scheme == "http" || u.scheme == "https") runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, u).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return true
        }
    }
}

/** 서식 원문을 그대로 보여 준다. 넓은 표는 그 자리에서 좌우로 밀고, 열이 둘 이상이면 오른쪽 아래 단추로 크게 본다 */
@Composable
private fun HtmlBody(html: String, scale: Float) {
    val tables = remember(html) { wrapTables(localStickers(html)) }
    val page = remember(tables) { bodyPage(tables.html) }
    var big by remember(html) { mutableStateOf<Int?>(null) }
    androidx.compose.ui.viewinterop.AndroidView(
        modifier = Modifier.fillMaxWidth().clipToBounds(),      // 안 자르면 웹뷰가 제 자리 밖(제목 줄)까지 흰 바탕을 칠한다
        factory = { ctx -> bodyWebView(ctx) { big = it } },
        update = { w ->
            w.settings.textZoom = (scale * 100).toInt()
            // 바탕 주소는 앱 자산 — 이모티콘 그림(stickers/…)만 여기서 읽힌다
            if (w.tag != page) { w.tag = page; w.loadDataWithBaseURL("file:///android_asset/", page, "text/html", "utf-8", null) }
        },
    )
    big?.let { i -> tables.big.getOrNull(i)?.let { TableDialog(it, scale) { big = null } } }
}

/**
 * 표 크게 보기: 표 하나만 꽉 찬 화면에 띄운다. 처음에는 표 전체가 들어오게 줄여 보이고, 두 손가락으로 키운다.
 * 너비를 정하지 않은 표는 글이 한 줄로 펼쳐지게 두되(너무 길면 1400px 에서 줄을 바꾼다) 그만큼 줄여 보인다
 */
@Composable
private fun TableDialog(table: String, scale: Float, onDismiss: () -> Unit) {
    val page = remember(table) {
        bodyPage("<div class=\"one\">$table</div>", head = "<meta name=\"viewport\" content=\"width=device-width\">",
            css = ".one{width:max-content;max-width:1400px}.one td,.one th{word-break:keep-all}")
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            androidx.compose.ui.viewinterop.AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    bodyWebView(ctx) {}.apply {
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                    }
                },
                update = { w ->
                    w.settings.textZoom = (scale * 100).toInt()
                    if (w.tag != page) { w.tag = page; w.loadDataWithBaseURL("file:///android_asset/", page, "text/html", "utf-8", null) }
                },
            )
            Text(
                "✕", color = Color.White, fontSize = 18.sp, textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).background(Color(0x99000000), RoundedCornerShape(8.dp))
                    .clickable(onClick = onDismiss).size(36.dp).padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun MessageBody(
    m: MessageEntity, fetches: Map<String, Fetch>, html: Boolean, scale: Float, page: String?, note: String, waiting: Boolean,
    onHtml: (Boolean) -> Unit, onScale: (Boolean) -> Unit, onFile: (Int, FileInfo) -> Unit, onSender: () -> Unit,
) {
    val sent = m.box == MessageSync.SENT
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    val line = MaterialTheme.colorScheme.outline
    val files = remember(m.filesJson) { filesOf(m.filesJson) }
    val uri = LocalUriHandler.current

    SelectionContainer {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(m.title.ifBlank { "(제목 없음)" }, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            if (sent) {
                // 보낸 쪽지의 from 칸은 받는 사람들이다
                Text("받는사람 " + namesOf(m.sender).joinToString(", "), color = sub, fontSize = 13.sp)
            } else {
                val role = roleOf(m.sender)
                Text(
                    buildAnnotatedString {
                        append("보낸사람 ")
                        withStyle(SpanStyle(color = HeaderBlueDeep, fontWeight = FontWeight.SemiBold)) { append(nameOf(m.sender)) }
                        if (role.isNotEmpty()) append(" ($role)")
                        append(" ›")
                    },
                    color = sub, fontSize = 13.sp, modifier = Modifier.clickable(onClick = onSender),
                )
                // 전체 발송이면 머릿수(「나 포함 N명」) 없이 「전체 발송」만
                if (m.toLine.isNotBlank()) Text("받는사람 " + if ("전체 발송" in m.toLine) "전체 발송" else m.toLine, color = sub, fontSize = 13.sp)
            }
            if (m.ccLine.isNotBlank()) Text("참조 " + m.ccLine, color = sub, fontSize = 13.sp)
            // 날짜 줄 오른쪽 끝에 본문 보기 버튼 셋 — 본문 위에 떠 있으면 글을 가려서 가로줄 위(머리 칸)로 옮겼다
            // 보기 바꾸기 · 글씨 작게 · 크게(마지막 상태가 남는다)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m.at, color = sub, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    BodyButton(if (html) "HTML" else "PLAIN") { onHtml(!html) }      // 지금 보기 방식을 적는다 — 누르면 다른 쪽으로
                    BodyButton("−") { onScale(false) }
                    BodyButton("+") { onScale(true) }
                }
            }
        }
    }
    HorizontalDivider(color = line)
    // 본문: 일반 글 또는 서식(HTML) 보기. 서식 원문을 받는 동안은 비워 둔다(일반 글을 먼저 보였다가 바꾸면 번쩍인다)
    if (html && page != null && page.isNotBlank()) HtmlBody(page, scale)
    else if (waiting) Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
        androidx.compose.material3.CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
    }
    else SelectionContainer {
        Text(m.text, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp * scale, lineHeight = 23.sp * scale, modifier = Modifier.fillMaxWidth().padding(14.dp))
    }
    if (html && note.isNotEmpty()) Text(note, color = sub, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
    if (m.cut) {
        Text("(너무 길어 잘렸습니다 — PC에서 확인)", color = sub, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
    }
    if (m.link.isNotBlank()) {
        Text(
            m.link, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, textDecoration = TextDecoration.Underline,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp).clickable { runCatching { uri.openUri(m.link.trim()) } },
        )
    }
    files.forEachIndexed { i, f ->
        // 줄을 누르면: 받기 → (받는 중이면) 취소 → (다 받았으면) 열기
        val st = fetches[FileFetcher.id(m.box, m.key, i)]
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).border(1.dp, line, RoundedCornerShape(8.dp)).clickable { onFile(i, f) }.padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 이름이 두 줄이 되어도 아이콘·용량·받기가 글 덩어리의 한가운데에 오게: 줄 높이를 글자에 맞추고 위아래를 똑같이 둔다
            val even = TextStyle(lineHeight = 19.sp, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))
            Ic(R.drawable.ic_attach, sub, size = 17.dp)
            Spacer(Modifier.width(6.dp))
            Text(f.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, style = even, modifier = Modifier.weight(1f))
            val size = sizeLabel(f.size)
            if (size.isNotEmpty()) Text(size, color = sub, fontSize = 12.sp, style = even, modifier = Modifier.padding(start = 6.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                when (st) {
                    is Fetch.Running -> (if (st.size > 0) "${st.got * 100 / st.size}%" else "받는 중…") + " · 취소"
                    is Fetch.Done -> "열기"
                    is Fetch.Failed -> "다시 받기"
                    null -> "받기"
                },
                color = HeaderBlueDeep, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, style = even,
            )
        }
        if (st is Fetch.Failed) Text(st.why, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
    }
    Spacer(Modifier.height(16.dp))
}
