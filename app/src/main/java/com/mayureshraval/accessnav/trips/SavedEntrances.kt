package com.mayureshraval.accessnav.trips

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.mayureshraval.accessnav.util.AppLog
import com.mayureshraval.accessnav.util.Clock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** Kind of exact entrance or parking access point saved for a destination. */
enum class EntranceType(val label: String) {
    GATE("Gate"),
    SERVICE_ROAD("Service road"),
    BASEMENT_RAMP("Basement ramp"),
    PARKING_BAY("Parking bay");

    companion object {
        fun fromName(name: String?): EntranceType =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: GATE
    }
}

/** Exact gate, service-road entrance, or basement ramp saved for a destination. */
data class SavedEntrance(
    val id: String,
    val destinationName: String,
    val entranceLabel: String,
    val type: EntranceType,
    val lat: Double,
    val lng: Double,
    val note: String? = null,
    val createdAt: Long,
) {
    val displayTitle: String
        get() = if (entranceLabel.isNotBlank()) "$entranceLabel (${type.label})" else type.label
}

/** Pure Kotlin matching and formatting helpers for saved entrances. */
object SavedEntrances {
    const val DEFAULT_MATCH_RADIUS_M = 350.0

    fun matchForDestination(
        all: List<SavedEntrance>,
        destName: String,
        destLat: Double? = null,
        destLng: Double? = null,
        maxDistMeters: Double = DEFAULT_MATCH_RADIUS_M,
    ): List<SavedEntrance> {
        val needle = destName.trim().lowercase(Locale.US)
        return all.filter { entry ->
            val savedName = entry.destinationName.trim().lowercase(Locale.US)
            val nameMatch = needle.isNotBlank() && savedName.isNotBlank() &&
                (savedName == needle || savedName.contains(needle) || needle.contains(savedName))
            val nearMatch = if (destLat != null && destLng != null) {
                Route.distanceM(entry.lat, entry.lng, destLat, destLng) <= maxDistMeters
            } else {
                false
            }
            nameMatch || nearMatch
        }.sortedWith(
            compareBy<SavedEntrance> { entry ->
                if (destLat != null && destLng != null) Route.distanceM(entry.lat, entry.lng, destLat, destLng)
                else 0.0
            }.thenByDescending { it.createdAt },
        )
    }

    fun newEntry(
        destinationName: String,
        entranceLabel: String,
        type: EntranceType,
        lat: Double,
        lng: Double,
        note: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): SavedEntrance = SavedEntrance(
        id = UUID.randomUUID().toString(),
        destinationName = destinationName.trim(),
        entranceLabel = entranceLabel.trim().ifBlank { type.label },
        type = type,
        lat = lat,
        lng = lng,
        note = note?.trim()?.takeIf { it.isNotBlank() },
        createdAt = nowMs,
    )
}

/** Local JSON persistence for saved destination entrances and parking ramps. */
object SavedEntranceStore {
    private val lock = Any()
    private var cache: MutableList<SavedEntrance>? = null
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    fun all(ctx: Context): List<SavedEntrance> = synchronized(lock) {
        load(ctx).toList()
    }

    fun save(ctx: Context, entry: SavedEntrance) {
        synchronized(lock) {
            val list = load(ctx)
            list.removeAll { it.id == entry.id }
            list.add(0, entry)
            persist(ctx, list)
        }
        main.post { listeners.forEach { it() } }
    }

    fun delete(ctx: Context, id: String) {
        synchronized(lock) {
            val list = load(ctx)
            list.removeAll { it.id == id }
            persist(ctx, list)
        }
        main.post { listeners.forEach { it() } }
    }

    fun findMatches(
        ctx: Context,
        destName: String,
        destLat: Double? = null,
        destLng: Double? = null,
    ): List<SavedEntrance> = SavedEntrances.matchForDestination(all(ctx), destName, destLat, destLng)

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "saved_entrances.json")

    private fun load(ctx: Context): MutableList<SavedEntrance> {
        cache?.let { return it }
        val list = ArrayList<SavedEntrance>()
        try {
            val f = file(ctx)
            if (f.exists()) {
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
                    list += SavedEntrance(
                        id = id,
                        destinationName = o.optString("dest"),
                        entranceLabel = o.optString("label"),
                        type = EntranceType.fromName(o.optString("type")),
                        lat = o.optDouble("lat"),
                        lng = o.optDouble("lng"),
                        note = o.optString("note").takeIf { it.isNotBlank() },
                        createdAt = o.optLong("at", Clock.now()),
                    )
                }
            }
        } catch (e: Exception) {
            AppLog.d("Entrances", "Could not read saved entrances: $e")
        }
        cache = list
        return list
    }

    private fun persist(ctx: Context, list: List<SavedEntrance>) {
        try {
            val arr = JSONArray()
            list.forEach { e ->
                arr.put(JSONObject().apply {
                    put("id", e.id)
                    put("dest", e.destinationName)
                    put("label", e.entranceLabel)
                    put("type", e.type.name)
                    put("lat", e.lat)
                    put("lng", e.lng)
                    e.note?.let { put("note", it) }
                    put("at", e.createdAt)
                })
            }
            val f = file(ctx)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(f)
        } catch (e: Exception) {
            AppLog.d("Entrances", "Could not save entrances: $e")
        }
    }
}
