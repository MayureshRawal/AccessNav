package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.nav.RouteNavigator.LatLngPoint
import java.util.Locale
import kotlin.math.abs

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

    /** Compares two remaining paths even when the provider changed the polyline vertex density. */
    fun sameCorridor(first: List<LatLngPoint>, second: List<LatLngPoint>): Boolean {
        if (first.size < 2 || second.size < 2) return false
        val firstLength = first.zipWithNext(RouteNavigator::haversineMeters).sum()
        val secondLength = second.zipWithNext(RouteNavigator::haversineMeters).sum()
        if (abs(firstLength - secondLength) > 60.0 + firstLength * 0.035) return false
        return follows(first, second, firstLength) && follows(second, first, secondLength)
    }

    private fun follows(path: List<LatLngPoint>, reference: List<LatLngPoint>, length: Double): Boolean {
        val spacing = maxOf(35.0, length / 700)
        var travelled = 0.0
        var nextSample = 0.0
        for ((a, b) in path.zipWithNext()) {
            val segment = RouteNavigator.haversineMeters(a, b)
            if (segment < 0.01) continue
            while (nextSample < travelled + segment) {
                val fraction = (nextSample - travelled) / segment
                val point = interpolate(a, b, fraction)
                if (RouteNavigator.snapToRoute(point, reference, maxSnapMeters = 34.0) == null) return false
                // Sample closely for the first 3 km, where a rider needs to distinguish upcoming forks.
                nextSample += if (nextSample < 3_000) 35.0 else spacing
            }
            travelled += segment
        }
        return RouteNavigator.haversineMeters(path.last(), reference.last()) <= 45.0
    }

    fun trafficWaypoints(path: List<LatLngPoint>): List<LatLngPoint> {
        val lengths = path.zipWithNext(RouteNavigator::haversineMeters)
        val total = lengths.sum()
        if (total < 150.0) return emptyList()
        val step = maxOf(120.0, total / 8)
        var target = step
        var travelled = 0.0
        val via = ArrayList<LatLngPoint>()
        for ((i, length) in lengths.withIndex()) {
            if (length <= 0.0) continue
            while (target < minOf(total - 45.0, travelled + length)) {
                via += interpolate(path[i], path[i + 1], (target - travelled) / length)
                target += step
            }
            travelled += length
        }
        return via
    }

    /** Transfers fresh speeds onto the selected path without changing guidance geometry or indices. */
    fun refreshIntervals(
        selected: List<LatLngPoint>,
        fromSegment: Int,
        previous: List<TrafficInterval>,
        fresh: List<LatLngPoint>,
        freshIntervals: List<TrafficInterval>,
    ): List<TrafficInterval> {
        if (selected.size < 2 || freshIntervals.isEmpty()) return previous
        val lookup = Array(fresh.size - 1) { TrafficSpeed.NORMAL }
        buildColoredSpans(fresh.size, freshIntervals).forEach { span ->
            lookup.fill(span.speed, span.startIdx, span.endIdx)
        }
        val speeds = Array(selected.size - 1) { TrafficSpeed.NORMAL }
        buildColoredSpans(selected.size, previous).forEach { span ->
            speeds.fill(span.speed, span.startIdx, span.endIdx)
        }
        for (index in fromSegment until selected.lastIndex) {
            val midpoint = interpolate(selected[index], selected[index + 1], 0.5)
            val match = RouteNavigator.snapToRoute(midpoint, fresh, maxSnapMeters = 34.0,
                travelBearingDeg = RouteNavigator.bearingDegrees(selected[index], selected[index + 1]))
            if (match != null) speeds[index] = lookup[match.segmentIndex]
        }
        val result = ArrayList<TrafficInterval>()
        var start = 0
        for (end in 1..speeds.size) {
            if (end < speeds.size && speeds[end] == speeds[start]) continue
            if (speeds[start] != TrafficSpeed.NORMAL) result += TrafficInterval(start, end, speeds[start])
            start = end
        }
        return result
    }

    private fun interpolate(a: LatLngPoint, b: LatLngPoint, fraction: Double) =
        LatLngPoint(a.latitude + (b.latitude - a.latitude) * fraction,
            a.longitude + (b.longitude - a.longitude) * fraction)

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

    enum class CongestionLevel {
        UNKNOWN,
        CLEAR,
        SLOW,
        HEAVY,
    }

    data class CongestionSummary(
        val level: CongestionLevel,
        val label: String,
        val slowSegments: Int,
        val slowMeters: Int,
        val jamSegments: Int,
        val jamMeters: Int,
    )

    private fun formatShortDist(meters: Int): String =
        if (meters >= 1000) String.format(java.util.Locale.US, "%.1f km", meters / 1000.0)
        else "${meters.coerceAtLeast(10)} m"

    fun summarizeCongestion(
        points: List<LatLngPoint>,
        intervals: List<TrafficInterval>,
        trafficKnown: Boolean,
        viaDriveFallback: Boolean = false,
    ): CongestionSummary {
        if (points.size < 2 || (!trafficKnown && intervals.isEmpty())) {
            return CongestionSummary(CongestionLevel.UNKNOWN, "Traffic unavailable", 0, 0, 0, 0)
        }
        val spans = buildColoredSpans(points.size, intervals)
        var slowSegs = 0
        var slowM = 0.0
        var jamSegs = 0
        var jamM = 0.0
        for (sp in spans) {
            if (sp.speed == TrafficSpeed.NORMAL) continue
            var dist = 0.0
            for (i in sp.startIdx until sp.endIdx.coerceAtMost(points.lastIndex)) {
                dist += RouteNavigator.haversineMeters(points[i], points[i + 1])
            }
            when (sp.speed) {
                TrafficSpeed.TRAFFIC_JAM -> {
                    jamSegs++
                    jamM += dist
                }
                TrafficSpeed.SLOW -> {
                    slowSegs++
                    slowM += dist
                }
                TrafficSpeed.NORMAL -> Unit
            }
        }
        val slowInt = slowM.toInt()
        val jamInt = jamM.toInt()
        val suffix = if (viaDriveFallback) " · car" else ""
        return when {
            jamSegs == 0 && slowSegs == 0 -> CongestionSummary(
                CongestionLevel.CLEAR,
                if (viaDriveFallback) "Clear · car traffic" else "Clear traffic",
                0, 0, 0, 0,
            )
            jamSegs > 0 && slowSegs > 0 -> CongestionSummary(
                CongestionLevel.HEAVY,
                "${formatShortDist(jamInt)} jam · ${formatShortDist(slowInt)} slow$suffix",
                slowSegs, slowInt, jamSegs, jamInt,
            )
            jamSegs > 0 -> CongestionSummary(
                CongestionLevel.HEAVY,
                "$jamSegs ${if (jamSegs == 1) "jam" else "jams"} · ${formatShortDist(jamInt)}$suffix",
                0, 0, jamSegs, jamInt,
            )
            else -> CongestionSummary(
                CongestionLevel.SLOW,
                "$slowSegs slow ${if (slowSegs == 1) "spot" else "spots"} · ${formatShortDist(slowInt)}$suffix",
                slowSegs, slowInt, 0, 0,
            )
        }
    }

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
