package com.yoshi0311.cooler.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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

/** 쿨메신저 머리띠 파랑. 다크 테마에서도 그대로 쓴다 */
val HeaderBlue = Color(0xFF4A9FDC)
val HeaderBlueDeep = Color(0xFF2E86C9)
val StarYellow = Color(0xFFF2B01E)

/** 전화·문자 앱을 연다(tel: 은 번호만 채워 주고 걸지는 않는다 — 권한이 필요 없다) */
fun android.content.Context.openUri(uri: String) {
    runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(uri))) }
}

const val NEXT_STEP = "다음 단계에서 됩니다"

/** 머리띠에 붙이는 짧은 연결 상태 */
fun ConnState.shortLabel(): String = when (this) {
    ConnState.Unpaired -> "○ 짝짓기 안 됨"
    ConnState.Connecting -> "연결 중…"
    ConnState.NoPc -> "○ PC 꺼짐"
    ConnState.Ready -> "● PC 연결됨"
    ConnState.Retrying -> "○ 끊김 · 다시 연결 중…"
}

/** 설정 화면에 쓰는 문장 */
fun ConnState.sentence(): String = when (this) {
    ConnState.Unpaired -> "아직 PC와 짝지어지지 않았습니다."
    ConnState.Connecting -> "중계 서버에 연결하는 중입니다…"
    ConnState.NoPc -> "중계 서버에는 연결됐지만 PC가 꺼져 있습니다(쿨패스가 돌고 있는지 확인해 주세요)."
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
    Text(
        state.shortLabel(), color = Color.White, fontSize = 12.sp,
        modifier = modifier.background(HeaderBlueDeep, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** 파란 머리띠 한 줄(상태 표시줄 아래까지 파랗게) */
@Composable
fun HeaderBar(content: @Composable RowScope.() -> Unit) {
    Box(Modifier.fillMaxWidth().background(HeaderBlue).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp),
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
