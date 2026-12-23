package com.mayureshraval.accessnav.fuel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelStationFinderTest {
    @Test fun findsTheNearestStationEvenWhenItIsListedAfterDistantStations() {
        val result = FuelStationFinder.parseOverpassResponse(
            """{"elements":[
                {"lat":19.15,"lon":73,"tags":{"name":"Distant pump"}},
                {"center":{"lat":19.048,"lon":73},"tags":{"name":"Nearby pump"}}
            ]}""", 19.0, 73.0, 6_000)
        assertTrue(result.checkSucceeded)
        assertEquals(1, result.pumpsFound)
        assertEquals("Nearby pump", result.nearestName)
        assertTrue(result.nearestKm!! in 5.0..6.0)
    }

    @Test fun overpassTimeoutIsNotTreatedAsAnEmptyResult() {
        val result = FuelStationFinder.parseOverpassResponse(
            """{"remark":"runtime error: timed out","elements":[]}""", 19.0, 73.0)
        assertFalse(result.checkSucceeded)
    }
}
