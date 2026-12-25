package com.mayureshraval.accessnav.trips

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedEntrancesTest {

    @Test
    fun matchForDestinationFindsByNameOrProximity() {
        val e1 = SavedEntrances.newEntry("Viviana Mall", "Basement B1", EntranceType.BASEMENT_RAMP, 19.2089, 72.9718, nowMs = 100L)
        val e2 = SavedEntrances.newEntry("Office Park", "Service gate", EntranceType.SERVICE_ROAD, 19.2600, 72.9600, nowMs = 200L)

        val byName = SavedEntrances.matchForDestination(listOf(e1, e2), "viviana", null, null)
        assertEquals(listOf(e1.id), byName.map { it.id })

        val byProximity = SavedEntrances.matchForDestination(listOf(e1, e2), "Unknown", 19.2091, 72.9719)
        assertEquals(listOf(e1.id), byProximity.map { it.id })

        val none = SavedEntrances.matchForDestination(listOf(e1, e2), "Airport", 19.0896, 72.8656)
        assertTrue(none.isEmpty())
    }
}
