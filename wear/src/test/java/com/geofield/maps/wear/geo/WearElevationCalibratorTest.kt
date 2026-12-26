package com.geofield.maps.wear.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WearElevationCalibratorTest {

    @Test
    fun watchBarometerCalibratesToWatchGpsAndTracksDelta() {
        val cal = WearElevationCalibrator(hasBarometer = true)
        cal.onPressureReading(990.0f)
        val locked = cal.onGpsAltitude(altitudeMeters = 210.0, horizontalAccuracyMeters = 8f)
        assertEquals(WearElevationSource.GPS_BARO, locked.source)
        assertEquals(210.0, locked.elevationMeters!!, 0.05)

        var descended = locked
        repeat(25) {
            descended = cal.onPressureReading(991.2f)
        }
        assertTrue("Expected descent ~200m, got ${descended.elevationMeters}", descended.elevationMeters!! in 197.5..202.0)
    }

    @Test
    fun watchWithoutBarometerFallsBackToWatchGps() {
        val cal = WearElevationCalibrator(hasBarometer = false)
        val snap = cal.onGpsAltitude(altitudeMeters = 88.4, horizontalAccuracyMeters = 12f)
        assertEquals(WearElevationSource.GPS_ONLY, snap.source)
        assertEquals(88.4, snap.elevationMeters!!, 0.01)
    }
}
