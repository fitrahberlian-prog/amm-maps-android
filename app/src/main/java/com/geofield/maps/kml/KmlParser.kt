package com.geofield.maps.kml

import com.geofield.maps.geopdf.GeoPoint
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Full-featured KML and KMZ parser with native Avenza Maps compatibility:
 * - KMZ ZIP extraction (doc.kml or any .kml inside archive)
 * - Point, LineString, Polygon (outer + inner holes), and MultiGeometry
 * - Folder hierarchy, name, description, TimeStamp, ExtendedData (Data & SimpleData)
 * - Style & StyleMap resolution with Avenza <Icon><href> symbol mapping & KML aabbggrr color decoding
 */
object KmlParser {

    fun parseFile(file: File): KmlDocument {
        val lower = file.name.lowercase()
        return if (lower.endsWith(".kmz") || isZipHeader(file)) {
            FileInputStream(file).use { parseKmzStream(it, file.nameWithoutExtension) }
        } else {
            FileInputStream(file).use { parseKmlStream(it, file.nameWithoutExtension) }
        }
    }

    fun parseKmzStream(input: InputStream, fallbackName: String = "Layer KMZ"): KmlDocument {
        val kmlEntries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.lowercase().endsWith(".kml")) {
                    kmlEntries[entry.name] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        if (kmlEntries.isEmpty()) {
            return KmlDocument(fallbackName, emptyList())
        }

        val docEntry = kmlEntries.entries.firstOrNull {
            it.key.equals("doc.kml", ignoreCase = true) ||
                it.key.lowercase().endsWith("/doc.kml")
        }
        if (docEntry != null) {
            return parseKmlStream(ByteArrayInputStream(docEntry.value), fallbackName)
        }

        val allFeatures = mutableListOf<KmlFeature>()
        var docName = fallbackName
        for ((entryName, bytes) in kmlEntries) {
            val parsed = parseKmlStream(ByteArrayInputStream(bytes), entryName)
            if (docName == fallbackName && parsed.name.isNotBlank()) {
                docName = parsed.name
            }
            allFeatures.addAll(parsed.features)
        }
        return KmlDocument(docName, allFeatures)
    }

    fun parseKmlStream(input: InputStream, fallbackName: String = "Layer KML"): KmlDocument {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isIgnoringComments = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val builder = factory.newDocumentBuilder()
        val doc = builder.parse(input)
        doc.documentElement.normalize()

        // Pass 1: Collect all <Style> and <StyleMap> definitions by ID
        val stylesById = mutableMapOf<String, KmlStyle>()
        val styleMapsById = mutableMapOf<String, String>()

        val styleNodes = doc.getElementsByTagName("Style")
        for (i in 0 until styleNodes.length) {
            val el = styleNodes.item(i) as? Element ?: continue
            val id = el.getAttribute("id")?.trim()
            if (!id.isNullOrEmpty()) {
                stylesById[id] = parseStyleElement(el)
            }
        }

        val styleMapNodes = doc.getElementsByTagName("StyleMap")
        for (i in 0 until styleMapNodes.length) {
            val el = styleMapNodes.item(i) as? Element ?: continue
            val id = el.getAttribute("id")?.trim() ?: continue
            if (id.isEmpty()) continue
            val pairs = directChildElements(el, "Pair")
            val normalPair = pairs.firstOrNull {
                childText(it, "key").equals("normal", ignoreCase = true)
            } ?: pairs.firstOrNull()
            val targetUrl = normalPair?.let { childText(it, "styleUrl") }?.trim()
            if (!targetUrl.isNullOrEmpty()) {
                styleMapsById[id] = targetUrl.removePrefix("#")
            }
        }

        val rootDocEl = doc.getElementsByTagName("Document").let {
            if (it.length > 0) it.item(0) as? Element else null
        }
        val docName = rootDocEl?.let { childText(it, "name") }?.takeIf { it.isNotBlank() } ?: fallbackName

        val features = mutableListOf<KmlFeature>()
        traverseElement(
            element = doc.documentElement,
            folderStack = mutableListOf(),
            stylesById = stylesById,
            styleMapsById = styleMapsById,
            out = features
        )

        return KmlDocument(name = docName, features = features)
    }

    private fun traverseElement(
        element: Element,
        folderStack: MutableList<String>,
        stylesById: Map<String, KmlStyle>,
        styleMapsById: Map<String, String>,
        out: MutableList<KmlFeature>
    ) {
        val children = element.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val child = node as Element
            when (localName(child.tagName)) {
                "Document" -> traverseElement(child, folderStack, stylesById, styleMapsById, out)
                "Folder" -> {
                    val fname = childText(child, "name")?.trim().orEmpty()
                    if (fname.isNotEmpty()) folderStack.add(fname)
                    traverseElement(child, folderStack, stylesById, styleMapsById, out)
                    if (fname.isNotEmpty() && folderStack.isNotEmpty()) {
                        folderStack.removeAt(folderStack.lastIndex)
                    }
                }
                "Placemark" -> {
                    parsePlacemark(child, folderStack.joinToString(" / "), stylesById, styleMapsById)
                        ?.let { out.add(it) }
                }
            }
        }
    }

    private fun parsePlacemark(
        el: Element,
        folderPath: String,
        stylesById: Map<String, KmlStyle>,
        styleMapsById: Map<String, String>
    ): KmlFeature? {
        val geometries = mutableListOf<KmlGeometry>()
        extractGeometries(el, geometries)
        if (geometries.isEmpty()) return null

        val id = el.getAttribute("id")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val name = childText(el, "name")?.trim()?.takeIf { it.isNotBlank() } ?: "Fitur Tanpa Nama"
        val attributes = parseExtendedData(el)
        val rawDesc = childText(el, "description")?.trim().orEmpty()
        val schemaDesc = attributes.entries.firstOrNull { it.key.equals("Description", ignoreCase = true) }?.value.orEmpty()
        val cleanDesc = cleanHtmlDescription(rawDesc.ifBlank { schemaDesc })

        val timestampMillis = directChildElements(el, "TimeStamp").firstOrNull()
            ?.let { childText(it, "when") }
            ?.let { parseIsoTimestamp(it) }

        val inlineStyleEl = directChildElements(el, "Style").firstOrNull()
        val styleUrl = childText(el, "styleUrl")?.trim()?.removePrefix("#")
        val resolvedStyle = when {
            inlineStyleEl != null -> parseStyleElement(inlineStyleEl)
            styleUrl != null -> {
                val mappedId = styleMapsById[styleUrl] ?: styleUrl
                stylesById[mappedId] ?: KmlStyle()
            }
            else -> KmlStyle()
        }

        return KmlFeature(
            id = id,
            name = name,
            description = cleanDesc,
            folderPath = folderPath,
            geometries = geometries,
            style = resolvedStyle,
            attributes = attributes,
            timestampMillis = timestampMillis
        )
    }

    private fun extractGeometries(parent: Element, out: MutableList<KmlGeometry>) {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val child = node as Element
            when (localName(child.tagName)) {
                "Point" -> {
                    val coords = parseCoordinatesText(childText(child, "coordinates"))
                    coords.firstOrNull()?.let { out.add(KmlGeometry.Point(it)) }
                }
                "LineString" -> {
                    val coords = parseCoordinatesText(childText(child, "coordinates"))
                    if (coords.size >= 2) out.add(KmlGeometry.LineString(coords))
                }
                "LinearRing" -> {
                    val coords = parseCoordinatesText(childText(child, "coordinates"))
                    if (coords.size >= 3) out.add(KmlGeometry.Polygon(coords))
                }
                "Polygon" -> {
                    val outerEl = directChildElements(child, "outerBoundaryIs").firstOrNull()
                    val outerRing = outerEl?.let { directChildElements(it, "LinearRing").firstOrNull() }
                    val outerCoords = parseCoordinatesText(outerRing?.let { childText(it, "coordinates") })
                    if (outerCoords.size >= 3) {
                        val inners = directChildElements(child, "innerBoundaryIs").mapNotNull { innerEl ->
                            val ring = directChildElements(innerEl, "LinearRing").firstOrNull()
                            val c = parseCoordinatesText(ring?.let { childText(it, "coordinates") })
                            if (c.size >= 3) c else null
                        }
                        out.add(KmlGeometry.Polygon(outerCoords, inners))
                    }
                }
                "MultiGeometry" -> extractGeometries(child, out)
            }
        }
    }

    fun parseCoordinatesText(raw: String?): List<GeoPoint> {
        if (raw.isNullOrBlank()) return emptyList()
        val result = mutableListOf<GeoPoint>()
        val tokens = raw.trim().split(Regex("\\s+"))
        for (token in tokens) {
            if (token.isBlank()) continue
            val parts = token.split(",")
            if (parts.size < 2) continue
            val lon = parts[0].trim().toDoubleOrNull() ?: continue
            val lat = parts[1].trim().toDoubleOrNull() ?: continue
            val alt = parts.getOrNull(2)?.trim()?.toDoubleOrNull()
            if (lat in -90.0..90.0 && lon in -180.0..180.0) {
                result.add(GeoPoint(latitude = lat, longitude = lon, altitude = alt))
            }
        }
        return result
    }

    private fun parseExtendedData(placemark: Element): Map<String, String> {
        val ext = directChildElements(placemark, "ExtendedData").firstOrNull() ?: return emptyMap()
        val map = LinkedHashMap<String, String>()

        for (dataEl in directChildElements(ext, "Data")) {
            val key = dataEl.getAttribute("name")?.trim().orEmpty()
            val value = childText(dataEl, "value")?.trim().orEmpty()
            if (key.isNotEmpty() && value.isNotEmpty()) {
                map[key] = value
            }
        }
        for (schemaEl in directChildElements(ext, "SchemaData")) {
            for (simpleEl in directChildElements(schemaEl, "SimpleData")) {
                val key = simpleEl.getAttribute("name")?.trim().orEmpty()
                val value = simpleEl.textContent?.trim().orEmpty()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    map[key] = value
                }
            }
        }
        return map
    }

    private fun parseStyleElement(styleEl: Element): KmlStyle {
        var lineColor = 0xFF1565C0.toInt()
        var lineWidth = 3.0f
        var polyColor = 0x551565C0
        var polyFill = true
        var polyOutline = true
        var iconColor: Int? = null
        var iconHref: String? = null

        directChildElements(styleEl, "LineStyle").firstOrNull()?.let { ls ->
            childText(ls, "color")?.let { parseKmlColorToArgb(it)?.let { c -> lineColor = c } }
            childText(ls, "width")?.trim()?.toFloatOrNull()?.let { w ->
                lineWidth = w.coerceIn(1f, 12f)
            }
        }
        directChildElements(styleEl, "PolyStyle").firstOrNull()?.let { ps ->
            childText(ps, "color")?.let { parseKmlColorToArgb(it)?.let { c -> polyColor = c } }
            childText(ps, "fill")?.trim()?.let { polyFill = it != "0" && !it.equals("false", true) }
            childText(ps, "outline")?.trim()?.let { polyOutline = it != "0" && !it.equals("false", true) }
        }
        directChildElements(styleEl, "IconStyle").firstOrNull()?.let { ic ->
            childText(ic, "color")?.let { parseKmlColorToArgb(it)?.let { c -> iconColor = c } }
            directChildElements(ic, "Icon").firstOrNull()?.let { iconEl ->
                iconHref = childText(iconEl, "href")?.trim()
            }
        }

        val resolvedSymbol = AvenzaSymbolCatalog.resolveFromIconHref(iconHref, iconColor)
        val effectiveIconColor = iconColor ?: try {
            (0xFF000000L or resolvedSymbol.fallbackColorHex.removePrefix("#").toLong(16)).toInt()
        } catch (_: Exception) {
            0xFFE53935.toInt()
        }

        return KmlStyle(
            lineColorArgb = lineColor,
            lineWidth = lineWidth,
            polyColorArgb = polyColor,
            polyFill = polyFill,
            polyOutline = polyOutline,
            iconColorArgb = effectiveIconColor,
            iconHref = iconHref,
            symbolId = resolvedSymbol.id
        )
    }

    fun parseKmlColorToArgb(raw: String): Int? {
        val hex = raw.trim().removePrefix("#")
        if (hex.length != 8) return null
        val a = hex.substring(0, 2).toIntOrNull(16) ?: return null
        val b = hex.substring(2, 4).toIntOrNull(16) ?: return null
        val g = hex.substring(4, 6).toIntOrNull(16) ?: return null
        val r = hex.substring(6, 8).toIntOrNull(16) ?: return null
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun parseIsoTimestamp(raw: String): Long? {
        val cleaned = raw.trim()
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss"
        )
        for (pat in patterns) {
            try {
                val sdf = SimpleDateFormat(pat, Locale.US)
                if (pat.endsWith("'Z'")) sdf.timeZone = TimeZone.getTimeZone("UTC")
                val dt = sdf.parse(cleaned)
                if (dt != null) return dt.time
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun cleanHtmlDescription(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</p>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&nbsp;", " ")
            .trim()
    }

    private fun isZipHeader(file: File): Boolean {
        return try {
            FileInputStream(file).use { fis ->
                val buf = ByteArray(4)
                val read = fis.read(buf)
                read >= 2 && buf[0] == 0x50.toByte() && buf[1] == 0x4B.toByte()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun localName(tagName: String): String {
        val idx = tagName.indexOf(':')
        return if (idx >= 0) tagName.substring(idx + 1) else tagName
    }

    private fun directChildElements(parent: Element, name: String): List<Element> {
        val out = mutableListOf<Element>()
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) {
                val el = n as Element
                if (localName(el.tagName) == name) out.add(el)
            }
        }
        return out
    }

    private fun childText(parent: Element, childName: String): String? {
        return directChildElements(parent, childName).firstOrNull()?.textContent
    }
}
