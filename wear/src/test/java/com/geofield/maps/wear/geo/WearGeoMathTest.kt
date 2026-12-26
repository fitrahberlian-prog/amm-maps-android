package com.geofield.maps.wear.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearGeoMathTest {

    @Test
    fun utmMorowaliZone51S() {
        val utm = WearGeoMath.wgs84ToUtm(-2.837, 122.145, "51S")
        assertEquals(51, utm.zone)
        assertTrue(utm.isSouthern)
        assertTrue(utm.easting in 400000.0..410000.0)
        assertTrue(utm.northing in 9680000.0..9695000.0)
    }

    @Test
    fun distanceAndBearing() {
        val d = WearGeoMath.distanceMeters(-2.837, 122.145, -2.836, 122.145)
        assertTrue(d in 105.0..115.0)
        val b = WearGeoMath.bearingDegrees(-2.837, 122.145, -2.836, 122.145)
        assertEquals("U", WearGeoMath.cardinalDirection(b))
    }

    @Test
    fun geoPdfAffineRoundTrip() {
        val affine = WearGeoPdfAffine(
            x0 = 0.1, y0 = 0.1, lat0 = -2.80, lon0 = 122.10,
            x1 = 0.9, y1 = 0.1, lat1 = -2.80, lon1 = 122.20,
            x2 = 0.1, y2 = 0.9, lat2 = -2.90, lon2 = 122.10
        )
        val midPage = affine.geoToPage(-2.85, 122.15)
        assertNotNull(midPage)
        assertEquals(0.5, midPage!!.first, 1e-6)
        assertEquals(0.5, midPage.second, 1e-6)

        val backGeo = affine.pageToGeo(0.5, 0.5)
        assertNotNull(backGeo)
        assertEquals(-2.85, backGeo!!.first, 1e-6)
        assertEquals(122.15, backGeo.second, 1e-6)
    }

    @Test
    fun mercatorRoundTrip() {
        val (wx, wy) = WearMercator.latLonToWorldPx(-2.837, 122.145, 15.0)
        val (lat, lon) = WearMercator.worldPxToLatLon(wx, wy, 15.0)
        assertEquals(-2.837, lat, 1e-5)
        assertEquals(122.145, lon, 1e-5)
    }
}
