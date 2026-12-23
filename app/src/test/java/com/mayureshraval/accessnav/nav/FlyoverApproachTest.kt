package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.protocol.ClusterIcon
import org.junit.Assert.*
import org.junit.Test

class FlyoverApproachTest {
    private val p = RouteNavigator.LatLngPoint(19.0, 73.0)
    private fun step(text: String, metres: Int) =
        RouteNavigator.RouteStep("STRAIGHT", text, metres, 15, p, p, emptyList())
    private val guidance = RouteNavigator.GuidanceState(
        0, ClusterIcon.STRAIGHT, 400.0, "Continue straight", null, null,
        remainingMeters = 3000.0, remainingSeconds = 120, offRoute = false, arrived = false,
    )

    @Test fun speaksOneKilometerAndUsesTheRouteDirection() {
        val steps = listOf(step("Continue", 1000), step("Keep left onto Sion Flyover", 300))
        val hit = FlyoverApproach.namedAhead(steps, guidance.copy(metersToTurn = 1000.0))!!
        assertEquals("Keep left to take the flyover in one kilometer", hit.notice())
        assertEquals("Flyover in one kilometer", hit.copy(side = null).notice())
    }

    @Test fun warnsEvenWhenFlyoverIsTwoManeuversAhead() {
        val steps = listOf(step("Head north", 450), step("Keep left", 550), step("Take the flyover", 300))
        assertEquals(950.0, FlyoverApproach.namedAhead(steps, guidance)!!.metres, 0.001)
        assertNull(FlyoverApproach.namedAhead(steps, guidance.copy(metersToTurn = 500.0)))
    }

    @Test fun ignoresUnderpassesAndServiceRoadDirections() {
        assertNull(FlyoverApproach.namedAhead(listOf(step("Head", 500), step("Continue under the flyover", 200)), guidance))
        assertNull(FlyoverApproach.namedAhead(listOf(step("Head", 500), step("Turn onto Sion Flyover Service Road", 200)), guidance))
    }

    @Test fun crossingRoadDoesNotCountAsAlignedFlyover() {
        val a = RoadLevelOverlay.Point(19.0, 73.0)
        val b = RoadLevelOverlay.Point(19.001, 73.0)
        val cross = listOf(RoadLevelOverlay.Point(19.0005, 72.999), RoadLevelOverlay.Point(19.0005, 73.001))
        assertFalse(RoadLevelOverlay.followsRoad(a, b, cross))
        assertTrue(RoadLevelOverlay.followsRoad(a, b, listOf(b, a)))
    }

    @Test fun mappedApproachMeasuresRouteDistanceAndSkipsBridgesAlreadyEntered() {
        val pts = List(4) { RoadLevelOverlay.Point(19.0 + it * 0.002, 73.0) }
        val lengths = FlyoverApproach.cumulativeDistances(pts)
        val bridge = RoadLevelOverlay.Span(2, 2, "bridge", 1)
        assertEquals(lengths[2], FlyoverApproach.mappedAhead(listOf(bridge), pts, lengths, 0, pts[0])!!.metres, 0.01)
        assertNull(FlyoverApproach.mappedAhead(listOf(bridge), pts, lengths, 2, pts[2]))
    }

    @Test fun lateMapMetadataDoesNotRepeatTheSameAnnouncement() {
        val notices = FlyoverApproach.Notices()
        assertNotNull(notices.take(FlyoverApproach.Hit("step:4", 950.0, "Flyover"), 2000.0))
        assertNull(notices.take(FlyoverApproach.Hit("bridge:74", 600.0, "Elevated road"), 1690.0))
        assertNotNull(notices.take(FlyoverApproach.Hit("step:8", 950.0, "Flyover"), 1000.0))
    }

    @Test fun buildsFlyoverDecksFromGoogleRouteSteps() {
        val q = RouteNavigator.LatLngPoint(19.005, 73.0)
        val steps = listOf(
            RouteNavigator.RouteStep("KEEP_LEFT", "Keep left onto Manpada Flyover", 500, 30, p, q, listOf(p, q)),
            RouteNavigator.RouteStep("STRAIGHT", "Continue under the flyover", 200, 15, p, q, listOf(p, q)),
            RouteNavigator.RouteStep("TURN_LEFT", "Turn left onto Ghodbunder Service Road", 300, 20, p, q, listOf(p, q)),
            RouteNavigator.RouteStep("STRAIGHT", "Take the overpass", 100, 10, p, q, emptyList()),
        )
        val decks = FlyoverApproach.decksFromSteps(steps)
        assertEquals(1, decks.size)
        assertTrue(decks[0].onRoute)
        assertEquals(2, decks[0].points.size)
        assertEquals(19.0, decks[0].points[0].lat, 0.0001)
        assertEquals(19.005, decks[0].points[1].lat, 0.0001)
    }
}
