package com.geofield.maps.geopdf

import java.util.Locale
import kotlin.math.abs

/**
 * Active Stakeout / Go-To target coordinate entered by the surveyor
 * (in WGS84 UTM X/Y, Decimal Degrees, or Degrees-Minutes-Seconds) or selected from a placemark.
 */
data class StakeoutTarget(
    val label: String,
    val geoPoint: GeoPoint,
    val inputSummary: String = "",
    val utmZone: IndonesiaUtmZone = IndonesiaUtmCatalog.AUTO
)

/**
 * Parses surveyor-entered coordinates in UTM (X/Easting, Y/Northing),
 * Decimal Degrees (DD), or Degrees-Minutes-Seconds (DMS) into WGS84 GeoPoint.
 */
object StakeoutCoordinateParser {

    fun parseUtm(
        eastingText: String,
        northingText: String,
        zone: IndonesiaUtmZone,
        elevationText: String = ""
    ): GeoPoint? {
        val e = parseDouble(eastingText) ?: return null
        val n = parseDouble(northingText) ?: return null
        val z = zone.zone ?: return null
        val isSouthern = zone.isSouthern ?: return null
        if (e !in 100_000.0..900_000.0) return null
        if (n !in 0.0..10_000_000.0) return null
        val g = ProjectionMath.utmToWgs84(e, n, z, isSouthern)
        if (!g.latitude.isFinite() || !g.longitude.isFinite()) return null
        if (g.latitude !in -90.0..90.0 || g.longitude !in -180.0..180.0) return null
        val alt = parseDouble(elevationText)
        return GeoPoint(g.latitude, g.longitude, alt)
    }

    fun parseDecimalDegrees(
        latText: String,
        lonText: String,
        elevationText: String = ""
    ): GeoPoint? {
        val lat = parseDouble(latText) ?: return null
        val lon = parseDouble(lonText) ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val alt = parseDouble(elevationText)
        return GeoPoint(lat, lon, alt)
    }

    fun parseDmsComponents(
        latDeg: String,
        latMin: String,
        latSec: String,
        latSouth: Boolean,
        lonDeg: String,
        lonMin: String,
        lonSec: String,
        lonWest: Boolean,
        elevationText: String = ""
    ): GeoPoint? {
        val ld = parseDouble(latDeg) ?: return null
        val lm = parseDouble(latMin) ?: 0.0
        val ls = parseDouble(latSec) ?: 0.0
        val od = parseDouble(lonDeg) ?: return null
        val om = parseDouble(lonMin) ?: 0.0
        val os = parseDouble(lonSec) ?: 0.0

        if (ld !in 0.0..90.0 || lm !in 0.0..60.0 || ls !in 0.0..60.0) return null
        if (od !in 0.0..180.0 || om !in 0.0..60.0 || os !in 0.0..60.0) return null

        val latAbs = abs(ld) + lm / 60.0 + ls / 3600.0
        val lonAbs = abs(od) + om / 60.0 + os / 3600.0
        val lat = if (latSouth) -latAbs else latAbs
        val lon = if (lonWest) -lonAbs else lonAbs
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val alt = parseDouble(elevationText)
        return GeoPoint(lat, lon, alt)
    }

    /**
     * Parses a single DMS coordinate string such as:
     * `2°38'52.1"S`, `02 38 52.1 S`, `-2 38 52.1`, `121°47'10.1"E`, or `121d 47m 10.1s E`.
     */
    fun parseDmsString(raw: String, isLatitude: Boolean): Double? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        val upper = trimmed.uppercase(Locale.US)
        val hasSouth = upper.contains('S')
        val hasNorth = upper.contains('N')
        val hasWest = upper.contains('W') || upper.contains('B')
        val hasEast = upper.contains('E') || upper.contains('T')
        val hasLeadingMinus = trimmed.startsWith("-")

        val numbers = Regex("""[+-]?\d+(?:[.,]\d+)?""")
            .findAll(trimmed)
            .mapNotNull { it.value.replace(",", ".").toDoubleOrNull() }
            .toList()
        if (numbers.isEmpty()) return null

        val deg = abs(numbers[0])
        val min = if (numbers.size >= 2) abs(numbers[1]) else 0.0
        val sec = if (numbers.size >= 3) abs(numbers[2]) else 0.0
        if (min >= 60.0 || sec >= 60.0) return null

        val absVal = deg + min / 60.0 + sec / 3600.0
        val negative = if (isLatitude) {
            when {
                hasSouth -> true
                hasNorth -> false
                else -> hasLeadingMinus || numbers[0] < 0.0
            }
        } else {
            when {
                hasWest -> true
                hasEast -> false
                else -> hasLeadingMinus || numbers[0] < 0.0
            }
        }
        val signed = if (negative) -absVal else absVal
        val maxLimit = if (isLatitude) 90.0 else 180.0
        return if (signed in -maxLimit..maxLimit) signed else null
    }

    /**
     * Computes horizontal delta (dEasting, dNorthing) in meters from current GPS to target
     * in the chosen (or auto-detected) WGS84 UTM zone.
     */
    fun computeUtmDeltaMeters(
        from: GeoPoint,
        to: GeoPoint,
        zonePref: IndonesiaUtmZone = IndonesiaUtmCatalog.AUTO
    ): Pair<Double, Double> {
        val targetUtm = ProjectionMath.wgs84ToUtm(
            latDeg = to.latitude,
            lonDeg = to.longitude,
            forcedZone = zonePref.zone,
            forcedSouthern = zonePref.isSouthern
        )
        val fromUtm = ProjectionMath.wgs84ToUtm(
            latDeg = from.latitude,
            lonDeg = from.longitude,
            forcedZone = targetUtm.zone,
            forcedSouthern = targetUtm.isSouthern
        )
        return (targetUtm.easting - fromUtm.easting) to (targetUtm.northing - fromUtm.northing)
    }

    private fun parseDouble(raw: String): Double? {
        val clean = raw.trim().replace(" ", "").replace(",", ".")
        if (clean.isEmpty()) return null
        return clean.toDoubleOrNull()?.takeIf { it.isFinite() }
    }
}
