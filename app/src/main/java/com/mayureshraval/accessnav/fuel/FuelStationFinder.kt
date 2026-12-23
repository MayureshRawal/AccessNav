package com.mayureshraval.accessnav.fuel

import com.mayureshraval.accessnav.nav.RouteNavigator
import com.mayureshraval.accessnav.nav.RouteNavigator.LatLngPoint
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Checks zero-cost OpenStreetMap Overpass data for fuel pumps within 40 km
 * of the rider's current spot or the predicted <= 2-bar point along a route.
 */
object FuelStationFinder {

    const val SEARCH_RADIUS_METERS = 40_000

    data class PumpCheckResult(
        val checkSucceeded: Boolean,
        val pumpsFound: Int,
        val nearestKm: Double? = null,
        val nearestName: String? = null,
    )

    private data class Cached(val result: PumpCheckResult, val at: Long)
    private val cache = LinkedHashMap<String, Cached>()

    private fun cacheKey(lat: Double, lng: Double): String =
        String.format(Locale.US, "%.4f,%.4f", lat, lng)

    fun checkPumpsWithin40Km(lat: Double, lng: Double): PumpCheckResult {
        val key = cacheKey(lat, lng)
        val now = System.currentTimeMillis()
        synchronized(cache) {
            cache[key]?.takeIf { now - it.at in 0L..300_000L }?.let { return it.result }
        }
        val endpoints = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
        )
        // Search nearest first. Overpass's output limit is in element order, not distance order.
        for (radius in listOf(6_000, 12_000, SEARCH_RADIUS_METERS)) {
            val query = "[out:json][timeout:7];nwr[\"amenity\"=\"fuel\"](around:$radius,$lat,$lng);out center;"
            val res = endpoints.asSequence().map { queryEndpoint(it, query, lat, lng, radius) }
                .firstOrNull { it.checkSucceeded } ?: continue
            if (res.pumpsFound > 0 || radius == SEARCH_RADIUS_METERS) {
                synchronized(cache) {
                    if (cache.size >= 128) cache.remove(cache.keys.first())
                    cache[key] = Cached(res, now)
                }
                return res
            }
        }
        return PumpCheckResult(checkSucceeded = false, pumpsFound = 0)
    }

    private fun queryEndpoint(endpoint: String, ql: String, refLat: Double, refLng: Double, radius: Int): PumpCheckResult {
        return try {
            val body = "data=" + URLEncoder.encode(ql, "UTF-8")
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 6_000
                readTimeout = 7_000
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                setRequestProperty("User-Agent", "MayureshAccessNav/1.0")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) {
                return PumpCheckResult(checkSucceeded = false, pumpsFound = 0)
            }
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            parseOverpassResponse(text, refLat, refLng, radius)
        } catch (_: Exception) {
            PumpCheckResult(checkSucceeded = false, pumpsFound = 0)
        }
    }

    fun parseOverpassResponse(jsonText: String, refLat: Double, refLng: Double, radius: Int = SEARCH_RADIUS_METERS): PumpCheckResult {
        return try {
            val response = JSONObject(jsonText)
            val elements = response.takeUnless { it.has("remark") }?.optJSONArray("elements")
                ?: return PumpCheckResult(checkSucceeded = false, pumpsFound = 0)
            val ref = LatLngPoint(refLat, refLng)
            var count = 0
            var minDistKm: Double? = null
            var minName: String? = null
            for (i in 0 until elements.length()) {
                val el = elements.optJSONObject(i) ?: continue
                val center = el.optJSONObject("center")
                val lat = center?.optDouble("lat", Double.NaN) ?: el.optDouble("lat", Double.NaN)
                val lng = center?.optDouble("lon", Double.NaN) ?: el.optDouble("lon", Double.NaN)
                if (lat !in -90.0..90.0 || lng !in -180.0..180.0) continue
                val dKm = RouteNavigator.haversineMeters(ref, LatLngPoint(lat, lng)) / 1000.0
                if (dKm <= radius / 1000.0) {
                    count++
                    if (minDistKm == null || dKm < minDistKm) {
                        minDistKm = dKm
                        minName = el.optJSONObject("tags")?.optString("name")?.takeIf { it.isNotBlank() }
                    }
                }
            }
            PumpCheckResult(
                checkSucceeded = true,
                pumpsFound = count,
                nearestKm = minDistKm,
                nearestName = minName,
            )
        } catch (_: Exception) {
            PumpCheckResult(checkSucceeded = false, pumpsFound = 0)
        }
    }
}
