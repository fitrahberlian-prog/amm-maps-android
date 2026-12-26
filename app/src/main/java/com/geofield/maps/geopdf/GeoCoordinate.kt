package com.geofield.maps.geopdf

import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geographic coordinate in WGS84 degrees.
 */
data class GeoPoint(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double? = null
)

/**
 * Normalized position on a rendered PDF page image:
 * (0.0, 0.0) = top-left corner of the rendered page
 * (1.0, 1.0) = bottom-right corner of the rendered page
 */
data class PagePoint(
    val x: Double,
    val y: Double
)

data class NormalizedRect(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double
) {
    fun contains(p: PagePoint, margin: Double = 0.02): Boolean {
        return p.x in (left - margin)..(right + margin) &&
            p.y in (top - margin)..(bottom + margin)
    }

    val width: Double get() = abs(right - left)
    val height: Double get() = abs(bottom - top)
    val area: Double get() = width * height
}

enum class CoordFormat(val label: String) {
    UTM("WGS 84 / UTM"),
    DECIMAL("DD (Desimal)"),
    DMS("DMS (Derajat)")
}

/**
 * All WGS 1984 UTM Zones covering Indonesia (Zones 46N through 54S) plus Auto detection.
 */
data class IndonesiaUtmZone(
    val id: String,
    val zone: Int?,          // null = Auto detect from longitude
    val isSouthern: Boolean?, // null = Auto detect from latitude
    val epsg: Int?,
    val label: String,
    val regionHint: String
) {
    val shortCode: String
        get() = if (zone == null || isSouthern == null) "Auto" else "$zone${if (isSouthern) "S" else "N"}"
}

object IndonesiaUtmCatalog {
    val AUTO = IndonesiaUtmZone(
        id = "AUTO",
        zone = null,
        isSouthern = null,
        epsg = null,
        label = "Otomatis (Sesuai Lokasi)",
        regionHint = "Deteksi otomatis zona 46N–54S"
    )

    val allZones: List<IndonesiaUtmZone> = listOf(
        AUTO,
        IndonesiaUtmZone("46N", 46, false, 32646, "WGS 1984 / UTM Zone 46N", "Aceh, Sabang (EPSG:32646)"),
        IndonesiaUtmZone("46S", 46, true, 32746, "WGS 1984 / UTM Zone 46S", "Mentawai Barat (EPSG:32746)"),
        IndonesiaUtmZone("47N", 47, false, 32647, "WGS 1984 / UTM Zone 47N", "Sumut, Riau Utara, Aceh Timur (EPSG:32647)"),
        IndonesiaUtmZone("47S", 47, true, 32747, "WGS 1984 / UTM Zone 47S", "Sumbar, Riau Selatan, Jambi, Bengkulu (EPSG:32747)"),
        IndonesiaUtmZone("48N", 48, false, 32648, "WGS 1984 / UTM Zone 48N", "Kepri, Natuna, Kalbar Utara (EPSG:32648)"),
        IndonesiaUtmZone("48S", 48, true, 32748, "WGS 1984 / UTM Zone 48S", "Sumsel, Lampung, Babel, Banten, Jakarta, Jabar (EPSG:32748)"),
        IndonesiaUtmZone("49N", 49, false, 32649, "WGS 1984 / UTM Zone 49N", "Kalbar Timur, Kaltara Barat (EPSG:32649)"),
        IndonesiaUtmZone("49S", 49, true, 32749, "WGS 1984 / UTM Zone 49S", "Jateng, DIY, Jatim, Kalteng, Kalsel (EPSG:32749)"),
        IndonesiaUtmZone("50N", 50, false, 32650, "WGS 1984 / UTM Zone 50N", "Kaltara, Kaltim Utara, Berau (EPSG:32650)"),
        IndonesiaUtmZone("50S", 50, true, 32750, "WGS 1984 / UTM Zone 50S", "Kaltim, Kalsel Timur, Bali, NTB, Sulsel Barat (EPSG:32750)"),
        IndonesiaUtmZone("51N", 51, false, 32651, "WGS 1984 / UTM Zone 51N", "Sulut Barat, Gorontalo, Sulteng Utara (EPSG:32651)"),
        IndonesiaUtmZone("51S", 51, true, 32751, "WGS 1984 / UTM Zone 51S", "Morowali, Bahodopi, Sulteng, Sultra, Sulsel, NTT (EPSG:32751)"),
        IndonesiaUtmZone("52N", 52, false, 32652, "WGS 1984 / UTM Zone 52N", "Sulut, Halmahera, Maluku Utara (EPSG:32652)"),
        IndonesiaUtmZone("52S", 52, true, 32752, "WGS 1984 / UTM Zone 52S", "Maluku, Halmahera Selatan, NTT Timur (EPSG:32752)"),
        IndonesiaUtmZone("53N", 53, false, 32653, "WGS 1984 / UTM Zone 53N", "Raja Ampat Utara, Papua Barat Daya (EPSG:32653)"),
        IndonesiaUtmZone("53S", 53, true, 32753, "WGS 1984 / UTM Zone 53S", "Papua Barat, Sorong, Manokwari, Maluku Timur (EPSG:32753)"),
        IndonesiaUtmZone("54N", 54, false, 32654, "WGS 1984 / UTM Zone 54N", "Biak / Papua Utara (EPSG:32654)"),
        IndonesiaUtmZone("54S", 54, true, 32754, "WGS 1984 / UTM Zone 54S", "Papua, Jayapura, Mimika, Merauke (EPSG:32754)")
    )

    val concreteZones: List<IndonesiaUtmZone> = allZones.filter { it.zone != null }

    fun byId(id: String?): IndonesiaUtmZone {
        if (id.isNullOrBlank()) return AUTO
        return allZones.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) } ?: AUTO
    }

    fun fromZoneAndHemisphere(zone: Int?, isSouthern: Boolean?): IndonesiaUtmZone {
        if (zone == null || isSouthern == null) return AUTO
        val id = "$zone${if (isSouthern) "S" else "N"}"
        return byId(id)
    }
}

object GeoMath {
    private const val EARTH_RADIUS_M = 6371008.8

    fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val sinDLat = sin(dLat / 2.0)
        val sinDLon = sin(dLon / 2.0)
        val h = sinDLat * sinDLat + cos(lat1) * cos(lat2) * sinDLon * sinDLon
        val c = 2.0 * atan2(sqrt(h), sqrt((1.0 - h).coerceAtLeast(0.0)))
        return EARTH_RADIUS_M * c
    }

    fun bearingDegrees(a: GeoPoint, b: GeoPoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun cardinalDirection(bearingDeg: Double): String {
        val dirs = arrayOf("U", "TL", "T", "TG", "S", "BD", "B", "BL")
        val idx = (((bearingDeg + 22.5) % 360.0) / 45.0).toInt() and 7
        return dirs[idx]
    }

    fun formatDistance(meters: Double): String {
        return when {
            meters < 1000.0 -> String.format(Locale.US, "%.1f m", meters)
            meters < 10000.0 -> String.format(Locale.US, "%.2f km", meters / 1000.0)
            else -> String.format(Locale.US, "%.1f km", meters / 1000.0)
        }
    }

    fun formatCoordinate(
        point: GeoPoint,
        format: CoordFormat,
        utmZonePref: IndonesiaUtmZone = IndonesiaUtmCatalog.AUTO
    ): String {
        return when (format) {
            CoordFormat.DECIMAL -> String.format(
                Locale.US,
                "%.6f, %.6f",
                point.latitude,
                point.longitude
            )
            CoordFormat.DMS -> "${toDms(point.latitude, true)}  ${toDms(point.longitude, false)}"
            CoordFormat.UTM -> {
                val utm = ProjectionMath.wgs84ToUtm(
                    latDeg = point.latitude,
                    lonDeg = point.longitude,
                    forcedZone = utmZonePref.zone,
                    forcedSouthern = utmZonePref.isSouthern
                )
                val hemi = if (utm.isSouthern) "S" else "N"
                String.format(
                    Locale.US,
                    "UTM %d%s  %.1fE  %.1fN",
                    utm.zone,
                    hemi,
                    utm.easting,
                    utm.northing
                )
            }
        }
    }

    fun toDms(value: Double, isLat: Boolean): String {
        val hemi = if (isLat) {
            if (value >= 0) "N" else "S"
        } else {
            if (value >= 0) "E" else "W"
        }
        val absVal = abs(value)
        val deg = floor(absVal).toInt()
        val minFull = (absVal - deg) * 60.0
        val min = floor(minFull).toInt()
        val sec = (minFull - min) * 60.0
        return String.format(Locale.US, "%d°%02d'%04.1f\"%s", deg, min, sec, hemi)
    }
}
