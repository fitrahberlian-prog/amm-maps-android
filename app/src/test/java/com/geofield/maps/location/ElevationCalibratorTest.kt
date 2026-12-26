package com.geofield.maps.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElevationCalibratorTest {

    @Test
    fun gpsWithoutBarometerUsesRawGpsAltitude() {
        val cal = ElevationCalibrator(hasBarometer = false)
        val r = cal.onGpsAltitude(altitudeMeters = 245.5, horizontalAccuracyMeters = 8f)
        assertEquals(ElevationSource.GPS_ONLY, r.source)
        assertEquals(245.5, r.elevationMeters!!, 0.01)
    }

    @Test
    fun barometerAutoCalibratesToGpsAndTracksRelativeClimb() {
        val cal = ElevationCalibrator(hasBarometer = true)
        // Initial pressure reading before GPS lock
        val pre = cal.onPressureReading(995.0f)
        assertEquals(ElevationSource.BARO_UNCALIBRATED, pre.source)
        assertNotNull(pre.elevationMeters)

        // GPS locks at 180.0 m -> calibrates P0 so calibrated altitude snaps to 180.0 m
        val locked = cal.onGpsAltitude(altitudeMeters = 180.0, horizontalAccuracyMeters = 6f)
        assertEquals(ElevationSource.GPS_BARO_CALIBRATED, locked.source)
        assertEquals(180.0, locked.elevationMeters!!, 0.05)

        // Pressure drops by ~1.18 hPa (approx +10 m climb on a mine bench)
        var afterClimb = locked
        repeat(25) {
            afterClimb = cal.onPressureReading(993.82f)
        }
        assertEquals(ElevationSource.GPS_BARO_CALIBRATED, afterClimb.source)
        assertTrue("Expected climb ~190m, got ${afterClimb.elevationMeters}", afterClimb.elevationMeters!! in 188.0..192.5)
    }

    @Test
    fun manualBenchmarkCalibrationAndResetToAutoGps() {
        val cal = ElevationCalibrator(hasBarometer = true)
        cal.onPressureReading(1000.0f)
        cal.onGpsAltitude(120.0, 10f)

        val manual = cal.calibrateManualElevation(135.0)
        assertEquals(ElevationSource.MANUAL_BARO_CALIBRATED, manual.source)
        assertEquals(135.0, manual.elevationMeters!!, 0.05)

        val reset = cal.resetToAutoGpsCalibration()
        assertEquals(ElevationSource.GPS_BARO_CALIBRATED, reset.source)
        assertEquals(120.0, reset.elevationMeters!!, 0.05)
    }
}
