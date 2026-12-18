package com.dex.speedometer

import java.util.UUID
import kotlin.math.abs

internal const val TRIP_TIMEOUT_MS = 5 * 60_000L
private const val SAMPLE_INTERVAL_MS = 5_000L

internal data class TripSummary(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val distanceKm: Double,
    val elapsedMs: Long,
    val maxSpeedKmh: Float,
    val maxLean: Float?,
    val maxPitch: Float?,
    val maxAccel: Float?,
    val maxDecel: Float?,
) {
    val avgSpeedKmh: Float
        get() = if (elapsedMs > 0) (distanceKm * 3_600_000 / elapsedMs).toFloat() else 0f
}

internal data class TripSample(
    val offsetMs: Long,
    val speedKmh: Float,
    val lean: Float?,
    val pitch: Float?,
    val acceleration: Float?,
    val windStatus: WindStatus,
    val windKmh: Float?,
    val windFrom: Float?,
    val heading: Float?,
    val accuracy: Float?,
)

internal data class TripSnapshot(val summary: TripSummary, val sample: TripSample)

// 分段依据单调时钟，设备校时不会使行程提前结束或出现负时长。
internal class TripRecorder(private val save: (TripSnapshot) -> Unit) {
    private var totals = Trip()
    private var startedAt = 0L
    private var lastMovingAt = 0L
    private var lastSaveAt = 0L
    private var latest: TripSnapshot? = null
    val current: TripSummary? get() = latest?.summary

    fun remainingMs(now: Long): Long = (lastMovingAt + TRIP_TIMEOUT_MS - now).coerceAtLeast(0L)
    fun expired(now: Long): Boolean = latest != null && remainingMs(now) == 0L

    // 两次连续的移动定位才建立行程，避免单个漂移点产生空记录。
    fun record(state: SpeedUiState, previousKmh: Float?, intervalMs: Long, now: Long, wallMs: Long) {
        val speed = state.speedKmh ?: return
        val previous = current
        if (previous == null) {
            if (speed <= 0 || previousKmh == null || previousKmh <= 0 ||
                intervalMs !in 1 until FIX_TIMEOUT_MS) return
            startedAt = now - intervalMs
        }
        totals.record(previousKmh, speed, intervalMs)
        if (speed > 0f) lastMovingAt = now
        // 若再次出发，短停时间纳入统计。若就此结束，不将等待超时的时间写进行程。
        if (speed == 0f && (previousKmh ?: 0f) == 0f) return

        val offset = now - startedAt
        val start = previous?.startMs ?: (wallMs - intervalMs)
        val sample = TripSample(
            offset, speed, state.leanDeg.takeIf { state.tiltAvailable },
            state.pitchDeg.takeIf { state.tiltAvailable }, state.currentG.takeIf { state.gAvailable },
            state.windStatus, state.wind?.speedKmh, state.wind?.fromDeg, state.headingDeg, state.accuracyMeters,
        )
        // 开始时舍弃出发前的传感器峰值，之后保留两次定位之间的峰值。
        val lean = sample.lean?.let { abs(it) }
        val accel = sample.acceleration?.coerceAtLeast(0f)
        val decel = sample.acceleration?.let { (-it).coerceAtLeast(0f) }
        val summary = TripSummary(
            id = previous?.id ?: UUID.randomUUID().toString(),
            startMs = start,
            endMs = start + offset,
            distanceKm = totals.distanceKm,
            elapsedMs = totals.elapsedMs,
            maxSpeedKmh = maxOf(previous?.maxSpeedKmh ?: previousKmh ?: 0f, speed),
            maxLean = if (previous == null) lean else peak(previous.maxLean, lean, state.maxLeanDeg),
            maxPitch = peak(previous?.maxPitch, sample.pitch?.let { abs(it) }),
            maxAccel = if (previous == null) accel else peak(previous.maxAccel, accel, state.maxAccelG),
            maxDecel = if (previous == null) decel else peak(previous.maxDecel, decel, state.maxDecelG),
        )
        val snapshot = TripSnapshot(summary, sample)
        latest = snapshot
        if (previous == null || now - lastSaveAt >= SAMPLE_INTERVAL_MS || speed == 0f) {
            save(snapshot)
            lastSaveAt = now
        }
    }

    fun finish() {
        latest?.let(save)
        latest = null
        totals = Trip()
    }

    private fun peak(old: Float?, value: Float?, between: Float = 0f): Float? =
        if (value == null && between == 0f) old else maxOf(old ?: 0f, value ?: 0f, between)
}
