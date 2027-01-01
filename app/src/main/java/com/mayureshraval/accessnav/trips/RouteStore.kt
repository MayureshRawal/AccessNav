package com.mayureshraval.accessnav.trips

import com.mayureshraval.accessnav.roadsense.RideSensor

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import com.mayureshraval.accessnav.service.DashService
import com.mayureshraval.accessnav.util.AppLog
import com.mayureshraval.accessnav.util.Clock
import com.mayureshraval.accessnav.util.Places
import java.io.File

/** Each trip's route as a small text file, routes/<trip id>.txt, one point per line. */
object RouteStore {

    private val thumbs = HashMap<Long, List<RoutePoint>>()

    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "routes").apply { mkdirs() }
    private fun file(ctx: Context, id: Long) = File(dir(ctx), "$id.txt")

    fun has(ctx: Context, id: Long): Boolean = file(ctx, id).let { it.exists() && it.length() > 0 }

    /** The trip's route, trimmed to the ride itself. Reads a file: fine for one trip at a time. */
    fun points(ctx: Context, trip: Trip): List<RoutePoint> {
        val f = file(ctx, trip.id)
        if (!f.exists()) return emptyList()
        return try {
            Route.trim(f.readLines().mapNotNull { Route.decode(it) }, trip.start, trip.end)
        } catch (e: Exception) {
            AppLog.d("Route", "Could not read route ${trip.id}: $e")
            emptyList()
        }
    }

    /** Preserve gaps between merged rides when drawing or exporting the GPS tracks. */
    fun ridePaths(trip: Trip, recorded: List<RoutePoint>): List<List<RoutePoint>> =
        if (trip.legs.isEmpty()) listOf(recorded).filter { it.size >= 2 }
        else trip.legs.map { leg -> recorded.filter { it.at in leg.start..leg.end } }.filter { it.size >= 2 }

    /** A few dozen points for the Trips list, kept in memory once read. */
    fun thumb(ctx: Context, trip: Trip): List<RoutePoint> = synchronized(thumbs) {
        thumbs.getOrPut(trip.id) { Route.thin(points(ctx, trip), 60) }
    }

    fun append(ctx: Context, id: Long, points: List<RoutePoint>) {
        if (points.isEmpty()) return
        try {
            file(ctx, id).appendText(points.joinToString("") { Route.encode(it) + "\n" })
            synchronized(thumbs) { thumbs.remove(id) }
        } catch (e: Exception) {
            AppLog.d("Route", "Could not save route points: $e")
        }
    }

    /** Adds ride [secondId]'s points to the end of ride [firstId]'s, for a merge. */
    fun join(ctx: Context, firstId: Long, secondId: Long) {
        val second = file(ctx, secondId)
        if (!second.exists()) return
        try {
            file(ctx, firstId).appendText(second.readText())
            second.delete()
        } catch (e: Exception) {
            AppLog.d("Route", "Could not join routes: $e")
        }
        synchronized(thumbs) { thumbs.remove(firstId); thumbs.remove(secondId) }
    }

    /**
     * Stage all selected route files before altering any of them. Keep every
     * original until the trip metadata has been saved; restore the first file
     * if that save fails. Missing routes are valid (manually logged rides).
     */
    internal fun joinSelected(ctx: Context, ids: List<Long>, commit: () -> Boolean): Boolean {
        if (ids.size < 2 || ids.distinct().size != ids.size) return false
        val first = file(ctx, ids.first())
        val sources = ids.map { file(ctx, it) }.filter { it.exists() }
        if (sources.isEmpty()) return commit()
        var staged: File? = null
        var original: File? = null
        var installed = false
        var committed = false
        try {
            val temp = File.createTempFile("merge-", ".tmp", dir(ctx))
            staged = temp
            temp.outputStream().buffered().use { out ->
                sources.forEach { source ->
                    source.inputStream().buffered().use { it.copyTo(out) }
                    // Older imported files may not have a final newline.
                    out.write('\n'.code)
                }
            }
            if (first.exists()) {
                val backup = File.createTempFile("merge-original-", ".tmp", dir(ctx))
                original = backup
                first.copyTo(backup, overwrite = true)
            }
            if (!temp.renameTo(first)) return false
            installed = true
            committed = commit()
            if (!committed) return false
            ids.drop(1).forEach { id -> file(ctx, id).delete() }
            return true
        } catch (e: Exception) {
            AppLog.d("Route", "Could not merge selected routes: $e")
            return committed
        } finally {
            staged?.delete()
            var keepOriginal = false
            if (installed && !committed) {
                val backup = original
                if (backup == null) first.delete()
                else if (!backup.renameTo(first)) {
                    keepOriginal = true
                    AppLog.d("Route", "Could not restore original route; recovery copy retained")
                }
            }
            if (!keepOriginal) original?.delete()
            synchronized(thumbs) { ids.forEach { thumbs.remove(it) } }
        }
    }

    /** Splits [mergedId]'s route file back across unmerged [pieces] by timestamp. */
    fun split(ctx: Context, mergedId: Long, pieces: List<Trip>) {
        val f = file(ctx, mergedId)
        if (!f.exists()) return
        try {
            val allPts = f.readLines().mapNotNull { Route.decode(it) }
            val perTrip = pieces.map { t -> t.id to Route.trim(allPts, t.start, t.end) }
            f.delete()
            synchronized(thumbs) { thumbs.remove(mergedId) }
            perTrip.forEach { (id, pts) ->
                if (pts.isNotEmpty()) {
                    file(ctx, id).writeText(pts.joinToString("") { Route.encode(it) + "\n" })
                }
                synchronized(thumbs) { thumbs.remove(id) }
            }
        } catch (e: Exception) {
            AppLog.d("Route", "Could not split merged route: $e")
        }
    }

    fun delete(ctx: Context, id: Long) {
        file(ctx, id).delete()
        synchronized(thumbs) { thumbs.remove(id) }
    }

    /** Removes route files whose trip no longer exists. */
    fun prune(ctx: Context, keep: Set<Long>, recording: Long?) {
        for (f in dir(ctx).listFiles() ?: return) {
            val id = f.nameWithoutExtension.toLongOrNull() ?: continue
            if (id !in keep && id != recording) f.delete()
        }
    }
}

/**
 * Records GPS points while a trip is running, a point every few seconds,
 * with the dash's speed and engine temperature at that moment.
 */
object RouteRecorder {

    private const val FLUSH_EVERY = 15

    private var sensor: RideSensor? = null
    private var tripId: Long? = null
    private var appContext: Context? = null
    private var last: RoutePoint? = null
    private val pending = ArrayList<RoutePoint>()
    private val plan = GpsPlan()
    private var listening: GpsPlan.Mode = GpsPlan.Mode.OFF

    private val listener = LocationListener { loc: Location -> onLocation(loc) }

    /** Fixes since GPS was last switched on: all of them, too rough, kept. */
    private var fixes = 0
    private var rough = 0
    private var kept = 0

    val recordingId: Long? get() = tripId

    /** The newest point kept for the ride being recorded, if any. */
    val lastPoint: RoutePoint? get() = last

    /**
     * Records the route of ride [id], given the latest dash [speedKmh] (null
     * when there's no new reading) and whether the key is on and a Maps route
     * is open. Picks how to get fixes, see [GpsPlan]. Main thread.
     */
    fun update(ctx: Context, id: Long, speedKmh: Int?, keyOn: Boolean, routeOpen: Boolean) {
        if (tripId != id) {
            stop()
            tripId = id
            last = null
            appContext = ctx.applicationContext
            AppLog.d("Route", "Recording the route of ride $id")
        }
        speedKmh?.let { plan.onReading(it) }
        plan.update(Clock.now(), keyOn, routeOpen)
        listen(ctx, plan.mode)
        speedKmh?.let { sensor?.onDashSpeed(it) }
    }

    /** Stops recording and saves what is left. Main thread. */
    fun stop() {
        val ctx = appContext ?: return
        val id = tripId
        listen(ctx, GpsPlan.Mode.OFF)
        plan.update(Clock.now(), keyOn = false, routeOpen = false)
        if (id != null) flush(ctx, id)
        tripId = null
        last = null
    }

    @SuppressLint("MissingPermission")
    private fun listen(ctx: Context, mode: GpsPlan.Mode) {
        if (mode == listening && (mode != GpsPlan.Mode.OFF || sensor == null)) return
        if (mode == GpsPlan.Mode.OFF) {
            sensor?.stop()
            sensor = null
        }
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return
        try {
            lm.removeUpdates(listener)
        } catch (_: Exception) {
        }
        listening = GpsPlan.Mode.OFF
        if (mode == GpsPlan.Mode.OFF) {
            tripId?.let { flush(ctx, it) }
            AppLog.d("Route", "GPS off: $fixes fixes, $kept kept, $rough too rough")
            fixes = 0; rough = 0; kept = 0
            return
        }
        if (!Places.hasForeground(ctx)) return
        try {
            if (mode == GpsPlan.Mode.SHARED) {
                lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 1_000L, Route.MIN_STEP_M.toFloat(), listener, Looper.getMainLooper())
                AppLog.d("Route", "Using the fixes Maps gets")
            } else {
                if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    AppLog.d("Route", "GPS is off, no route for now")
                    return
                }
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, mode.intervalMs, Route.MIN_STEP_M.toFloat(), listener, Looper.getMainLooper())
                AppLog.d("Route", "GPS every ${mode.intervalMs / 1000} s")
                if (last == null) {
                    val cached = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    if (cached != null && Clock.now() - cached.time <= 120_000L) onLocation(cached)
                }
            }
            listening = mode
            val id = tripId ?: return
            val app = ctx.applicationContext
            if (sensor == null) {
                val events = TripLog.active(app)?.takeIf { it.start == id }?.jerks.orEmpty()
                sensor = RideSensor(app, events) { TripLog.onJerk(app, id, it) }
            }
        } catch (e: SecurityException) {
            AppLog.d("Route", "No location permission for the route")
        } catch (e: Exception) {
            AppLog.d("Route", "Could not start the route: $e")
        }
    }

    private fun onLocation(loc: Location) {
        val ctx = appContext ?: return
        val id = tripId ?: return
        sensor?.onLocation(loc)
        fixes++
        if (fixes == 1) {
            val made = if (isMock(loc)) " (made up by a mock location app)" else ""
            AppLog.d("Route", "First GPS fix, ±${loc.accuracy.toInt()} m$made")
        }
        if (!loc.hasAccuracy() || loc.accuracy > 40f) {
            rough++
            return
        }
        val now = Clock.now()
        plan.onFix(now, if (loc.hasSpeed()) loc.speed * 3.6f else null)
        if (listening == GpsPlan.Mode.SLOW && loc.hasSpeed() && loc.speed >= 2.2f &&
            plan.update(now, keyOn = true, routeOpen = false)
        ) {
            val mode = plan.mode
            android.os.Handler(Looper.getMainLooper()).post {
                if (tripId == id && plan.mode == mode) listen(ctx, mode)
            }
        }
        val bike = DashService.liveBike
        val gpsSpeedKmh = if (loc.hasSpeed()) loc.speed * 3.6f else 0f
        val stationary = bike?.speedKmh == 0 && gpsSpeedKmh < 3.5f
        if (stationary && loc.hasAccuracy() && loc.accuracy > 22f) {
            rough++
            return
        }
        val p = RoutePoint(
            lat = loc.latitude,
            lng = loc.longitude,
            at = now,
            // A stale or zero dash reading must not hide clear GPS movement.
            speedKmh = bike?.speedKmh?.takeIf { it > 0 }
                ?: gpsSpeedKmh.takeIf { it >= 3.5f }?.toInt() ?: 0,
        )
        if (!Route.worthKeeping(last, p, stationaryReading = stationary)) return
        last = p
        kept++
        pending += p
        if (kept <= 2 || pending.size >= FLUSH_EVERY) flush(ctx, id)
    }

    @Suppress("DEPRECATION")
    private fun isMock(loc: Location): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= 31) loc.isMock else loc.isFromMockProvider

    private fun flush(ctx: Context, id: Long) {
        if (pending.isEmpty()) return
        val batch = ArrayList(pending)
        pending.clear()
        RouteStore.append(ctx, id, batch)
    }
}
