package com.geofield.maps.kml

import com.geofield.maps.data.KmlLayerRecord
import com.geofield.maps.data.UserPlacemark
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Exports placemarks (both user-created and edited KMZ imports) + optional non-point vector layers
 * into 100% Avenza Maps iOS/Android-compatible KML 2.2 / KMZ archives:
 * - Uses official http://download.avenza.com/images/pdfmaps_icons/<name>.png for Avenza Symbols & Map Icons
 * - Bundles icons/<color>_pin_classic.png inside KMZ for Classic Symbols (matching Avenza iOS export!)
 * - Writes Avenza schema0 (<SimpleData> for Description, Grade, Selektivitas, Assay, Kategori, Photos)
 */
object KmlExporter {

    private val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)

    fun buildKmlString(
        documentName: String,
        placemarks: List<UserPlacemark>,
        vectorLayers: List<KmlLayerRecord> = emptyList(),
        isKmzBundle: Boolean = false,
        embedPhotoFilenames: Map<String, String> = emptyMap()
    ): String {
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<kml xmlns="http://www.opengis.net/kml/2.2" xmlns:gx="http://www.google.com/kml/ext/2.2">""")
        sb.appendLine("  <Document>")
        sb.appendLine("    <name>${escapeXml(documentName)}</name>")
        sb.appendLine("    <description>Diekspor dari AMM Maps v3.0 (Developer: Fitra Berlian - PT Antareja Mahada Makmur)</description>")
        sb.appendLine("""    <Schema id="schema0" name="schema0">""")
        sb.appendLine("""      <SimpleField name="Description" type="string"/>""")
        sb.appendLine("""      <SimpleField name="Grade" type="string"><displayName>Grade</displayName></SimpleField>""")
        sb.appendLine("""      <SimpleField name="Selektivitas" type="string"><displayName>Selektivitas</displayName></SimpleField>""")
        sb.appendLine("""      <SimpleField name="Assay" type="string"><displayName>Assay</displayName></SimpleField>""")
        sb.appendLine("""      <SimpleField name="Elevasi" type="string"><displayName>Elevasi (m)</displayName></SimpleField>""")
        sb.appendLine("""      <SimpleField name="kategori" type="string"><displayName>Kategori</displayName></SimpleField>""")
        sb.appendLine("""      <SimpleField name="pdfmaps_photos" type="string"><displayName>Photos</displayName></SimpleField>""")
        sb.appendLine("    </Schema>")

        val usedSymbols = placemarks
            .map { AvenzaSymbolCatalog.byId(it.symbolId) }
            .distinctBy { it.id }

        for (sym in usedSymbols) {
            val styleId = "avenza_${sym.id}"
            val href = if (isKmzBundle && sym.bundleInKmzIconsDir) {
                sym.kmzBundledHref
            } else {
                sym.avenzaRemoteHref
            }
            sb.appendLine("""    <Style id="$styleId">""")
            sb.appendLine("      <IconStyle>")
            sb.appendLine("        <Icon>")
            sb.appendLine("          <href>${escapeXml(href)}</href>")
            sb.appendLine("        </Icon>")
            sb.appendLine("""        <hotSpot x="0.5" xunits="fraction" y="0.5" yunits="fraction"/>""")
            sb.appendLine("      </IconStyle>")
            sb.appendLine("    </Style>")
        }

        val grouped = placemarks.groupBy { it.folderPath.trim() }
        for ((folderName, groupItems) in grouped) {
            val inFolder = folderName.isNotEmpty()
            val indent = if (inFolder) "      " else "    "
            if (inFolder) {
                sb.appendLine("    <Folder>")
                sb.appendLine("      <name>${escapeXml(folderName)}</name>")
            }
            for (pm in groupItems) {
                appendPlacemarkXml(sb, pm, indent, embedPhotoFilenames[pm.id])
            }
            if (inFolder) {
                sb.appendLine("    </Folder>")
            }
        }

        var vecIdx = 0
        for (layer in vectorLayers) {
            if (!layer.isVisible) continue
            val nonPointFeatures = layer.document?.features?.filter { feat ->
                feat.geometries.any { it is KmlGeometry.LineString || it is KmlGeometry.Polygon }
            }.orEmpty()
            if (nonPointFeatures.isEmpty()) continue

            sb.appendLine("    <Folder>")
            sb.appendLine("      <name>${escapeXml(layer.name)}</name>")
            for (feat in nonPointFeatures) {
                vecIdx++
                val vecStyleId = "vec_$vecIdx"
                sb.appendLine("""      <Style id="$vecStyleId">""")
                sb.appendLine("        <LineStyle>")
                sb.appendLine("          <color>${argbIntToKmlColor(feat.style.lineColorArgb)}</color>")
                sb.appendLine("          <width>${feat.style.lineWidth}</width>")
                sb.appendLine("        </LineStyle>")
                sb.appendLine("        <PolyStyle>")
                sb.appendLine("          <color>${argbIntToKmlColor(feat.style.polyColorArgb)}</color>")
                sb.appendLine("          <fill>${if (feat.style.polyFill) 1 else 0}</fill>")
                sb.appendLine("          <outline>${if (feat.style.polyOutline) 1 else 0}</outline>")
                sb.appendLine("        </PolyStyle>")
                sb.appendLine("      </Style>")

                for (geom in feat.geometries) {
                    if (geom is KmlGeometry.Point) continue
                    sb.appendLine("      <Placemark>")
                    sb.appendLine("        <name>${escapeXml(feat.name)}</name>")
                    if (feat.description.isNotBlank()) {
                        sb.appendLine("        <description><![CDATA[${feat.description}]]></description>")
                    }
                    sb.appendLine("        <styleUrl>#$vecStyleId</styleUrl>")
                    when (geom) {
                        is KmlGeometry.LineString -> {
                            sb.appendLine("        <LineString><coordinates>")
                            sb.append("          ")
                            sb.appendLine(geom.coordinates.joinToString(" ") { pt ->
                                String.format(Locale.US, "%.7f,%.7f,%.1f", pt.longitude, pt.latitude, pt.altitude ?: 0.0)
                            })
                            sb.appendLine("        </coordinates></LineString>")
                        }
                        is KmlGeometry.Polygon -> {
                            sb.appendLine("        <Polygon><outerBoundaryIs><LinearRing><coordinates>")
                            sb.append("          ")
                            sb.appendLine(geom.outerBoundary.joinToString(" ") { pt ->
                                String.format(Locale.US, "%.7f,%.7f,%.1f", pt.longitude, pt.latitude, pt.altitude ?: 0.0)
                            })
                            sb.appendLine("        </coordinates></LinearRing></outerBoundaryIs></Polygon>")
                        }
                        else -> Unit
                    }
                    sb.appendLine("      </Placemark>")
                }
            }
            sb.appendLine("    </Folder>")
        }

        sb.appendLine("  </Document>")
        sb.appendLine("</kml>")
        return sb.toString()
    }

    private fun appendPlacemarkXml(
        sb: StringBuilder,
        pm: UserPlacemark,
        indent: String,
        photoEntry: String?
    ) {
        val sym = AvenzaSymbolCatalog.byId(pm.symbolId)
        val styleId = "avenza_${sym.id}"
        val miningSummary = pm.miningSummary()
        val descText = buildString {
            if (miningSummary.isNotBlank()) append(miningSummary)
            if (pm.description.isNotBlank()) {
                if (isNotEmpty()) append("\n")
                append(pm.description)
            }
            if (photoEntry != null) {
                if (isNotEmpty()) append("\n")
                append("""<img src="files/$photoEntry" width="320"/>""")
            }
        }

        sb.appendLine("$indent<Placemark>")
        sb.appendLine("$indent  <name>${escapeXml(pm.title)}</name>")
        if (descText.isNotBlank()) {
            sb.appendLine("$indent  <description><![CDATA[$descText]]></description>")
        }
        sb.appendLine("$indent  <TimeStamp><when>${isoFormat.format(Date(pm.createdAt))}</when></TimeStamp>")
        sb.appendLine("$indent  <styleUrl>#$styleId</styleUrl>")
        sb.appendLine("$indent  <ExtendedData>")
        sb.appendLine("""$indent    <SchemaData schemaUrl="#schema0">""")
        if (pm.description.isNotBlank()) {
            sb.appendLine("""$indent      <SimpleData name="Description">${escapeXml(pm.description)}</SimpleData>""")
        }
        if (pm.oreGrade.isNotBlank()) {
            sb.appendLine("""$indent      <SimpleData name="Grade">${escapeXml(pm.oreGrade)}</SimpleData>""")
        }
        if (pm.miningMethod.isNotBlank()) {
            sb.appendLine("""$indent      <SimpleData name="Selektivitas">${escapeXml(pm.miningMethod)}</SimpleData>""")
        }
        if (pm.assayValue.isNotBlank()) {
            sb.appendLine("""$indent      <SimpleData name="Assay">${escapeXml(pm.assayValue)}</SimpleData>""")
        }
        if (pm.altitude != null) {
            sb.appendLine(
                String.format(
                    Locale.US,
                    """$indent      <SimpleData name="Elevasi">%.1f m</SimpleData>""",
                    pm.altitude
                )
            )
        }
        if (pm.category.isNotBlank()) {
            sb.appendLine("""$indent      <SimpleData name="kategori">${escapeXml(pm.category)}</SimpleData>""")
        }
        if (photoEntry != null) {
            sb.appendLine("""$indent      <SimpleData name="pdfmaps_photos">${escapeXml("files/$photoEntry")}</SimpleData>""")
        }
        sb.appendLine("$indent    </SchemaData>")
        val skipKeys = setOf("description", "grade", "selektivitas", "assay", "elevasi", "kategori", "pdfmaps_photos")
        for ((k, v) in pm.attributes) {
            if (k.lowercase(Locale.US) in skipKeys) continue
            sb.appendLine("""$indent    <Data name="${escapeXml(k)}"><value>${escapeXml(v)}</value></Data>""")
        }
        if (pm.gpsAccuracyMeters != null) {
            sb.appendLine(
                String.format(
                    Locale.US,
                    """$indent    <Data name="akurasi_gps_m"><value>%.1f</value></Data>""",
                    pm.gpsAccuracyMeters
                )
            )
        }
        sb.appendLine("$indent  </ExtendedData>")
        sb.appendLine("$indent  <Point>")
        val alt = pm.altitude ?: 0.0
        sb.appendLine(
            String.format(
                Locale.US,
                "$indent    <coordinates>%.7f,%.7f,%.1f</coordinates>",
                pm.longitude,
                pm.latitude,
                alt
            )
        )
        sb.appendLine("$indent  </Point>")
        sb.appendLine("$indent</Placemark>")
    }

    fun exportKmlFile(
        outputFile: File,
        documentName: String,
        placemarks: List<UserPlacemark>,
        vectorLayers: List<KmlLayerRecord> = emptyList()
    ): File {
        outputFile.parentFile?.mkdirs()
        outputFile.writeText(
            buildKmlString(
                documentName = documentName,
                placemarks = placemarks,
                vectorLayers = vectorLayers,
                isKmzBundle = false
            ),
            Charsets.UTF_8
        )
        return outputFile
    }

    fun exportKmzFile(
        outputFile: File,
        documentName: String,
        placemarks: List<UserPlacemark>,
        vectorLayers: List<KmlLayerRecord> = emptyList(),
        iconBytesProvider: ((String) -> ByteArray?)? = null
    ): File {
        outputFile.parentFile?.mkdirs()
        val photoMap = mutableMapOf<String, String>()
        val photoFiles = mutableListOf<Pair<String, File>>()

        for (pm in placemarks) {
            val path = pm.photoPath ?: continue
            val f = File(path)
            if (f.exists() && f.isFile) {
                val entryName = "${pm.id}_${f.name}"
                photoMap[pm.id] = entryName
                photoFiles.add(entryName to f)
            }
        }

        val bundledIcons = LinkedHashMap<String, ByteArray>()
        if (iconBytesProvider != null) {
            val classicSyms = placemarks
                .map { AvenzaSymbolCatalog.byId(it.symbolId) }
                .filter { it.bundleInKmzIconsDir }
                .distinctBy { it.id }
            for (sym in classicSyms) {
                val bytes = iconBytesProvider(sym.id)
                if (bytes != null && bytes.isNotEmpty()) {
                    bundledIcons[sym.kmzBundledHref] = bytes
                }
            }
        }

        val kmlContent = buildKmlString(
            documentName = documentName,
            placemarks = placemarks,
            vectorLayers = vectorLayers,
            isKmzBundle = bundledIcons.isNotEmpty(),
            embedPhotoFilenames = photoMap
        )

        ZipOutputStream(FileOutputStream(outputFile)).use { zos ->
            zos.putNextEntry(ZipEntry("doc.kml"))
            zos.write(kmlContent.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            for ((entryPath, bytes) in bundledIcons) {
                zos.putNextEntry(ZipEntry(entryPath))
                zos.write(bytes)
                zos.closeEntry()
            }

            for ((entryName, photoFile) in photoFiles) {
                zos.putNextEntry(ZipEntry("files/$entryName"))
                photoFile.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        return outputFile
    }

    fun argbHexToKmlColor(hex: String): String {
        val clean = hex.trim().removePrefix("#")
        return when (clean.length) {
            6 -> {
                val r = clean.substring(0, 2)
                val g = clean.substring(2, 4)
                val b = clean.substring(4, 6)
                "ff$b$g$r".lowercase(Locale.US)
            }
            8 -> {
                val a = clean.substring(0, 2)
                val r = clean.substring(2, 4)
                val g = clean.substring(4, 6)
                val b = clean.substring(6, 8)
                "$a$b$g$r".lowercase(Locale.US)
            }
            else -> "ff3539e5"
        }
    }

    private fun argbIntToKmlColor(argb: Int): String {
        val a = (argb ushr 24) and 0xFF
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return String.format(Locale.US, "%02x%02x%02x%02x", a, b, g, r)
    }

    private fun escapeXml(input: String): String {
        return input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}
