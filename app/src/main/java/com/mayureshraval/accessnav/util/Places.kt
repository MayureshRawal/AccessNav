package com.mayureshraval.accessnav.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import java.util.Locale
import java.util.concurrent.Executors

/** Where the bike is, for the start and end of a trip. Uses Android's own location and geocoder. */
object Places {

    private val executor = Executors.newSingleThreadExecutor()

    fun hasForeground(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Trips end with the ignition off and the app in the background, so "all the time" is needed. */
    fun hasBackground(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasPermission(ctx: Context): Boolean = hasForeground(ctx) && hasBackground(ctx)

    /** Calls [done] on a background thread with the current position, or null. */
    fun locate(ctx: Context, done: (Double, Double) -> Unit) {
        if (!hasForeground(ctx)) return
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return
        try {
            val provider = when {
                Build.VERSION.SDK_INT >= 31 && lm.hasProvider(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> LocationManager.GPS_PROVIDER
            }
            val fallback = { lastKnown(lm)?.let { done(it.latitude, it.longitude) } }
            if (Build.VERSION.SDK_INT >= 30) {
                lm.getCurrentLocation(provider, null, executor) { loc: Location? ->
                    if (loc != null) done(loc.latitude, loc.longitude) else fallback()
                }
            } else {
                executor.execute { fallback() }
            }
        } catch (e: SecurityException) {
            AppLog.d("Places", "No location permission")
        } catch (e: Exception) {
            AppLog.d("Places", "Location failed: $e")
        }
    }

    @Suppress("MissingPermission")
    private fun lastKnown(lm: LocationManager): Location? = try {
        lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
    } catch (_: Exception) {
        null
    }

    /** A short place name such as "Koramangala" or "MG Road, Indiranagar". Blocking: call off the main thread. */
    @Suppress("DEPRECATION") // The callback form needs Android 13.
    fun name(ctx: Context, lat: Double, lng: Double): String? = try {
        if (!Geocoder.isPresent()) null
        else Geocoder(ctx, Locale.getDefault()).getFromLocation(lat, lng, 6)
            ?.asSequence()
            ?.mapNotNull { a ->
                val feature = a.featureName?.trim()?.takeIf {
                    it.isNotBlank() && !it.matches(Regex("^[0-9]+(?:[-/].*)?$")) &&
                        !it.equals(a.locality, true) && !it.equals(a.subAdminArea, true)
                }
                val premises = a.premises?.trim()?.takeIf { it.isNotBlank() }
                val street = a.thoroughfare?.trim()?.takeIf { it.isNotBlank() }
                val area = a.subLocality?.trim()?.takeIf { it.isNotBlank() }
                    ?: a.neighborhood?.trim()?.takeIf { it.isNotBlank() }
                val locality = a.locality?.trim()?.takeIf { it.isNotBlank() }
                val landmark = premises ?: feature
                when {
                    landmark != null && street != null && !landmark.contains(street, true) ->
                        "$landmark, $street"
                    landmark != null && area != null && !landmark.contains(area, true) ->
                        "$landmark, $area"
                    landmark != null -> landmark
                    street != null && area != null && !street.contains(area, true) &&
                        !area.contains(street, true) -> "$street, $area"
                    street != null -> street
                    area != null -> area
                    locality != null -> locality
                    else -> a.subAdminArea?.takeIf { it.isNotBlank() }
                }
            }
            ?.firstOrNull()
    } catch (e: Exception) {
        AppLog.d("Places", "No place name: $e")
        null
    }
    /**
     * Names for the start and end of a recorded route. Uses the first and last GPS
     * points; if those geocode to the same area (typical short round trip), samples
     * a point a short way into the ride and near the return so the labels differ when
     * the path actually left the neighbourhood.
     */
    fun routeEnds(ctx: Context, lats: List<Double>, lngs: List<Double>): Pair<String?, String?> {
        if (lats.isEmpty() || lats.size != lngs.size) return null to null
        val n = lats.size
        var start = name(ctx, lats.first(), lngs.first())
        var end = name(ctx, lats.last(), lngs.last())
        if (start != null && end != null && start == end && n >= 6) {
            val i1 = (n * 0.18).toInt().coerceIn(1, n - 2)
            val i2 = (n * 0.82).toInt().coerceIn(i1 + 1, n - 2)
            val midStart = name(ctx, lats[i1], lngs[i1])
            val midEnd = name(ctx, lats[i2], lngs[i2])
            if (midStart != null && midStart != start) start = midStart
            if (midEnd != null && midEnd != end) end = midEnd
            // Still identical: keep the shared area on start and leave end as the far sample if any.
            if (start == end && midEnd != null) end = midEnd
            if (start == end && midStart != null) start = midStart
        }
        return start to end
    }


}
