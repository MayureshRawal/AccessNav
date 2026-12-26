package com.mayureshraval.accessnav.trips

import com.mayureshraval.accessnav.nav.RouteNavigator
import com.mayureshraval.accessnav.roadsense.Jerk
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class ReplayEventKind(val label: String) {
    GPS_FIX("GPS fix"),
    LOW_ACCURACY("Low GPS accuracy"),
    PROMPT("Spoken prompt"),
    REROUTE("Reroute"),
    ROADSENSE("RoadSense"),
    TRAFFIC("Traffic");

    companion object {
        fun fromName(raw: String?): ReplayEventKind =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: GPS_FIX
    }
}

data class ReplayEvent(
    val atMs: Long,
    val lat: Double? = null,
    val lng: Double? = null,
    val speedKmh: Int? = null,
    val accuracyM: Float? = null,
    val kind: ReplayEventKind,
    val detail: String = "",
)

data class ProblemSpot(
    val index: Int,
    val atMs: Long,
    val lat: Double,
    val lng: Double,
    val kind: ReplayEventKind,
    val reason: String,
)

data class DayTimeline(
    val dayKey: String,
    val tripCount: Int,
    val paths: List<List<RoutePoint>>,
    val points: List<RoutePoint>,
    val events: List<ReplayEvent>,
    val jerks: List<com.mayureshraval.accessnav.roadsense.Jerk>,
)

/** Pure Kotlin engine for Ride Replay: problem-spot detection, timeline lookup, full-day replay, and section export. */
object RideReplay {
    const val DEFAULT_POOR_ACCURACY_M = 25f
    const val DEFAULT_EXPORT_WINDOW_MS = 60_000L

    /** Compass bearing (0..360 deg, 0 = north) from [a] to [b]. */
    fun bearingDeg(a: RoutePoint, b: RoutePoint): Float {
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val y = sin(dLng) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        return ((Math.toDegrees(atan2(y, x)) + 360.0) % 360.0).toFloat()
    }

    /** Stable local calendar day key (yyyy-MM-dd) for grouping a full day's rides. */
    fun dayKeyOf(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(epochMs))

    /**
     * Stitches every ride from the same calendar day chronologically into one
     * continuous replay timeline (preserving separate path segments so stops
     * between rides never draw phantom straight lines).
     */
    fun buildDayTimeline(
        dayKey: String,
        allTrips: List<Trip>,
        routeLookup: (Trip) -> List<RoutePoint>,
        eventsLookup: (Trip) -> List<ReplayEvent>,
        jerksLookup: (Trip) -> List<Jerk> = { it.jerks },
    ): DayTimeline {
        val dayTrips = allTrips
            .filter { dayKeyOf(it.start) == dayKey }
            .sortedBy { it.start }
        val paths = ArrayList<List<RoutePoint>>()
        val allPts = ArrayList<RoutePoint>()
        val allEvents = ArrayList<ReplayEvent>()
        val allJerks = ArrayList<Jerk>()
        for (trip in dayTrips) {
            val pts = routeLookup(trip)
            if (pts.size >= 2) paths += pts
            allPts += pts
            allEvents += eventsLookup(trip)
            allJerks += jerksLookup(trip)
        }
        return DayTimeline(
            dayKey = dayKey,
            tripCount = dayTrips.size,
            paths = paths,
            points = allPts.sortedBy { it.at },
            events = allEvents.sortedBy { it.atMs },
            jerks = allJerks.sortedBy { it.at },
        )
    }

    /**
     * Generates turn-by-turn [RouteNavigator.RouteStep] maneuvers directly from a
     * recorded GPS path so Google Maps replay can drive the full route with live
     * turn instructions and voice guidance without spending API quota.
     */
    fun buildTurnSteps(points: List<RoutePoint>): List<RouteNavigator.RouteStep> {
        if (points.size < 2) return emptyList()
        fun toNav(p: RoutePoint) = RouteNavigator.LatLngPoint(p.lat, p.lng)
        fun normalizeDelta(deg: Double): Double {
            var d = ((deg + 540.0) % 360.0) - 180.0
            if (d < -180.0) d += 360.0
            return d
        }

        val turnIndices = ArrayList<Pair<Int, Double>>() // index, signed turn angle (+ right, - left)
        var lastTurnIdx = 0
        for (i in 2 until points.size - 1) {
            if (i - lastTurnIdx < 3) continue
            val a = points[(i - 2).coerceAtLeast(0)]
            val b = points[i]
            val c = points[(i + 2).coerceAtMost(points.lastIndex)]
            if (Route.distanceM(a.lat, a.lng, b.lat, b.lng) < 18.0) continue
            if (Route.distanceM(b.lat, b.lng, c.lat, c.lng) < 18.0) continue
            val b1 = bearingDeg(a, b).toDouble()
            val b2 = bearingDeg(b, c).toDouble()
            val delta = normalizeDelta(b2 - b1)
            if (abs(delta) >= 32.0) {
                turnIndices += i to delta
                lastTurnIdx = i
            }
        }

        val steps = ArrayList<RouteNavigator.RouteStep>()
        var segStart = 0
        var prevManeuver = "DEPART"
        var prevInstr = "Start recorded route"
        for ((turnIdx, delta) in turnIndices) {
            val segPts = points.subList(segStart, (turnIdx + 1).coerceAtMost(points.size))
            var dist = 0.0
            for (k in 1 until segPts.size) dist += Route.distanceM(segPts[k - 1].lat, segPts[k - 1].lng, segPts[k].lat, segPts[k].lng)
            val secs = ((points[turnIdx].at - points[segStart].at) / 1000L).toInt().coerceAtLeast(5)
            steps += RouteNavigator.RouteStep(
                maneuver = prevManeuver,
                instruction = prevInstr,
                distanceMeters = dist.toInt().coerceAtLeast(1),
                durationSeconds = secs,
                start = toNav(points[segStart]),
                end = toNav(points[turnIdx]),
                points = segPts.map(::toNav),
            )
            val absD = abs(delta)
            prevManeuver = when {
                absD >= 145.0 -> if (delta > 0) "UTURN_RIGHT" else "UTURN_LEFT"
                absD >= 110.0 -> if (delta > 0) "TURN_SHARP_RIGHT" else "TURN_SHARP_LEFT"
                absD >= 55.0 -> if (delta > 0) "TURN_RIGHT" else "TURN_LEFT"
                else -> if (delta > 0) "TURN_SLIGHT_RIGHT" else "TURN_SLIGHT_LEFT"
            }
            prevInstr = when {
                absD >= 145.0 -> "Make a U-turn"
                absD >= 110.0 -> if (delta > 0) "Sharp right" else "Sharp left"
                absD >= 55.0 -> if (delta > 0) "Turn right" else "Turn left"
                else -> if (delta > 0) "Keep right" else "Keep left"
            }
            segStart = turnIdx
        }
        val lastPts = points.subList(segStart, points.size)
        var lastDist = 0.0
        for (k in 1 until lastPts.size) lastDist += Route.distanceM(lastPts[k - 1].lat, lastPts[k - 1].lng, lastPts[k].lat, lastPts[k].lng)
        val lastSecs = ((points.last().at - points[segStart].at) / 1000L).toInt().coerceAtLeast(5)
        steps += RouteNavigator.RouteStep(
            maneuver = prevManeuver,
            instruction = prevInstr,
            distanceMeters = lastDist.toInt().coerceAtLeast(1),
            durationSeconds = lastSecs,
            start = toNav(points[segStart]),
            end = toNav(points.last()),
            points = lastPts.map(::toNav),
        )
        return steps
    }

    /** Finds the nearest recorded route point to [atMs]. */
    fun pointAt(points: List<RoutePoint>, atMs: Long): RoutePoint? {
        if (points.isEmpty()) return null
        return points.minByOrNull { abs(it.at - atMs) }
    }

    /** Finds the closest point index along [points] for [atMs]. */
    fun indexAt(points: List<RoutePoint>, atMs: Long): Int {
        if (points.isEmpty()) return -1
        var best = 0
        var bestDiff = abs(points[0].at - atMs)
        for (i in 1 until points.size) {
            val d = abs(points[i].at - atMs)
            if (d < bestDiff) {
                bestDiff = d
                best = i
            }
        }
        return best
    }

    /** Most recent GPS accuracy recorded at or just before [atMs], if available. */
    fun accuracyAt(events: List<ReplayEvent>, atMs: Long, maxGapMs: Long = 15_000L): Float? =
        events.asSequence()
            .filter { it.accuracyM != null && it.atMs <= atMs + 2_000L && atMs - it.atMs <= maxGapMs }
            .maxByOrNull { it.atMs }
            ?.accuracyM

    /** Most recent spoken prompt at or just before [atMs]. */
    fun promptAt(events: List<ReplayEvent>, atMs: Long, maxAgeMs: Long = 20_000L): ReplayEvent? =
        events.asSequence()
            .filter { it.kind == ReplayEventKind.PROMPT && it.atMs <= atMs && atMs - it.atMs <= maxAgeMs }
            .maxByOrNull { it.atMs }

    /**
     * Identifies notable problem spots across the ride: reroutes, poor GPS accuracy
     * fixes, and RoadSense impacts. Spots are sorted chronologically.
     */
    fun findProblemSpots(
        points: List<RoutePoint>,
        events: List<ReplayEvent>,
        jerks: List<Jerk>,
        poorAccuracyM: Float = DEFAULT_POOR_ACCURACY_M,
    ): List<ProblemSpot> {
        val raw = ArrayList<ProblemSpot>()

        for (ev in events) {
            when (ev.kind) {
                ReplayEventKind.REROUTE -> {
                    val p = if (ev.lat != null && ev.lng != null) ev.lat to ev.lng
                    else pointAt(points, ev.atMs)?.let { it.lat to it.lng }
                    if (p != null) {
                        raw += ProblemSpot(0, ev.atMs, p.first, p.second, ReplayEventKind.REROUTE,
                            ev.detail.ifBlank { "Route recalculated" })
                    }
                }
                ReplayEventKind.LOW_ACCURACY -> {
                    val p = if (ev.lat != null && ev.lng != null) ev.lat to ev.lng
                    else pointAt(points, ev.atMs)?.let { it.lat to it.lng }
                    if (p != null) {
                        raw += ProblemSpot(0, ev.atMs, p.first, p.second, ReplayEventKind.LOW_ACCURACY,
                            ev.detail.ifBlank { "Poor GPS accuracy (±${ev.accuracyM?.toInt() ?: "?"} m)" })
                    }
                }
                ReplayEventKind.GPS_FIX -> {
                    val acc = ev.accuracyM
                    if (acc != null && acc >= poorAccuracyM) {
                        val p = if (ev.lat != null && ev.lng != null) ev.lat to ev.lng
                        else pointAt(points, ev.atMs)?.let { it.lat to it.lng }
                        if (p != null) {
                            raw += ProblemSpot(0, ev.atMs, p.first, p.second, ReplayEventKind.LOW_ACCURACY,
                                "GPS accuracy ±${acc.toInt()} m")
                        }
                    }
                }
                else -> Unit
            }
        }

        for (j in jerks) {
            raw += ProblemSpot(
                index = 0,
                atMs = j.at,
                lat = j.lat,
                lng = j.lng,
                kind = ReplayEventKind.ROADSENSE,
                reason = "${j.condition.label} (${j.severity}, ${String.format(Locale.US, "%.0f", j.speedKmh)} km/h)",
            )
        }

        // Collapse duplicate low-accuracy pings within 15 seconds so the jump list stays crisp.
        val sorted = raw.sortedBy { it.atMs }
        val dedup = ArrayList<ProblemSpot>(sorted.size)
        var lastLowAcc = Long.MIN_VALUE / 2
        for (spot in sorted) {
            if (spot.kind == ReplayEventKind.LOW_ACCURACY) {
                if (spot.atMs - lastLowAcc < 15_000L) continue
                lastLowAcc = spot.atMs
            }
            dedup += spot.copy(index = dedup.size)
        }
        return dedup
    }

    /**
     * Exports a time window around [centerAtMs] (±[windowMs]) as CSV containing
     * timestamps, coordinates, speed, GPS accuracy, prompts, reroutes, and RoadSense events.
     */
    fun exportSectionCsv(
        tripTitle: String,
        points: List<RoutePoint>,
        events: List<ReplayEvent>,
        jerks: List<Jerk>,
        centerAtMs: Long,
        windowMs: Long = DEFAULT_EXPORT_WINDOW_MS,
    ): String {
        val from = centerAtMs - windowMs
        val to = centerAtMs + windowMs
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        fun esc(s: String): String = "\"${s.replace("\"", "\"\"")}\""

        val sb = StringBuilder()
        sb.append("# AccessNav Ride Replay export: ").append(tripTitle).append('\n')
        sb.append("# Window: ").append(iso.format(Date(from))).append(" .. ").append(iso.format(Date(to))).append('\n')
        sb.append("timestamp_utc,epoch_ms,kind,lat,lng,speed_kmh,accuracy_m,detail\n")

        data class Row(val at: Long, val line: String)
        val rows = ArrayList<Row>()

        for (p in points) {
            if (p.at !in from..to) continue
            val acc = accuracyAt(events, p.at)
            rows += Row(
                p.at,
                String.format(
                    Locale.US,
                    "%s,%d,%s,%.6f,%.6f,%d,%s,%s",
                    iso.format(Date(p.at)), p.at, "TRACK", p.lat, p.lng, p.speedKmh,
                    acc?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
                    esc(p.engineC?.let { "engine ${it}C" }.orEmpty()),
                ),
            )
        }

        for (e in events) {
            if (e.atMs !in from..to) continue
            rows += Row(
                e.atMs,
                String.format(
                    Locale.US,
                    "%s,%d,%s,%s,%s,%s,%s,%s",
                    iso.format(Date(e.atMs)), e.atMs, e.kind.name,
                    e.lat?.let { String.format(Locale.US, "%.6f", it) }.orEmpty(),
                    e.lng?.let { String.format(Locale.US, "%.6f", it) }.orEmpty(),
                    e.speedKmh?.toString().orEmpty(),
                    e.accuracyM?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
                    esc(e.detail),
                ),
            )
        }

        for (j in jerks) {
            if (j.at !in from..to) continue
            rows += Row(
                j.at,
                String.format(
                    Locale.US,
                    "%s,%d,%s,%.6f,%.6f,%.0f,,%s",
                    iso.format(Date(j.at)), j.at, "ROADSENSE", j.lat, j.lng, j.speedKmh,
                    esc("${j.condition.label} · ${j.severity} · peak ${String.format(Locale.US, "%.1f", j.peak)}"),
                ),
            )
        }

        rows.sortedBy { it.at }.forEach { sb.append(it.line).append('\n') }
        return sb.toString()
    }
}
