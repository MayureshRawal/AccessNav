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
    data class Span(val start: Int, val end: Int, val kind: String, val layer: Int, val wayIds: List<Long> = emptyList())
    data class BridgeDeck(
        val points: List<Point>,
        val layer: Int,
        val wayId: Long,
        val nodes: List<Long>,
        val name: String,
        val oneWay: Boolean,
        val lanes: Int,
    )
    data class GroundRoad(val id: Long, val points: List<Point>, val oneWay: Boolean, val priority: Int, val twoWayConfirmed: Boolean)
    data class Result(
        val spans: List<Span>, val bridges: List<BridgeDeck>, val status: String,
        val groundRoads: List<GroundRoad> = emptyList(),
    )
    private data class QueryOutcome(val elements: org.json.JSONArray?, val status: String)

    private val vehicleRoads = setOf(
        "motorway", "trunk", "primary", "secondary", "tertiary",
        "unclassified", "residential", "service", "living_street",
    )
    private val bridgeTypes = setOf(
        "yes", "viaduct", "cantilever", "arch", "trestle", "cable_stayed", "suspension",
        "beam", "girder", "movable", "bascule", "lift", "swing", "drawbridge", "aqueduct",
    )

    private fun isTunnel(tags: JSONObject): Boolean =
        tags.optString("tunnel").trim().lowercase(Locale.US).let { it.isNotEmpty() && it != "no" }

    private fun parseRoad(way: JSONObject): List<Point>? {
        val geometry = way.optJSONArray("geometry") ?: return null
        if (geometry.length() < 2) return null
        return (0 until geometry.length()).map { index ->
            val vertex = geometry.optJSONObject(index) ?: return null
            val lat = vertex.optDouble("lat", Double.NaN)
            val lng = vertex.optDouble("lon", Double.NaN)
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
            Point(lat, lng)
        }
    }

    internal fun parseBridgeWay(way: JSONObject): BridgeDeck? {
        val tags = way.optJSONObject("tags") ?: return null
        val highway = tags.optString("highway").trim().lowercase(Locale.US)
        if (highway.removeSuffix("_link") !in vehicleRoads || isTunnel(tags) ||
            tags.optString("bridge").trim().lowercase(Locale.US) !in bridgeTypes
        ) return null
        val layer = tags.optString("layer").trim().toIntOrNull() ?: 1
        val id = way.optLong("id", 0L)
        if (id <= 0L || layer < 0) return null
        val road = parseRoad(way) ?: return null
        val refs = way.optJSONArray("nodes") ?: return null
        if (refs.length() != road.size) return null
        val nodes = road.indices.map { refs.optLong(it, 0L).takeIf { id -> id > 0L } ?: return null }
        val (directed, oneWay, lanes) = parseWayMeta(tags, road)
        return BridgeDeck(directed, layer, id, if (directed === road) nodes else nodes.asReversed(),
            tags.optString("name").trim(), oneWay, lanes)
    }

    internal fun parseGroundRoad(way: JSONObject): GroundRoad? {
        val tags = way.optJSONObject("tags") ?: return null
        val highway = tags.optString("highway").trim().lowercase(Locale.US)
        val access = tags.optString("motor_vehicle", tags.optString("access")).trim().lowercase(Locale.US)
        val bridge = tags.optString("bridge").trim().lowercase(Locale.US)
        val layer = tags.optString("layer").trim().toIntOrNull() ?: 0
        val id = way.optLong("id", 0L)
        if (id <= 0L || highway.removeSuffix("_link") !in vehicleRoads || layer != 0 ||
            (bridge.isNotEmpty() && bridge != "no") || isTunnel(tags) || access == "no" || access == "private"
        ) return null
        val (points, oneWay) = parseWayMeta(tags, parseRoad(way) ?: return null)
        val priority = when (highway.removeSuffix("_link")) {
            "motorway", "trunk", "primary" -> 2
            "secondary", "tertiary" -> 1
            else -> 0
        }
        val twoWayConfirmed = tags.optString("oneway").trim().lowercase(Locale.US) in setOf("no", "0", "false")
        return GroundRoad(id, points, oneWay, priority, twoWayConfirmed)
    }

    private fun parseWayMeta(tags: JSONObject, road: List<Point>): Triple<List<Point>, Boolean, Int> {
        val onewayTag = tags.optString("oneway").trim().lowercase(Locale.US)
        val highwayTag = tags.optString("highway").trim().lowercase(Locale.US)
        val junctionTag = tags.optString("junction").trim().lowercase(Locale.US)
        val oneWay = when (onewayTag) {
            "yes", "1", "true", "-1", "reverse" -> true
            "no", "0", "false" -> false
            else -> highwayTag == "motorway" || highwayTag == "motorway_link" || junctionTag == "roundabout"
        }
        val directedRoad = if (onewayTag == "-1" || onewayTag == "reverse") road.asReversed() else road
        val lanes = tags.optString("lanes").trim().toIntOrNull()?.coerceIn(0, 12) ?: 0
        return Triple(directedRoad, oneWay, lanes)
    }

    fun fetch(points: List<Point>): List<Span> = fetchWithBridges(points).spans

    fun fetchInBounds(south: Double, west: Double, north: Double, east: Double): Result {
        if (!south.isFinite() || !west.isFinite() || !north.isFinite() || !east.isFinite()) {
            return Result(emptyList(), emptyList(), "invalid viewport bounds")
        }
        if (north - south !in 0.0..0.12 || east - west !in 0.0..0.12) {
            return Result(emptyList(), emptyList(), "zoom in closer to load flyovers")
        }
        return try {
            val bbox = String.format(Locale.US, "%.5f,%.5f,%.5f,%.5f", south, west, north, east)
            val topology = "[out:json][timeout:8];way[highway][bridge]($bbox)->.decks;" +
                "node(w.decks)->.joints;(.decks;way(bn.joints)[highway][bridge];)->.bridges;"
            val withGroundRoads = topology +
                "(.bridges;way(around.decks:22)[highway][!bridge][!tunnel];);out body geom;"
            val initial = queryRoads(withGroundRoads, maxEndpoints = 1)
            val outcome = if (initial.elements != null) initial else queryRoads(topology + ".bridges out body geom;")
            val elements = outcome.elements
                ?: return Result(emptyList(), emptyList(), "bbox ${outcome.status}")
            val ways = (0 until elements.length()).mapNotNull(elements::optJSONObject)
            val bridges = ways.mapNotNull(::parseBridgeWay)
            val ground = ways.asSequence().mapNotNull(::parseGroundRoad).take(500).toList()
            Result(emptyList(), bridges, "ok bbox elems=${elements.length()} bridges=${bridges.size}", ground)
        } catch (ex: Exception) {
            Result(emptyList(), emptyList(), "err=${ex.javaClass.simpleName}: ${ex.message?.take(60)}")
        }
    }

    fun fetchTrafficRoads(south: Double, west: Double, north: Double, east: Double): List<GroundRoad>? {
        val bbox = String.format(Locale.US, "%.5f,%.5f,%.5f,%.5f", south, west, north, east)
        val classes = "motorway|trunk|primary|secondary|tertiary|unclassified|residential|service|living_street"
        val query = """[out:json][timeout:7];way[highway~"^($classes)(_link)?$"][!tunnel]($bbox);out tags geom 2000;"""
        val elements = queryRoads(query, maxEndpoints = 2, preferredEndpoint = "de").elements ?: return null
        return (0 until elements.length()).mapNotNull { index ->
            elements.optJSONObject(index)?.let(::parseGroundRoad)
        }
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
            val query = "[out:json][timeout:20];(way(around:60,$corridor)[highway][bridge];" +
                "way(around:24,$corridor)[highway][tunnel];);out body geom;"
            val outcome = queryRoads(query)
            val elements = outcome.elements
                ?: return Result(emptyList(), emptyList(), "pts=${simplified.size} ${outcome.status}")
            val kinds = arrayOfNulls<String>(points.size - 1)
            val layers = IntArray(points.size - 1)
            val wayIds = LongArray(points.size - 1)
            val bestMatch = DoubleArray(points.size - 1) { Double.POSITIVE_INFINITY }
            val bridges = ArrayList<BridgeDeck>()
            for (e in 0 until elements.length()) {
                val way = elements.optJSONObject(e) ?: continue
                val tags = way.optJSONObject("tags") ?: continue
                val deck = parseBridgeWay(way)
                val kind = when {
                    deck != null -> "bridge"
                    isTunnel(tags) -> "tunnel"
                    else -> continue
                }
                val layer = deck?.layer ?: tags.optString("layer").trim().toIntOrNull() ?: -1
                val road = deck?.points ?: parseRoad(way) ?: continue
                if (deck != null) bridges += deck
                val minLat = road.minOf { it.lat } - 0.00012
                val maxLat = road.maxOf { it.lat } + 0.00012
                val lonPad = 0.00012 / cos(Math.toRadians(road.first().lat)).coerceAtLeast(0.01)
                val minLon = road.minOf { it.lng } - lonPad
                val maxLon = road.maxOf { it.lng } + lonPad
                for (i in 0 until points.lastIndex) {
                    val midLat = (points[i].lat + points[i + 1].lat) * 0.5
                    val midLon = (points[i].lng + points[i + 1].lng) * 0.5
                    if (midLat !in minLat..maxLat || midLon !in minLon..maxLon) continue
                    if (!followsRoad(points[i], points[i + 1], road)) continue
                    val middle = Point(midLat, midLon)
                    val separation = (0 until road.lastIndex).minOf { segmentDistance(middle, road[it], road[it + 1]) }
                    if (separation < bestMatch[i]) {
                        bestMatch[i] = separation
                        kinds[i] = kind
                        layers[i] = layer
                        wayIds[i] = deck?.wayId ?: 0L
                    }
                }
            }
            val spans = ArrayList<Span>()
            var start = -1
            var kind: String? = null
            var layer = 0
            for (i in 0..kinds.size) {
                val next = kinds.getOrNull(i)
                if (next != kind || (next != null && layers[i] != layer)) {
                    if (kind != null && start >= 0) {
                        val ids = if (kind == "bridge") wayIds.slice(start until i) else emptyList()
                        spans += Span(start, i - 1, kind, layer, ids)
                    }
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

    internal fun fetchOfflineStreets(bounds: OfflineStreetMaps.Bounds): List<OfflineStreetMaps.Road> {
        require(bounds.supported)
        val bbox = String.format(Locale.US, "%.5f,%.5f,%.5f,%.5f", bounds.south, bounds.west, bounds.north, bounds.east)
        val roads = "motorway|trunk|primary|secondary|tertiary|residential|unclassified|service|living_street"
        val query = """[out:json][timeout:15][maxsize:67108864];way[highway~"^($roads)(_link)?$"]($bbox);out tags geom;"""
        val response = queryRoads(query, maxEndpoints = 1, preferredEndpoint = "de",
            readTimeoutMs = 22_000, maxChars = 8_000_000).elements ?: return emptyList()
        return (0 until response.length()).mapNotNull { index ->
            val way = response.optJSONObject(index) ?: return@mapNotNull null
            val tags = way.optJSONObject("tags") ?: return@mapNotNull null
            val points = parseRoad(way) ?: return@mapNotNull null
            val priority = when (tags.optString("highway").removeSuffix("_link")) {
                "motorway", "trunk", "primary" -> 2
                "secondary", "tertiary" -> 1
                else -> 0
            }
            OfflineStreetMaps.Road(points, priority, tags.optString("name"))
        }
    }

    private fun queryRoads(query: String, maxEndpoints: Int = 4, preferredEndpoint: String? = null,
        readTimeoutMs: Int = 9_500, maxChars: Int = 12_000_000): QueryOutcome {
        val body = ("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray(Charsets.UTF_8)
        val errors = ArrayList<String>()
        val endpoints = listOf(
            "coffee" to "https://overpass.private.coffee/api/interpreter",
            "lz4" to "https://lz4.overpass-api.de/api/interpreter",
            "de" to "https://overpass-api.de/api/interpreter",
            "kumi" to "https://overpass.kumi.systems/api/interpreter",
        )
        for ((host, endpoint) in endpoints.sortedBy { it.first != preferredEndpoint }.take(maxEndpoints)) {
            val conn = runCatching { URL(endpoint).openConnection() as HttpURLConnection }.getOrNull() ?: continue
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 3_500
                conn.readTimeout = readTimeoutMs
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
                val raw = conn.inputStream.bufferedReader().use { reader ->
                    val result = StringBuilder()
                    val chars = CharArray(8_192)
                    while (true) {
                        val n = reader.read(chars)
                        if (n < 0) break
                        check(result.length + n <= maxChars) { "Map data exceeds the download limit" }
                        result.append(chars, 0, n)
                    }
                    result.toString()
                }.trimStart()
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
