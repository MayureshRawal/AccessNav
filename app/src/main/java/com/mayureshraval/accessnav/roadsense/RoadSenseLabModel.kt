package com.mayureshraval.accessnav.roadsense

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure domain model for the 5-stage RoadSense Calibration Lab:
 * engine idle, smooth road, rough road, speed breaker, and pothole/negative bump.
 */
enum class LabStage(
    val shortTitle: String,
    val title: String,
    val prompt: String,
    val suggestedSec: Int,
    val isEventBased: Boolean,
    val primaryLabel: String,
    val secondaryLabel: String,
    val detailChoices: List<String>,
) {
    ENGINE_IDLE(
        shortTitle = "Engine",
        title = "Engine Start & Idle",
        prompt = "Is the engine running idle right now?",
        suggestedSec = 40,
        isEventBased = false,
        primaryLabel = "Yes, Engine On",
        secondaryLabel = "No / Engine Off",
        detailChoices = listOf("engine_off", "ignition", "idle_on"),
    ),
    SMOOTH_ROAD(
        shortTitle = "Smooth",
        title = "Smooth Road Baseline",
        prompt = "Are you riding on a smooth road?",
        suggestedSec = 60,
        isEventBased = false,
        primaryLabel = "Yes, Smooth",
        secondaryLabel = "Not Smooth",
        detailChoices = listOf("smooth_0_10", "smooth_10_20", "smooth_20_40", "smooth_40_plus"),
    ),
    ROUGH_ROAD(
        shortTitle = "Rough",
        title = "Bad / Rough Road",
        prompt = "How rough is this road surface?",
        suggestedSec = 45,
        isEventBased = false,
        primaryLabel = "Moderate Rough",
        secondaryLabel = "Very Rough",
        detailChoices = listOf("slightly_rough", "moderately_rough", "extremely_rough"),
    ),
    SPEED_BREAKER(
        shortTitle = "Breaker",
        title = "Speed Breaker",
        prompt = "Was that a speed breaker?",
        suggestedSec = 0,
        isEventBased = true,
        primaryLabel = "Yes, Breaker",
        secondaryLabel = "No / False Alert",
        detailChoices = listOf("small", "medium", "large"),
    ),
    POTHOLE(
        shortTitle = "Pothole",
        title = "Pothole / Negative Bump",
        prompt = "Was that a pothole or dip?",
        suggestedSec = 0,
        isEventBased = true,
        primaryLabel = "Yes, Pothole",
        secondaryLabel = "No / False Alert",
        detailChoices = listOf("small", "medium", "large"),
    ),
}

enum class SpeedBucket(val label: String) {
    STOPPED("0-10"),
    SLOW("10-20"),
    CITY("20-40"),
    FAST("40+");

    companion object {
        fun of(speedKmh: Double): SpeedBucket = when {
            speedKmh < 10.0 -> STOPPED
            speedKmh < 20.0 -> SLOW
            speedKmh < 40.0 -> CITY
            else -> FAST
        }
    }
}

data class LabSample(
    val atMs: Long,
    val ax: Double,
    val ay: Double,
    val az: Double,
    val gx: Double,
    val gy: Double,
    val gz: Double,
    val jerk: Double,
    val speedKmh: Double,
    val lat: Double?,
    val lng: Double?,
    val stage: LabStage,
) {
    val accelMag: Double get() = sqrt(ax * ax + ay * ay + az * az)
    val gyroMag: Double get() = sqrt(gx * gx + gy * gy + gz * gz)
    val bucket: SpeedBucket get() = SpeedBucket.of(speedKmh)
}

data class LabEvent(
    val id: String,
    val stage: LabStage,
    val startedAtMs: Long,
    val peakAtMs: Long,
    val endedAtMs: Long,
    val peakAccel: Double,
    val peakJerk: Double,
    val speedKmh: Double,
    val lat: Double?,
    val lng: Double?,
    val predicted: String,
    val verifiedLabel: String? = null,
    val deferred: Boolean = true,
    val sampleCount: Int = 0,
)

data class LabUserLabel(
    val id: Long = 0L,
    val eventId: String?,
    val stage: LabStage,
    val label: String,
    val verified: Boolean,
    val source: String,
    val atMs: Long,
)

data class CalibrationProfile(
    val engineIdleRms: Double = 0.35,
    val smoothBaselineByBucket: Map<String, Double> = mapOf(
        SpeedBucket.STOPPED.label to 0.45,
        SpeedBucket.SLOW.label to 0.70,
        SpeedBucket.CITY.label to 0.95,
        SpeedBucket.FAST.label to 1.25,
    ),
    val roughThreshold: Double = 1.65,
    val breakerThreshold: Double = 4.2,
    val potholeThreshold: Double = 4.8,
    val verifiedSampleCount: Int = 0,
    val verifiedEventCount: Int = 0,
    val updatedAtMs: Long = 0L,
)

data class LabStats(
    val sampleCount: Int = 0,
    val eventCount: Int = 0,
    val verifiedLabelCount: Int = 0,
    val deferredEventCount: Int = 0,
    val stageCounts: Map<LabStage, Int> = emptyMap(),
)

/**
 * Rolling 12-second sensor buffer (default 5s pre-impact + 7s post-impact)
 * so deferred confirmations still attach to the full sensor window.
 */
class RollingSensorBuffer(
    private val windowMs: Long = 12_000L,
    private val preImpactMs: Long = 5_000L,
    private val postImpactMs: Long = 7_000L,
) {
    private val ring = ArrayDeque<LabSample>()

    @Synchronized
    fun add(sample: LabSample) {
        ring.addLast(sample)
        val cutoff = sample.atMs - windowMs
        while (ring.isNotEmpty() && ring.first().atMs < cutoff) {
            ring.removeFirst()
        }
    }

    @Synchronized
    fun snapshotAround(peakAtMs: Long): List<LabSample> {
        val from = peakAtMs - preImpactMs
        val to = peakAtMs + postImpactMs
        return ring.filter { it.atMs in from..to }
    }

    @Synchronized
    fun latest(): LabSample? = ring.lastOrNull()

    @Synchronized
    fun spanMs(): Long {
        if (ring.size < 2) return 0L
        return (ring.last().atMs - ring.first().atMs).coerceAtLeast(0L)
    }

    @Synchronized
    fun size(): Int = ring.size

    @Synchronized
    fun clear() {
        ring.clear()
    }
}

/**
 * Derives an adaptive Access 125 calibration profile strictly from verified
 * user labels and captured samples (never polluting baselines with unverified predictions).
 */
object CalibrationAnalyzer {
    fun computeProfile(
        samples: List<LabSample>,
        verifiedEvents: List<LabEvent>,
        nowMs: Long,
    ): CalibrationProfile {
        val engineSamples = samples.filter { it.stage == LabStage.ENGINE_IDLE }
        val engineIdleRms = rmsOf(engineSamples.map { it.accelMag }) ?: 0.35

        val smoothSamples = samples.filter { it.stage == LabStage.SMOOTH_ROAD }
        val bucketMap = LinkedHashMap<String, Double>()
        for (b in SpeedBucket.entries) {
            val inBucket = smoothSamples.filter { it.bucket == b }
            bucketMap[b.label] = rmsOf(inBucket.map { it.accelMag }) ?: when (b) {
                SpeedBucket.STOPPED -> 0.45
                SpeedBucket.SLOW -> 0.70
                SpeedBucket.CITY -> 0.95
                SpeedBucket.FAST -> 1.25
            }
        }

        val roughSamples = samples.filter { it.stage == LabStage.ROUGH_ROAD }
        val smoothAvg = bucketMap[SpeedBucket.CITY.label] ?: 0.95
        val roughThreshold = rmsOf(roughSamples.map { it.accelMag })
            ?.let { max(smoothAvg * 1.45, it * 0.85) }
            ?: max(1.65, smoothAvg * 1.75)

        val verifiedBreakers = verifiedEvents.filter {
            it.stage == LabStage.SPEED_BREAKER &&
                !it.verifiedLabel.isNullOrBlank() &&
                !it.verifiedLabel.equals("false_alert", ignoreCase = true) &&
                !it.verifiedLabel.equals("no", ignoreCase = true)
        }
        val breakerThreshold = verifiedBreakers
            .map { abs(it.peakAccel) }
            .takeIf { it.isNotEmpty() }
            ?.let { (it.min() * 0.78).coerceIn(2.6, 10.0) }
            ?: max(4.2, roughThreshold * 2.1)

        val verifiedPotholes = verifiedEvents.filter {
            it.stage == LabStage.POTHOLE &&
                !it.verifiedLabel.isNullOrBlank() &&
                !it.verifiedLabel.equals("false_alert", ignoreCase = true) &&
                !it.verifiedLabel.equals("no", ignoreCase = true)
        }
        val potholeThreshold = verifiedPotholes
            .map { abs(it.peakAccel) }
            .takeIf { it.isNotEmpty() }
            ?.let { (it.min() * 0.78).coerceIn(2.8, 12.0) }
            ?: max(4.8, roughThreshold * 2.3)

        return CalibrationProfile(
            engineIdleRms = round2(engineIdleRms),
            smoothBaselineByBucket = bucketMap.mapValues { round2(it.value) },
            roughThreshold = round2(roughThreshold),
            breakerThreshold = round2(breakerThreshold),
            potholeThreshold = round2(potholeThreshold),
            verifiedSampleCount = samples.size,
            verifiedEventCount = verifiedBreakers.size + verifiedPotholes.size,
            updatedAtMs = nowMs,
        )
    }

    private fun rmsOf(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val sumSq = values.sumOf { it * it }
        return sqrt(sumSq / values.size)
    }

    private fun round2(v: Double): Double = kotlin.math.round(v * 100.0) / 100.0
}
