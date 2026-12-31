package com.mayureshraval.accessnav.ui

import org.junit.Assert.*
import org.junit.Test

class LaunchCanvasInlineInspectorTest {
    @Test fun dockAlwaysReservesLivePreviewAndClampsSmallWindows() {
        for (available in listOf(0, 40, 120, 360, 800, 1400)) {
            for (fraction in listOf(-1f, .20f, .51f, .68f, 5f)) {
                val dock = LaunchDockSizing.bodyHeight(available, fraction, 120)
                assertTrue(dock in 0..available)
                assertTrue(available - dock >= minOf(120, available / 2))
            }
        }
        assertTrue(LaunchDockSizing.bodyHeight(800, .68f, 120) > LaunchDockSizing.bodyHeight(800, .20f, 120))
    }

    @Test fun dockUsesOnlyTheSpaceInsideSystemBarsAndKeyboard() {
        val height = 800
        val toolbar = 56
        val grip = 42
        val footer = 56
        for ((top, bottom) in listOf(0 to 0, 24 to 24, 48 to 32, 24 to 320, 48 to 680)) {
            val other = toolbar + grip + footer + top + bottom
            val available = LaunchDockSizing.availableHeight(height, top, bottom, toolbar, grip, footer)
            assertEquals((height - other).coerceAtLeast(0), available)
            for (fraction in listOf(.20f, .51f, .68f)) {
                val dock = LaunchDockSizing.bodyHeight(available, fraction, 120)
                assertTrue(dock <= available)
                assertTrue(available - dock >= minOf(120, available / 2))
                if (other <= height) assertTrue(other + dock <= height)
            }
        }
    }

    @Test fun newSurfacePropertiesRoundTripWithoutChangingLayerPosition() {
        val item = CanvasItem(id="a", kind=CanvasItemKind.BUTTON, x=.23f, y=.86f,
            radiusDp=20f, borderRadiusDp=0f, surfaceOpacity=.4f, surfaceTextureUri="content://surface",
            surfaceShadowDepth=8f, groupName="A", textEffect="glow")
        assertEquals(item, LaunchCanvasModel.decode(LaunchCanvasModel.encode(listOf(item))).single())
        val old = LaunchCanvasModel.decode("""[{"id":"old","kind":"BUTTON","radiusDp":40,"x":0.5,"y":0.86}]""").single()
        assertEquals(-1f, old.borderRadiusDp, 0f)
        assertEquals(-1f, old.surfaceOpacity, 0f)
        assertEquals(.86f, old.y, .001f)
        assertEquals("wipe", old.fillMode)
        assertEquals(3000, old.fillDurationMs)
    }

    @Test fun dockControlsAreSearchableAtIndividualGranularity() {
        for (label in listOf("Border radius", "Match Corner", "Square corners", "Background Opacity", "Background Texture",
            "Position X", "Position Y", "Layer Group", "Z-Index / Layer order", "Resize editor dock", "Text Effect", "Redo")) {
            assertTrue(label, SettingsIndex.search("launch canvas $label").any { it.title == "Launch Canvas: $label" })
        }
    }
}
