package com.mayureshraval.accessnav.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineStreetMapsTest {
    @Test fun savedAreaIsCenteredAndBounded() {
        val box = OfflineStreetMaps.around(19.25, 72.98, 5.0)
        assertTrue(box.supported)
        assertEquals(19.25, (box.south + box.north) / 2, 0.000001)
        assertEquals(72.98, (box.west + box.east) / 2, 0.000001)
        assertFalse(OfflineStreetMaps.around(19.25, 72.98, 200.0).supported)
    }

    @Test fun offlineRouteMapAcceptsLocalRoutesAndRejectsWideQueries() {
        assertNotNull(OfflineStreetMaps.aroundRoute(listOf(19.25 to 72.98, 19.28 to 73.01)))
        assertNull(OfflineStreetMaps.aroundRoute(listOf(19.25 to 72.98, 20.00 to 73.01)))
        assertNull(OfflineStreetMaps.aroundRoute(listOf(19.25 to 72.98)))
    }
}
