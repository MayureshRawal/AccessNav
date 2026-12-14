package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.protocol.ClusterIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteNavigatorTest {

    private fun p(lat: Double, lng: Double) = RouteNavigator.LatLngPoint(lat, lng)

    @Test fun mapsGoogleManeuversToClusterIcons() {
        assertEquals(ClusterIcon.TURN_LEFT, RouteNavigator.mapManeuverToIcon("TURN_LEFT", "Turn left onto Ghodbunder Rd"))
        assertEquals(ClusterIcon.SHARP_RIGHT, RouteNavigator.mapManeuverToIcon("TURN_SHARP_RIGHT", "Sharp right"))
        assertEquals(ClusterIcon.SLIGHT_LEFT, RouteNavigator.mapManeuverToIcon("TURN_SLIGHT_LEFT", "Slight left"))
        assertEquals(ClusterIcon.U_TURN, RouteNavigator.mapManeuverToIcon("UTURN_LEFT", "Make a U-turn", leftHandTraffic = true))
        assertEquals(ClusterIcon.OFF_RAMP_LEFT, RouteNavigator.mapManeuverToIcon("RAMP_LEFT", "Take exit left"))
        assertEquals(ClusterIcon.KEEP_RIGHT, RouteNavigator.mapManeuverToIcon("FORK_RIGHT", "Keep right"))
        assertEquals(
            ClusterIcon.RAB_CW_180,
            RouteNavigator.mapManeuverToIcon("ROUNDABOUT_LEFT", "At roundabout, take the 2nd exit", leftHandTraffic = true),
        )
        assertEquals(ClusterIcon.FERRY, RouteNavigator.mapManeuverToIcon("FERRY", "Board ferry"))
    }

    @Test fun evaluatesUpcomingTurnAndCountdownAlongRoute() {
        val step0Start = p(19.2500, 72.9700)
        val step0End = p(19.2545, 72.9700) // ~500m north
        val step1End = p(19.2545, 72.9745) // ~470m east

        val steps = listOf(
            RouteNavigator.RouteStep(
                maneuver = "DEPART",
                instruction = "Head north on Service Rd",
                distanceMeters = 500,
                durationSeconds = 60,
                start = step0Start,
                end = step0End,
                points = listOf(step0Start, step0End),
            ),
            RouteNavigator.RouteStep(
                maneuver = "TURN_RIGHT",
                instruction = "Turn right toward Thane Station",
                distanceMeters = 470,
                durationSeconds = 70,
                start = step0End,
                end = step1End,
                points = listOf(step0End, step1End),
            ),
        )

        // Midpoint along step 0 (~250m north) -> should show upcoming TURN_RIGHT in ~250m
        val state = RouteNavigator.evaluate(steps, 0, p(19.25225, 72.9700), step1End, "Thane Station")
        assertEquals(0, state.stepIndex)
        assertEquals(ClusterIcon.TURN_RIGHT, state.icon)
        assertTrue(state.metersToTurn in 210.0..290.0)
        assertFalse(state.offRoute)
        assertFalse(state.arrived)
    }

    @Test fun advancesStepNearTurnAndDetectsArrival() {
        val step0Start = p(19.2500, 72.9700)
        val step0End = p(19.2545, 72.9700)
        val step1End = p(19.2545, 72.9745)

        val steps = listOf(
            RouteNavigator.RouteStep("DEPART", "Head north", 500, 60, step0Start, step0End, listOf(step0Start, step0End)),
            RouteNavigator.RouteStep("TURN_RIGHT", "Turn right", 470, 70, step0End, step1End, listOf(step0End, step1End)),
        )

        val nearCorner = RouteNavigator.evaluate(steps, 0, p(19.25445, 72.9700), step1End, "Thane Station")
        assertEquals(1, nearCorner.stepIndex)

        val atDest = RouteNavigator.evaluate(steps, 1, p(19.2545, 72.9744), step1End, "Thane Station")
        assertTrue(atDest.arrived)
        assertEquals(ClusterIcon.DESTINATION, atDest.icon)
    }

    @Test fun detectsOffRouteWhenFarFromPolyline() {
        val a = p(19.2500, 72.9700)
        val b = p(19.2550, 72.9700)
        val steps = listOf(RouteNavigator.RouteStep("DEPART", "Head north", 550, 60, a, b, listOf(a, b)))

        // ~105m east off the route line
        val state = RouteNavigator.evaluate(steps, 0, p(19.2525, 72.9711), b, "Destination")
        assertTrue(state.offRoute)
    }

    @Test fun formatsShortAndHourPlusDurationsCleanly() {
        assertEquals("27 min", RouteNavigator.formatDuration(27 * 60))
        assertEquals("2h", RouteNavigator.formatDuration(120 * 60))
        assertEquals("2h 48m", RouteNavigator.formatDuration(168 * 60))
        assertEquals("2h 50m", RouteNavigator.formatDuration(170 * 60))
    }

    @Test fun suppressesDuplicateNextInstruction() {
        val p0 = p(19.2500, 72.9700)
        val p1 = p(19.2540, 72.9700)
        val p2 = p(19.2540, 72.9730)
        val p3 = p(19.2570, 72.9730)
        val steps = listOf(
            RouteNavigator.RouteStep("DEPART", "Head north", 450, 50, p0, p1, listOf(p0, p1)),
            RouteNavigator.RouteStep("TURN_LEFT", "Turn left toward Waghbil Rd", 320, 40, p1, p2, listOf(p1, p2)),
            RouteNavigator.RouteStep("TURN_LEFT", "  turn left   toward Waghbil Rd ", 330, 45, p2, p3, listOf(p2, p3)),
        )

        val state = RouteNavigator.evaluate(steps, 0, p(19.2520, 72.9700), p3, "Waghbil")
        assertEquals("Turn left toward Waghbil Rd", state.instruction)
        assertNull(state.nextInstruction)
        assertNull(state.nextIcon)
    }

    @Test fun keepsDistinctNextInstruction() {
        val p0 = p(19.2500, 72.9700)
        val p1 = p(19.2540, 72.9700)
        val p2 = p(19.2540, 72.9730)
        val p3 = p(19.2570, 72.9730)
        val steps = listOf(
            RouteNavigator.RouteStep("DEPART", "Head north", 450, 50, p0, p1, listOf(p0, p1)),
            RouteNavigator.RouteStep("TURN_LEFT", "Turn left toward Waghbil Rd", 320, 40, p1, p2, listOf(p1, p2)),
            RouteNavigator.RouteStep("TURN_RIGHT", "Turn right onto Ghodbunder Rd", 330, 45, p2, p3, listOf(p2, p3)),
        )

        val state = RouteNavigator.evaluate(steps, 0, p(19.2520, 72.9700), p3, "Thane")
        assertEquals("Turn left toward Waghbil Rd", state.instruction)
        assertEquals("Turn right onto Ghodbunder Rd", state.nextInstruction)
        assertEquals(ClusterIcon.TURN_RIGHT, state.nextIcon)
    }
}
