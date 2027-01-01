package com.mayureshraval.accessnav.trips

import com.mayureshraval.accessnav.roadsense.Jerk

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.mayureshraval.accessnav.util.AppLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Saved trips, kept in a JSON file in the app's private storage. */
object TripStore {

    /** Unsaved (not starred) trips beyond this many are dropped, oldest first. */
    private const val MAX_RECENT = 300

    private val lock = Any()
    private var cache: MutableList<Trip>? = null
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    /** Newest first. */
    fun all(ctx: Context): List<Trip> = synchronized(lock) { load(ctx).toList() }

    fun add(ctx: Context, trip: Trip) = change(ctx) { list ->
        list.removeAll { it.id == trip.id }
        list.add(0, trip)
        list.sortByDescending { it.start }
        var recent = 0
        list.removeAll { !it.starred && ++recent > MAX_RECENT }
        RouteStore.prune(ctx, list.map { it.id }.toSet(), RouteRecorder.recordingId)
    }

    fun update(ctx: Context, trip: Trip) = change(ctx) { list ->
        val i = list.indexOfFirst { it.id == trip.id }
        if (i >= 0) list[i] = trip
    }

    /** Reject stale geocoding results after a trip was merged or split, and retain
     * edits made while the lookup was running. */
    internal fun updatePlaceNames(ctx: Context, expected: Trip, start: String?, end: String?, replaceCoarse: Boolean) {
        val changed = synchronized(lock) {
            val list = load(ctx)
            val index = list.indexOfFirst { it.id == expected.id }
            if (index < 0) return@synchronized false
            val current = list[index]
            if (current.end != expected.end || current.distanceKm != expected.distanceKm ||
                current.startLat != expected.startLat || current.startLng != expected.startLng ||
                current.endLat != expected.endLat || current.endLng != expected.endLng) return@synchronized false
            val coarse = replaceCoarse && current.startPlace != null && current.startPlace == current.endPlace
            val next = current.copy(
                startPlace = if (coarse || current.startPlace == null) start ?: current.startPlace else current.startPlace,
                endPlace = if (coarse || current.endPlace == null) end ?: current.endPlace else current.endPlace,
            )
            if (next == current) return@synchronized false
            val replacement = list.toMutableList().apply { this[index] = next }
            if (!save(ctx, replacement)) return@synchronized false
            cache = replacement
            true
        }
        if (changed) main.post { listeners.forEach { it() } }
    }

    /** Joins the ride [firstId] with the one after it, routes included. */
    fun mergeWithNext(ctx: Context, firstId: Long): Trip? {
        val all = all(ctx)
        val a = all.firstOrNull { it.id == firstId } ?: return null
        val b = TripMerge.next(a, all) ?: return null
        return mergeSelected(ctx, setOf(a.id, b.id))
    }

    /** Merge exactly the selected contiguous rides in chronological order, once.
     * The whole selection is revalidated inside the storage lock. */
    fun mergeSelected(ctx: Context, ids: Set<Long>): Trip? {
        val merged = synchronized(lock) {
            val list = load(ctx)
            val parts = TripBulkMerge.parts(list, ids) ?: return@synchronized null
            if (RouteRecorder.recordingId?.let { it in ids } == true) return@synchronized null
            val m = TripBulkMerge.merged(parts)
            val replacement = (list.filterNot { it.id in ids } + m).sortedByDescending { it.start }
            val success = RouteStore.joinSelected(ctx, parts.map { it.id }) {
                if (!saveUnmergeBackup(ctx, m.id, parts)) false
                else if (!save(ctx, replacement)) {
                    restorePreviousMergeBackups(ctx, m.id)
                    false
                } else {
                    cache = replacement.toMutableList()
                    true
                }
            }
            if (success) m else null
        }
        if (merged != null) main.post { listeners.forEach { it() } }
        return merged
    }

    /** True when [id] is a merged trip that can be split back into individual rides. */
    fun canUnmerge(ctx: Context, id: Long): Boolean {
        val t = all(ctx).firstOrNull { it.id == id } ?: return false
        return TripMerge.canUnmerge(t) || loadUnmergeBackup(ctx, id) != null
    }

    /** Splits a merged trip back into its separate pre-merge rides (or leg reconstruction). */
    fun unmerge(ctx: Context, id: Long): List<Trip>? {
        var split: List<Trip>? = null
        change(ctx) { list ->
            val t = list.firstOrNull { it.id == id } ?: return@change
            val restored = loadUnmergeBackup(ctx, id)
                ?: if (TripMerge.canUnmerge(t)) TripMerge.unmerge(t) else null
            if (restored.isNullOrEmpty() || restored.size < 2) return@change
            list.removeAll { it.id == id }
            list.addAll(restored)
            list.sortByDescending { it.start }
            RouteStore.split(ctx, id, restored)
            restorePreviousMergeBackups(ctx, id)
            split = restored
        }
        return split
    }

    fun isZeroParkedTrip(t: Trip): Boolean =
        t.distanceKm <= 0.0 && t.topSpeedKmh == 0 && t.movingSeconds == 0L && t.stops == 0

    fun countZeroTrips(ctx: Context): Int = all(ctx).count { isZeroParkedTrip(it) }

    /**
     * Fixes old 0 m stationary parked rides: deletes noisy GPS jitter route files for all 0 m trips,
     * and optionally deletes unstarred 0 m empty parked ghost trips. Returns (deletedTrips, clearedRoutes).
     */
    fun cleanZeroTrips(ctx: Context, deleteZeroTrips: Boolean): Pair<Int, Int> {
        var deletedTrips = 0
        var clearedRoutes = 0
        change(ctx) { list ->
            val zeroIds = list.filter { isZeroParkedTrip(it) }
            zeroIds.forEach { z ->
                if (RouteStore.has(ctx, z.id)) {
                    RouteStore.delete(ctx, z.id)
                    clearedRoutes++
                }
            }
            if (deleteZeroTrips) {
                val before = list.size
                list.removeAll { isZeroParkedTrip(it) && !it.starred }
                deletedTrips = before - list.size
            }
        }
        return deletedTrips to clearedRoutes
    }

    fun delete(ctx: Context, id: Long) = change(ctx) { list ->
        list.removeAll { it.id == id }
        RouteStore.delete(ctx, id)
        removeUnmergeBackup(ctx, id)
    }

    /** All-or-none metadata deletion. Remove GPS files only after saving the new list. */
    fun deleteSelected(ctx: Context, ids: Set<Long>): Int {
        if (ids.isEmpty()) return 0
        val count = synchronized(lock) {
            val list = load(ctx)
            if (RouteRecorder.recordingId?.let { it in ids } == true || list.count { it.id in ids } != ids.size) return@synchronized 0
            val replacement = list.filterNot { it.id in ids }
            if (!save(ctx, replacement)) return@synchronized 0
            cache = replacement.toMutableList()
            ids.forEach { id -> runCatching { RouteStore.delete(ctx, id) } }
            removeUnmergeBackups(ctx, ids)
            ids.size
        }
        if (count > 0) main.post { listeners.forEach { it() } }
        return count
    }

    private fun change(ctx: Context, block: (MutableList<Trip>) -> Unit) {
        synchronized(lock) {
            val list = load(ctx)
            block(list)
            save(ctx, list)
        }
        main.post { listeners.forEach { it() } }
    }

    private fun backupFile(ctx: Context) = File(ctx.applicationContext.filesDir, "merge_history.json")

    /** A merge backup also retains any previous merge history of selected rides,
     * so undoing a bulk merge restores those rides AND their individual undo actions. */
    private fun saveUnmergeBackup(ctx: Context, mergedId: Long, parts: List<Trip>): Boolean {
        return try {
            val f = backupFile(ctx)
            val root = if (f.exists()) JSONObject(f.readText()) else JSONObject()
            val arr = JSONArray()
            val previous = JSONObject()
            parts.forEach { t ->
                arr.put(toJson(t))
                root.opt(t.id.toString())?.let { previous.put(t.id.toString(), it) }
                root.remove(t.id.toString())
            }
            root.put(mergedId.toString(), JSONObject().put("parts", arr).put("previous", previous))
            writeAtomically(f, root.toString())
        } catch (e: Exception) {
            AppLog.d("Trips", "Could not save unmerge backup: $e")
            false
        }
    }

    private fun loadUnmergeBackup(ctx: Context, mergedId: Long): List<Trip>? {
        return try {
            val f = backupFile(ctx)
            if (!f.exists()) return null
            val root = JSONObject(f.readText())
            val entry = root.opt(mergedId.toString())
            val arr = when (entry) {
                is JSONArray -> entry // Old releases used a plain array.
                is JSONObject -> entry.optJSONArray("parts")
                else -> null
            } ?: return null
            val out = (0 until arr.length()).mapNotNull { i -> fromJson(arr.getJSONObject(i))?.tidy() }
            out.takeIf { it.size >= 2 }
        } catch (_: Exception) {
            null
        }
    }

    private fun restorePreviousMergeBackups(ctx: Context, mergedId: Long) {
        try {
            val f = backupFile(ctx)
            if (!f.exists()) return
            val root = JSONObject(f.readText())
            val entry = root.remove(mergedId.toString()) as? JSONObject
            val previous = entry?.optJSONObject("previous")
            if (previous != null) previous.keys().forEach { key -> root.put(key, previous.get(key)) }
            writeAtomically(f, root.toString())
        } catch (e: Exception) {
            AppLog.d("Trips", "Could not restore earlier merge history: $e")
        }
    }

    private fun removeUnmergeBackup(ctx: Context, mergedId: Long) = removeUnmergeBackups(ctx, setOf(mergedId))

    private fun removeUnmergeBackups(ctx: Context, ids: Set<Long>) {
        try {
            val f = backupFile(ctx)
            if (!f.exists()) return
            val root = JSONObject(f.readText())
            var changed = false
            ids.forEach { if (root.remove(it.toString()) != null) changed = true }
            if (changed) writeAtomically(f, root.toString())
        } catch (_: Exception) {
        }
    }

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "trips.json")

    private fun load(ctx: Context): MutableList<Trip> {
        cache?.let { return it }
        val list = ArrayList<Trip>()
        try {
            val f = file(ctx)
            if (f.exists()) {
                val arr = JSONArray(f.readText())
                // Tidied as they load, so rides saved earlier read the same way.
                for (i in 0 until arr.length()) fromJson(arr.getJSONObject(i))?.let { list += it.tidy() }
            }
        } catch (e: Exception) {
            AppLog.d("Trips", "Could not read saved trips: $e")
        }
        list.sortByDescending { it.start }
        cache = list
        return list
    }

    private fun writeAtomically(file: File, content: String): Boolean {
        val tmp = File(file.parentFile, file.name + ".tmp")
        return try {
            tmp.writeText(content)
            if (!tmp.renameTo(file)) throw java.io.IOException("Could not replace ${file.name}")
            true
        } catch (e: Exception) {
            AppLog.d("Trips", "Could not save ${file.name}: $e")
            false
        } finally {
            tmp.delete()
        }
    }

    private fun save(ctx: Context, list: List<Trip>): Boolean {
        return try {
            val arr = JSONArray()
            list.forEach { arr.put(toJson(it)) }
            writeAtomically(file(ctx), arr.toString())
        } catch (e: Exception) {
            AppLog.d("Trips", "Could not save trips: $e")
            false
        }
    }

    internal fun toJson(t: Trip) = JSONObject().apply {
        put("start", t.start)
        put("end", t.end)
        put("km", t.distanceKm)
        put("moving", t.movingSeconds)
        put("top", t.topSpeedKmh)
        put("odo0", t.startOdo)
        put("odo1", t.endOdo)
        put("starred", t.starred)
        if (t.jerks.isNotEmpty()) put("jerks", Jerk.encode(t.jerks))
        t.name?.let { put("name", it) }
        t.startLat?.let { put("lat0", it) }
        t.startLng?.let { put("lng0", it) }
        t.endLat?.let { put("lat1", it) }
        t.endLng?.let { put("lng1", it) }
        t.startPlace?.let { put("place0", it) }
        t.endPlace?.let { put("place1", it) }
        t.maxEngineC?.let { put("engMax", it) }
        t.movedAt?.let { put("moved", it) }
        if (t.warmUp) put("warmUp", true)
        t.warmFromC?.let { put("warm0", it) }
        t.warmToC?.let { put("warm1", it) }
        t.avgEngineC?.let { put("engAvg", it) }
        if (t.stops > 0) {
            put("stops", t.stops)
            put("stopSecs", t.stopSeconds)
        }
        if (t.legs.isNotEmpty()) {
            put("legs", org.json.JSONArray().apply {
                t.legs.forEach { l ->
                    put(JSONObject().put("s", l.start).put("e", l.end).put("km", l.distanceKm).put("mv", l.movingSeconds).put("top", l.topSpeedKmh))
                }
            })
            put("stopList", org.json.JSONArray().apply {
                t.stopList.forEach { st ->
                    put(JSONObject().apply {
                        put("a", st.arrive)
                        put("d", st.depart)
                        st.lat?.let { put("lat", it) }
                        st.lng?.let { put("lng", it) }
                        st.place?.let { put("place", it) }
                        if (st.warmUpSeconds > 0) put("warm", st.warmUpSeconds)
                        st.label?.let { put("label", it) }
                    })
                }
            })
        }
    }

    private fun fromJson(o: JSONObject): Trip? = try {
        fun d(k: String) = if (o.has(k)) o.getDouble(k) else null
        fun s(k: String) = if (o.has(k)) o.getString(k) else null
        Trip(
            start = o.getLong("start"),
            end = o.getLong("end"),
            distanceKm = o.getDouble("km"),
            movingSeconds = o.getLong("moving"),
            topSpeedKmh = o.getInt("top"),
            startOdo = o.getInt("odo0"),
            endOdo = o.getInt("odo1"),
            name = s("name"),
            jerks = Jerk.decode(o.optString("jerks")),
            starred = o.optBoolean("starred"),
            startLat = d("lat0"),
            startLng = d("lng0"),
            endLat = d("lat1"),
            endLng = d("lng1"),
            startPlace = s("place0"),
            endPlace = s("place1"),
            maxEngineC = if (o.has("engMax")) o.getInt("engMax") else null,
            avgEngineC = if (o.has("engAvg")) o.getInt("engAvg") else null,
            movedAt = if (o.has("moved")) o.getLong("moved") else null,
            warmUp = o.optBoolean("warmUp"),
            warmFromC = if (o.has("warm0")) o.getInt("warm0") else null,
            warmToC = if (o.has("warm1")) o.getInt("warm1") else null,
            stops = o.optInt("stops", 0),
            stopSeconds = o.optLong("stopSecs", 0L),
            legs = o.optJSONArray("legs")?.let { a ->
                (0 until a.length()).map { i ->
                    val l = a.getJSONObject(i)
                    Leg(l.getLong("s"), l.getLong("e"), l.getDouble("km"), l.getLong("mv"), l.getInt("top"))
                }
            } ?: emptyList(),
            stopList = o.optJSONArray("stopList")?.let { a ->
                (0 until a.length()).map { i ->
                    val st = a.getJSONObject(i)
                    Stop(
                        arrive = st.getLong("a"),
                        depart = st.getLong("d"),
                        lat = if (st.has("lat")) st.getDouble("lat") else null,
                        lng = if (st.has("lng")) st.getDouble("lng") else null,
                        place = if (st.has("place")) st.getString("place") else null,
                        label = if (st.has("label")) st.getString("label") else null,
                        warmUpSeconds = st.optLong("warm", 0L),
                    )
                }
            } ?: emptyList(),
        )
    } catch (e: Exception) {
        null
    }
}
