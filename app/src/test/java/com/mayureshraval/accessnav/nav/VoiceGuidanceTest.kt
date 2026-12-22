package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.protocol.ClusterIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceGuidanceTest {

    @Test fun formatsSpokenDistancesInEnglishMetric() {
        assertEquals("50 meters", VoiceGuidance.formatSpokenDistance(48.0))
        assertEquals("250 meters", VoiceGuidance.formatSpokenDistance(253.0))
        assertEquals("1.4 kilometers", VoiceGuidance.formatSpokenDistance(1420.0))
        assertEquals("12 kilometers", VoiceGuidance.formatSpokenDistance(12400.0))
    }

    @Test fun computesAnnouncementBands() {
        assertEquals(0, VoiceGuidance.distanceBand(501.0))
        assertEquals(1, VoiceGuidance.distanceBand(500.0))
        assertEquals(2, VoiceGuidance.distanceBand(400.0))
        assertEquals(3, VoiceGuidance.distanceBand(300.0))
        assertEquals(4, VoiceGuidance.distanceBand(200.0))
        assertEquals(5, VoiceGuidance.distanceBand(100.0))
        assertEquals(5, VoiceGuidance.distanceBand(26.0))
        assertEquals(6, VoiceGuidance.distanceBand(25.0))
    }

    @Test fun cleansStreetAbbreviationsForSpeech() {
        assertEquals(
            "Turn right onto Ghodbunder Road",
            VoiceGuidance.cleanInstruction("Turn  right onto Ghodbunder Rd"),
        )
    }

    private fun guidance(
        step: Int = 0,
        meters: Double = 450.0,
        inst: String = "Turn left toward Waghbil Rd",
        offRoute: Boolean = false,
        arrived: Boolean = false,
    ) = RouteNavigator.GuidanceState(
        stepIndex = step,
        icon = if (arrived) ClusterIcon.DESTINATION else ClusterIcon.TURN_LEFT,
        metersToTurn = meters,
        instruction = inst,
        nextInstruction = null,
        nextIcon = null,
        remainingMeters = meters,
        remainingSeconds = 60,
        offRoute = offRoute,
        arrived = arrived,
    )

    @Test fun muteModeNeverSpeaks() {
        val p = VoiceGuidance.VoicePlanner(VoiceGuidance.MODE_MUTE)
        assertNull(p.onNavigationStarted("Thane Station", guidance(meters = 450.0)))
        assertNull(p.onGuidanceUpdate(guidance(meters = 100.0), "Thane Station", 1_000L))
        assertNull(p.onGuidanceUpdate(guidance(meters = 60.0), "Thane Station", 2_000L))
        assertNull(p.onGuidanceUpdate(guidance(offRoute = true), "Thane Station", 3_000L))
        assertNull(p.onGuidanceUpdate(guidance(arrived = true), "Thane Station", 4_000L))
    }

    @Test fun alertsOnlySpeaksFinalTurnRerouteAndArrival() {
        val p = VoiceGuidance.VoicePlanner(VoiceGuidance.MODE_ALERTS_ONLY)
        assertNull(p.onNavigationStarted("Thane Station", guidance(meters = 450.0)))
        // Approach band (> 25m) stays silent in Alerts Only
        assertNull(p.onGuidanceUpdate(guidance(meters = 240.0), "Thane Station", 1_000L))
        // Final band (<= 25m) speaks
        assertEquals("Turn left toward Waghbil Road", p.onGuidanceUpdate(guidance(meters = 20.0), "Thane Station", 2_000L))
        // No duplicate within same band
        assertNull(p.onGuidanceUpdate(guidance(meters = 18.0), "Thane Station", 3_000L))
        // Rerouting alert with 18s cooldown
        assertEquals("Rerouting", p.onGuidanceUpdate(guidance(offRoute = true), "Thane Station", 10_000L))
        assertNull(p.onGuidanceUpdate(guidance(offRoute = true), "Thane Station", 20_000L))
        assertEquals("Rerouting", p.onGuidanceUpdate(guidance(offRoute = true), "Thane Station", 30_000L))
        // Arrival spoken once
        assertEquals("You have arrived at Thane Station.", p.onGuidanceUpdate(guidance(arrived = true), "Thane Station", 35_000L))
        assertNull(p.onGuidanceUpdate(guidance(arrived = true), "Thane Station", 36_000L))
    }

    @Test fun allTurnsSpeaksStartApproachAndFinalTurn() {
        val p = VoiceGuidance.VoicePlanner(VoiceGuidance.MODE_ALL_TURNS)
        assertEquals(
            "Starting two wheeler navigation to Thane Station. In 450 meters, Turn left toward Waghbil Road",
            p.onNavigationStarted("Thane Station", guidance(meters = 450.0)),
        )
        assertEquals(
            "In 100 meters, Turn left toward Waghbil Road",
            p.onGuidanceUpdate(guidance(meters = 100.0), "Thane Station", 1_000L),
        )
        assertEquals(
            "Turn left toward Waghbil Road",
            p.onGuidanceUpdate(guidance(meters = 20.0), "Thane Station", 2_000L),
        )
    }

    @Test fun conciseModeSpeaksOneShortApproachPromptAndSuppressesRepeat() {
        val p = VoiceGuidance.VoicePlanner(VoiceGuidance.MODE_CONCISE)
        assertNull(p.onNavigationStarted("Thane Station", guidance(meters = 450.0)))
        assertEquals("In 100 meters, Turn left", p.onGuidanceUpdate(guidance(meters = 95.0), "Thane Station", 1_000L))
        assertNull(p.onGuidanceUpdate(guidance(meters = 20.0), "Thane Station", 2_000L))
        assertEquals("Route changed.", p.onGuidanceUpdate(guidance(offRoute = true), "Thane Station", 3_000L))
        assertEquals("Arrived.", p.onGuidanceUpdate(guidance(arrived = true), "Thane Station", 4_000L))
    }

    @Test fun announcesRealManeuverAtEachMilestoneWithoutRepeatingAfterGpsJitter() {
        val p = VoiceGuidance.VoicePlanner(VoiceGuidance.MODE_ALL_TURNS)
        fun update(m: Int) = p.onGuidanceUpdate(
            guidance(meters = m.toDouble(), inst = "Continue straight").copy(
                voiceInstruction = "Keep right onto Kapurbawdi Flyover",
            ), "Thane", 1000L + m)
        assertNull(update(505))
        for (m in listOf(500, 400, 300, 200, 100)) {
            assertEquals("In $m meters, Keep right onto Kapurbawdi Flyover", update(m))
            assertNull(update(m + 5))
            assertNull(update(m - 4))
        }
        assertEquals("Keep right onto Kapurbawdi Flyover", update(21))
    }

    @Test fun speechRemovesProviderClutterAndKeepsManeuver() {
        assertEquals("Turn left", VoiceGuidance.conciseInstruction(
            "Turn left at Rai tours & travels Restricted usage road Pass by Hungers Heaven (on the right)",
        ))
    }

    @Test fun conciseDropsRoadNamesAndSpeaksRoundaboutExitShort() {
        assertEquals("Take the first exit", VoiceGuidance.conciseInstruction(
            "At Hiranandani Cir, take the 1st exit onto Arcadia Cir Rd/Central Ave/Hiranandani Estate Rd",
        ))
        assertEquals("Take the second exit", VoiceGuidance.conciseInstruction("At the roundabout, take the 2nd exit onto Forest Ave"))
        assertEquals("Take the third exit", VoiceGuidance.conciseInstruction("Take exit 3 at roundabout"))
        assertEquals("Enter the roundabout", VoiceGuidance.conciseInstruction("Enter roundabout onto Ring Rd"))
        assertEquals("Turn right", VoiceGuidance.conciseInstruction("Turn right onto Ghodbunder Road toward Thane"))
        assertEquals("Head north", VoiceGuidance.conciseInstruction("Head north on Service Rd"))
        assertEquals("Destination will be on the left", VoiceGuidance.conciseInstruction("Destination will be on the left"))
    }

    @Test fun roundaboutPromptIncludesFollowingTurnAndGapDistance() {
        val p = VoiceGuidance.VoicePlanner(VoiceGuidance.MODE_ALL_TURNS)
        val roundabout = RouteNavigator.GuidanceState(
            stepIndex = 0,
            icon = ClusterIcon.RAB_CW_270,
            metersToTurn = 480.0,
            instruction = "At roundabout, take the 3rd exit",
            nextInstruction = "Turn right onto Service Road",
            nextIcon = ClusterIcon.TURN_RIGHT,
            nextMetersToTurn = 980.0,
            remainingMeters = 1_200.0,
            remainingSeconds = 150,
            offRoute = false,
            arrived = false,
        )
        val prompt = p.onNavigationStarted("Destination", roundabout)
        assertTrue(prompt!!.contains("At roundabout, take the 3rd exit"))
        assertTrue(prompt.contains("Turn right onto Service Road"))
        assertTrue(prompt.contains("500 meters"))
    }

    @Test fun volumeAndVoiceChoicesAreValid() {
        assertEquals(0.55f, VoiceGuidance.volumeMultiplier(VoiceGuidance.VOLUME_LOW))
        assertEquals(0.8f, VoiceGuidance.volumeMultiplier(VoiceGuidance.VOLUME_MEDIUM))
        assertEquals(1.0f, VoiceGuidance.volumeMultiplier(VoiceGuidance.VOLUME_HIGH))
        assertEquals(java.util.Locale("en", "IN"), VoiceGuidance.localeFor(VoiceGuidance.VOICE_EN_IN))
        assertEquals(java.util.Locale.UK, VoiceGuidance.localeFor(VoiceGuidance.VOICE_EN_GB))
        assertEquals(java.util.Locale.US, VoiceGuidance.localeFor(VoiceGuidance.VOICE_EN_US))
    }

    @Test fun modeLabelFormatsAllModes() {
        assertEquals("Mute", VoiceGuidance.modeLabel(VoiceGuidance.MODE_MUTE))
        assertEquals("Alerts", VoiceGuidance.modeLabel(VoiceGuidance.MODE_ALERTS_ONLY))
        assertEquals("All", VoiceGuidance.modeLabel(VoiceGuidance.MODE_ALL_TURNS))
        assertEquals("Concise", VoiceGuidance.modeLabel(VoiceGuidance.MODE_CONCISE))
    }
}
