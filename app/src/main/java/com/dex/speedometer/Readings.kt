package com.dex.speedometer

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class TrackingStatus { NO_PERMISSION, GPS_OFF, SEARCHING, ACTIVE }

enum class SpeedUnit(
    val label: String,
    val distanceLabel: String,
    val factor: Float,
    val scaleMax: Float,
) {
    KMH("km/h", "km", 1f, 200f),
    MPH("mph", "mi", 0.621371f, 120f),
}

data class WindInfo(
    val speedKmh: Float,
    val fromDeg: Float,
)

data class SpeedUiState(
    val status: TrackingStatus = TrackingStatus.NO_PERMISSION,
    val approximateOnly: Boolean = false,
    val unit: SpeedUnit = SpeedUnit.KMH,
    val speedKmh: Float? = null,
    val maxSpeedKmh: Float = 0f,
    val avgSpeedKmh: Float = 0f,
    val distanceKm: Double = 0.0,
    val elapsedMs: Long = 0L,
    val accuracyMeters: Float? = null,
    val satellitesUsed: Int = 0,
    val satellitesInView: Int = 0,
    val headingDeg: Float? = null,
    val wind: WindInfo? = null,
    val windLoading: Boolean = false,
    val overlayActive: Boolean = false,
    val recordingId: String? = null,
    val leanDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val maxLeanDeg: Float = 0f,
    val tiltAvailable: Boolean = false,
    val canCalibrate: Boolean = false,
    val currentG: Float = 0f,
    val maxAccelG: Float = 0f,
    val maxDecelG: Float = 0f,
    val gAvailable: Boolean = false,
)

internal const val MIN_HEADING_KMH = 1.5f * 3.6f
internal const val FIX_TIMEOUT_MS = 3000L

internal fun normalize360(deg: Float): Float = ((deg % 360f) + 360f) % 360f

internal enum class WindStatus(val label: String) {
    NO_FIX("待定位"), LOADING("获取中"), UNAVAILABLE("不可用"), STOPPED("待行驶"), NO_HEADING("待航向"),
    CALM("无风"), HEAD("逆风"), TAIL("顺风"), RIGHT("右横风"), LEFT("左横风"),
}

// 气象接口给出风的来向。正角表示来自行进方向的右侧。
internal val SpeedUiState.relativeWind: Float?
    get() {
        if (status != TrackingStatus.ACTIVE || wind == null || wind.speedKmh <= 0f ||
            speedKmh == null || speedKmh <= MIN_HEADING_KMH) return null
        val angle = normalize360(wind.fromDeg - (headingDeg ?: return null))
        return if (angle > 180f) angle - 360f else angle
    }

internal val SpeedUiState.windStatus: WindStatus
    get() {
        if (status != TrackingStatus.ACTIVE) return WindStatus.NO_FIX
        if (wind == null) return if (windLoading) WindStatus.LOADING else WindStatus.UNAVAILABLE
        if (wind.speedKmh == 0f) return WindStatus.CALM
        if (speedKmh != null && speedKmh <= MIN_HEADING_KMH) return WindStatus.STOPPED
        val relative = relativeWind ?: return WindStatus.NO_HEADING
        return when {
            abs(relative) <= 45f -> WindStatus.HEAD
            abs(relative) >= 135f -> WindStatus.TAIL
            relative > 0f -> WindStatus.RIGHT
            else -> WindStatus.LEFT
        }
    }

internal val SpeedUiState.displaySpeed: Float?
    get() = speedKmh?.takeIf { status == TrackingStatus.ACTIVE }?.times(unit.factor)

internal val SpeedUiState.speedText: String
    get() = displaySpeed?.roundToInt()?.toString() ?: "—"

internal val SpeedUiState.displayLean: Float?
    get() = leanDeg.takeIf { tiltAvailable }

internal val SpeedUiState.leanText: String
    get() = formatLean(displayLean)

internal fun formatLean(degrees: Float?): String =
    degrees?.let { "${abs(it).roundToInt()}°" } ?: "—"

internal data class Tilt(val lean: Float, val pitch: Float)

internal fun calculateTilt(x: Float, y: Float, z: Float): Tilt? {
    val vertical = sqrt(x * x + y * y)
    // 手机平放时重力在屏幕上的投影接近零，无法可靠判断左右。
    if (vertical < 0.5f || y < 0f || sqrt(vertical * vertical + z * z) !in 4f..16f) return null
    val lean = Math.toDegrees(atan2(-x, y).toDouble()).toFloat()
    val pitch = Math.toDegrees(atan2(z, vertical).toDouble()).toFloat()
    return Tilt(if (abs(lean) < 1f) 0f else lean, pitch)
}

internal fun speedKmh(speedMps: Float?, displacementM: Float?, intervalMs: Long): Float? {
    val speed = speedMps?.takeIf { it.isFinite() && it >= 0f }
        ?: if (displacementM != null && intervalMs in 201 until FIX_TIMEOUT_MS) {
            displacementM * 1000f / intervalMs
        } else return null
    return (speed * 3.6f).let { if (it < 1f) 0f else it }
}

// 速度、里程和计时使用同一组有效定位间隔，断点不补算。
internal class Trip {
    var elapsedMs = 0L
        private set
    var distanceKm = 0.0
        private set
    val avgSpeedKmh: Float
        get() = if (elapsedMs > 0) (distanceKm * 3_600_000 / elapsedMs).toFloat() else 0f

    fun record(previousKmh: Float?, currentKmh: Float?, intervalMs: Long) {
        if (currentKmh == null || intervalMs !in 1 until FIX_TIMEOUT_MS) return
        val mean = ((previousKmh ?: currentKmh) + currentKmh) / 2.0
        distanceKm += mean * intervalMs / 3_600_000
        elapsedMs += intervalMs
    }
}
