package com.geofield.maps

import com.geofield.maps.data.PlacemarkPresets
import com.geofield.maps.data.UserPlacemark
import com.geofield.maps.kml.AvenzaSymbolCatalog
import com.geofield.maps.kml.KmlExporter
import com.geofield.maps.kml.KmlGeometry
import com.geofield.maps.kml.KmlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipFile

class KmlParserExporterTest {

    @Test
    fun parseKmlColorAbgrToArgb() {
        val argb = KmlParser.parseKmlColorToArgb("ff0000ff")
        assertEquals(0xFFFF0000.toInt(), argb)
        assertEquals("ff0000ff", KmlExporter.argbHexToKmlColor("#FF0000"))
    }

    @Test
    fun sampleMapAssetsRemovedAndAll42AvenzaIconsPresent() {
        assertFalse(File("src/main/assets/sample_bandung_geopdf.pdf").exists())
        assertFalse(File("src/main/assets/sample_bandung_layer.kml").exists())
        assertEquals(42, AvenzaSymbolCatalog.allSymbols.size)
        for (sym in AvenzaSymbolCatalog.allSymbols) {
            val f = File("src/main/assets/${sym.assetPath}")
            assertTrue("Missing Avenza asset ${f.path}", f.exists() && f.length() > 100)
        }
    }

    @Test
    fun miningPresetsContainRequiredOptions() {
        assertEquals(listOf("SAP 1", "SAP 2", "SAP 3", "Low grade"), PlacemarkPresets.oreGrades)
        assertEquals(listOf("Selective", "Non Selective"), PlacemarkPresets.miningMethods)
    }

    @Test
    fun avenzaHrefResolutionIncludingDuplicateClassicSuffixes() {
        assertEquals("Alert", AvenzaSymbolCatalog.resolveFromIconHref("http://download.avenza.com/images/pdfmaps_icons/Alert.png").id)
        assertEquals("Parking", AvenzaSymbolCatalog.resolveFromIconHref("http://download.avenza.com/images/pdfmaps_icons/Parking.png").id)
        assertEquals("green_pin", AvenzaSymbolCatalog.resolveFromIconHref("http://download.avenza.com/images/pdfmaps_icons/green_pin.png").id)
        assertEquals("blue_pin_classic", AvenzaSymbolCatalog.resolveFromIconHref("icons/blue_pin_classic.png").id)
        assertEquals("blue_pin_classic", AvenzaSymbolCatalog.resolveFromIconHref("icons/blue_pin_classic 1.png").id)
        assertEquals("blue_pin_classic", AvenzaSymbolCatalog.resolveFromIconHref("icons/blue_pin_classic 1 1 1.png").id)
    }

    @Test
    fun parseRealAvenzaIosExportKmz() {
        val realKmz = File("/home/antigravity/upload/d3f45782-3f13-4f97-a77f-ccae0b9885a8/Peta_IJK_MYA_W42-5-higrgs.kmz")
        if (!realKmz.exists()) return
        val doc = KmlParser.parseFile(realKmz)
        assertEquals(249, doc.features.size)
        val symbolsFound = doc.features.map { it.style.symbolId }.toSet()
        assertTrue("Expected Alert symbol, got $symbolsFound", "Alert" in symbolsFound)
        assertTrue("Expected Parking symbol, got $symbolsFound", "Parking" in symbolsFound)
        assertTrue("Expected green_pin symbol, got $symbolsFound", "green_pin" in symbolsFound)
        assertTrue("Expected blue_pin_classic symbol, got $symbolsFound", "blue_pin_classic" in symbolsFound)
    }

    @Test
    fun exportAndReimportMiningAttributesAndAvenzaSymbolsRoundTrip() {
        val placemarks = listOf(
            UserPlacemark(
                id = "pm-1",
                mapId = "map-1",
                title = "794 dome ready",
                description = "Sudah dicek lapangan oleh tim survei AMM",
                category = "Test Pit / Dome",
                colorHex = "#1E293B",
                symbolId = "Alert",
                folderPath = "Peta IJK MYA W42-5",
                oreGrade = "SAP 1",
                miningMethod = "Selective",
                assayValue = "1.85",
                latitude = -2.6478234,
                longitude = 121.7861256,
                altitude = 736.3,
                gpsAccuracyMeters = 3.5f,
                createdAt = 1735000000000L,
                updatedAt = 1735000000000L
            ),
            UserPlacemark(
                id = "pm-2",
                mapId = "map-1",
                title = "Front Blok B",
                description = "Area overburden tipis",
                category = "Test Pit / Dome",
                colorHex = "#2196F3",
                symbolId = "blue_pin_classic",
                folderPath = "Peta IJK MYA W42-5",
                oreGrade = "Low grade",
                miningMethod = "Non Selective",
                assayValue = "1.32",
                latitude = -2.6481768,
                longitude = 121.7912768,
                createdAt = 1735000200000L,
                updatedAt = 1735000200000L
            )
        )

        val kmlXml = KmlExporter.buildKmlString("Survei AMM", placemarks)
        assertTrue(kmlXml.contains("http://download.avenza.com/images/pdfmaps_icons/Alert.png"))
        assertTrue(kmlXml.contains("""<SimpleData name="Grade">SAP 1</SimpleData>"""))
        assertTrue(kmlXml.contains("""<SimpleData name="Selektivitas">Selective</SimpleData>"""))
        assertTrue(kmlXml.contains("""<SimpleData name="Assay">1.85</SimpleData>"""))
        assertTrue(kmlXml.contains("Grade: SAP 1 | Metode: Selective | Assay: 1.85"))

        val parsedKml = KmlParser.parseKmlStream(ByteArrayInputStream(kmlXml.toByteArray(Charsets.UTF_8)))
        assertEquals(2, parsedKml.features.size)
        assertEquals("Alert", parsedKml.features[0].style.symbolId)
        assertEquals("SAP 1", parsedKml.features[0].attributes["Grade"])
        assertEquals("Selective", parsedKml.features[0].attributes["Selektivitas"])
        assertEquals("1.85", parsedKml.features[0].attributes["Assay"])
        assertEquals("Low grade", parsedKml.features[1].attributes["Grade"])
        assertEquals("Non Selective", parsedKml.features[1].attributes["Selektivitas"])
        assertEquals("1.32", parsedKml.features[1].attributes["Assay"])

        val tmpKmz = File.createTempFile("amm_v21_test_", ".kmz")
        try {
            KmlExporter.exportKmzFile(
                outputFile = tmpKmz,
                documentName = "Survei AMM KMZ",
                placemarks = placemarks,
                iconBytesProvider = { symId ->
                    val sym = AvenzaSymbolCatalog.byId(symId)
                    File("src/main/assets/${sym.assetPath}").readBytes()
                }
            )
            ZipFile(tmpKmz).use { zf ->
                assertNotNull(zf.getEntry("doc.kml"))
                assertNotNull(zf.getEntry("icons/blue_pin_classic.png"))
            }
            val parsedKmz = KmlParser.parseFile(tmpKmz)
            assertEquals(2, parsedKmz.features.size)
            assertEquals("blue_pin_classic", parsedKmz.features[1].style.symbolId)
            val pt = parsedKmz.features[0].geometries.first() as KmlGeometry.Point
            assertEquals(-2.6478234, pt.coordinate.latitude, 1e-6)
        } finally {
            tmpKmz.delete()
        }
    }
}
