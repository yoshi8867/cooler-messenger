package com.yoshi0311.cooler.ui

import androidx.compose.foundation.background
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
