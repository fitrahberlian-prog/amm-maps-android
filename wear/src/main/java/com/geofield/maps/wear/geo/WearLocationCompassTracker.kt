package com.geofield.maps.wear.geo

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class WearGpsFix(
    val latitude: Double,
    val longitude: Double,
    /** Best calibrated elevation in meters (Watch GPS + Barometer when supported, else Watch GPS). */
    val altitude: Double?,
    val rawGpsAltitude: Double? = null,
    val pressureHpa: Float? = null,
    val hasBarometer: Boolean = false,
    val elevationSource: WearElevationSource = WearElevationSource.NONE,
    val accuracyMeters: Float,
    val timestampMs: Long
)

/**
 * Power-conscious Wear OS GPS + Barometer + Compass tracker.
 * - Normal mode uses a battery-friendly 4.5s / 2m GPS interval, auto-calibrates the watch's hardware
 *   barometer against watch GPS altitude when present, and ONLY runs compass on map/compass screens.
 * - Battery Saver mode disables continuous GPS, barometer & compass completely, supporting one-shot
 *   on-demand GPS (+ brief barometer sample) that shuts off immediately upon locking.
 */
class WearLocationCompassTracker(context: Context) : LocationListener, SensorEventListener {

    private val locationManager: LocationManager? =
        try { context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager } catch (_: Throwable) { null }
    private val sensorManager: SensorManager? =
        try { context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager } catch (_: Throwable) { null }
    private val pressureSensor: Sensor? =
        try { sensorManager?.getDefaultSensor(Sensor.TYPE_PRESSURE) } catch (_: Throwable) { null }
    private val mainHandler = Handler(Looper.getMainLooper())

    private val elevationCalibrator = WearElevationCalibrator(hasBarometer = pressureSensor != null)

    private val _gpsFix = MutableStateFlow<WearGpsFix?>(null)
    val gpsFix: StateFlow<WearGpsFix?> = _gpsFix.asStateFlow()

    private val _elevation = MutableStateFlow(WearElevationSnapshot(hasBarometer = pressureSensor != null))
    val elevation: StateFlow<WearElevationSnapshot> = _elevation.asStateFlow()

    private val _azimuthDeg = MutableStateFlow<Float?>(null)
    val azimuthDeg: StateFlow<Float?> = _azimuthDeg.asStateFlow()

    private val _isTrackingGps = MutableStateFlow(false)
    val isTrackingGps: StateFlow<Boolean> = _isTrackingGps.asStateFlow()

    private val _isAcquiringSingleFix = MutableStateFlow(false)
    val isAcquiringSingleFix: StateFlow<Boolean> = _isAcquiringSingleFix.asStateFlow()

    private var compassActive = false
    private var barometerActive = false
    private var singleShotMode = false
    private val singleShotTimeoutRunnable = Runnable {
        if (singleShotMode) {
            singleShotMode = false
            _isAcquiringSingleFix.value = false
            stopGps()
            stopBarometer()
        }
    }

    private val barometerListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            try {
                if (event.sensor.type == Sensor.TYPE_PRESSURE && event.values.isNotEmpty()) {
                    val snap = elevationCalibrator.onPressureReading(event.values[0])
                    _elevation.value = snap
                    _gpsFix.value?.let { current ->
                        _gpsFix.value = current.copy(
                            altitude = snap.elevationMeters ?: current.altitude,
                            rawGpsAltitude = snap.rawGpsAltitudeMeters ?: current.rawGpsAltitude,
                            pressureHpa = snap.pressureHpa,
                            hasBarometer = snap.hasBarometer,
                            elevationSource = snap.source
                        )
                    }
                }
            } catch (_: Throwable) {
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private var lastAccel: FloatArray? = null
    private var lastMag: FloatArray? = null
    private var smoothedAzimuth: Float? = null

    /**
     * Reads cached last-known location with ZERO GPS radio power draw.
     */
    @SuppressLint("MissingPermission")
    fun seedLastKnownLocation() {
        val lm = locationManager ?: return
        try {
            val allProviders = try { lm.allProviders.toSet() } catch (_: Throwable) { emptySet() }
            val candidates = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            ).filter { it in allProviders }

            var bestLast: Location? = null
            for (p in candidates) {
                try {
                    val loc = lm.getLastKnownLocation(p)
                    if (loc != null && (bestLast == null || loc.time > bestLast.time)) {
                        bestLast = loc
                    }
                } catch (_: Throwable) {
                }
            }
            bestLast?.let { emitLocation(it) }
        } catch (_: Throwable) {
        }
    }

    @SuppressLint("MissingPermission")
    fun startGps(minTimeMs: Long = 4500L, minDistanceM: Float = 2f) {
        startBarometer()
        if (_isTrackingGps.value && !singleShotMode) return
        singleShotMode = false
        _isAcquiringSingleFix.value = false
        mainHandler.removeCallbacks(singleShotTimeoutRunnable)
        startGpsInternal(minTimeMs, minDistanceM)
    }

    /**
     * Battery Saver one-shot GPS: powers on GPS (+ brief barometer sample if supported)
     * just long enough to capture 1 fresh fix (max 15s), then shuts both off immediately!
     */
    @SuppressLint("MissingPermission")
    fun requestSingleFix(timeoutMs: Long = 15_000L) {
        stopGps()
        seedLastKnownLocation()
        startBarometer()
        singleShotMode = true
        _isAcquiringSingleFix.value = true
        mainHandler.removeCallbacks(singleShotTimeoutRunnable)
        mainHandler.postDelayed(singleShotTimeoutRunnable, timeoutMs)
        startGpsInternal(minTimeMs = 1500L, minDistanceM = 0f)
    }

    @SuppressLint("MissingPermission")
    private fun startGpsInternal(minTimeMs: Long, minDistanceM: Float) {
        val lm = locationManager ?: return
        try {
            seedLastKnownLocation()
            val allProviders = try { lm.allProviders.toSet() } catch (_: Throwable) { emptySet() }
            var requestedAny = false
            if (LocationManager.GPS_PROVIDER in allProviders) {
                try {
                    if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                        lm.requestLocationUpdates(
                            LocationManager.GPS_PROVIDER,
                            minTimeMs,
                            minDistanceM,
                            this,
                            Looper.getMainLooper()
                        )
                        requestedAny = true
                    }
                } catch (_: Throwable) {
                }
            }
            if (LocationManager.NETWORK_PROVIDER in allProviders) {
                try {
                    if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                        lm.requestLocationUpdates(
                            LocationManager.NETWORK_PROVIDER,
                            (minTimeMs * 2).coerceAtLeast(6000L),
                            minDistanceM.coerceAtLeast(3f),
                            this,
                            Looper.getMainLooper()
                        )
                        requestedAny = true
                    }
                } catch (_: Throwable) {
                }
            }
            _isTrackingGps.value = requestedAny
            if (!requestedAny && singleShotMode) {
                singleShotMode = false
                _isAcquiringSingleFix.value = false
                mainHandler.removeCallbacks(singleShotTimeoutRunnable)
                stopBarometer()
            }
        } catch (_: Throwable) {
            _isTrackingGps.value = false
            _isAcquiringSingleFix.value = false
        }
    }

    fun stopGps() {
        mainHandler.removeCallbacks(singleShotTimeoutRunnable)
        singleShotMode = false
        _isAcquiringSingleFix.value = false
        try {
            locationManager?.removeUpdates(this)
        } catch (_: Throwable) {
        }
        _isTrackingGps.value = false
    }

    fun startBarometer() {
        if (barometerActive) return
        val sensor = pressureSensor ?: return
        val sm = sensorManager ?: return
        try {
            sm.registerListener(barometerListener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            barometerActive = true
        } catch (_: Throwable) {
            barometerActive = false
        }
    }

    fun stopBarometer() {
        if (!barometerActive) return
        try {
            sensorManager?.unregisterListener(barometerListener)
        } catch (_: Throwable) {
        }
        barometerActive = false
    }

    fun startCompass() {
        if (compassActive) return
        val sm = sensorManager ?: return
        try {
            val rotSensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            if (rotSensor != null) {
                sm.registerListener(this, rotSensor, SensorManager.SENSOR_DELAY_NORMAL)
                compassActive = true
            } else {
                val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                val mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
                if (accel != null && mag != null) {
                    sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_NORMAL)
                    sm.registerListener(this, mag, SensorManager.SENSOR_DELAY_NORMAL)
                    compassActive = true
                }
            }
        } catch (_: Throwable) {
            compassActive = false
        }
    }

    fun stopCompass() {
        if (!compassActive) return
        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Throwable) {
        }
        compassActive = false
    }

    private fun extractBestWatchAltitude(location: Location): Double? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasMsl = try { location.hasMslAltitude() } catch (_: Throwable) { false }
            if (hasMsl) {
                val msl = try { location.mslAltitudeMeters } catch (_: Throwable) { null }
                if (msl != null && msl.isFinite()) return msl
            }
        }
        return if (location.hasAltitude() && location.altitude.isFinite()) location.altitude else null
    }

    private fun emitLocation(location: Location) {
        try {
            val acc = if (location.hasAccuracy()) location.accuracy else 0f
            val gpsAlt = extractBestWatchAltitude(location)
            val snap = if (gpsAlt != null) {
                elevationCalibrator.onGpsAltitude(gpsAlt, if (acc > 0f) acc else 25f)
            } else {
                elevationCalibrator.snapshot()
            }
            _elevation.value = snap
            _gpsFix.value = WearGpsFix(
                latitude = location.latitude,
                longitude = location.longitude,
                altitude = snap.elevationMeters,
                rawGpsAltitude = snap.rawGpsAltitudeMeters,
                pressureHpa = snap.pressureHpa,
                hasBarometer = snap.hasBarometer,
                elevationSource = snap.source,
                accuracyMeters = acc,
                timestampMs = location.time
            )
        } catch (_: Throwable) {
        }
    }

    override fun onLocationChanged(location: Location) {
        emitLocation(location)
        if (singleShotMode) {
            // Got a fresh fix in Battery Saver mode — immediately power down GPS & Barometer!
            mainHandler.removeCallbacks(singleShotTimeoutRunnable)
            singleShotMode = false
            _isAcquiringSingleFix.value = false
            stopGps()
            stopBarometer()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    override fun onSensorChanged(event: SensorEvent) {
        try {
            when (event.sensor.type) {
                Sensor.TYPE_ROTATION_VECTOR -> {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    SensorManager.getOrientation(rotationMatrix, orientationAngles)
                    updateAzimuth(Math.toDegrees(orientationAngles[0].toDouble()).toFloat())
                }
                Sensor.TYPE_ACCELEROMETER -> {
                    lastAccel = event.values.clone()
                    computeFromAccelMag()
                }
                Sensor.TYPE_MAGNETIC_FIELD -> {
                    lastMag = event.values.clone()
                    computeFromAccelMag()
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun computeFromAccelMag() {
        val a = lastAccel ?: return
        val m = lastMag ?: return
        if (SensorManager.getRotationMatrix(rotationMatrix, null, a, m)) {
            SensorManager.getOrientation(rotationMatrix, orientationAngles)
            updateAzimuth(Math.toDegrees(orientationAngles[0].toDouble()).toFloat())
        }
    }

    private fun updateAzimuth(rawDeg: Float) {
        if (!rawDeg.isFinite()) return
        val normalized = ((rawDeg % 360f) + 360f) % 360f
        val prev = smoothedAzimuth
        val next = if (prev == null) {
            normalized
        } else {
            var delta = normalized - prev
            if (delta > 180f) delta -= 360f
            if (delta < -180f) delta += 360f
            ((prev + 0.25f * delta) % 360f + 360f) % 360f
        }
        smoothedAzimuth = next
        _azimuthDeg.value = next
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
