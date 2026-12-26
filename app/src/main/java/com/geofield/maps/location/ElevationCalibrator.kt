package com.geofield.maps.location

import kotlin.math.pow

enum class ElevationSource(val shortLabel: String, val detailLabel: String) {
    NONE("-", "Belum ada data elevasi"),
    GPS_ONLY("GPS", "GPS (tanpa barometer)"),
    BARO_UNCALIBRATED("Baro", "Barometer (menunggu kalibrasi GPS)"),
    GPS_BARO_CALIBRATED("GPS+Baro", "GPS + Barometer terkalibrasi otomatis"),
    MANUAL_BARO_CALIBRATED("BM+Baro", "Barometer terkalibrasi manual (BM)"),
    EXTERNAL_RTK("RTK GNSS", "Elevasi langsung dari alat eksternal (RTK GNSS / Mock Location)")
}

data class ElevationReading(
    val elevationMeters: Double? = null,
    val rawGpsAltitudeMeters: Double? = null,
    val pressureHpa: Float? = null,
    val seaLevelPressureHpa: Double = STANDARD_SEA_LEVEL_HPA,
    val hasBarometer: Boolean = false,
    val source: ElevationSource = ElevationSource.NONE
) {
    companion object {
        const val STANDARD_SEA_LEVEL_HPA = 1013.25
    }
}

/**
 * Complementary GPS + Barometer altimeter fusion engine.
 * - Uses hardware barometer (Sensor.TYPE_PRESSURE) when available for smooth, responsive elevation tracking.
 * - Continuously auto-calibrates sea-level reference pressure (QNH / P0) against accurate GPS altitude fixes
 *   so weather pressure drift is eliminated while short-term bench/slope changes stay precise.
 * - Gracefully falls back to GPS altitude on devices without a barometer sensor.
 * - Supports optional manual Benchmark (BM) calibration for mining/survey workflows.
 */
class ElevationCalibrator(val hasBarometer: Boolean) {

    private var smoothedPressureHpa: Double? = null
    private var seaLevelPressureHpa: Double = ElevationReading.STANDARD_SEA_LEVEL_HPA
    private var lastGpsAltitude: Double? = null
    private var isGpsCalibrated: Boolean = false
    private var isManualCalibrated: Boolean = false

    @Synchronized
    fun onPressureReading(pressureHpa: Float): ElevationReading {
        if (!hasBarometer || !pressureHpa.isFinite() || pressureHpa !in 300f..1200f) {
            return snapshot()
        }
        val prev = smoothedPressureHpa
        val smoothed = if (prev == null) {
            pressureHpa.toDouble()
        } else {
            prev * (1.0 - PRESSURE_SMOOTH_ALPHA) + pressureHpa.toDouble() * PRESSURE_SMOOTH_ALPHA
        }
        smoothedPressureHpa = smoothed

        // If GPS altitude arrived before barometer warmed up, lock calibration immediately
        val gpsAlt = lastGpsAltitude
        if (!isGpsCalibrated && !isManualCalibrated && gpsAlt != null) {
            val targetP0 = computeSeaLevelPressure(smoothed, gpsAlt)
            if (targetP0 != null) {
                seaLevelPressureHpa = targetP0
                isGpsCalibrated = true
            }
        }
        return snapshot()
    }

    @Synchronized
    fun onGpsAltitude(altitudeMeters: Double, horizontalAccuracyMeters: Float?): ElevationReading {
        if (!altitudeMeters.isFinite()) return snapshot()
        lastGpsAltitude = altitudeMeters

        val p = smoothedPressureHpa
        if (hasBarometer && p != null && !isManualCalibrated) {
            val acc = horizontalAccuracyMeters ?: 25f
            val targetP0 = computeSeaLevelPressure(p, altitudeMeters)
            if (targetP0 != null) {
                if (!isGpsCalibrated) {
                    // Initial lock: snap immediately to GPS reference
                    seaLevelPressureHpa = targetP0
                    isGpsCalibrated = true
                } else if (acc <= 45f) {
                    // Gentle complementary blend to track slow weather pressure drift
                    val alpha = when {
                        acc <= 12f -> 0.14
                        acc <= 25f -> 0.08
                        else -> 0.04
                    }
                    seaLevelPressureHpa = seaLevelPressureHpa * (1.0 - alpha) + targetP0 * alpha
                }
            }
        }
        return snapshot()
    }

    @Synchronized
    fun calibrateManualElevation(knownElevationMeters: Double): ElevationReading {
        if (!knownElevationMeters.isFinite()) return snapshot()
        val p = smoothedPressureHpa
        if (hasBarometer && p != null) {
            val targetP0 = computeSeaLevelPressure(p, knownElevationMeters)
            if (targetP0 != null) {
                seaLevelPressureHpa = targetP0
                isManualCalibrated = true
                isGpsCalibrated = false
            }
        } else {
            lastGpsAltitude = knownElevationMeters
        }
        return snapshot()
    }

    @Synchronized
    fun resetToAutoGpsCalibration(): ElevationReading {
        isManualCalibrated = false
        isGpsCalibrated = false
        seaLevelPressureHpa = ElevationReading.STANDARD_SEA_LEVEL_HPA
        val p = smoothedPressureHpa
        val gpsAlt = lastGpsAltitude
        if (hasBarometer && p != null && gpsAlt != null) {
            computeSeaLevelPressure(p, gpsAlt)?.let { targetP0 ->
                seaLevelPressureHpa = targetP0
                isGpsCalibrated = true
            }
        }
        return snapshot()
    }

    @Synchronized
    fun snapshot(): ElevationReading {
        val p = smoothedPressureHpa
        val gpsAlt = lastGpsAltitude
        return when {
            hasBarometer && p != null && isManualCalibrated -> ElevationReading(
                elevationMeters = pressureToAltitude(p, seaLevelPressureHpa),
                rawGpsAltitudeMeters = gpsAlt,
                pressureHpa = p.toFloat(),
                seaLevelPressureHpa = seaLevelPressureHpa,
                hasBarometer = true,
                source = ElevationSource.MANUAL_BARO_CALIBRATED
            )
            hasBarometer && p != null && isGpsCalibrated -> ElevationReading(
                elevationMeters = pressureToAltitude(p, seaLevelPressureHpa),
                rawGpsAltitudeMeters = gpsAlt,
                pressureHpa = p.toFloat(),
                seaLevelPressureHpa = seaLevelPressureHpa,
                hasBarometer = true,
                source = ElevationSource.GPS_BARO_CALIBRATED
            )
            gpsAlt != null -> ElevationReading(
                elevationMeters = gpsAlt,
                rawGpsAltitudeMeters = gpsAlt,
                pressureHpa = p?.toFloat(),
                seaLevelPressureHpa = seaLevelPressureHpa,
                hasBarometer = hasBarometer,
                source = ElevationSource.GPS_ONLY
            )
            hasBarometer && p != null -> ElevationReading(
                elevationMeters = pressureToAltitude(p, seaLevelPressureHpa),
                rawGpsAltitudeMeters = null,
                pressureHpa = p.toFloat(),
                seaLevelPressureHpa = seaLevelPressureHpa,
                hasBarometer = true,
                source = ElevationSource.BARO_UNCALIBRATED
            )
            else -> ElevationReading(
                hasBarometer = hasBarometer,
                seaLevelPressureHpa = seaLevelPressureHpa,
                source = ElevationSource.NONE
            )
        }
    }

    companion object {
        private const val PRESSURE_SMOOTH_ALPHA = 0.22
        private const val BARO_SCALE_METERS = 44330.0
        private const val BARO_EXPONENT = 5.255

        fun pressureToAltitude(pressureHpa: Double, seaLevelHpa: Double): Double {
            if (pressureHpa <= 0.0 || seaLevelHpa <= 0.0) return 0.0
            return BARO_SCALE_METERS * (1.0 - (pressureHpa / seaLevelHpa).pow(1.0 / BARO_EXPONENT))
        }

        fun computeSeaLevelPressure(pressureHpa: Double, altitudeMeters: Double): Double? {
            if (pressureHpa <= 0.0 || altitudeMeters !in -500.0..12000.0) return null
            val ratio = 1.0 - (altitudeMeters / BARO_SCALE_METERS)
            if (ratio <= 0.1) return null
            val p0 = pressureHpa / ratio.pow(BARO_EXPONENT)
            return if (p0.isFinite() && p0 in 800.0..1200.0) p0 else null
        }
    }
}
