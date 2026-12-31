package com.mayureshraval.accessnav.ui

import org.junit.Assert.*
import org.junit.Test

class LaunchCanvasModelTest {
    @Test fun legacyDefaultsKeepAutoSizingAndThreeSecondWipe() {
        val item = LaunchCanvasModel.decode("""[{"id":"legacy_button","kind":"BUTTON","text":"Let's Go","x":0.5,"y":0.86,"scale":1.2,"bg":-16711936}]""").single()
        assertEquals(CanvasItemKind.BUTTON, item.kind)
        assertEquals(.86f, item.y, .001f)
        assertEquals(1.2f, item.scale, .001f)
        assertEquals(0f, item.widthDp, 0f)
        assertEquals(-1f, item.radiusDp, 0f)
        assertEquals("wipe", item.fillMode)
        assertEquals("right", item.fillDirection)
        assertEquals(3000, item.fillDurationMs)
        assertNull(item.fillColor)
        assertFalse(item.locked)
    }

    @Test fun allStyleFieldsAndLayerOrderRoundTrip() {
        val button = CanvasItem(id="one", kind=CanvasItemKind.BUTTON, text="Start", widthDp=288f,
            heightDp=64f, radiusDp=30f, borderWidth=3f, borderColor=123, opacity=.7f,
            paddingDp=5f, paddingHorizontalDp=6f, paddingVerticalDp=8f, visible=false, uppercase=true, textAlign="left", underline=true, textTextureUri="content://texture", textSp=25f, rotation=-12f, locked=true, gradient=true,
            gradientColor=567, gradientDirection="up", fillMode="fade", fillDirection="down",
            fillColor=0, fillColorEnd=345, fillDurationMs=1800, letterSpacing=.08f,
            customFontPath="/tmp/font.ttf", shadowColor=678, shadowX=3f, shadowY=2f)
        val image = CanvasItem(id="two", kind=CanvasItemKind.IMAGE, imageUri="content://image", imageFit="crop")
        assertEquals(listOf(image, button), LaunchCanvasModel.decode(LaunchCanvasModel.encode(listOf(image, button))))
    }

    @Test fun durationCannotExtendLaunchAndUnsafeValuesAreBounded() {
        val item = LaunchCanvasModel.decode("""[{"kind":"BUTTON","fillDurationMs":90000,"opacity":40,"rotation":500,"widthDp":9000}]""").single()
        assertEquals(3000, item.fillDurationMs)
        assertEquals(1f, item.opacity, 0f)
        assertEquals(180f, item.rotation, 0f)
        assertEquals(600f, item.widthDp, 0f)
    }

    @Test fun newlyAddedLaunchControlsAreSearchable() {
        for (label in listOf("Fill style", "Preview fill", "Cancel edit", "Width", "Height", "Gradient", "Shadow settings", "Image fit", "Lock / unlock")) {
            assertTrue(SettingsIndex.search("launch canvas $label").any { it.title == "Launch Canvas: $label" })
        }
    }
}
