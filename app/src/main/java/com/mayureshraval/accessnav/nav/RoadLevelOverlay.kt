package com.mayureshraval.accessnav.nav

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.*

/**
 * Best-effort OSM bridge/tunnel enrichment for a selected route.
 *
 * Queries are made once per route (never per GPS fix). Missing or incomplete OSM
 * tagging is represented as unknown; ordinary roads are never guessed to be
 * elevated from geometry alone.
 */
object RoadLevelOverlay {
    data class Point(val lat: Double, val lng: Double)
    data class Span(val start: Int, val end: Int, val kind: String, val layer: Int)
    data class BridgeDeck(
        val points: List<Point>,
        val layer: Int,
        val onRoute: Boolean,
        val name: String = "",
        val oneWay: Boolean = false,
        val lanes: Int = 0,
        val shape: String = "",
        val connectedStart: Boolean = false,
        val connectedEnd: Boolean = false,
    )
    data class Result(val spans: List<Span>, val bridges: List<BridgeDeck>, val status: String)
    private data class QueryOutcome(val elements: org.json.JSONArray?, val status: String)

    private val flyoverNameRegex = Regex("""\b(?:fly[ -]?over|overpass|viaduct)\b""", RegexOption.IGNORE_CASE)
    private val serviceNameRegex = Regex("""\bservice\b""", RegexOption.IGNORE_CASE)

    private fun parseWayMeta(tags: JSONObject, road: List<Point>): Triple<List<Point>, Boolean, Int> {
        val onewayTag = tags.optString("oneway").trim().lowercase(Locale.US)
        val highwayTag = tags.optString("highway").trim().lowercase(Locale.US)
        val junctionTag = tags.optString("junction").trim().lowercase(Locale.US)
        val oneWay = when (onewayTag) {
            "yes", "1", "true", "-1", "reverse" -> true
            "no", "0", "false" -> false
            else -> highwayTag.endsWith("_link") || junctionTag == "roundabout"
        }
        val directedRoad = if (onewayTag == "-1" || onewayTag == "reverse") road.asReversed() else road
        val lanes = tags.optString("lanes").toIntOrNull()?.coerceIn(0, 12) ?: 0
        return Triple(directedRoad, oneWay, lanes)
    }

    fun fetch(points: List<Point>): List<Span> = fetchWithBridges(points).spans

    fun fetchInBounds(south: Double, west: Double, north: Double, east: Double): Result {
        if (!south.isFinite() || !west.isFinite() || !north.isFinite() || !east.isFinite()) {
            return Result(emptyList(), emptyList(), "invalid viewport bounds")
        }
        var s = min(south, north)
        var n = max(south, north)
        var w = min(west, east)
        var e = max(west, east)
        // Guard against huge continent-sized queries
        if (n - s > 0.12 || e - w > 0.12) {
            return Result(emptyList(), emptyList(), "zoom in closer to load flyovers")
        }
        // Clamp large viewports to a tight ~2.7km box around screen center so Overpass responds fast instead of 504.
        val maxSpan = 0.024
        val cLat = (s + n) * 0.5
        val cLng = (w + e) * 0.5
        if (n - s > maxSpan) {
            s = cLat - maxSpan * 0.5
            n = cLat + maxSpan * 0.5
        }
        if (e - w > maxSpan) {
            w = cLng - maxSpan * 0.5
            e = cLng + maxSpan * 0.5
        }
        return try {
            val bbox = String.format(Locale.US, "%.5f,%.5f,%.5f,%.5f", s, w, n, e)
            val query = "[out:json][timeout:8];(way[highway][bridge]($bbox);" +
                "way[highway][name~\"Flyover|Overpass|Viaduct\",i]($bbox););out tags geom;"
            val outcome = queryRoads(query)
            val elements = outcome.elements
                ?: return Result(emptyList(), emptyList(), "bbox ${outcome.status}")
            val bridges = parseBridges(elements)
            Result(emptyList(), bridges, "ok bbox elems=${elements.length()} bridges=${bridges.size}")
        } catch (ex: Exception) {
            Result(emptyList(), emptyList(), "err=${ex.javaClass.simpleName}: ${ex.message?.take(60)}")
        }
    }

    private fun parseBridges(elements: org.json.JSONArray): List<BridgeDeck> {
        val bridges = ArrayList<BridgeDeck>()
        for (i in 0 until elements.length()) {
            val way = elements.optJSONObject(i) ?: continue
            val tags = way.optJSONObject("tags") ?: continue
            val bridge = tags.optString("bridge").takeIf { it.isNotBlank() && it != "no" }
            val name = tags.optString("name").trim()
            val namedFlyover = name.isNotBlank() &&
                flyoverNameRegex.containsMatchIn(name) &&
                !serviceNameRegex.containsMatchIn(name)
            if (bridge == null && !namedFlyover) continue
            val layer = tags.optString("layer").toIntOrNull() ?: 1
            val geom = way.optJSONArray("geometry") ?: continue
            if (geom.length() < 2) continue
            val road = (0 until geom.length()).mapNotNull { j ->
                geom.optJSONObject(j)?.let { Point(it.optDouble("lat", Double.NaN), it.optDouble("lon", Double.NaN)) }
                    ?.takeIf { it.lat.isFinite() && it.lng.isFinite() }
            }
            if (road.size < 2) continue
            val (directedRoad, oneWay, lanes) = parseWayMeta(tags, road)
            bridges += BridgeDeck(directedRoad, layer, onRoute = false, name = name, oneWay = oneWay, lanes = lanes)
        }
        return bridges
    }

    fun fetchWithBridges(points: List<Point>): Result {
        if (points.size < 2) return Result(emptyList(), emptyList(), "skipped: <2 route pts")
        return try {
            // Give Overpass a corridor along the full route. Drop intermediate
            // points only when they stay close to the line between their neighbours.
            val simplified = simplify(points, 8.0)
            val corridor = simplified.joinToString(",") {
                String.format(Locale.US, "%.6f,%.6f", it.lat, it.lng)
            }
            // 60m corridor catches elevated flyovers running parallel beside service roads
            // (including those tagged by name such as "Manpada Flyover" without bridge=yes).
            val query = "[out:json][timeout:20];(way(around:60,$corridor)[highway][bridge];" +
                "way(around:60,$corridor)[highway][name~\"Flyover|Overpass|Viaduct\",i];" +
                "way(around:24,$corridor)[highway][tunnel];);out tags geom;"
            val outcome = queryRoads(query)
            val elements = outcome.elements
                ?: return Result(emptyList(), emptyList(), "pts=${simplified.size} ${outcome.status}")
            val kinds = arrayOfNulls<String>(points.size - 1)
            val layers = IntArray(points.size - 1)
            val bridges = ArrayList<BridgeDeck>()
            for (e in 0 until elements.length()) {
                val way = elements.optJSONObject(e) ?: continue
                val tags = way.optJSONObject("tags") ?: continue
                val bridge = tags.optString("bridge").takeIf { it.isNotBlank() && it != "no" }
                val name = tags.optString("name").trim()
                val namedFlyover = name.isNotBlank() &&
                    flyoverNameRegex.containsMatchIn(name) &&
                    !serviceNameRegex.containsMatchIn(name)
                val tunnel = tags.optString("tunnel").takeIf { it.isNotBlank() && it != "no" }
                val kind = when {
                    bridge != null || namedFlyover -> "bridge"
                    tunnel != null -> "tunnel"
                    else -> continue
                }
                val layer = tags.optString("layer").toIntOrNull() ?: if (kind == "bridge") 1 else -1
                val geom = way.optJSONArray("geometry") ?: continue
                if (geom.length() < 2) continue
                val road = (0 until geom.length()).mapNotNull { j ->
                    geom.optJSONObject(j)?.let { Point(it.optDouble("lat", Double.NaN), it.optDouble("lon", Double.NaN)) }
                        ?.takeIf { it.lat.isFinite() && it.lng.isFinite() }
                }
                if (road.size < 2) continue
                val minLat = road.minOf { it.lat } - 0.00012
                val maxLat = road.maxOf { it.lat } + 0.00012
                val lonPad = 0.00012 / cos(Math.toRadians(road.first().lat)).coerceAtLeast(0.01)
                val minLon = road.minOf { it.lng } - lonPad
                val maxLon = road.maxOf { it.lng } + lonPad
                var matchedRoute = false
                for (i in 0 until points.lastIndex) {
                    val midLat = (points[i].lat + points[i + 1].lat) * 0.5
                    val midLon = (points[i].lng + points[i + 1].lng) * 0.5
                    if (midLat !in minLat..maxLat || midLon !in minLon..maxLon) continue
                    if (followsRoad(points[i], points[i + 1], road)) {
                        matchedRoute = true
                        if (kinds[i] == null || (kind == "bridge" && kinds[i] != "bridge")) {
                            kinds[i] = kind
                            layers[i] = layer
                        }
                    }
                }
                if (kind == "bridge") {
                    val (directedRoad, oneWay, lanes) = parseWayMeta(tags, road)
                    bridges += BridgeDeck(directedRoad, layer, matchedRoute, name, oneWay, lanes)
                }
            }
            val spans = ArrayList<Span>()
            var start = -1
            var kind: String? = null
            var layer = 0
            for (i in 0..kinds.size) {
                val next = kinds.getOrNull(i)
                if (next != kind || (next != null && layers[i] != layer)) {
                    if (kind != null && start >= 0) spans += Span(start, i - 1, kind, layer)
                    start = if (next == null) -1 else i
                    kind = next
                    layer = if (next == null) 0 else layers[i]
                }
            }
            Result(spans, bridges, "ok pts=${simplified.size} elems=${elements.length()} bridges=${bridges.size} spans=${spans.count { it.kind == "bridge" }}")
        } catch (ex: Exception) {
            Result(emptyList(), emptyList(), "err=${ex.javaClass.simpleName}: ${ex.message?.take(60)}")
        }
    }

    private fun queryRoads(query: String): QueryOutcome {
        val body = ("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray(Charsets.UTF_8)
        val errors = ArrayList<String>()
        val endpoints = listOf(
            "coffee" to "https://overpass.private.coffee/api/interpreter",
            "lz4" to "https://lz4.overpass-api.de/api/interpreter",
            "de" to "https://overpass-api.de/api/interpreter",
            "kumi" to "https://overpass.kumi.systems/api/interpreter",
        )
        for ((host, endpoint) in endpoints) {
            val conn = runCatching { URL(endpoint).openConnection() as HttpURLConnection }.getOrNull() ?: continue
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 3_500
                conn.readTimeout = 9_500
                conn.doOutput = true
                conn.setRequestProperty("User-Agent", "MayureshAccessNav/1.0 (route road levels)")
                conn.setRequestProperty("Accept", "application/json")
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                conn.outputStream.use { it.write(body) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    errors += "$host:http$code"
                    continue
                }
                val raw = conn.inputStream.bufferedReader().use { it.readText() }.trimStart()
                if (!raw.startsWith("{")) {
                    errors += "$host:nonjson(${raw.take(24).replace(Regex("\\s+"), " ")})"
                    continue
                }
                val result = JSONObject(raw)
                if (result.has("remark")) {
                    errors += "$host:remark=${result.optString("remark").take(50)}"
                    continue
                }
                result.optJSONArray("elements")?.let { return QueryOutcome(it, "$host:ok") }
                errors += "$host:no-elements"
            } catch (ex: Exception) {
                errors += "$host:${ex.javaClass.simpleName}"
            } finally {
                conn.disconnect()
            }
        }
        return QueryOutcome(null, if (errors.isEmpty()) "no-endpoint" else errors.joinToString(","))
    }

    private fun simplify(points: List<Point>, tolerance: Double): List<Point> {
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true
        val pending = ArrayDeque<Pair<Int, Int>>()
        pending.add(0 to points.lastIndex)
        while (pending.isNotEmpty()) {
            val (start, end) = pending.removeLast()
            var furthest = -1
            var separation = tolerance
            for (i in start + 1 until end) {
                val d = segmentDistance(points[i], points[start], points[end])
                if (d > separation) {
                    furthest = i
                    separation = d
                }
            }
            if (furthest >= 0) {
                keep[furthest] = true
                pending.add(start to furthest)
                pending.add(furthest to end)
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }

    /** Require sustained close alignment to the tagged way, including its heading. */
    internal fun followsRoad(a: Point, b: Point, road: List<Point>): Boolean {
        val scale = cos(Math.toRadians(a.lat))
        val x = (b.lng - a.lng) * scale
        val y = b.lat - a.lat
        val length = hypot(x, y)
        if (length < 1e-9) return false
        return listOf(0.2, 0.5, 0.8).all { t ->
            val p = Point(a.lat + t * y, a.lng + t * (b.lng - a.lng))
            (0 until road.lastIndex).any { i ->
                val from = road[i]
                val to = road[i + 1]
                val dx = (to.lng - from.lng) * scale
                val dy = to.lat - from.lat
                val other = hypot(dx, dy)
                other > 1e-9 && abs(x * dx + y * dy) >= 0.88 * length * other &&
                    segmentDistance(p, from, to) <= 9.0
            }
        }
    }

    private fun segmentDistance(p: Point, a: Point, b: Point): Double {
        val latScale = 111_320.0
        val lonScale = 111_320.0 * cos(Math.toRadians(p.lat))
        val ax = (a.lng - p.lng) * lonScale
        val ay = (a.lat - p.lat) * latScale
        val bx = (b.lng - p.lng) * lonScale
        val by = (b.lat - p.lat) * latScale
        val dx = bx - ax; val dy = by - ay
        val den = dx * dx + dy * dy
        val t = if (den < 1e-9) 0.0 else (-(ax * dx + ay * dy) / den).coerceIn(0.0, 1.0)
        return hypot(ax + t * dx, ay + t * dy)
    }

    private fun distance(a: Point, b: Point): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2).pow(2)
        return 12_742_000.0 * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}
