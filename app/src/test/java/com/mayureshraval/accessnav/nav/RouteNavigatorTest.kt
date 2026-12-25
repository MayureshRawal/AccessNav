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
        for (leftHandTraffic in listOf(true, false)) {
            assertEquals(ClusterIcon.U_TURN_RHT, RouteNavigator.mapManeuverToIcon("UTURN_LEFT", "Make a U-turn", leftHandTraffic))
            assertEquals(ClusterIcon.U_TURN, RouteNavigator.mapManeuverToIcon("UTURN_RIGHT", "Make a U-turn", leftHandTraffic))
        }
        assertEquals(ClusterIcon.OFF_RAMP_LEFT, RouteNavigator.mapManeuverToIcon("RAMP_LEFT", "Take exit left"))
        assertEquals(ClusterIcon.KEEP_RIGHT, RouteNavigator.mapManeuverToIcon("FORK_RIGHT", "Keep right"))
        // Without geometry, the exit number gives a typical four-way roundabout.
        assertEquals(
            ClusterIcon.RAB_CW_90,
            RouteNavigator.mapManeuverToIcon("ROUNDABOUT_LEFT", "At roundabout, take the 1st exit", leftHandTraffic = true),
        )
        assertEquals(
            ClusterIcon.RAB_CW_270,
            RouteNavigator.mapManeuverToIcon("ROUNDABOUT_LEFT", "At roundabout, take the 3rd exit", leftHandTraffic = true),
        )
        assertEquals(
            ClusterIcon.RAB_CCW_180,
            RouteNavigator.mapManeuverToIcon("ROUNDABOUT_RIGHT", "At roundabout, take the 2nd exit", leftHandTraffic = false),
        )
        assertEquals(
            ClusterIcon.ENTER_ROUNDABOUT,
            RouteNavigator.mapManeuverToIcon("ROUNDABOUT_LEFT", "Enter the roundabout", leftHandTraffic = true),
        )
                assertEquals(ClusterIcon.FERRY, RouteNavigator.mapManeuverToIcon("FERRY", "Board ferry"))
    }


    /**
     * Rider heads north into a roundabout at [entry]; the road out leaves in
     * the direction of [exitDir] (a lat/lng offset). Returns the icon shown.
     */
    private fun roundaboutIcon(
        instruction: String,
        exitDLat: Double,
        exitDLng: Double,
        leftHandTraffic: Boolean = true,
        ordinal: Int? = null,
    ): ClusterIcon {
        val a = p(19.2500, 72.9700)
        val entry = p(19.2540, 72.9700)
        val exit = p(19.2540 + exitDLat, 72.9700 + exitDLng)
        val end = p(exit.latitude + exitDLat, exit.longitude + exitDLng)
        val steps = listOf(
            RouteNavigator.RouteStep("DEPART", "Head north", 430, 50, a, entry, listOf(a, entry)),
            RouteNavigator.RouteStep(
                if (leftHandTraffic) "ROUNDABOUT_LEFT" else "ROUNDABOUT_RIGHT", instruction, 180, 25,
                entry, exit, listOf(entry, exit), roundaboutExitOrdinal = ordinal,
            ),
            RouteNavigator.RouteStep("STRAIGHT", "Continue", 220, 25, exit, end, listOf(exit, end)),
        )
        return RouteNavigator.evaluate(
            steps, 0, p(19.2532, 72.9700), end, "End", leftHandTraffic = leftHandTraffic,
        ).icon
    }

    @Test fun roundaboutAngleFollowsTheRoadOutLeftHandTraffic() {
        // Clockwise ring entered from the south: left exit is the short way round.
        assertEquals(ClusterIcon.RAB_CW_90, roundaboutIcon("At the roundabout, take the 1st exit", 0.0, -0.0020))
        assertEquals(ClusterIcon.RAB_CW_180, roundaboutIcon("At the roundabout, take the 2nd exit", 0.0040, 0.0))
        assertEquals(ClusterIcon.RAB_CW_270, roundaboutIcon("At the roundabout, take the 3rd exit", 0.0, 0.0020))
    }

    @Test fun roundaboutAngleFollowsTheRoadOutRightHandTraffic() {
        // Counter-clockwise ring: right exit is the short way round.
        assertEquals(ClusterIcon.RAB_CCW_90, roundaboutIcon("At the roundabout, take the 1st exit", 0.0, 0.0020, leftHandTraffic = false))
        assertEquals(ClusterIcon.RAB_CCW_270, roundaboutIcon("At the roundabout, take the 3rd exit", 0.0, -0.0020, leftHandTraffic = false))
    }

    @Test fun roundaboutRightExitIsNotDrawnAsLeft() {
        // Regression: the exit direction was inverted, so a right exit showed as a left one.
        val icon = roundaboutIcon("At the roundabout, take the 2nd exit onto Forest Ave", 0.0, 0.0020)
        assertEquals(ClusterIcon.RAB_CW_270, icon)
    }

    @Test fun exitNumberReplacesImplausibleRoundaboutGeometry() {
        // A "1st exit" cannot be a full U-turn round the ring: the geometry was misread.
        val icon = roundaboutIcon("At roundabout, take the 1st exit", -0.0020, 0.0)
        assertEquals(ClusterIcon.RAB_CW_90, icon)
    }

    @Test fun plausibleGeometryBeatsTheExitNumber() {
        // "2nd exit" on a roundabout whose second exit is to the right: draw it to the right.
        assertEquals(ClusterIcon.RAB_CW_270, roundaboutIcon("Take exit 2 at roundabout", 0.0, 0.0020, ordinal = 2))
    }

    @Test fun routingEngineExitNumberReplacesGeometryThatCannotBeRight() {
        // A 4th exit cannot be a 90-degree left off the entry.
        assertEquals(ClusterIcon.RAB_CW_315, roundaboutIcon("Take exit 4 at roundabout", 0.0, -0.0020, ordinal = 4))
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

        // Midpoint along step 0 (~250m north) -> turn is close enough to preview
        val state = RouteNavigator.evaluate(steps, 0, p(19.2534, 72.9700), step1End, "Thane Station")
        assertEquals(0, state.stepIndex)
        assertEquals(ClusterIcon.TURN_RIGHT, state.icon)
        assertTrue(state.metersToTurn in 90.0..150.0)
        assertFalse(state.offRoute)
        assertFalse(state.arrived)
    }

    @Test fun keepsStraightIconUntilTurnIsWithin150Meters() {
        val a = p(19.2500, 72.9700)
        val b = p(19.2545, 72.9700)
        val c = p(19.2545, 72.9745)
        val steps = listOf(
            RouteNavigator.RouteStep("DEPART", "Head north", 500, 60, a, b, listOf(a, b)),
            RouteNavigator.RouteStep("TURN_RIGHT", "Turn right onto Service Rd", 470, 70, b, c, listOf(b, c)),
        )
        val far = RouteNavigator.evaluate(steps, 0, p(19.2513, 72.9700), c, "End")
        assertTrue(far.metersToTurn > 150.0)
        assertEquals(ClusterIcon.STRAIGHT, far.icon)
        assertEquals("Continue straight", far.instruction)
        assertEquals("Turn right onto Service Rd", far.voiceInstruction)

        val middle = RouteNavigator.evaluate(steps, 0, p(19.2530, 72.9700), c, "End")
        assertTrue(middle.metersToTurn > 150.0)
        assertEquals(ClusterIcon.STRAIGHT, middle.icon)
        val near = RouteNavigator.evaluate(steps, 0, p(19.2535, 72.9700), c, "End")
        assertTrue(near.metersToTurn < 150.0)
        assertEquals(ClusterIcon.TURN_RIGHT, near.icon)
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

    @Test fun doesNotJumpToNearbyFutureParallelRouteStep() {
        val a = p(19.2500, 72.9700)
        val b = p(19.2540, 72.9700)
        val parallelNear = p(19.2505, 72.97008) // about 7m beside the current road
        val parallelFar = p(19.2545, 72.97008)
        val steps = listOf(
            RouteNavigator.RouteStep("DEPART", "Head north", 450, 50, a, b, listOf(a, b)),
            RouteNavigator.RouteStep("TURN_RIGHT", "Turn right onto parallel road", 390, 45,
                b, parallelNear, listOf(b, parallelFar, parallelNear)),
            RouteNavigator.RouteStep("TURN_LEFT", "Turn left", 250, 30,
                parallelNear, p(19.2505, 72.9730), listOf(parallelNear, p(19.2505, 72.9730))),
        )
        val state = RouteNavigator.evaluate(steps, 0, p(19.2510, 72.9700), steps.last().end, "End")
        assertEquals(0, state.stepIndex)
        assertEquals(ClusterIcon.STRAIGHT, state.icon)
        assertEquals("Continue straight", state.instruction)
        assertTrue(state.metersToTurn > 300.0)
    }

    @Test fun exposesDistanceToFollowingManoeuvre() {
        val a = p(19.2500, 72.9700)
        val b = p(19.2540, 72.9700)
        val c = p(19.2540, 72.9740)
        val d = p(19.2580, 72.9740)
        val steps = listOf(
            RouteNavigator.RouteStep("DEPART", "Head north", 450, 50, a, b, listOf(a, b)),
            RouteNavigator.RouteStep("ROUNDABOUT_LEFT", "At roundabout, take the 3rd exit", 400, 45, b, c, listOf(b, c)),
            RouteNavigator.RouteStep("TURN_RIGHT", "Turn right onto Service Road", 450, 50, c, d, listOf(c, d)),
        )
        val state = RouteNavigator.evaluate(steps, 0, p(19.2520, 72.9700), d, "End")
        assertNull(state.nextMetersToTurn)
        assertNull(state.nextInstruction)
    }

    @Test fun detectsOffRouteWhenFarFromPolyline() {
        val a = p(19.2500, 72.9700)
        val b = p(19.2550, 72.9700)
        val steps = listOf(RouteNavigator.RouteStep("DEPART", "Head north", 550, 60, a, b, listOf(a, b)))

        // ~105m east off the route line
        val state = RouteNavigator.evaluate(steps, 0, p(19.2525, 72.9711), b, "Destination")
        assertTrue(state.offRoute)
    }


    @Test fun doesNotRecoverToNearbyFutureLegWhenGpsHeadingDisagrees() {
        val a = p(19.2500, 72.9700)
        val b = p(19.2520, 72.9700)
        val c = p(19.2540, 72.9700)
        val d = p(19.2540, 72.9720)
        val steps = listOf(
            RouteNavigator.RouteStep("DEPART", "Head north", 220, 25, a, b, listOf(a, b)),
            RouteNavigator.RouteStep("TURN_RIGHT", "Turn right", 220, 25, b, c, listOf(b, c)),
            RouteNavigator.RouteStep("STRAIGHT", "Continue east", 220, 25, c, d, listOf(c, d)),
        )
        val state = RouteNavigator.evaluate(
            steps, currentStepIdx = 0, pos = p(19.2530, 72.97005), dest = d,
            destLabel = "End", bearingDeg = 180f, speedKmh = 25,
        )
        assertEquals(0, state.stepIndex)
    }

    @Test fun recoversOneLegWhenGpsHeadingMatchesNextLeg() {
        val a = p(19.2500, 72.9700)
        val b = p(19.2520, 72.9700)
        val c = p(19.2540, 72.9700)
        val d = p(19.2560, 72.9700)
        val steps = listOf(
            RouteNavigator.RouteStep("DEPART", "Head north", 220, 25, a, b, listOf(a, b)),
            RouteNavigator.RouteStep("STRAIGHT", "Continue north", 220, 25, b, c, listOf(b, c)),
            RouteNavigator.RouteStep("STRAIGHT", "Continue north", 220, 25, c, d, listOf(c, d)),
        )
        val state = RouteNavigator.evaluate(
            steps, currentStepIdx = 0, pos = p(19.2530, 72.97005), dest = d,
            destLabel = "End", bearingDeg = 0f, speedKmh = 25,
        )
        assertEquals(1, state.stepIndex)
    }


    @Test fun gpsCourseDisambiguatesCountdownAtOverlappingRouteGeometry() {
        val west = p(19.2500, 72.9690)
        val crossing = p(19.2500, 72.9700)
        val east = p(19.2500, 72.9710)
        val north = p(19.2510, 72.9700)
        val south = p(19.2490, 72.9700)
        val step = RouteNavigator.RouteStep(
            "STRAIGHT", "Continue", 700, 90, west, south,
            listOf(west, crossing, east, north, crossing, south),
        )
        val eastbound = RouteNavigator.evaluate(
            listOf(step), 0, crossing, south, "End",
            bearingDeg = 90f, speedKmh = 25,
        )
        val southbound = RouteNavigator.evaluate(
            listOf(step), 0, crossing, south, "End",
            bearingDeg = 180f, speedKmh = 25,
        )
        assertTrue(eastbound.metersToTurn > southbound.metersToTurn + 100.0)
    }


    @Test fun retainsLastSnapBrieflyForPlausibleModeratelyInaccurateFix() {
        val snapped = p(19.2500, 72.9700)
        val raw = p(19.2501, 72.9700) // about 11m away
        assertTrue(RouteNavigator.shouldRetainLastSnappedPosition(
            raw, snapped, snapAgeMs = 2_000L, accuracyMeters = 30f, speedMetersPerSecond = 4f,
        ))
    }

    @Test fun doesNotRetainSnapForAccurateFixOrLargeJumpOrExpiredSnap() {
        val snapped = p(19.2500, 72.9700)
        val nearby = p(19.2501, 72.9700)
        val far = p(19.2510, 72.9700)
        assertFalse(RouteNavigator.shouldRetainLastSnappedPosition(
            nearby, snapped, 1_000L, 10f, 2f,
        ))
        assertFalse(RouteNavigator.shouldRetainLastSnappedPosition(
            far, snapped, 1_000L, 40f, 2f,
        ))
        assertFalse(RouteNavigator.shouldRetainLastSnappedPosition(
            nearby, snapped, 4_001L, 40f, 2f,
        ))
        assertFalse(RouteNavigator.shouldRetainLastSnappedPosition(
            nearby, snapped, 1_000L, 50f, 2f,
        ))
    }

    @Test fun routeSnapStaysNearPreviousSegmentAtSelfCrossing() {
        val p0 = p(19.25005, 72.9695)
        val p1 = p(19.25005, 72.9710)
        val p2 = p(19.2510, 72.9710)
        val p3 = p(19.2510, 72.9700)
        val crossing = p(19.2500, 72.9700)
        val p5 = p(19.2490, 72.9700)
        val route = listOf(p0, p1, p2, p3, crossing, p5)
        val snap = RouteNavigator.snapToRoute(
            pos = crossing,
            points = route,
            maxSnapMeters = 120.0,
            previousSegmentIndex = 0,
            forwardSegmentWindow = 1,
        )
        assertTrue(snap != null)
        assertTrue(snap!!.segmentIndex <= 1)
    }

    @Test fun routeSnapCanAdvanceWithinContinuityWindow() {
        val points = listOf(
            p(19.2500, 72.9700),
            p(19.2510, 72.9700),
            p(19.2520, 72.9700),
            p(19.2530, 72.9700),
        )
        val snap = RouteNavigator.snapToRoute(
            pos = p(19.2525, 72.97002),
            points = points,
            previousSegmentIndex = 0,
            forwardSegmentWindow = 3,
        )
        assertEquals(2, snap?.segmentIndex)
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

        val state = RouteNavigator.evaluate(steps, 0, p(19.2531, 72.9700), p3, "Waghbil")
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

        val state = RouteNavigator.evaluate(steps, 0, p(19.2531, 72.9700), p3, "Thane")
        assertEquals("Turn left toward Waghbil Rd", state.instruction)
        assertEquals("Turn right onto Ghodbunder Rd", state.nextInstruction)
        assertEquals(ClusterIcon.TURN_RIGHT, state.nextIcon)
    }

    @Test fun snapsJitteredGpsOntoRoadAndComputesRoadBearing() {
        val route = listOf(p(19.2500, 72.9700), p(19.2600, 72.9700))
        // ~15m east off the road -> snaps directly back onto longitude 72.9700 heading ~0 deg North
        val snap = RouteNavigator.snapToRoute(p(19.2550, 72.97015), route, maxSnapMeters = 40.0)
        assertTrue(snap != null)
        assertEquals(72.9700, snap!!.point.longitude, 0.00001)
        assertTrue(snap.bearingDeg < 5f || snap.bearingDeg > 355f)

        // ~80m off-road -> does NOT falsely snap
        assertNull(RouteNavigator.snapToRoute(p(19.2550, 72.9708), route, maxSnapMeters = 40.0))
    }

    @Test fun advancesAcrossMultiStepShortcutBeyondFourSteps() {
        // 7 sequential 150m north segments; jump straight to step 5 -> evaluator catches step 5 immediately
        val pts = (0..7).map { i -> p(19.2500 + i * 0.0014, 72.9700) }
        val steps = (0 until 7).map { i ->
            RouteNavigator.RouteStep("STRAIGHT", "Seg $i", 150, 20, pts[i], pts[i + 1], listOf(pts[i], pts[i + 1]))
        }
        val midSeg5 = p(pts[5].latitude + 0.00005, 72.9700)
        val state = RouteNavigator.evaluate(
            steps, currentStepIdx = 4, pos = midSeg5, dest = pts.last(),
            destLabel = "End", bearingDeg = 0f, speedKmh = 25,
        )
        // A large GPS jump recovers conservatively, one leg per fix.
        assertEquals(5, state.stepIndex)
        assertFalse(state.offRoute)
    }

    // Right turn at b, then a left turn 55 m later (e.g. under a flyover).
    private fun flyoverSteps(): Pair<List<RouteNavigator.RouteStep>, RouteNavigator.LatLngPoint> {
        val a = p(19.2500, 72.9700)
        val b = p(19.2545, 72.9700)
        val c = p(19.2545, 72.9745)
        val d = p(19.2550, 72.9745)
        return listOf(
            RouteNavigator.RouteStep("DEPART", "Head north", 500, 60, a, b, listOf(a, b)),
            RouteNavigator.RouteStep("TURN_RIGHT", "Turn right", 470, 70, b, c, listOf(b, c)),
            RouteNavigator.RouteStep("TURN_LEFT", "Turn left", 55, 20, c, d, listOf(c, d)),
        ) to d
    }

    @Test fun turnIconStaysUntilTheTurnIsActuallyMade() {
        val (steps, dest) = flyoverSteps()
        for (metersBefore in listOf(60.0, 40.0, 25.0, 12.0, 5.0)) {
            val pos = p(19.2545 - metersBefore / 111_320.0, 72.9700)
            val g = RouteNavigator.evaluate(steps, 0, pos, dest, "End", bearingDeg = 0f, speedKmh = 22)
            assertEquals(0, g.stepIndex)
            assertEquals(ClusterIcon.TURN_RIGHT, g.icon)
        }
    }

    @Test fun advancesOnlyAfterTurningOntoTheNextLeg() {
        val (steps, dest) = flyoverSteps()
        val pastCorner = p(19.2545, 72.9700 + 12 / 105_000.0)
        // Still pointing north just past the corner: the turn is not confirmed yet.
        assertEquals(0, RouteNavigator.evaluate(steps, 0, pastCorner, dest, "End", bearingDeg = 5f, speedKmh = 20).stepIndex)
        // Heading east along the next leg: confirmed.
        assertEquals(1, RouteNavigator.evaluate(steps, 0, pastCorner, dest, "End", bearingDeg = 90f, speedKmh = 20).stepIndex)
        // A stale course but clearly on the next leg: still advances.
        val wellPast = p(19.2545, 72.9700 + 30 / 105_000.0)
        assertEquals(1, RouteNavigator.evaluate(steps, 0, wellPast, dest, "End", bearingDeg = 5f, speedKmh = 20).stepIndex)
    }
}
