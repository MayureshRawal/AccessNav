package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.protocol.ClusterIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalTime

class NavTextTest {

    private val now = LocalTime.of(19, 0)

    @Test fun classicLayout() {
        val p = NavText.parse("350 m", "towards MG Road", "12 min · 4.5 km · 7:42 pm ETA", null, now)
        assertEquals(350.0, p.metersToTurn!!, 0.01)
        assertEquals("towards MG Road", p.instruction)
        assertEquals(4500.0, p.remainingMeters!!, 0.01)
        assertEquals(LocalTime.of(19, 42), p.eta)
        assertNull(p.textIcon)
    }

    @Test fun newerTitleLayout() {
        val p = NavText.parse("1.2 km · Turn left onto Right Bank Rd", null, "25 min · 13 km · 19:25", "1.2 km", now)
        assertEquals(1200.0, p.metersToTurn!!, 0.01)
        assertEquals(ClusterIcon.TURN_LEFT, p.textIcon)
        assertEquals(LocalTime.of(19, 25), p.eta)
    }

    @Test fun etaFromDurationOnly() {
        assertEquals(LocalTime.of(20, 5), NavText.parseEta("1 hr 5 min · 40 km", now))
    }

    @Test fun twelveAm() {
        assertEquals(LocalTime.of(0, 15), NavText.parseEta("12:15 am", now))
    }

    @Test fun maneuvers() {
        fun m(s: String) = NavText.maneuverFromText(s, leftHandTraffic = true)
        assertEquals(ClusterIcon.SHARP_RIGHT, m("Sharp right onto NH 48"))
        assertEquals(ClusterIcon.SLIGHT_LEFT, m("Slight left"))
        assertEquals(ClusterIcon.KEEP_RIGHT, m("Keep right at the fork"))
        assertEquals(ClusterIcon.U_TURN, m("Make a U-turn"))
        assertEquals(ClusterIcon.U_TURN, m("Make a right U-turn at Central Ave"))
        assertEquals(ClusterIcon.U_TURN_RHT, m("Make a left U-turn"))
        assertEquals(ClusterIcon.U_TURN, m("Make a U-turn at Left Bank Road"))
        assertEquals(ClusterIcon.RAB_CW_90, m("At the roundabout, take the 1st exit onto Ring Rd"))
        assertEquals(ClusterIcon.RAB_CW_180, m("At the roundabout, take the 2nd exit"))
        assertEquals(ClusterIcon.RAB_CW_270, m("At the roundabout, take the third exit"))
        assertEquals(ClusterIcon.DESTINATION, m("Your destination will be on the left"))
        assertEquals(ClusterIcon.TURN_LEFT, m("Turn left onto Harding Rd"))
        assertEquals(ClusterIcon.STRAIGHT, m("Continue onto Right Bank Rd"))
        assertEquals(ClusterIcon.HEAD_NORTH, m("Head north on MG Rd"))
        assertEquals(ClusterIcon.HEAD_SOUTHWEST, m("Head southwest toward 5th Cross"))
        assertEquals(ClusterIcon.HEAD_NORTHEAST, m("Head north-east"))
        assertEquals(ClusterIcon.OFF_RAMP_LEFT, m("Take the exit on the left"))
        assertNull(m("towards Koramangala"))
    }

    @Test fun etaStringIsNotAnArrival() {
        assertNull(NavText.maneuverFromText("Arrive at 16:51"))
    }

    @Test fun reroutingDetected() {
        assertTrue(NavText.parse("Rerouting…", null, "Arrive", null, now).rerouting)
        assertTrue(NavText.parse("Recalculating", null, null, null, now).rerouting)
        assertFalse(NavText.parse("350 m", "towards MG Road", "7:42 pm ETA", null, now).rerouting)
    }

    @Test fun units() {
        assertEquals(804.672, NavText.toMeters("0.5 mi")!!, 0.01)
        assertEquals(152.4, NavText.toMeters("500 ft")!!, 0.01)
        assertEquals(2500.0, NavText.toMeters("2,5 km")!!, 0.01)
    }

    /** ProgressStyle guidance whose text carries no distance. */
    @Test fun progressBarDistances() {
        assertEquals(null to 9732.0, NavText.fromProgress(0, 9732, emptyList()))
        assertEquals(350.0 to 9232.0, NavText.fromProgress(500, 9732, listOf(200, 850, 4000)))
        assertEquals(null to 0.0, NavText.fromProgress(9800, 9732, listOf(9732)))
        assertEquals(null to null, NavText.fromProgress(0, 0, listOf(10)))
    }

    @Test fun computesRemainingDurationAndLocationHint() {
        val gmaps = NavText.parse("Head south", "towards Waghbil Rd", "9.9 km · 19:25", null, now)
        assertEquals(25 * 60, gmaps.remainingSeconds)
        assertEquals("Waghbil Rd", gmaps.locationHint)
        assertNull(gmaps.destinationName)

        val longTrip = NavText.parse("550 m", "Turn left toward Waghbil Rd", "2 hr 29 min · 89 km · 21:35", null, now)
        assertEquals((2 * 3600) + (29 * 60), longTrip.remainingSeconds)
        assertEquals("Waghbil Rd", longTrip.locationHint)
        assertNull(longTrip.destinationName)

        val arrival = NavText.parse("Arriving at Thane Station West", null, "1 min · 50 m · 19:01", null, now)
        assertEquals("Thane Station West", arrival.locationHint)
        assertEquals("Thane Station West", arrival.destinationName)
    }
}
