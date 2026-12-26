package com.geofield.maps.kml

import com.geofield.maps.geopdf.GeoPoint

sealed interface KmlGeometry {
    data class Point(val coordinate: GeoPoint) : KmlGeometry
    data class LineString(val coordinates: List<GeoPoint>) : KmlGeometry
    data class Polygon(
        val outerBoundary: List<GeoPoint>,
        val innerBoundaries: List<List<GeoPoint>> = emptyList()
    ) : KmlGeometry
}

data class KmlStyle(
    val lineColorArgb: Int = 0xFF1565C0.toInt(),
    val lineWidth: Float = 3.0f,
    val polyColorArgb: Int = 0x551565C0,
    val polyFill: Boolean = true,
    val polyOutline: Boolean = true,
    val iconColorArgb: Int = 0xFFE53935.toInt(),
    val iconHref: String? = null,
    val symbolId: String = AvenzaSymbolCatalog.defaultSymbol.id
)

data class KmlFeature(
    val id: String,
    val name: String,
    val description: String,
    val folderPath: String,
    val geometries: List<KmlGeometry>,
    val style: KmlStyle = KmlStyle(),
    val attributes: Map<String, String> = emptyMap(),
    val timestampMillis: Long? = null
) {
    fun primaryGeoPoint(): GeoPoint? {
        for (geom in geometries) {
            when (geom) {
                is KmlGeometry.Point -> return geom.coordinate
                is KmlGeometry.LineString -> if (geom.coordinates.isNotEmpty()) {
                    return geom.coordinates[geom.coordinates.size / 2]
                }
                is KmlGeometry.Polygon -> if (geom.outerBoundary.isNotEmpty()) {
                    val avgLat = geom.outerBoundary.map { it.latitude }.average()
                    val avgLon = geom.outerBoundary.map { it.longitude }.average()
                    return GeoPoint(avgLat, avgLon)
                }
            }
        }
        return null
    }
}

data class KmlDocument(
    val name: String,
    val features: List<KmlFeature>
)
