package com.mayureshraval.accessnav.trips

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.mayureshraval.accessnav.util.AppLog
import com.mayureshraval.accessnav.util.Clock
import com.mayureshraval.accessnav.util.Places
import com.mayureshraval.accessnav.util.Prefs
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** Where the bike was left: the spot where the ignition went off. */
data class Parked(val lat: Double, val lng: Double, val at: Long, val place: String?)

object Parking {

    /** A route point this recent is where the bike stopped. */
    private const val FRESH_MS = 3 * 60_000L

    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    fun get(ctx: Context): Parked? = decode(Prefs(ctx).parkedSpot)

    /**
     * The bike went off. Uses the ride's last GPS point when the route was
     * being recorded; otherwise asks the phone once where it is, which is
     * next to the bike at that moment.
     */
    fun onBikeOff(ctx: Context, atLat: Double? = null, atLng: Double? = null) {
        val app = ctx.applicationContext
        if (!Places.hasForeground(app)) return
        val now = Clock.now()
        val p = RouteRecorder.lastPoint?.takeIf { now - it.at < FRESH_MS }
        if (atLat != null && atLng != null) {
            // Where the dash dropped, not where the phone is now.
            store(app, atLat, atLng, now)
        } else if (p != null) {
            store(app, p.lat, p.lng, now)
        } else {
            Places.locate(app) { lat, lng -> store(app, lat, lng, now) }
        }
    }

    /** A confirmed navigation arrival is stronger evidence than a broad reverse-geocoder locality. */
    fun recordArrival(ctx: Context, lat: Double, lng: Double, placeName: String) {
        val label = placeName.trim().takeIf { it.isNotBlank() } ?: return
        store(ctx.applicationContext, lat, lng, Clock.now(), label)
    }

    /**
     * Explicit rider confirmation when parking in a basement or covered lot
     * where GPS may have dropped out. Falls back to the provided last-reliable
     * coordinates, the latest recorded route point, or the previous parked spot.
     */
    fun markParkedNow(
        ctx: Context,
        label: String? = null,
        fallbackLat: Double? = null,
        fallbackLng: Double? = null,
    ): Parked? {
        val app = ctx.applicationContext
        val now = Clock.now()
        val lastRoute = RouteRecorder.lastPoint
        val prev = get(app)
        val lat = fallbackLat ?: lastRoute?.lat ?: prev?.lat ?: return null
        val lng = fallbackLng ?: lastRoute?.lng ?: prev?.lng ?: return null
        val cleanLabel = label?.trim()?.takeIf { it.isNotBlank() }
        store(app, lat, lng, now, cleanLabel)
        return get(app)
    }

    private fun store(ctx: Context, lat: Double, lng: Double, at: Long, placeHint: String? = null) {
        val app = ctx.applicationContext
        // Persist and publish the coordinates immediately. Reverse geocoding must never
        // delay the parked marker until a network/geocoder request has completed.
        val previous = get(app)
        val nearbyPreviousName = previous?.takeIf {
            it.place != null && distanceMeters(it.lat, it.lng, lat, lng) <= 120.0
        }?.place
        val saved = Parked(lat, lng, at, placeHint ?: nearbyPreviousName)
        Prefs(app).parkedSpot = encode(saved)
        AppLog.d("Parking", "Parked coordinates saved immediately")
        main.post { listeners.forEach { it() } }
        if (saved.place.isNullOrBlank()) resolveNameAsync(app, saved)
    }

    private fun resolveNameAsync(ctx: Context, parked: Parked) {
        Thread {
            val place = Places.name(ctx, parked.lat, parked.lng)
            if (place.isNullOrBlank()) {
                AppLog.d("Parking", "Coordinates saved; nearby landmark name is not available yet")
                return@Thread
            }
            // A newer ignition-off event always wins over an older geocoder response.
            val current = get(ctx) ?: return@Thread
            if (current.at != parked.at || current.lat != parked.lat || current.lng != parked.lng) return@Thread
            Prefs(ctx).parkedSpot = encode(current.copy(place = place))
            AppLog.d("Parking", "Resolved parked location near $place")
            main.post { listeners.forEach { it() } }
        }.start()
    }

    private var lastNameTry = 0L

    /**
     * A parked spot saved without signal has no place name; try again, at
     * most every 5 minutes, e.g. each time the Ride tab shows it.
     */
    fun retryName(ctx: Context) {
        val app = ctx.applicationContext
        val p = get(app) ?: return
        if (!p.place.isNullOrBlank()) return
        val now = Clock.now()
        if (now - lastNameTry < 30_000L) return
        lastNameTry = now
        resolveNameAsync(app, p)
    }

    private fun distanceMeters(aLat: Double, aLng: Double, bLat: Double, bLng: Double): Double {
        val out = FloatArray(1)
        android.location.Location.distanceBetween(aLat, aLng, bLat, bLng, out)
        return out[0].toDouble()
    }

    private fun encode(p: Parked): String =
        String.format(Locale.US, "%.6f;%.6f;%d;%s", p.lat, p.lng, p.at, p.place.orEmpty().replace(";", ","))

    private fun decode(s: String?): Parked? {
        val f = s?.split(';') ?: return null
        if (f.size < 3) return null
        val lat = f[0].toDoubleOrNull() ?: return null
        val lng = f[1].toDoubleOrNull() ?: return null
        val at = f[2].toLongOrNull() ?: return null
        return Parked(lat, lng, at, f.getOrNull(3)?.takeIf { it.isNotBlank() })
    }
}
