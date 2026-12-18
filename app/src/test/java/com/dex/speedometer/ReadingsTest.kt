package com.dex.speedometer

import com.dex.speedometer.ui.dialFraction
import com.dex.speedometer.ui.swipeCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadingsTest {
    private val moving = SpeedUiState(
        status = TrackingStatus.ACTIVE, speedKmh = 36f,
        headingDeg = 0f, wind = WindInfo(12f, 180f),
    )

    @Test fun windUsesDirectionFromAndWrapsNorth() {
        fun status(from: Float, heading: Float = 0f) =
            moving.copy(wind = WindInfo(10f, from), headingDeg = heading).windStatus
        assertEquals(WindStatus.HEAD, status(5f, 350f))
        assertEquals(WindStatus.HEAD, status(45f))
        assertEquals(WindStatus.RIGHT, status(90f))
        assertEquals(WindStatus.LEFT, status(270f))
        assertEquals(WindStatus.TAIL, status(135f))
        assertEquals(WindStatus.TAIL, status(225f))
        assertEquals(WindStatus.TAIL, status(0f, 180f))
    }

    @Test fun noFalseTailwind() {
        assertEquals(WindStatus.NO_HEADING, moving.copy(headingDeg = null).windStatus)
        assertEquals(WindStatus.CALM, moving.copy(wind = WindInfo(0f, 180f)).windStatus)
        assertEquals(WindStatus.LOADING, moving.copy(wind = null, windLoading = true).windStatus)
        assertEquals(WindStatus.UNAVAILABLE, moving.copy(wind = null).windStatus)
        for (status in TrackingStatus.entries - TrackingStatus.ACTIVE) {
            val state = moving.copy(status = status)
            assertEquals(WindStatus.NO_FIX, state.windStatus)
            assertNull(state.relativeWind)
            assertEquals("—", state.speedText)
        }
    }

    @Test fun stoppedOrSlowCannotUseLastHeading() {
        assertEquals(WindStatus.STOPPED, moving.copy(speedKmh = 0f).windStatus)
        assertEquals(WindStatus.STOPPED, moving.copy(speedKmh = MIN_HEADING_KMH).windStatus)
        assertNull(moving.copy(speedKmh = 0f).relativeWind)
        assertEquals(WindStatus.NO_HEADING, moving.copy(speedKmh = null).windStatus)
        assertEquals(WindStatus.TAIL, moving.copy(speedKmh = 6f).windStatus)
    }

    @Test fun speedDistinguishesStationaryFromMissing() {
        assertEquals("36", moving.speedText)
        assertEquals("22", moving.copy(unit = SpeedUnit.MPH).speedText)
        assertEquals("0", moving.copy(speedKmh = 0f).speedText)
        assertEquals("—", moving.copy(speedKmh = null).speedText)
        assertEquals(36f, speedKmh(10f, null, 0))
        assertEquals(36f, speedKmh(null, 5f, 500))
        assertEquals(0f, speedKmh(0.2f, null, 0))
        assertNull(speedKmh(null, null, 0))
        assertNull(speedKmh(null, 500f, FIX_TIMEOUT_MS))
        assertNull(speedKmh(Float.NaN, 10f, 100))
    }

    @Test fun tripSkipsGapsAndIntegratesStopping() {
        val trip = Trip()
        trip.record(null, 36f, 0)
        trip.record(36f, 36f, 1000)
        trip.record(36f, 0f, 1000)
        trip.record(0f, 36f, 5000)
        assertEquals(2000L, trip.elapsedMs)
        assertEquals(0.015, trip.distanceKm, 0.000001)
        assertEquals(27f, trip.avgSpeedKmh, 0.001f)
    }

    @Test fun leanUsesCalibratedAxes() {
        assertEquals("—", moving.leanText)
        fun label(x: Float, y: Float) = moving.copy(
            tiltAvailable = true, leanDeg = calculateTilt(x, y, 0f)!!.lean,
        ).leanText
        assertEquals("0°", label(0.1f, 9.8f))
        assertEquals("30°", label(-5f, 8.66f))
        assertEquals("30°", label(5f, 8.66f))
        assertEquals(30f, calculateTilt(-5f, 8.66f, 0f)!!.lean, 0.1f)
        assertEquals(-30f, calculateTilt(5f, 8.66f, 0f)!!.lean, 0.1f)
        assertNull(moving.displayLean)
        assertNull(calculateTilt(0f, 0f, 9.8f))
        assertNull(calculateTilt(0f, -9.8f, 0f))
    }

    @Test fun dialUsesTheDisplayedUnitWithoutClippingDigitalSpeed() {
        assertEquals(0f, dialFraction(0f, SpeedUnit.KMH), 0f)
        assertEquals(.5f, dialFraction(100f, SpeedUnit.KMH), 0f)
        assertEquals(.5f, dialFraction(60f, SpeedUnit.MPH), 0f)
        val fast = moving.copy(speedKmh = 211f)
        assertEquals(1f, dialFraction(fast.displaySpeed!!, fast.unit), 0f)
        assertEquals("211", fast.speedText)
        assertNull(fast.copy(status = TrackingStatus.SEARCHING).displaySpeed)
    }

    @Test fun musicSwipeRequiresDeliberateHorizontalMovement() {
        assertEquals(MusicCommand.NEXT, swipeCommand(-56f, 8f, 56f))
        assertEquals(MusicCommand.PREVIOUS, swipeCommand(72f, -18f, 56f))
        assertNull(swipeCommand(-55f, 0f, 56f))
        assertNull(swipeCommand(70f, 64f, 56f))
        assertNull(swipeCommand(-90f, -144f, 56f))
    }

    @Test fun heartActionLabelsAreUnambiguous() {
        assertEquals(false, heartState(" 喜欢 "))
        assertEquals(true, heartState("取消红心"))
        assertEquals(true, heartState("Unlike"))
        assertEquals(false, heartState("Like"))
        assertNull(heartState("不喜欢"))
        assertNull(heartState("收藏到歌单"))
        assertNull(heartState("下载"))
    }

    @Test fun staleHeartStaysHiddenUntilPlaybackUpdates() {
        val sync = CustomHeartSync()
        val first = MusicState(title = "夜行", mediaId = "1")
        val next = first.copy(mediaId = "2")
        assertEquals(true, sync.isCurrent(true, 100L, 1L, true))
        assertEquals(false, sync.isCurrent(!first.sameTrack(next), 100L, 1L, true))
        assertEquals(false, sync.isCurrent(false, 100L, 1L, true))
        assertEquals(true, sync.isCurrent(false, 100L, 2L, true))
        assertEquals(true, sync.isCurrent(true, 100L, 2L, false))
        assertEquals(true, sync.isCurrent(true, 200L, 2L, false))
        sync.reset()
        assertEquals(true, sync.isCurrent(true, 200L, 2L, false))
    }
}
