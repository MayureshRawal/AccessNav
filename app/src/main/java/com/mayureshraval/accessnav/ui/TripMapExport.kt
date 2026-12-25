package com.mayureshraval.accessnav.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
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

    data class SaveRequest(val filename: String, val title: String, val mime: String) {
        fun toBundle() = Bundle().apply {
            putString("file", filename)
            putString("title", title)
            putString("mime", mime)
        }

        companion object {
            fun fromBundle(bundle: Bundle) = SaveRequest(
                bundle.getString("file").orEmpty(),
                bundle.getString("title").orEmpty(),
                bundle.getString("mime").orEmpty(),
            )
        }
    }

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
                                .put("speedKmh", p.speedKmh))
                        }
                        val exported = TripStore.toJson(trip)
                        for (field in listOf("engMax", "engAvg", "warm0", "warm1")) exported.remove(field)
                        out.write(exported.put("gpsSamples", points).toString())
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
                    true -> saveExport(host, file, title, mime)
                    false -> host.toast(emptyMessage)
                    null -> host.toast("Could not export the rides")
                }
            }
        }.start()
    }
    private fun saveExport(host: MainActivity, file: File, title: String, mime: String) {
        if (host.createRideExport(SaveRequest(file.name, title, mime))) return
        val uri = Uri.Builder().scheme("content").authority(ShareFileProvider.authority(host))
            .appendPath(file.name).build()
        shareFile(host, title, mime, uri)
    }

    fun finishSave(host: MainActivity, request: SaveRequest, destination: Uri?) {
        if (request.filename.isEmpty() || request.filename.startsWith('.') || request.filename.contains('/')) return
        val app = host.applicationContext
        val file = File(File(app.cacheDir, "share"), request.filename)
        if (destination == null) {
            file.delete()
            return
        }
        val resolver = app.contentResolver
        Thread {
            val copied = runCatching {
                file.inputStream().use { input ->
                    val stream = resolver.openOutputStream(destination, "wt") ?: error("Unable to open document")
                    stream.use { input.copyTo(it) }
                }
            }.isSuccess
            val name = if (copied) runCatching {
                resolver.query(destination, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                    null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() ?: file.name else file.name
            file.delete()
            host.runOnUiThread {
                if (host.isFinishing || host.isDestroyed) return@runOnUiThread
                if (copied) {
                    android.app.AlertDialog.Builder(host, host.dialogTheme)
                        .setTitle("Ride export saved")
                        .setMessage(name)
                        .setNegativeButton("Done", null)
                        .setPositiveButton("Share file") { _, _ -> shareFile(host, request.title, request.mime, destination) }
                        .show()
                } else host.toast("Could not save the ride export")
            }
        }.start()
    }

    private fun shareFile(host: MainActivity, title: String, mime: String, uri: Uri) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(host.contentResolver, title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        host.startActivity(Intent.createChooser(send, "Share ride export"))
    }

}
