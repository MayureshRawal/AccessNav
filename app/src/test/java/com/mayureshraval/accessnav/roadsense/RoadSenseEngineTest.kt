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

class ImpactFilterTest {
    @Test fun filtersVibrationDuplicatesAndInvalidFixes() {
        val filter = ImpactFilter()
        var ms = 0L
        fun sample(a: Double, speed: Double = 30.0, age: Long = 500, accuracy: Float = 8f): Double? {
            ms += 20
            return filter.sample(ms, a, speed, age, accuracy)
        }
        repeat(120) { assertNull(sample(if (it % 2 == 0) 1.0 else 2.0)) }
        assertNull(sample(10.0))
        assertNull(sample(0.5))
        assertNull(sample(13.0))
        assertEquals(13.0, sample(9.0)!!, 0.01)
        repeat(5) { assertNull(sample(14.0)) }
        repeat(100) { assertNull(sample(0.2)) }
        repeat(2) { assertNull(sample(12.0, speed = 0.0)) }
        assertNull(sample(12.0, age = 9000))
        assertNull(sample(12.0, accuracy = 50f))
        assertTrue(sample(13.0) != null)
    }

    @Test fun activeRideRetainsJerkHistoryAndReadsOldFormat() {
        val jerk = Jerk(200, 19.1, 72.5, 13.0, 30.0)
        val ride = com.mayureshraval.accessnav.trips.TripRecorder.Active(
            100, 300, 0, 1, 1.0, 30, 1.0, 100, 30, jerks = listOf(jerk))
        val saved = ride.encode()
        fun read(s: String) = com.mayureshraval.accessnav.trips.TripRecorder.Active.decode(s)!!.toTrip().jerks
        assertEquals(listOf(jerk), read(saved))
        assertEquals("Severe", read(saved).single().severity)
        assertTrue(read(saved.substringBeforeLast(';')).isEmpty())
    }
}
