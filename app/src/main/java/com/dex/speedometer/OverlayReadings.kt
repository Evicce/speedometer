package com.dex.speedometer

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.dex.speedometer.ui.OverlayLeanDial
import com.dex.speedometer.ui.theme.*
import kotlin.math.roundToInt

internal class OverlayReadings(context: Context) : LinearLayout(context) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun label(size: Int, color: Color, bold: Boolean = true) = TextView(context).apply {
        setTextColor(color.toArgb())
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setSingleLine()
        includeFontPadding = false
        gravity = Gravity.CENTER
        // 浮窗的三个读数始终单行，超大系统字号下按列宽缩小。
        setAutoSizeTextTypeUniformWithConfiguration(10, size, 1, TypedValue.COMPLEX_UNIT_DIP)
    }

    private val speed = label(40, Primary)
    private val unit = label(14, Lime)
    private val dial = OverlayLeanDial(context)
    private val lean = label(23, Primary)
    private val wind = label(20, Secondary)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(8), dp(4), dp(8))
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(Background.copy(alpha = .96f).toArgb())
            setStroke(dp(1), Rule.toArgb())
        }
        elevation = dp(6).toFloat()
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(speed, dp(86), dp(46))
            addView(unit, dp(86), dp(19))
        })
        divider()
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(dial, dp(43), dp(29))
            addView(lean, dp(59), dp(30))
        })
        divider()
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(label(14, Secondary, false).apply { text = "风况" }, dp(68), dp(29))
            addView(wind, dp(68), dp(30))
        })
    }

    private fun divider() {
        addView(View(context).apply { setBackgroundColor(Rule.toArgb()) }, dp(1), dp(50))
    }

    override fun performClick(): Boolean = super.performClick()

    fun bind(state: SpeedUiState) {
        speed.show(state.speedText)
        unit.show(when (state.status) {
            TrackingStatus.ACTIVE -> state.unit.label
            TrackingStatus.SEARCHING -> "搜星中"
            TrackingStatus.GPS_OFF -> "定位关闭"
            TrackingStatus.NO_PERMISSION -> "未授权"
        })
        dial.degrees = state.displayLean
        lean.show(state.leanText)
        val leanTint = state.leanColor.toArgb()
        if (lean.currentTextColor != leanTint) lean.setTextColor(leanTint)
        wind.show(state.windStatus.label)
        val tint = state.windStatus.tint.toArgb()
        if (wind.currentTextColor != tint) wind.setTextColor(tint)
    }

    private fun TextView.show(value: String) {
        if (text.toString() != value) text = value
    }
}
