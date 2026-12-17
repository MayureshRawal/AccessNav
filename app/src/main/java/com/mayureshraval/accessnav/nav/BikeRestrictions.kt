package com.mayureshraval.accessnav.nav

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.*

/**
 * Finds stretches of a route where two-wheelers are not allowed (expressways,
 * sea links, flyovers/bridges tagged "no motorcycles") so the rider can be told
 * about them in the route preview and warned before reaching them.
 *
 * Data comes from OpenStreetMap through Overpass, once per route (never per GPS
 * fix). OSM coverage in India is incomplete, so a stretch is flagged either as
 * [Span.confirmed] (an explicit no-motorcycle / no-motor-vehicle tag) or as
 * "may not allow bikes" (expressway-class road with no explicit tag). A road
 * with no usable tags is simply not flagged.
 */
object BikeRestrictions {
    const val KIND_EXPRESSWAY = "expressway"
    const val KIND_BRIDGE = "bridge"
    const val KIND_ROAD = "road"

    /** Metres before a restricted stretch at which the rider is warned. */
    const val WARN_DISTANCE_M = 600.0

    data class Point(val lat: Double, val lng: Double)

    /** [start]..[end] are route segment indices (segment i runs points[i] -> points[i+1]). */
    data class Span(
        val start: Int,
        val end: Int,
        val kind: String,
        val confirmed: Boolean,
        val name: String,
        val lengthM: Double,
    )

    data class Rule(val kind: String, val confirmed: Boolean)

    /** The next restricted stretch ahead of the rider. [inside] means the rider is already on it. */
    data class Hit(val span: Span, val distanceM: Double, val inside: Boolean)

    private val EXPRESS_NAME = Regex("expressway|freeway|sea ?link|atal setu|trans ?harbou?r", RegexOption.IGNORE_CASE)
    private val MAJOR_ROADS = setOf("motorway", "motorway_link", "trunk", "trunk_link", "primary")

    /** Decides from OSM tags whether bikes are barred on a way. Null when nothing says so. */
    fun classify(tags: Map<String, String>): Rule? {
        val moto = tags["motorcycle"]
        if (moto == "yes" || moto == "designated" || moto == "permissive") return null
        val highway = tags["highway"].orEmpty()
        val bridge = tags["bridge"]?.let { it.isNotBlank() && it != "no" } == true
        val explicitNo = moto == "no" || tags["motor_vehicle"] == "no" || tags["vehicle"] == "no"
        val name = (tags["name"].orEmpty() + " " + tags["name:en"].orEmpty()).trim()
        val namedExpressway = highway in MAJOR_ROADS &&
            EXPRESS_NAME.containsMatchIn(name) &&
            !name.contains("service", ignoreCase = true)
        val expressway = highway == "motorway" || highway == "motorway_link" ||
            tags["motorroad"] == "yes" || namedExpressway
        if (!explicitNo && !expressway) return null
        val kind = when {
            bridge -> KIND_BRIDGE
            expressway -> KIND_EXPRESSWAY
            else -> KIND_ROAD
        }
        return Rule(kind, confirmed = explicitNo)
    }

    // ---------------------------------------------------------------- fetch

    /** Null when the lookup failed (offline, Overpass busy), so the caller can retry later. */
    fun fetch(points: List<Point>): List<Span>? {
        if (points.size < 2) return emptyList()
        return try {
            val coords = downsampledCoords(points)
            val query = buildQuery(coords)
            val body = post(ENDPOINTS, query) ?: return null
            val elements = JSONObject(body).optJSONArray("elements") ?: return null
            val ways = ArrayList<RestrictedWay>()
            for (e in 0 until elements.length()) {
                val way = elements.optJSONObject(e) ?: continue
                val tagsJson = way.optJSONObject("tags") ?: continue
                val tags = HashMap<String, String>()
                tagsJson.keys().forEach { k -> tags[k] = tagsJson.optString(k) }
                val rule = classify(tags) ?: continue
                val geom = way.optJSONArray("geometry") ?: continue
                val line = (0 until geom.length()).mapNotNull { j ->
                    geom.optJSONObject(j)?.let { Point(it.optDouble("lat", Double.NaN), it.optDouble("lon", Double.NaN)) }
                        ?.takeIf { it.lat.isFinite() && it.lng.isFinite() }
                }
                if (line.size < 2) continue
                ways += RestrictedWay(rule, tags["name"] ?: tags["ref"].orEmpty(), line)
            }
            spansFor(points, ways)
        } catch (_: Exception) {
            null
        }
    }

    internal class RestrictedWay(val rule: Rule, val name: String, val line: List<Point>) {
        val minLat = line.minOf { it.lat }
        val maxLat = line.maxOf { it.lat }
        val minLng = line.minOf { it.lng }
        val maxLng = line.maxOf { it.lng }
    }

    /** Matches route segments against restricted ways and merges them into spans. Pure, so it is unit-tested. */
    internal fun spansFor(points: List<Point>, ways: List<RestrictedWay>): List<Span> {
        if (points.size < 2 || ways.isEmpty()) return emptyList()
        val segCount = points.size - 1
        val rules = arrayOfNulls<Rule>(segCount)
        val names = arrayOfNulls<String>(segCount)
        val padLat = MATCH_M / 111_320.0
        for (i in 0 until segCount) {
            val mid = Point((points[i].lat + points[i + 1].lat) / 2, (points[i].lng + points[i + 1].lng) / 2)
            val padLng = padLat / cos(Math.toRadians(mid.lat)).coerceAtLeast(0.2)
            for (w in ways) {
                if (mid.lat < w.minLat - padLat || mid.lat > w.maxLat + padLat ||
                    mid.lng < w.minLng - padLng || mid.lng > w.maxLng + padLng) continue
                if (minDistanceMeters(mid, w.line) > MATCH_M) continue
                val cur = rules[i]
                // A confirmed tag beats an inferred one; a bridge beats a plain road.
                if (cur == null || (w.rule.confirmed && !cur.confirmed) ||
                    (w.rule.confirmed == cur.confirmed && w.rule.kind == KIND_BRIDGE)) {
                    rules[i] = w.rule
                    names[i] = w.name
                }
            }
        }
        // Close tiny gaps where way boundaries or GPS noise left a few segments unmatched.
        var i = 0
        while (i < segCount) {
            val r = rules[i]
            if (r == null) { i++; continue }
            var j = i + 1
            while (j < segCount && rules[j] == null && j - i <= GAP_FILL_SEGMENTS) j++
            if (j < segCount && rules[j] == r && j > i + 1) {
                for (k in i + 1 until j) { rules[k] = r; names[k] = names[i] }
            }
            i = j.coerceAtLeast(i + 1)
        }
        val out = ArrayList<Span>()
        var start = -1
        for (k in 0..segCount) {
            val r = rules.getOrNull(k)
            val prev = if (start >= 0) rules[start] else null
            if (start >= 0 && r != prev) {
                out += Span(start, k - 1, prev!!.kind, prev.confirmed, names[start].orEmpty(), lengthBetween(points, start, k))
                start = -1
            }
            if (start < 0 && r != null) start = k
        }
        return out.filter { it.lengthM >= MIN_SPAN_M }
    }

    private fun lengthBetween(points: List<Point>, fromIdx: Int, toIdx: Int): Double {
        var d = 0.0
        for (i in fromIdx until toIdx.coerceAtMost(points.lastIndex)) d += distance(points[i], points[i + 1])
        return d
    }

    // ---------------------------------------------------------- live warning

    /**
     * The first restricted stretch that is still ahead of (or under) the rider,
     * if it starts within [maxM] metres along the route. [progressSeg] and
     * [progressPt] are the route-snapped position.
     */
    fun nextAhead(
        spans: List<Span>,
        points: List<Point>,
        progressSeg: Int,
        progressPt: Point,
        maxM: Double = WARN_DISTANCE_M,
    ): Hit? {
        if (spans.isEmpty() || progressSeg < 0 || progressSeg >= points.size - 1) return null
        val span = spans.filter { it.end >= progressSeg }.minByOrNull { it.start } ?: return null
        if (span.start <= progressSeg) return Hit(span, 0.0, inside = true)
        var d = distance(progressPt, points[progressSeg + 1])
        for (i in progressSeg + 1 until span.start) {
            d += distance(points[i], points[i + 1])
            if (d > maxM) return null
        }
        return if (d <= maxM) Hit(span, d, inside = false) else null
    }

    /** Remembers which stretches were already announced, so each is announced once per route. */
    class Tracker {
        private val warned = HashSet<Int>()
        fun reset() = warned.clear()
        fun shouldWarn(hit: Hit): Boolean = warned.add(hit.span.start)
    }

    fun whatText(kind: String): String = when (kind) {
        KIND_BRIDGE -> "flyover or bridge"
        KIND_EXPRESSWAY -> "expressway or highway"
        else -> "road"
    }

    private fun withArticle(w: String) = (if (w.first() in "aeiou") "an " else "a ") + w

    fun warningText(hit: Hit): String {
        val what = whatText(hit.span.kind)
        val verb = if (hit.span.confirmed) "are not allowed" else "may not be allowed"
        return if (hit.inside) {
            "You are on ${withArticle(what)} where bikes $verb. Take the first safe exit."
        } else {
            val m = ((hit.distanceM / 50.0).roundToInt() * 50).coerceAtLeast(50)
            "In $m metres: ${withArticle(what)} where bikes $verb. Avoid taking it."
        }
    }

    /** Short label for route cards, e.g. "Bikes not allowed · 12.4 km". */
    fun routeLabel(spans: List<Span>): String? {
        if (spans.isEmpty()) return null
        val km = spans.sumOf { it.lengthM } / 1000.0
        val confirmed = spans.any { it.confirmed }
        val head = if (confirmed) "Bikes not allowed" else "Bikes may not be allowed"
        val len = if (km >= 1.0) String.format(Locale.US, "%.1f km", km) else "${(km * 1000).roundToInt()} m"
        return "$head · $len"
    }

    // ------------------------------------------------------------- internals

    private val ENDPOINTS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
    )
    private const val MATCH_M = 12.0
    private const val GAP_FILL_SEGMENTS = 3
    private const val MIN_SPAN_M = 60.0
    private const val MAX_QUERY_POINTS = 400

    private fun downsampledCoords(points: List<Point>): String {
        var total = 0.0
        for (i in 0 until points.lastIndex) total += distance(points[i], points[i + 1])
        val spacing = max(250.0, total / MAX_QUERY_POINTS)
        val picked = ArrayList<Point>()
        var last = points.first()
        picked += last
        for (i in 1 until points.lastIndex) {
            if (distance(last, points[i]) >= spacing) { picked += points[i]; last = points[i] }
        }
        picked += points.last()
        return picked.joinToString(",") { String.format(Locale.US, "%.5f,%.5f", it.lat, it.lng) }
    }

    private fun buildQuery(coords: String): String {
        val around = "(around:30,$coords)"
        val names = "expressway|freeway|sea ?link|atal setu|trans ?harbou?r"
        return "[out:json][timeout:40];(" +
            "way[highway~\"^(motorway|motorway_link)\$\"]$around;" +
            "way[motorroad=yes]$around;" +
            "way[highway][~\"^(motorcycle|motor_vehicle|vehicle)\$\"~\"^no\$\"]$around;" +
            "way[highway~\"^(trunk|trunk_link|primary)\$\"][name~\"$names\",i]$around;" +
            ");out tags geom;"
    }

    private fun post(endpoints: List<String>, query: String): String? {
        for (endpoint in endpoints) {
            try {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8_000
                    readTimeout = 45_000
                    doOutput = true
                    setRequestProperty("User-Agent", "MayureshAccessNav/1.0 (bike restriction warnings)")
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                }
                conn.outputStream.use { it.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode in 200..299) {
                    return conn.inputStream.bufferedReader().use { it.readText() }
                }
            } catch (_: Exception) {
                // try the next mirror
            }
        }
        return null
    }

    private fun minDistanceMeters(p: Point, line: List<Point>): Double {
        var best = Double.MAX_VALUE
        for (i in 0 until line.lastIndex) best = min(best, segmentDistance(p, line[i], line[i + 1]))
        return best
    }

    private fun segmentDistance(p: Point, a: Point, b: Point): Double {
        val latScale = 111_320.0
        val lonScale = 111_320.0 * cos(Math.toRadians(p.lat))
        val ax = (a.lng - p.lng) * lonScale
        val ay = (a.lat - p.lat) * latScale
        val bx = (b.lng - p.lng) * lonScale
        val by = (b.lat - p.lat) * latScale
        val dx = bx - ax
        val dy = by - ay
        val den = dx * dx + dy * dy
        val t = if (den < 1e-9) 0.0 else (-(ax * dx + ay * dy) / den).coerceIn(0.0, 1.0)
        return hypot(ax + t * dx, ay + t * dy)
    }

    internal fun distance(a: Point, b: Point): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2).pow(2)
        return 12_742_000.0 * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}
