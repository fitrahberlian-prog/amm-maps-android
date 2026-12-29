package com.geofield.maps.field

import com.geofield.maps.data.KmlLayerRecord
import com.geofield.maps.geopdf.GeoMath
import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.kml.KmlGeometry
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

// MARK: - 1. Departmental Field Form Templates

enum class FieldFormTemplate(
    val id: String,
    val label: String,
    val shortLabel: String,
    val accentHex: Long,
    val defaultSymbolId: String
) {
    GRADE_CONTROL("GRADE_CONTROL", "Grade Control", "Grade", 0xFF15803D, "red_pin"),
    GEOTEKNIK("GEOTEKNIK", "Geoteknik", "Geoteknik", 0xFFD97706, "yellow_pin"),
    SAFETY_HSE("SAFETY_HSE", "Safety HSE", "Safety", 0xFFDC2626, "Alert"),
    PIT_SURVEY("PIT_SURVEY", "Pit Survey", "Survey", 0xFF0284C7, "blue_pin");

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

// MARK: - 2. Radius Tidak Aman (Unsafe Zone Engine)

enum class HazardZoneKind(val label: String) {
    CRACKED_SLOPE("Lereng Retak"),
    BLASTING("Zona Blasting"),
    IUP_BOUNDARY("Batas Terlarang")
}

data class HazardZone(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val kind: HazardZoneKind = HazardZoneKind.CRACKED_SLOPE,
    val isEnabled: Boolean = true,
    /** Non-null for circular unsafe radius zones */
    val center: GeoPoint? = null,
    val radiusMeters: Double = 300.0,
    /** Non-null for polygon zones linked to a KML/KMZ/DXF layer */
    val sourceLayerId: String? = null,
    val bufferWarningMeters: Double = 25.0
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
