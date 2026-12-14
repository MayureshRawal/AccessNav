package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.nav.RouteTrafficLogic.RouteSummary
import com.mayureshraval.accessnav.nav.RouteTrafficLogic.TrafficInterval
import com.mayureshraval.accessnav.nav.RouteTrafficLogic.TrafficSpeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTrafficLogicTest {

    @Test fun buildsSeamlessTrafficSpansFillingGaps() {
        val intervals = listOf(
            TrafficInterval(2, 5, TrafficSpeed.SLOW),
            TrafficInterval(4, 7, TrafficSpeed.TRAFFIC_JAM),
        )
        val spans = RouteTrafficLogic.buildColoredSpans(10, intervals)
        assertEquals(4, spans.size)
        assertEquals(0 to 2, spans[0].startIdx to spans[0].endIdx)
        assertEquals(TrafficSpeed.NORMAL, spans[0].speed)

        assertEquals(2 to 4, spans[1].startIdx to spans[1].endIdx)
        assertEquals(TrafficSpeed.SLOW, spans[1].speed)

        // TRAFFIC_JAM overrides overlapping SLOW on [4..7]
        assertEquals(4 to 7, spans[2].startIdx to spans[2].endIdx)
        assertEquals(TrafficSpeed.TRAFFIC_JAM, spans[2].speed)

        assertEquals(7 to 9, spans[3].startIdx to spans[3].endIdx)
        assertEquals(TrafficSpeed.NORMAL, spans[3].speed)
    }

    @Test fun findsFastestAlternateRouteAboveThreshold() {
        val routes = listOf(
            RouteSummary(index = 0, distanceMeters = 12_000, durationSeconds = 1800, description = "NH 48"),
            RouteSummary(index = 1, distanceMeters = 13_500, durationSeconds = 1560, description = "Eastern Expy"),
            RouteSummary(index = 2, distanceMeters = 11_800, durationSeconds = 1770, description = "Service Rd"),
        )
        val fastest = RouteTrafficLogic.fastestFasterAlternative(0, routes, fasterThresholdSec = 60)!!
        assertEquals(1, fastest.index)
        assertEquals("4 min faster", fastest.label)
        assertTrue(fastest.isFaster)

        // Switching to the fastest route leaves no faster alternatives
        assertNull(RouteTrafficLogic.fastestFasterAlternative(1, routes, fasterThresholdSec = 60))
    }

    @Test fun roundTripsTrafficIntervalsCompactly() {
        val original = listOf(
            TrafficInterval(1, 4, TrafficSpeed.SLOW),
            TrafficInterval(8, 12, TrafficSpeed.TRAFFIC_JAM),
        )
        val encoded = RouteTrafficLogic.serializeIntervals(original)
        val decoded = RouteTrafficLogic.deserializeIntervals(encoded)
        assertEquals(original, decoded)
    }
}
