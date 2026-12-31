package com.mayureshraval.accessnav.ui

import org.junit.Assert.*
import org.junit.Test

class StudioIdentityTest {
    @Test fun semanticKeysAreIndependentOfSiblingPositionAndRelease() {
        val original = StudioIdentity.stable("bottom-nav", "tab-MAPS-icon")
        // Reorder Maps from slot 2 to slot 4: position is deliberately not an input.
        val afterReorder = StudioIdentity.stable("bottom-nav", "tab-MAPS-icon")
        assertEquals(original, afterReorder)
        assertNotEquals(original, StudioIdentity.stable("bottom-nav", "tab-BIKE-icon"))
        assertNotEquals(StudioIdentity.stable("settings:maps", "page-header"), StudioIdentity.stable("settings:calls", "page-header"))
    }

    @Test fun anonymousKeysInvalidateOnChangedStructureScopeAndRelease() {
        val key = StudioIdentity.guarded("v1/1", "settings", "root.2", "Card|Navigation")
        assertNotEquals(key, StudioIdentity.guarded("v2/2", "settings", "root.2", "Card|Navigation"))
        assertNotEquals(key, StudioIdentity.guarded("v1/1", "settings", "root.2", "Card|Calls"))
        assertNotEquals(key, StudioIdentity.guarded("v1/1", "other", "root.2", "Card|Navigation"))
        assertNotEquals(key, StudioIdentity.guarded("v1/1", "settings", "root.3", "Card|Navigation"))
        assertNotEquals(key, "0.2")
        assertFalse(StudioIdentity.staleGuarded(key, "v1/1"))
        assertTrue(StudioIdentity.staleGuarded(key, "v2/2"))
        assertFalse(StudioIdentity.staleGuarded(StudioIdentity.stable("ride", "hero"), "v2/2"))
    }

    @Test fun oldPositionalKeysAreRecognizedButNeverGenerated() {
        for (key in listOf("0", "0.2.3", "bar", "bar.4.0")) assertTrue(StudioIdentity.legacyPositional(key))
        assertFalse(StudioIdentity.legacyPositional(StudioIdentity.stable("ride", "header-emergency")))
        assertFalse(StudioIdentity.legacyPositional(StudioIdentity.guarded("v", "ride", "0.1", "signature")))
    }

    @Test fun importedHomeHideFlagsKeepCriticalSections() {
        assertEquals(setOf("scooter", "music"), StudioIdentity.safeHomeHidden(
            setOf("scooter", "music", "panel", "chips", "connect", "bonded", "low_range", "ride")))
        assertTrue(StudioIdentity.ridingSurface("RIDE"))
        assertTrue(StudioIdentity.ridingSurface("MAPS"))
        assertFalse(StudioIdentity.ridingSurface("SETTINGS"))
    }

    @Test fun importedGlobalControlsCannotHaveExtremeLayoutValues() {
        val safe = DesignStudio.sanitizedTokens(DesignStudio.Tokens(
            cardPad = 5000, cardGap = -500, btnPadH = 999, tabIconSize = 0, tabPadV = -8,
            homeHidden = setOf("panel", "music"), tabOrder = listOf("MAPS", "MAPS", "unknown")))
        assertEquals(28, safe.cardPad)
        assertEquals(0, safe.cardGap)
        assertEquals(32, safe.btnPadH)
        assertEquals(16, safe.tabIconSize)
        assertEquals(4, safe.tabPadV)
        assertEquals(setOf("music"), safe.homeHidden)
        assertEquals("MAPS", safe.tabOrder.first())
        assertEquals(DesignStudio.DEFAULT_TAB_ORDER.toSet(), safe.tabOrder.toSet())
        assertEquals(safe.tabOrder.size, safe.tabOrder.distinct().size)
    }

    @Test fun essentialTabLabelContrastFallsBackInsteadOfDisappearing() {
        val white = 0xffffffff.toInt(); val black = 0xff000000.toInt()
        assertEquals(black, StudioIdentity.readableForeground(white, white, white))
        assertEquals(white, StudioIdentity.readableForeground(black, black, black))
        assertEquals(white, StudioIdentity.readableForeground(0x00ffffff, black, white))
        assertEquals(black, StudioIdentity.readableForeground(black, white, white))
    }
}
