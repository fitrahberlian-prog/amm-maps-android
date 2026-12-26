package com.geofield.maps.geopdf

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

enum class MapProjectionType {
    GEOGRAPHIC_WGS84,
    UTM,
    WEB_MERCATOR
}

/**
 * Bidirectional georeference transform between WGS84 geographic coordinates
 * and normalized PDF page coordinates (0..1, origin top-left).
 */
data class GeoPdfTransform(
    val isGeoreferenced: Boolean,
    val standard: String,
    val crsName: String,
    val projectionType: MapProjectionType = MapProjectionType.GEOGRAPHIC_WGS84,
    val utmZone: Int? = null,
    val utmSouthern: Boolean? = null,
    val pageWidthPt: Double = 595.0,
    val pageHeightPt: Double = 842.0,
    val rotationDegrees: Int = 0,
    val viewportRect: NormalizedRect = NormalizedRect(0.0, 0.0, 1.0, 1.0),
    val minLat: Double = 0.0,
    val maxLat: Double = 0.0,
    val minLon: Double = 0.0,
    val maxLon: Double = 0.0,
    // Maps projected/geographic (x, y) -> page normalized (normX, normY)
    val worldToPage: ProjectionMath.Homography2D? = null,
    // Maps page normalized (normX, normY) -> projected/geographic (x, y)
    val pageToWorld: ProjectionMath.Homography2D? = null
) {
    /**
     * Converts a WGS84 (latitude, longitude) to normalized page coordinates (0..1, top-left origin).
     */
    fun geoToPage(lat: Double, lon: Double): PagePoint? {
        if (!isGeoreferenced || worldToPage == null) return null
        val (wx, wy) = geoToWorld(lat, lon)
        val (px, py) = worldToPage.transform(wx, wy) ?: return null
        return PagePoint(px, py)
    }

    /**
     * Converts normalized page coordinates (0..1, top-left origin) to WGS84 (latitude, longitude).
     */
    fun pageToGeo(normX: Double, normY: Double): GeoPoint? {
        if (!isGeoreferenced || pageToWorld == null) return null
        val (wx, wy) = pageToWorld.transform(normX, normY) ?: return null
        return worldToGeo(wx, wy)
    }

    fun isGeoInsideMap(lat: Double, lon: Double, margin: Double = 0.02): Boolean {
        val pt = geoToPage(lat, lon) ?: return false
        return viewportRect.contains(pt, margin)
    }

    /**
     * Estimates meters per normalized X unit at the center of the map viewport.
     * Useful for drawing a dynamic scale bar and GPS accuracy circle.
     */
    fun metersPerNormX(): Double? {
        if (!isGeoreferenced) return null
        val cy = (viewportRect.top + viewportRect.bottom) / 2.0
        val p1 = pageToGeo(viewportRect.left, cy) ?: return null
        val p2 = pageToGeo(viewportRect.right, cy) ?: return null
        val widthNorm = viewportRect.width
        if (widthNorm < 1e-6) return null
        return GeoMath.distanceMeters(p1, p2) / widthNorm
    }

    fun centerGeo(): GeoPoint? {
        if (!isGeoreferenced) return null
        return pageToGeo(
            (viewportRect.left + viewportRect.right) / 2.0,
            (viewportRect.top + viewportRect.bottom) / 2.0
        )
    }

    private fun geoToWorld(lat: Double, lon: Double): Pair<Double, Double> {
        return when (projectionType) {
            MapProjectionType.GEOGRAPHIC_WGS84 -> lon to lat
            MapProjectionType.UTM -> {
                val u = ProjectionMath.wgs84ToUtm(lat, lon, utmZone, utmSouthern)
                u.easting to u.northing
            }
            MapProjectionType.WEB_MERCATOR -> ProjectionMath.wgs84ToWebMercator(lat, lon)
        }
    }

    private fun worldToGeo(wx: Double, wy: Double): GeoPoint {
        return when (projectionType) {
            MapProjectionType.GEOGRAPHIC_WGS84 -> GeoPoint(wy, wx)
            MapProjectionType.UTM -> ProjectionMath.utmToWgs84(
                easting = wx,
                northing = wy,
                zone = utmZone ?: 48,
                isSouthern = utmSouthern ?: true
            )
            MapProjectionType.WEB_MERCATOR -> ProjectionMath.webMercatorToWgs84(wx, wy)
        }
    }

    fun toJson(): String {
        val obj = JSONObject()
        obj.put("isGeoreferenced", isGeoreferenced)
        obj.put("standard", standard)
        obj.put("crsName", crsName)
        obj.put("projectionType", projectionType.name)
        if (utmZone != null) obj.put("utmZone", utmZone)
        if (utmSouthern != null) obj.put("utmSouthern", utmSouthern)
        obj.put("pageWidthPt", pageWidthPt)
        obj.put("pageHeightPt", pageHeightPt)
        obj.put("rotationDegrees", rotationDegrees)
        obj.put("vpLeft", viewportRect.left)
        obj.put("vpTop", viewportRect.top)
        obj.put("vpRight", viewportRect.right)
        obj.put("vpBottom", viewportRect.bottom)
        obj.put("minLat", minLat)
        obj.put("maxLat", maxLat)
        obj.put("minLon", minLon)
        obj.put("maxLon", maxLon)
        worldToPage?.let { h ->
            obj.put("worldToPage", JSONArray().apply { h.m.forEach { put(it) } })
        }
        pageToWorld?.let { h ->
            obj.put("pageToWorld", JSONArray().apply { h.m.forEach { put(it) } })
        }
        return obj.toString()
    }

    companion object {
        fun nonGeoreferenced(
            pageWidthPt: Double = 595.0,
            pageHeightPt: Double = 842.0,
            rotationDegrees: Int = 0
        ): GeoPdfTransform = GeoPdfTransform(
            isGeoreferenced = false,
            standard = "Non-Georeferenced",
            crsName = "Tidak ada CRS",
            pageWidthPt = pageWidthPt,
            pageHeightPt = pageHeightPt,
            rotationDegrees = rotationDegrees
        )

        /**
         * Builds a GeoPdfTransform from paired (PagePoint, GeoPoint) control points.
         */
        fun fromControlPoints(
            standard: String,
            crsName: String,
            projectionType: MapProjectionType,
            utmZone: Int?,
            utmSouthern: Boolean?,
            pageWidthPt: Double,
            pageHeightPt: Double,
            rotationDegrees: Int,
            viewportRect: NormalizedRect,
            pagePoints: List<PagePoint>,
            geoPoints: List<GeoPoint>
        ): GeoPdfTransform? {
            if (pagePoints.size < 2 || pagePoints.size != geoPoints.size) return null

            val worldPts = geoPoints.map { gp ->
                when (projectionType) {
                    MapProjectionType.GEOGRAPHIC_WGS84 -> gp.longitude to gp.latitude
                    MapProjectionType.UTM -> {
                        val u = ProjectionMath.wgs84ToUtm(gp.latitude, gp.longitude, utmZone, utmSouthern)
                        u.easting to u.northing
                    }
                    MapProjectionType.WEB_MERCATOR -> ProjectionMath.wgs84ToWebMercator(gp.latitude, gp.longitude)
                }
            }
            val normPts = pagePoints.map { it.x to it.y }

            val w2p = if (worldPts.size >= 4) {
                ProjectionMath.Homography2D.fit(worldPts, normPts)
            } else {
                ProjectionMath.Homography2D.fitAffine(worldPts, normPts)
            } ?: return null

            val p2w = w2p.invert() ?: return null

            val minLat = geoPoints.minOf { it.latitude }
            val maxLat = geoPoints.maxOf { it.latitude }
            val minLon = geoPoints.minOf { it.longitude }
            val maxLon = geoPoints.maxOf { it.longitude }

            return GeoPdfTransform(
                isGeoreferenced = true,
                standard = standard,
                crsName = crsName,
                projectionType = projectionType,
                utmZone = utmZone,
                utmSouthern = utmSouthern,
                pageWidthPt = pageWidthPt,
                pageHeightPt = pageHeightPt,
                rotationDegrees = rotationDegrees,
                viewportRect = viewportRect,
                minLat = minLat,
                maxLat = maxLat,
                minLon = minLon,
                maxLon = maxLon,
                worldToPage = w2p,
                pageToWorld = p2w
            )
        }

        /**
         * Builds a manual 2-point calibration transform (e.g. top-left and bottom-right of map).
         */
        fun fromTwoPointCalibration(
            p1Page: PagePoint,
            p1Geo: GeoPoint,
            p2Page: PagePoint,
            p2Geo: GeoPoint,
            pageWidthPt: Double,
            pageHeightPt: Double
        ): GeoPdfTransform? {
            val left = min(p1Page.x, p2Page.x).coerceIn(0.0, 1.0)
            val right = max(p1Page.x, p2Page.x).coerceIn(0.0, 1.0)
            val top = min(p1Page.y, p2Page.y).coerceIn(0.0, 1.0)
            val bottom = max(p1Page.y, p2Page.y).coerceIn(0.0, 1.0)
            val vp = if (right - left > 0.05 && bottom - top > 0.05) {
                NormalizedRect(left, top, right, bottom)
            } else {
                NormalizedRect(0.0, 0.0, 1.0, 1.0)
            }
            return fromControlPoints(
                standard = "Kalibrasi Manual (2 Titik)",
                crsName = "WGS 84 (EPSG:4326)",
                projectionType = MapProjectionType.GEOGRAPHIC_WGS84,
                utmZone = null,
                utmSouthern = null,
                pageWidthPt = pageWidthPt,
                pageHeightPt = pageHeightPt,
                rotationDegrees = 0,
                viewportRect = vp,
                pagePoints = listOf(p1Page, p2Page),
                geoPoints = listOf(p1Geo, p2Geo)
            )
        }

        fun fromJson(json: String?): GeoPdfTransform {
            if (json.isNullOrBlank()) return nonGeoreferenced()
            return try {
                val obj = JSONObject(json)
                val isGeo = obj.optBoolean("isGeoreferenced", false)
                val w2p = obj.optJSONArray("worldToPage")?.let { arr ->
                    if (arr.length() == 9) {
                        ProjectionMath.Homography2D(DoubleArray(9) { arr.getDouble(it) })
                    } else null
                }
                val p2w = obj.optJSONArray("pageToWorld")?.let { arr ->
                    if (arr.length() == 9) {
                        ProjectionMath.Homography2D(DoubleArray(9) { arr.getDouble(it) })
                    } else null
                }
                GeoPdfTransform(
                    isGeoreferenced = isGeo && w2p != null && p2w != null,
                    standard = obj.optString("standard", "Non-Georeferenced"),
                    crsName = obj.optString("crsName", "Tidak ada CRS"),
                    projectionType = runCatching {
                        MapProjectionType.valueOf(obj.optString("projectionType", "GEOGRAPHIC_WGS84"))
                    }.getOrDefault(MapProjectionType.GEOGRAPHIC_WGS84),
                    utmZone = if (obj.has("utmZone")) obj.getInt("utmZone") else null,
                    utmSouthern = if (obj.has("utmSouthern")) obj.getBoolean("utmSouthern") else null,
                    pageWidthPt = obj.optDouble("pageWidthPt", 595.0),
                    pageHeightPt = obj.optDouble("pageHeightPt", 842.0),
                    rotationDegrees = obj.optInt("rotationDegrees", 0),
                    viewportRect = NormalizedRect(
                        obj.optDouble("vpLeft", 0.0),
                        obj.optDouble("vpTop", 0.0),
                        obj.optDouble("vpRight", 1.0),
                        obj.optDouble("vpBottom", 1.0)
                    ),
                    minLat = obj.optDouble("minLat", 0.0),
                    maxLat = obj.optDouble("maxLat", 0.0),
                    minLon = obj.optDouble("minLon", 0.0),
                    maxLon = obj.optDouble("maxLon", 0.0),
                    worldToPage = w2p,
                    pageToWorld = p2w
                )
            } catch (_: Exception) {
                nonGeoreferenced()
            }
        }
    }
}
