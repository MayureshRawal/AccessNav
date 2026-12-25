package com.mayureshraval.accessnav.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsIndexTest {

    private fun titles(q: String) = SettingsIndex.search(q).map { it.title }

    @Test fun findsByTitle() {
        assertEquals("Speed Alert", titles("speed")[0])
        assertTrue("Reject Unknown Callers" in titles("reject"))
    }

    @Test fun findsByMeaning() {
        assertTrue("Ask Destination On Google Maps Nav" in titles("route import"))
        assertTrue("Papers" in titles("insurance"))
        assertTrue("Battery" !in titles("battery") && "Setup Checklist" in titles("battery"))
        assertTrue("Theme" in titles("dark mode"))
    }

    @Test fun titleMatchesComeFirst() {
        val results = titles("battery")
        assertTrue("Setup Checklist" in results)
        val routeResults = titles("route")
        assertEquals("Record Route", routeResults.first())
    }

    @Test fun removedSettingsAreNotIndexed() {
        for (query in listOf("overheat", "temperature", "otp", "road sense recorder")) {
            assertTrue(titles(query).isEmpty())
        }
    }

    @Test fun everyWordMustMatch() {
        assertTrue(titles("fuel reserve") == listOf("Reserve"))
        assertTrue(titles("zzz").isEmpty())
        assertTrue(titles("  ").isEmpty())
    }
}
