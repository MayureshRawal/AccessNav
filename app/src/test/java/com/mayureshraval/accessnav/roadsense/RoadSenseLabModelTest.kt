package com.mayureshraval.accessnav.roadsense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadSenseLabModelTest {

    private fun sample(
        atMs: Long,
        ay: Double,
        speedKmh: Double = 25.0,
        stage: LabStage = LabStage.SMOOTH_ROAD,
    ) = LabSample(
        atMs = atMs,
        ax = 0.0, ay = ay, az = 0.0,
        gx = 0.0, gy = 0.0, gz = 0.0,
        jerk = 0.0,
        speedKmh = speedKmh,
        lat = null, lng = null,
        stage = stage,
    )

    @Test fun rollingBufferPrunesBeyond12SecondsAndSnapshotsAroundImpact() {
        val buf = RollingSensorBuffer(windowMs = 12_000L, preImpactMs = 5_000L, postImpactMs = 7_000L)
        for (t in 0L..16_000L step 1_000L) {
            buf.add(sample(t, ay = if (t == 10_000L) 6.5 else 0.8))
        }
        assertTrue(buf.spanMs() <= 12_000L)
        val snap = buf.snapshotAround(10_000L)
        assertTrue(snap.isNotEmpty())
        assertTrue(snap.all { it.atMs in 5_000L..17_000L })
        assertTrue(snap.any { it.atMs == 10_000L && it.ay == 6.5 })
    }

    @Test fun speedBucketsMapRangesCorrectly() {
        assertEquals(SpeedBucket.STOPPED, SpeedBucket.of(0.0))
        assertEquals(SpeedBucket.SLOW, SpeedBucket.of(14.0))
        assertEquals(SpeedBucket.CITY, SpeedBucket.of(28.0))
        assertEquals(SpeedBucket.FAST, SpeedBucket.of(48.0))
    }

    @Test fun calibrationAnalyzerUsesVerifiedLabelsOnly() {
        val samples = listOf(
            sample(1_000L, ay = 0.4, speedKmh = 0.0, stage = LabStage.ENGINE_IDLE),
            sample(2_000L, ay = 0.8, speedKmh = 25.0, stage = LabStage.SMOOTH_ROAD),
            sample(3_000L, ay = 2.4, speedKmh = 22.0, stage = LabStage.ROUGH_ROAD),
        )
        val events = listOf(
            LabEvent("e1", LabStage.SPEED_BREAKER, 0, 100, 200, peakAccel = 5.0, peakJerk = 10.0, speedKmh = 18.0, lat = null, lng = null, predicted = "speed_breaker", verifiedLabel = "medium", deferred = false),
            LabEvent("e2", LabStage.SPEED_BREAKER, 0, 100, 200, peakAccel = 1.5, peakJerk = 3.0, speedKmh = 18.0, lat = null, lng = null, predicted = "speed_breaker", verifiedLabel = "false_alert", deferred = false),
            LabEvent("e3", LabStage.POTHOLE, 0, 100, 200, peakAccel = 6.0, peakJerk = 12.0, speedKmh = 22.0, lat = null, lng = null, predicted = "pothole", verifiedLabel = "large", deferred = false),
        )
        val profile = CalibrationAnalyzer.computeProfile(samples, events, nowMs = 999L)
        assertEquals(0.4, profile.engineIdleRms, 0.01)
        assertEquals(0.8, profile.smoothBaselineByBucket[SpeedBucket.CITY.label] ?: 0.0, 0.01)
        assertEquals(2, profile.verifiedEventCount) // false_alert excluded
        assertTrue(profile.breakerThreshold >= 3.5)
        assertTrue(profile.potholeThreshold >= 4.0)
    }

    @Test fun lowPassFilterAttenuatesBuzzAndDynamicThresholdUsesBaseline() {
        val lpf = LowPassFilter3D(cutoffHz = 7.0)
        var maxBuzzOut = 0.0
        for (i in 0..30) {
            val z = if (i % 2 == 0) 30.0 else -30.0 // 25 Hz handlebar buzz at 50 Hz sampling
            val (_, _, fz) = lpf.filter(i * 20L, 0.0, 0.0, z)
            if (i > 5) maxBuzzOut = maxOf(maxBuzzOut, kotlin.math.abs(fz))
        }
        assertTrue("Expected buzz < 18 m/s², got $maxBuzzOut", maxBuzzOut < 18.0)

        val profile = CalibrationProfile(
            smoothBaselineByBucket = mapOf(SpeedBucket.CITY.label to 4.0),
            breakerThreshold = 4.2,
            potholeThreshold = 4.8,
        )
        val dyn = CalibrationAnalyzer.dynamicImpactThreshold(LabStage.SPEED_BREAKER, profile, speedKmh = 25.0)
        assertTrue("Expected dynamic threshold >= 8.8, got $dyn", dyn >= 8.8)
    }
}
