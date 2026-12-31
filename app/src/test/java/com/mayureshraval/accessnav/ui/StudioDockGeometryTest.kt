package com.mayureshraval.accessnav.ui

import org.junit.Assert.*
import org.junit.Test

class StudioDockGeometryTest {
    @Test fun dragResizesContinuouslyAndClampsToPreviewBounds() {
        assertEquals(460, StudioDockGeometry.height(400, 800f, 740f, 112, 650))
        assertEquals(650, StudioDockGeometry.height(400, 800f, 100f, 112, 650))
        assertEquals(112, StudioDockGeometry.height(400, 800f, 1300f, 112, 650))
    }

    @Test fun revealBottomSelectionWithoutChangingSavedPosition() {
        val nativeTop = 790
        val shift = StudioDockGeometry.revealShift(nativeTop, 100, 40, 500)
        assertEquals(-390, shift)
        assertEquals(500, nativeTop + shift + 100)
        // Re-evaluating from original coordinates yields the same offset, not another translation.
        assertEquals(shift, StudioDockGeometry.revealShift(nativeTop + shift - shift, 100, 40, 500))
    }

    @Test fun collapsedDockReturnsVisibleTargetToItsNativeLocation() {
        assertEquals(0, StudioDockGeometry.revealShift(300, 90, 40, 700))
        assertEquals(20, StudioDockGeometry.revealShift(20, 90, 40, 500))
    }

    @Test fun oversizedElementShowsItsTopAndKeepsEditorUsable() {
        assertEquals(-160, StudioDockGeometry.revealShift(200, 900, 40, 500))
        assertEquals(0, StudioDockGeometry.revealShift(200, 900, 500, 400))
    }
}
