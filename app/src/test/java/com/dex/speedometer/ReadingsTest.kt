package com.dex.speedometer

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
        assertEquals("直立 0°", label(0.1f, 9.8f))
        assertEquals("右倾 30°", label(-5f, 8.66f))
        assertEquals("左倾 30°", label(5f, 8.66f))
        assertNull(calculateTilt(0f, 0f, 9.8f))
        assertNull(calculateTilt(0f, -9.8f, 0f))
    }
}
