package com.mayureshraval.accessnav.ui

import android.text.format.DateFormat
import com.mayureshraval.accessnav.trips.Route
import com.mayureshraval.accessnav.trips.ReplayHeader
import com.mayureshraval.accessnav.trips.RideHistoryAnalysis
import com.mayureshraval.accessnav.trips.RouteStore
import com.mayureshraval.accessnav.trips.Trip
import com.mayureshraval.accessnav.trips.TripFormat
import com.mayureshraval.accessnav.trips.TripLog
import com.mayureshraval.accessnav.trips.TripStore
import com.mayureshraval.accessnav.util.Clock
import com.mayureshraval.accessnav.util.Prefs
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.ZoneId

internal object TodayTimeline {
    fun show(host: MainActivity, date: LocalDate? = null) {
        val ui = host.ui
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(Clock.now()).atZone(zone).toLocalDate()
        val day = date ?: today
        val dayLabel = when (day) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> day.format(DateTimeFormatter.ofPattern("d MMM yyyy"))
        }
        val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val nextMidnight = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val active = TripLog.active(host)?.toTrip()
        val body = ui.vstack(10, ui.text("Loading rides…", 13f, Palette.MUTED))
        lateinit var dialog: android.app.Dialog
        dialog = ui.sheet(ui.title("Your timeline"), ui.caption(dayLabel), body,
            ui.button("Close", Ui.Btn.SECONDARY, 44) { dialog.dismiss() })
        val app = host.applicationContext
        Thread {
            val saved = TripStore.all(app)
            val trips = (saved + listOfNotNull(active)).distinctBy { it.id }
                .filter { it.end >= midnight && it.rideStart < nextMidnight }.sortedBy { it.rideStart }
            val routes = trips.associate { trip ->
                trip.id to RouteStore.points(app, trip).filter { it.at in midnight until nextMidnight }
            }
            val ridePaths = trips.flatMap { RouteStore.ridePaths(it, routes.getValue(it.id)) }
            val dayObservations = trips.flatMap { trip ->
                val events = trip.jerks.filter { it.at in midnight until nextMidnight }
                RideHistoryAnalysis.forRide(RouteStore.ridePaths(trip, routes.getValue(trip.id)), events)
            }
            val dateText = day.format(DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.US))
            val dayHeader = ReplayHeader.fromTrips(dateText, midnight, nextMidnight, trips, routes)
            host.runOnUiThread {
                if (!dialog.isShowing || host.isFinishing || host.isDestroyed) return@runOnUiThread
                body.removeAllViews()
                if (trips.isEmpty()) {
                    body.addView(ui.text("No rides recorded for this day.", 14f, Palette.MUTED))
                    return@runOnUiThread
                }
                val paths = ridePaths.map { Route.thin(it, 2_000) }
                val recordedSpeeds = routes.values.asSequence().flatten().map { it.speedKmh }.filter { it > 0 }
                var samples = 0
                var peak = 0
                recordedSpeeds.forEach { speed ->
                    samples++
                    peak = maxOf(peak, speed)
                }
                val speedSummary = if (samples > 0) "$samples moving speed samples · Peak $peak km/h"
                    else "No moving speed samples for this day"
                body.addView(ui.caption(speedSummary))
                if (paths.isNotEmpty()) {
                    val map = RouteView(ui.ctx, zoomable = true).apply {
                        roadObservations = dayObservations
                        onObservationTap = { ExpandedRideMap.showObservations(host, it) }
                    }
                    val roadLegend = roadMapLegend(ui)
                    val modeStatus = ui.caption("")
                    fun showMode(mode: Int) {
                        map.setPaths(paths, mode)
                        val showRoad = mode == Prefs.ROUTE_ROADSENSE
                        roadLegend.visibility = if (showRoad && map.roadObservations.isNotEmpty())
                            android.view.View.VISIBLE else android.view.View.GONE
                        val status = when {
                            showRoad && map.roadObservations.isEmpty() -> "No GPS-tagged RoadSense observations for this day."
                            else -> ""
                        }
                        modeStatus.text = status
                        modeStatus.visibility = if (status.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
                    }
                    body.addView(ExpandedRideMap.preview(ui, map) { satellite ->
                        ExpandedRideMap.show(host, "$dayLabel · full route", ridePaths, dayObservations, satellite)
                    })
                    body.addView(ui.segmented(RouteView.COLOUR_MODES, RouteView.modeIndex(host.prefs.routeColours), padDp = 3, fill = true) {
                        host.prefs.routeColours = RouteView.MODE_VALUES[it]
                        showMode(host.prefs.routeColours)
                    })
                    body.addView(roadLegend)
                    body.addView(modeStatus)
                    showMode(host.prefs.routeColours)
                } else {
                    body.addView(ui.text("No GPS paths were recorded for this day.", 13f, Palette.MUTED))
                }
                val allDayPts = ridePaths.flatten().sortedBy { it.at }
                if (allDayPts.size >= 2) {
                    body.addView(ui.button("▶ Play timeline on Google Maps", Ui.Btn.PRIMARY, 46) {
                        val dayEvents = trips.flatMap { com.mayureshraval.accessnav.trips.RideEventLog.load(app, it.id) }
                            .sortedBy { it.atMs }
                        val dayJerks = trips.flatMap { it.jerks }.sortedBy { it.at }
                        dialog.dismiss()
                        host.playTimelineOnMap("$dayLabel · full timeline", allDayPts, dayEvents, dayJerks, dayHeader, ridePaths)
                    })
                }
                body.addView(ui.button("Export day", Ui.Btn.SECONDARY, 44) {
                    TripMapExport.choose(host, "AccessNav rides · $day", "accessnav-$day",
                        getTrips = { trips }, getPoints = { routes.getValue(it.id) })
                })
                val is24 = DateFormat.is24HourFormat(host)
                var previous: Trip? = null
                for (trip in trips) {
                    val gap = previous?.let { (trip.rideStart - it.end) / 1000 } ?: 0
                    if (gap >= 60) body.addView(ui.caption(TripFormat.duration(gap) + " between rides"))
                    val time = TripFormat.time(maxOf(trip.rideStart, midnight), is24, zone)
                    val end = if (active?.id == trip.id && day == today) "In progress"
                        else TripFormat.time(minOf(trip.end, nextMidnight), is24, zone)
                    val detail = listOfNotNull("$time – $end", TripFormat.distance(trip.distanceKm),
                        "${TripFormat.duration(trip.ridingSeconds)} riding", TripFormat.stops(trip),
                        "No GPS route".takeIf { routes[trip.id].orEmpty().size < 2 }).joinToString(" · ")
                    val card = ui.listCard(ui.row(TripFormat.title(trip), detail).apply {
                        if (active?.id != trip.id) {
                            isFocusable = true
                            setOnClickListener {
                                dialog.dismiss()
                                host.showTrip(trip.id)
                            }
                        }
                    })
                    val recorded = routes[trip.id].orEmpty()
                    if (recorded.size >= 2) {
                        card.addView(ui.hstack(6,
                            ui.button("▶ Play on Maps", Ui.Btn.PRIMARY, 42) {
                                val rideEvents = com.mayureshraval.accessnav.trips.RideEventLog.load(app, trip.id)
                                dialog.dismiss()
                                host.playTimelineOnMap(TripFormat.title(trip), recorded, rideEvents, trip.jerks,
                                    ReplayHeader.fromTrips(dateText, midnight, nextMidnight, listOf(trip), routes),
                                    RouteStore.ridePaths(trip, recorded))
                            },
                            ui.button("Open in Google Maps", Ui.Btn.SECONDARY, 42) {
                                TripMapExport.openDirections(host, recorded)
                            },
                            weighted = true,
                        ))
                    }
                    body.addView(card)
                    previous = trip
                }
            }
        }.start()
    }
}
