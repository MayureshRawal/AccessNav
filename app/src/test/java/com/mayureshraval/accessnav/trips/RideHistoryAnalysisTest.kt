package com.mayureshraval.accessnav.trips

import com.mayureshraval.accessnav.roadsense.Jerk
import com.mayureshraval.accessnav.roadsense.RoadCondition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RideHistoryAnalysisTest {
    @Test fun infersBrakingFromSustainedSpeedDropAndRespectsRecordedEvent() {
        val route = listOf(point(0L, 34, 73.0), point(2000L, 15, 73.00012), point(4000L, 12, 73.00018))
        val inferred = RideHistoryAnalysis.observations(route, emptyList()).single()
        assertEquals(RoadCondition.BRAKING, inferred.event.condition)
        assertTrue(inferred.inferred)
        val recorded = Jerk(2000, 19.0, 73.00012, 3.1, 15.0, RoadCondition.BRAKING)
        assertEquals(listOf(RideHistoryAnalysis.Observation(recorded)),
            RideHistoryAnalysis.observations(route, listOf(recorded)))
        assertTrue(RideHistoryAnalysis.observations(route.dropLast(1), emptyList()).isEmpty())
    }

    @Test fun legacyJerkNeedsBothApproachAndRecoveryForPossibleSpeedBreaker() {
        val points = listOf(point(0L, 28, 73.0), point(4000L, 13, 73.00015), point(8000L, 26, 73.0003))
        val impact = Jerk(4000L, 19.0, 73.00015, 6.0, 13.0)
        val analyzed = RideHistoryAnalysis.observations(points, listOf(impact)).single()
        assertEquals(RoadCondition.SPEED_BUMP, analyzed.event.condition)
        assertTrue(analyzed.inferred)
        assertEquals(RoadCondition.JERK,
            RideHistoryAnalysis.observations(points.dropLast(1), listOf(impact)).single().event.condition)
        val pothole = impact.copy(condition = RoadCondition.POTHOLE)
        assertEquals(listOf(RideHistoryAnalysis.Observation(pothole)),
            RideHistoryAnalysis.observations(points, listOf(pothole)))
    }

    private fun point(at: Long, speed: Int, lng: Double) = RoutePoint(19.0, lng, at, speed)
}
