package com.mayureshraval.accessnav.ui

import android.text.format.DateFormat
import android.view.ViewGroup
import android.widget.LinearLayout
import com.mayureshraval.accessnav.trips.Route
import com.mayureshraval.accessnav.trips.RouteStore
import com.mayureshraval.accessnav.trips.Trip
import com.mayureshraval.accessnav.trips.TripFormat
import com.mayureshraval.accessnav.trips.TripLog
import com.mayureshraval.accessnav.trips.TripStore
import com.mayureshraval.accessnav.util.Clock
import java.time.Instant
import java.time.ZoneId

internal object TodayTimeline {
    fun show(host: MainActivity) {
        val ui = host.ui
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(Clock.now()).atZone(zone).toLocalDate()
        val midnight = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val tomorrow = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val active = TripLog.active(host)?.toTrip()
        val body = ui.vstack(10, ui.text("Loading today’s rides…", 13f, Palette.MUTED))
        lateinit var dialog: android.app.Dialog
        dialog = ui.sheet(ui.title("Your timeline"), ui.caption("Today"), body,
            ui.button("Close", Ui.Btn.SECONDARY, 44) { dialog.dismiss() })
        val app = host.applicationContext
        Thread {
            val saved = TripStore.all(app)
            val trips = (saved + listOfNotNull(active)).distinctBy { it.id }
                .filter { it.end >= midnight && it.rideStart < tomorrow }.sortedBy { it.rideStart }
            val routes = trips.associate { trip ->
                trip.id to Route.thin(RouteStore.points(app, trip).filter { it.at in midnight until tomorrow }, 450)
            }
            host.runOnUiThread {
                if (!dialog.isShowing || host.isFinishing || host.isDestroyed) return@runOnUiThread
                body.removeAllViews()
                if (trips.isEmpty()) {
                    body.addView(ui.text("No rides recorded today.", 14f, Palette.MUTED))
                    return@runOnUiThread
                }
                val paths = routes.values.filter { it.size >= 2 }
                if (paths.isNotEmpty()) {
                    body.addView(RouteView(ui.ctx, zoomable = true).apply {
                        background = ui.rounded(Palette.INSET, 14)
                        clipToOutline = true
                        setPaths(paths)
                        stops = trips.flatMap { it.stopList }.filter { it.arrive in midnight until tomorrow }
                            .mapNotNull { stop -> stop.lat?.let { lat -> stop.lng?.let { lng -> lat to lng } } }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(215)))
                } else {
                    body.addView(ui.text("No GPS paths were recorded today.", 13f, Palette.MUTED))
                }
                val is24 = DateFormat.is24HourFormat(host)
                var previous: Trip? = null
                for (trip in trips) {
                    val gap = previous?.let { (trip.rideStart - it.end) / 1000 } ?: 0
                    if (gap >= 60) body.addView(ui.caption(TripFormat.duration(gap) + " between rides"))
                    val time = TripFormat.time(maxOf(trip.rideStart, midnight), is24, zone)
                    val end = if (active?.id == trip.id) "In progress" else TripFormat.time(trip.end, is24, zone)
                    val detail = listOfNotNull("$time – $end", TripFormat.distance(trip.distanceKm),
                        "${TripFormat.duration(trip.ridingSeconds)} riding", TripFormat.stops(trip),
                        "No GPS route".takeIf { routes[trip.id].orEmpty().size < 2 }).joinToString(" · ")
                    body.addView(ui.listCard(ui.row(TripFormat.title(trip), detail).apply {
                        if (active?.id != trip.id) {
                            isFocusable = true
                            setOnClickListener {
                                dialog.dismiss()
                                host.showTrip(trip.id)
                            }
                        }
                    }))
                    previous = trip
                }
            }
        }.start()
    }
}
