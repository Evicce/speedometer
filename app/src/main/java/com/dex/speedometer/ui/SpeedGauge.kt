package com.dex.speedometer.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dex.speedometer.SpeedUnit
import com.dex.speedometer.ui.theme.Lime
import com.dex.speedometer.ui.theme.Primary
import com.dex.speedometer.ui.theme.Secondary
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun SpeedGauge(value: String, unit: SpeedUnit) {
    val speed = value.toIntOrNull()
    val progress = animateFloatAsState(
        ((speed ?: 0) / unit.scaleMax).coerceIn(0f, 1f),
        animationSpec = tween(if (speed == null) 0 else 200),
        label = "speed",
    )
    // 仪表内的数字和刻度按可用宽度等比缩放，避免大字体覆盖刻度。
    BoxWithConstraints(
        Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(1f / 0.70f)
            .clearAndSetSemantics { contentDescription = if (speed == null) "等待测速" else "时速 $value ${unit.label}" },
        contentAlignment = Alignment.Center,
    ) {
        val width = maxWidth
        val density = LocalDensity.current
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val origin = Offset(w / 2, w * 0.505f)
            val steps = 60
            for (i in 0..steps) {
                val angle = Math.toRadians(168.0 + 204.0 * i / steps)
                val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
                val lit = speed != null && i <= progress.value * steps
                val major = i % 5 == 0
                drawLine(
                    color = when {
                        lit -> Lime
                        major -> Color(0xFF63747E)
                        else -> Color(0xFF354149)
                    },
                    start = origin + direction * (w * 0.49f),
                    end = origin + direction * (w * if (major) 0.425f else 0.45f),
                    strokeWidth = w * if (major) 0.012f else 0.008f,
                    cap = StrokeCap.Round,
                )
            }
        }
        Text(
            value,
            modifier = Modifier.offset(y = -width * 0.012f),
            color = if (speed != null) Primary else Secondary,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Black,
                fontSize = with(density) { (width * if (value.length > 3) 0.27f else 0.36f).toSp() },
                letterSpacing = with(density) { (-width * 0.012f).toSp() },
                fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
        )
        Text(
            unit.label, color = if (speed != null) Lime else Secondary,
            fontWeight = FontWeight.Bold,
            fontSize = with(density) { (width * 0.064f).toSp() },
            modifier = Modifier.offset(y = width * 0.205f),
        )
        for (left in listOf(true, false)) {
            Text(
                if (left) "0" else unit.scaleMax.toInt().toString(),
                color = Secondary, fontWeight = FontWeight.Medium,
                fontSize = with(density) { (width * 0.04f).toSp() },
                modifier = Modifier.offset(x = width * if (left) -0.435f else 0.435f, y = width * 0.31f),
            )
        }
    }
}
