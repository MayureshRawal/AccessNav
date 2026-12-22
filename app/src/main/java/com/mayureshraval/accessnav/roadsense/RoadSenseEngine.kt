package com.mayureshraval.accessnav.roadsense

import kotlin.math.sqrt

/**
 * Experimental, bike-agnostic relative road-surface estimator.
 *
 * It measures vibration patterns seen by the phone, not potholes or vehicle
 * suspension damage. Scores are relative to this recording's own baseline.
 */
class RoadSenseEngine {
    data class Result(
        val rms: Double,
        val peak: Double,
        val baseline: Double?,
        val relativeIndex: Double?,
        val label: String,
        val confidence: String,
    )

    private val baselineWindows = ArrayList<Double>()
    private var baseline: Double? = null

    fun reset() {
        baselineWindows.clear()
        baseline = null
    }

    fun evaluate(samples: List<Double>): Result {
        if (samples.isEmpty()) return Result(0.0, 0.0, baseline, null, "No data", "Low")
        val rms = sqrt(samples.sumOf { it * it } / samples.size)
        val peak = samples.maxOf { kotlin.math.abs(it) }

        // Learn a phone/mount/vehicle-specific reference from the first moving windows.
        if (baseline == null) {
            baselineWindows += rms
            if (baselineWindows.size >= BASELINE_WINDOW_COUNT) {
                val sorted = baselineWindows.sorted()
                baseline = sorted[sorted.size / 2].coerceAtLeast(MIN_BASELINE)
            }
            return Result(rms, peak, baseline, null, "Calibrating", "Low")
        }

        val reference = baseline!!.coerceAtLeast(MIN_BASELINE)
        val ratio = (rms / reference).coerceIn(0.0, 5.0)
        val label = when {
            ratio < SMOOTH_RATIO -> "Near baseline"
            ratio < ROUGH_RATIO -> "Uneven"
            else -> "Rough"
        }
        val confidence = when {
            samples.size < MIN_SAMPLES -> "Low"
            samples.size < GOOD_SAMPLES -> "Medium"
            else -> "Good"
        }
        return Result(rms, peak, reference, ratio, label, confidence)
    }

    companion object {
        const val BASELINE_WINDOW_COUNT = 6
        const val MIN_SAMPLES = 25
        const val GOOD_SAMPLES = 60
        const val SMOOTH_RATIO = 1.35
        const val ROUGH_RATIO = 1.9
        const val MIN_BASELINE = 0.08
    }
}

data class Jerk(
    val at: Long,
    val lat: Double,
    val lng: Double,
    val peak: Double,
    val speedKmh: Double,
    val condition: RoadCondition = RoadCondition.JERK,
) {
    val severity get() = when {
        peak >= 12 -> "Severe"
        peak >= 7 -> "Moderate"
        else -> "Mild"
    }

    companion object {
        fun encode(events: List<Jerk>) = events.joinToString("|") {
            "${it.at},${it.lat},${it.lng},${it.peak},${it.speedKmh},${it.condition.name}"
        }

        fun decode(raw: String?) = raw.orEmpty().split('|').mapNotNull {
            val f = it.split(',')
            if (f.size !in 5..6) null else runCatching {
                val condition = f.getOrNull(5)?.let { name -> RoadCondition.entries.firstOrNull { it.name == name } }
                    ?: RoadCondition.JERK
                Jerk(f[0].toLong(), f[1].toDouble(), f[2].toDouble(), f[3].toDouble(), f[4].toDouble(), condition)
            }.getOrNull()
        }
    }
}

/** Detect short acceleration pulses above the mount's running noise floor (m/s²). */
class ImpactFilter {
    private var noise = 0.5
    private var previous = 0.0
    private var lastSample = -1000L
    private var lastImpact = -2000L
    private var warmup = 40

    fun sample(ms: Long, acceleration: Double, speedKmh: Double, ageMs: Long, accuracy: Float): Double? {
        if (ms - lastSample > 200) warmup = 40
        lastSample = ms
        val threshold = maxOf(4.0, 4 * noise)
        noise += 0.03 * (minOf(acceleration, threshold) - noise)
        val peak = maxOf(previous, acceleration)
        val pulse = previous >= threshold && acceleration >= threshold
        previous = acceleration
        if (warmup > 0) {
            warmup--
            return null
        }
        if (!pulse || speedKmh < 8 || ageMs !in 0..4500 || accuracy !in 0f..25f || ms - lastImpact < 1500) return null
        lastImpact = ms
        return peak
    }
}
