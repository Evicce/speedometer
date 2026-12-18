package com.dex.speedometer

import org.junit.Assert.*
import org.junit.Test

class TripRecorderTest {
    private val saved = mutableListOf<TripSnapshot>()
    private val recorder = TripRecorder { saved.add(it) }
    private val moving = SpeedUiState(
        status = TrackingStatus.ACTIVE, speedKmh = 9f, headingDeg = 0f, wind = WindInfo(11f, 180f),
        leanDeg = -12f, pitchDeg = -4f, tiltAvailable = true, currentG = 0.25f, gAvailable = true,
    )

    private fun fix(ms: Long, speed: Float?, previous: Float? = 9f, interval: Long = 1000L) {
        recorder.record(moving.copy(speedKmh = speed), previous, interval, ms, 100_000 + ms)
    }

    @Test fun stationaryAndSingleSpikesDoNotStart() {
        fix(1000, null)
        fix(2000, 0f)
        fix(3000, 9f, 0f)
        fix(4000, 0f)
        fix(9000, 9f, 9f, 5000)
        recorder.finish()
        assertNull(recorder.current)
        assertTrue(saved.isEmpty())
    }

    @Test fun movingStartsAndSavesRealMetrics() {
        fix(1000, 9f)
        val first = saved.single()
        assertEquals(100_000L, first.summary.startMs)
        assertEquals(1000L, first.summary.elapsedMs)
        assertEquals(0.0025, first.summary.distanceKm, 0.00001)
        assertEquals(9f, first.summary.avgSpeedKmh, 0.001f)
        assertEquals(12f, first.summary.maxLean)
        assertEquals(4f, first.summary.maxPitch)
        assertEquals(0.25f, first.summary.maxAccel)
        assertEquals(-12f, first.sample.lean)
        assertEquals(WindStatus.TAIL, first.sample.windStatus)
        assertEquals(11f, first.sample.windKmh)
    }

    @Test fun peaksAreLimitedToCurrentTripAndMissingReadingsStayUnknown() {
        val s = moving.copy(maxLeanDeg = 50f, maxAccelG = 1.4f)
        recorder.record(s, 9f, 1000, 1000, 101000)
        assertEquals(12f, recorder.current!!.maxLean)
        assertEquals(0.25f, recorder.current!!.maxAccel)
        recorder.record(s.copy(maxLeanDeg = 28f, maxAccelG = 0.45f), 9f, 1000, 2000, 102000)
        assertEquals(28f, recorder.current!!.maxLean)
        assertEquals(0.45f, recorder.current!!.maxAccel)
        recorder.finish()
        recorder.record(s.copy(tiltAvailable = false, gAvailable = false, wind = null), 9f, 1000, 3000, 103000)
        assertNull(recorder.current!!.maxLean)
        assertNull(recorder.current!!.maxAccel)
        assertNull(saved.last().sample.windKmh)
    }

    @Test fun idleTimeoutUsesLastMovementAndExcludesTrailingWait() {
        fix(1000, 9f)
        fix(2000, 0f)
        for (i in 3..300) fix(i * 1000L, 0f, 0f)
        assertFalse(recorder.expired(300999))
        assertTrue(recorder.expired(301000))
        recorder.finish()
        val last = saved.last().summary
        assertEquals(2000L, last.elapsedMs)
        assertEquals(102000L, last.endMs)
        assertEquals(0.00375, last.distanceKm, 0.00001)
    }

    @Test fun shortStopIncludedButSignalGapNeverIntegrated() {
        fix(1000, 9f)
        val id = recorder.current!!.id
        fix(2000, 0f)
        fix(3000, 0f, 0f)
        fix(4000, 9f, 0f)
        fix(240000, 9f, null, 0)
        fix(241000, 9f)
        assertEquals(id, recorder.current!!.id)
        assertEquals(5000L, recorder.current!!.elapsedMs)
        assertEquals(0.0075, recorder.current!!.distanceKm, 0.00001)
        assertFalse(recorder.expired(300000))
        assertTrue(recorder.expired(541000))
    }

    @Test fun checkpointAndManualEndSplitTripsWithoutDuplicateFinish() {
        for (i in 1..7) fix(i * 1000L, 9f)
        assertEquals(listOf(1000L, 6000L), saved.map { it.sample.offsetMs })
        recorder.finish()
        recorder.finish()
        assertEquals(3, saved.size)
        assertEquals(7000L, saved.last().summary.elapsedMs)
        assertNull(recorder.current)
        fix(9000, 6f, 6f)
        assertNotEquals(saved.first().summary.id, recorder.current!!.id)
        assertEquals(6f, recorder.current!!.maxSpeedKmh, 0f)
        assertEquals(1000L, recorder.current!!.elapsedMs)
    }
}
