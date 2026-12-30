package com.geofield.maps.field

import com.geofield.maps.data.UserPlacemark
import com.geofield.maps.geopdf.GeoPdfTransform
import com.geofield.maps.geopdf.IndonesiaUtmZone
import com.geofield.maps.geopdf.ProjectionMath
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Auto-mapping CSV / Excel (.csv UTF-8 BOM) importer & exporter for AMM Maps mining points.
 * Supports WGS84 Lat/Lon and WGS84 UTM Indonesia (Easting/Northing) with Grade/Selectivity/Assay/RL.
 */
object CsvExcelPointCodec {

    data class CsvImportSummary(
        val placemarks: List<UserPlacemark>,
        val skippedRows: Int,
        val detectedMode: String
    )

    fun parseCsvText(
        rawText: String,
        mapId: String,
        transform: GeoPdfTransform,
        selectedUtmZone: IndonesiaUtmZone
    ): CsvImportSummary {
        val cleaned = rawText.removePrefix("\uFEFF")
        val lines = cleaned.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return CsvImportSummary(emptyList(), 0, "Kosong")

        val delimiter = detectDelimiter(lines.first())
        val firstRow = splitCsvLine(lines.first(), delimiter)
        val hasHeader = firstRow.any { cell ->
            val low = cell.lowercase(Locale.US)
            low.contains("lat") || low.contains("lon") || low.contains("east") || low.contains("north") ||
                low.contains("nama") || low.contains("name") || low.contains("title") || low == "x" || low == "y"
        }

        val headers = if (hasHeader) firstRow.map { it.trim().lowercase(Locale.US) } else emptyList()
        val dataLines = if (hasHeader) lines.drop(1) else lines

        fun colIdx(vararg keys: String): Int {
            if (headers.isEmpty()) return -1
            for (k in keys) {
                val exact = headers.indexOfFirst { it == k }
                if (exact >= 0) return exact
            }
            for (k in keys) {
                val partial = headers.indexOfFirst { it.contains(k) }
                if (partial >= 0) return partial
            }
            return -1
        }

        val nameIdx = colIdx("name", "nama", "title", "point", "patok", "hole", "id", "label")
        val latIdx = colIdx("latitude", "lat", "lintang")
        val lonIdx = colIdx("longitude", "lon", "lng", "long", "bujur")
        val eastIdx = colIdx("easting", "utm_x", "x_utm", "x", "me")
        val northIdx = colIdx("northing", "utm_y", "y_utm", "y", "mn")
        val elevIdx = colIdx("rl", "elev", "elevation", "altitude", "alt", "z", "mdpl")
        val gradeIdx = colIdx("grade", "ore_grade", "sap", "material")
        val methodIdx = colIdx("selektivitas", "selectivity", "metode", "method", "mining_method")
        val assayIdx = colIdx("assay", "ni", "fe", "kadar")
        val descIdx = colIdx("description", "deskripsi", "keterangan", "notes", "note", "remarks")
        val symbolIdx = colIdx("symbol", "simbol", "icon")

        val utmZoneNum = selectedUtmZone.zone ?: 51
        val utmSouthern = selectedUtmZone.isSouthern ?: true

        val result = mutableListOf<UserPlacemark>()
        var skipped = 0
        var usedUtm = false
        var usedLatLon = false
        val now = System.currentTimeMillis()

        dataLines.forEachIndexed { idx, line ->
            val cols = splitCsvLine(line, delimiter)
            if (cols.size < 2) {
                skipped++
                return@forEachIndexed
            }

            fun getStr(i: Int): String = if (i in cols.indices) cols[i].trim() else ""
            fun getNum(i: Int): Double? = getStr(i).replace(",", ".").toDoubleOrNull()

            var lat: Double? = null
            var lon: Double? = null

            val rawLat = getNum(latIdx)
            val rawLon = getNum(lonIdx)
            val rawE = getNum(eastIdx)
            val rawN = getNum(northIdx)

            when {
                rawLat != null && rawLon != null && rawLat in -90.0..90.0 && rawLon in -180.0..180.0 -> {
                    lat = rawLat; lon = rawLon; usedLatLon = true
                }
                rawE != null && rawN != null && rawE in 100000.0..950000.0 && rawN in 0.0..10000000.0 -> {
                    val geo = ProjectionMath.utmToWgs84(rawE, rawN, utmZoneNum, utmSouthern)
                    lat = geo.latitude; lon = geo.longitude; usedUtm = true
                }
                !hasHeader -> {
                    // Fallback headerless format: Name, X/Lon, Y/Lat, [Z] OR X, Y, [Z]
                    val n0 = getNum(0)
                    val n1 = getNum(1)
                    val n2 = getNum(2)
                    if (n0 == null && n1 != null && n2 != null) {
                        if (n1 in 100000.0..950000.0 && n2 in 0.0..10000000.0) {
                            val g = ProjectionMath.utmToWgs84(n1, n2, utmZoneNum, utmSouthern)
                            lat = g.latitude; lon = g.longitude; usedUtm = true
                        } else if (n1 in -90.0..90.0 && n2 in -180.0..180.0) {
                            lat = n1; lon = n2; usedLatLon = true
                        }
                    } else if (n0 != null && n1 != null) {
                        if (n0 in 100000.0..950000.0 && n1 in 0.0..10000000.0) {
                            val g = ProjectionMath.utmToWgs84(n0, n1, utmZoneNum, utmSouthern)
                            lat = g.latitude; lon = g.longitude; usedUtm = true
                        } else if (n0 in -90.0..90.0 && n1 in -180.0..180.0) {
                            lat = n0; lon = n1; usedLatLon = true
                        }
                    }
                }
            }

            if (lat == null || lon == null) {
                skipped++
                return@forEachIndexed
            }

            val title = getStr(nameIdx).ifBlank {
                if (!hasHeader && getNum(0) == null) getStr(0).ifBlank { "CSV-${idx + 1}" }
                else "CSV-${idx + 1}"
            }
            val elev = getNum(elevIdx) ?: if (!hasHeader) getNum(3) else null
            val grade = getStr(gradeIdx)
            val method = getStr(methodIdx)
            val assay = getStr(assayIdx)
            val desc = getStr(descIdx)
            val sym = getStr(symbolIdx).ifBlank {
                when {
                    grade.contains("SAP 1", true) -> "red_pin"
                    grade.contains("SAP 2", true) -> "orange_pin"
                    grade.contains("SAP 3", true) -> "yellow_pin"
                    grade.contains("Low", true) -> "green_pin"
                    else -> "blue_pin"
                }
            }

            val pagePt = if (transform.isGeoreferenced) transform.geoToPage(lat, lon) else null
            result.add(
                UserPlacemark(
                    id = UUID.randomUUID().toString(),
                    mapId = mapId,
                    title = title,
                    description = desc,
                    category = if (grade.isNotBlank()) "Grade Control" else "Impor CSV",
                    colorHex = "#2196F3",
                    symbolId = sym,
                    oreGrade = grade,
                    miningMethod = method,
                    assayValue = assay,
                    latitude = lat,
                    longitude = lon,
                    altitude = elev,
                    pageX = pagePt?.x,
                    pageY = pagePt?.y,
                    createdAt = now + idx,
                    updatedAt = now + idx
                )
            )
        }

        val modeLabel = when {
            usedUtm && usedLatLon -> "UTM + Lat/Lon"
            usedUtm -> "UTM ${utmZoneNum}${if (utmSouthern) "S" else "N"}"
            else -> "WGS84 Lat/Lon"
        }
        return CsvImportSummary(result, skipped, modeLabel)
    }

    fun exportToCsvFile(
        outFile: File,
        placemarks: List<UserPlacemark>,
        selectedUtmZone: IndonesiaUtmZone
    ): File {
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        // UTF-8 BOM so Microsoft Excel opens Indonesian characters & columns cleanly
        sb.append('\uFEFF')
        sb.appendLine("No,Nama,Zona_UTM,Easting_X,Northing_Y,Latitude,Longitude,Elevasi_RL,Grade,Selektivitas,Assay,Kategori,Simbol,Keterangan,Waktu")

        placemarks.forEachIndexed { idx, pm ->
            val utm = ProjectionMath.wgs84ToUtm(pm.latitude, pm.longitude, selectedUtmZone.zone, selectedUtmZone.isSouthern)
            val hemi = if (utm.isSouthern) "S" else "N"
            val row = listOf(
                (idx + 1).toString(),
                pm.title,
                "${utm.zone}$hemi",
                String.format(Locale.US, "%.2f", utm.easting),
                String.format(Locale.US, "%.2f", utm.northing),
                String.format(Locale.US, "%.6f", pm.latitude),
                String.format(Locale.US, "%.6f", pm.longitude),
                pm.altitude?.let { String.format(Locale.US, "%.2f", it) } ?: "",
                pm.oreGrade,
                pm.miningMethod,
                pm.assayValue,
                pm.category,
                pm.symbolId,
                pm.description,
                dateFmt.format(Date(pm.createdAt))
            )
            sb.appendLine(row.joinToString(",") { escapeCsv(it) })
        }

        outFile.writeText(sb.toString(), Charsets.UTF_8)
        return outFile
    }

    private fun detectDelimiter(headerLine: String): Char {
        val commas = headerLine.count { it == ',' }
        val semis = headerLine.count { it == ';' }
        val tabs = headerLine.count { it == '\t' }
        return when {
            tabs >= commas && tabs >= semis && tabs > 0 -> '\t'
            semis > commas -> ';'
            else -> ','
        }
    }

    private fun splitCsvLine(line: String, delimiter: Char): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c == '"') {
                if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                    cur.append('"')
                    i++
                } else {
                    inQuotes = !inQuotes
                }
            } else if (c == delimiter && !inQuotes) {
                out.add(cur.toString())
                cur.clear()
            } else {
                cur.append(c)
            }
            i++
        }
        out.add(cur.toString())
        return out
    }

    private fun escapeCsv(value: String): String {
        return if (value.contains(',') || value.contains('"') || value.contains('\n')) {
            "\"${value.replace("\"", "\"\"")}\""
        } else value
    }
}
