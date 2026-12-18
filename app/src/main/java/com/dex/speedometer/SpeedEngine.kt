package com.dex.speedometer

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

private const val WIND_TTL_MS = 10 * 60_000L
private const val WIND_RETRY_MS = 30_000L
private const val WIND_MOVE_REFRESH_METERS = 2000.0
private const val PREFS_NAME = "speedometer"
private const val KEY_TILT_REF_X = "tilt_ref_x"
private const val KEY_TILT_REF_Y = "tilt_ref_y"
private const val KEY_TILT_REF_Z = "tilt_ref_z"
private const val GRAVITY = 9.80665f

enum class TrackingStatus { NO_PERMISSION, GPS_OFF, SEARCHING, ACTIVE }

enum class SpeedUnit(
    val label: String,
    val distanceLabel: String,
    val factor: Float,
    val scaleMax: Float,
    val majorStep: Int,
    val minorPerMajor: Int,
) {
    KMH("km/h", "km", 1f, 200f, 40, 4),
    MPH("mph", "mi", 0.621371f, 120f, 20, 4),
}

data class WindInfo(
    val speedKmh: Float,
    val fromDeg: Float,
    val relativeDeg: Float?,
)

data class SpeedUiState(
    val status: TrackingStatus = TrackingStatus.NO_PERMISSION,
    val hasFinePermission: Boolean = false,
    val unit: SpeedUnit = SpeedUnit.KMH,
    val speedKmh: Float = 0f,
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
    val leanDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val maxLeanDeg: Float = 0f,
    val tiltAvailable: Boolean = false,
    val currentG: Float = 0f,
    val maxAccelG: Float = 0f,
    val maxDecelG: Float = 0f,
    val gAvailable: Boolean = false,
)

class SpeedEngine(context: Context) {

    private val appContext = context.applicationContext
    private val locationManager =
        appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(SpeedUiState())
    val state: StateFlow<SpeedUiState> = _state.asStateFlow()

    private val leases = mutableSetOf<String>()
    private var tickerJob: Job? = null

    private var updatesRegistered = false
    private var gnssCallback: GnssStatus.Callback? = null

    private var previousLocation: Location? = null
    private var lastFixNanos = 0L
    private var lastFixRealtimeMs = 0L
    private var lastTickMs = SystemClock.elapsedRealtime()

    private var elapsedMs = 0L
    private var distanceMeters = 0.0
    private var avgSpeedKmh = 0f

    @Volatile
    private var windInFlight = false
    private var nextWindAttemptAtMs = 0L
    private var lastWindSuccessMs = 0L
    private var lastWindLat = Double.NaN
    private var lastWindLon = Double.NaN

    private val locationListener = LocationListener { location -> onLocation(location) }

    private val sensorManager =
        appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private var sensorsRegistered = false
    private var gyroRegistered = false
    private var accelReady = false
    private var accelX = 0f
    private var accelY = 9.81f
    private var accelZ = 0f
    private var gravTrackReady = false
    private var gTrackX = 0f
    private var gTrackY = 9.81f
    private var gTrackZ = 0f
    private var lastGyroNanos = 0L
    private var gReady = false
    private var gSmoothed = 0f
    private var pendingMaxAccelG = 0f
    private var pendingMaxDecelG = 0f

    private val accelerometerListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val x = event.values[0]
            val y = event.values[1]
            val z = event.values[2]
            if (!accelReady) {
                accelX = x
                accelY = y
                accelZ = z
                accelReady = true
                if (!gravTrackReady) {
                    gTrackX = x
                    gTrackY = y
                    gTrackZ = z
                    gravTrackReady = true
                }
                return
            }

            if (gravTrackReady) {
                val dx = x - gTrackX
                val dy = y - gTrackY
                val dz = z - gTrackZ
                val leveled = applyLevelReference(dx, dy, dz)
                feedG(-leveled[2] / GRAVITY)
                val deviation = sqrt(dx * dx + dy * dy + dz * dz)
                if (deviation < 0.6f) {
                    val c = 0.02f
                    gTrackX += c * dx
                    gTrackY += c * dy
                    gTrackZ += c * dz
                }
            }

            val alpha = 0.15f
            accelX += alpha * (x - accelX)
            accelY += alpha * (y - accelY)
            accelZ += alpha * (z - accelZ)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val gyroListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!gravTrackReady) return
            val now = event.timestamp
            if (lastGyroNanos == 0L) {
                lastGyroNanos = now
                return
            }
            val dt = ((now - lastGyroNanos) / 1e9f).coerceIn(0f, 0.1f)
            lastGyroNanos = now
            if (dt <= 0f) return
            val wx = event.values[0]
            val wy = event.values[1]
            val wz = event.values[2]
            val gx = gTrackX
            val gy = gTrackY
            val gz = gTrackZ
            gTrackX = gx - (wy * gz - wz * gy) * dt
            gTrackY = gy - (wz * gx - wx * gz) * dt
            gTrackZ = gz - (wx * gy - wy * gx) * dt
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun feedG(rawG: Float) {
        val g = rawG.coerceIn(-3f, 3f)
        if (!gReady) {
            gSmoothed = g
            gReady = true
        } else {
            gSmoothed += 0.3f * (g - gSmoothed)
        }
        if (gSmoothed > 0.03f) pendingMaxAccelG = maxOf(pendingMaxAccelG, gSmoothed)
        if (gSmoothed < -0.03f) pendingMaxDecelG = maxOf(pendingMaxDecelG, -gSmoothed)
    }

    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private var refValid = false
    private var refKx = 0f
    private var refKy = 0f
    private var refKz = 0f
    private var refCos = 1f
    private var refSin = 0f
    private var refOneMinusCos = 0f

    init {
        val rx = prefs.getFloat(KEY_TILT_REF_X, Float.NaN)
        val ry = prefs.getFloat(KEY_TILT_REF_Y, Float.NaN)
        val rz = prefs.getFloat(KEY_TILT_REF_Z, Float.NaN)
        if (!rx.isNaN() && !ry.isNaN() && !rz.isNaN()) {
            setLevelReference(rx, ry, rz)
        }
    }

    fun calibrateLevel() {
        val x = accelX
        val y = accelY
        val z = accelZ
        val magnitude = sqrt(x * x + y * y + z * z)
        if (!accelReady || magnitude !in 4f..16f) return
        setLevelReference(x, y, z)
        prefs.edit()
            .putFloat(KEY_TILT_REF_X, x)
            .putFloat(KEY_TILT_REF_Y, y)
            .putFloat(KEY_TILT_REF_Z, z)
            .apply()
        _state.update {
            it.copy(leanDeg = 0f, pitchDeg = 0f, maxLeanDeg = 0f, tiltAvailable = true)
        }
    }

    private fun setLevelReference(x: Float, y: Float, z: Float) {
        val magnitude = sqrt(x * x + y * y + z * z)
        if (magnitude <= 0f) return
        val rx = x / magnitude
        val ry = y / magnitude
        val rz = z / magnitude
        val dot = ry.coerceIn(-1f, 1f)
        val axisX = -rz
        val axisZ = rx
        val sinTheta = sqrt(axisX * axisX + axisZ * axisZ)
        refValid = true
        if (sinTheta < 1e-5f) {
            if (dot >= 0f) {
                refKx = 0f
                refKy = 0f
                refKz = 0f
                refCos = 1f
                refSin = 0f
                refOneMinusCos = 0f
            } else {
                refKx = 1f
                refKy = 0f
                refKz = 0f
                refCos = -1f
                refSin = 0f
                refOneMinusCos = 2f
            }
        } else {
            refKx = axisX / sinTheta
            refKy = 0f
            refKz = axisZ / sinTheta
            refCos = dot
            refSin = sinTheta
            refOneMinusCos = 1f - dot
        }
    }

    private fun applyLevelReference(x: Float, y: Float, z: Float): FloatArray {
        if (!refValid) return floatArrayOf(x, y, z)
        val dot = refKx * x + refKy * y + refKz * z
        val crossX = refKy * z - refKz * y
        val crossY = refKz * x - refKx * z
        val crossZ = refKx * y - refKy * x
        return floatArrayOf(
            x * refCos + crossX * refSin + refKx * dot * refOneMinusCos,
            y * refCos + crossY * refSin + refKy * dot * refOneMinusCos,
            z * refCos + crossZ * refSin + refKz * dot * refOneMinusCos,
        )
    }

    fun acquire(tag: String) {
        leases += tag
        registerSensors()
        if (tickerJob?.isActive != true) {
            lastTickMs = SystemClock.elapsedRealtime()
            tickerJob = scope.launch {
                while (isActive) {
                    tick()
                    delay(100)
                }
            }
        }
    }

    fun release(tag: String) {
        leases -= tag
        if (leases.isEmpty()) {
            tickerJob?.cancel()
            tickerJob = null
            unregisterUpdates()
            unregisterSensors()
            lastFixRealtimeMs = 0L
            lastFixNanos = 0L
            previousLocation = null
            if (_state.value.tiltAvailable || _state.value.leanDeg != 0f || _state.value.pitchDeg != 0f) {
                _state.update { it.copy(tiltAvailable = false, leanDeg = 0f, pitchDeg = 0f) }
            }
            if (_state.value.gAvailable || _state.value.currentG != 0f) {
                _state.update { it.copy(gAvailable = false, currentG = 0f) }
            }
        }
    }

    private fun registerSensors() {
        if (sensorsRegistered) return
        val sensor = accelerometer ?: return
        sensorsRegistered = runCatching {
            sensorManager.registerListener(
                accelerometerListener,
                sensor,
                SensorManager.SENSOR_DELAY_GAME,
            )
        }.getOrDefault(false)
        val gyro = gyroscope
        if (gyro != null) {
            gyroRegistered = runCatching {
                sensorManager.registerListener(
                    gyroListener,
                    gyro,
                    SensorManager.SENSOR_DELAY_GAME,
                )
            }.getOrDefault(false)
        }
    }

    private fun unregisterSensors() {
        if (sensorsRegistered) {
            sensorManager.unregisterListener(accelerometerListener)
            sensorsRegistered = false
        }
        if (gyroRegistered) {
            sensorManager.unregisterListener(gyroListener)
            gyroRegistered = false
        }
        accelReady = false
        gravTrackReady = false
        lastGyroNanos = 0L
        gReady = false
    }

    fun setOverlayActive(active: Boolean) {
        if (_state.value.overlayActive != active) {
            _state.update { it.copy(overlayActive = active) }
        }
    }

    fun setUnit(unit: SpeedUnit) {
        _state.update { it.copy(unit = unit) }
    }

    fun resetTrip() {
        elapsedMs = 0L
        distanceMeters = 0.0
        avgSpeedKmh = 0f
        lastFixNanos = 0L
        pendingMaxAccelG = 0f
        pendingMaxDecelG = 0f
        _state.update {
            it.copy(
                maxSpeedKmh = 0f,
                avgSpeedKmh = 0f,
                distanceKm = 0.0,
                elapsedMs = 0L,
                maxLeanDeg = 0f,
                maxAccelG = 0f,
                maxDecelG = 0f,
            )
        }
    }

    private fun hasFinePermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

    private fun hasLocationPermission(): Boolean =
        hasFinePermission() ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        val dt = (now - lastTickMs).coerceIn(0L, 500L)
        lastTickMs = now

        val permitted = hasLocationPermission()
        val fine = hasFinePermission()
        val gpsEnabled = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)

        val running = permitted && gpsEnabled
        if (running) {
            if (!updatesRegistered) registerUpdates()
        } else {
            unregisterUpdates()
            lastFixRealtimeMs = 0L
            lastFixNanos = 0L
            previousLocation = null
            if (_state.value.satellitesInView != 0 || _state.value.satellitesUsed != 0) {
                _state.update { it.copy(satellitesUsed = 0, satellitesInView = 0) }
            }
        }

        val fixFresh = lastFixRealtimeMs != 0L && now - lastFixRealtimeMs < 3000L
        if (running && fixFresh) {
            elapsedMs += dt
            avgSpeedKmh =
                if (elapsedMs > 0) (distanceMeters / (elapsedMs / 1000.0) * 3.6).toFloat() else 0f
        }

        val status = when {
            !permitted -> TrackingStatus.NO_PERMISSION
            !gpsEnabled -> TrackingStatus.GPS_OFF
            fixFresh -> TrackingStatus.ACTIVE
            else -> TrackingStatus.SEARCHING
        }

        _state.update { s ->
            s.copy(
                status = status,
                hasFinePermission = fine,
                speedKmh = if (fixFresh && running) s.speedKmh else 0f,
                avgSpeedKmh = avgSpeedKmh,
                elapsedMs = elapsedMs,
                accuracyMeters = if (fixFresh) s.accuracyMeters else null,
            )
        }

        updateTilt()
        updateG()
    }

    private fun updateG() {
        if (!gReady) return
        val g = gSmoothed
        val cur = _state.value
        if (!cur.gAvailable ||
            abs(cur.currentG - g) >= 0.01f ||
            pendingMaxAccelG > cur.maxAccelG ||
            pendingMaxDecelG > cur.maxDecelG
        ) {
            _state.update { s ->
                s.copy(
                    currentG = g,
                    maxAccelG = maxOf(s.maxAccelG, pendingMaxAccelG),
                    maxDecelG = maxOf(s.maxDecelG, pendingMaxDecelG),
                    gAvailable = true,
                )
            }
        }
    }

    private fun updateTilt() {
        if (!accelReady) return
        val rawX = accelX
        val rawY = accelY
        val rawZ = accelZ
        val magnitude = sqrt(rawX * rawX + rawY * rawY + rawZ * rawZ)
        if (magnitude !in 4f..16f) return

        val leveled = applyLevelReference(rawX, rawY, rawZ)
        val ax = leveled[0]
        val ay = leveled[1]
        val az = leveled[2]

        val rawLean = (atan2(-ax.toDouble(), ay.toDouble()) * 180.0 / PI).toFloat()
        if (abs(rawLean) > 90f) return
        val lean = if (abs(rawLean) < 1f) 0f else rawLean
        val pitch = (atan2(az.toDouble(), sqrt((ax * ax + ay * ay).toDouble())) * 180.0 / PI)
            .toFloat()

        val cur = _state.value
        val newMax = maxOf(cur.maxLeanDeg, abs(lean))
        if (!cur.tiltAvailable ||
            abs(cur.leanDeg - lean) >= 0.4f ||
            abs(cur.pitchDeg - pitch) >= 0.5f ||
            newMax - cur.maxLeanDeg >= 0.4f
        ) {
            _state.update { s ->
                s.copy(
                    leanDeg = lean,
                    pitchDeg = pitch,
                    maxLeanDeg = maxOf(s.maxLeanDeg, abs(lean)),
                    tiltAvailable = true,
                )
            }
        }
    }

    private fun onLocation(location: Location) {
        val rawKmh = ((if (location.hasSpeed()) location.speed else fallbackSpeed(location)) * 3.6f)
            .coerceAtLeast(0f)
        val heading = resolveHeading(location)

        val previousShown = _state.value.speedKmh
        val shown = if (rawKmh < 1.0f) 0f else previousShown + 0.6f * (rawKmh - previousShown)

        val nanos = location.elapsedRealtimeNanos
        if (lastFixNanos != 0L) {
            val dtSeconds = ((nanos - lastFixNanos) / 1e9).coerceIn(0.0, 5.0)
            if (shown > 0f && dtSeconds > 0.0) {
                distanceMeters += shown / 3.6 * dtSeconds
            }
        }
        lastFixNanos = nanos
        lastFixRealtimeMs = SystemClock.elapsedRealtime()
        previousLocation = location

        _state.update { s ->
            s.copy(
                speedKmh = shown,
                maxSpeedKmh = maxOf(s.maxSpeedKmh, shown),
                distanceKm = distanceMeters / 1000.0,
                accuracyMeters = if (location.hasAccuracy()) location.accuracy else s.accuracyMeters,
                headingDeg = heading,
                wind = s.wind?.let { w ->
                    w.copy(relativeDeg = heading?.let { normalizeAngle(w.fromDeg - it) })
                },
            )
        }
        maybeFetchWind(location)
    }

    private fun resolveHeading(location: Location): Float? {
        val speed = if (location.hasSpeed()) location.speed else 0f
        if (speed <= 1.5f) return null
        val bearingReliable = location.hasBearing() &&
            (!location.hasBearingAccuracy() || location.bearingAccuracyDegrees <= 20f)
        if (bearingReliable) return normalize360(location.bearing)
        val previous = previousLocation ?: return null
        val dtSeconds = (location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos) / 1e9
        if (dtSeconds <= 0.2 || dtSeconds > 10.0) return null
        if (previous.distanceTo(location) < 3f) return null
        return normalize360(previous.bearingTo(location))
    }

    private fun normalize360(deg: Float): Float = ((deg % 360f) + 360f) % 360f

    private fun normalizeAngle(deg: Float): Float {
        val wrapped = normalize360(deg)
        return if (wrapped > 180f) wrapped - 360f else wrapped
    }

    private fun maybeFetchWind(location: Location) {
        val now = SystemClock.elapsedRealtime()
        if (windInFlight || now < nextWindAttemptAtMs) return

        val haveWind = lastWindSuccessMs != 0L
        val stale = !haveWind || now - lastWindSuccessMs > WIND_TTL_MS
        val movedFar = haveWind &&
            distanceBetween(lastWindLat, lastWindLon, location.latitude, location.longitude) >
            WIND_MOVE_REFRESH_METERS
        if (!stale && !(movedFar && now - lastWindSuccessMs > 60_000L)) return

        windInFlight = true
        _state.update { it.copy(windLoading = true) }
        val lat = location.latitude
        val lon = location.longitude

        scope.launch(Dispatchers.IO) {
            val result = runCatching { fetchWind(lat, lon) }
            windInFlight = false
            val doneAt = SystemClock.elapsedRealtime()
            result.onSuccess { (speedKmh, fromDeg) ->
                lastWindSuccessMs = doneAt
                lastWindLat = lat
                lastWindLon = lon
                _state.update { s ->
                    s.copy(
                        windLoading = false,
                        wind = WindInfo(
                            speedKmh = speedKmh,
                            fromDeg = fromDeg,
                            relativeDeg = s.headingDeg?.let { normalizeAngle(fromDeg - it) },
                        ),
                    )
                }
            }.onFailure {
                nextWindAttemptAtMs = doneAt + WIND_RETRY_MS
                _state.update { it.copy(windLoading = false) }
            }
        }
    }

    private fun fetchWind(lat: Double, lon: Double): Pair<Float, Float> {
        val url = URL(
            "https://api.open-meteo.com/v1/forecast" +
                "?latitude=${String.format(Locale.US, "%.4f", lat)}" +
                "&longitude=${String.format(Locale.US, "%.4f", lon)}" +
                "&current=wind_speed_10m,wind_direction_10m&wind_speed_unit=kmh"
        )
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val current = JSONObject(body).getJSONObject("current")
            val speed = current.getDouble("wind_speed_10m").toFloat()
            val direction = current.getDouble("wind_direction_10m").toFloat()
            return speed to direction
        } finally {
            connection.disconnect()
        }
    }

    private fun distanceBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val results = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, results)
        return results[0]
    }

    private fun fallbackSpeed(location: Location): Float {
        val previous = previousLocation ?: return 0f
        val dtSeconds = ((location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos) / 1e9)
        if (dtSeconds <= 0.2) return 0f
        return (location.distanceTo(previous) / dtSeconds).toFloat()
    }

    @SuppressLint("MissingPermission")
    private fun registerUpdates() {
        if (updatesRegistered) return
        try {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                500L,
                0f,
                locationListener,
                Looper.getMainLooper(),
            )
            updatesRegistered = true
        } catch (_: SecurityException) {
            return
        } catch (_: IllegalArgumentException) {
            return
        }

        val callback = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                var used = 0
                for (i in 0 until status.satelliteCount) {
                    if (status.usedInFix(i)) used++
                }
                _state.update {
                    it.copy(satellitesUsed = used, satellitesInView = status.satelliteCount)
                }
            }
        }
        try {
            locationManager.registerGnssStatusCallback(callback, Handler(Looper.getMainLooper()))
            gnssCallback = callback
        } catch (_: SecurityException) {
            gnssCallback = null
        }
    }

    private fun unregisterUpdates() {
        if (updatesRegistered) {
            locationManager.removeUpdates(locationListener)
            updatesRegistered = false
        }
        gnssCallback?.let {
            try {
                locationManager.unregisterGnssStatusCallback(it)
            } catch (_: SecurityException) {
            }
            gnssCallback = null
        }
    }
}
