package com.geofield.maps.field

import com.geofield.maps.data.KmlLayerRecord
import com.geofield.maps.geopdf.GeoMath
import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.geopdf.IndonesiaUtmZone
import com.geofield.maps.geopdf.ProjectionMath
import com.geofield.maps.kml.KmlGeometry
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// MARK: - 1. Departmental Field Form Templates

enum class FieldFormTemplate(
    val id: String,
    val label: String,
    val shortLabel: String,
    val accentHex: Long,
    val defaultSymbolId: String
) {
    GRADE_CONTROL("GRADE_CONTROL", "Grade Control (Ore)", "Grade", 0xFF15803D, "red_pin"),
    GEOTEKNIK("GEOTEKNIK", "Geoteknik & Lereng", "Geoteknik", 0xFFD97706, "yellow_pin"),
    SAFETY_HSE("SAFETY_HSE", "Safety / HSE Hazard", "Safety HSE", 0xFFDC2626, "Alert"),
    PIT_SURVEY("PIT_SURVEY", "Pit Survey & Patok", "Pit Survey", 0xFF0284C7, "blue_pin");

    companion object {
        fun fromId(id: String?): FieldFormTemplate =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: GRADE_CONTROL
    }
}

object FieldTemplateCatalog {
    val rockTypes = listOf("Limonit", "Saprolit", "Bedrock / Peridotit", "Overburden", "Batubara", "Clay / Lumpur")
    val waterConditions = listOf("Kering", "Lembab", "Rembesan", "Mengalir / Genangan")
    val riskLevels = listOf("Rendah", "Sedang", "Tinggi", "Kritis")
    val hazardCategories = listOf("Retakan Lereng", "Batu Jatuh", "Jalan Licin / Sempit", "Area Blasting", "Genangan / Lumpur", "Listrik / Kabel", "Lainnya")
    val surveyPointTypes = listOf("Crest", "Toe", "Ramp / Jalan", "Bench RL", "Patok IUP", "Original Ground", "Progress Pit")
}

// MARK: - 2. Track Recording & Elevation Profile

data class TrackPoint(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double?,
    val accuracyMeters: Float?,
    val speedMps: Float?,
    val timestampMs: Long = System.currentTimeMillis()
)

data class TrackSession(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Track ${SimpleDateFormat("ddMM_HHmm", Locale.US).format(Date())}",
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val autoPauseEnabled: Boolean = true,
    val isAutoPausedNow: Boolean = false,
    val startedAtMs: Long = System.currentTimeMillis(),
    val elapsedActiveMs: Long = 0L,
    val points: List<TrackPoint> = emptyList()
) {
    val totalDistanceMeters: Double
        get() {
            if (points.size < 2) return 0.0
            var d = 0.0
            for (i in 1 until points.size) {
                d += GeoMath.distanceMeters(
                    GeoPoint(points[i - 1].latitude, points[i - 1].longitude),
                    GeoPoint(points[i].latitude, points[i].longitude)
                )
            }
            return d
        }

    val elevationGainMeters: Double
        get() {
            var gain = 0.0
            var prevAlt: Double? = null
            for (p in points) {
                val a = p.altitude ?: continue
                if (prevAlt != null) {
                    val delta = a - prevAlt
                    if (delta > 0.6) gain += delta
                }
                prevAlt = a
            }
            return gain
        }

    val elevationLossMeters: Double
        get() {
            var loss = 0.0
            var prevAlt: Double? = null
            for (p in points) {
                val a = p.altitude ?: continue
                if (prevAlt != null) {
                    val delta = prevAlt - a
                    if (delta > 0.6) loss += delta
                }
                prevAlt = a
            }
            return loss
        }

    val minElevation: Double? get() = points.mapNotNull { it.altitude }.minOrNull()
    val maxElevation: Double? get() = points.mapNotNull { it.altitude }.maxOrNull()
}

object TrackExporter {
    fun exportGpx(session: TrackSession, outFile: File): File {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"AMM Maps v5.0.0 - PT Antareja Mahada Makmur\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        sb.append("  <metadata><name>${escapeXml(session.name)}</name><time>${iso.format(Date(session.startedAtMs))}</time></metadata>\n")
        sb.append("  <trk>\n")
        sb.append("    <name>${escapeXml(session.name)}</name>\n")
        sb.append("    <desc>Jarak: ${String.format(Locale.US, "%.1f m", session.totalDistanceMeters)} | Gain: +${String.format(Locale.US, "%.1f m", session.elevationGainMeters)}</desc>\n")
        sb.append("    <trkseg>\n")
        for (p in session.points) {
            sb.append("      <trkpt lat=\"${String.format(Locale.US, "%.7f", p.latitude)}\" lon=\"${String.format(Locale.US, "%.7f", p.longitude)}\">")
            if (p.altitude != null) {
                sb.append("<ele>${String.format(Locale.US, "%.2f", p.altitude)}</ele>")
            }
            sb.append("<time>${iso.format(Date(p.timestampMs))}</time></trkpt>\n")
        }
        sb.append("    </trkseg>\n")
        sb.append("  </trk>\n")
        sb.append("</gpx>\n")
        outFile.writeText(sb.toString(), Charsets.UTF_8)
        return outFile
    }

    fun exportKml(session: TrackSession, outFile: File): File {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document>\n")
        sb.append("  <name>${escapeXml(session.name)}</name>\n")
        sb.append("  <Style id=\"ammTrack\"><LineStyle><color>ff16a34a</color><width>4</width></LineStyle></Style>\n")
        sb.append("  <Placemark><name>${escapeXml(session.name)}</name><styleUrl>#ammTrack</styleUrl>\n")
        sb.append("    <LineString><tessellate>1</tessellate><coordinates>\n")
        for (p in session.points) {
            val z = p.altitude ?: 0.0
            sb.append("      ${String.format(Locale.US, "%.7f,%.7f,%.2f", p.longitude, p.latitude, z)}\n")
        }
        sb.append("    </coordinates></LineString></Placemark>\n")
        sb.append("</Document></kml>\n")
        outFile.writeText(sb.toString(), Charsets.UTF_8)
        return outFile
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}

// MARK: - 3. Geofencing & Blasting / Hazard Zone Engine

enum class HazardZoneKind(val label: String) {
    BLASTING("Radius Blasting"),
    IUP_BOUNDARY("Batas IUP / Terlarang"),
    CRITICAL_SLOPE("Lereng Kritis / Longsor")
}

data class HazardZone(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val kind: HazardZoneKind = HazardZoneKind.BLASTING,
    val isEnabled: Boolean = true,
    /** Non-null for circular blasting/hazard zones */
    val center: GeoPoint? = null,
    val radiusMeters: Double = 300.0,
    /** Non-null for polygon hazard zones linked to a KML/KMZ/DXF layer */
    val sourceLayerId: String? = null,
    val bufferWarningMeters: Double = 35.0
)

data class GeofenceAlertState(
    val zoneId: String,
    val zoneName: String,
    val kind: HazardZoneKind,
    val isInside: Boolean,
    val distanceToEdgeMeters: Double
)

object GeofenceHazardEngine {

    fun evaluate(
        userGeo: GeoPoint,
        zones: List<HazardZone>,
        layers: List<KmlLayerRecord>
    ): GeofenceAlertState? {
        var worstAlert: GeofenceAlertState? = null
        val layerById = layers.associateBy { it.id }

        for (zone in zones) {
            if (!zone.isEnabled) continue

            if (zone.center != null) {
                val distCenter = GeoMath.distanceMeters(userGeo, zone.center)
                val edgeDist = distCenter - zone.radiusMeters
                val inside = edgeDist <= 0.0
                if (inside || edgeDist <= zone.bufferWarningMeters) {
                    val candidate = GeofenceAlertState(
                        zoneId = zone.id,
                        zoneName = zone.name,
                        kind = zone.kind,
                        isInside = inside,
                        distanceToEdgeMeters = if (inside) 0.0 else edgeDist
                    )
                    worstAlert = pickMoreUrgent(worstAlert, candidate)
                }
            } else if (zone.sourceLayerId != null) {
                val doc = layerById[zone.sourceLayerId]?.document ?: continue
                var insideAny = false
                var minEdgeDist = Double.MAX_VALUE
                for (feat in doc.features) {
                    for (g in feat.geometries) {
                        when (g) {
                            is KmlGeometry.Polygon -> {
                                if (pointInPolygon(userGeo, g.outerBoundary)) {
                                    insideAny = true
                                    minEdgeDist = 0.0
                                } else {
                                    val d = distanceToRingMeters(userGeo, g.outerBoundary)
                                    if (d < minEdgeDist) minEdgeDist = d
                                }
                            }
                            is KmlGeometry.LineString -> {
                                val d = distanceToRingMeters(userGeo, g.coordinates)
                                if (d < minEdgeDist) minEdgeDist = d
                            }
                            else -> Unit
                        }
                    }
                }
                if (insideAny || minEdgeDist <= zone.bufferWarningMeters) {
                    val candidate = GeofenceAlertState(
                        zoneId = zone.id,
                        zoneName = zone.name,
                        kind = zone.kind,
                        isInside = insideAny,
                        distanceToEdgeMeters = if (insideAny) 0.0 else minEdgeDist
                    )
                    worstAlert = pickMoreUrgent(worstAlert, candidate)
                }
            }
        }
        return worstAlert
    }

    private fun pickMoreUrgent(a: GeofenceAlertState?, b: GeofenceAlertState): GeofenceAlertState {
        if (a == null) return b
        if (a.isInside && !b.isInside) return a
        if (b.isInside && !a.isInside) return b
        return if (b.distanceToEdgeMeters < a.distanceToEdgeMeters) b else a
    }

    fun pointInPolygon(pt: GeoPoint, ring: List<GeoPoint>): Boolean {
        if (ring.size < 3) return false
        var inside = false
        var j = ring.size - 1
        for (i in ring.indices) {
            val xi = ring[i].longitude
            val yi = ring[i].latitude
            val xj = ring[j].longitude
            val yj = ring[j].latitude
            val intersect = ((yi > pt.latitude) != (yj > pt.latitude)) &&
                (pt.longitude < (xj - xi) * (pt.latitude - yi) / ((yj - yi).takeIf { abs(it) > 1e-12 } ?: 1e-12) + xi)
            if (intersect) inside = !inside
            j = i
        }
        return inside
    }

    private fun distanceToRingMeters(pt: GeoPoint, ring: List<GeoPoint>): Double {
        if (ring.isEmpty()) return Double.MAX_VALUE
        var minDist = Double.MAX_VALUE
        val cosLat = cos(Math.toRadians(pt.latitude)).coerceAtLeast(0.1)
        val metersPerLat = 111320.0
        val metersPerLon = 111320.0 * cosLat

        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            val ax = (a.longitude - pt.longitude) * metersPerLon
            val ay = (a.latitude - pt.latitude) * metersPerLat
            val bx = (b.longitude - pt.longitude) * metersPerLon
            val by = (b.latitude - pt.latitude) * metersPerLat

            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 > 1e-9) (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0) else 0.0
            val px = ax + t * dx
            val py = ay + t * dy
            val dist = sqrt(px * px + py * py)
            if (dist < minDist) minDist = dist
        }
        return minDist
    }
}

// MARK: - 4. Bluetooth Laser Rangefinder 3D Offset Calculator

data class LaserMeasurement(
    val slopeDistanceM: Double,
    val azimuthDeg: Double,
    val inclinationDeg: Double,
    val instrumentHeightM: Double = 1.5,
    val targetHeightM: Double = 0.0,
    val rawSentence: String? = null
)

data class LaserOffsetResult(
    val horizontalDistanceM: Double,
    val deltaEastingM: Double,
    val deltaNorthingM: Double,
    val deltaElevationM: Double,
    val targetGeoPoint: GeoPoint,
    val targetUtmText: String
)

object LaserOffsetMath {

    fun computeOffset(
        origin: GeoPoint,
        utmZone: IndonesiaUtmZone,
        measurement: LaserMeasurement
    ): LaserOffsetResult {
        val incRad = Math.toRadians(measurement.inclinationDeg)
        val azRad = Math.toRadians(measurement.azimuthDeg)
        val hd = measurement.slopeDistanceM * cos(incRad)
        val vd = measurement.slopeDistanceM * sin(incRad) + measurement.instrumentHeightM - measurement.targetHeightM
        val dE = hd * sin(azRad)
        val dN = hd * cos(azRad)

        val originUtm = ProjectionMath.wgs84ToUtm(
            origin.latitude,
            origin.longitude,
            forcedZone = utmZone.zone,
            forcedSouthern = utmZone.isSouthern
        )
        val targetE = originUtm.easting + dE
        val targetN = originUtm.northing + dN
        val targetWgs = ProjectionMath.utmToWgs84(
            easting = targetE,
            northing = targetN,
            zone = originUtm.zone,
            isSouthern = originUtm.isSouthern
        )
        val targetAlt = origin.altitude?.let { it + vd }
        val hemi = if (originUtm.isSouthern) "S" else "N"
        return LaserOffsetResult(
            horizontalDistanceM = hd,
            deltaEastingM = dE,
            deltaNorthingM = dN,
            deltaElevationM = vd,
            targetGeoPoint = GeoPoint(targetWgs.latitude, targetWgs.longitude, targetAlt),
            targetUtmText = String.format(Locale.US, "%d%s E %.2f N %.2f", originUtm.zone, hemi, targetE, targetN)
        )
    }

    /**
     * Parses Laser Technology TruPulse ($PLTIT,HV,...) or Leica/NMEA ($PTNLA,...) sentences.
     */
    fun parseNmeaLaserSentence(line: String): LaserMeasurement? {
        val clean = line.trim().substringBefore('*')
        val parts = clean.split(',')
        if (parts.isEmpty()) return null
        val head = parts[0].uppercase(Locale.US)
        return when {
            head == "\$PLTIT" && parts.size >= 9 && parts[1].equals("HV", ignoreCase = true) -> {
                // $PLTIT,HV,HD,M,AZ,D,INC,D,SD,M*CS
                val az = parts[4].toDoubleOrNull() ?: return null
                val inc = parts[6].toDoubleOrNull() ?: 0.0
                val sd = parts[8].toDoubleOrNull() ?: parts[2].toDoubleOrNull() ?: return null
                LaserMeasurement(slopeDistanceM = sd, azimuthDeg = az, inclinationDeg = inc, rawSentence = line)
            }
            head == "\$PTNLA" && parts.size >= 6 -> {
                val sd = parts[2].toDoubleOrNull() ?: return null
                val az = parts[4].toDoubleOrNull() ?: 0.0
                val inc = parts.getOrNull(5)?.toDoubleOrNull() ?: 0.0
                LaserMeasurement(slopeDistanceM = sd, azimuthDeg = az, inclinationDeg = inc, rawSentence = line)
            }
            else -> null
        }
    }
}
