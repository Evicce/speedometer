package com.dex.speedometer.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.dex.speedometer.SpeedUiState
import com.dex.speedometer.WindStatus
import kotlin.math.abs

internal val Background = Color(0xFF090D10)
internal val Panel = Color(0xFF151C21)
internal val Rule = Color(0xFF303B41)
internal val Primary = Color(0xFFF5F8F9)
internal val Secondary = Color(0xFFA6B6BF)
internal val Lime = Color(0xFFCAFA58)
internal val Aqua = Color(0xFF71DCF7)
internal val Amber = Color(0xFFFFBB65)
internal val Coral = Color(0xFFFF896F)

internal val SpeedUiState.leanColor: Color
    get() = when {
        !tiltAvailable -> Secondary
        abs(leanDeg) >= 35f -> Coral
        abs(leanDeg) >= 20f -> Amber
        else -> Primary
    }

internal val WindStatus.tint: Color
    get() = when (this) {
        WindStatus.TAIL -> Lime
        WindStatus.HEAD -> Coral
        WindStatus.LEFT, WindStatus.RIGHT -> Aqua
        WindStatus.CALM -> Primary
        else -> Secondary
    }

private val SpeedColorScheme = darkColorScheme(
    primary = Lime,
    onPrimary = Background,
    background = Background,
    surface = Panel,
    onSurface = Primary,
    onBackground = Primary,
    onSurfaceVariant = Secondary,
)

@Composable
fun SpeedTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = SpeedColorScheme, content = content)
}
