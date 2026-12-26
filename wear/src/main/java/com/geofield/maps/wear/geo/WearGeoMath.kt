package com.geofield.maps.wear.geo

import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class WearUtmResult(
    val zone: Int,
    val isSouthern: Boolean,
    val easting: Double,
    val northing: Double
) {
    val zoneLabel: String get() = "$zone${if (isSouthern) "S" else "N"}"
}

/**
 * Self-contained WGS84 / UTM Indonesia (46N-54S) & navigation math for Wear OS.
 */
object WearGeoMath {
    private const val WGS84_A = 6378137.0
    private const val WGS84_F = 1.0 / 298.257223563
    private const val WGS84_E2 = WGS84_F * (2.0 - WGS84_F)
    private const val WGS84_EP2 = WGS84_E2 / (1.0 - WGS84_E2)
    private const val UTM_K0 = 0.9996
    private const val EARTH_RADIUS_M = 6371008.8

    /**
     * Parses an Indonesia UTM Zone ID such as "AUTO", "51S", "50N".
     * Returns Pair(zoneNumber?, isSouthern?).
     */
    fun parseZoneId(zoneId: String?): Pair<Int?, Boolean?> {
        val clean = zoneId?.trim()?.uppercase(Locale.US) ?: return null to null
        if (clean.isBlank() || clean == "AUTO") return null to null
        val hemi = clean.lastOrNull() ?: return null to null
        val num = clean.dropLast(1).toIntOrNull() ?: return null to null
        if (num !in 1..60) return null to null
        return when (hemi) {
            'S' -> num to true
            'N' -> num to false
            else -> null to null
        }
    }

    fun wgs84ToUtm(
        latDeg: Double,
        lonDeg: Double,
        zoneId: String? = "AUTO"
    ): WearUtmResult {
        val (forcedZone, forcedSouthern) = parseZoneId(zoneId)
        val zone = forcedZone ?: (floor((lonDeg + 180.0) / 6.0).toInt() + 1).coerceIn(1, 60)
        val isSouthern = forcedSouthern ?: (latDeg < 0.0)

        val latRad = Math.toRadians(latDeg)
        val lonRad = Math.toRadians(lonDeg)
        val lonOriginRad = Math.toRadians(((zone - 1) * 6 - 180 + 3).toDouble())

        val sinLat = sin(latRad)
        val cosLat = cos(latRad)
        val tanLat = tan(latRad)

        val n = WGS84_A / sqrt(1.0 - WGS84_E2 * sinLat * sinLat)
        val t = tanLat * tanLat
        val c = WGS84_EP2 * cosLat * cosLat
        val a = cosLat * (lonRad - lonOriginRad)

        val e4 = WGS84_E2 * WGS84_E2
        val e6 = e4 * WGS84_E2
        val m = WGS84_A * (
            (1.0 - WGS84_E2 / 4.0 - 3.0 * e4 / 64.0 - 5.0 * e6 / 256.0) * latRad -
                (3.0 * WGS84_E2 / 8.0 + 3.0 * e4 / 32.0 + 45.0 * e6 / 1024.0) * sin(2.0 * latRad) +
                (15.0 * e4 / 256.0 + 45.0 * e6 / 1024.0) * sin(4.0 * latRad) -
                (35.0 * e6 / 3072.0) * sin(6.0 * latRad)
            )

        val easting = UTM_K0 * n * (
            a + (1.0 - t + c) * a * a * a / 6.0 +
                (5.0 - 18.0 * t + t * t + 72.0 * c - 58.0 * WGS84_EP2) * a * a * a * a * a / 120.0
            ) + 500000.0

        var northing = UTM_K0 * (
            m + n * tanLat * (
                a * a / 2.0 +
                    (5.0 - t + 9.0 * c + 4.0 * c * c) * a * a * a * a / 24.0 +
                    (61.0 - 58.0 * t + t * t + 600.0 * c - 330.0 * WGS84_EP2) * a * a * a * a * a * a / 720.0
                )
            )
        if (isSouthern) {
            northing += 10000000.0
        }

        return WearUtmResult(zone = zone, isSouthern = isSouthern, easting = easting, northing = northing)
    }

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val sinDLat = sin(dLat / 2.0)
        val sinDLon = sin(dLon / 2.0)
        val h = sinDLat * sinDLat + cos(rLat1) * cos(rLat2) * sinDLon * sinDLon
        val c = 2.0 * atan2(sqrt(h), sqrt((1.0 - h).coerceAtLeast(0.0)))
        return EARTH_RADIUS_M * c
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val dLon = Math.toRadians(lon2 - lon1)
        val y = sin(dLon) * cos(rLat2)
        val x = cos(rLat1) * sin(rLat2) - sin(rLat1) * cos(rLat2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun cardinalDirection(bearingDeg: Double): String {
        val dirs = arrayOf("U", "TL", "T", "TG", "S", "BD", "B", "BL")
        val idx = (((bearingDeg + 22.5) % 360.0) / 45.0).toInt() and 7
        return dirs[idx]
    }

    fun formatDistance(meters: Double): String = when {
        meters < 1000.0 -> String.format(Locale.US, "%.0f m", meters)
        meters < 10000.0 -> String.format(Locale.US, "%.2f km", meters / 1000.0)
        else -> String.format(Locale.US, "%.1f km", meters / 1000.0)
    }

    fun formatUtmLines(lat: Double, lon: Double, zoneId: String?): Pair<String, String> {
        val u = wgs84ToUtm(lat, lon, zoneId)
        val line1 = "UTM ${u.zoneLabel}"
        val line2 = String.format(Locale.US, "%.0fE  %.0fN", u.easting, u.northing)
        return line1 to line2
    }

    fun formatDecimalLines(lat: Double, lon: Double): Pair<String, String> {
        val latStr = String.format(Locale.US, "%.5f° %s", abs(lat), if (lat >= 0) "N" else "S")
        val lonStr = String.format(Locale.US, "%.5f° %s", abs(lon), if (lon >= 0) "E" else "W")
        return latStr to lonStr
    }
}
