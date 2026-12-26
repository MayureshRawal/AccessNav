package com.mayureshraval.accessnav.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RidePlayerMathTest {

    @Test fun formatsDurationsCleanly() {
        assertEquals("00:00", RidePlayerMath.formatDuration(0))
        assertEquals("00:28", RidePlayerMath.formatDuration(28))
        assertEquals("07:41", RidePlayerMath.formatDuration(461))
        assertEquals("1:02:05", RidePlayerMath.formatDuration(3725))
    }

    @Test fun computesProgressAndSeekMapping() {
        assertEquals(0.5f, RidePlayerMath.progressFraction(500.0, 1000.0), 0.001f)
        assertEquals(0f, RidePlayerMath.progressFraction(-10.0, 1000.0), 0.001f)
        assertEquals(1f, RidePlayerMath.progressFraction(1500.0, 1000.0), 0.001f)
        assertEquals(250.0, RidePlayerMath.metersForSeek(250, 1000, 1000.0), 0.01)
        assertEquals(750, RidePlayerMath.seekForMeters(750.0, 1000.0, 1000))
    }
}
