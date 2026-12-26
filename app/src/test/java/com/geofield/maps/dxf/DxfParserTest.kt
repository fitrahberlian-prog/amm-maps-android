package com.geofield.maps.dxf

import com.geofield.maps.geopdf.IndonesiaUtmCatalog
import com.geofield.maps.kml.KmlGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DxfParserTest {

    @Test
    fun parseUtmMiningDxfEntitiesAndColors() {
        val dxfContent = """
            0
            SECTION
            2
            TABLES
            0
            TABLE
            2
            LAYER
            0
            LAYER
            2
            ORE_BOUNDARY
            62
            3
            0
            ENDTAB
            0
            ENDSEC
            0
            SECTION
            2
            ENTITIES
            0
            LWPOLYLINE
            8
            ORE_BOUNDARY
            70
            1
            10
            405000.0
            20
            9686000.0
            10
            405100.0
            20
            9686000.0
            10
            405100.0
            20
            9686100.0
            10
            405000.0
            20
            9686100.0
            0
            LINE
            8
            HAUL_ROAD
            62
            1
            10
            405000.0
            20
            9686000.0
            30
            120.5
            11
            405200.0
            21
            9686150.0
            31
            125.0
            0
            TEXT
            8
            BENCH_LABEL
            62
            2
            10
            405050.0
            20
            9686050.0
            1
            PIT_A_SAP1
            0
            POINT
            8
            DRILLHOLE
            62
            5
            10
            405080.0
            20
            9686020.0
            30
            118.0
            0
            CIRCLE
            8
            TEST_PIT
            10
            405060.0
            20
            9686060.0
            40
            15.0
            0
            ENDSEC
            0
            EOF
        """.trimIndent()

        val temp = File.createTempFile("test_mine_utm51s", ".dxf")
        try {
            temp.writeText(dxfContent)

            val probe = DxfParser.probeCoordinateMode(temp)
            assertEquals(DxfCoordMode.UTM_PROJECTED, probe.mode)

            val zone51S = IndonesiaUtmCatalog.byId("51S")
            val doc = DxfParser.parseFile(temp, utmZone = zone51S)
            assertEquals(5, doc.features.size)

            val poly = doc.features[0]
            assertTrue(poly.geometries.first() is KmlGeometry.Polygon)
            assertEquals("ORE_BOUNDARY", poly.folderPath)
            val polyPt = poly.primaryGeoPoint()!!
            assertTrue("Expected Morowali lat around -2.84", polyPt.latitude in -3.0..-2.5)
            assertTrue("Expected Morowali lon around 122.14", polyPt.longitude in 121.8..122.5)

            val line = doc.features[1]
            assertTrue(line.geometries.first() is KmlGeometry.LineString)
            assertEquals("HAUL_ROAD", line.folderPath)

            val text = doc.features[2]
            assertEquals("PIT_A_SAP1", text.name)
            assertTrue(text.geometries.first() is KmlGeometry.Point)

            val pt = doc.features[3]
            assertTrue(pt.geometries.first() is KmlGeometry.Point)

            val circle = doc.features[4]
            assertTrue(circle.geometries.first() is KmlGeometry.Polygon)
        } finally {
            temp.delete()
        }
    }

    @Test
    fun parseGeographicDxfDirectly() {
        val dxfContent = """
            0
            SECTION
            2
            ENTITIES
            0
            LINE
            8
            BOUNDARY
            10
            122.140
            20
            -2.835
            11
            122.150
            21
            -2.840
            0
            ENDSEC
            0
            EOF
        """.trimIndent()

        val temp = File.createTempFile("test_geo", ".dxf")
        try {
            temp.writeText(dxfContent)
            val probe = DxfParser.probeCoordinateMode(temp)
            assertEquals(DxfCoordMode.GEOGRAPHIC_WGS84, probe.mode)

            val doc = DxfParser.parseFile(temp)
            assertEquals(1, doc.features.size)
            val geom = doc.features[0].geometries.first() as KmlGeometry.LineString
            assertEquals(2, geom.coordinates.size)
            assertEquals(-2.835, geom.coordinates[0].latitude, 1e-6)
            assertEquals(122.140, geom.coordinates[0].longitude, 1e-6)
        } finally {
            temp.delete()
        }
    }
}
