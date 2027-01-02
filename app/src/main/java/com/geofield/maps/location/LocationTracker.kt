package com.geofield.maps.location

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
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class LocationSourceMode(val prefValue: String, val label: String) {
    PHONE_GPS("PHONE_GPS", "GPS HP (Internal)"),
    EXTERNAL_RTK_MOCK("EXTERNAL_RTK_MOCK", "Alat Eksternal (RTK Mock)"),
    EXTERNAL_NTRIP_BT("EXTERNAL_NTRIP_BT", "NTRIP / Bluetooth RTK Bawaan");

    val isExternalRtk: Boolean get() = this == EXTERNAL_RTK_MOCK || this == EXTERNAL_NTRIP_BT

    companion object {
        fun fromPref(value: String?): LocationSourceMode {
            return entries.firstOrNull { it.prefValue.equals(value, ignoreCase = true) } ?: PHONE_GPS
        }
    }
}

data class GpsLocationState(
    val isTracking: Boolean = false,
    val locationSourceMode: LocationSourceMode = LocationSourceMode.PHONE_GPS,
    val isMockLocation: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Best elevation in meters: RTK GNSS raw elevation in External mode, or GPS + Barometer in Phone mode. */
    val altitude: Double? = null,
    val rawGpsAltitude: Double? = null,
    val pressureHpa: Float? = null,
    val seaLevelPressureHpa: Double = ElevationReading.STANDARD_SEA_LEVEL_HPA,
    val hasBarometer: Boolean = false,
    val elevationSource: ElevationSource = ElevationSource.NONE,
    val accuracyMeters: Float? = null,
    val bearing: Float? = null,
    val speedMps: Float? = null,
    val rtkFixQuality: RtkFixQuality? = null,
    val satelliteCount: Int? = null,
    val hdop: Float? = null,
    val hrmsMeters: Float? = null,
    val vrmsMeters: Float? = null,
    val rtkTilt: RtkTiltData? = null,
    val provider: String? = null,
    val timestamp: Long = 0L,
    val statusMessage: String = "GPS nonaktif"
) {
    val hasFix: Boolean get() = latitude != null && longitude != null
}

/**
 * Offline-first location & elevation tracker supporting:
 * 1. PHONE_GPS: Smartphone GPS fused with hardware Barometer + Anti-Jump / Provider-Priority filter.
 * 2. EXTERNAL_RTK_MOCK: External RTK GNSS receiver via Android Mock Location provider
 *    (uses RTK coordinates and RTK elevation directly without smartphone barometer fusion).
 * 3. EXTERNAL_NTRIP_BT: Built-in Bluetooth/TCP NTRIP & Radio Base RTK GNSS receiver.
 */
class LocationTracker(context: Context) {

    private val appContext = context.applicationContext
    private val locationManager =
        appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val sensorManager =
        runCatching { appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager }.getOrNull()
    private val pressureSensor: Sensor? =
        runCatching { sensorManager?.getDefaultSensor(Sensor.TYPE_PRESSURE) }.getOrNull()

    private val elevationCalibrator = ElevationCalibrator(hasBarometer = pressureSensor != null)
    private var barometerRegistered = false
    private var sourceMode: LocationSourceMode = LocationSourceMode.PHONE_GPS

    // Anti-jump / stability filter state (PHONE_GPS only; never alters External RTK raw precision)
    private var lastAcceptedLat: Double? = null
    private var lastAcceptedLon: Double? = null
    private var lastAcceptedTimeMs: Long = 0L
    private var lastAcceptedAccM: Float = Float.MAX_VALUE
    private var lastGoodSatelliteTimeMs: Long = 0L
    private var consecutiveOutliers: Int = 0

    private val _state = MutableStateFlow(
        GpsLocationState(
            locationSourceMode = sourceMode,
            hasBarometer = pressureSensor != null
        )
    )
    val state: StateFlow<GpsLocationState> = _state.asStateFlow()

    private val barometerListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            // Never apply phone barometer in External RTK GNSS mode
            if (sourceMode == LocationSourceMode.EXTERNAL_RTK_MOCK) return
            if (event.sensor.type == Sensor.TYPE_PRESSURE && event.values.isNotEmpty()) {
                val reading = elevationCalibrator.onPressureReading(event.values[0])
                applyElevationReading(reading)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            updateFromLocation(location)
        }

        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

        override fun onProviderEnabled(provider: String) {
            val msg = if (sourceMode == LocationSourceMode.EXTERNAL_RTK_MOCK) {
                "Menunggu Mock Location RTK GNSS..."
            } else {
                "Mencari sinyal GPS..."
            }
            _state.value = _state.value.copy(statusMessage = msg)
        }

        override fun onProviderDisabled(provider: String) {
            if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                _state.value = _state.value.copy(statusMessage = "GPS perangkat mati")
            }
        }
    }

    fun setLocationSourceMode(mode: LocationSourceMode) {
        if (sourceMode == mode) return
        val wasTracking = _state.value.isTracking
        sourceMode = mode
        if (mode == LocationSourceMode.EXTERNAL_RTK_MOCK) {
            stopBarometer()
            _state.value = GpsLocationState(
                isTracking = wasTracking,
                locationSourceMode = mode,
                isMockLocation = false,
                hasBarometer = pressureSensor != null,
                elevationSource = ElevationSource.NONE,
                statusMessage = "Menunggu Mock Location RTK GNSS..."
            )
        } else {
            _state.value = GpsLocationState(
                isTracking = wasTracking,
                locationSourceMode = mode,
                isMockLocation = false,
                hasBarometer = pressureSensor != null,
                elevationSource = ElevationSource.NONE,
                statusMessage = if (wasTracking) "Mencari satelit GPS..." else "GPS nonaktif"
            )
        }
        if (wasTracking) {
            restartLocationUpdates()
        }
    }

    @SuppressLint("MissingPermission")
    fun startTracking() {
        if (sourceMode == LocationSourceMode.PHONE_GPS) {
            startBarometer()
        } else {
            stopBarometer()
        }
        if (_state.value.isTracking) return
        restartLocationUpdates()
    }

    @SuppressLint("MissingPermission")
    private fun restartLocationUpdates() {
        runCatching { locationManager.removeUpdates(listener) }

        if (sourceMode == LocationSourceMode.PHONE_GPS) {
            startBarometer()
        } else {
            stopBarometer()
        }

        val providers = mutableListOf<String>()
        if (locationManager.allProviders.contains(LocationManager.GPS_PROVIDER)) {
            providers.add(LocationManager.GPS_PROVIDER)
        }
        if (sourceMode == LocationSourceMode.PHONE_GPS &&
            locationManager.allProviders.contains(LocationManager.NETWORK_PROVIDER)
        ) {
            providers.add(LocationManager.NETWORK_PROVIDER)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            locationManager.allProviders.contains(LocationManager.FUSED_PROVIDER)
        ) {
            providers.add(LocationManager.FUSED_PROVIDER)
        }

        val minTimeMs = if (sourceMode == LocationSourceMode.EXTERNAL_RTK_MOCK) 500L else 1500L
        val minDistM = if (sourceMode == LocationSourceMode.EXTERNAL_RTK_MOCK) 0.0f else 1.0f

        var bestLast: Location? = null
        for (p in providers) {
            runCatching {
                val last = locationManager.getLastKnownLocation(p)
                if (last != null) {
                    val acceptable = if (sourceMode == LocationSourceMode.EXTERNAL_RTK_MOCK) {
                        isLocationMock(last)
                    } else {
                        true
                    }
                    if (acceptable && (bestLast == null || last.time > bestLast!!.time)) {
                        bestLast = last
                    }
                }
                locationManager.requestLocationUpdates(p, minTimeMs, minDistM, listener, Looper.getMainLooper())
            }
        }

        val initialMsg = when {
            sourceMode == LocationSourceMode.EXTERNAL_RTK_MOCK && bestLast != null -> "RTK GNSS aktif"
            sourceMode == LocationSourceMode.EXTERNAL_RTK_MOCK -> "Menunggu Mock Location RTK GNSS..."
            bestLast != null -> "GPS aktif"
            else -> "Mencari satelit GPS..."
        }

        _state.value = _state.value.copy(
            isTracking = true,
            locationSourceMode = sourceMode,
            hasBarometer = pressureSensor != null,
            statusMessage = initialMsg
        )
        bestLast?.let { updateFromLocation(it) }
    }

    fun stopTracking() {
        runCatching { locationManager.removeUpdates(listener) }
        stopBarometer()
        _state.value = _state.value.copy(
            isTracking = false,
            statusMessage = if (sourceMode == LocationSourceMode.EXTERNAL_RTK_MOCK) "RTK GNSS nonaktif" else "GPS nonaktif"
        )
    }

    fun calibrateManualElevation(knownElevationMeters: Double) {
        if (sourceMode == LocationSourceMode.EXTERNAL_RTK_MOCK) return
        val reading = elevationCalibrator.calibrateManualElevation(knownElevationMeters)
        applyElevationReading(reading)
    }

    fun resetElevationToAutoGps() {
        if (sourceMode == LocationSourceMode.EXTERNAL_RTK_MOCK) return
        val reading = elevationCalibrator.resetToAutoGpsCalibration()
        applyElevationReading(reading)
    }

    private fun startBarometer() {
        val sensor = pressureSensor ?: return
        if (barometerRegistered) return
        runCatching {
            sensorManager?.registerListener(barometerListener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            barometerRegistered = true
        }
    }

    private fun stopBarometer() {
        if (!barometerRegistered) return
        runCatching { sensorManager?.unregisterListener(barometerListener) }
        barometerRegistered = false
    }

    private fun isLocationMock(loc: Location): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            loc.isMock
        } else {
            @Suppress("DEPRECATION")
            loc.isFromMockProvider
        }
    }

    private fun extractBestGpsAltitude(loc: Location): Double? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasMsl = runCatching { loc.hasMslAltitude() }.getOrDefault(false)
            if (hasMsl) {
                val msl = runCatching { loc.mslAltitudeMeters }.getOrNull()
                if (msl != null && msl.isFinite()) return msl
            }
        }
        return if (loc.hasAltitude() && loc.altitude.isFinite()) loc.altitude else null
    }

    private fun updateFromLocation(loc: Location) {
        val fromMock = isLocationMock(loc)
        val acc = if (loc.hasAccuracy()) loc.accuracy else null

        if (sourceMode == LocationSourceMode.EXTERNAL_RTK_MOCK) {
            // In External RTK GNSS mode, ONLY accept mock locations injected by the external RTK GNSS app
            // and use RTK's own elevation directly (never override with phone GPS or phone barometer).
            if (!fromMock) {
                if (!_state.value.isMockLocation) {
                    _state.value = _state.value.copy(
                        isTracking = true,
                        locationSourceMode = sourceMode,
                        statusMessage = "Menunggu Mock Location RTK GNSS..."
                    )
                }
                return
            }

            val rtkAlt = if (loc.hasAltitude() && loc.altitude.isFinite()) loc.altitude else extractBestGpsAltitude(loc)
            val accLabel = acc?.let {
                if (it < 1.0f) String.format(Locale.US, "±%.2f m", it) else String.format(Locale.US, "±%.1f m", it)
            } ?: ""

            _state.value = GpsLocationState(
                isTracking = true,
                locationSourceMode = LocationSourceMode.EXTERNAL_RTK_MOCK,
                isMockLocation = true,
                latitude = loc.latitude,
                longitude = loc.longitude,
                altitude = rtkAlt,
                rawGpsAltitude = rtkAlt,
                pressureHpa = null,
                hasBarometer = false,
                elevationSource = if (rtkAlt != null) ElevationSource.EXTERNAL_RTK else ElevationSource.NONE,
                accuracyMeters = acc,
                bearing = if (loc.hasBearing()) loc.bearing else null,
                provider = loc.provider ?: "RTK Mock",
                timestamp = loc.time,
                statusMessage = if (accLabel.isNotEmpty()) "RTK GNSS aktif ($accLabel)" else "RTK GNSS aktif"
            )
            return
        }

        if (sourceMode == LocationSourceMode.EXTERNAL_NTRIP_BT) {
            // In Built-in NTRIP/BT RTK mode, coordinates come directly from NtripGnssClient NMEA GGA/GST
            return
        }

        // Standard Phone GPS + Barometer fusion mode with Anti-Jump & Provider-Priority Filter
        val nowMs = System.currentTimeMillis()
        val provider = loc.provider ?: ""
        val isSatellite = provider == LocationManager.GPS_PROVIDER
        val isNetwork = provider == LocationManager.NETWORK_PROVIDER
        val accVal = acc ?: 50f

        // 1. Reject stale fixes (> 25s old) when we already have a fresh fix
        if (lastAcceptedTimeMs > 0L && loc.time > 0L && (nowMs - loc.time) > 25_000L) {
            return
        }

        // 2. Provider priority: never let coarse cell/Wi-Fi NETWORK_PROVIDER overwrite fresh satellite GPS fix
        if (isNetwork && (nowMs - lastGoodSatelliteTimeMs) < 15_000L && accVal > (lastAcceptedAccM * 1.35f).coerceAtLeast(18f)) {
            return
        }

        // 3. Reject severe accuracy degradation spikes (> 65m) when we recently had a solid fix (<= 22m)
        if (lastAcceptedLat != null && (nowMs - lastAcceptedTimeMs) < 35_000L && lastAcceptedAccM <= 22f && accVal > 65f) {
            return
        }

        // 4. Velocity-plausibility jump rejection (stops GPS glitches from throwing the blue dot far away)
        var outLat = loc.latitude
        var outLon = loc.longitude
        if (lastAcceptedLat != null && lastAcceptedLon != null && lastAcceptedTimeMs > 0L) {
            val dtSec = ((nowMs - lastAcceptedTimeMs).coerceAtLeast(200L)) / 1000.0
            val results = FloatArray(1)
            Location.distanceBetween(lastAcceptedLat!!, lastAcceptedLon!!, loc.latitude, loc.longitude, results)
            val distM = results[0].toDouble()
            val impliedSpeedMps = distM / dtSec

            val isSuspiciousJump = dtSec <= 12.0 && distM > 28.0 && impliedSpeedMps > 42.0 && accVal > 12f
            if (isSuspiciousJump && consecutiveOutliers < 2) {
                consecutiveOutliers++
                return
            }
            consecutiveOutliers = 0

            // Adaptive light EMA smoothing for stationary micro-jitter (only when moving < 3m with moderate accuracy)
            if (distM < 3.0 && accVal > 5f && dtSec < 6.0) {
                val alpha = if (isSatellite) 0.42 else 0.28
                outLat = lastAcceptedLat!! + (loc.latitude - lastAcceptedLat!!) * alpha
                outLon = lastAcceptedLon!! + (loc.longitude - lastAcceptedLon!!) * alpha
            }
        }

        lastAcceptedLat = outLat
        lastAcceptedLon = outLon
        lastAcceptedTimeMs = nowMs
        lastAcceptedAccM = accVal
        if (isSatellite && accVal <= 28f) {
            lastGoodSatelliteTimeMs = nowMs
        }

        val gpsAlt = extractBestGpsAltitude(loc)
        val elev = if (gpsAlt != null) {
            elevationCalibrator.onGpsAltitude(gpsAlt, acc)
        } else {
            elevationCalibrator.snapshot()
        }

        _state.value = GpsLocationState(
            isTracking = true,
            locationSourceMode = LocationSourceMode.PHONE_GPS,
            isMockLocation = fromMock,
            latitude = outLat,
            longitude = outLon,
            altitude = elev.elevationMeters,
            rawGpsAltitude = elev.rawGpsAltitudeMeters,
            pressureHpa = elev.pressureHpa,
            seaLevelPressureHpa = elev.seaLevelPressureHpa,
            hasBarometer = elev.hasBarometer,
            elevationSource = elev.source,
            accuracyMeters = acc,
            bearing = if (loc.hasBearing()) loc.bearing else null,
            speedMps = if (loc.hasSpeed()) loc.speed else null,
            provider = loc.provider,
            timestamp = nowMs,
            statusMessage = "GPS aktif (±${accVal.toInt()} m)"
        )
    }

    /**
     * Injects a live NMEA-0183 fix received from the built-in NTRIP / Bluetooth / TCP RTK rover client.
     */
    fun injectExternalNmeaFix(fix: NmeaGnssFix) {
        stopBarometer()
        sourceMode = LocationSourceMode.EXTERNAL_NTRIP_BT
        val acc = fix.hrmsMeters ?: when (fix.fixQuality) {
            RtkFixQuality.RTK_FIXED -> 0.015f
            RtkFixQuality.RTK_FLOAT -> 0.25f
            RtkFixQuality.DGPS -> 0.8f
            else -> 2.5f
        }
        val accLabel = if (acc < 1.0f) {
            String.format(Locale.US, "±%.1f cm", acc * 100f)
        } else {
            String.format(Locale.US, "±%.1f m", acc)
        }
        _state.value = GpsLocationState(
            isTracking = true,
            locationSourceMode = LocationSourceMode.EXTERNAL_NTRIP_BT,
            isMockLocation = true,
            latitude = fix.latitude,
            longitude = fix.longitude,
            altitude = fix.altitudeMeters,
            rawGpsAltitude = fix.altitudeMeters,
            pressureHpa = null,
            hasBarometer = false,
            elevationSource = if (fix.altitudeMeters != null) ElevationSource.EXTERNAL_RTK else ElevationSource.NONE,
            accuracyMeters = acc,
            bearing = fix.bearingDeg,
            speedMps = fix.speedMps,
            rtkFixQuality = fix.fixQuality,
            satelliteCount = fix.satellites,
            hdop = fix.hdop,
            hrmsMeters = fix.hrmsMeters,
            vrmsMeters = fix.vrmsMeters,
            rtkTilt = fix.tiltData ?: _state.value.rtkTilt,
            provider = "NTRIP/BT RTK",
            timestamp = fix.timestampMs,
            statusMessage = "${fix.fixQuality.shortBadge} ($accLabel • ${fix.satellites} sat)"
        )
    }

    private fun applyElevationReading(reading: ElevationReading) {
        if (sourceMode.isExternalRtk) return
        _state.value = _state.value.copy(
            altitude = reading.elevationMeters,
            rawGpsAltitude = reading.rawGpsAltitudeMeters,
            pressureHpa = reading.pressureHpa,
            seaLevelPressureHpa = reading.seaLevelPressureHpa,
            hasBarometer = reading.hasBarometer,
            elevationSource = reading.source
        )
    }
}
