package com.mayureshraval.accessnav.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrientationMathTest {

    @Test
    fun flatAndUprightOrientationsResolveNorthWithoutFlip() {
        // Identity: phone flat pointing North (+Y = North, +Z = Up)
        val flatNorth = floatArrayOf(
            1f, 0f, 0f,
            0f, 1f, 0f,
            0f, 0f, 1f,
        )
        val sFlat = OrientationMath.computeTiltCompensatedHeading(flatNorth, prevUprightMode = false)
        assertFalse(sFlat.uprightMode)
        assertEquals(0f, sFlat.rawAzimuthDeg, 0.5f)

        // Upright phone watching rider while facing East: +Y = Up, -Z = East (+Z = West)
        // Row-major:
        // East row:  (X=South? 0, Y=0, Z=-1 -> -Z = +1 East)
        // North row: (X=1 North, Y=0, Z=0)
        // Up row:    (X=0, Y=1, Z=0)
        val uprightEast = floatArrayOf(
            0f, 0f, -1f,
            1f, 0f, 0f,
            0f, 1f, 0f,
        )
        val sUpright = OrientationMath.computeTiltCompensatedHeading(uprightEast, prevUprightMode = false)
        assertTrue(sUpright.uprightMode)
        assertEquals(90f, sUpright.rawAzimuthDeg, 0.5f)
        assertEquals(90f, sUpright.pitchDeg, 0.5f)
    }

    @Test
    fun learnsGpsBiasAndFlagsMagneticInterference() {
        var bias = 0f
        repeat(60) {
            bias = OrientationMath.updateBiasOffset(bias, gpsBearingDeg = 180f, rawCompassDeg = 160f, speedKmh = 25)
        }
        assertEquals(20f, bias, 1.0f)

        val normMag = OrientationMath.magneticFieldMicroTesla(25f, 30f, 20f)
        assertFalse(OrientationMath.needsFigure8Calibration(sensorAccuracy = 3, magMicroTesla = normMag))
        assertTrue(OrientationMath.needsFigure8Calibration(sensorAccuracy = 1, magMicroTesla = normMag))
        assertTrue(OrientationMath.needsFigure8Calibration(sensorAccuracy = 3, magMicroTesla = 140f))
    }
}
