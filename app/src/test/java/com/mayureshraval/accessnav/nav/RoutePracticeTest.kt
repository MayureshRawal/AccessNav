package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.nav.RouteNavigator.LatLngPoint
import com.mayureshraval.accessnav.nav.RouteNavigator.RouteStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePracticeTest {
    private val start = LatLngPoint(19.0, 73.0)
    private val corner = LatLngPoint(19.0, 73.004)
    private val end = LatLngPoint(19.004, 73.004)
    private val path = listOf(start, corner, end)
    private fun step(a: LatLngPoint, b: LatLngPoint, maneuver: String, instruction: String) =
        RouteStep(maneuver, instruction, RouteNavigator.haversineMeters(a, b).toInt(), 45, a, b, listOf(a, b))

    @Test fun resolvesFiftyMetreTicksAndUnmarkedTapsOnTheLine() {
        val ruler = RoutePractice(path, emptyList())
        val point = ruler.at(50.0).point
        assertEquals(50.0, RouteNavigator.haversineMeters(start, point), 0.2)
        val tapped = ruler.nearest(LatLngPoint(19.00005, 73.0013))!!
        assertEquals(19.0, tapped.point.latitude, 0.00001)
        assertTrue(tapped.metres > 100)
        assertEquals(ruler.length, ruler.at(1e6).metres, 0.01)
    }

    @Test fun supportsJumpingForwardAcrossTurnsAndBackToTheStart() {
        val ruler = RoutePractice(path, listOf(step(start, corner, "STRAIGHT", "Head east"),
            step(corner, end, "FORK_LEFT", "Keep left onto the flyover")))
        val approach = ruler.guidance(ruler.at(150.0), end, "Destination", true)
        assertEquals("FORK_LEFT", approach.voiceManeuver)
        assertEquals(0, approach.stepIndex)
        assertEquals(1, ruler.guidance(ruler.at(580.0), end, "Destination", true).stepIndex)
        assertEquals(0, ruler.guidance(ruler.at(0.0), end, "Destination", true).stepIndex)
    }
}
