package com.dex.speedometer.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dex.speedometer.SpeedUnit
import com.dex.speedometer.ui.theme.*
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val START = 150f
private const val SWEEP = 240f
private val Ice = Color(0xFF50E5FF)
private val Fire = Color(0xFFFF5341)

internal fun dialFraction(speed: Float, unit: SpeedUnit) = (speed / unit.scaleMax).coerceIn(0f, 1f)

private fun lightColor(f: Float) = when {
    f < .42f -> lerp(Ice, Lime, f / .42f)
    f < .68f -> lerp(Lime, Amber, (f - .42f) / .26f)
    else -> lerp(Amber, Fire, ((f - .68f) / .32f).coerceAtMost(1f))
}

private fun direction(angle: Float): Offset {
    val radians = Math.toRadians(angle.toDouble())
    return Offset(cos(radians).toFloat(), sin(radians).toFloat())
}

@Composable
internal fun SpeedGauge(speed: Float?, unit: SpeedUnit) = key(unit, speed != null) {
    val value = speed?.roundToInt()?.toString() ?: "—"
    val target = dialFraction(speed ?: 0f, unit)
    val progress = animateFloatAsState(target, tween(320), label = "时速指针")
    val boost = remember { Animatable(0f) }
    // 只在提速时短暂增强针尖和光带，静止或匀速时不持续刷新。
    LaunchedEffect(target) {
        val gain = target - progress.value
        if (gain > .002f) {
            boost.animateTo((.35f + gain * 6f).coerceAtMost(1f), tween(140))
        }
        if (boost.value > 0f) boost.animateTo(0f, tween(480))
    }

    BoxWithConstraints(
        Modifier.widthIn(max = 410.dp).fillMaxWidth().aspectRatio(1f / .815f)
            .clearAndSetSemantics { contentDescription = if (speed == null) "等待测速" else "时速 $value ${unit.label}" },
        contentAlignment = Alignment.Center,
    ) {
        val width = maxWidth
        val density = LocalDensity.current
        Spacer(Modifier.fillMaxSize().drawWithCache {
            val w = size.width
            val hub = Offset(w * .5f, w * .495f)
            val divisions = if (unit == SpeedUnit.KMH) 10 else 12
            val steps = divisions * 10
            val vectors = List(steps + 1) { direction(START + SWEEP * it / steps) }
            val labels = List(divisions + 1) { (unit.scaleMax * it / divisions).roundToInt().toString() }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                textSize = w * .049f
                textAlign = Paint.Align.CENTER
            }
            val baseline = -(paint.ascent() + paint.descent()) / 2f
            val metal = Brush.linearGradient(
                listOf(Color(0xFFE3EDF3), Color(0xFF3F4B54), Color(0xFF131C24), Color(0xFF92A4AE)),
                hub - Offset(w * .04f, w * .04f), hub + Offset(w * .04f, w * .04f),
            )
            val face = Brush.radialGradient(
                0f to Color(0xFF172128), .56f to Background, .89f to Color(0xFF121C22), 1f to Background,
                center = hub, radius = w * .494f,
            )
            val needle = Path().apply {
                moveTo(0f, -w * .355f)
                lineTo(w * .014f, 0f)
                lineTo(w * .011f, w * .057f)
                lineTo(-w * .011f, w * .057f)
                lineTo(-w * .014f, 0f)
                close()
            }
            onDrawBehind {
                val f = progress.value
                val light = lightColor(f)
                val gain = boost.value
                val sweep = SWEEP * f
                val angle = START + sweep
                val tip = direction(angle)
                drawCircle(face, w * .494f, hub)
                ring(hub, w * .485f, Color(0xFF40505A), SWEEP, w * .003f)
                ring(hub, w * .463f, Color(0xFF253039), SWEEP, w * .013f)
                ring(hub, w * .288f, Color(0xFF29343B), SWEEP, w * .002f)
                if (f > 0f) {
                    val intensity = .38f + .35f * sqrt(f) + .27f * gain
                    // 多层同心光带与径向渐变适配低版本 Android，不需要模糊滤镜。
                    for (i in 1..9) {
                        ring(hub, w * .463f, light.copy(alpha = intensity * (.15f - .014f * i)),
                            sweep, w * (.012f + i * .01f))
                    }
                    ring(hub, w * .463f, light, sweep, w * .012f)
                    ring(hub, w * .463f, Color.White.copy(alpha = .52f), sweep, w * .003f)
                    val flare = hub + tip * (w * .463f)
                    val radius = w * (.103f + .045f * gain)
                    drawCircle(Brush.radialGradient(
                        0f to Color.White, .12f to light.copy(alpha = .8f),
                        .45f to light.copy(alpha = .24f), 1f to light.copy(alpha = 0f),
                        center = flare, radius = radius,
                    ), radius, flare)
                    drawCircle(Color.White, w * .009f, flare)
                    ring(hub, w * .288f, light.copy(alpha = .55f), sweep, w * .004f)
                }
                vectors.forEachIndexed { i, vector ->
                    val major = i % 10 == 0
                    val half = i % 5 == 0
                    val lit = speed != null && i <= f * steps
                    val redline = i >= steps * .85f
                    val ink = when {
                        lit -> light
                        redline -> Coral
                        major -> Primary
                        else -> Secondary
                    }
                    val length = when {
                        major -> .055f
                        half -> .036f
                        else -> .017f
                    }
                    drawLine(ink, hub + vector * (w * .361f), hub + vector * (w * (.361f - length)),
                        w * if (major) .009f else if (half) .005f else .003f)
                    if (major) {
                        val label = hub + vector * (w * .409f)
                        paint.color = (if (lit) Primary else ink).toArgb()
                        drawContext.canvas.nativeCanvas.drawText(labels[i / 10], label.x, label.y + baseline, paint)
                    }
                }
                if (speed != null) {
                    rotate(angle + 90f, hub) {
                        val end = hub - Offset(0f, w * .343f)
                        for (i in 1..6) {
                            drawLine(Fire.copy(alpha = .07f + .05f * gain), hub, end, w * i * .009f, StrokeCap.Round)
                        }
                        translate(hub.x, hub.y) { drawPath(needle, Color(0xFFFF4228)) }
                        drawLine(Color(0xFFFFE1B5), hub - Offset(w * .005f, 0f), end, w * .0035f)
                    }
                }
                drawCircle(Color.Black, w * .059f, hub + Offset(0f, w * .006f))
                drawCircle(metal, w * .053f, hub)
                drawCircle(Color(0xFF12181D), w * .043f, hub)
                drawCircle(metal, w * .032f, hub)
                drawCircle(Color(0xFF0B1014), w * .024f, hub)
            }
        })
        Text(
            value,
            modifier = Modifier.offset(y = width * .25f),
            color = if (speed == null) Secondary else Primary,
            style = TextStyle(
                fontWeight = FontWeight.Black,
                fontSize = with(density) { (width * if (value.length > 3) .17f else .222f).toSp() },
                letterSpacing = with(density) { (-width * .006f).toSp() },
                fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
        )
        Text(unit.label, color = if (speed == null) Secondary else lightColor(target),
            fontWeight = FontWeight.Bold, fontSize = with(density) { (width * .053f).toSp() },
            modifier = Modifier.offset(y = width * .367f))
    }
}

private fun DrawScope.ring(hub: Offset, radius: Float, color: Color, degrees: Float, thickness: Float) {
    drawArc(color, START, degrees, false, hub - Offset(radius, radius), Size(radius * 2, radius * 2),
        style = Stroke(thickness, cap = StrokeCap.Round))
}
