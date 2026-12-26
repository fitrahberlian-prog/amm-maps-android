package com.geofield.maps.wear.geo

import kotlin.math.pow

enum class WearElevationSource(val shortLabel: String) {
    NONE("-"),
    GPS_ONLY("GPS"),
    BARO_RAW("Baro"),
    GPS_BARO("GPS+Baro")
}

data class WearElevationSnapshot(
    val elevationMeters: Double? = null,
    val rawGpsAltitudeMeters: Double? = null,
    val pressureHpa: Float? = null,
    val hasBarometer: Boolean = false,
    val source: WearElevationSource = WearElevationSource.NONE
)

/**
 * Lightweight GPS + Barometer elevation fusion for Wear OS smartwatch.
 * Uses the watch's own GPS altitude + hardware barometer (Sensor.TYPE_PRESSURE) when available.
 */
class WearElevationCalibrator(val hasBarometer: Boolean) {

    private var smoothedPressureHpa: Double? = null
    private var seaLevelPressureHpa: Double = 1013.25
    private var lastGpsAltitude: Double? = null
    private var isGpsCalibrated: Boolean = false

    @Synchronized
    fun onPressureReading(pressureHpa: Float): WearElevationSnapshot {
        if (!hasBarometer || !pressureHpa.isFinite() || pressureHpa !in 300f..1200f) {
            return snapshot()
        }
        val prev = smoothedPressureHpa
        val smoothed = if (prev == null) pressureHpa.toDouble() else prev * 0.78 + pressureHpa.toDouble() * 0.22
        smoothedPressureHpa = smoothed

        val gpsAlt = lastGpsAltitude
        if (!isGpsCalibrated && gpsAlt != null) {
            computeSeaLevelPressure(smoothed, gpsAlt)?.let { targetP0 ->
                seaLevelPressureHpa = targetP0
                isGpsCalibrated = true
            }
        }
        return snapshot()
    }

    @Synchronized
    fun onGpsAltitude(altitudeMeters: Double, horizontalAccuracyMeters: Float): WearElevationSnapshot {
        if (!altitudeMeters.isFinite()) return snapshot()
        lastGpsAltitude = altitudeMeters

        val p = smoothedPressureHpa
        if (hasBarometer && p != null) {
            val targetP0 = computeSeaLevelPressure(p, altitudeMeters)
            if (targetP0 != null) {
                if (!isGpsCalibrated) {
                    seaLevelPressureHpa = targetP0
                    isGpsCalibrated = true
                } else if (horizontalAccuracyMeters <= 45f) {
                    val alpha = if (horizontalAccuracyMeters <= 15f) 0.14 else 0.07
                    seaLevelPressureHpa = seaLevelPressureHpa * (1.0 - alpha) + targetP0 * alpha
                }
            }
        }
        return snapshot()
    }

    @Synchronized
    fun snapshot(): WearElevationSnapshot {
        val p = smoothedPressureHpa
        val gpsAlt = lastGpsAltitude
        return when {
            hasBarometer && p != null && isGpsCalibrated -> WearElevationSnapshot(
                elevationMeters = pressureToAltitude(p, seaLevelPressureHpa),
                rawGpsAltitudeMeters = gpsAlt,
                pressureHpa = p.toFloat(),
                hasBarometer = true,
                source = WearElevationSource.GPS_BARO
            )
            gpsAlt != null -> WearElevationSnapshot(
                elevationMeters = gpsAlt,
                rawGpsAltitudeMeters = gpsAlt,
                pressureHpa = p?.toFloat(),
                hasBarometer = hasBarometer,
                source = WearElevationSource.GPS_ONLY
            )
            hasBarometer && p != null -> WearElevationSnapshot(
                elevationMeters = pressureToAltitude(p, seaLevelPressureHpa),
                rawGpsAltitudeMeters = null,
                pressureHpa = p.toFloat(),
                hasBarometer = true,
                source = WearElevationSource.BARO_RAW
            )
            else -> WearElevationSnapshot(hasBarometer = hasBarometer)
        }
    }

    companion object {
        private const val BARO_SCALE = 44330.0
        private const val BARO_EXP = 5.255

        fun pressureToAltitude(pressureHpa: Double, seaLevelHpa: Double): Double {
            if (pressureHpa <= 0.0 || seaLevelHpa <= 0.0) return 0.0
            return BARO_SCALE * (1.0 - (pressureHpa / seaLevelHpa).pow(1.0 / BARO_EXP))
        }

        fun computeSeaLevelPressure(pressureHpa: Double, altitudeMeters: Double): Double? {
            if (pressureHpa <= 0.0 || altitudeMeters !in -500.0..12000.0) return null
            val ratio = 1.0 - (altitudeMeters / BARO_SCALE)
            if (ratio <= 0.1) return null
            val p0 = pressureHpa / ratio.pow(BARO_EXP)
            return if (p0.isFinite() && p0 in 800.0..1200.0) p0 else null
        }
    }
}
