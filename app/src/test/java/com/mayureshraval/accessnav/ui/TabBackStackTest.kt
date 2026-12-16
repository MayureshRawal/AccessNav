package com.mayureshraval.accessnav.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabBackStackTest {

    @Test
    fun unwindsTabsAndBikeSectionsInReverseOrderAndDeduplicatesLoops() {
        val stack = TabBackStack<String>()
        stack.pushIfChanged("RIDE", 0, "TRIPS", 0)
        stack.pushIfChanged("TRIPS", 0, "BIKE", 0)
        stack.pushIfChanged("BIKE", 0, "BIKE", 1) // Thermals inside Bike tab
        stack.pushIfChanged("BIKE", 1, "MAPS", 0)
        // Re-visiting TRIPS deduplicates older TRIPS entry before placing it on top
        stack.pushIfChanged("MAPS", 0, "TRIPS", 0)

        assertEquals("MAPS" to 0, stack.popOrNull())
        assertEquals("BIKE" to 1, stack.popOrNull())
        assertEquals("BIKE" to 0, stack.popOrNull())
        assertEquals("TRIPS" to 0, stack.popOrNull())
        assertEquals("RIDE" to 0, stack.popOrNull())
        assertTrue(stack.isEmpty)
        assertNull(stack.popOrNull())
    }
}
