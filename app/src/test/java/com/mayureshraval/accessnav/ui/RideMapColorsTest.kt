package com.mayureshraval.accessnav.ui

import com.mayureshraval.accessnav.roadsense.Jerk
import com.mayureshraval.accessnav.roadsense.RoadCondition
import com.mayureshraval.accessnav.trips.RideHistoryAnalysis.Observation
import com.mayureshraval.accessnav.trips.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Test

class RideMapColorsTest {
    @Test fun coloursNearbySegmentsAndPreservesRideBreaksAndUnclassifiedRoad() {
        val points = listOf(
            point(0, 73.0), point(4_000, 73.0004), point(8_000, 73.0008),
            point(9_000, 73.0009), point(13_000, 73.0013), point(40_000, 73.0030),
        )
        fun event(at: Long, lng: Double, condition: RoadCondition, peak: Double) =
            Observation(Jerk(at, 19.0, lng, peak, 25.0, condition))
        val smooth = event(2_000, 73.0002, RoadCondition.SMOOTH, 0.0)
        val bump = event(2_100, 73.00021, RoadCondition.SPEED_BUMP, 8.0)
        val distant = event(11_000, 73.05, RoadCondition.POTHOLE, 11.0)
        val nearGap = event(25_000, 73.0020, RoadCondition.BRAKING, 4.0)
        assertEquals(listOf(null, bump, null, null, null, null),
            roadSenseSegments(points, setOf(3), listOf(smooth, bump, distant, nearGap)))
    }

    private fun point(time: Long, lng: Double) = RoutePoint(19.0, lng, time, 25)
}
