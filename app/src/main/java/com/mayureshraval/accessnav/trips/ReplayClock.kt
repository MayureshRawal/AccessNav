package com.mayureshraval.accessnav.trips

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** Recorded figures, never recomputed from inferred replay geometry. */
data class ReplayHeader(val date: String, val ridingSeconds: Long, val distanceKm: Double, val topSpeedKmh: Int, val approximate: Boolean = false) {
    val text: String get() = String.format(Locale.US, "%s · %dh %02dm riding\n%s%.1f km · Top %d km/h",
        date, ridingSeconds / 3600, ridingSeconds / 60 % 60, if (approximate) "≈ " else "", distanceKm, topSpeedKmh)
    companion object {
        fun fromTrips(date: String, start: Long, end: Long, trips: List<Trip>,
                      clippedRoutes: Map<Long, List<RoutePoint>>): ReplayHeader {
            var seconds = 0L
            var km = 0.0
            var peak = 0
            var approximate = false
            fun overlap(a: Long, b: Long) = (minOf(end, b) - maxOf(start, a)).coerceAtLeast(0L) / 1000
            for (trip in trips) {
                if (trip.rideStart >= start && trip.end <= end) {
                    seconds += trip.ridingSeconds
                    km += trip.distanceKm
                    peak = maxOf(peak, trip.topSpeedKmh)
                } else {
                    approximate = true
                    val duration = overlap(trip.rideStart, trip.end)
                    val stopped = if (trip.stopList.isNotEmpty()) trip.stopList.sumOf { overlap(it.arrive, it.depart) }
                        else (trip.stopSeconds * duration / trip.durationSeconds.coerceAtLeast(1))
                    seconds += (duration - stopped).coerceAtLeast(0)
                    val points = clippedRoutes[trip.id].orEmpty()
                    val paths = if (trip.legs.isEmpty()) listOf(points) else trip.legs.map { leg ->
                        points.filter { it.at in leg.start..leg.end }
                    }
                    km += if (points.size > 1) paths.sumOf { p -> p.zipWithNext().sumOf { (a,b) -> Route.metres(a,b) } } / 1000
                        else trip.distanceKm * duration / trip.durationSeconds.coerceAtLeast(1)
                    peak = maxOf(peak, points.maxOfOrNull { it.speedKmh } ?: 0)
                }
            }
            return ReplayHeader(date, seconds, km, peak, approximate)
        }
        fun fromPoints(points: List<RoutePoint>): ReplayHeader {
            val date = SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(points.first().at))
            return ReplayHeader(date, (points.last().at - points.first().at).coerceAtLeast(0) / 1000,
                points.zipWithNext().sumOf { (a, b) -> Route.metres(a, b) } / 1000,
                points.maxOf { it.speedKmh }.coerceAtLeast(0))
        }
    }
}

internal enum class ReplayConfidence(val label: String) {
    ESTIMATED("GPS gap · estimated road"),
    UNKNOWN("GPS gap · route unverified"),
    BREAK("Between rides · no recorded route")
}

internal data class ReplayGap(val start: Long, val end: Long, val confidence: ReplayConfidence)
internal data class ReplayPrepared(val points: List<RoutePoint>, val gaps: List<ReplayGap>)

/** Keep the historical GPS data intact. Only the display path may be reconstructed. */
internal object ReplayRoads {
    private const val MAX_REQUESTS = 6
    private const val MAX_GAP_MS = 30 * 60_000L
    data class Gap(val start: RoutePoint, val end: RoutePoint)
    private data class Candidate(val path: Int, val from: Int, val to: Int, val canRoute: Boolean)
    private data class Plan(val paths: List<List<RoutePoint>>, val candidates: List<Candidate>)

    private fun plan(paths: List<List<RoutePoint>>, events: List<ReplayEvent>): Plan {
        val sorted = paths.map { path ->
            path.filter { it.lat.isFinite() && it.lng.isFinite() && it.lat in -90.0..90.0 && it.lng in -180.0..180.0 }
                .sortedBy { it.at }.distinctBy { it.at }
        }.filter { it.size >= 2 }.sortedBy { it.first().at }
        val fixes = events.filter { it.accuracyM != null || it.kind == ReplayEventKind.LOW_ACCURACY }.sortedBy { it.atMs }
        val candidates = ArrayList<Candidate>()
        for ((pathIndex, path) in sorted.withIndex()) {
            var e = 0
            val poor = BooleanArray(path.size) { i ->
                val at = path[i].at
                while (e + 1 < fixes.size && abs(fixes[e + 1].atMs - at) <= abs(fixes[e].atMs - at)) e++
                fixes.getOrNull(e)?.let { abs(it.atMs - at) <= 6_000 &&
                    (it.kind == ReplayEventKind.LOW_ACCURACY || (it.accuracyM ?: 0f) >= 25f) } ?: false
            }
            var i = 0
            while (i < path.lastIndex) {
                var j = i + 1
                val low = poor[i] || poor[j]
                if (low) while (j < path.lastIndex && poor[j]) j++
                val a = path[i]
                val b = path[j]
                val dt = b.at - a.at
                val d = Route.metres(a, b)
                // No routing for stationary jitter, impossible jumps or extended stops.
                if ((low || dt >= 15_000) && (d >= 40 || low && j > i + 1)) {
                    val plausible = dt in 1..MAX_GAP_MS && d in 40.0..50_000.0 &&
                        d / (dt / 1000.0) <= 45.0 && !poor[i] && !poor[j]
                    candidates += Candidate(pathIndex, i, j, plausible)
                    i = j
                } else i++
            }
        }
        return Plan(sorted, candidates)
    }

    fun requests(paths: List<List<RoutePoint>>, events: List<ReplayEvent>): List<Gap> {
        val plan = plan(paths, events)
        return plan.candidates.filter { it.canRoute }.map {
            Gap(plan.paths[it.path][it.from], plan.paths[it.path][it.to])
        }.sortedByDescending { Route.metres(it.start, it.end) }.take(MAX_REQUESTS)
    }

    fun prepare(paths: List<List<RoutePoint>>, events: List<ReplayEvent>,
                route: (Gap) -> List<List<Pair<Double, Double>>>): ReplayPrepared {
        val plan = plan(paths, events)
        // Limit online calls; prioritize the largest missing sections. Every other gap stays explicitly unverified.
        val selected = plan.candidates.filter { it.canRoute }.sortedByDescending {
            Route.metres(plan.paths[it.path][it.from], plan.paths[it.path][it.to])
        }.take(MAX_REQUESTS).toSet()
        val points = ArrayList<RoutePoint>()
        val gaps = ArrayList<ReplayGap>()
        for ((pathIndex, path) in plan.paths.withIndex()) {
            val previous = points.lastOrNull()
            if (previous != null && previous.at < path.first().at) {
                gaps += ReplayGap(previous.at, path.first().at, ReplayConfidence.BREAK)
            }
            val byStart = plan.candidates.filter { it.path == pathIndex }.associateBy { it.from }
            var i = 0
            while (i < path.size) {
                val a = path[i]
                points += a
                val candidate = byStart[i]
                if (candidate == null) {
                    i++
                    continue
                }
                val b = path[candidate.to]
                val replacement = if (candidate in selected) {
                    val candidates = runCatching { route(Gap(a, b)) }.getOrDefault(emptyList())
                    bestRoad(a, b, candidates)
                } else emptyList()
                gaps += ReplayGap(a.at, b.at, if (replacement.isEmpty()) ReplayConfidence.UNKNOWN else ReplayConfidence.ESTIMATED)
                points += replacement
                i = candidate.to
            }
        }
        return ReplayPrepared(points.sortedBy { it.at }.distinctBy { it.at }, gaps.sortedBy { it.start })
    }

    /** Nearest usable connected route, with endpoint and plausible-distance gates. */
    internal fun bestRoad(a: RoutePoint, b: RoutePoint, alternatives: List<List<Pair<Double, Double>>>): List<RoutePoint> {
        val direct = Route.metres(a, b)
        if (direct < 40 || b.at <= a.at) return emptyList()
        fun distance(p: Pair<Double, Double>, q: Pair<Double, Double>) = Route.distanceM(p.first, p.second, q.first, q.second)
        val start = a.lat to a.lng
        val end = b.lat to b.lng
        val limit = minOf(direct * 3.0 + 150.0, (b.at - a.at) / 1000.0 * 45.0 + 100.0)
        val best = alternatives.asSequence().filter { it.size >= 2 && it.all { p ->
            p.first.isFinite() && p.second.isFinite() && p.first in -90.0..90.0 && p.second in -180.0..180.0
        } }.map { coords ->
            val first = distance(start, coords.first())
            val last = distance(end, coords.last())
            val inside = coords.zipWithNext().sumOf { (p, q) -> distance(p, q) }
            Triple(coords, first + last + inside, maxOf(first, last))
        }.filter { it.third <= 70.0 && it.second <= limit && it.second >= direct * 0.9 }
            .minByOrNull { it.second + it.third * 3.0 }?.first ?: return emptyList()
        val coords = (listOf(start) + best + end).distinctAdjacent()
        val all = if (coords.size == 2) listOf(start,
            (start.first + end.first) / 2 to (start.second + end.second) / 2, end) else coords
        val metres = DoubleArray(all.size)
        for (i in 1 until all.size) metres[i] = metres[i - 1] + distance(all[i - 1], all[i])
        if (metres.last() <= 0) return emptyList()
        return (1 until all.lastIndex).mapNotNull { i ->
            val at = a.at + ((b.at - a.at) * metres[i] / metres.last()).roundToLong()
            if (at <= a.at || at >= b.at) null else RoutePoint(all[i].first, all[i].second, at, 0)
        }.distinctBy { it.at }
    }

    private fun List<Pair<Double, Double>>.distinctAdjacent() = filterIndexed { i, p -> i == 0 || p != this[i - 1] }
}

/** Timestamp ruler for genuine Nx playback, including stationary time and gaps. */
internal class ReplayClock(private val points: List<RoutePoint>, private val gaps: List<ReplayGap>, private val cumulative: DoubleArray) {
    val durationMs = (points.last().at - points.first().at).coerceAtLeast(1L)
    private val drawable = DoubleArray(points.size).also { out ->
        var g = 0
        for (i in 1 until points.size) {
            while (g < gaps.size && gaps[g].end <= points[i - 1].at) g++
            val gap = gaps.getOrNull(g)?.takeIf { points[i - 1].at >= it.start && points[i].at <= it.end }
            out[i] = out[i - 1] + if (gap != null && gap.confidence != ReplayConfidence.ESTIMATED) 0.0
                else cumulative[i] - cumulative[i - 1]
        }
    }
    fun remainingMetres(metres: Double): Double {
        val i = lowerBound(cumulative.size) { cumulative[it] <= metres }.coerceIn(0, cumulative.lastIndex)
        if (i == cumulative.lastIndex) return 0.0
        val length = cumulative[i + 1] - cumulative[i]
        val ratio = if (length > 0) ((metres - cumulative[i]) / length).coerceIn(0.0, 1.0) else 0.0
        return (drawable.last() - drawable[i] - ratio * (drawable[i + 1] - drawable[i])).coerceAtLeast(0.0)
    }
    data class Frame(val metres: Double, val speedKmh: Int, val segment: Int, val confidence: ReplayConfidence?)
    companion object {
        val speeds = doubleArrayOf(.25, .5, .75, 1.0, 1.5, 2.0, 3.0, 5.0, 10.0, 15.0, 20.0, 30.0, 60.0, 80.0, 100.0, 150.0, 200.0)
        fun advance(elapsed: Double, realMs: Double, speed: Double, total: Long) =
            (elapsed + realMs.coerceAtLeast(0.0) * speed).coerceIn(0.0, total.toDouble())
    }
    fun frame(elapsedMs: Double): Frame {
        val at = points.first().at + elapsedMs.coerceIn(0.0, durationMs.toDouble()).roundToLong()
        val i = lowerBound(points.size) { points[it].at <= at }
        val gap = gaps.getOrNull(lowerBound(gaps.size) { gaps[it].start <= at })?.takeIf { at >= it.start && at < it.end }
        if (i >= points.lastIndex) return Frame(cumulative.last(), points.last().speedKmh.coerceAtLeast(0), points.lastIndex, null)
        val a = points[i]
        val b = points[i + 1]
        val f = if (gap?.confidence == ReplayConfidence.UNKNOWN || gap?.confidence == ReplayConfidence.BREAK) 0.0
            else ((at - a.at).toDouble() / (b.at - a.at).coerceAtLeast(1L)).coerceIn(0.0, 1.0)
        val metres = cumulative[i] + f * (cumulative[i + 1] - cumulative[i])
        return Frame(metres, if (gap != null) 0 else a.speedKmh.coerceAtLeast(0), i, gap?.confidence)
    }
    fun elapsedAt(metres: Double): Double {
        val m = metres.coerceIn(0.0, cumulative.last())
        if (m <= 0) return 0.0
        if (m >= cumulative.last()) return durationMs.toDouble()
        val i = lowerBound(cumulative.size) { cumulative[it] <= m }.coerceAtMost(points.lastIndex - 1)
        val span = cumulative[i + 1] - cumulative[i]
        val f = if (span > 0) ((m - cumulative[i]) / span).coerceIn(0.0, 1.0) else 0.0
        return (points[i].at - points.first().at) + f * (points[i + 1].at - points[i].at)
    }
    private inline fun lowerBound(size: Int, before: (Int) -> Boolean): Int {
        var lo = 0
        var hi = size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (before(mid)) lo = mid + 1 else hi = mid
        }
        return lo - 1
    }
}
