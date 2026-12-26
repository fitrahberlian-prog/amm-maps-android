package com.geofield.maps.dxf

import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.geopdf.IndonesiaUtmZone
import com.geofield.maps.geopdf.ProjectionMath
import com.geofield.maps.kml.KmlDocument
import com.geofield.maps.kml.KmlFeature
import com.geofield.maps.kml.KmlGeometry
import com.geofield.maps.kml.KmlStyle
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

enum class DxfCoordMode {
    GEOGRAPHIC_WGS84,
    UTM_PROJECTED,
    UNKNOWN
}

data class DxfCoordProbe(
    val mode: DxfCoordMode,
    val sampleX: Double? = null,
    val sampleY: Double? = null,
    val isBinaryDxf: Boolean = false
)

/**
 * Streaming ASCII AutoCAD DXF parser tailored for field & mining survey maps.
 * Supports LINE, LWPOLYLINE, POLYLINE/VERTEX, CIRCLE, ARC, SPLINE, 3DFACE, POINT, TEXT, MTEXT, INSERT,
 * AutoCAD ACI layer/entity colors, and automatic WGS 1984 UTM -> WGS 84 Lat/Lon conversion.
 */
object DxfParser {

    /**
     * Quickly scans the beginning of ENTITIES to detect whether the DXF uses WGS84 degrees or UTM meters.
     */
    fun probeCoordinateMode(file: File): DxfCoordProbe {
        if (isBinaryDxf(file)) {
            return DxfCoordProbe(DxfCoordMode.UNKNOWN, isBinaryDxf = true)
        }
        var inEntities = false
        var xSamples = 0
        var lastX: Double? = null
        var lastY: Double? = null
        var sawGeo = 0
        var sawUtm = 0

        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8), 16384).use { reader ->
            var pendingCode: Int? = null
            while (xSamples < 25) {
                val codeLine = reader.readLine() ?: break
                val valLine = reader.readLine() ?: break
                val code = codeLine.trim().toIntOrNull() ?: continue
                val value = valLine.trim()

                if (code == 2 && value.equals("ENTITIES", ignoreCase = true)) {
                    inEntities = true
                    continue
                }
                if (inEntities && code == 0 && value.equals("ENDSEC", ignoreCase = true)) {
                    break
                }
                if (!inEntities) continue

                when (code) {
                    10 -> {
                        lastX = value.toDoubleOrNull()
                        pendingCode = 10
                    }
                    20 -> {
                        if (pendingCode == 10) {
                            val x = lastX
                            val y = value.toDoubleOrNull()
                            if (x != null && y != null && (abs(x) > 1e-6 || abs(y) > 1e-6)) {
                                lastY = y
                                xSamples++
                                if (abs(x) <= 180.0 && abs(y) <= 90.0) {
                                    sawGeo++
                                } else if (x in 50_000.0..950_000.0 && y in -1_000_000.0..10_500_000.0) {
                                    sawUtm++
                                }
                            }
                        }
                        pendingCode = null
                    }
                }
            }
        }

        val mode = when {
            sawUtm > 0 && sawUtm >= sawGeo -> DxfCoordMode.UTM_PROJECTED
            sawGeo > 0 -> DxfCoordMode.GEOGRAPHIC_WGS84
            else -> DxfCoordMode.UNKNOWN
        }
        return DxfCoordProbe(mode = mode, sampleX = lastX, sampleY = lastY, isBinaryDxf = false)
    }

    fun isBinaryDxf(file: File): Boolean {
        return runCatching {
            FileInputStream(file).use { fis ->
                val buf = ByteArray(22)
                val n = fis.read(buf)
                if (n <= 0) return false
                val header = String(buf, 0, n, Charsets.US_ASCII)
                header.startsWith("AutoCAD Binary DXF")
            }
        }.getOrDefault(false)
    }

    /**
     * Parses an ASCII DXF file into a [KmlDocument] compatible with AMM Maps' vector & placemark engine.
     *
     * @param utmZone Optional UTM zone for projected DXF files (e.g. Zone 51S). If null and coordinates
     *                are in UTM meters, throws [IllegalArgumentException] so caller can prompt for a zone.
     */
    fun parseFile(
        file: File,
        utmZone: IndonesiaUtmZone? = null,
        fallbackZoneNumber: Int? = null,
        fallbackIsSouthern: Boolean? = null
    ): KmlDocument {
        if (isBinaryDxf(file)) {
            throw IllegalArgumentException(
                "File DXF biner tidak didukung. Ekspor ulang sebagai ASCII DXF (AutoCAD DXF)."
            )
        }

        val probe = probeCoordinateMode(file)
        val isUtm = probe.mode == DxfCoordMode.UTM_PROJECTED
        val resolvedZone = utmZone?.zone ?: fallbackZoneNumber
        val resolvedSouthern = utmZone?.isSouthern ?: fallbackIsSouthern

        if (isUtm && (resolvedZone == null || resolvedSouthern == null)) {
            throw IllegalArgumentException(
                "File DXF menggunakan koordinat UTM (meter). Pilih Zona WGS 1984 UTM Indonesia terlebih dahulu."
            )
        }

        fun toGeo(x: Double, y: Double, z: Double? = null): GeoPoint? {
            if (!x.isFinite() || !y.isFinite()) return null
            val alt = z?.takeIf { it.isFinite() && abs(it) < 20_000.0 && abs(it) > 1e-6 }
            return if (isUtm) {
                val p = ProjectionMath.utmToWgs84(
                    easting = x,
                    northing = y,
                    zone = resolvedZone!!,
                    isSouthern = resolvedSouthern!!
                )
                if (p.latitude in -85.0..85.0 && p.longitude in -180.0..180.0) {
                    p.copy(altitude = alt)
                } else null
            } else {
                if (y in -85.0..85.0 && x in -180.0..180.0) {
                    GeoPoint(latitude = y, longitude = x, altitude = alt)
                } else null
            }
        }

        val layerColors = HashMap<String, Int>()
        val features = ArrayList<KmlFeature>()
        var featureSeq = 0

        var currentSection = ""
        var inLayerTable = false
        var curLayerName: String? = null
        var curLayerColor: Int? = null

        // Entity accumulation state
        var entityType: String? = null
        val entityPairs = ArrayList<Pair<Int, String>>(32)

        // POLYLINE -> VERTEX -> SEQEND state
        var inPolyline = false
        var polyLayer = "0"
        var polyColorAci = 256
        var polyClosed = false
        val polyVertices = ArrayList<GeoPoint>()

        fun emitFeature(
            name: String,
            layer: String,
            aciColor: Int,
            geom: KmlGeometry,
            entityLabel: String,
            extraDesc: String = ""
        ) {
            val resolvedAci = if (aciColor == 256 || aciColor == 0) {
                layerColors[layer] ?: 7
            } else {
                abs(aciColor)
            }
            val argb = aciToArgb(resolvedAci)
            val fillArgb = (0x38 shl 24) or (argb and 0x00FFFFFF)
            val symId = aciToAvenzaSymbolId(resolvedAci)
            val attrs = LinkedHashMap<String, String>().apply {
                put("Format", "AutoCAD DXF")
                put("Layer", layer)
                put("Entitas", entityLabel)
                if (isUtm && resolvedZone != null && resolvedSouthern != null) {
                    put("CRS Asal", "WGS 1984 / UTM ${resolvedZone}${if (resolvedSouthern) "S" else "N"}")
                }
            }
            val desc = buildString {
                if (extraDesc.isNotBlank()) append(extraDesc)
                if (isNotEmpty()) append(" • ")
                append("Layer DXF: $layer ($entityLabel)")
            }
            featureSeq++
            features.add(
                KmlFeature(
                    id = "dxf_$featureSeq",
                    name = name.ifBlank { "$layer #$featureSeq" },
                    description = desc,
                    folderPath = layer,
                    geometries = listOf(geom),
                    style = KmlStyle(
                        lineColorArgb = argb,
                        lineWidth = 2.6f,
                        polyColorArgb = fillArgb,
                        polyFill = true,
                        polyOutline = true,
                        iconColorArgb = argb,
                        symbolId = symId
                    ),
                    attributes = attrs
                )
            )
        }

        fun flushEntity() {
            val type = entityType ?: return
            entityType = null
            if (entityPairs.isEmpty()) return

            var layer = "0"
            var colorAci = 256
            for ((c, v) in entityPairs) {
                if (c == 8) layer = v.ifBlank { "0" }
                else if (c == 62) colorAci = v.toIntOrNull() ?: 256
            }

            when (type) {
                "POLYLINE" -> {
                    inPolyline = true
                    polyLayer = layer
                    polyColorAci = colorAci
                    val flags = entityPairs.firstOrNull { it.first == 70 }?.second?.toIntOrNull() ?: 0
                    polyClosed = (flags and 1) != 0
                    polyVertices.clear()
                }
                "VERTEX" -> {
                    if (inPolyline) {
                        val flags = entityPairs.firstOrNull { it.first == 70 }?.second?.toIntOrNull() ?: 0
                        // Skip polyface mesh face-record vertices (bit 128 without 64)
                        val isFaceRecord = (flags and 128) != 0 && (flags and 64) == 0
                        if (!isFaceRecord) {
                            val x = entityPairs.firstOrNull { it.first == 10 }?.second?.toDoubleOrNull()
                            val y = entityPairs.firstOrNull { it.first == 20 }?.second?.toDoubleOrNull()
                            val z = entityPairs.firstOrNull { it.first == 30 }?.second?.toDoubleOrNull()
                            if (x != null && y != null) {
                                toGeo(x, y, z)?.let { polyVertices.add(it) }
                            }
                        }
                    }
                }
                "SEQEND" -> {
                    if (inPolyline) {
                        inPolyline = false
                        if (polyVertices.size >= 2) {
                            val pts = polyVertices.toList()
                            val geom = if (polyClosed && pts.size >= 3) {
                                KmlGeometry.Polygon(outerBoundary = pts)
                            } else {
                                KmlGeometry.LineString(pts)
                            }
                            emitFeature(
                                name = polyLayer,
                                layer = polyLayer,
                                aciColor = polyColorAci,
                                geom = geom,
                                entityLabel = if (polyClosed) "POLYLINE (Tertutup)" else "POLYLINE"
                            )
                        }
                        polyVertices.clear()
                    }
                }
                "LINE" -> {
                    val x1 = entityPairs.firstOrNull { it.first == 10 }?.second?.toDoubleOrNull()
                    val y1 = entityPairs.firstOrNull { it.first == 20 }?.second?.toDoubleOrNull()
                    val z1 = entityPairs.firstOrNull { it.first == 30 }?.second?.toDoubleOrNull()
                    val x2 = entityPairs.firstOrNull { it.first == 11 }?.second?.toDoubleOrNull()
                    val y2 = entityPairs.firstOrNull { it.first == 21 }?.second?.toDoubleOrNull()
                    val z2 = entityPairs.firstOrNull { it.first == 31 }?.second?.toDoubleOrNull()
                    if (x1 != null && y1 != null && x2 != null && y2 != null) {
                        val p1 = toGeo(x1, y1, z1)
                        val p2 = toGeo(x2, y2, z2)
                        if (p1 != null && p2 != null) {
                            emitFeature(
                                name = layer,
                                layer = layer,
                                aciColor = colorAci,
                                geom = KmlGeometry.LineString(listOf(p1, p2)),
                                entityLabel = "LINE"
                            )
                        }
                    }
                }
                "LWPOLYLINE" -> {
                    val flags = entityPairs.firstOrNull { it.first == 70 }?.second?.toIntOrNull() ?: 0
                    val isClosed = (flags and 1) != 0
                    val elev = entityPairs.firstOrNull { it.first == 38 }?.second?.toDoubleOrNull()
                    val pts = ArrayList<GeoPoint>()
                    var pendingX: Double? = null
                    for ((c, v) in entityPairs) {
                        when (c) {
                            10 -> pendingX = v.toDoubleOrNull()
                            20 -> {
                                val x = pendingX
                                val y = v.toDoubleOrNull()
                                if (x != null && y != null) {
                                    toGeo(x, y, elev)?.let { pts.add(it) }
                                }
                                pendingX = null
                            }
                        }
                    }
                    if (pts.size >= 2) {
                        val geom = if (isClosed && pts.size >= 3) {
                            KmlGeometry.Polygon(outerBoundary = pts)
                        } else {
                            KmlGeometry.LineString(pts)
                        }
                        emitFeature(
                            name = layer,
                            layer = layer,
                            aciColor = colorAci,
                            geom = geom,
                            entityLabel = if (isClosed) "LWPOLYLINE (Poligon)" else "LWPOLYLINE"
                        )
                    }
                }
                "SPLINE" -> {
                    // Prefer fit points (11, 21), fall back to control points (10, 20)
                    val fitPts = ArrayList<GeoPoint>()
                    val ctrlPts = ArrayList<GeoPoint>()
                    var px11: Double? = null
                    var px10: Double? = null
                    for ((c, v) in entityPairs) {
                        when (c) {
                            11 -> px11 = v.toDoubleOrNull()
                            21 -> {
                                val x = px11
                                val y = v.toDoubleOrNull()
                                if (x != null && y != null) toGeo(x, y)?.let { fitPts.add(it) }
                                px11 = null
                            }
                            10 -> px10 = v.toDoubleOrNull()
                            20 -> {
                                val x = px10
                                val y = v.toDoubleOrNull()
                                if (x != null && y != null) toGeo(x, y)?.let { ctrlPts.add(it) }
                                px10 = null
                            }
                        }
                    }
                    val chosen = if (fitPts.size >= 2) fitPts else ctrlPts
                    if (chosen.size >= 2) {
                        emitFeature(layer, layer, colorAci, KmlGeometry.LineString(chosen), "SPLINE")
                    }
                }
                "CIRCLE" -> {
                    val cx = entityPairs.firstOrNull { it.first == 10 }?.second?.toDoubleOrNull()
                    val cy = entityPairs.firstOrNull { it.first == 20 }?.second?.toDoubleOrNull()
                    val cz = entityPairs.firstOrNull { it.first == 30 }?.second?.toDoubleOrNull()
                    val r = entityPairs.firstOrNull { it.first == 40 }?.second?.toDoubleOrNull()
                    if (cx != null && cy != null && r != null && r > 0.0) {
                        val segments = 32
                        val ring = ArrayList<GeoPoint>(segments + 1)
                        for (i in 0..segments) {
                            val ang = 2.0 * Math.PI * i / segments
                            toGeo(cx + r * cos(ang), cy + r * sin(ang), cz)?.let { ring.add(it) }
                        }
                        if (ring.size >= 4) {
                            emitFeature(layer, layer, colorAci, KmlGeometry.Polygon(ring), "CIRCLE")
                        }
                    }
                }
                "ARC" -> {
                    val cx = entityPairs.firstOrNull { it.first == 10 }?.second?.toDoubleOrNull()
                    val cy = entityPairs.firstOrNull { it.first == 20 }?.second?.toDoubleOrNull()
                    val cz = entityPairs.firstOrNull { it.first == 30 }?.second?.toDoubleOrNull()
                    val r = entityPairs.firstOrNull { it.first == 40 }?.second?.toDoubleOrNull()
                    val startDeg = entityPairs.firstOrNull { it.first == 50 }?.second?.toDoubleOrNull() ?: 0.0
                    val endDeg = entityPairs.firstOrNull { it.first == 51 }?.second?.toDoubleOrNull() ?: 360.0
                    if (cx != null && cy != null && r != null && r > 0.0) {
                        val sweep = ((endDeg - startDeg) % 360.0 + 360.0) % 360.0
                        val effectiveSweep = if (sweep < 1e-3) 360.0 else sweep
                        val segments = (effectiveSweep / 12.0).toInt().coerceIn(8, 32)
                        val pts = ArrayList<GeoPoint>(segments + 1)
                        for (i in 0..segments) {
                            val rad = Math.toRadians(startDeg + effectiveSweep * i / segments)
                            toGeo(cx + r * cos(rad), cy + r * sin(rad), cz)?.let { pts.add(it) }
                        }
                        if (pts.size >= 2) {
                            emitFeature(layer, layer, colorAci, KmlGeometry.LineString(pts), "ARC")
                        }
                    }
                }
                "3DFACE", "SOLID" -> {
                    val corners = ArrayList<GeoPoint>(4)
                    val xCodes = intArrayOf(10, 11, 12, 13)
                    val yCodes = intArrayOf(20, 21, 22, 23)
                    val zCodes = intArrayOf(30, 31, 32, 33)
                    for (k in 0..3) {
                        val x = entityPairs.firstOrNull { it.first == xCodes[k] }?.second?.toDoubleOrNull()
                        val y = entityPairs.firstOrNull { it.first == yCodes[k] }?.second?.toDoubleOrNull()
                        val z = entityPairs.firstOrNull { it.first == zCodes[k] }?.second?.toDoubleOrNull()
                        if (x != null && y != null) {
                            val pt = toGeo(x, y, z)
                            if (pt != null && (corners.isEmpty() || corners.last() != pt)) {
                                corners.add(pt)
                            }
                        }
                    }
                    if (corners.size >= 3) {
                        emitFeature(layer, layer, colorAci, KmlGeometry.Polygon(corners), type)
                    }
                }
                "POINT" -> {
                    val x = entityPairs.firstOrNull { it.first == 10 }?.second?.toDoubleOrNull()
                    val y = entityPairs.firstOrNull { it.first == 20 }?.second?.toDoubleOrNull()
                    val z = entityPairs.firstOrNull { it.first == 30 }?.second?.toDoubleOrNull()
                    if (x != null && y != null) {
                        toGeo(x, y, z)?.let { pt ->
                            emitFeature("$layer #${featureSeq + 1}", layer, colorAci, KmlGeometry.Point(pt), "POINT")
                        }
                    }
                }
                "TEXT", "MTEXT" -> {
                    val x = entityPairs.firstOrNull { it.first == 10 }?.second?.toDoubleOrNull()
                    val y = entityPairs.firstOrNull { it.first == 20 }?.second?.toDoubleOrNull()
                    val z = entityPairs.firstOrNull { it.first == 30 }?.second?.toDoubleOrNull()
                    val rawText = buildString {
                        for ((c, v) in entityPairs) {
                            if (c == 3 || c == 1) append(v)
                        }
                    }
                    val cleanText = cleanMText(rawText)
                    if (x != null && y != null && cleanText.isNotBlank()) {
                        toGeo(x, y, z)?.let { pt ->
                            emitFeature(cleanText, layer, colorAci, KmlGeometry.Point(pt), type, cleanText)
                        }
                    }
                }
                "INSERT" -> {
                    val x = entityPairs.firstOrNull { it.first == 10 }?.second?.toDoubleOrNull()
                    val y = entityPairs.firstOrNull { it.first == 20 }?.second?.toDoubleOrNull()
                    val z = entityPairs.firstOrNull { it.first == 30 }?.second?.toDoubleOrNull()
                    val blockName = entityPairs.firstOrNull { it.first == 2 }?.second.orEmpty()
                    if (x != null && y != null) {
                        toGeo(x, y, z)?.let { pt ->
                            emitFeature(
                                name = blockName.ifBlank { layer },
                                layer = layer,
                                aciColor = colorAci,
                                geom = KmlGeometry.Point(pt),
                                entityLabel = "BLOCK"
                            )
                        }
                    }
                }
            }
            entityPairs.clear()
        }

        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8), 32768).use { reader ->
            while (true) {
                val codeLine = reader.readLine() ?: break
                val valLine = reader.readLine() ?: break
                val code = codeLine.trim().toIntOrNull() ?: continue
                val value = valLine.trim()

                if (code == 0 && value.equals("SECTION", ignoreCase = true)) {
                    val nextCodeLine = reader.readLine() ?: break
                    val nextValLine = reader.readLine() ?: break
                    if (nextCodeLine.trim().toIntOrNull() == 2) {
                        currentSection = nextValLine.trim().uppercase()
                    }
                    continue
                }
                if (code == 0 && value.equals("ENDSEC", ignoreCase = true)) {
                    if (currentSection == "ENTITIES") {
                        flushEntity()
                    }
                    if (inLayerTable && curLayerName != null && curLayerColor != null) {
                        layerColors[curLayerName!!] = abs(curLayerColor!!)
                    }
                    currentSection = ""
                    inLayerTable = false
                    continue
                }

                when (currentSection) {
                    "TABLES" -> {
                        if (code == 0 && value.equals("TABLE", ignoreCase = true)) {
                            inLayerTable = false
                        } else if (code == 2 && value.equals("LAYER", ignoreCase = true) && !inLayerTable) {
                            inLayerTable = true
                        } else if (code == 0 && value.equals("ENDTAB", ignoreCase = true)) {
                            if (inLayerTable && curLayerName != null && curLayerColor != null) {
                                layerColors[curLayerName!!] = abs(curLayerColor!!)
                            }
                            inLayerTable = false
                            curLayerName = null
                            curLayerColor = null
                        } else if (inLayerTable) {
                            if (code == 0 && value.equals("LAYER", ignoreCase = true)) {
                                if (curLayerName != null && curLayerColor != null) {
                                    layerColors[curLayerName!!] = abs(curLayerColor!!)
                                }
                                curLayerName = null
                                curLayerColor = null
                            } else if (code == 2) {
                                curLayerName = value
                            } else if (code == 62) {
                                curLayerColor = value.toIntOrNull()
                            }
                        }
                    }
                    "ENTITIES" -> {
                        if (code == 0) {
                            flushEntity()
                            entityType = value.uppercase()
                            entityPairs.clear()
                        } else if (entityType != null) {
                            // Keep only relevant group codes to minimize memory on huge CAD drawings
                            if (code in setOf(1, 2, 3, 8, 10, 11, 12, 13, 20, 21, 22, 23, 30, 31, 32, 33, 38, 40, 50, 51, 62, 70)) {
                                entityPairs.add(code to value)
                            }
                        }
                    }
                }
            }
        }
        flushEntity()

        return KmlDocument(
            name = file.nameWithoutExtension.ifBlank { "DXF Layer" },
            features = features
        )
    }

    private fun cleanMText(raw: String): String {
        return raw
            .replace("\\P", " ")
            .replace("\\~", " ")
            .replace(Regex("""\\[A-Za-z][^;]*;"""), "")
            .replace("{", "")
            .replace("}", "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Maps AutoCAD Color Index (ACI 1..255) to high-contrast ARGB colors visible over map backgrounds.
     */
    private fun aciToArgb(aci: Int): Int = when (aci) {
        1 -> 0xFFE53935.toInt() // Red
        2 -> 0xFFF59E0B.toInt() // Amber/Yellow (readable on light maps)
        3 -> 0xFF16A34A.toInt() // Green
        4 -> 0xFF0891B2.toInt() // Cyan
        5 -> 0xFF2563EB.toInt() // Blue
        6 -> 0xFFD946EF.toInt() // Magenta
        7 -> 0xFF1E293B.toInt() // Default white/black -> Slate dark for readability
        8 -> 0xFF64748B.toInt() // Dark Gray
        9 -> 0xFF94A3B8.toInt() // Light Gray
        in 10..29 -> 0xFFDC2626.toInt() // Reds
        in 30..49 -> 0xFFEA580C.toInt() // Oranges
        in 50..69 -> 0xFFCA8A04.toInt() // Yellows
        in 70..119 -> 0xFF15803D.toInt() // Greens
        in 120..149 -> 0xFF0284C7.toInt() // Cyans
        in 150..189 -> 0xFF1D4ED8.toInt() // Blues
        in 190..229 -> 0xFF9333EA.toInt() // Purples/Magentas
        in 230..249 -> 0xFFDB2777.toInt() // Pinks
        else -> 0xFF0F766E.toInt() // Teal fallback
    }

    private fun aciToAvenzaSymbolId(aci: Int): String = when (aci) {
        1, in 10..29 -> "red_pin"
        2, in 50..69 -> "yellow_pin"
        3, in 70..119 -> "green_pin"
        4, in 120..149 -> "teal_pin"
        5, in 150..189 -> "blue_pin"
        6, in 190..229 -> "purple_pin"
        in 30..49 -> "orange_pin"
        in 230..249 -> "pink_pin"
        8, 9 -> "gray_pin"
        else -> "indigo_pin"
    }
}
