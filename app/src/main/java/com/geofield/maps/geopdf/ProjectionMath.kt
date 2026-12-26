package com.geofield.maps.geopdf

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pure Kotlin geospatial projection & 2D coordinate transformation math:
 * - WGS84 <-> UTM (Transverse Mercator, Northern & Southern Hemispheres)
 * - WGS84 <-> Web Mercator (EPSG:3857)
 * - 2D Homography (3x3 projective transform + analytic inverse)
 * - 2D Affine transform (least-squares fit + inverse)
 */
object ProjectionMath {

    private const val WGS84_A = 6378137.0
    private const val WGS84_F = 1.0 / 298.257223563
    private const val WGS84_E2 = 2.0 * WGS84_F - WGS84_F * WGS84_F
    private const val WGS84_EP2 = WGS84_E2 / (1.0 - WGS84_E2)
    private const val UTM_K0 = 0.9996
    private const val MERCATOR_R = 6378137.0

    data class UtmCoordinate(
        val zone: Int,
        val isSouthern: Boolean,
        val band: Char,
        val easting: Double,
        val northing: Double
    )

    fun utmZoneForLongitude(lon: Double): Int {
        return (floor((lon + 180.0) / 6.0).toInt() % 60 + 60) % 60 + 1
    }

    fun utmBandForLatitude(lat: Double): Char {
        val bands = "CDEFGHJKLMNPQRSTUVWX"
        if (lat < -80.0 || lat > 84.0) return if (lat >= 0) 'N' else 'S'
        val idx = floor((lat + 80.0) / 8.0).toInt().coerceIn(0, bands.length - 1)
        return bands[idx]
    }

    /**
     * Converts WGS84 (lat, lon) to UTM (easting, northing) in the specified or auto-detected zone.
     */
    fun wgs84ToUtm(
        latDeg: Double,
        lonDeg: Double,
        forcedZone: Int? = null,
        forcedSouthern: Boolean? = null
    ): UtmCoordinate {
        val zone = forcedZone ?: utmZoneForLongitude(lonDeg)
        val isSouth = forcedSouthern ?: (latDeg < 0.0)
        val band = utmBandForLatitude(latDeg)

        val lat = Math.toRadians(latDeg)
        val lon = Math.toRadians(lonDeg)
        val lonOrigin = Math.toRadians((zone - 1) * 6.0 - 180.0 + 3.0)

        val sinLat = sin(lat)
        val cosLat = cos(lat)
        val tanLat = tan(lat)

        val n = WGS84_A / sqrt(1.0 - WGS84_E2 * sinLat * sinLat)
        val t = tanLat * tanLat
        val c = WGS84_EP2 * cosLat * cosLat
        val a = cosLat * (lon - lonOrigin)

        val e2 = WGS84_E2
        val e4 = e2 * e2
        val e6 = e4 * e2
        val m = WGS84_A * (
            (1.0 - e2 / 4.0 - 3.0 * e4 / 64.0 - 5.0 * e6 / 256.0) * lat -
                (3.0 * e2 / 8.0 + 3.0 * e4 / 32.0 + 45.0 * e6 / 1024.0) * sin(2.0 * lat) +
                (15.0 * e4 / 256.0 + 45.0 * e6 / 1024.0) * sin(4.0 * lat) -
                (35.0 * e6 / 3072.0) * sin(6.0 * lat)
            )

        val a2 = a * a
        val a3 = a2 * a
        val a4 = a2 * a2
        val a5 = a4 * a
        val a6 = a4 * a2

        val easting = UTM_K0 * n * (
            a +
                (1.0 - t + c) * a3 / 6.0 +
                (5.0 - 18.0 * t + t * t + 72.0 * c - 58.0 * WGS84_EP2) * a5 / 120.0
            ) + 500000.0

        var northing = UTM_K0 * (
            m + n * tanLat * (
                a2 / 2.0 +
                    (5.0 - t + 9.0 * c + 4.0 * c * c) * a4 / 24.0 +
                    (61.0 - 58.0 * t + t * t + 600.0 * c - 330.0 * WGS84_EP2) * a6 / 720.0
                )
            )

        if (isSouth) {
            northing += 10000000.0
        }

        return UtmCoordinate(zone, isSouth, band, easting, northing)
    }

    /**
     * Converts UTM (easting, northing, zone, isSouthern) back to WGS84 (lat, lon).
     */
    fun utmToWgs84(
        easting: Double,
        northing: Double,
        zone: Int,
        isSouthern: Boolean
    ): GeoPoint {
        val x = easting - 500000.0
        val y = if (isSouthern) northing - 10000000.0 else northing

        val e2 = WGS84_E2
        val e4 = e2 * e2
        val e6 = e4 * e2
        val e1 = (1.0 - sqrt(1.0 - e2)) / (1.0 + sqrt(1.0 - e2))

        val m = y / UTM_K0
        val mu = m / (WGS84_A * (1.0 - e2 / 4.0 - 3.0 * e4 / 64.0 - 5.0 * e6 / 256.0))

        val phi1 = mu +
            (3.0 * e1 / 2.0 - 27.0 * e1.pow(3) / 32.0) * sin(2.0 * mu) +
            (21.0 * e1 * e1 / 16.0 - 55.0 * e1.pow(4) / 32.0) * sin(4.0 * mu) +
            (151.0 * e1.pow(3) / 96.0) * sin(6.0 * mu) +
            (1097.0 * e1.pow(4) / 512.0) * sin(8.0 * mu)

        val sinPhi1 = sin(phi1)
        val cosPhi1 = cos(phi1)
        val tanPhi1 = tan(phi1)

        val n1 = WGS84_A / sqrt(1.0 - e2 * sinPhi1 * sinPhi1)
        val t1 = tanPhi1 * tanPhi1
        val c1 = WGS84_EP2 * cosPhi1 * cosPhi1
        val r1 = WGS84_A * (1.0 - e2) / (1.0 - e2 * sinPhi1 * sinPhi1).pow(1.5)
        val d = x / (n1 * UTM_K0)

        val d2 = d * d
        val d3 = d2 * d
        val d4 = d2 * d2
        val d5 = d4 * d
        val d6 = d4 * d2

        val latRad = phi1 - (n1 * tanPhi1 / r1) * (
            d2 / 2.0 -
                (5.0 + 3.0 * t1 + 10.0 * c1 - 4.0 * c1 * c1 - 9.0 * WGS84_EP2) * d4 / 24.0 +
                (61.0 + 90.0 * t1 + 298.0 * c1 + 45.0 * t1 * t1 - 252.0 * WGS84_EP2 - 3.0 * c1 * c1) * d6 / 720.0
            )

        val lonOrigin = Math.toRadians((zone - 1) * 6.0 - 180.0 + 3.0)
        val lonRad = lonOrigin + (
            d -
                (1.0 + 2.0 * t1 + c1) * d3 / 6.0 +
                (5.0 - 2.0 * c1 + 28.0 * t1 - 3.0 * c1 * c1 + 8.0 * WGS84_EP2 + 24.0 * t1 * t1) * d5 / 120.0
            ) / cosPhi1

        return GeoPoint(Math.toDegrees(latRad), Math.toDegrees(lonRad))
    }

    /**
     * WGS84 (lat, lon) -> Web Mercator EPSG:3857 (x, y) in meters.
     */
    fun wgs84ToWebMercator(latDeg: Double, lonDeg: Double): Pair<Double, Double> {
        val clampedLat = latDeg.coerceIn(-85.05112878, 85.05112878)
        val x = MERCATOR_R * Math.toRadians(lonDeg)
        val y = MERCATOR_R * ln(tan(PI / 4.0 + Math.toRadians(clampedLat) / 2.0))
        return x to y
    }

    /**
     * Web Mercator EPSG:3857 (x, y) -> WGS84 (lat, lon).
     */
    fun webMercatorToWgs84(x: Double, y: Double): GeoPoint {
        val lon = Math.toDegrees(x / MERCATOR_R)
        val lat = Math.toDegrees(2.0 * atan(exp(y / MERCATOR_R)) - PI / 2.0)
        return GeoPoint(lat, lon)
    }

    /**
     * 3x3 Projective Homography matrix mapping (x, y) -> (x', y').
     * Stored row-major as 9 doubles [h00, h01, h02, h10, h11, h12, h20, h21, h22].
     */
    data class Homography2D(val m: DoubleArray) {
        init {
            require(m.size == 9) { "Homography requires 9 elements" }
        }

        fun transform(x: Double, y: Double): Pair<Double, Double>? {
            val w = m[6] * x + m[7] * y + m[8]
            if (abs(w) < 1e-12) return null
            val nx = (m[0] * x + m[1] * y + m[2]) / w
            val ny = (m[3] * x + m[4] * y + m[5]) / w
            if (!nx.isFinite() || !ny.isFinite()) return null
            return nx to ny
        }

        fun invert(): Homography2D? {
            val a = m[0]; val b = m[1]; val c = m[2]
            val d = m[3]; val e = m[4]; val f = m[5]
            val g = m[6]; val h = m[7]; val i = m[8]

            val c00 = e * i - f * h
            val c01 = -(d * i - f * g)
            val c02 = d * h - e * g
            val c10 = -(b * i - c * h)
            val c11 = a * i - c * g
            val c12 = -(a * h - b * g)
            val c20 = b * f - c * e
            val c21 = -(a * f - c * d)
            val c22 = a * e - b * d

            val det = a * c00 + b * c01 + c * c02
            if (abs(det) < 1e-18) return null

            val inv = doubleArrayOf(
                c00 / det, c10 / det, c20 / det,
                c01 / det, c11 / det, c21 / det,
                c02 / det, c12 / det, c22 / det
            )
            // Normalize so inv[8] == 1 if possible
            val scale = if (abs(inv[8]) > 1e-12) inv[8] else 1.0
            for (k in 0..8) inv[k] /= scale
            return Homography2D(inv)
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Homography2D) return false
            return m.contentEquals(other.m)
        }

        override fun hashCode(): Int = m.contentHashCode()

        companion object {
            /**
             * Computes a 2D projective homography (exact for 4 points, least-squares for >4)
             * with Hartley coordinate normalization for numerical stability across large UTM values.
             */
            fun fit(
                src: List<Pair<Double, Double>>,
                dst: List<Pair<Double, Double>>
            ): Homography2D? {
                if (src.size < 4 || src.size != dst.size) {
                    return fitAffine(src, dst)
                }

                // Normalize src and dst coordinates for numerical stability
                val (normSrc, tSrc) = normalizePoints(src)
                val (normDst, tDst) = normalizePoints(dst)

                // Build normal equations A^T * A * h = A^T * b (8 unknowns, h8 = 1)
                val ata = Array(8) { DoubleArray(8) }
                val atb = DoubleArray(8)

                for (k in normSrc.indices) {
                    val (x, y) = normSrc[k]
                    val (u, v) = normDst[k]

                    val row1 = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y)
                    val row2 = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y)

                    for (r in 0 until 8) {
                        atb[r] += row1[r] * u + row2[r] * v
                        for (c in 0 until 8) {
                            ata[r][c] += row1[r] * row1[c] + row2[r] * row2[c]
                        }
                    }
                }

                val h = solveLinearSystem(ata, atb) ?: return fitAffine(src, dst)
                val hNorm = doubleArrayOf(
                    h[0], h[1], h[2],
                    h[3], h[4], h[5],
                    h[6], h[7], 1.0
                )

                // Denormalize: H = T_dst^-1 * H_norm * T_src
                val tDstInv = Homography2D(tDst).invert()?.m ?: return null
                val temp = multiply3x3(tDstInv, hNorm)
                val result = multiply3x3(temp, tSrc)
                val s = if (abs(result[8]) > 1e-12) result[8] else 1.0
                for (i in 0..8) result[i] /= s
                return Homography2D(result)
            }

            /**
             * Fits an affine transform (stored as a 3x3 Homography with bottom row [0, 0, 1]).
             * Supports 2 points (axis-aligned scale+translate) or 3+ points (full least-squares affine).
             */
            fun fitAffine(
                src: List<Pair<Double, Double>>,
                dst: List<Pair<Double, Double>>
            ): Homography2D? {
                if (src.size < 2 || src.size != dst.size) return null
                if (src.size == 2) {
                    val dx = src[1].first - src[0].first
                    val dy = src[1].second - src[0].second
                    val du = dst[1].first - dst[0].first
                    val dv = dst[1].second - dst[0].second
                    if (abs(dx) < 1e-12 || abs(dy) < 1e-12) return null
                    val sx = du / dx
                    val sy = dv / dy
                    val tx = dst[0].first - sx * src[0].first
                    val ty = dst[0].second - sy * src[0].second
                    return Homography2D(doubleArrayOf(sx, 0.0, tx, 0.0, sy, ty, 0.0, 0.0, 1.0))
                }

                // Least squares for u = a*x + b*y + c and v = d*x + e*y + f
                val (normSrc, tSrc) = normalizePoints(src)
                val (normDst, tDst) = normalizePoints(dst)

                val ata = Array(3) { DoubleArray(3) }
                val atbu = DoubleArray(3)
                val atbv = DoubleArray(3)

                for (k in normSrc.indices) {
                    val row = doubleArrayOf(normSrc[k].first, normSrc[k].second, 1.0)
                    val u = normDst[k].first
                    val v = normDst[k].second
                    for (r in 0 until 3) {
                        atbu[r] += row[r] * u
                        atbv[r] += row[r] * v
                        for (c in 0 until 3) {
                            ata[r][c] += row[r] * row[c]
                        }
                    }
                }

                val px = solveLinearSystem(ata.map { it.clone() }.toTypedArray(), atbu) ?: return null
                val py = solveLinearSystem(ata.map { it.clone() }.toTypedArray(), atbv) ?: return null

                val hNorm = doubleArrayOf(
                    px[0], px[1], px[2],
                    py[0], py[1], py[2],
                    0.0, 0.0, 1.0
                )
                val tDstInv = Homography2D(tDst).invert()?.m ?: return null
                val result = multiply3x3(multiply3x3(tDstInv, hNorm), tSrc)
                val s = if (abs(result[8]) > 1e-12) result[8] else 1.0
                for (i in 0..8) result[i] /= s
                return Homography2D(result)
            }

            fun fromAffineMatrix(a: Double, b: Double, c: Double, d: Double, e: Double, f: Double): Homography2D {
                // Standard PDF CTM: x' = a*x + c*y + e, y' = b*x + d*y + f
                return Homography2D(doubleArrayOf(a, c, e, b, d, f, 0.0, 0.0, 1.0))
            }
        }
    }

    private fun normalizePoints(
        pts: List<Pair<Double, Double>>
    ): Pair<List<Pair<Double, Double>>, DoubleArray> {
        val cx = pts.map { it.first }.average()
        val cy = pts.map { it.second }.average()
        val avgDist = pts.map { (x, y) ->
            val dx = x - cx
            val dy = y - cy
            sqrt(dx * dx + dy * dy)
        }.average()
        val scale = if (avgDist > 1e-12) sqrt(2.0) / avgDist else 1.0
        val normalized = pts.map { (x, y) -> ((x - cx) * scale) to ((y - cy) * scale) }
        val t = doubleArrayOf(
            scale, 0.0, -scale * cx,
            0.0, scale, -scale * cy,
            0.0, 0.0, 1.0
        )
        return normalized to t
    }

    private fun multiply3x3(a: DoubleArray, b: DoubleArray): DoubleArray {
        val out = DoubleArray(9)
        for (r in 0..2) {
            for (c in 0..2) {
                out[r * 3 + c] =
                    a[r * 3 + 0] * b[0 * 3 + c] +
                    a[r * 3 + 1] * b[1 * 3 + c] +
                    a[r * 3 + 2] * b[2 * 3 + c]
            }
        }
        return out
    }

    private fun solveLinearSystem(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        val aug = Array(n) { r -> DoubleArray(n + 1) { c -> if (c < n) a[r][c] else b[r] } }

        for (col in 0 until n) {
            var pivotRow = col
            var maxVal = abs(aug[col][col])
            for (r in col + 1 until n) {
                val v = abs(aug[r][col])
                if (v > maxVal) {
                    maxVal = v
                    pivotRow = r
                }
            }
            if (maxVal < 1e-14) return null
            if (pivotRow != col) {
                val tmp = aug[col]
                aug[col] = aug[pivotRow]
                aug[pivotRow] = tmp
            }
            val pivot = aug[col][col]
            for (c in col..n) aug[col][c] /= pivot

            for (r in 0 until n) {
                if (r != col) {
                    val factor = aug[r][col]
                    if (factor != 0.0) {
                        for (c in col..n) {
                            aug[r][c] -= factor * aug[col][c]
                        }
                    }
                }
            }
        }
        return DoubleArray(n) { r -> aug[r][n] }
    }
}
