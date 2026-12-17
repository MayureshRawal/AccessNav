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
