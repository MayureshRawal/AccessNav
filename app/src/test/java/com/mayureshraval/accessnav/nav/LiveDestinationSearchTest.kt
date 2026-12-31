package com.mayureshraval.accessnav.nav

import org.junit.Assert.*
import org.junit.Test

class LiveDestinationSearchTest {
    @Test fun autocompletePreservesRankingAndDoesNotCallOtherProviders() {
        var fallbackCalls = 0
        val predictions = listOf("DMart Thane", "DMart Kavesar", "DMart Mumbai")
        val result = LiveDestinationSearch.firstAvailable({ true }, { predictions }, {
            fallbackCalls++
            listOf("unrelated")
        })
        assertEquals(predictions, result)
        assertEquals(0, fallbackCalls)
    }

    @Test fun fallsBackOnDeniedEmptyOrFailedGoogleResponse() {
        val calls = mutableListOf<String>()
        val result = LiveDestinationSearch.firstAvailable({ true },
            { calls += "REST"; emptyList<String>() },
            { calls += "JS"; throw IllegalStateException("unavailable") },
            { calls += "Geocoder"; listOf("Thane") },
            { calls += "Overpass"; listOf("unused") })
        assertEquals(listOf("Thane"), result)
        assertEquals(listOf("REST", "JS", "Geocoder"), calls)
    }

    @Test fun lateOldResponseCannotReplaceNewQueryOrStartFallback() {
        var current = true
        var fallbackCalls = 0
        val results = LiveDestinationSearch.firstAvailable({ current },
            { current = false; listOf("old result") },
            { fallbackCalls++; listOf("other") })
        assertTrue(results.isEmpty())
        assertEquals(0, fallbackCalls)
    }

    @Test fun rejectsResponsesAfterClearNavigationAndEvenSameTextNewRequest() {
        assertTrue(LiveDestinationSearch.accepts(5, 5, "Thane", " Thane ", true, true))
        assertFalse(LiveDestinationSearch.accepts(4, 5, "Thane", "Thane", true, true))
        assertFalse(LiveDestinationSearch.accepts(5, 5, "Thane", "", true, true))
        assertFalse(LiveDestinationSearch.accepts(5, 5, "Thane", "Thane", false, true))
        assertFalse(LiveDestinationSearch.accepts(5, 5, "Thane", "Thane", true, false))
    }
}
