package com.mayureshraval.accessnav.roadsense

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.mayureshraval.accessnav.util.AppLog
import com.mayureshraval.accessnav.util.Clock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Local JSON persistence for rider RoadSense event corrections. */
object RoadSenseCorrectionStore {
    private val lock = Any()
    private var cache: MutableMap<String, RoadCorrection>? = null
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    fun all(ctx: Context): List<RoadCorrection> = synchronized(lock) {
        load(ctx).values.sortedByDescending { it.updatedAtMs }
    }

    fun labelsMap(ctx: Context): Map<String, RoadCorrectionLabel> = synchronized(lock) {
        load(ctx).mapValues { it.value.label }
    }

    fun setCorrection(
        ctx: Context,
        tripId: Long,
        event: Jerk,
        label: RoadCorrectionLabel?,
    ) {
        val key = RoadSenseCorrections.eventKey(tripId, event)
        synchronized(lock) {
            val map = load(ctx)
            if (label == null) {
                map.remove(key)
            } else {
                map[key] = RoadCorrection(
                    eventKey = key,
                    lat = event.lat,
                    lng = event.lng,
                    originalCondition = event.condition,
                    label = label,
                    updatedAtMs = Clock.now(),
                )
            }
            save(ctx, map.values)
        }
        main.post { listeners.forEach { it() } }
    }

    fun clearAll(ctx: Context) {
        synchronized(lock) {
            val map = load(ctx)
            map.clear()
            save(ctx, emptyList())
        }
        main.post { listeners.forEach { it() } }
    }

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "roadsense_corrections.json")

    private fun load(ctx: Context): MutableMap<String, RoadCorrection> {
        cache?.let { return it }
        val map = LinkedHashMap<String, RoadCorrection>()
        try {
            val f = file(ctx)
            if (f.exists()) {
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val key = o.optString("key").takeIf { it.isNotBlank() } ?: continue
                    val label = RoadCorrectionLabel.fromCode(o.optString("label")) ?: continue
                    val orig = RoadCondition.entries.firstOrNull { it.name == o.optString("orig") } ?: RoadCondition.JERK
                    map[key] = RoadCorrection(
                        eventKey = key,
                        lat = o.optDouble("lat", 0.0),
                        lng = o.optDouble("lng", 0.0),
                        originalCondition = orig,
                        label = label,
                        updatedAtMs = o.optLong("at", 0L),
                    )
                }
            }
        } catch (e: Exception) {
            AppLog.d("RoadSense", "Could not read corrections: $e")
        }
        cache = map
        return map
    }

    private fun save(ctx: Context, items: Collection<RoadCorrection>) {
        try {
            val arr = JSONArray()
            items.forEach { item ->
                arr.put(JSONObject().apply {
                    put("key", item.eventKey)
                    put("lat", item.lat)
                    put("lng", item.lng)
                    put("orig", item.originalCondition.name)
                    put("label", item.label.code)
                    put("at", item.updatedAtMs)
                })
            }
            val f = file(ctx)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(f)
        } catch (e: Exception) {
            AppLog.d("RoadSense", "Could not save corrections: $e")
        }
    }
}
