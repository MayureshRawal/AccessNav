package com.mayureshraval.accessnav.nav

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.cos

/** Stores bounded road geometry for offline display, independently of raster tile servers. */
internal object OfflineStreetMaps {
    data class Bounds(val south: Double, val west: Double, val north: Double, val east: Double) {
        val supported get() = south in -85.0..85.0 && north in -85.0..85.0 &&
            west in -180.0..180.0 && east in -180.0..180.0 &&
            north - south in 0.0001..0.14 && east - west in 0.0001..0.18
    }

    data class Road(val points: List<RoadLevelOverlay.Point>, val priority: Int, val name: String)
    data class Area(val name: String, val bounds: Bounds, val roads: List<Road>, val bytes: Long = 0)

    private fun directory(ctx: Context) = File(ctx.applicationContext.filesDir, "offline_tiles/streets")

    fun around(lat: Double, lng: Double, radiusKm: Double): Bounds {
        val dy = radiusKm / 111
        val dx = dy / cos(Math.toRadians(lat)).coerceAtLeast(0.2)
        return Bounds(lat - dy, lng - dx, lat + dy, lng + dx)
    }

    fun aroundRoute(points: List<Pair<Double, Double>>): Bounds? {
        if (points.size < 2) return null
        val pad = 0.005
        return Bounds(points.minOf { it.first } - pad, points.minOf { it.second } - pad,
            points.maxOf { it.first } + pad, points.maxOf { it.second } + pad).takeIf { it.supported }
    }

    @Synchronized fun download(ctx: Context, name: String, bounds: Bounds): Result<Int> = runCatching {
        require(bounds.supported) { "Choose a smaller offline area" }
        val key = String.format(Locale.US, "%.5f_%.5f_%.5f_%.5f", bounds.south, bounds.west, bounds.north, bounds.east)
        val file = File(directory(ctx).apply { mkdirs() }, "$key.json")
        if (file.exists()) read(file)?.let { return@runCatching it.roads.size }
        val roads = RoadLevelOverlay.fetchOfflineStreets(bounds)
        require(roads.isNotEmpty()) { "Street download unavailable. No coverage was saved." }
        val data = JSONArray()
        for (road in roads) {
            val points = JSONArray()
            road.points.forEach { points.put(it.lat).put(it.lng) }
            data.put(JSONArray().put(road.priority).put(road.name).put(points))
        }
        val payload = JSONObject().put("name", name)
            .put("bounds", JSONArray().put(bounds.south).put(bounds.west).put(bounds.north).put(bounds.east))
            .put("roads", data).toString().toByteArray()
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(payload)
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw e
        }
        roads.size
    }

    fun load(ctx: Context): List<Area> =
        directory(ctx).listFiles()?.filter { it.extension == "json" }
            ?.sortedBy { it.name }?.mapNotNull(::read).orEmpty()

    private fun read(file: File): Area? = runCatching {
        val entry = JSONObject(AtomicFile(file).readFully().toString(Charsets.UTF_8))
        val b = entry.getJSONArray("bounds")
        val bounds = Bounds(b.getDouble(0), b.getDouble(1), b.getDouble(2), b.getDouble(3))
        if (!bounds.supported) return null
        val rows = entry.getJSONArray("roads")
        val roads = (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONArray(i) ?: return@mapNotNull null
            val raw = row.optJSONArray(2) ?: return@mapNotNull null
            val points = (0 until raw.length() - 1 step 2).map { j ->
                RoadLevelOverlay.Point(raw.getDouble(j), raw.getDouble(j + 1))
            }
            if (points.size < 2 || points.any { it.lat !in -90.0..90.0 || it.lng !in -180.0..180.0 }) return@mapNotNull null
            Road(points, row.optInt(0).coerceIn(0, 2), row.optString(1))
        }
        if (roads.isEmpty()) return null
        Area(entry.optString("name"), bounds, roads, file.length())
    }.getOrNull()
}
