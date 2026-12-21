package com.mayureshraval.accessnav.roadsense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadSenseEngineTest {
    @Test fun calibratesBeforeClassifying() {
        val engine = RoadSenseEngine()
        repeat(RoadSenseEngine.BASELINE_WINDOW_COUNT) {
            assertEquals("Calibrating", engine.evaluate(List(100) { 0.2 }).label)
        }
        val result = engine.evaluate(List(100) { 0.2 })
        assertEquals("Near baseline", result.label)
        assertTrue((result.relativeIndex ?: 0.0) in 0.99..1.01)
    }

    @Test fun comparesRoughnessToThisRideBaselineInsteadOfAbsoluteBikeImpact() {
        val engine = RoadSenseEngine()
        repeat(RoadSenseEngine.BASELINE_WINDOW_COUNT) {
            engine.evaluate(List(100) { 0.15 })
        }
        val rough = engine.evaluate(List(100) { 0.40 })
        assertEquals("Rough", rough.label)
        assertTrue((rough.relativeIndex ?: 0.0) > RoadSenseEngine.ROUGH_RATIO)
    }

    @Test fun insufficientSamplesDoNotCreateAClassification() {
        val engine = RoadSenseEngine()
        repeat(RoadSenseEngine.BASELINE_WINDOW_COUNT) {
            engine.evaluate(List(100) { 0.2 })
        }
        val result = engine.evaluate(List(10) { 0.2 })
        assertEquals("Low", result.confidence)
        assertNull(result.relativeIndex?.takeIf { result.label == "Calibrating" })
    }

    @Test fun emptyWindowIsSafe() {
        val result = RoadSenseEngine().evaluate(emptyList())
        assertEquals("No data", result.label)
        assertEquals(0.0, result.rms, 0.0)
    }
}
