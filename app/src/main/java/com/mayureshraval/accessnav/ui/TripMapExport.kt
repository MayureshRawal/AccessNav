package com.mayureshraval.accessnav.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import com.mayureshraval.accessnav.trips.Route
import com.mayureshraval.accessnav.trips.RouteKml
import com.mayureshraval.accessnav.trips.RoutePoint
import com.mayureshraval.accessnav.trips.RouteStore
import com.mayureshraval.accessnav.trips.Trip
import com.mayureshraval.accessnav.trips.TripFormat
import com.mayureshraval.accessnav.trips.TripStore
import java.io.File
import java.io.Writer
import org.json.JSONArray
import org.json.JSONObject

internal object TripMapExport {
    const val KML_MIME = "application/vnd.google-earth.kml+xml"

    fun openDirections(host: MainActivity, route: List<RoutePoint>) {
        val url = Route.googleMapsUrl(route) ?: return
        try {
            host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: android.content.ActivityNotFoundException) {
            host.toast("No app can open Google Maps links")
        }
    }

    fun choose(host: MainActivity, title: String, filename: String, getTrips: () -> List<Trip>,
        getPoints: (Trip) -> List<RoutePoint>) {
        val ui = host.ui
        lateinit var sheet: android.app.Dialog
        sheet = ui.sheet(ui.title("Export rides"),
            ui.button("Route map · KML", Ui.Btn.SECONDARY, 46) {
                sheet.dismiss()
                share(host, title, filename) {
                    getTrips().asSequence().flatMap { trip ->
                        RouteStore.ridePaths(trip, getPoints(trip)).asSequence().map { TripFormat.title(trip) to it }
                    }
                }
            },
            ui.button("Ride history and GPS samples · JSON", Ui.Btn.SECONDARY, 46) {
                sheet.dismiss()
                writeAndShare(host, title, filename, "json", "application/json", "No rides to export") { out ->
                    val trips = getTrips()
                    out.write("{\"version\":1,\"rides\":[")
                    trips.forEachIndexed { index, trip ->
                        if (index > 0) out.write(",")
                        val points = JSONArray()
                        for (p in getPoints(trip)) {
                            if (p.lat !in -90.0..90.0 || p.lng !in -180.0..180.0) continue
                            points.put(JSONObject().put("at", p.at).put("lat", p.lat).put("lng", p.lng)
                                .put("speedKmh", p.speedKmh).put("engineC", p.engineC ?: JSONObject.NULL))
                        }
                        out.write(TripStore.toJson(trip).put("gpsSamples", points).toString())
                    }
                    out.write("]}")
                    trips.isNotEmpty()
                }
            })
    }

    fun share(host: MainActivity, title: String, filename: String, rides: () -> Sequence<Pair<String, List<RoutePoint>>>) =
        writeAndShare(host, title, filename, "kml", KML_MIME, "No recorded GPS routes to export") {
            RouteKml.write(it, title, rides())
        }

    private fun writeAndShare(host: MainActivity, title: String, filename: String, extension: String,
        mime: String, emptyMessage: String, write: (Writer) -> Boolean) {
        val cache = host.applicationContext.cacheDir
        Thread {
            val file = File(File(cache, "share").apply { mkdirs() }, "$filename-${System.currentTimeMillis()}.$extension")
            val result = runCatching { file.bufferedWriter().use(write) }
            if (result.getOrNull() != true) file.delete()
            host.runOnUiThread {
                if (host.isFinishing || host.isDestroyed) return@runOnUiThread
                when (result.getOrNull()) {
                    true -> {
                        val uri = Uri.Builder().scheme("content").authority(ShareFileProvider.authority(host))
                            .appendPath(file.name).build()
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = mime
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newUri(host.contentResolver, title, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        host.startActivity(Intent.createChooser(send, "Save or share ride export"))
                    }
                    false -> host.toast(emptyMessage)
                    null -> host.toast("Could not export the rides")
                }
            }
        }.start()
    }
}
