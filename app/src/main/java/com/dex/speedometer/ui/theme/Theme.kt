package com.dex.speedometer.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BgTop = Color(0xFF0E1620)
val BgBottom = Color(0xFF04070B)
val AccentCyan = Color(0xFF1CE3FF)
val AccentHot = Color(0xFFFF5A3C)
val WarnAmber = Color(0xFFFFB224)
val GoodGreen = Color(0xFF3DDC97)
val TextPrimary = Color(0xFFF2F7FC)
val TextDim = Color(0xFF7D8FA3)
val TextFaint = Color(0xFF52657B)
val CardBg = Color(0xFF111B26)
val CardBorder = Color(0xFF1D2B3A)
val TrackColor = Color(0xFF1A2635)
val OnAccent = Color(0xFF00222B)

private val SpeedColorScheme = darkColorScheme(
    primary = AccentCyan,
    onPrimary = OnAccent,
    background = BgBottom,
    surface = CardBg,
    onSurface = TextPrimary,
    onBackground = TextPrimary,
)

@Composable
fun SpeedTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = SpeedColorScheme, content = content)
}
