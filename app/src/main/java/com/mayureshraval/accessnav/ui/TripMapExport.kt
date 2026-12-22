package com.mayureshraval.accessnav.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import com.mayureshraval.accessnav.trips.Route
import com.mayureshraval.accessnav.trips.RouteKml
import com.mayureshraval.accessnav.trips.RoutePoint
import java.io.File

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

    fun share(host: MainActivity, title: String, filename: String, rides: () -> Sequence<Pair<String, List<RoutePoint>>>) {
        val cache = host.applicationContext.cacheDir
        Thread {
            val file = File(File(cache, "share").apply { mkdirs() }, "$filename-${System.currentTimeMillis()}.kml")
            val result = runCatching { file.bufferedWriter().use { RouteKml.write(it, title, rides()) } }
            if (result.getOrNull() != true) file.delete()
            host.runOnUiThread {
                if (host.isFinishing || host.isDestroyed) return@runOnUiThread
                when (result.getOrNull()) {
                    true -> {
                        val uri = Uri.Builder().scheme("content").authority(ShareFileProvider.authority(host))
                            .appendPath(file.name).build()
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = KML_MIME
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newUri(host.contentResolver, title, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        host.startActivity(Intent.createChooser(send, "Save or share route file"))
                    }
                    false -> host.toast("No recorded GPS routes to export")
                    null -> host.toast("Could not export the route file")
                }
            }
        }.start()
    }
}
