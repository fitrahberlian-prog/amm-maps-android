package com.geofield.maps.wear.geo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

/**
 * 2D affine transform between WGS84 (lat, lon) and normalized GeoPDF page coordinates (0..1),
 * fitted from 3 viewport reference anchors synced from the smartphone.
 */
data class WearGeoPdfAffine(
    val x0: Double, val y0: Double, val lat0: Double, val lon0: Double,
    val x1: Double, val y1: Double, val lat1: Double, val lon1: Double,
    val x2: Double, val y2: Double, val lat2: Double, val lon2: Double
) {
    // Vectors from anchor 0 in geographic space
    private val dLon1 = lon1 - lon0
    private val dLat1 = lat1 - lat0
    private val dLon2 = lon2 - lon0
    private val dLat2 = lat2 - lat0
    private val geoDet = dLon1 * dLat2 - dLon2 * dLat1

    // Vectors from anchor 0 in page space
    private val dX1 = x1 - x0
    private val dY1 = y1 - y0
    private val dX2 = x2 - x0
    private val dY2 = y2 - y0
    private val pageDet = dX1 * dY2 - dX2 * dY1

    fun geoToPage(lat: Double, lon: Double): Pair<Double, Double>? {
        if (abs(geoDet) < 1e-14) return null
        val dl = lon - lon0
        val dp = lat - lat0
        val u = (dl * dLat2 - dLon2 * dp) / geoDet
        val v = (dLon1 * dp - dl * dLat1) / geoDet
        val px = x0 + u * dX1 + v * dX2
        val py = y0 + u * dY1 + v * dY2
        if (!px.isFinite() || !py.isFinite()) return null
        return px to py
    }

    fun pageToGeo(px: Double, py: Double): Pair<Double, Double>? {
        if (abs(pageDet) < 1e-14) return null
        val dx = px - x0
        val dy = py - y0
        val u = (dx * dY2 - dX2 * dy) / pageDet
        val v = (dX1 * dy - dx * dY1) / pageDet
        val lon = lon0 + u * dLon1 + v * dLon2
        val lat = lat0 + u * dLat1 + v * dLat2
        if (!lat.isFinite() || !lon.isFinite()) return null
        return lat to lon
    }
}

/**
 * Web Mercator slippy-map projection math for OpenStreetMap tiles on Wear OS.
 */
object WearMercator {
    const val TILE_SIZE = 256.0
    private const val MAX_LAT = 85.05112878

    fun latLonToWorldPx(lat: Double, lon: Double, zoom: Double): Pair<Double, Double> {
        val clampedLat = lat.coerceIn(-MAX_LAT, MAX_LAT)
        val scale = TILE_SIZE * 2.0.pow(zoom)
        val x = ((lon + 180.0) / 360.0) * scale
        val latRad = Math.toRadians(clampedLat)
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * scale
        return x to y
    }

    fun worldPxToLatLon(wx: Double, wy: Double, zoom: Double): Pair<Double, Double> {
        val scale = TILE_SIZE * 2.0.pow(zoom)
        val lon = (wx / scale) * 360.0 - 180.0
        val n = PI - 2.0 * PI * (wy / scale)
        val lat = Math.toDegrees(atan(sinh(n)))
        return lat.coerceIn(-MAX_LAT, MAX_LAT) to ((lon + 540.0) % 360.0 - 180.0)
    }
}
