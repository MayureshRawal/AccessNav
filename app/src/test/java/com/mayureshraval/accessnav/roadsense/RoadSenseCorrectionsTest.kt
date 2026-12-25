package com.mayureshraval.accessnav.roadsense

import com.mayureshraval.accessnav.trips.Trip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadSenseCorrectionsTest {

    private fun trip(id: Long, jerks: List<Jerk>) = Trip(
        start = id,
        end = id + 60_000L,
        distanceKm = 2.0,
        movingSeconds = 120L,
        topSpeedKmh = 45,
        startOdo = 1000,
        endOdo = 1002,
        jerks = jerks,
    )

    @Test
    fun applyCorrectionsRelabelsAndFiltersFalseAlerts() {
        val e1 = Jerk(1000L, 19.245, 72.978, 8.2, 22.0, RoadCondition.JERK)
        val e2 = Jerk(2000L, 19.246, 72.979, 5.1, 18.0, RoadCondition.POTHOLE)
        val corrections = mapOf(
            RoadSenseCorrections.eventKey(1L, e1) to RoadCorrectionLabel.SPEED_BREAKER,
            RoadSenseCorrections.eventKey(1L, e2) to RoadCorrectionLabel.FALSE_ALERT,
        )
        val out = RoadSenseCorrections.applyCorrections(1L, listOf(e1, e2), corrections)
        assertEquals(1, out.size)
        assertEquals(RoadCondition.SPEED_BUMP, out.first().condition)
    }

    @Test
    fun findRecurringSpotsClustersSameConditionAcrossDistinctRides() {
        val a = Jerk(1000L, 19.24500, 72.97800, 9.0, 25.0, RoadCondition.POTHOLE)
        val b = Jerk(2000L, 19.24510, 72.97805, 8.5, 24.0, RoadCondition.POTHOLE)
        val c = Jerk(3000L, 19.24505, 72.97802, 7.0, 20.0, RoadCondition.SPEED_BUMP)
        val spots = RoadSenseCorrections.findRecurringSpots(
            trips = listOf(trip(1L, listOf(a)), trip(2L, listOf(b, c))),
            corrections = emptyMap(),
            radiusMeters = 35.0,
            minRides = 2,
        )
        assertEquals(1, spots.size)
        assertEquals(RoadCondition.POTHOLE, spots.first().condition)
        assertEquals(2, spots.first().rideCount)
        assertTrue(RoadSenseCorrections.matchingSpot(a, spots) != null)
    }
}
