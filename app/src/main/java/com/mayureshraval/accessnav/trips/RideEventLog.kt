package com.mayureshraval.accessnav.trips

import android.content.Context
import com.mayureshraval.accessnav.util.AppLog
import org.json.JSONObject
import java.io.File

/**
 * Per-trip JSONL log of timestamped replay events (GPS accuracy samples,
 * spoken prompts, reroutes, and RoadSense notes). Stored under
 * filesDir/ride_events/<tripId>.jsonl.
 */
object RideEventLog {
    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "ride_events").apply { mkdirs() }
    private fun file(ctx: Context, tripId: Long) = File(dir(ctx), "$tripId.jsonl")

    fun append(ctx: Context, tripId: Long, event: ReplayEvent) {
        try {
            val o = JSONObject().apply {
                put("at", event.atMs)
                event.lat?.let { put("lat", it) }
                event.lng?.let { put("lng", it) }
                event.speedKmh?.let { put("spd", it) }
                event.accuracyM?.let { put("acc", it.toDouble()) }
                put("kind", event.kind.name)
                if (event.detail.isNotBlank()) put("detail", event.detail)
            }
            file(ctx, tripId).appendText(o.toString() + "\n")
        } catch (e: Exception) {
            AppLog.d("RideReplay", "Could not append replay event: $e")
        }
    }

    fun load(ctx: Context, tripId: Long): List<ReplayEvent> {
        val f = file(ctx, tripId)
        if (!f.exists()) return emptyList()
        return try {
            f.readLines().mapNotNull { line ->
                if (line.isBlank()) return@mapNotNull null
                val o = JSONObject(line)
                ReplayEvent(
                    atMs = o.optLong("at", 0L),
                    lat = if (o.has("lat")) o.getDouble("lat") else null,
                    lng = if (o.has("lng")) o.getDouble("lng") else null,
                    speedKmh = if (o.has("spd")) o.getInt("spd") else null,
                    accuracyM = if (o.has("acc")) o.getDouble("acc").toFloat() else null,
                    kind = ReplayEventKind.fromName(o.optString("kind")),
                    detail = o.optString("detail", ""),
                )
            }.sortedBy { it.atMs }
        } catch (e: Exception) {
            AppLog.d("RideReplay", "Could not read replay events for $tripId: $e")
            emptyList()
        }
    }

    fun delete(ctx: Context, tripId: Long) {
        runCatching { file(ctx, tripId).delete() }
    }
}
