package com.geofield.maps.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.geofield.maps.dxf.DxfCoordMode
import com.geofield.maps.dxf.DxfParser
import com.geofield.maps.geopdf.GeoPdfParser
import com.geofield.maps.geopdf.GeoPdfTransform
import com.geofield.maps.geopdf.IndonesiaUtmCatalog
import com.geofield.maps.geopdf.IndonesiaUtmZone
import com.geofield.maps.geopdf.PdfPageRenderer
import com.geofield.maps.kml.AvenzaIconCache
import com.geofield.maps.kml.AvenzaSymbolCatalog
import com.geofield.maps.kml.KmlDocument
import com.geofield.maps.kml.KmlExporter
import com.geofield.maps.kml.KmlGeometry
import com.geofield.maps.kml.KmlParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class KmlImportResult(
    val layer: KmlLayerRecord,
    val importedPointsCount: Int,
    val vectorShapesCount: Int
)

class DxfNeedsUtmZoneException(
    val layerId: String,
    val displayName: String,
    val stagedFile: File
) : Exception("Pilih Zona WGS 1984 UTM Indonesia untuk file DXF ini.")

class MapRepository(private val context: Context) {

    private val db = MapDatabase(context)

    private val mapsDir: File get() = File(context.filesDir, "maps").apply { mkdirs() }
    private val thumbsDir: File get() = File(context.filesDir, "thumbnails").apply { mkdirs() }
    private val kmlDir: File get() = File(context.filesDir, "kml").apply { mkdirs() }
    private val photosDir: File get() = File(context.filesDir, "photos").apply { mkdirs() }
    private val exportsDir: File get() = File(context.filesDir, "exports").apply { mkdirs() }

    suspend fun getAllMaps(): List<PdfMapRecord> = withContext(Dispatchers.IO) {
        db.getAllMaps()
    }

    suspend fun importPdfFromUri(uri: Uri): PdfMapRecord = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val displayName = resolveDisplayName(uri) ?: "Peta_${id.take(6)}.pdf"
        val cleanTitle = displayName.substringBeforeLast(".")
        val targetFile = File(mapsDir, "$id.pdf")

        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(targetFile).use { output ->
                input.copyTo(output)
            }
        } ?: throw IllegalStateException("Gagal membaca file PDF yang dipilih.")

        registerPdfFile(id, cleanTitle, targetFile)
    }

    suspend fun importPdfFromLocalFile(sourceFile: File, customTitle: String): PdfMapRecord = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val cleanTitle = customTitle.trim().removeSuffix(".pdf").ifBlank { "Peta_Weekly_${id.take(6)}" }
        val targetFile = File(mapsDir, "$id.pdf")
        sourceFile.inputStream().use { input ->
            FileOutputStream(targetFile).use { output ->
                input.copyTo(output)
            }
        }
        registerPdfFile(id, cleanTitle, targetFile)
    }

    suspend fun copyPlacemarksToMap(sourceMapId: String, targetMap: PdfMapRecord): Int = withContext(Dispatchers.IO) {
        val srcPoints = db.getPlacemarksForMap(sourceMapId)
        if (srcPoints.isEmpty()) return@withContext 0
        var copied = 0
        for (pm in srcPoints) {
            val newPage = if (!targetMap.isOsmMap && targetMap.transform.isGeoreferenced) {
                targetMap.transform.geoToPage(pm.latitude, pm.longitude)
            } else null
            val cloned = pm.copy(
                id = UUID.randomUUID().toString(),
                mapId = targetMap.id,
                sourceLayerId = null,
                pageX = newPage?.x,
                pageY = newPage?.y
            )
            db.upsertPlacemark(cloned)
            copied++
        }
        copied
    }

    suspend fun deletePlacemarksByIds(ids: Collection<String>) = withContext(Dispatchers.IO) {
        for (id in ids) {
            db.deletePlacemark(id)
        }
    }

    private suspend fun registerPdfFile(id: String, title: String, pdfFile: File): PdfMapRecord {
        val transform = GeoPdfParser.parse(pdfFile, 0)
        val thumbFile = File(thumbsDir, "$id.jpg")
        val thumbOk = PdfPageRenderer.generateThumbnail(pdfFile, thumbFile)
        val renderedMeta = runCatching {
            android.os.ParcelFileDescriptor.open(
                pdfFile,
                android.os.ParcelFileDescriptor.MODE_READ_ONLY
            ).use { pfd ->
                android.graphics.pdf.PdfRenderer(pfd).use { it.pageCount }
            }
        }.getOrDefault(1)

        val now = System.currentTimeMillis()
        val record = PdfMapRecord(
            id = id,
            name = title,
            filePath = pdfFile.absolutePath,
            thumbnailPath = if (thumbOk) thumbFile.absolutePath else null,
            transform = transform,
            pageCount = renderedMeta,
            createdAt = now,
            lastOpenedAt = now
        )
        db.insertMap(record)
        return record
    }

    suspend fun createOsmMap(customName: String): PdfMapRecord = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val cleanName = customName.trim().ifBlank { "Peta OSM Lapangan" }
        val now = System.currentTimeMillis()
        val osmTransform = GeoPdfTransform(
            isGeoreferenced = true,
            standard = "OpenStreetMap (XYZ)",
            crsName = "WGS 84 / Web Mercator (EPSG:3857)",
            projectionType = com.geofield.maps.geopdf.MapProjectionType.WEB_MERCATOR,
            minLat = -11.0,
            maxLat = 6.0,
            minLon = 95.0,
            maxLon = 141.0
        )
        val record = PdfMapRecord(
            id = id,
            name = cleanName,
            filePath = "osm://default",
            thumbnailPath = null,
            transform = osmTransform,
            pageCount = 1,
            createdAt = now,
            lastOpenedAt = now
        )
        db.insertMap(record)
        record
    }

    suspend fun touchMapOpened(mapId: String) = withContext(Dispatchers.IO) {
        db.touchMapOpened(mapId)
    }

    suspend fun updateMapTransform(mapId: String, transform: GeoPdfTransform) = withContext(Dispatchers.IO) {
        db.updateMapTransform(mapId, transform)
    }

    suspend fun deleteMap(record: PdfMapRecord) = withContext(Dispatchers.IO) {
        val layers = db.getLayersForMap(record.id)
        val placemarks = db.getPlacemarksForMap(record.id)
        db.deleteMap(record.id)
        if (!record.isOsmMap) {
            runCatching { File(record.filePath).delete() }
        }
        record.thumbnailPath?.let { runCatching { File(it).delete() } }
        layers.forEach {
            runCatching { File(it.filePath).delete() }
            runCatching { File("${it.filePath}.utm").delete() }
        }
        placemarks.forEach { pm -> pm.photoPath?.let { runCatching { File(it).delete() } } }
    }

    // --- Placemarks ---

    suspend fun getPlacemarks(mapId: String): List<UserPlacemark> = withContext(Dispatchers.IO) {
        db.getPlacemarksForMap(mapId)
    }

    suspend fun savePlacemark(placemark: UserPlacemark) = withContext(Dispatchers.IO) {
        db.upsertPlacemark(placemark)
    }

    suspend fun deletePlacemark(placemark: UserPlacemark) = withContext(Dispatchers.IO) {
        db.deletePlacemark(placemark.id)
        placemark.photoPath?.let { runCatching { File(it).delete() } }
    }

    suspend fun importPhotoFromUri(uri: Uri): String = withContext(Dispatchers.IO) {
        val target = File(photosDir, "photo_${UUID.randomUUID().toString().take(8)}.jpg")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("Gagal membaca foto.")
        target.absolutePath
    }

    fun createCameraPhotoFile(): File {
        return File(photosDir, "cam_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}.jpg")
    }

    // --- KML / KMZ / DXF Layers ---

    suspend fun getLoadedLayers(mapId: String): List<KmlLayerRecord> = withContext(Dispatchers.IO) {
        db.getLayersForMap(mapId).map { layer ->
            val file = File(layer.filePath)
            val parsed = if (file.exists()) {
                runCatching { parseStoredLayerFile(file) }.getOrNull()
            } else null
            layer.copy(document = parsed)
        }
    }

    private fun parseStoredLayerFile(file: File): KmlDocument {
        if (file.extension.equals("dxf", ignoreCase = true)) {
            val sidecar = File("${file.absolutePath}.utm")
            val zoneId = if (sidecar.exists()) runCatching { sidecar.readText().trim() }.getOrNull() else null
            val utmZone = if (!zoneId.isNullOrBlank() && !zoneId.equals("WGS84", ignoreCase = true)) {
                IndonesiaUtmCatalog.byId(zoneId)
            } else null
            return DxfParser.parseFile(file, utmZone = utmZone)
        }
        return KmlParser.parseFile(file)
    }

    suspend fun importKmlOrKmzFromUri(
        mapId: String,
        transform: GeoPdfTransform,
        uri: Uri,
        selectedUtmZone: IndonesiaUtmZone = IndonesiaUtmCatalog.AUTO
    ): KmlImportResult = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri) ?: "layer.kmz"
        val lower = displayName.lowercase()
        val id = UUID.randomUUID().toString()

        val initialExt = when {
            lower.endsWith(".dxf") -> "dxf"
            lower.endsWith(".kmz") -> "kmz"
            lower.endsWith(".kml") -> "kml"
            else -> "tmp"
        }
        var targetFile = File(kmlDir, "$id.$initialExt")

        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(targetFile).use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("Gagal membaca file layer.")

        // Detect DXF even if file manager stripped extension
        val isDxf = initialExt == "dxf" || (initialExt == "tmp" && looksLikeDxfFile(targetFile))
        if (initialExt == "tmp") {
            val detectedExt = when {
                isDxf -> "dxf"
                isZipHeader(targetFile) -> "kmz"
                else -> "kml"
            }
            val renamed = File(kmlDir, "$id.$detectedExt")
            if (targetFile.renameTo(renamed)) {
                targetFile = renamed
            }
        }

        if (isDxf) {
            importDxfFileIntoMap(
                mapId = mapId,
                transform = transform,
                layerId = id,
                displayName = displayName,
                targetFile = targetFile,
                selectedUtmZone = selectedUtmZone
            )
        } else {
            importParsedDocumentIntoMap(
                mapId = mapId,
                transform = transform,
                layerId = id,
                displayName = displayName,
                targetFile = targetFile,
                parsed = KmlParser.parseFile(targetFile),
                defaultCategory = "Impor KMZ"
            )
        }
    }

    suspend fun completePendingDxfImport(
        mapId: String,
        transform: GeoPdfTransform,
        layerId: String,
        displayName: String,
        stagedFile: File,
        chosenUtmZone: IndonesiaUtmZone
    ): KmlImportResult = withContext(Dispatchers.IO) {
        importDxfFileIntoMap(
            mapId = mapId,
            transform = transform,
            layerId = layerId,
            displayName = displayName,
            targetFile = stagedFile,
            selectedUtmZone = chosenUtmZone
        )
    }

    private fun importDxfFileIntoMap(
        mapId: String,
        transform: GeoPdfTransform,
        layerId: String,
        displayName: String,
        targetFile: File,
        selectedUtmZone: IndonesiaUtmZone
    ): KmlImportResult {
        val probe = DxfParser.probeCoordinateMode(targetFile)

        val resolvedZone: IndonesiaUtmZone? = when {
            probe.mode != DxfCoordMode.UTM_PROJECTED -> null
            selectedUtmZone.zone != null && selectedUtmZone.isSouthern != null -> selectedUtmZone
            transform.utmZone != null && transform.utmSouthern != null ->
                IndonesiaUtmCatalog.fromZoneAndHemisphere(transform.utmZone, transform.utmSouthern)
            else -> throw DxfNeedsUtmZoneException(layerId, displayName, targetFile)
        }

        val parsed = DxfParser.parseFile(
            file = targetFile,
            utmZone = resolvedZone,
            fallbackZoneNumber = transform.utmZone,
            fallbackIsSouthern = transform.utmSouthern
        )
        if (parsed.features.isEmpty()) {
            runCatching { targetFile.delete() }
            throw IllegalArgumentException("Tidak ada geometri valid di dalam file DXF ini.")
        }

        // Persist UTM zone sidecar so reopening this map later reloads DXF with exact projection
        val sidecar = File("${targetFile.absolutePath}.utm")
        sidecar.writeText(resolvedZone?.id ?: "WGS84")

        return importParsedDocumentIntoMap(
            mapId = mapId,
            transform = transform,
            layerId = layerId,
            displayName = displayName,
            targetFile = targetFile,
            parsed = parsed,
            defaultCategory = "Impor DXF"
        )
    }

    private fun looksLikeDxfFile(file: File): Boolean {
        return runCatching {
            val head = file.inputStream().use {
                val b = ByteArray(512)
                val n = it.read(b)
                if (n > 0) String(b, 0, n, Charsets.US_ASCII) else ""
            }
            head.contains("SECTION") && (head.contains("HEADER") || head.contains("ENTITIES") || head.contains("TABLES"))
        }.getOrDefault(false)
    }

    private fun isZipHeader(file: File): Boolean {
        return runCatching {
            file.inputStream().use {
                val b = ByteArray(2)
                it.read(b) == 2 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()
            }
        }.getOrDefault(false)
    }

    private fun importParsedDocumentIntoMap(
        mapId: String,
        transform: GeoPdfTransform,
        layerId: String,
        displayName: String,
        targetFile: File,
        parsed: KmlDocument,
        defaultCategory: String
    ): KmlImportResult {
        val layerName = displayName.substringBeforeLast(".").ifBlank { parsed.name }
        val now = System.currentTimeMillis()

        val record = KmlLayerRecord(
            id = layerId,
            mapId = mapId,
            name = layerName,
            filePath = targetFile.absolutePath,
            isVisible = true,
            featureCount = parsed.features.size,
            createdAt = now,
            document = parsed
        )
        db.insertLayer(record)

        val importedPoints = mutableListOf<UserPlacemark>()
        var vectorShapes = 0

        for (feat in parsed.features) {
            val sym = AvenzaSymbolCatalog.byId(feat.style.symbolId)
            val attrLookup = feat.attributes.entries.associate { it.key.lowercase() to it.value }
            val oreGrade = attrLookup["grade"] ?: attrLookup["ore_grade"] ?: ""
            val miningMethod = attrLookup["selektivitas"] ?: attrLookup["mining_method"] ?: ""
            val assayVal = attrLookup["assay"] ?: attrLookup["assay_value"] ?: ""

            // If description begins with auto-generated mining summary line, strip duplicate prefix cleanly
            val cleanDescription = attrLookup["description"]
                ?.takeIf { it.isNotBlank() }
                ?: feat.description

            for (geom in feat.geometries) {
                when (geom) {
                    is KmlGeometry.Point -> {
                        val pt = geom.coordinate
                        val pagePt = if (transform.isGeoreferenced) {
                            transform.geoToPage(pt.latitude, pt.longitude)
                        } else null
                        val folder = feat.folderPath.ifBlank { layerName }
                        val category = attrLookup["kategori"]
                            ?.takeIf { it.isNotBlank() }
                            ?: folder.substringAfterLast(" / ").ifBlank { defaultCategory }
                        importedPoints.add(
                            UserPlacemark(
                                id = UUID.randomUUID().toString(),
                                mapId = mapId,
                                title = feat.name,
                                description = cleanDescription,
                                category = category,
                                colorHex = sym.fallbackColorHex,
                                symbolId = sym.id,
                                sourceLayerId = layerId,
                                folderPath = folder,
                                oreGrade = oreGrade,
                                miningMethod = miningMethod,
                                assayValue = assayVal,
                                attributes = feat.attributes,
                                latitude = pt.latitude,
                                longitude = pt.longitude,
                                altitude = pt.altitude,
                                pageX = pagePt?.x,
                                pageY = pagePt?.y,
                                gpsAccuracyMeters = null,
                                photoPath = null,
                                createdAt = feat.timestampMillis ?: now,
                                updatedAt = now
                            )
                        )
                    }
                    is KmlGeometry.LineString, is KmlGeometry.Polygon -> vectorShapes++
                }
            }
        }

        if (importedPoints.isNotEmpty()) {
            db.insertPlacemarksBatch(importedPoints)
        }

        return KmlImportResult(
            layer = record,
            importedPointsCount = importedPoints.size,
            vectorShapesCount = vectorShapes
        )
    }

    suspend fun setLayerVisibility(layerId: String, visible: Boolean) = withContext(Dispatchers.IO) {
        db.updateLayerVisibility(layerId, visible)
    }

    suspend fun deleteLayer(layer: KmlLayerRecord) = withContext(Dispatchers.IO) {
        db.deletePlacemarksBySourceLayer(layer.id)
        db.deleteLayer(layer.id)
        runCatching { File(layer.filePath).delete() }
        runCatching { File("${layer.filePath}.utm").delete() }
    }

    // --- Export KML / KMZ ---

    suspend fun exportPlacemarks(
        mapName: String,
        placemarks: List<UserPlacemark>,
        vectorLayers: List<KmlLayerRecord>,
        asKmz: Boolean
    ): File = withContext(Dispatchers.IO) {
        val safeName = mapName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32).ifBlank { "AMM_Maps" }
        val ext = if (asKmz) "kmz" else "kml"
        val outFile = File(exportsDir, "${safeName}_export_${System.currentTimeMillis() / 1000}.$ext")
        if (asKmz) {
            KmlExporter.exportKmzFile(
                outputFile = outFile,
                documentName = mapName,
                placemarks = placemarks,
                vectorLayers = vectorLayers,
                iconBytesProvider = { symId -> AvenzaIconCache.readAssetBytes(context, symId) }
            )
        } else {
            KmlExporter.exportKmlFile(
                outputFile = outFile,
                documentName = mapName,
                placemarks = placemarks,
                vectorLayers = vectorLayers
            )
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } ?: uri.lastPathSegment
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }
}
