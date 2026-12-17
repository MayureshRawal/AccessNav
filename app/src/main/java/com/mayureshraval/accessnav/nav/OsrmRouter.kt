package com.mayureshraval.accessnav.nav

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Zero-cost OpenStreetMap OSRM route fetcher for Minimal Ride HUD so hitting
 * "Go" starts real turn-by-turn directions in-app without leaving the app or
 * spending Google Maps API quota.
 */
object OsrmRouter {

    data class OsrmRoute(
        val distanceMeters: Int,
        val durationSeconds: Int,
        val description: String,
        val points: List<RouteNavigator.LatLngPoint>,
        val steps: List<RouteNavigator.RouteStep>,
    )

    fun fetchRoutes(
        origLat: Double,
        origLng: Double,
        destLat: Double,
        destLng: Double,
        travelMode: Int,
    ): List<OsrmRoute> {
        val profile = when (travelMode) {
            2 -> "foot"
            else -> "driving"
        }
        val urlStr = String.format(
            Locale.US,
            "https://router.project-osrm.org/route/v1/%s/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=polyline&steps=true&alternatives=true",
            profile,
            origLng,
            origLat,
            destLng,
            destLat,
        )
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 7_000
                setRequestProperty("User-Agent", "MayureshAccessNav/1.0")
            }
            if (conn.responseCode !in 200..299) return emptyList()
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            parseResponse(text, travelMode)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun parseResponse(jsonText: String, travelMode: Int): List<OsrmRoute> {
        val root = JSONObject(jsonText)
        if (!root.optString("code").equals("Ok", ignoreCase = true)) return emptyList()
        val routesArr = root.optJSONArray("routes") ?: return emptyList()
        val out = ArrayList<OsrmRoute>(routesArr.length())

        for (i in 0 until minOf(routesArr.length(), 3)) {
            val r = routesArr.optJSONObject(i) ?: continue
            val distM = r.optDouble("distance", 0.0).toInt()
            if (distM <= 0) continue
            var durSec = r.optDouble("duration", 0.0).toInt().coerceAtLeast(60)
            // OSRM car durations can be slightly optimistic for Indian 2-wheeler/walk; adjust gently.
            durSec = adjustDurationForMode(distM, durSec, travelMode)

            val geom = r.optString("geometry", "")
            val pts = decodePolyline(geom)
            if (pts.size < 2) continue

            val legs = r.optJSONArray("legs")
            val leg = legs?.optJSONObject(0)
            val summary = leg?.optString("summary", "").orEmpty().trim()
            val stepsJson = leg?.optJSONArray("steps")
            val steps = ArrayList<RouteNavigator.RouteStep>()
            if (stepsJson != null) {
                for (sIdx in 0 until stepsJson.length()) {
                    val st = stepsJson.optJSONObject(sIdx) ?: continue
                    val manObj = st.optJSONObject("maneuver")
                    val type = manObj?.optString("type").orEmpty()
                    val modifier = manObj?.optString("modifier").orEmpty()
                    val exit = manObj?.optInt("exit", 0) ?: 0
                    val streetName = st.optString("name", "").trim()
                    val maneuverCode = mapOsrmManeuver(type, modifier)
                    val instruction = buildInstruction(type, modifier, exit, streetName)
                    val stepDist = st.optDouble("distance", 0.0).toInt()
                    val stepDur = st.optDouble("duration", 0.0).toInt()
                    val sPts = decodePolyline(st.optString("geometry", ""))
                    val locArr = manObj?.optJSONArray("location")
                    val startPt = if (locArr != null && locArr.length() >= 2) {
                        RouteNavigator.LatLngPoint(locArr.getDouble(1), locArr.getDouble(0))
                    } else {
                        sPts.firstOrNull() ?: pts.first()
                    }
                    val endPt = sPts.lastOrNull() ?: startPt
                    steps += RouteNavigator.RouteStep(
                        maneuver = maneuverCode,
                        instruction = instruction,
                        distanceMeters = stepDist,
                        durationSeconds = stepDur,
                        start = startPt,
                        end = endPt,
                        points = if (sPts.size >= 2) sPts else listOf(startPt, endPt),
                        roundaboutExitOrdinal = exit.takeIf { it > 0 && type.lowercase(Locale.US) in setOf("roundabout", "rotary", "roundabout turn") },
                    )
                }
            }
            out += OsrmRoute(distM, durSec, summary, pts, steps)
        }
        return out.sortedBy { NearbySearchLogic.routeDirectnessScore(it.durationSeconds, it.distanceMeters) }
    }

    fun adjustDurationForMode(distanceMeters: Int, rawDurationSeconds: Int, travelMode: Int): Int {
        return when (travelMode) {
            2 -> ((distanceMeters / 1000.0) / 5.0 * 3600.0).toInt().coerceAtLeast(60)
            1 -> (rawDurationSeconds * 1.15).toInt().coerceAtLeast(60)
            else -> (rawDurationSeconds * 1.10).toInt().coerceAtLeast(60)
        }
    }

    fun mapOsrmManeuver(type: String, modifier: String): String {
        val t = type.lowercase(Locale.US)
        val m = modifier.lowercase(Locale.US)
        if (t == "roundabout" || t == "rotary" || t == "roundabout turn") {
            return if (m.contains("right")) "ROUNDABOUT_RIGHT" else "ROUNDABOUT_LEFT"
        }
        if (t == "off ramp" || t == "on ramp") {
            return if (m.contains("left")) "RAMP_LEFT" else "RAMP_RIGHT"
        }
        if (t == "fork") {
            return if (m.contains("left")) "FORK_LEFT" else "FORK_RIGHT"
        }
        if (t == "merge") return "MERGE"
        return when (m) {
            "left" -> "TURN_LEFT"
            "sharp left" -> "TURN_SHARP_LEFT"
            "slight left" -> "TURN_SLIGHT_LEFT"
            "right" -> "TURN_RIGHT"
            "sharp right" -> "TURN_SHARP_RIGHT"
            "slight right" -> "TURN_SLIGHT_RIGHT"
            "uturn" -> "UTURN_LEFT"
            else -> "STRAIGHT"
        }
    }

    fun buildInstruction(type: String, modifier: String, exit: Int, streetName: String): String {
        val t = type.lowercase(Locale.US)
        val m = modifier.lowercase(Locale.US)
        val target = streetName.takeIf { it.isNotBlank() }?.let { " onto $it" } ?: ""
        return when (t) {
            "arrive" -> "Arrive at destination"
            "depart" -> "Head$target".ifBlank { "Start riding" }
            "roundabout", "rotary", "roundabout turn" -> {
                if (exit > 0) "Take exit $exit at roundabout$target" else "Enter roundabout$target"
            }
            "fork" -> if (m.contains("left")) "Keep left$target" else "Keep right$target"
            "merge" -> "Merge$target"
            "off ramp", "on ramp" -> if (m.contains("left")) "Take ramp left$target" else "Take ramp right$target"
            else -> when (m) {
                "left" -> "Turn left$target"
                "sharp left" -> "Turn sharp left$target"
                "slight left" -> "Keep left$target"
                "right" -> "Turn right$target"
                "sharp right" -> "Turn sharp right$target"
                "slight right" -> "Keep right$target"
                "uturn" -> "Make a U-turn$target"
                else -> if (streetName.isNotBlank()) "Continue on $streetName" else "Continue straight"
            }
        }
    }

    fun decodePolyline(encoded: String): List<RouteNavigator.LatLngPoint> {
        if (encoded.isEmpty()) return emptyList()
        val poly = ArrayList<RouteNavigator.LatLngPoint>()
        var index = 0
        val len = encoded.length
        var lat = 0
        var lng = 0
        while (index < len) {
            var b: Int
            var shift = 0
            var result = 0
            do {
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20 && index < len)
            lat += if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
            shift = 0
            result = 0
            while (index < len) {
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
                if (b < 0x20) break
            }
            lng += if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
            poly.add(RouteNavigator.LatLngPoint(lat / 1e5, lng / 1e5))
        }
        return poly
    }
}
