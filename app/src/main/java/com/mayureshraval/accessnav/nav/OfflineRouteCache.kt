package com.mayureshraval.accessnav.nav

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.mayureshraval.accessnav.util.AppLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Stores the active route and last reliable GPS fix on disk for offline fallback. */
object OfflineRouteCache {
    private fun routeFile(ctx: Context) = File(ctx.applicationContext.filesDir, "active_route_cache.json")
    private fun fixFile(ctx: Context) = File(ctx.applicationContext.filesDir, "last_reliable_fix.json")

    fun isNetworkAvailable(ctx: Context): Boolean = try {
        val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val net = cm?.activeNetwork
        val caps = net?.let { cm.getNetworkCapabilities(it) }
        caps != null && (
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            )
    } catch (_: Exception) {
        false
    }

    fun saveRoute(ctx: Context, snapshot: CachedRouteSnapshot) {
        try {
            val o = JSONObject().apply {
                put("source","osm")
                put("dest", snapshot.destinationName)
                put("dLat", snapshot.destLat)
                put("dLng", snapshot.destLng)
                put("savedAt", snapshot.savedAtMs)
                snapshot.trafficUpdatedAtMs?.let { put("trafficAt", it) }
                put("pts", JSONArray().apply {
                    snapshot.points.forEach { (lat, lng) ->
                        put(JSONArray().put(lat).put(lng))
                    }
                })
                put("steps", JSONArray().apply {
                    snapshot.steps.forEach { s ->
                        put(JSONObject().apply {
                            put("i", s.instruction)
                            put("m", s.maneuver)
                            put("lat", s.lat)
                            put("lng", s.lng)
                            put("d", s.distanceMeters)
                        })
                    }
                })
            }
            val f = routeFile(ctx)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(f)
        } catch (e: Exception) {
            AppLog.d("OfflineNav", "Could not cache active route: $e")
        }
    }

    fun loadRoute(ctx: Context): CachedRouteSnapshot? = try {
        val f = routeFile(ctx)
        if (!f.exists()) null else {
            val o = JSONObject(f.readText())
            require(o.optString("source")=="osm") { "Legacy route source unknown" }
            val ptsArr = o.optJSONArray("pts") ?: JSONArray()
            val pts = ArrayList<Pair<Double, Double>>(ptsArr.length())
            for (i in 0 until ptsArr.length()) {
                val pair = ptsArr.optJSONArray(i) ?: continue
                if (pair.length() >= 2) pts += pair.optDouble(0) to pair.optDouble(1)
            }
            val stepsArr = o.optJSONArray("steps") ?: JSONArray()
            val steps = ArrayList<CachedTurnStep>(stepsArr.length())
            for (i in 0 until stepsArr.length()) {
                val st = stepsArr.optJSONObject(i) ?: continue
                steps += CachedTurnStep(
                    instruction = st.optString("i"),
                    maneuver = st.optString("m"),
                    lat = st.optDouble("lat"),
                    lng = st.optDouble("lng"),
                    distanceMeters = st.optInt("d", 0),
                )
            }
            CachedRouteSnapshot(
                destinationName = o.optString("dest"),
                destLat = o.optDouble("dLat"),
                destLng = o.optDouble("dLng"),
                points = pts,
                steps = steps,
                savedAtMs = o.optLong("savedAt", 0L),
                trafficUpdatedAtMs = if (o.has("trafficAt")) o.optLong("trafficAt") else null,
            )
        }
    } catch (e: Exception) {
        AppLog.d("OfflineNav", "Could not read cached route: $e")
        null
    }

    fun clearRoute(ctx: Context) {
        runCatching { routeFile(ctx).delete() }
    }

    fun saveReliableFix(ctx: Context, fix: ReliablePosition) {
        try {
            val o = JSONObject().apply {
                put("lat", fix.lat)
                put("lng", fix.lng)
                put("acc", fix.accuracyM.toDouble())
                fix.bearingDeg?.let { put("brg", it.toDouble()) }
                fix.speedMps?.let { put("spd", it.toDouble()) }
                put("at", fix.atMs)
            }
            val f = fixFile(ctx)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(f)
        } catch (_: Exception) {
        }
    }

    fun loadReliableFix(ctx: Context): ReliablePosition? = try {
        val f = fixFile(ctx)
        if (!f.exists()) null else {
            val o = JSONObject(f.readText())
            ReliablePosition(
                lat = o.getDouble("lat"),
                lng = o.getDouble("lng"),
                accuracyM = o.optDouble("acc", 0.0).toFloat(),
                bearingDeg = if (o.has("brg")) o.optDouble("brg").toFloat() else null,
                speedMps = if (o.has("spd")) o.optDouble("spd").toFloat() else null,
                atMs = o.optLong("at", 0L),
            )
        }
    } catch (_: Exception) {
        null
    }
}
