package com.mayureshraval.accessnav.ui

import org.junit.Assert.*
import org.junit.Test

class BottomNavColorsTest {
    private val cyan = 0xff36d9ed.toInt()
    private val dark = 0xff10151f.toInt()
    private val white = 0xfff6f6f6.toInt()
    private val black = 0xff090909.toInt()
    private fun resolve(selected: Boolean = true, fill: Boolean = false, dock: Int = dark,
                        bar: Int = 0, active: Int = 0, chosen: Int = 0, accent: Int = cyan) =
        BottomNavColors.resolve(selected, fill, dock, bar, active, chosen, 0, accent, accent,
            0xff9099a8.toInt(), if (dock == white) black else white)

    @Test fun plainDarkBarRetainsCyanEvenWhenUnusedActiveFillIsBright() {
        val c = resolve(active = 0xffeeeeee.toInt())
        assertEquals(dark, c.selectedSurface)
        assertEquals(cyan, c.foreground)
    }

    @Test fun translucentPillIsCompositedRatherThanTreatedAsOpaque() {
        val c = resolve(fill = true, active = 0x2236d9ed)
        assertEquals(BottomNavColors.composite(0x2236d9ed, dark), c.selectedSurface)
        assertEquals(cyan, c.foreground)
    }

    @Test fun selectedDarkPillOnLightBarKeepsLegibleAccent() {
        val c = resolve(fill = true, dock = white, active = dark)
        assertEquals(cyan, c.foreground)
        assertEquals(dark, c.selectedSurface)
    }

    @Test fun lightThemeUsesReadableCustomActiveColor() {
        val purple = 0xff591898.toInt()
        assertEquals(purple, resolve(dock = white, chosen = purple).foreground)
        val low = resolve(dock = white, chosen = white)
        assertNotEquals(white, low.foreground)
        assertEquals(low.foreground, StudioIdentity.readableForeground(low.foreground, white, black))
    }

    @Test fun customBarAndActiveColorRespectActualUnderlyingSurface() {
        val c = resolve(bar = 0xff262c36.toInt(), chosen = white)
        assertEquals(white, c.foreground)
        assertEquals(0xff262c36.toInt(), c.bar)
        assertEquals(cyan, resolve(chosen = black).foreground)
    }

    @Test fun inactiveColorUsesBarInsteadOfSelectedPill() {
        val inactive = resolve(selected = false, fill = true, active = white)
        assertEquals(0xff9099a8.toInt(), inactive.foreground)
    }
}
