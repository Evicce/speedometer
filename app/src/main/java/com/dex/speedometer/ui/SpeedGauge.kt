package com.dex.speedometer.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dex.speedometer.SpeedUnit
import com.dex.speedometer.TrackingStatus
import com.dex.speedometer.ui.theme.AccentCyan
import com.dex.speedometer.ui.theme.AccentHot
import com.dex.speedometer.ui.theme.TextDim
import com.dex.speedometer.ui.theme.TextFaint
import com.dex.speedometer.ui.theme.TextPrimary
import com.dex.speedometer.ui.theme.TrackColor
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val START_ANGLE = 150f
private const val SWEEP_TOTAL = 240f
private val TickMajor = Color(0xFF3E5670)
private val TickMinor = Color(0xFF263748)

private data class GaugeTick(val fraction: Float, val isMajor: Boolean, val label: String?)

@Composable
fun SpeedGauge(
    speedValue: Float,
    unit: SpeedUnit,
    status: TrackingStatus,
    modifier: Modifier = Modifier,
) {
    val scaleMax = unit.scaleMax
    val fraction = (speedValue / scaleMax).coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = fraction,
        animationSpec = tween(durationMillis = 240, easing = LinearEasing),
        label = "gaugeArc",
    )
    val arcColor = lerp(AccentCyan, AccentHot, ((animatedFraction - 0.72f) / 0.28f).coerceIn(0f, 1f))

    val ticks = remember(scaleMax, unit.majorStep, unit.minorPerMajor) {
        val totalSteps = (scaleMax / unit.majorStep).roundToInt() * unit.minorPerMajor
        val tickStep = unit.majorStep / unit.minorPerMajor
        List(totalSteps + 1) { i ->
            val value = i * tickStep
            val major = i % unit.minorPerMajor == 0
            GaugeTick(
                fraction = value / scaleMax,
                isMajor = major,
                label = if (major) value.toString() else null,
            )
        }
    }

    val textMeasurer = rememberTextMeasurer()
    val labelStyle = remember {
        TextStyle(
            color = TextDim,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = "tnum",
        )
    }
    val labelLayouts = remember(ticks) {
        ticks.filter { it.label != null }.map { tick ->
            tick.fraction to textMeasurer.measure(AnnotatedString(tick.label!!), labelStyle)
        }
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 16.dp.toPx()
            val cx = size.width / 2f
            val cy = size.height / 2f
            val arcRadius = size.minDimension / 2f - stroke / 2f - 2.dp.toPx()
            val arcTopLeft = Offset(cx - arcRadius, cy - arcRadius)
            val arcSize = Size(arcRadius * 2f, arcRadius * 2f)

            drawArc(
                color = TrackColor,
                startAngle = START_ANGLE,
                sweepAngle = SWEEP_TOTAL,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            if (animatedFraction > 0.002f) {
                drawArc(
                    color = arcColor,
                    startAngle = START_ANGLE,
                    sweepAngle = SWEEP_TOTAL * animatedFraction,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }

            val tickOuter = arcRadius - stroke / 2f - 7.dp.toPx()
            val majorLen = 11.dp.toPx()
            val minorLen = 5.dp.toPx()
            val majorWidth = 2.dp.toPx()
            val minorWidth = 1.2.dp.toPx()

            ticks.forEach { tick ->
                val angle = Math.toRadians((START_ANGLE + SWEEP_TOTAL * tick.fraction).toDouble())
                val cosA = cos(angle).toFloat()
                val sinA = sin(angle).toFloat()
                val inner = tickOuter - if (tick.isMajor) majorLen else minorLen
                drawLine(
                    color = if (tick.isMajor) TickMajor else TickMinor,
                    start = Offset(cx + tickOuter * cosA, cy + tickOuter * sinA),
                    end = Offset(cx + inner * cosA, cy + inner * sinA),
                    strokeWidth = if (tick.isMajor) majorWidth else minorWidth,
                    cap = StrokeCap.Round,
                )
            }

            val labelRadius = tickOuter - majorLen - 15.dp.toPx()
            labelLayouts.forEach { (tickFraction, layout) ->
                val angle =
                    Math.toRadians((START_ANGLE + SWEEP_TOTAL * tickFraction).toDouble())
                val lx = cx + labelRadius * cos(angle).toFloat()
                val ly = cy + labelRadius * sin(angle).toFloat()
                drawText(
                    textLayoutResult = layout,
                    topLeft = Offset(lx - layout.size.width / 2f, ly - layout.size.height / 2f),
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = speedValue.roundToInt().toString(),
                style = TextStyle(
                    color = TextPrimary,
                    fontSize = 92.sp,
                    fontWeight = FontWeight.Black,
                    fontFeatureSettings = "tnum",
                    letterSpacing = (-2).sp,
                    lineHeight = 92.sp,
                ),
                maxLines = 1,
            )
            Text(
                text = unit.label,
                color = TextDim,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.sp,
            )
            Spacer(Modifier.height(4.dp))
            Box(Modifier.height(16.dp), contentAlignment = Alignment.Center) {
                if (status == TrackingStatus.SEARCHING) {
                    Text(text = "等待卫星信号…", color = TextFaint, fontSize = 11.sp)
                }
            }
        }
    }
}
