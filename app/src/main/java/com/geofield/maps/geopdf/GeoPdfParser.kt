package com.geofield.maps.geopdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Extracts geospatial georeferencing metadata from GeoPDF / Geospatial PDF files.
 * Supports:
 *  1) ISO 32000-1 / Adobe Supplement to ISO 32000 (/VP -> /BBox + /Measure /Subtype /GEO)
 *     used by QGIS, ArcGIS Pro, GDAL, USGS Topo, and Avenza.
 *  2) OGC / TerraGo GeoPDF (/LGIDict -> /CTM or /Registration + /Projection).
 */
object GeoPdfParser {

    data class DetectedCrs(
        val name: String,
        val projectionType: MapProjectionType,
        val utmZone: Int? = null,
        val utmSouthern: Boolean? = null
    )

    data class PageBox(
        val llx: Double,
        val lly: Double,
        val urx: Double,
        val ury: Double,
        val rotation: Int
    ) {
        val width: Double get() = urx - llx
        val height: Double get() = ury - lly
    }

    fun parse(file: File, pageIndex: Int = 0): GeoPdfTransform {
        var doc: PDDocument? = null
        return try {
            doc = PDDocument.load(file)
            if (doc.numberOfPages <= pageIndex) {
                return GeoPdfTransform.nonGeoreferenced()
            }
            val page = doc.getPage(pageIndex)
            parsePage(page)
        } catch (_: Exception) {
            GeoPdfTransform.nonGeoreferenced()
        } finally {
            try {
                doc?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun parsePage(page: PDPage): GeoPdfTransform {
        val crop = page.cropBox ?: page.mediaBox
        val rotation = ((page.rotation % 360) + 360) % 360
        val pageBox = PageBox(
            llx = crop.lowerLeftX.toDouble(),
            lly = crop.lowerLeftY.toDouble(),
            urx = crop.upperRightX.toDouble(),
            ury = crop.upperRightY.toDouble(),
            rotation = rotation
        )

        val pageDict = page.cosObject

        // 1. Try ISO 32000 /VP (Viewports)
        parseIso32000Viewports(pageDict, pageBox)?.let { return it }

        // 2. Try OGC / TerraGo /LGIDict
        parseLgiDictionaries(pageDict, pageBox)?.let { return it }

        return GeoPdfTransform.nonGeoreferenced(
            pageWidthPt = if (rotation == 90 || rotation == 270) pageBox.height else pageBox.width,
            pageHeightPt = if (rotation == 90 || rotation == 270) pageBox.width else pageBox.height,
            rotationDegrees = rotation
        )
    }

    private fun parseIso32000Viewports(pageDict: COSDictionary, pageBox: PageBox): GeoPdfTransform? {
        val vpObj = resolve(pageDict.getDictionaryObject(COSName.getPDFName("VP"))) as? COSArray
            ?: return null

        var bestTransform: GeoPdfTransform? = null
        var bestArea = -1.0

        for (i in 0 until vpObj.size()) {
            val vpDict = resolve(vpObj.get(i)) as? COSDictionary ?: continue
            val bboxArr = resolve(vpDict.getDictionaryObject(COSName.BBOX)) as? COSArray ?: continue
            val bbox = toDoubleList(bboxArr)
            if (bbox.size < 4) continue

            val measureDict = resolve(vpDict.getDictionaryObject(COSName.getPDFName("Measure"))) as? COSDictionary
                ?: continue

            val subtype = measureDict.getNameAsString(COSName.SUBTYPE)
            val gptsArr = resolve(
                measureDict.getDictionaryObject(COSName.getPDFName("lgit:GPTS"))
                    ?: measureDict.getDictionaryObject(COSName.getPDFName("GPTS"))
            ) as? COSArray ?: continue

            if (subtype != null && subtype != "GEO") continue

            val gpts = toDoubleList(gptsArr)
            if (gpts.size < 4) continue

            val lptsArr = resolve(
                measureDict.getDictionaryObject(COSName.getPDFName("lgit:LPTS"))
                    ?: measureDict.getDictionaryObject(COSName.getPDFName("LPTS"))
            ) as? COSArray
            val boundsArr = resolve(
                measureDict.getDictionaryObject(COSName.getPDFName("lgit:Bounds"))
                    ?: measureDict.getDictionaryObject(COSName.getPDFName("Bounds"))
            ) as? COSArray

            val lpts = lptsArr?.let { toDoubleList(it) }
            val bounds = boundsArr?.let { toDoubleList(it) }

            val gcsDict = resolve(measureDict.getDictionaryObject(COSName.getPDFName("GCS"))) as? COSDictionary
            val wkt = gcsDict?.let { extractString(it.getDictionaryObject(COSName.getPDFName("WKT"))) }
            val epsg = gcsDict?.let { extractInt(it.getDictionaryObject(COSName.getPDFName("EPSG"))) }
            val gcsType = gcsDict?.getNameAsString(COSName.TYPE)

            val detectedCrs = detectProjectionFromWktOrEpsg(wkt, epsg, gcsType)

            val transform = buildIso32000Transform(
                bbox = bbox,
                gpts = gpts,
                lpts = lpts,
                bounds = bounds,
                crs = detectedCrs,
                pageBox = pageBox
            ) ?: continue

            val area = transform.viewportRect.area
            if (area > bestArea) {
                bestArea = area
                bestTransform = transform
            }
        }

        return bestTransform
    }

    /**
     * Pure-Kotlin ISO 32000 Viewport -> GeoPdfTransform builder (unit-testable without Android runtime).
     */
    fun buildIso32000Transform(
        bbox: List<Double>,
        gpts: List<Double>,
        lpts: List<Double>?,
        bounds: List<Double>?,
        crs: DetectedCrs,
        pageBox: PageBox
    ): GeoPdfTransform? {
        if (bbox.size < 4 || gpts.size < 4) return null

        val effectiveLpts = when {
            lpts != null && lpts.size >= gpts.size -> lpts
            bounds != null && bounds.size >= gpts.size -> bounds
            gpts.size == 8 -> listOf(0.0, 1.0, 0.0, 0.0, 1.0, 0.0, 1.0, 1.0)
            else -> return null
        }

        val count = min(gpts.size, effectiveLpts.size) / 2
        if (count < 2) return null

        val pagePoints = ArrayList<PagePoint>(count)
        val geoPoints = ArrayList<GeoPoint>(count)

        val bx0 = bbox[0]
        val by0 = bbox[1]
        val bx1 = bbox[2]
        val by1 = bbox[3]

        for (i in 0 until count) {
            val lat = gpts[i * 2]
            val lon = gpts[i * 2 + 1]
            if (lat < -90.5 || lat > 90.5 || lon < -180.5 || lon > 180.5) continue

            val u = effectiveLpts[i * 2]
            val v = effectiveLpts[i * 2 + 1]

            // ISO 32000 linear interpolation along BBox vector [x0, y0] -> [x1, y1]
            val xPdf = bx0 + u * (bx1 - bx0)
            val yPdf = by0 + v * (by1 - by0)

            pagePoints.add(pdfPointToNormalizedPage(xPdf, yPdf, pageBox))
            geoPoints.add(GeoPoint(lat, lon))
        }

        if (pagePoints.size < 2) return null

        // Compute normalized viewport bounding box on rendered page
        val vpCorners = listOf(
            pdfPointToNormalizedPage(bx0, by0, pageBox),
            pdfPointToNormalizedPage(bx1, by0, pageBox),
            pdfPointToNormalizedPage(bx1, by1, pageBox),
            pdfPointToNormalizedPage(bx0, by1, pageBox)
        )
        val vpRect = NormalizedRect(
            left = vpCorners.minOf { it.x }.coerceIn(0.0, 1.0),
            top = vpCorners.minOf { it.y }.coerceIn(0.0, 1.0),
            right = vpCorners.maxOf { it.x }.coerceIn(0.0, 1.0),
            bottom = vpCorners.maxOf { it.y }.coerceIn(0.0, 1.0)
        )

        val outW = if (pageBox.rotation == 90 || pageBox.rotation == 270) pageBox.height else pageBox.width
        val outH = if (pageBox.rotation == 90 || pageBox.rotation == 270) pageBox.width else pageBox.height

        return GeoPdfTransform.fromControlPoints(
            standard = "ISO 32000-1 (GeoPDF)",
            crsName = crs.name,
            projectionType = crs.projectionType,
            utmZone = crs.utmZone,
            utmSouthern = crs.utmSouthern,
            pageWidthPt = outW,
            pageHeightPt = outH,
            rotationDegrees = pageBox.rotation,
            viewportRect = vpRect,
            pagePoints = pagePoints,
            geoPoints = geoPoints
        )
    }

    /**
     * Parses OGC / TerraGo GeoPDF /LGIDict (supports both /Registration and /CTM).
     */
    private fun parseLgiDictionaries(pageDict: COSDictionary, pageBox: PageBox): GeoPdfTransform? {
        val raw = resolve(pageDict.getDictionaryObject(COSName.getPDFName("LGIDict"))) ?: return null
        val dicts = when (raw) {
            is COSDictionary -> listOf(raw)
            is COSArray -> (0 until raw.size()).mapNotNull { resolve(raw.get(it)) as? COSDictionary }
            else -> emptyList()
        }
        if (dicts.isEmpty()) return null

        var best: GeoPdfTransform? = null
        var bestArea = -1.0

        for (lgi in dicts) {
            val projDict = resolve(lgi.getDictionaryObject(COSName.getPDFName("Projection"))) as? COSDictionary
            val crs = detectLgiProjection(projDict)

            val neatlineArr = resolve(lgi.getDictionaryObject(COSName.getPDFName("Neatline"))) as? COSArray
            val neatlineVals = neatlineArr?.let { toDoubleList(it) }
            val vpRect = if (neatlineVals != null && neatlineVals.size >= 4) {
                val pts = (0 until neatlineVals.size / 2).map { idx ->
                    pdfPointToNormalizedPage(neatlineVals[idx * 2], neatlineVals[idx * 2 + 1], pageBox)
                }
                NormalizedRect(
                    left = pts.minOf { it.x }.coerceIn(0.0, 1.0),
                    top = pts.minOf { it.y }.coerceIn(0.0, 1.0),
                    right = pts.maxOf { it.x }.coerceIn(0.0, 1.0),
                    bottom = pts.maxOf { it.y }.coerceIn(0.0, 1.0)
                )
            } else {
                NormalizedRect(0.0, 0.0, 1.0, 1.0)
            }

            // Try /Registration first (array of [pdfX, pdfY, worldX, worldY])
            val regArr = resolve(lgi.getDictionaryObject(COSName.getPDFName("Registration"))) as? COSArray
            if (regArr != null && regArr.size() >= 2) {
                val pagePts = mutableListOf<PagePoint>()
                val geoPts = mutableListOf<GeoPoint>()
                for (i in 0 until regArr.size()) {
                    val entry = resolve(regArr.get(i)) as? COSArray ?: continue
                    val nums = toDoubleList(entry)
                    if (nums.size < 4) continue
                    val px = nums[0]
                    val py = nums[1]
                    val wx = nums[2]
                    val wy = nums[3]
                    pagePts.add(pdfPointToNormalizedPage(px, py, pageBox))
                    geoPts.add(worldToGeoForCrs(wx, wy, crs))
                }
                if (pagePts.size >= 2) {
                    val outW = if (pageBox.rotation == 90 || pageBox.rotation == 270) pageBox.height else pageBox.width
                    val outH = if (pageBox.rotation == 90 || pageBox.rotation == 270) pageBox.width else pageBox.height
                    val t = GeoPdfTransform.fromControlPoints(
                        standard = "OGC TerraGo (LGIDict)",
                        crsName = crs.name,
                        projectionType = crs.projectionType,
                        utmZone = crs.utmZone,
                        utmSouthern = crs.utmSouthern,
                        pageWidthPt = outW,
                        pageHeightPt = outH,
                        rotationDegrees = pageBox.rotation,
                        viewportRect = vpRect,
                        pagePoints = pagePts,
                        geoPoints = geoPts
                    )
                    if (t != null && vpRect.area > bestArea) {
                        bestArea = vpRect.area
                        best = t
                    }
                    continue
                }
            }

            // Fallback to /CTM [a b c d e f]: worldX = a*pdfX + c*pdfY + e, worldY = b*pdfX + d*pdfY + f
            val ctmArr = resolve(lgi.getDictionaryObject(COSName.getPDFName("CTM"))) as? COSArray
            val ctm = ctmArr?.let { toDoubleList(it) }
            if (ctm != null && ctm.size >= 6) {
                val a = ctm[0]; val b = ctm[1]; val c = ctm[2]
                val d = ctm[3]; val e = ctm[4]; val f = ctm[5]
                val cornersPdf = listOf(
                    pageBox.llx to pageBox.lly,
                    pageBox.urx to pageBox.lly,
                    pageBox.urx to pageBox.ury,
                    pageBox.llx to pageBox.ury
                )
                val pagePts = cornersPdf.map { (x, y) -> pdfPointToNormalizedPage(x, y, pageBox) }
                val geoPts = cornersPdf.map { (x, y) ->
                    val wx = a * x + c * y + e
                    val wy = b * x + d * y + f
                    worldToGeoForCrs(wx, wy, crs)
                }
                val outW = if (pageBox.rotation == 90 || pageBox.rotation == 270) pageBox.height else pageBox.width
                val outH = if (pageBox.rotation == 90 || pageBox.rotation == 270) pageBox.width else pageBox.height
                val t = GeoPdfTransform.fromControlPoints(
                    standard = "OGC TerraGo (LGIDict CTM)",
                    crsName = crs.name,
                    projectionType = crs.projectionType,
                    utmZone = crs.utmZone,
                    utmSouthern = crs.utmSouthern,
                    pageWidthPt = outW,
                    pageHeightPt = outH,
                    rotationDegrees = pageBox.rotation,
                    viewportRect = vpRect,
                    pagePoints = pagePts,
                    geoPoints = geoPts
                )
                if (t != null && vpRect.area > bestArea) {
                    bestArea = vpRect.area
                    best = t
                }
            }
        }
        return best
    }

    private fun worldToGeoForCrs(wx: Double, wy: Double, crs: DetectedCrs): GeoPoint {
        return when (crs.projectionType) {
            MapProjectionType.GEOGRAPHIC_WGS84 -> GeoPoint(latitude = wy, longitude = wx)
            MapProjectionType.UTM -> ProjectionMath.utmToWgs84(
                easting = wx,
                northing = wy,
                zone = crs.utmZone ?: 48,
                isSouthern = crs.utmSouthern ?: true
            )
            MapProjectionType.WEB_MERCATOR -> ProjectionMath.webMercatorToWgs84(wx, wy)
        }
    }

    private fun detectLgiProjection(projDict: COSDictionary?): DetectedCrs {
        if (projDict == null) {
            return DetectedCrs("WGS 84 (EPSG:4326)", MapProjectionType.GEOGRAPHIC_WGS84)
        }
        val projType = extractString(projDict.getDictionaryObject(COSName.getPDFName("ProjectionType")))
            ?.uppercase() ?: ""
        return when (projType) {
            "UT", "TM" -> {
                val zone = extractInt(projDict.getDictionaryObject(COSName.getPDFName("Zone")))
                    ?: extractDouble(projDict.getDictionaryObject(COSName.getPDFName("CentralMeridian")))?.let {
                        ProjectionMath.utmZoneForLongitude(it)
                    } ?: 48
                val hemi = extractString(projDict.getDictionaryObject(COSName.getPDFName("Hemisphere")))
                    ?.uppercase()
                val falseNorthing = extractDouble(projDict.getDictionaryObject(COSName.getPDFName("FalseNorthing")))
                val isSouth = when {
                    hemi != null -> hemi.startsWith("S")
                    falseNorthing != null -> falseNorthing > 1000000.0
                    else -> false
                }
                val suffix = if (isSouth) "S" else "N"
                DetectedCrs("WGS 84 / UTM Zone $zone$suffix", MapProjectionType.UTM, zone, isSouth)
            }
            "MC", "ME" -> DetectedCrs("WGS 84 / Web Mercator (EPSG:3857)", MapProjectionType.WEB_MERCATOR)
            else -> DetectedCrs("WGS 84 (EPSG:4326)", MapProjectionType.GEOGRAPHIC_WGS84)
        }
    }

    /**
     * Parses WKT and/or EPSG integer code to identify UTM zones, Web Mercator, or WGS84 Geographic.
     */
    fun detectProjectionFromWktOrEpsg(
        wkt: String?,
        epsg: Int?,
        gcsType: String? = null
    ): DetectedCrs {
        // Check well-known EPSG codes first
        if (epsg != null) {
            when (epsg) {
                4326 -> return DetectedCrs("WGS 84 (EPSG:4326)", MapProjectionType.GEOGRAPHIC_WGS84)
                3857, 900913, 3785 -> return DetectedCrs("Web Mercator (EPSG:3857)", MapProjectionType.WEB_MERCATOR)
                in 32601..32660 -> {
                    val zone = epsg - 32600
                    return DetectedCrs("WGS 84 / UTM Zone ${zone}N (EPSG:$epsg)", MapProjectionType.UTM, zone, false)
                }
                in 32701..32760 -> {
                    val zone = epsg - 32700
                    return DetectedCrs("WGS 84 / UTM Zone ${zone}S (EPSG:$epsg)", MapProjectionType.UTM, zone, true)
                }
            }
        }

        if (!wkt.isNullOrBlank()) {
            val upper = wkt.uppercase()

            // Web Mercator / Pseudo-Mercator
            if (upper.contains("PSEUDO_MERCATOR") ||
                upper.contains("AUXILIARY_SPHERE") ||
                upper.contains("MERCATOR_1SP") ||
                upper.contains("\"3857\"")
            ) {
                return DetectedCrs("WGS 84 / Web Mercator (EPSG:3857)", MapProjectionType.WEB_MERCATOR)
            }

            // Explicit UTM zone in WKT name (e.g. "UTM zone 48S", "UTM_Zone_49S", "WGS 84 / UTM zone 50N")
            val utmRegex = Regex("""UTM[\s_]*(?:ZONE[\s_]*)?(\d{1,2})\s*([NS])?""")
            val match = utmRegex.find(upper)
            if (match != null) {
                val zone = match.groupValues[1].toIntOrNull()?.coerceIn(1, 60)
                if (zone != null) {
                    val hemiChar = match.groupValues[2]
                    val isSouth = when (hemiChar) {
                        "S" -> true
                        "N" -> false
                        else -> upper.contains("FALSE_NORTHING\",10000000") ||
                            upper.contains("FALSE_NORTHING\", 10000000") ||
                            upper.contains("SOUTH")
                    }
                    val suffix = if (isSouth) "S" else "N"
                    return DetectedCrs("WGS 84 / UTM Zone $zone$suffix", MapProjectionType.UTM, zone, isSouth)
                }
            }

            // Transverse Mercator with standard UTM scale factor 0.9996 & false easting 500000
            if (upper.contains("TRANSVERSE_MERCATOR") && upper.contains("0.9996")) {
                val cmMatch = Regex("""CENTRAL_MERIDIAN"\s*,\s*(-?\d+(?:\.\d+)?)""").find(upper)
                val cm = cmMatch?.groupValues?.get(1)?.toDoubleOrNull()
                if (cm != null) {
                    val zone = ProjectionMath.utmZoneForLongitude(cm)
                    val isSouth = upper.contains("10000000")
                    val suffix = if (isSouth) "S" else "N"
                    return DetectedCrs("WGS 84 / UTM Zone $zone$suffix", MapProjectionType.UTM, zone, isSouth)
                }
            }

            // Extract human-readable CRS name from WKT header: PROJCS["name", ...] or GEOGCS["name", ...]
            val nameMatch = Regex("""(?:PROJCS|GEOGCS|PROJCRS|GEOGCRS)\[\s*"([^"]+)"""").find(wkt)
            val prettyName = nameMatch?.groupValues?.get(1) ?: "WGS 84"
            return DetectedCrs(prettyName, MapProjectionType.GEOGRAPHIC_WGS84)
        }

        val fallbackName = if (gcsType == "PROJCS") "Projected CRS (WGS 84)" else "WGS 84 (EPSG:4326)"
        return DetectedCrs(fallbackName, MapProjectionType.GEOGRAPHIC_WGS84)
    }

    /**
     * Converts PDF user space point (origin bottom-left, Y up) to rendered bitmap
     * normalized coordinates (origin top-left, Y down), respecting CropBox and page Rotation.
     */
    fun pdfPointToNormalizedPage(xPdf: Double, yPdf: Double, pageBox: PageBox): PagePoint {
        val rx = (xPdf - pageBox.llx) / pageBox.width
        val ry = (pageBox.ury - yPdf) / pageBox.height
        return when (((pageBox.rotation % 360) + 360) % 360) {
            90 -> PagePoint(1.0 - ry, rx)
            180 -> PagePoint(1.0 - rx, 1.0 - ry)
            270 -> PagePoint(ry, 1.0 - rx)
            else -> PagePoint(rx, ry)
        }
    }

    private fun resolve(base: COSBase?): COSBase? {
        var cur = base
        var guard = 0
        while (cur is COSObject && guard < 10) {
            cur = cur.`object`
            guard++
        }
        return cur
    }

    private fun toDoubleList(arr: COSArray): List<Double> {
        val out = ArrayList<Double>(arr.size())
        for (i in 0 until arr.size()) {
            val v = extractDouble(arr.get(i)) ?: continue
            out.add(v)
        }
        return out
    }

    private fun extractDouble(base: COSBase?): Double? {
        return when (val r = resolve(base)) {
            is COSNumber -> r.doubleValue()
            is COSString -> r.string.trim().toDoubleOrNull()
            else -> null
        }
    }

    private fun extractInt(base: COSBase?): Int? {
        return when (val r = resolve(base)) {
            is COSNumber -> r.intValue()
            is COSString -> r.string.trim().toIntOrNull()
            else -> null
        }
    }

    private fun extractString(base: COSBase?): String? {
        return when (val r = resolve(base)) {
            is COSString -> r.string
            is COSName -> r.name
            else -> null
        }
    }
}
