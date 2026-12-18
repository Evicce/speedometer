package com.dex.speedometer.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.dex.speedometer.formatLean
import com.dex.speedometer.ui.theme.Amber
import com.dex.speedometer.ui.theme.Aqua
import com.dex.speedometer.ui.theme.Coral
import com.dex.speedometer.ui.theme.Primary
import com.dex.speedometer.ui.theme.Secondary
import kotlin.math.abs

// 主界面、历史采样和系统浮窗共用一套表盘。正数向右，负数向左。
private class LeanDialPainter {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    fun draw(canvas: Canvas, width: Float, height: Float, degrees: Float?) {
        val radius = minOf(width * .46f, height * .78f)
        canvas.save()
        canvas.translate(width / 2, height / 2 + radius * .42f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = radius * .065f
        paint.color = Secondary.copy(alpha = .45f).toArgb()
        canvas.drawArc(-radius, -radius, radius, radius, 180f, 180f, false, paint)
        for (step in -3..3) {
            canvas.save()
            canvas.rotate(step * 30f)
            paint.color = if (step == 0) Primary.toArgb() else Secondary.toArgb()
            paint.strokeWidth = radius * if (step == 0) .095f else .07f
            canvas.drawLine(0f, -radius, 0f, -radius * if (step == 0) .76f else .86f, paint)
            canvas.restore()
        }
        if (degrees != null) {
            paint.color = when {
                abs(degrees) >= 35 -> Coral
                abs(degrees) >= 20 -> Amber
                else -> Aqua
            }.toArgb()
            paint.strokeWidth = radius * .105f
            canvas.drawArc(-radius, -radius, radius, radius, 270f, degrees, false, paint)
            canvas.rotate(degrees)
            paint.strokeWidth = radius * .125f
            canvas.drawLine(0f, 0f, 0f, -radius * .93f, paint)
            paint.style = Paint.Style.FILL
            canvas.drawCircle(0f, 0f, radius * .18f, paint)
        }
        canvas.restore()
    }
}

private fun direction(angle: Float?): String = when {
    angle == null -> "倾角不可用"
    angle == 0f -> "倾角零度"
    else -> "倾角向${if (angle < 0f) "左" else "右"}${formatLean(angle)}"
}

@Composable
internal fun LeanDial(degrees: Float?, modifier: Modifier) {
    val painter = remember { LeanDialPainter() }
    Canvas(modifier.semantics { contentDescription = direction(degrees) }) {
        drawIntoCanvas { painter.draw(it.nativeCanvas, size.width, size.height, degrees) }
    }
}

internal class OverlayLeanDial(context: Context) : View(context) {
    private val painter = LeanDialPainter()
    var degrees: Float? = null
        set(value) {
            if (field == value) return
            field = value
            contentDescription = direction(value)
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        painter.draw(canvas, width.toFloat(), height.toFloat(), degrees)
    }
}
