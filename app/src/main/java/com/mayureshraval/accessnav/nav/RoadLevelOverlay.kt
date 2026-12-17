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

    fun fetch(points: List<Point>): List<Span> {
        if (points.size < 2) return emptyList()
        return try {
            val samples = sampleIndices(points, 140.0, 48)
            if (samples.isEmpty()) return emptyList()
            val clauses = samples.joinToString("") { i ->
                val p = points[i]
                String.format(Locale.US,
                    "way(around:28,%.6f,%.6f)[bridge];way(around:28,%.6f,%.6f)[tunnel];",
                    p.lat, p.lng, p.lat, p.lng)
            }
            val query = "[out:json][timeout:20];($clauses);out tags geom;"
            val conn = (URL("https://overpass-api.de/api/interpreter").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 7_000
                readTimeout = 22_000
                doOutput = true
                setRequestProperty("User-Agent", "MayureshAccessNav/1.0 (route road-level styling)")
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            }
            conn.outputStream.use { it.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return emptyList()
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val elements = JSONObject(body).optJSONArray("elements") ?: return emptyList()
            val kinds = arrayOfNulls<String>(points.size - 1)
            val layers = IntArray(points.size - 1)
            for (e in 0 until elements.length()) {
                val way = elements.optJSONObject(e) ?: continue
                val tags = way.optJSONObject("tags") ?: continue
                val bridge = tags.optString("bridge").takeIf { it.isNotBlank() && it != "no" }
                val tunnel = tags.optString("tunnel").takeIf { it.isNotBlank() && it != "no" }
                val kind = when {
                    bridge != null -> "bridge"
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
                for (i in points.indices.dropLast(1)) {
                    val mid = Point((points[i].lat + points[i + 1].lat) / 2, (points[i].lng + points[i + 1].lng) / 2)
                    val d = minDistanceMeters(mid, road)
                    if (d <= 18.0 && (kinds[i] == null || (kind == "bridge" && kinds[i] != "bridge"))) {
                        kinds[i] = kind
                        layers[i] = layer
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
                    if (kind != null && start >= 0) spans += Span(start, i, kind, layer)
                    start = if (next == null) -1 else i
                    kind = next
                    layer = if (next == null) 0 else layers[i]
                }
            }
            spans
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun sampleIndices(points: List<Point>, spacingM: Double, maxSamples: Int): List<Int> {
        val out = ArrayList<Int>()
        var last = -spacingM
        for (i in points.indices) {
            if (i == 0 || i == points.lastIndex || distance(points[out.lastOrNull() ?: 0], points[i]) >= spacingM) {
                out += i
                if (out.size >= maxSamples) break
            }
        }
        return out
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
