package com.geofield.maps.dxf

import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.geopdf.IndonesiaUtmZone
import com.geofield.maps.geopdf.ProjectionMath
import com.geofield.maps.kml.KmlDocument
import com.geofield.maps.kml.KmlFeature
import com.geofield.maps.kml.KmlGeometry
import com.geofield.maps.kml.KmlStyle
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class DxfCoordMode {
    GEOGRAPHIC_WGS84,
    UTM_PROJECTED,
    WEB_MERCATOR_3857,
    UNKNOWN
}

data class DxfCoordProbe(
    val mode: DxfCoordMode,
    val sampleX: Double? = null,
    val sampleY: Double? = null,
    val isBinaryDxf: Boolean = false
)

/**
 * Universal AutoCAD / Mining DXF parser (ASCII + Binary DXF, R12–R2024).
 *
 * Fixes real-world CAD/Vulcan/Surpac/Minescape/QGIS DXF compatibility:
 * - Native Binary DXF decoding ("AutoCAD Binary DXF\r\n\x1A\x00")
 * - BOM / UTF-8 / UTF-16 / Latin-1 / CRLF-safe pair tokenizer (zero code/value desync)
 * - Full BLOCKS + INSERT recursive geometry expansion (translation, scale, rotation)
 * - 3D Polyface Mesh (POLYLINE flags & 64), 3DFACE, SOLID, TRACE, LINE, 3DLINE,
 *   LWPOLYLINE (with bulge arc approximation), POLYLINE/VERTEX, CIRCLE, ARC, ELLIPSE,
 *   SPLINE, HATCH boundaries, LEADER, MLINE, POINT, TEXT, MTEXT, ATTRIB/ATTDEF
 * - Automatic CRS detection: WGS84 Degrees, Indonesia WGS84 UTM, and Web Mercator EPSG:3857
 * - Headerless DXF fallback (files missing explicit SECTION/ENTITIES wrapper)
 */
object DxfParser {

    private data class RawEntity(
        val type: String,
        val layer: String,
        val aci: Int,
        val textLabel: String,
        val points: List<Triple<Double, Double, Double?>>,
        val isClosed: Boolean
    )

    private data class BlockDef(
        val name: String,
        val baseX: Double,
        val baseY: Double,
        val baseZ: Double,
        val entities: List<RawEntity>
    )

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
     * Scans entities (supporting both ASCII and Binary DXF) to detect WGS84 degrees,
     * UTM meters, or Web Mercator EPSG:3857 coordinates.
     */
    fun probeCoordinateMode(file: File): DxfCoordProbe {
        val binary = isBinaryDxf(file)
        val pairs = readAllPairs(file, maxPairs = 120_000)
        val coords = extractSampleCoords(pairs, maxSamples = 40)
        val mode = classifyCoords(coords)
        val sample = coords.firstOrNull()
        return DxfCoordProbe(
            mode = mode,
            sampleX = sample?.first,
            sampleY = sample?.second,
            isBinaryDxf = binary
        )
    }

    /**
     * Parses any ASCII or Binary DXF file into a [KmlDocument] compatible with AMM Maps.
     */
    fun parseFile(
        file: File,
        utmZone: IndonesiaUtmZone? = null,
        fallbackZoneNumber: Int? = null,
        fallbackIsSouthern: Boolean? = null
    ): KmlDocument {
        val pairs = readAllPairs(file, maxPairs = Int.MAX_VALUE)
        if (pairs.isEmpty()) {
            throw IllegalArgumentException("File DXF kosong atau tidak terbaca.")
        }

        val layerColors = parseLayerTable(pairs)
        val blocks = parseBlocksSection(pairs, layerColors)

        // Parse ENTITIES section; if missing (minimalist DXF), parse entire file as entities
        var rawEntities = parseEntitiesSection(pairs, layerColors, blocks, requireEntitiesSection = true)
        if (rawEntities.isEmpty()) {
            rawEntities = parseEntitiesSection(pairs, layerColors, blocks, requireEntitiesSection = false)
        }
        if (rawEntities.isEmpty()) {
            throw IllegalArgumentException("Tidak ada geometri valid di dalam file DXF.")
        }

        val sampleCoords = ArrayList<Pair<Double, Double>>(64)
        outer@ for (e in rawEntities) {
            for (pt in e.points) {
                if (pt.first.isFinite() && pt.second.isFinite() && (abs(pt.first) > 1e-6 || abs(pt.second) > 1e-6)) {
                    sampleCoords.add(pt.first to pt.second)
                    if (sampleCoords.size >= 64) break@outer
                }
            }
        }

        val mode = classifyCoords(sampleCoords)
        val resolvedZone = utmZone?.zone ?: fallbackZoneNumber
        val resolvedSouthern = utmZone?.isSouthern ?: fallbackIsSouthern

        if (mode == DxfCoordMode.UTM_PROJECTED && (resolvedZone == null || resolvedSouthern == null)) {
            throw IllegalArgumentException(
                "File DXF menggunakan koordinat UTM (meter). Pilih Zona WGS 1984 UTM Indonesia terlebih dahulu."
            )
        }

        fun toGeo(x: Double, y: Double, z: Double?): GeoPoint? {
            if (!x.isFinite() || !y.isFinite()) return null
            val alt = z?.takeIf { it.isFinite() && abs(it) < 20_000.0 && abs(it) > 1e-6 }
            return when (mode) {
                DxfCoordMode.GEOGRAPHIC_WGS84 -> {
                    if (y in -85.05..85.05 && x in -180.0..180.0) {
                        GeoPoint(latitude = y, longitude = x, altitude = alt)
                    } else null
                }
                DxfCoordMode.WEB_MERCATOR_3857 -> {
                    val lon = (x / 20_037_508.342789244) * 180.0
                    val latRad = 2.0 * atan(exp((y / 20_037_508.342789244) * PI)) - (PI / 2.0)
                    val lat = Math.toDegrees(latRad)
                    if (lat in -85.05..85.05 && lon in -180.0..180.0) {
                        GeoPoint(latitude = lat, longitude = lon, altitude = alt)
                    } else null
                }
                DxfCoordMode.UTM_PROJECTED -> {
                    val p = ProjectionMath.utmToWgs84(
                        easting = x,
                        northing = y,
                        zone = resolvedZone!!,
                        isSouthern = resolvedSouthern!!
                    )
                    if (p.latitude in -85.05..85.05 && p.longitude in -180.0..180.0) {
                        p.copy(altitude = alt)
                    } else null
                }
                DxfCoordMode.UNKNOWN -> {
                    // Try geographic first, then UTM if zone available, then Web Mercator
                    if (y in -85.05..85.05 && x in -180.0..180.0) {
                        GeoPoint(latitude = y, longitude = x, altitude = alt)
                    } else if (resolvedZone != null && resolvedSouthern != null) {
                        val p = ProjectionMath.utmToWgs84(x, y, resolvedZone, resolvedSouthern)
                        if (p.latitude in -85.05..85.05 && p.longitude in -180.0..180.0) p.copy(altitude = alt) else null
                    } else null
                }
            }
        }

        val features = ArrayList<KmlFeature>(rawEntities.size)
        var seq = 0
        for (e in rawEntities) {
            val geos = ArrayList<GeoPoint>(e.points.size)
            for (pt in e.points) {
                toGeo(pt.first, pt.second, pt.third)?.let { geos.add(it) }
            }
            if (geos.isEmpty()) continue

            val resolvedAci = if (e.aci == 256 || e.aci == 0) (layerColors[e.layer] ?: 7) else abs(e.aci)
            val argb = aciToArgb(resolvedAci)
            val fillArgb = (0x38 shl 24) or (argb and 0x00FFFFFF)
            val symId = aciToAvenzaSymbolId(resolvedAci)

            val geom: KmlGeometry = when {
                geos.size == 1 -> KmlGeometry.Point(geos[0])
                e.isClosed && geos.size >= 3 -> KmlGeometry.Polygon(outerBoundary = geos)
                else -> KmlGeometry.LineString(geos)
            }

            seq++
            val attrs = LinkedHashMap<String, String>().apply {
                put("Format", "AutoCAD DXF")
                put("Layer", e.layer)
                put("Entitas", e.type)
                when (mode) {
                    DxfCoordMode.UTM_PROJECTED -> if (resolvedZone != null && resolvedSouthern != null) {
                        put("CRS Asal", "WGS 1984 / UTM $resolvedZone${if (resolvedSouthern) "S" else "N"}")
                    }
                    DxfCoordMode.WEB_MERCATOR_3857 -> put("CRS Asal", "WGS 84 / Web Mercator (EPSG:3857)")
                    DxfCoordMode.GEOGRAPHIC_WGS84 -> put("CRS Asal", "WGS 84 (EPSG:4326)")
                    else -> Unit
                }
            }
            val desc = buildString {
                if (e.textLabel.isNotBlank()) {
                    append(e.textLabel)
                    append(" • ")
                }
                append("Layer DXF: ${e.layer} (${e.type})")
            }
            features.add(
                KmlFeature(
                    id = "dxf_$seq",
                    name = e.textLabel.ifBlank { "${e.layer} #$seq" },
                    description = desc,
                    folderPath = e.layer,
                    geometries = listOf(geom),
                    style = KmlStyle(
                        lineColorArgb = argb,
                        lineWidth = 2.6f,
                        polyColorArgb = fillArgb,
                        polyFill = e.isClosed,
                        polyOutline = true,
                        iconColorArgb = argb,
                        symbolId = symId
                    ),
                    attributes = attrs
                )
            )
        }

        return KmlDocument(
            name = file.nameWithoutExtension.ifBlank { "DXF Layer" },
            features = features
        )
    }

    // =========================================================================
    // Pair Readers: ASCII (BOM/UTF-16/Latin-1/CRLF-safe) + Native Binary DXF
    // =========================================================================

    private fun readAllPairs(file: File, maxPairs: Int): List<Pair<Int, String>> {
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return emptyList()
        if (bytes.size >= 22) {
            val head = String(bytes, 0, 22, Charsets.US_ASCII)
            if (head.startsWith("AutoCAD Binary DXF")) {
                return readBinaryDxfPairs(bytes, maxPairs)
            }
        }
        return readAsciiDxfPairs(bytes, maxPairs)
    }

    private fun readAsciiDxfPairs(bytes: ByteArray, maxPairs: Int): List<Pair<Int, String>> {
        // Detect BOM (UTF-8, UTF-16LE, UTF-16BE) and decode safely without failing on Latin-1 accents
        val (charset, offset) = when {
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                Charsets.UTF_8 to 3
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                Charsets.UTF_16LE to 2
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                Charsets.UTF_16BE to 2
            else -> Charsets.ISO_8859_1 to 0
        }
        val text = decodeBestText(bytes, offset, charset)
        // Normalize CRLF and bare CR to LF strictly so blank value lines stay aligned
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')

        val pairs = ArrayList<Pair<Int, String>>(min(lines.size / 2 + 16, 250_000))
        var i = 0
        // Skip leading blank lines before first numeric group code
        while (i < lines.size && lines[i].trim().isEmpty()) i++

        while (i + 1 < lines.size && pairs.size < maxPairs) {
            val rawCode = lines[i].trim().removePrefix("\uFEFF")
            val code = rawCode.toIntOrNull()
            if (code != null) {
                pairs.add(code to lines[i + 1].trim())
                i += 2
            } else {
                i += 1
            }
        }
        return pairs
    }

    private fun decodeBestText(bytes: ByteArray, offset: Int, hinted: Charset): String {
        if (hinted != Charsets.ISO_8859_1) {
            return String(bytes, offset, bytes.size - offset, hinted)
        }
        return try {
            // Check if valid UTF-8; fall back cleanly to ISO-8859-1 for legacy AutoCAD Windows-1252 files
            val utf8 = String(bytes, offset, bytes.size - offset, Charsets.UTF_8)
            if (utf8.indexOf('\uFFFD') >= 0) {
                String(bytes, offset, bytes.size - offset, Charsets.ISO_8859_1)
            } else utf8
        } catch (_: Throwable) {
            String(bytes, offset, bytes.size - offset, Charsets.ISO_8859_1)
        }
    }

    /**
     * Decodes AutoCAD Binary DXF (R12 1-byte/2-byte codes and R13–R2024 2-byte little-endian codes).
     * Spec: 22-byte sentinel "AutoCAD Binary DXF\r\n\x1A\x00", then repeated (groupCode, typedData).
     */
    private fun readBinaryDxfPairs(bytes: ByteArray, maxPairs: Int): List<Pair<Int, String>> {
        val pairs = ArrayList<Pair<Int, String>>(4096)
        if (bytes.size <= 24) return pairs
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 22

        // Detect R12 1-byte code format vs R13+ 2-byte code format:
        // R13+ starts with Int16(0) = 0x00 0x00 followed by "SECTION\0" (0x53)
        // R12 starts with Byte(0) = 0x00 followed immediately by "SECTION\0" (0x53)
        val isR12OneByte = pos + 2 < bytes.size && bytes[pos] == 0.toByte() && bytes[pos + 1] != 0.toByte()

        fun readNullString(): String {
            val start = pos
            while (pos < bytes.size && bytes[pos] != 0.toByte()) pos++
            val str = String(bytes, start, pos - start, Charsets.ISO_8859_1).trim()
            if (pos < bytes.size) pos++ // consume null terminator
            return str
        }

        while (pos < bytes.size && pairs.size < maxPairs) {
            val code: Int = if (isR12OneByte) {
                val b = bytes[pos++].toInt() and 0xFF
                if (b == 255) {
                    if (pos + 2 > bytes.size) break
                    val c = buf.getShort(pos).toInt()
                    pos += 2
                    c
                } else b
            } else {
                if (pos + 2 > bytes.size) break
                val c = buf.getShort(pos).toInt()
                pos += 2
                c
            }

            val valueStr: String = when (code) {
                in 0..9, in 100..105, in 300..309, in 320..369, in 390..399,
                in 410..419, in 430..439, in 470..479, in 480..481, 999,
                in 1000..1009 -> readNullString()

                in 10..59, in 110..149, in 210..239, in 460..469, in 1010..1059 -> {
                    if (pos + 8 > bytes.size) break
                    val d = buf.getDouble(pos)
                    pos += 8
                    d.toString()
                }

                in 60..79, in 170..179, in 270..289, in 370..389, in 400..409, in 1060..1070 -> {
                    if (pos + 2 > bytes.size) break
                    val s = buf.getShort(pos).toInt()
                    pos += 2
                    s.toString()
                }

                in 90..99, in 420..429, in 440..459, 1071 -> {
                    if (pos + 4 > bytes.size) break
                    val iv = buf.getInt(pos)
                    pos += 4
                    iv.toString()
                }

                in 160..169 -> {
                    if (pos + 8 > bytes.size) break
                    val lv = buf.getLong(pos)
                    pos += 8
                    lv.toString()
                }

                in 290..299 -> {
                    if (pos >= bytes.size) break
                    val bv = bytes[pos++].toInt() and 0xFF
                    bv.toString()
                }

                in 310..319, 1004 -> {
                    // Binary chunk: 1-byte length followed by raw bytes
                    if (pos >= bytes.size) break
                    val len = bytes[pos++].toInt() and 0xFF
                    pos = min(bytes.size, pos + len)
                    ""
                }

                else -> readNullString()
            }

            pairs.add(code to valueStr)
            if (code == 0 && valueStr.equals("EOF", ignoreCase = true)) break
        }
        return pairs
    }

    // =========================================================================
    // Coordinate Probing & Classification
    // =========================================================================

    private fun extractSampleCoords(pairs: List<Pair<Int, String>>, maxSamples: Int): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>(maxSamples)
        var inEntities = false
        var sawEntitiesSection = false
        var lastX: Double? = null
        var pendingX = false

        fun scan(requireSection: Boolean) {
            var idx = 0
            while (idx < pairs.size && out.size < maxSamples) {
                val (code, value) = pairs[idx]
                if (code == 0 && value.equals("SECTION", ignoreCase = true) && idx + 1 < pairs.size && pairs[idx + 1].first == 2) {
                    val sec = pairs[idx + 1].second.uppercase()
                    if (sec == "ENTITIES") {
                        inEntities = true
                        sawEntitiesSection = true
                    } else {
                        inEntities = false
                    }
                    idx += 2
                    continue
                }
                if (code == 0 && value.equals("ENDSEC", ignoreCase = true)) {
                    if (inEntities && out.isNotEmpty()) break
                    inEntities = false
                    idx++
                    continue
                }
                if (!requireSection || inEntities) {
                    when (code) {
                        10, 11 -> {
                            lastX = parseNum(value)
                            pendingX = lastX != null
                        }
                        20, 21 -> {
                            if (pendingX) {
                                val x = lastX
                                val y = parseNum(value)
                                if (x != null && y != null && x.isFinite() && y.isFinite() && (abs(x) > 1e-6 || abs(y) > 1e-6)) {
                                    out.add(x to y)
                                }
                            }
                            pendingX = false
                        }
                    }
                }
                idx++
            }
        }

        scan(requireSection = true)
        if (out.isEmpty() && !sawEntitiesSection) {
            scan(requireSection = false)
        }
        return out
    }

    private fun classifyCoords(coords: List<Pair<Double, Double>>): DxfCoordMode {
        if (coords.isEmpty()) return DxfCoordMode.UNKNOWN
        var sawGeo = 0
        var sawUtm = 0
        var sawMerc = 0
        for ((x, y) in coords) {
            when {
                abs(x) <= 180.0 && abs(y) <= 90.0 -> sawGeo++
                x in 50_000.0..950_000.0 && y in -1_000_000.0..10_500_000.0 -> sawUtm++
                abs(x) in 950_000.1..20_037_509.0 && abs(y) <= 20_037_509.0 -> sawMerc++
            }
        }
        return when {
            sawUtm > 0 && sawUtm >= sawGeo && sawUtm >= sawMerc -> DxfCoordMode.UTM_PROJECTED
            sawMerc > 0 && sawMerc >= sawGeo -> DxfCoordMode.WEB_MERCATOR_3857
            sawGeo > 0 -> DxfCoordMode.GEOGRAPHIC_WGS84
            else -> DxfCoordMode.UNKNOWN
        }
    }

    // =========================================================================
    // Section Parsers: TABLES (LAYER), BLOCKS, ENTITIES
    // =========================================================================

    private fun parseLayerTable(pairs: List<Pair<Int, String>>): Map<String, Int> {
        val colors = HashMap<String, Int>()
        var section = ""
        var inLayer = false
        var curName = ""
        var curAci = 7
        var idx = 0
        while (idx < pairs.size) {
            val (code, valStr) = pairs[idx]
            if (code == 0 && valStr.equals("SECTION", ignoreCase = true) && idx + 1 < pairs.size && pairs[idx + 1].first == 2) {
                section = pairs[idx + 1].second.uppercase()
                idx += 2
                continue
            }
            if (code == 0 && valStr.equals("ENDSEC", ignoreCase = true)) {
                if (inLayer && curName.isNotEmpty()) colors[curName] = abs(curAci)
                section = ""
                inLayer = false
                idx++
                continue
            }
            if (section == "TABLES") {
                if (code == 0 && valStr.equals("LAYER", ignoreCase = true)) {
                    if (curName.isNotEmpty()) colors[curName] = abs(curAci)
                    inLayer = true
                    curName = ""
                    curAci = 7
                } else if (code == 0 && valStr.equals("ENDTAB", ignoreCase = true)) {
                    if (curName.isNotEmpty()) colors[curName] = abs(curAci)
                    inLayer = false
                    curName = ""
                } else if (inLayer) {
                    if (code == 2) curName = valStr
                    else if (code == 62) valStr.toIntOrNull()?.let { curAci = abs(it) }
                }
            }
            idx++
        }
        return colors
    }

    private fun parseBlocksSection(
        pairs: List<Pair<Int, String>>,
        layerColors: Map<String, Int>
    ): Map<String, BlockDef> {
        val blocks = HashMap<String, BlockDef>()
        var idx = 0
        var inBlocks = false

        while (idx < pairs.size) {
            val (code, valStr) = pairs[idx]
            if (code == 0 && valStr.equals("SECTION", ignoreCase = true) && idx + 1 < pairs.size && pairs[idx + 1].first == 2) {
                inBlocks = pairs[idx + 1].second.equals("BLOCKS", ignoreCase = true)
                idx += 2
                continue
            }
            if (code == 0 && valStr.equals("ENDSEC", ignoreCase = true)) {
                inBlocks = false
                idx++
                continue
            }
            if (!inBlocks) {
                idx++
                continue
            }
            if (code == 0 && valStr.equals("BLOCK", ignoreCase = true)) {
                idx++
                var bName = ""
                var bx = 0.0
                var by = 0.0
                var bz = 0.0
                while (idx < pairs.size && pairs[idx].first != 0) {
                    when (pairs[idx].first) {
                        2 -> bName = pairs[idx].second
                        10 -> parseNum(pairs[idx].second)?.let { bx = it }
                        20 -> parseNum(pairs[idx].second)?.let { by = it }
                        30 -> parseNum(pairs[idx].second)?.let { bz = it }
                    }
                    idx++
                }
                val startIdx = idx
                while (idx < pairs.size && !(pairs[idx].first == 0 && pairs[idx].second.equals("ENDBLK", ignoreCase = true))) {
                    idx++
                }
                val endIdx = idx
                if (bName.isNotEmpty() && !bName.startsWith("*Model_Space", ignoreCase = true) && !bName.startsWith("*Paper_Space", ignoreCase = true)) {
                    val subPairs = pairs.subList(startIdx, endIdx)
                    val ents = parseEntityList(subPairs, layerColors, emptyMap(), depth = 1)
                    if (ents.isNotEmpty()) {
                        blocks[bName] = BlockDef(bName, bx, by, bz, ents)
                    }
                }
                if (idx < pairs.size) idx++
                continue
            }
            idx++
        }
        return blocks
    }

    private fun parseEntitiesSection(
        pairs: List<Pair<Int, String>>,
        layerColors: Map<String, Int>,
        blocks: Map<String, BlockDef>,
        requireEntitiesSection: Boolean
    ): List<RawEntity> {
        if (!requireEntitiesSection) {
            return parseEntityList(pairs, layerColors, blocks, depth = 0)
        }
        var idx = 0
        var startIdx = -1
        var endIdx = -1
        while (idx < pairs.size) {
            val (code, valStr) = pairs[idx]
            if (code == 0 && valStr.equals("SECTION", ignoreCase = true) && idx + 1 < pairs.size && pairs[idx + 1].first == 2) {
                if (pairs[idx + 1].second.equals("ENTITIES", ignoreCase = true)) {
                    startIdx = idx + 2
                }
                idx += 2
                continue
            }
            if (startIdx >= 0 && code == 0 && valStr.equals("ENDSEC", ignoreCase = true)) {
                endIdx = idx
                break
            }
            idx++
        }
        if (startIdx < 0) return emptyList()
        val sliceEnd = if (endIdx > startIdx) endIdx else pairs.size
        return parseEntityList(pairs.subList(startIdx, sliceEnd), layerColors, blocks, depth = 0)
    }

    private fun parseEntityList(
        pairs: List<Pair<Int, String>>,
        layerColors: Map<String, Int>,
        blocks: Map<String, BlockDef>,
        depth: Int
    ): List<RawEntity> {
        val out = ArrayList<RawEntity>()
        var idx = 0

        while (idx < pairs.size) {
            val (code, valStr) = pairs[idx]
            if (code != 0) {
                idx++
                continue
            }
            val entityType = valStr.uppercase()
            idx++
            val group = ArrayList<Pair<Int, String>>(24)
            while (idx < pairs.size && pairs[idx].first != 0) {
                group.add(pairs[idx])
                idx++
            }

            val layer = group.firstOrNull { it.first == 8 }?.second?.ifBlank { "0" } ?: "0"
            val explicitAci = group.firstOrNull { it.first == 62 }?.second?.toIntOrNull()?.let { abs(it) }
            val aci = explicitAci ?: layerColors[layer] ?: 7

            when (entityType) {
                "LINE", "3DLINE" -> {
                    val x1 = dbl(group, 10); val y1 = dbl(group, 20); val z1 = dbl(group, 30)
                    val x2 = dbl(group, 11); val y2 = dbl(group, 21); val z2 = dbl(group, 31)
                    if (x1 != null && y1 != null && x2 != null && y2 != null) {
                        out.add(RawEntity(entityType, layer, aci, "", listOf(Triple(x1, y1, z1), Triple(x2, y2, z2)), false))
                    }
                }

                "LWPOLYLINE" -> {
                    val flags = group.firstOrNull { it.first == 70 }?.second?.toIntOrNull() ?: 0
                    val closed = (flags and 1) != 0
                    val elev = dbl(group, 38)
                    val rawVerts = ArrayList<Triple<Double, Double, Double>>() // x, y, bulge
                    var px: Double? = null
                    var py: Double? = null
                    var bulge = 0.0
                    fun commitVert() {
                        val vx = px; val vy = py
                        if (vx != null && vy != null) {
                            rawVerts.add(Triple(vx, vy, bulge))
                        }
                        px = null; py = null; bulge = 0.0
                    }
                    for ((c, v) in group) {
                        when (c) {
                            10 -> {
                                if (px != null && py != null) commitVert()
                                px = parseNum(v)
                            }
                            20 -> py = parseNum(v)
                            42 -> parseNum(v)?.let { bulge = it }
                        }
                    }
                    commitVert()
                    if (rawVerts.size >= 2) {
                        val pts = expandBulgeVertices(rawVerts, closed, elev)
                        out.add(RawEntity("LWPOLYLINE", layer, aci, "", pts, closed))
                    }
                }

                "POLYLINE" -> {
                    val flags = group.firstOrNull { it.first == 70 }?.second?.toIntOrNull() ?: 0
                    val closed = (flags and 1) != 0
                    val isPolyface = (flags and 64) != 0
                    val isMesh = (flags and 16) != 0
                    val vertices = ArrayList<Triple<Double, Double, Double?>>()
                    val faceIndexLists = ArrayList<IntArray>()

                    while (idx < pairs.size) {
                        if (pairs[idx].first == 0) {
                            val sub = pairs[idx].second.uppercase()
                            if (sub == "SEQEND") {
                                idx++
                                while (idx < pairs.size && pairs[idx].first != 0) idx++
                                break
                            }
                            if (sub == "VERTEX") {
                                idx++
                                var vx: Double? = null; var vy: Double? = null; var vz: Double? = null
                                var vFlags = 0
                                val fIdx = ArrayList<Int>(4)
                                while (idx < pairs.size && pairs[idx].first != 0) {
                                    val (vc, vv) = pairs[idx]
                                    when (vc) {
                                        10 -> vx = parseNum(vv)
                                        20 -> vy = parseNum(vv)
                                        30 -> vz = parseNum(vv)
                                        70 -> vFlags = vv.toIntOrNull() ?: 0
                                        71, 72, 73, 74 -> vv.toIntOrNull()?.let { if (it != 0) fIdx.add(abs(it)) }
                                    }
                                    idx++
                                }
                                val isFaceRec = (vFlags and 128) != 0 && (vFlags and 64) == 0
                                if (isFaceRec && fIdx.size >= 3) {
                                    faceIndexLists.add(fIdx.toIntArray())
                                } else if (vx != null && vy != null) {
                                    vertices.add(Triple(vx, vy, vz))
                                }
                                continue
                            }
                            break
                        }
                        idx++
                    }

                    if (isPolyface && faceIndexLists.isNotEmpty() && vertices.isNotEmpty()) {
                        for (face in faceIndexLists) {
                            val fPts = ArrayList<Triple<Double, Double, Double?>>(face.size)
                            for (oneBased in face) {
                                val vIdx = oneBased - 1
                                if (vIdx in vertices.indices) fPts.add(vertices[vIdx])
                            }
                            if (fPts.size >= 3) {
                                out.add(RawEntity("POLYFACE", layer, aci, "", fPts, true))
                            }
                        }
                    } else if (vertices.size >= 2) {
                        out.add(RawEntity(if (isMesh) "POLYMESH" else "POLYLINE", layer, aci, "", vertices, closed))
                    }
                }

                "CIRCLE" -> {
                    val cx = dbl(group, 10); val cy = dbl(group, 20); val cz = dbl(group, 30); val r = dbl(group, 40)
                    if (cx != null && cy != null && r != null && r > 0.0) {
                        val segs = 32
                        val pts = (0 until segs).map { k ->
                            val ang = 2.0 * PI * k / segs
                            Triple(cx + r * cos(ang), cy + r * sin(ang), cz)
                        }
                        out.add(RawEntity("CIRCLE", layer, aci, "", pts, true))
                    }
                }

                "ARC" -> {
                    val cx = dbl(group, 10); val cy = dbl(group, 20); val cz = dbl(group, 30); val r = dbl(group, 40)
                    if (cx != null && cy != null && r != null && r > 0.0) {
                        val startDeg = dbl(group, 50) ?: 0.0
                        val endDeg = dbl(group, 51) ?: 360.0
                        val sweep = ((endDeg - startDeg) % 360.0 + 360.0) % 360.0
                        val effSweep = if (sweep < 1e-3) 360.0 else sweep
                        val steps = (effSweep / 10.0).toInt().coerceIn(8, 36)
                        val pts = (0..steps).map { k ->
                            val rad = Math.toRadians(startDeg + effSweep * k / steps)
                            Triple(cx + r * cos(rad), cy + r * sin(rad), cz)
                        }
                        out.add(RawEntity("ARC", layer, aci, "", pts, false))
                    }
                }

                "ELLIPSE" -> {
                    val cx = dbl(group, 10); val cy = dbl(group, 20); val cz = dbl(group, 30)
                    val mx = dbl(group, 11); val my = dbl(group, 21)
                    val ratio = (dbl(group, 40) ?: 1.0).coerceIn(0.01, 100.0)
                    val t0 = dbl(group, 41) ?: 0.0
                    val t1Raw = dbl(group, 42) ?: (2.0 * PI)
                    val t1 = if (t1Raw <= t0) t1Raw + 2.0 * PI else t1Raw
                    if (cx != null && cy != null && mx != null && my != null) {
                        val a = sqrt(mx * mx + my * my)
                        val b = a * ratio
                        val rot = atan2(my, mx)
                        val steps = 32
                        val pts = (0..steps).map { k ->
                            val t = t0 + (t1 - t0) * k / steps
                            val lx = a * cos(t)
                            val ly = b * sin(t)
                            val wx = cx + lx * cos(rot) - ly * sin(rot)
                            val wy = cy + lx * sin(rot) + ly * cos(rot)
                            Triple(wx, wy, cz)
                        }
                        val isFull = abs((t1 - t0) - 2.0 * PI) < 0.05
                        out.add(RawEntity("ELLIPSE", layer, aci, "", pts, isFull))
                    }
                }

                "SPLINE", "LEADER", "MLINE" -> {
                    val fitPts = ArrayList<Triple<Double, Double, Double?>>()
                    val ctrlPts = ArrayList<Triple<Double, Double, Double?>>()
                    var px11: Double? = null; var px10: Double? = null
                    for ((c, v) in group) {
                        when (c) {
                            11 -> px11 = parseNum(v)
                            21 -> {
                                val x = px11; val y = parseNum(v)
                                if (x != null && y != null) fitPts.add(Triple(x, y, null))
                                px11 = null
                            }
                            10 -> px10 = parseNum(v)
                            20 -> {
                                val x = px10; val y = parseNum(v)
                                if (x != null && y != null) ctrlPts.add(Triple(x, y, null))
                                px10 = null
                            }
                        }
                    }
                    val chosen = if (fitPts.size >= 2) fitPts else ctrlPts
                    if (chosen.size >= 2) {
                        out.add(RawEntity(entityType, layer, aci, "", chosen, false))
                    }
                }

                "3DFACE", "SOLID", "TRACE" -> {
                    val pts = ArrayList<Triple<Double, Double, Double?>>(4)
                    val xCodes = intArrayOf(10, 11, 12, 13)
                    val yCodes = intArrayOf(20, 21, 22, 23)
                    val zCodes = intArrayOf(30, 31, 32, 33)
                    for (k in 0..3) {
                        val x = dbl(group, xCodes[k]); val y = dbl(group, yCodes[k]); val z = dbl(group, zCodes[k])
                        if (x != null && y != null) {
                            val t = Triple(x, y, z)
                            if (pts.isEmpty() || pts.last().first != x || pts.last().second != y) pts.add(t)
                        }
                    }
                    if (pts.size >= 3) {
                        out.add(RawEntity(entityType, layer, aci, "", pts, true))
                    }
                }

                "HATCH" -> {
                    // Extract outer polyline boundary vertices (10/20 pairs after code 92 boundary path flag)
                    val pts = ArrayList<Triple<Double, Double, Double?>>()
                    var inBoundary = false
                    var px: Double? = null
                    for ((c, v) in group) {
                        if (c == 92) {
                            if (pts.size >= 3) {
                                out.add(RawEntity("HATCH", layer, aci, "", pts.toList(), true))
                                pts.clear()
                            }
                            inBoundary = true
                        } else if (c == 75 || c == 97 || c == 78) {
                            inBoundary = false
                        } else if (inBoundary) {
                            if (c == 10) px = parseNum(v)
                            else if (c == 20) {
                                val x = px; val y = parseNum(v)
                                if (x != null && y != null) pts.add(Triple(x, y, null))
                                px = null
                            }
                        }
                    }
                    if (pts.size >= 3) {
                        out.add(RawEntity("HATCH", layer, aci, "", pts, true))
                    }
                }

                "POINT" -> {
                    val x = dbl(group, 10); val y = dbl(group, 20); val z = dbl(group, 30)
                    if (x != null && y != null) {
                        out.add(RawEntity("POINT", layer, aci, "", listOf(Triple(x, y, z)), false))
                    }
                }

                "TEXT", "MTEXT", "ATTRIB", "ATTDEF" -> {
                    val x = dbl(group, 10) ?: dbl(group, 11)
                    val y = dbl(group, 20) ?: dbl(group, 21)
                    val z = dbl(group, 30) ?: dbl(group, 31)
                    val rawTxt = buildString {
                        for ((c, v) in group) if (c == 3 || c == 1) append(v)
                    }
                    val cleaned = cleanMText(rawTxt)
                    if (x != null && y != null && cleaned.isNotBlank()) {
                        out.add(RawEntity(entityType, layer, aci, cleaned, listOf(Triple(x, y, z)), false))
                    }
                }

                "INSERT" -> {
                    val ix = dbl(group, 10); val iy = dbl(group, 20); val iz = dbl(group, 30) ?: 0.0
                    val sx = dbl(group, 41) ?: 1.0
                    val sy = dbl(group, 42) ?: 1.0
                    val sz = dbl(group, 43) ?: 1.0
                    val rotRad = Math.toRadians(dbl(group, 50) ?: 0.0)
                    val blockName = group.firstOrNull { it.first == 2 }?.second.orEmpty()
                    val bDef = if (depth < 4) blocks[blockName] else null
                    if (ix != null && iy != null) {
                        if (bDef != null && bDef.entities.isNotEmpty()) {
                            val cosR = cos(rotRad)
                            val sinR = sin(rotRad)
                            for (be in bDef.entities) {
                                val xPts = be.points.map { (px, py, pz) ->
                                    val lx = (px - bDef.baseX) * sx
                                    val ly = (py - bDef.baseY) * sy
                                    val wx = ix + lx * cosR - ly * sinR
                                    val wy = iy + lx * sinR + ly * cosR
                                    val wz = pz?.let { iz + (it - bDef.baseZ) * sz }
                                    Triple(wx, wy, wz)
                                }
                                val eLayer = if (be.layer == "0") layer else be.layer
                                val eAci = if (be.aci == 0) aci else be.aci
                                out.add(be.copy(layer = eLayer, aci = eAci, points = xPts))
                            }
                        } else {
                            out.add(RawEntity("BLOCK", layer, aci, blockName, listOf(Triple(ix, iy, dbl(group, 30))), false))
                        }
                    }
                }
            }
        }
        return out
    }

    private fun expandBulgeVertices(
        verts: List<Triple<Double, Double, Double>>,
        closed: Boolean,
        elev: Double?
    ): List<Triple<Double, Double, Double?>> {
        val pts = ArrayList<Triple<Double, Double, Double?>>(verts.size * 2)
        val segCount = if (closed) verts.size else verts.size - 1
        for (i in 0 until segCount) {
            val (x1, y1, bulge) = verts[i]
            val (x2, y2, _) = verts[(i + 1) % verts.size]
            pts.add(Triple(x1, y1, elev))
            if (abs(bulge) > 1e-4) {
                val dx = x2 - x1
                val dy = y2 - y1
                val chord = sqrt(dx * dx + dy * dy)
                if (chord > 1e-6) {
                    val theta = 4.0 * atan(bulge)
                    val radius = abs(chord / (2.0 * sin(theta / 2.0)))
                    val sagitta = bulge * chord / 2.0
                    val nx = -dy / chord
                    val ny = dx / chord
                    val mx = (x1 + x2) / 2.0
                    val my = (y1 + y2) / 2.0
                    val distCenter = radius - abs(sagitta)
                    val sign = if (bulge > 0) 1.0 else -1.0
                    val cx = mx + sign * distCenter * nx * (if (abs(theta) > PI) -1.0 else 1.0)
                    val cy = my + sign * distCenter * ny * (if (abs(theta) > PI) -1.0 else 1.0)
                    val a1 = atan2(y1 - cy, x1 - cx)
                    val steps = (abs(Math.toDegrees(theta)) / 18.0).toInt().coerceIn(3, 16)
                    for (k in 1 until steps) {
                        val a = a1 + theta * k / steps
                        pts.add(Triple(cx + radius * cos(a), cy + radius * sin(a), elev))
                    }
                }
            }
        }
        if (!closed && verts.isNotEmpty()) {
            val last = verts.last()
            pts.add(Triple(last.first, last.second, elev))
        }
        return pts
    }

    private fun parseNum(s: String): Double? {
        val t = s.trim()
        if (t.isEmpty()) return null
        return t.toDoubleOrNull() ?: t.replace(',', '.').toDoubleOrNull()
    }

    private fun dbl(group: List<Pair<Int, String>>, code: Int): Double? {
        return group.firstOrNull { it.first == code }?.second?.let { parseNum(it) }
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

    private fun aciToArgb(aci: Int): Int = when (aci) {
        1 -> 0xFFE53935.toInt()
        2 -> 0xFFF59E0B.toInt()
        3 -> 0xFF16A34A.toInt()
        4 -> 0xFF0891B2.toInt()
        5 -> 0xFF2563EB.toInt()
        6 -> 0xFFD946EF.toInt()
        7 -> 0xFF1E293B.toInt()
        8 -> 0xFF64748B.toInt()
        9 -> 0xFF94A3B8.toInt()
        in 10..29 -> 0xFFDC2626.toInt()
        in 30..49 -> 0xFFEA580C.toInt()
        in 50..69 -> 0xFFCA8A04.toInt()
        in 70..119 -> 0xFF15803D.toInt()
        in 120..149 -> 0xFF0284C7.toInt()
        in 150..189 -> 0xFF1D4ED8.toInt()
        in 190..229 -> 0xFF9333EA.toInt()
        in 230..249 -> 0xFFDB2777.toInt()
        else -> 0xFF0F766E.toInt()
    }

    private fun aciToAvenzaSymbolId(aci: Int): String = when (aci) {
        1, in 10..29 -> "red_pin"
        2, in 50..69 -> "yellow_pin"
        3, in 70..119 -> "green_pin"
        4, in 120..149 -> "teal_pin"
        5, in 150..189 -> "blue_pin"
        6, in 229..229, in 190..228 -> "purple_pin"
        in 30..49 -> "orange_pin"
        in 230..249 -> "pink_pin"
        8, 9 -> "gray_pin"
        else -> "indigo_pin"
    }
}
