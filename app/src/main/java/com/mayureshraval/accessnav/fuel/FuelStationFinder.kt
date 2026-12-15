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

    private val cache = HashMap<String, PumpCheckResult>()

    private fun cacheKey(lat: Double, lng: Double): String =
        String.format(Locale.US, "%.2f,%.2f", lat, lng)

    fun checkPumpsWithin40Km(lat: Double, lng: Double): PumpCheckResult {
        val key = cacheKey(lat, lng)
        synchronized(cache) {
            cache[key]?.let { return it }
        }
        val query = String.format(
            Locale.US,
            "[out:json][timeout:10];(node[\"amenity\"=\"fuel\"](around:%d,%.5f,%.5f);way[\"amenity\"=\"fuel\"](around:%d,%.5f,%.5f););out center 15;",
            SEARCH_RADIUS_METERS, lat, lng,
            SEARCH_RADIUS_METERS, lat, lng,
        )
        val endpoints = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
        )
        for (ep in endpoints) {
            val res = queryEndpoint(ep, query, lat, lng)
            if (res.checkSucceeded) {
                synchronized(cache) { cache[key] = res }
                return res
            }
        }
        return PumpCheckResult(checkSucceeded = false, pumpsFound = 0)
    }

    private fun queryEndpoint(endpoint: String, ql: String, refLat: Double, refLng: Double): PumpCheckResult {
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
            parseOverpassResponse(text, refLat, refLng)
        } catch (_: Exception) {
            PumpCheckResult(checkSucceeded = false, pumpsFound = 0)
        }
    }

    fun parseOverpassResponse(jsonText: String, refLat: Double, refLng: Double): PumpCheckResult {
        return try {
            val elements = JSONObject(jsonText).optJSONArray("elements")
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
                if (lat.isNaN() || lng.isNaN()) continue
                val dKm = RouteNavigator.haversineMeters(ref, LatLngPoint(lat, lng)) / 1000.0
                if (dKm <= SEARCH_RADIUS_METERS / 1000.0) {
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
