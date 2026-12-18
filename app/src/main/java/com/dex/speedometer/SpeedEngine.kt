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
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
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
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

private const val WIND_TTL_MS = 10 * 60_000L
private const val WIND_RETRY_MS = 30_000L
private const val WIND_MOVE_REFRESH_METERS = 2000.0
private const val PREFS_NAME = "speedometer"
private const val KEY_TILT_REF_X = "tilt_ref_x"
private const val KEY_TILT_REF_Y = "tilt_ref_y"
private const val KEY_TILT_REF_Z = "tilt_ref_z"
private const val GRAVITY = 9.80665f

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
    internal val trips = TripStore(appContext)
    private val recorder = TripRecorder(trips::save)
    private var expiryJob: Job? = null
    private var tripStartNanos = 0L
    private var windInFlight = false
    private var nextWindAttemptAtMs = 0L
    private data class WindSample(val origin: Location, val timeMs: Long, val info: WindInfo)
    private var windSample: WindSample? = null

    private fun windAt(location: Location): WindInfo? = windSample?.takeIf {
        SystemClock.elapsedRealtime() - it.timeMs < WIND_TTL_MS &&
            it.origin.distanceTo(location) <= WIND_MOVE_REFRESH_METERS
    }?.info

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) = onLocation(location)
        override fun onProviderDisabled(provider: String) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        @Deprecated("仅兼容 Android 10 及以下")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private val sensorManager =
        appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private var sensorsRegistered = false
    private var gyroRegistered = false
    private var lastAccelNanos = 0L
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
            lastAccelNanos = event.timestamp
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
                // 转弯、加减速时减弱线性加速度对重力方向的干扰，仍缓慢纠正陀螺漂移。
                val c = if (!gyroFresh() || deviation < 0.6f) 0.02f else 0.001f
                gTrackX += c * dx
                gTrackY += c * dy
                gTrackZ += c * dz
            }

            val alpha = 0.15f
            accelX += alpha * (x - accelX)
            accelY += alpha * (y - accelY)
            accelZ += alpha * (z - accelZ)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun gyroFresh() = gyroRegistered && lastGyroNanos != 0L &&
        abs(lastAccelNanos - lastGyroNanos) < 200_000_000L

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
            val x = gx - (wy * gz - wz * gy) * dt
            val y = gy - (wz * gx - wx * gz) * dt
            val z = gz - (wx * gy - wy * gx) * dt
            // 旋转只改变重力的方向，避免积分误差使模长不断增大。
            val magnitude = sqrt(x * x + y * y + z * z)
            if (magnitude <= 0f) return
            val scale = sqrt(gx * gx + gy * gy + gz * gz) / magnitude
            gTrackX = x * scale
            gTrackY = y * scale
            gTrackZ = z * scale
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
        gTrackX = x
        gTrackY = y
        gTrackZ = z
        gReady = false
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
        expiryJob?.cancel()
        registerSensors()
        if (tickerJob?.isActive != true) {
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
            previousLocation = null
            // 系统拒绝前台服务时仍保留已记录的行程，避免无限等待。
            if (recorder.current != null) {
                expiryJob?.cancel()
                expiryJob = scope.launch {
                    delay(recorder.remainingMs(SystemClock.elapsedRealtime()))
                    if (leases.isEmpty()) resetTrip()
                }
            }
            _state.update {
                it.copy(
                    status = if (it.status == TrackingStatus.ACTIVE) TrackingStatus.SEARCHING else it.status,
                    speedKmh = null, headingDeg = null, accuracyMeters = null,
                    satellitesUsed = 0, satellitesInView = 0,
                    tiltAvailable = false, canCalibrate = false, leanDeg = 0f, pitchDeg = 0f,
                    gAvailable = false, currentG = 0f,
                )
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
        recorder.finish()
        tripStartNanos = SystemClock.elapsedRealtimeNanos()
        pendingMaxAccelG = 0f
        pendingMaxDecelG = 0f
        _state.update {
            it.copy(
                recordingId = null,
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

    private fun tick() {
        val fine = hasFinePermission()
        val approximate = !fine && ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val running = fine && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        if (running) registerUpdates() else unregisterUpdates()

        val now = SystemClock.elapsedRealtimeNanos()
        if (recorder.expired(now / 1_000_000)) resetTrip()
        val fresh = running && previousLocation?.let {
            now - it.elapsedRealtimeNanos in 0 until FIX_TIMEOUT_MS * 1_000_000
        } == true
        if (!fresh) previousLocation = null
        val status = when {
            !fine -> TrackingStatus.NO_PERMISSION
            !running -> TrackingStatus.GPS_OFF
            fresh -> TrackingStatus.ACTIVE
            else -> TrackingStatus.SEARCHING
        }
        _state.update { s ->
            s.copy(
                status = status,
                approximateOnly = approximate,
                speedKmh = s.speedKmh.takeIf { fresh },
                headingDeg = s.headingDeg.takeIf { fresh },
                accuracyMeters = s.accuracyMeters.takeIf { fresh },
                satellitesUsed = if (running) s.satellitesUsed else 0,
                satellitesInView = if (running) s.satellitesInView else 0,
            )
        }

        if (accelReady && now - lastAccelNanos > 1_000_000_000L) {
            accelReady = false
            gravTrackReady = false
            lastGyroNanos = 0L
            gReady = false
            _state.update { it.copy(tiltAvailable = false, canCalibrate = false, gAvailable = false) }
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
        val leveled = if (gyroFresh()) {
            applyLevelReference(gTrackX, gTrackY, gTrackZ)
        } else {
            applyLevelReference(accelX, accelY, accelZ)
        }
        val tilt = calculateTilt(leveled[0], leveled[1], leveled[2])
        if (tilt == null) {
            val magnitude = sqrt(accelX * accelX + accelY * accelY + accelZ * accelZ)
            _state.update { it.copy(tiltAvailable = false, canCalibrate = magnitude in 4f..16f) }
            return
        }
        val (lean, pitch) = tilt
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
                    canCalibrate = true,
                )
            }
        }
    }

    private fun onLocation(location: Location) {
        if (!updatesRegistered || !hasFinePermission()) return
        val nanos = location.elapsedRealtimeNanos
        if (SystemClock.elapsedRealtimeNanos() - nanos !in 0 until FIX_TIMEOUT_MS * 1_000_000) return
        val delta = previousLocation?.let { nanos - it.elapsedRealtimeNanos }
        if (delta != null && delta <= 0L) return
        val intervalMs = (delta ?: 0L) / 1_000_000
        val previous = previousLocation?.takeIf { intervalMs < FIX_TIMEOUT_MS }
        val distance = previous?.distanceTo(location)
        val speed = speedKmh(location.speed.takeIf { location.hasSpeed() }, distance, intervalMs)
        val heading = when {
            speed == null || speed <= MIN_HEADING_KMH -> null
            location.hasBearing() && location.bearing.isFinite() &&
                (!location.hasBearingAccuracy() || location.bearingAccuracyDegrees <= 20f) ->
                normalize360(location.bearing)
            previous != null && intervalMs > 200 && distance != null && distance >= 3f ->
                normalize360(previous.bearingTo(location))
            else -> null
        }
        val nowMs = nanos / 1_000_000
        if (recorder.expired(nowMs)) resetTrip()
        val wind = windAt(location)
        val reading = _state.value.copy(
            status = TrackingStatus.ACTIVE,
            speedKmh = speed,
            accuracyMeters = location.accuracy.takeIf { location.hasAccuracy() },
            headingDeg = heading,
            wind = wind,
        )
        val continuous = previous != null && previous.elapsedRealtimeNanos > tripStartNanos
        recorder.record(
            reading,
            if (continuous) _state.value.speedKmh else null,
            if (continuous) intervalMs else 0L,
            nowMs, System.currentTimeMillis(),
        )
        previousLocation = location
        val trip = recorder.current
        val started = trip != null && reading.recordingId == null
        if (started) {
            pendingMaxAccelG = trip.maxAccel ?: 0f
            pendingMaxDecelG = trip.maxDecel ?: 0f
        }
        _state.value = reading.copy(
            recordingId = trip?.id,
            maxSpeedKmh = trip?.maxSpeedKmh ?: (speed ?: 0f),
            distanceKm = trip?.distanceKm ?: 0.0,
            elapsedMs = trip?.elapsedMs ?: 0L,
            avgSpeedKmh = trip?.avgSpeedKmh ?: 0f,
            maxLeanDeg = if (started) trip.maxLean ?: 0f else reading.maxLeanDeg,
            maxAccelG = if (started) pendingMaxAccelG else reading.maxAccelG,
            maxDecelG = if (started) pendingMaxDecelG else reading.maxDecelG,
        )
        if (started && !reading.overlayActive) {
            try {
                OverlayService.startRecording(appContext)
            } catch (_: RuntimeException) {
                Toast.makeText(appContext, "后台定位启动失败，请保持时速表在前台", Toast.LENGTH_LONG).show()
            }
        }
        if (wind == null) maybeFetchWind(location)
    }

    private fun maybeFetchWind(location: Location) {
        val now = SystemClock.elapsedRealtime()
        if (windInFlight || now < nextWindAttemptAtMs) return

        windInFlight = true
        _state.update { it.copy(windLoading = true) }
        val lat = location.latitude
        val lon = location.longitude

        scope.launch {
            // 网络请求在 IO 线程执行，缓存与定位状态统一在主线程更新。
            val result = runCatching { withContext(Dispatchers.IO) { fetchWind(lat, lon) } }
            windInFlight = false
            val doneAt = SystemClock.elapsedRealtime()
            result.onSuccess { (speedKmh, fromDeg) ->
                windSample = WindSample(location, doneAt, WindInfo(speedKmh, fromDeg))
                nextWindAttemptAtMs = doneAt + 60_000L
                _state.update {
                    it.copy(windLoading = false, wind = previousLocation?.let(::windAt))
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
            require(speed.isFinite() && speed >= 0f && direction in 0f..360f)
            return speed to direction
        } finally {
            connection.disconnect()
        }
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
            runCatching { locationManager.removeUpdates(locationListener) }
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
