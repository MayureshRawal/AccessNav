package com.mayureshraval.accessnav.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsIndexTest {
    private fun titles(q: String) = SettingsIndex.search(q).map { it.title }

    @Test fun findsByTitleAndMeaning() {
        assertEquals("Speed Alert", titles("speed")[0])
        assertTrue("Reject Unknown Callers" in titles("reject"))
        assertTrue("Ask Destination On Google Maps Nav" in titles("route import"))
        assertTrue("Papers" in titles("insurance"))
        assertTrue("Setup Checklist" in titles("battery"))
        assertTrue("Battery Unrestricted" in titles("battery"))
        assertTrue("Theme" in titles("dark mode"))
        assertTrue("Record Route" in titles("route"))
    }

    @Test fun exactSettingRanksFirst() {
        for (title in listOf("3D Tilt", "Wi-Fi Only", "Button Shadow X", "Icon Size",
            "Active Icon/Text", "Letter Spacing", "Edit Launch Subtitle", "Font Opacity",
            "Layer Group", "Reset Tokens", "Greeting Duration", "Theme Profiles & Recovery")) {
            val found = titles(title)
            assertTrue("$title missing: $found", found.any { it == title || it.endsWith(": $title") })
            if (title != "Layer Group") assertEquals(title, found[0])
        }
    }

    @Test fun coversNestedDestinationsAndEveryEntryHasAnAnchor() {
        val entries = SettingsIndex.entries
        assertTrue(entries.size >= 280)
        assertTrue(entries.all { it.anchor.isNotBlank() && it.path.isNotBlank() })
        val pages = entries.mapNotNull { (it.target as? SettingsIndex.Target.Page)?.key }.toSet()
        assertTrue(pages.containsAll(listOf(SettingsKeys.RIDER, SettingsKeys.DASH, SettingsKeys.MAPS, SettingsKeys.CALLS,
            SettingsKeys.MESSAGES, SettingsKeys.APPEARANCE, SettingsKeys.LAUNCH, SettingsKeys.UPDATES,
            SettingsKeys.BACKUP, SettingsKeys.TROUBLESHOOTING, SettingsKeys.CHECKLIST)))
        val studios = entries.mapNotNull { (it.target as? SettingsIndex.Target.Studio)?.section }.toSet()
        assertEquals(setOf("tokens", "screen", "home", "bar", "profiles"), studios)
        assertTrue(entries.any { it.target == SettingsIndex.Target.Offline })
        assertTrue(entries.any { it.target == SettingsIndex.Target.About })
        assertTrue(entries.any { it.target == SettingsIndex.Target.LaunchCanvas })
        assertTrue(entries.any { it.target == SettingsIndex.Target.Trips })
    }

    @Test fun queryDoesNotReturnConfiguredValuesOrMissingFeatures() {
        for (query in listOf("overheat", "temperature", "otp", "road sense recorder", "zzz", "  ",
            "AIzaSyExampleSecretValue123", "my_private_profile_name_123")) {
            assertTrue("$query returned ${titles(query)}", titles(query).isEmpty())
        }
    }

    @Test fun multiwordQueriesAndUntruncatedResults() {
        assertTrue("Reserve" in titles("fuel reserve"))
        assertTrue("Active Icon/Text" in titles("selected tab color"))
        assertTrue("Automatically Switch to Offline Maps" in titles("auto offline"))
        assertTrue("Element Inspector: Font Texture Image" in titles("font texture"))
        assertTrue("Save Current Look" in titles("theme profile save"))
        assertTrue(titles("appearance").size > 24)
    }
}
