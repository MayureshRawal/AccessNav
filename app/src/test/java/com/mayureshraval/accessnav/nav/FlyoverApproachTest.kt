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

    @Test fun bridgeGeometryRequiresAnExplicitTagAndValidNodes() {
        val way = org.json.JSONObject("""
            {
              "id": 12,
              "tags": {"highway": "primary", "name": "Example Flyover", "oneway": "-1"},
              "nodes": [101, 102],
              "geometry": [{"lat": 19.0, "lon": 73.0}, {"lat": 19.005, "lon": 73.0}]
            }
        """.trimIndent())
        val tags = way.getJSONObject("tags")
        assertNull(RoadLevelOverlay.parseBridgeWay(way))
        tags.put("bridge", "yes").put("layer", "0")
        val deck = requireNotNull(RoadLevelOverlay.parseBridgeWay(way))
        assertEquals(0, deck.layer)
        assertEquals(listOf(102L, 101L), deck.nodes)
        assertEquals(19.005, deck.points.first().lat, 0.0)
        tags.put("tunnel", "yes")
        assertNull(RoadLevelOverlay.parseBridgeWay(way))
        tags.remove("tunnel")
        way.getJSONArray("geometry").put(0, org.json.JSONObject.NULL)
        assertNull(RoadLevelOverlay.parseBridgeWay(way))
    }

    @Test fun groundTrafficUsesMappedWayDirectionAndRejectsOtherLevels() {
        val way = org.json.JSONObject("""
            {
              "id": 98,
              "tags": {"highway": "secondary", "oneway": "-1"},
              "geometry": [{"lat": 19.0, "lon": 73.0}, {"lat": 19.005, "lon": 73.01}]
            }
        """.trimIndent())
        val tags = way.getJSONObject("tags")
        val ground = requireNotNull(RoadLevelOverlay.parseGroundRoad(way))
        assertTrue(ground.oneWay)
        assertEquals(19.005, ground.points.first().lat, 0.0)
        assertFalse(ground.twoWayConfirmed)
        tags.remove("oneway")
        assertFalse(requireNotNull(RoadLevelOverlay.parseGroundRoad(way)).twoWayConfirmed)
        tags.put("oneway", "no")
        assertTrue(requireNotNull(RoadLevelOverlay.parseGroundRoad(way)).twoWayConfirmed)
        tags.put("tunnel", "yes")
        assertNull(RoadLevelOverlay.parseGroundRoad(way))
        tags.remove("tunnel")
        tags.put("layer", "1")
        assertNull(RoadLevelOverlay.parseGroundRoad(way))
        tags.remove("layer")
        tags.put("motor_vehicle", "private")
        assertNull(RoadLevelOverlay.parseGroundRoad(way))
    }
}
