package com.geofield.maps

import com.geofield.maps.geopdf.CoordFormat
import com.geofield.maps.geopdf.GeoMath
import com.geofield.maps.geopdf.GeoPdfParser
import com.geofield.maps.geopdf.GeoPdfTransform
import com.geofield.maps.geopdf.GeoPoint
import com.geofield.maps.geopdf.IndonesiaUtmCatalog
import com.geofield.maps.geopdf.MapProjectionType
import com.geofield.maps.geopdf.PagePoint
import com.geofield.maps.geopdf.ProjectionMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GeospatialEngineTest {

    @Test
    fun utmRoundTripIndonesiaZones46NTo54S() {
        val points = listOf(
            GeoPoint(5.548290, 95.323753) to 46,     // Banda Aceh (46N)
            GeoPoint(-6.902481, 107.618810) to 48,   // Bandung (48S)
            GeoPoint(-8.670458, 115.212629) to 50,   // Denpasar Bali (50S)
            GeoPoint(-2.647823, 121.786126) to 51,   // Morowali / Bahodopi (51S)
            GeoPoint(-2.533710, 140.718130) to 54    // Jayapura Papua (54S)
        )
        for ((p, expectedZone) in points) {
            val utm = ProjectionMath.wgs84ToUtm(p.latitude, p.longitude)
            assertEquals("Zone mismatch for $p", expectedZone, utm.zone)
            val back = ProjectionMath.utmToWgs84(utm.easting, utm.northing, utm.zone, utm.isSouthern)
            assertEquals("Lat mismatch for $p", p.latitude, back.latitude, 1e-6)
            assertEquals("Lon mismatch for $p", p.longitude, back.longitude, 1e-6)
        }
    }

    @Test
    fun indonesiaUtmCatalogCoversAll18ZonesPlusAuto() {
        assertEquals(19, IndonesiaUtmCatalog.allZones.size)
        assertEquals(18, IndonesiaUtmCatalog.concreteZones.size)
        val z51s = IndonesiaUtmCatalog.byId("51S")
        assertEquals(51, z51s.zone)
        assertEquals(true, z51s.isSouthern)
        assertEquals(32751, z51s.epsg)

        val morowali = GeoPoint(-2.647823, 121.786126)
        val formatted = GeoMath.formatCoordinate(morowali, CoordFormat.UTM, z51s)
        assertTrue("Expected UTM 51S format, got $formatted", formatted.startsWith("UTM 51S"))
    }

    @Test
    fun webMercatorRoundTrip() {
        val p = GeoPoint(-2.647823, 121.786126)
        val (x, y) = ProjectionMath.wgs84ToWebMercator(p.latitude, p.longitude)
        val back = ProjectionMath.webMercatorToWgs84(x, y)
        assertEquals(p.latitude, back.latitude, 1e-7)
        assertEquals(p.longitude, back.longitude, 1e-7)
    }

    @Test
    fun iso32000StandardBottomLeftBBoxAndLpts() {
        val pageBox = GeoPdfParser.PageBox(0.0, 0.0, 595.0, 842.0, 0)
        val crs = GeoPdfParser.detectProjectionFromWktOrEpsg(null, 4326)
        val t = GeoPdfParser.buildIso32000Transform(
            bbox = listOf(42.0, 64.0, 553.0, 740.0),
            gpts = listOf(-6.935, 107.590, -6.885, 107.590, -6.885, 107.640, -6.935, 107.640),
            lpts = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 0.0),
            bounds = null,
            crs = crs,
            pageBox = pageBox
        )
        assertNotNull(t)
        assertTrue(t!!.isGeoreferenced)

        val centerPage = t.geoToPage(-6.910, 107.615)
        assertNotNull(centerPage)
        assertEquals(0.5, centerPage!!.x, 1e-4)
        assertEquals(440.0 / 842.0, centerPage.y, 1e-4)

        val back = t.pageToGeo(centerPage.x, centerPage.y)
        assertNotNull(back)
        assertEquals(-6.910, back!!.latitude, 1e-5)
        assertEquals(107.615, back.longitude, 1e-5)
    }

    @Test
    fun iso32000AdobeTopLeftBBoxAndUtm51S() {
        val pageBox = GeoPdfParser.PageBox(0.0, 0.0, 600.0, 800.0, 0)
        val wkt = """PROJCS["WGS 84 / UTM zone 51S",GEOGCS["WGS 84"],PROJECTION["Transverse_Mercator"],PARAMETER["false_northing",10000000]]"""
        val crs = GeoPdfParser.detectProjectionFromWktOrEpsg(wkt, null)
        assertEquals(MapProjectionType.UTM, crs.projectionType)
        assertEquals(51, crs.utmZone)
        assertEquals(true, crs.utmSouthern)

        val t = GeoPdfParser.buildIso32000Transform(
            bbox = listOf(0.0, 800.0, 600.0, 0.0),
            gpts = listOf(-2.630, 121.770, -2.630, 121.810, -2.670, 121.810, -2.670, 121.770),
            lpts = listOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0),
            bounds = null,
            crs = crs,
            pageBox = pageBox
        )
        assertNotNull(t)
        val nw = t!!.geoToPage(-2.630, 121.770)!!
        assertEquals(0.0, nw.x, 1e-3)
        assertEquals(0.0, nw.y, 1e-3)

        val se = t.geoToPage(-2.670, 121.810)!!
        assertEquals(1.0, se.x, 1e-3)
        assertEquals(1.0, se.y, 1e-3)
    }

    @Test
    fun twoPointManualCalibrationWithUtmWorks() {
        val p1 = ProjectionMath.utmToWgs84(360000.0, 9710000.0, 51, true)
        val p2 = ProjectionMath.utmToWgs84(370000.0, 9700000.0, 51, true)
        val t = GeoPdfTransform.fromTwoPointCalibration(
            p1Page = PagePoint(0.1, 0.1),
            p1Geo = p1,
            p2Page = PagePoint(0.9, 0.9),
            p2Geo = p2,
            pageWidthPt = 595.0,
            pageHeightPt = 842.0
        )
        assertNotNull(t)
        val mid = t!!.pageToGeo(0.5, 0.5)!!
        assertEquals((p1.latitude + p2.latitude) / 2.0, mid.latitude, 1e-4)
        assertEquals((p1.longitude + p2.longitude) / 2.0, mid.longitude, 1e-4)
    }

    @Test
    fun haversineDistanceWorks() {
        val a = GeoPoint(-2.647823, 121.786126)
        val b = GeoPoint(-2.645368, 121.787915)
        val dist = GeoMath.distanceMeters(a, b)
        assertTrue("Expected ~338m, got $dist", abs(dist - 338.0) < 20.0)
    }

    @Test
    fun osmProjectionRoundTripAndTileUrls() {
        val morowali = GeoPoint(-2.6478234, 121.7861256)
        val (wx, wy) = com.geofield.maps.osm.OsmProjection.latLonToWorldPixel(
            morowali.latitude,
            morowali.longitude,
            16.0
        )
        val back = com.geofield.maps.osm.OsmProjection.worldPixelToLatLon(wx, wy, 16.0)
        assertEquals(morowali.latitude, back.latitude, 1e-6)
        assertEquals(morowali.longitude, back.longitude, 1e-6)

        assertTrue(
            com.geofield.maps.osm.OsmBasemapStyle.OSM_STANDARD.tileUrl(15, 27469, 16625)
                .startsWith("https://tile.openstreetmap.org/15/")
        )
        assertTrue(
            com.geofield.maps.osm.OsmBasemapStyle.SATELLITE.tileUrl(15, 27469, 16625)
                .contains("World_Imagery/MapServer/tile/15/16625/27469")
        )
    }
}
