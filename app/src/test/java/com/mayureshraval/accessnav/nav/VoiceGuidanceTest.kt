package com.mayureshraval.accessnav.nav

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceGuidanceTest {

    @Test fun formatsSpokenDistancesInEnglishMetric() {
        assertEquals("50 meters", VoiceGuidance.formatSpokenDistance(48.0))
        assertEquals("250 meters", VoiceGuidance.formatSpokenDistance(253.0))
        assertEquals("1.4 kilometers", VoiceGuidance.formatSpokenDistance(1420.0))
        assertEquals("12 kilometers", VoiceGuidance.formatSpokenDistance(12400.0))
    }

    @Test fun computesAnnouncementBands() {
        assertEquals(0, VoiceGuidance.distanceBand(500.0))
        assertEquals(1, VoiceGuidance.distanceBand(240.0))
        assertEquals(2, VoiceGuidance.distanceBand(70.0))
    }

    @Test fun cleansStreetAbbreviationsForSpeech() {
        assertEquals(
            "Turn right onto Ghodbunder Road",
            VoiceGuidance.cleanInstruction("Turn  right onto Ghodbunder Rd"),
        )
    }
}
