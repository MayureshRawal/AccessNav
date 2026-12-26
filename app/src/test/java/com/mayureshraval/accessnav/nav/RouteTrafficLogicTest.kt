package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.nav.RouteTrafficLogic.RouteSummary
import com.mayureshraval.accessnav.nav.RouteTrafficLogic.TrafficInterval
import com.mayureshraval.accessnav.nav.RouteTrafficLogic.TrafficSpeed
import com.mayureshraval.accessnav.nav.RouteNavigator.LatLngPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTrafficLogicTest {

    @Test fun recognisesRemainingRouteButRejectsGenuineForkWithSameEndpoints() {
        val current = listOf(LatLngPoint(19.0, 73.004), LatLngPoint(19.0, 73.008), LatLngPoint(19.0, 73.012))
        val same = listOf(current.first(), LatLngPoint(19.00001, 73.006), current.last())
        val fork = listOf(current.first(), LatLngPoint(19.0005, 73.008),
            LatLngPoint(19.0005, 73.010), current.last())
        assertTrue(RouteTrafficLogic.sameCorridor(current, same))
        assertFalse(RouteTrafficLogic.sameCorridor(current, fork))
    }

    @Test fun refreshesTrafficOnSelectedGeometryAndRetainsTravelledPart() {
        val selected = (0..4).map { LatLngPoint(19.0, 73.0 + it * 0.001) }
        val fresh = listOf(selected[1], LatLngPoint(19.0, 73.0025), selected[4])
        val updated = RouteTrafficLogic.refreshIntervals(selected, 1,
            listOf(TrafficInterval(0, 4, TrafficSpeed.SLOW)), fresh,
            listOf(TrafficInterval(0, 1, TrafficSpeed.NORMAL), TrafficInterval(1, 2, TrafficSpeed.TRAFFIC_JAM)))
        assertEquals(TrafficSpeed.SLOW, RouteTrafficLogic.buildColoredSpans(selected.size, updated).first().speed)
        assertEquals(TrafficInterval(3, 4, TrafficSpeed.TRAFFIC_JAM), updated.last())
    }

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

    @Test fun assignsGreenYellowRedRouteTiersBySpeedAndCost() {
        val tiers3 = RouteTrafficLogic.assignRouteTiers(
            costsInr = listOf(8.5, 8.4, 9.5),
            durationSeconds = listOf(600, 660, 690),
            distanceMeters = listOf(3600, 3600, 4000),
        )
        assertEquals(RouteTrafficLogic.RouteTier.GREEN, tiers3[0])
        assertEquals(RouteTrafficLogic.RouteTier.YELLOW, tiers3[1])
        assertEquals(RouteTrafficLogic.RouteTier.RED, tiers3[2])

        val tiers2 = RouteTrafficLogic.assignRouteTiers(
            costsInr = listOf(12.0, 9.0),
            durationSeconds = listOf(900, 720),
            distanceMeters = listOf(4500, 3500),
        )
        assertEquals(RouteTrafficLogic.RouteTier.RED, tiers2[0])
        assertEquals(RouteTrafficLogic.RouteTier.GREEN, tiers2[1])
    }

    @Test fun summarizesCongestionLevels() {
        val pts = listOf(
            RouteNavigator.LatLngPoint(19.2000, 72.9700),
            RouteNavigator.LatLngPoint(19.2020, 72.9700),
            RouteNavigator.LatLngPoint(19.2040, 72.9700),
            RouteNavigator.LatLngPoint(19.2060, 72.9700),
        )
        val unknown = RouteTrafficLogic.summarizeCongestion(pts, emptyList(), trafficKnown = false)
        assertEquals(RouteTrafficLogic.CongestionLevel.UNKNOWN, unknown.level)
        assertEquals("Traffic unavailable", unknown.label)

        val clear = RouteTrafficLogic.summarizeCongestion(pts, emptyList(), trafficKnown = true)
        assertEquals(RouteTrafficLogic.CongestionLevel.CLEAR, clear.level)
        assertEquals("Clear traffic", clear.label)

        val clearCar = RouteTrafficLogic.summarizeCongestion(pts, emptyList(), trafficKnown = true, viaDriveFallback = true)
        assertEquals(RouteTrafficLogic.CongestionLevel.CLEAR, clearCar.level)
        assertEquals("Clear · car traffic", clearCar.label)

        val slow = RouteTrafficLogic.summarizeCongestion(
            pts,
            listOf(TrafficInterval(0, 1, TrafficSpeed.SLOW)),
            trafficKnown = true,
        )
        assertEquals(RouteTrafficLogic.CongestionLevel.SLOW, slow.level)
        assertTrue(slow.label.startsWith("1 slow spot · "))

        val heavy = RouteTrafficLogic.summarizeCongestion(
            pts,
            listOf(
                TrafficInterval(0, 1, TrafficSpeed.SLOW),
                TrafficInterval(2, 3, TrafficSpeed.TRAFFIC_JAM),
            ),
            trafficKnown = true,
            viaDriveFallback = true,
        )
        assertEquals(RouteTrafficLogic.CongestionLevel.HEAVY, heavy.level)
        assertTrue(heavy.label.contains("jam") && heavy.label.contains("slow") && heavy.label.endsWith("· car"))
    }
}
