package com.geofield.maps.geopdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StakeoutCoordinateParserTest {

    @Test
    fun parsesIndonesiaUtm51sAndComputesDelta() {
        val zone51S = IndonesiaUtmCatalog.byId("51S")
        val target = StakeoutCoordinateParser.parseUtm("365120.5", "9707240.2", zone51S, "142.5")
        assertNotNull(target)
        assertEquals(142.5, target!!.altitude!!, 0.01)

        val utmBack = ProjectionMath.wgs84ToUtm(target.latitude, target.longitude, 51, true)
        assertEquals(365120.5, utmBack.easting, 0.1)
        assertEquals(9707240.2, utmBack.northing, 0.1)

        val start = StakeoutCoordinateParser.parseUtm("365100.5", "9707250.2", zone51S)!!
        val (dE, dN) = StakeoutCoordinateParser.computeUtmDeltaMeters(start, target, zone51S)
        assertEquals(20.0, dE, 0.2)
        assertEquals(-10.0, dN, 0.2)
    }

    @Test
    fun parsesDecimalDegreesAndCommaDecimals() {
        val g = StakeoutCoordinateParser.parseDecimalDegrees("-2,647823", "121,786126", "188,0")
        assertNotNull(g)
        assertEquals(-2.647823, g!!.latitude, 1e-6)
        assertEquals(121.786126, g.longitude, 1e-6)
        assertEquals(188.0, g.altitude!!, 0.01)
    }

    @Test
    fun parsesDmsComponentsAndDmsStrings() {
        val g = StakeoutCoordinateParser.parseDmsComponents(
            latDeg = "2", latMin = "38", latSec = "52.16", latSouth = true,
            lonDeg = "121", lonMin = "47", lonSec = "10.05", lonWest = false,
            elevationText = "125"
        )
        assertNotNull(g)
        assertEquals(-2.647822, g!!.latitude, 1e-5)
        assertEquals(121.786125, g.longitude, 1e-5)

        val parsedLat = StakeoutCoordinateParser.parseDmsString("2°38'52.16\"S", isLatitude = true)
        val parsedLon = StakeoutCoordinateParser.parseDmsString("121°47'10.05\"E", isLatitude = false)
        assertNotNull(parsedLat)
        assertNotNull(parsedLon)
        assertEquals(-2.647822, parsedLat!!, 1e-5)
        assertEquals(121.786125, parsedLon!!, 1e-5)

        assertNull(StakeoutCoordinateParser.parseDecimalDegrees("95.0", "121.0"))
    }
}
