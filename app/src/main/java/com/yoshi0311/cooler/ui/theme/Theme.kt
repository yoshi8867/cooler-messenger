package com.yoshi0311.cooler.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

private val DarkColorScheme = darkColorScheme(
    primary = BlueDark, onPrimary = Color(0xFF06283F), background = BgDark, surface = BgDark,
    onBackground = FgDark, onSurface = FgDark, surfaceVariant = CellDark, onSurfaceVariant = MuteDark, outline = LineDark,
    primaryContainer = TintDark, onPrimaryContainer = BlueDark, secondaryContainer = TintDark, onSecondaryContainer = BlueDark,
    surfaceContainer = CellDark, surfaceContainerLow = CardDark, surfaceContainerHigh = CellDark,
)
private val LightColorScheme = lightColorScheme(
    primary = BlueLight, onPrimary = Color.White, background = BgLight, surface = BgLight,
    onBackground = FgLight, onSurface = FgLight, surfaceVariant = CellLight, onSurfaceVariant = MuteLight, outline = LineLight,
    primaryContainer = TintLight, onPrimaryContainer = Color(0xFF1F6EA8), secondaryContainer = TintLight, onSecondaryContainer = Color(0xFF1F6EA8),
    surfaceContainer = CellLight, surfaceContainerLow = CardLight, surfaceContainerHigh = CellLight,
)

@Composable
fun CoolerTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    // 고른 머리띠 색이 버튼·스위치·커서 색도 된다. 다크에서는 어두운 바탕에서 보이게 조금 밝힌다
    // 아래 띠의 켜진 칸 같은 옅은 바탕(container)과 그 위 글자·아이콘도 고른 색에서 뽑는다
    val a = com.yoshi0311.cooler.ui.accent
    val scheme = if (darkTheme) {
        val p = lerp(a.main, Color.White, 0.35f)
        val tint = lerp(a.main, BgDark, 0.78f)
        DarkColorScheme.copy(primary = p, primaryContainer = tint, onPrimaryContainer = p, secondaryContainer = tint, onSecondaryContainer = p)
    } else {
        val tint = lerp(a.main, BgLight, 0.85f)
        val on = lerp(a.deep, Color.Black, 0.2f)
        LightColorScheme.copy(primary = a.main, primaryContainer = tint, onPrimaryContainer = on, secondaryContainer = tint, onSecondaryContainer = on)
    }
    MaterialTheme(colorScheme = scheme, typography = Typography, content = content)
}
