package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.nav.FlyoverElevation.Phase
import com.mayureshraval.accessnav.nav.FlyoverElevation.Sample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlyoverElevationTest {
    @Test fun measuresRiseOnTheDeckAndDescentAfterThePeak() {
        val tracker = FlyoverElevation()
        assertNull(tracker.observe(2, true, false, Sample(92.0, "Barometer")))
        val climb = tracker.observe(2, false, false, Sample(100.0, "Barometer"))!!
        assertEquals(Phase.CLIMBING, climb.phase)
        assertTrue(climb.metres!! >= 2)
        repeat(10) { tracker.observe(2, false, false, Sample(100.0, "Barometer")) }
        val down = tracker.observe(2, false, true, Sample(92.0, "Barometer"))!!
        assertEquals(Phase.DESCENDING, down.phase)
        assertEquals("Barometer", down.source)
    }

    @Test fun changingSensorsDoesNotTurnTheOffsetIntoAnElevationChange() {
        val tracker = FlyoverElevation()
        tracker.observe(1, true, false, Sample(90.0, "GPS estimate"))
        val reading = tracker.observe(1, false, false, Sample(45.0, "Barometer"))!!
        assertEquals(Phase.ELEVATED, reading.phase)
        assertNull(reading.metres)
    }
}
