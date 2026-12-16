package com.mayureshraval.accessnav.nav

import java.util.Locale

/**
 * Pure-Kotlin helpers for traffic-colored polyline intervals, alternate route
 * delta formatting, and faster-route selection.
 */
object RouteTrafficLogic {

    enum class TrafficSpeed {
        NORMAL,
        SLOW,
        TRAFFIC_JAM,
    }

    data class TrafficInterval(
        val startIdx: Int,
        val endIdx: Int,
        val speed: TrafficSpeed,
    )

    data class TrafficSpan(
        val startIdx: Int,
        val endIdx: Int,
        val speed: TrafficSpeed,
    )

    data class RouteSummary(
        val index: Int,
        val distanceMeters: Int,
        val durationSeconds: Int,
        val description: String = "",
    )

    data class AltEvaluation(
        val index: Int,
        val summary: RouteSummary,
        val deltaSeconds: Int,
        val label: String,
        val isFaster: Boolean,
    )

    fun parseTrafficSpeed(raw: String?): TrafficSpeed = when (raw?.trim()?.uppercase(Locale.US)) {
        "SLOW" -> TrafficSpeed.SLOW
        "TRAFFIC_JAM" -> TrafficSpeed.TRAFFIC_JAM
        else -> TrafficSpeed.NORMAL
    }

    /**
     * Converts raw Routes API `speedReadingIntervals` into clean non-overlapping
     * contiguous polyline index spans covering [0 .. pointCount - 1].
     */
    fun buildColoredSpans(pointCount: Int, intervals: List<TrafficInterval>): List<TrafficSpan> {
        if (pointCount < 2) return emptyList()
        val lastPt = pointCount - 1
        val segCount = lastPt
        val segSpeeds = Array(segCount) { TrafficSpeed.NORMAL }

        for (iv in intervals) {
            if (iv.speed == TrafficSpeed.NORMAL) continue
            val s = iv.startIdx.coerceIn(0, lastPt)
            val e = iv.endIdx.coerceIn(0, lastPt)
            if (e <= s) continue
            for (seg in s until e) {
                if (iv.speed == TrafficSpeed.TRAFFIC_JAM || segSpeeds[seg] == TrafficSpeed.NORMAL) {
                    segSpeeds[seg] = iv.speed
                }
            }
        }

        val out = ArrayList<TrafficSpan>()
        var runStart = 0
        var runSpeed = segSpeeds[0]
        for (i in 1 until segCount) {
            if (segSpeeds[i] != runSpeed) {
                out += TrafficSpan(runStart, i, runSpeed)
                runStart = i
                runSpeed = segSpeeds[i]
            }
        }
        out += TrafficSpan(runStart, lastPt, runSpeed)
        return out
    }

    fun evaluateAlternatives(
        selectedIndex: Int,
        routes: List<RouteSummary>,
        fasterThresholdSec: Int = 60,
    ): List<AltEvaluation> {
        val current = routes.firstOrNull { it.index == selectedIndex } ?: return emptyList()
        return routes.filter { it.index != selectedIndex }.map { alt ->
            val delta = alt.durationSeconds - current.durationSeconds
            val absMin = kotlin.math.max(1, kotlin.math.abs(delta) / 60)
            val label = when {
                delta <= -fasterThresholdSec -> "$absMin min faster"
                delta >= fasterThresholdSec -> "+$absMin min"
                else -> "Similar ETA"
            }
            AltEvaluation(
                index = alt.index,
                summary = alt,
                deltaSeconds = delta,
                label = label,
                isFaster = delta <= -fasterThresholdSec,
            )
        }
    }

    fun fastestFasterAlternative(
        selectedIndex: Int,
        routes: List<RouteSummary>,
        fasterThresholdSec: Int = 60,
    ): AltEvaluation? =
        evaluateAlternatives(selectedIndex, routes, fasterThresholdSec)
            .filter { it.isFaster }
            .minByOrNull { it.deltaSeconds }

    enum class RouteTier(val code: Int, val badge: String) {
        GREEN(0, "FASTEST & CHEAPEST"),
        YELLOW(1, "MEDIUM"),
        RED(2, "LONGEST"),
    }

    /**
     * Ranks candidate routes by combined speed + fuel cost so the quickest & cheapest
     * gets [RouteTier.GREEN], middle gets [RouteTier.YELLOW], and longest gets [RouteTier.RED].
     */
    fun assignRouteTiers(
        costsInr: List<Double>,
        durationSeconds: List<Int>,
        distanceMeters: List<Int>,
    ): List<RouteTier> {
        val n = minOf(costsInr.size, minOf(durationSeconds.size, distanceMeters.size))
        if (n <= 0) return emptyList()
        if (n == 1) return listOf(RouteTier.GREEN)
        val ranked = (0 until n).sortedWith(
            compareBy<Int>(
                { durationSeconds[it] + costsInr[it] * 12.0 + distanceMeters[it] * 0.012 },
                { costsInr[it] },
                { distanceMeters[it] },
            ),
        )
        val tiers = Array(n) { RouteTier.YELLOW }
        tiers[ranked.first()] = RouteTier.GREEN
        tiers[ranked.last()] = RouteTier.RED
        return tiers.toList()
    }

    fun serializeIntervals(intervals: List<TrafficInterval>): String =
        intervals.joinToString(";") { "${it.startIdx}:${it.endIdx}:${it.speed.name}" }

    fun deserializeIntervals(raw: String?): List<TrafficInterval> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<TrafficInterval>()
        for (part in raw.split(';')) {
            val pieces = part.split(':')
            if (pieces.size != 3) continue
            val s = pieces[0].toIntOrNull() ?: continue
            val e = pieces[1].toIntOrNull() ?: continue
            val spd = parseTrafficSpeed(pieces[2])
            if (e > s) out += TrafficInterval(s, e, spd)
        }
        return out
    }
}
