package com.yoshi0311.cooler.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yoshi0311.cooler.data.net.ConnState

/** 머리띠 색 넷(쿨메신저 PC판의 색 그대로). deep 은 버튼·눌린 탭에 쓰는 한 단계 짙은 색 */
enum class Accent(val label: String, val main: Color, val deep: Color) {
    BLUE("하늘", Color(0xFF56A6DD), Color(0xFF3B8DC8)),
    NAVY("남색", Color(0xFF565D7A), Color(0xFF41475F)),
    PINK("분홍", Color(0xFFEF87D3), Color(0xFFD768B9)),
    VIOLET("보라", Color(0xFF6C55AD), Color(0xFF574293)),
}

/** 지금 고른 색. 바꾸면 화면 전체가 따라 바뀐다 */
var accent by mutableStateOf(Accent.BLUE)
    private set

fun loadAccent(ctx: android.content.Context) {
    accent = Accent.entries.getOrElse(ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).getInt("accent", 0)) { Accent.BLUE }
}

fun saveAccent(ctx: android.content.Context, a: Accent) {
    accent = a
    ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().putInt("accent", a.ordinal).apply()
}

/** 머리띠 색. 다크 테마에서도 그대로 쓴다 (이름은 처음 색이 파랑뿐이던 때의 것) */
val HeaderBlue: Color get() = accent.main
val HeaderBlueDeep: Color get() = accent.deep
val StarYellow = Color(0xFFF2B01E)

/** 전화·문자 앱을 연다(tel: 은 번호만 채워 주고 걸지는 않는다 — 권한이 필요 없다) */
fun android.content.Context.openUri(uri: String) {
    runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(uri))) }
}

const val NEXT_STEP = "다음 단계에서 됩니다"

/** 설정 화면에 쓰는 문장 */
fun ConnState.sentence(): String = when (this) {
    ConnState.Unpaired -> "아직 PC와 연동되지 않았습니다."
    ConnState.Connecting -> "중계 서버에 연결하는 중입니다…"
    ConnState.NoPc -> "중계 서버에는 연결됐지만 PC가 꺼져 있습니다(꿀메신저PC가 돌고 있는지 확인해 주세요)."
    ConnState.Ready -> "PC와 연결되어 있습니다."
    ConnState.Retrying -> "연결이 끊겨 다시 시도하는 중입니다."
}

/** 벡터 아이콘 하나 */
@Composable
fun Ic(id: Int, tint: Color, modifier: Modifier = Modifier, size: Dp = 20.dp, desc: String? = null) {
    Icon(painterResource(id), contentDescription = desc, tint = tint, modifier = modifier.size(size))
}

@Composable
fun StatePill(state: ConnState, modifier: Modifier = Modifier) {
    // 머리띠 오른쪽 끝에 붙는 연결 표시. 녹색 = PC 연결, 빨강 = PC 꺼짐·연동 안 됨, 노랑 = 연결 중
    val (label, dot) = when (state) {
        ConnState.Ready -> "PC 연결됨" to Color(0xFF34C759)
        ConnState.NoPc -> "PC 꺼짐" to Color(0xFFFF3B30)
        ConnState.Unpaired -> "연동 안 됨" to Color(0xFFFF3B30)
        else -> "연결 중" to Color(0xFFFFCC00)
    }
    // 연결 중에는 노란 점이 숨 쉬듯 천천히 흐려졌다 밝아진다
    val connecting = state != ConnState.Ready && state != ConnState.NoPc && state != ConnState.Unpaired
    val breath = androidx.compose.animation.core.rememberInfiniteTransition(label = "breath").animateFloat(
        initialValue = 1f, targetValue = 0.25f, label = "breath",
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            tween(900, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            androidx.compose.animation.core.RepeatMode.Reverse,
        ),
    )
    // 예전 「PC ON」 꼬리표 그대로 — 「ON」 자리에 색 점. 연동 전에는 글자로 알린다
    androidx.compose.foundation.layout.Row(
        modifier.background(HeaderBlueDeep, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
            .semantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state == ConnState.Unpaired) {
            Text(label, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        } else {
            Text("PC", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            androidx.compose.foundation.layout.Spacer(Modifier.size(4.dp))
            Box(
                Modifier.size(7.dp).graphicsLayer { alpha = if (connecting) breath.value else 1f }
                    .background(dot, androidx.compose.foundation.shape.CircleShape),
            )
        }
    }
}

/** 쿨메신저 조직도의 체크 칸. 0 = 빈 칸, 1 = 체크, 2 = 일부만 고름(회색 바탕에 회색 체크) */
@Composable
fun CoolCheck(state: Int, modifier: Modifier = Modifier, size: Dp = 22.dp) {
    androidx.compose.foundation.Canvas(modifier.size(size)) {
        val w = this.size.width
        val r = androidx.compose.ui.geometry.CornerRadius(w * 0.14f)
        drawRoundRect(if (state == 2) Color(0xFFDCDCDC) else Color.White, cornerRadius = r)
        drawRoundRect(Color(0xFFB9B9B9), cornerRadius = r, style = androidx.compose.ui.graphics.drawscope.Stroke(w * 0.07f))
        if (state != 0) {
            val p = androidx.compose.ui.graphics.Path().apply { moveTo(w * 0.24f, w * 0.52f); lineTo(w * 0.43f, w * 0.71f); lineTo(w * 0.78f, w * 0.30f) }
            drawPath(
                p, if (state == 2) Color(0xFF8E8E8E) else Color(0xFF333333),
                style = androidx.compose.ui.graphics.drawscope.Stroke(w * 0.13f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round),
            )
        }
    }
}

/** 묶음이 접혔나(▶) 펴졌나(◢) — 쿨메신저 조직도의 세모 */
@Composable
fun FoldMark(open: Boolean, modifier: Modifier = Modifier, size: Dp = 14.dp) {
    androidx.compose.foundation.Canvas(modifier.size(size)) {
        val w = this.size.width
        val p = androidx.compose.ui.graphics.Path().apply {
            if (open) { moveTo(w * 0.88f, w * 0.18f); lineTo(w * 0.88f, w * 0.88f); lineTo(w * 0.18f, w * 0.88f) }
            else { moveTo(w * 0.28f, w * 0.10f); lineTo(w * 0.82f, w * 0.50f); lineTo(w * 0.28f, w * 0.90f) }
            close()
        }
        drawPath(p, if (open) Color(0xFFA9A9A9) else Color(0xFF7D7D7D))
    }
}

/**
 * 펼치기·접기 꺾쇠(⌄, 펼치면 돌아서 ⌃). 테두리 없는 작은 그림이고, 누르는 자리([touch])는 그림보다 조금 넓다.
 * 누르는 자리를 줄 높이(제목 한 줄)와 비슷하게 두어 줄이 높아지지 않게 한다
 */
@Composable
fun Chevron(open: Boolean, onClick: () -> Unit, color: Color, modifier: Modifier = Modifier, size: Dp = 20.dp, touch: Dp = 24.dp) {
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(200), label = "chevron")
    Box(
        modifier.size(width = touch + 8.dp, height = touch)
            .clickable(onClickLabel = if (open) "접기" else "더 보기", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Ic(com.yoshi0311.cooler.R.drawable.ic_expand_more, color, Modifier.rotate(turn), size = size)    // Material 아이콘 expand_more
    }
}

/** 재실·부재중·로그오프 아이콘(쿨메신저 조직도의 것을 본떴다). 모르면 회색 사람 */
@Composable
fun StatusIcon(st: String, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    val id = when (st) {
        "온라인" -> com.yoshi0311.cooler.R.drawable.ic_st_online
        "부재중" -> com.yoshi0311.cooler.R.drawable.ic_st_away
        "로그오프" -> com.yoshi0311.cooler.R.drawable.ic_st_off
        else -> com.yoshi0311.cooler.R.drawable.ic_st_unknown
    }
    androidx.compose.foundation.Image(painterResource(id), contentDescription = st, modifier = modifier.size(size))
}

/** 머리띠 높이(상태 표시줄 아래) — 모든 화면이 같다 */
val HEADER_H = 44.dp

/** 테마 색 머리띠 한 줄(상태 표시줄 아래까지 칠한다). 모든 화면이 같은 색이다 */
@Composable
fun HeaderBar(color: Color = HeaderBlue, content: @Composable RowScope.() -> Unit) {
    Box(Modifier.fillMaxWidth().background(color).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = HEADER_H).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
fun HeaderTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = modifier)
}

private val SWIPE_GO = 105.dp

/**
 * 옆으로 미는 줄(조직도·메시지함이 같이 쓴다). 오른쪽으로 밀면 왼쪽에서 [start](아이콘·이름)가, 왼쪽으로 밀면 오른쪽에서 [end] 가 따라 나온다.
 * 손을 뗐을 때 SWIPE_GO 넘게 밀려 있으면 [onSwipe] 를 한 번 부른다(넘으면 회색 바탕이 파래진다). 덜 밀고 떼면 아무 일도 없다.
 * null 인 쪽으로는 밀리지 않는다.
 * ponytail: 미는 빠르기(플링)는 안 본다 — 뗀 자리만 본다
 */
@Composable
fun SwipeRow(start: Pair<Int, String>?, end: Pair<Int, String>?, onSwipe: (toLeft: Boolean) -> Unit, content: @Composable () -> Unit) {
    val go by rememberUpdatedState(onSwipe)
    var x by remember { mutableFloatStateOf(0f) }
    val limit = with(LocalDensity.current) { SWIPE_GO.toPx() }
    Box {
        val side = if (x > 0) start else end
        if (x != 0f && side != null) Row(
            Modifier.matchParentSize().background(if (abs(x) >= limit) HeaderBlueDeep else Color(0xFF9AA3AD)).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (x > 0) Arrangement.Start else Arrangement.End,
        ) {
            if (x > 0) Ic(side.first, Color.White, size = 22.dp)
            Text(if (x > 0) "  " + side.second else side.second + "  ", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (x < 0) Ic(side.first, Color.White, size = 22.dp)
        }
        Box(
            Modifier.offset { IntOffset(x.roundToInt(), 0) }.draggable(
                rememberDraggableState { d -> x = (x + d).coerceIn(if (end != null) -Float.MAX_VALUE else 0f, if (start != null) Float.MAX_VALUE else 0f) },
                Orientation.Horizontal, enabled = start != null || end != null,
                onDragStopped = {
                    if (abs(x) >= limit) go(x < 0)
                    animate(x, 0f) { v, _ -> x = v }   // 제자리로
                },
            )
        ) { content() }
    }
}

/**
 * 「제목 · 설명 · 확인 · 취소」 꼴의 확인 창. 창을 닫는 것은 부르는 쪽이 한다(onConfirm 안에서도) — 바깥을 누르거나 취소를 누르면 onDismiss.
 * dismiss 가 null 이면 단추는 확인 하나뿐이다
 */
@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, dismiss: String? = "취소") {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = dismiss?.let { label -> { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(label) } } },
    )
}
