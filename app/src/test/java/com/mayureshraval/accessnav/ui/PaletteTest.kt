package com.mayureshraval.accessnav.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteTest {

    @Test
    fun allThemeModesApplyDistinctContrastAndFlags() {
        val seenBg = HashSet<Int>()
        for (mode in Palette.Mode.entries) {
            Palette.apply(null, mode, Accents.DEFAULT)
            assertEquals(mode, Palette.currentMode)
            assertNotEquals(0, Palette.BG)
            assertNotEquals(0, Palette.TEXT)
            assertNotEquals(Palette.BG, Palette.TEXT)
            assertNotEquals(Palette.SURFACE, 0)
            seenBg += Palette.BG

            if (mode == Palette.Mode.LIGHT || mode == Palette.Mode.PAPER) {
                assertTrue(Palette.isLight)
                assertTrue(Accents.luminance(Palette.BG) > Accents.luminance(Palette.TEXT))
            } else {
                assertFalse(Palette.isLight)
                assertTrue(Accents.luminance(Palette.TEXT) > Accents.luminance(Palette.BG))
            }
        }
        assertEquals(Palette.Mode.entries.size, seenBg.size)
        assertTrue(Accents.presets.any { it.key == "cobalt" })
        assertTrue(Accents.presets.any { it.key == "titanium" })

        Palette.apply(null, Palette.Mode.NEUMORPHIC, Accents.DEFAULT)
        assertEquals(Palette.SurfaceStyle.NEUMORPHISM, Palette.surfaceStyle)
        Palette.apply(null, Palette.Mode.GLASSMORPHIC, Accents.DEFAULT)
        assertEquals(Palette.SurfaceStyle.GLASSMORPHISM, Palette.surfaceStyle)
        Palette.apply(null, Palette.Mode.SKEUOMORPHIC, Accents.DEFAULT)
        assertEquals(Palette.SurfaceStyle.SKEUOMORPHISM, Palette.surfaceStyle)
        Palette.apply(null, Palette.Mode.POLYMORPHIC, Accents.DEFAULT)
        assertEquals(Palette.SurfaceStyle.POLYMORPHISM, Palette.surfaceStyle)
        Palette.apply(null, Palette.Mode.DARK, Accents.DEFAULT)
        assertEquals(Palette.SurfaceStyle.FLAT, Palette.surfaceStyle)
    }
}
