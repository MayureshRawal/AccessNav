package com.mayureshraval.accessnav.ui

import android.app.AlertDialog
import android.text.InputType
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.mayureshraval.accessnav.protocol.EngineState
import com.mayureshraval.accessnav.trips.Trip
import com.mayureshraval.accessnav.trips.TripFormat
import com.mayureshraval.accessnav.trips.Route
import com.mayureshraval.accessnav.trips.RideHistoryAnalysis
import com.mayureshraval.accessnav.trips.RoutePoint
import com.mayureshraval.accessnav.trips.RouteStore
import com.mayureshraval.accessnav.trips.TripStore
import com.mayureshraval.accessnav.util.Places
import com.mayureshraval.accessnav.util.Prefs

/** One trip: its numbers, and Rename, Star, Share and Delete. */
class TripDetailScreen(host: MainActivity, private val id: Long) : Screen(host) {

    private val title = ui.text("", 20f, Palette.TEXT, Ui.Weight.BOLD).apply {
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val star = ui.text("", 24f, Palette.WARN).apply {
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        setPadding(ui.dp(10), ui.dp(4), ui.dp(4), ui.dp(4))
        setOnClickListener { trip()?.let { TripStore.update(host, it.copy(starred = !it.starred)); render() } }
    }
    private val span = ui.text("", 13f, Palette.MUTED)
    private val distance = android.widget.TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = 52f
        gravity = Gravity.CENTER
        setTextColor(Palette.TEXT)
    }
    private val from = ui.text("", 13f, Palette.MUTED).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val to = ui.text("", 13f, Palette.MUTED).apply {
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = Gravity.END
    }
    private val placesRow = LinearLayout(ui.ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(from, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(ui.text("→", 13f, Palette.MUTED).apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) })
        addView(to, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
    private val grid = ui.vstack(8)
    private val odo = number(16f)

    // Route map: the line, its colour choice and legend, and Open In Google Maps.
    private val routeMap = RouteView(ui.ctx)
    private var route: List<RoutePoint> = emptyList()
    private var savedPaths: List<List<RoutePoint>> = emptyList()
    private var analyzedRoad: List<RideHistoryAnalysis.Observation> = emptyList()
    private val legendLow = ui.text("Slow", 11f, Palette.MUTED)
    private val legendHigh = ui.text("Fast", 11f, Palette.MUTED)
    private val legend = LinearLayout(ui.ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(legendLow)
        addView(View(ui.ctx).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT, RouteView.SPEED_COLORS,
            ).apply { cornerRadius = ui.dp(3).toFloat() }
        }, LinearLayout.LayoutParams(0, ui.dp(5), 1f).apply { setMargins(ui.dp(8), 0, ui.dp(8), 0) })
        addView(legendHigh)
    }
    private val roadLegend = roadMapLegend(ui)
    private val roadStatus = ui.text("No GPS-tagged RoadSense observations for this ride.", 12f, Palette.MUTED)
    private lateinit var modePicker: LinearLayout
    private val routeCard: LinearLayout
    private val routeStatus = ui.text("", 13f, Palette.MUTED)
    private val mapsCard: View

    // Stops: shown for merged trips.
    private val stopsDetail = ui.text("", 12f, Palette.MUTED)
    private val stopsCard: View = ui.listCard(
        ui.row("Stops", null, ui.text("›", 20f, Palette.MUTED)).apply {
            ((getChildAt(0) as? LinearLayout) ?: this).addView(stopsDetail)
            isClickable = true
            isFocusable = true
            setOnClickListener { host.showStops(this@TripDetailScreen.id) }
        },
    )

    // Merge / Unmerge cards
    private val mergeDetail = ui.text("", 12f, Palette.MUTED)
    private val mergeCard: View = ui.listCard(
        ui.row("Merge With Next Ride", null, ui.text("›", 20f, Palette.MUTED)).apply {
            ((getChildAt(0) as? LinearLayout) ?: this).addView(mergeDetail)
            isClickable = true
            isFocusable = true
            setOnClickListener { merge() }
        },
    )
    private val unmergeDetail = ui.text("", 12f, Palette.MUTED)
    private val unmergeCard: View = ui.listCard(
        ui.row("Undo Merge · Split Rides", null, ui.text("›", 20f, Palette.MUTED)).apply {
            ((getChildAt(0) as? LinearLayout) ?: this).addView(unmergeDetail)
            isClickable = true
            isFocusable = true
            setOnClickListener { unmerge() }
        },
    )

    override val view: View

    init {
        val back = ui.text("‹", 30f, Palette.TEXT).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Back to Trips"
            setPadding(ui.dp(4), 0, ui.dp(14), ui.dp(4))
            setOnClickListener { host.showTab(MainActivity.Tab.TRIPS) }
        }
        val header = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(back)
            addView(ui.vstack(2, title, span), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(star)
        }
        val hero = ui.card(
            cap("Distance").apply { gravity = Gravity.CENTER },
            distance,
            placesRow,
            gapDp = 4,
            padDp = 18,
        )
        val odoCard = ui.card(
            LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(cap("Odo"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(odo)
            },
            padDp = 14,
            radiusDp = 16,
        )
        val mapFrame = ExpandedRideMap.preview(ui, routeMap, ::showFullMap)
        modePicker = ui.segmented(RouteView.COLOUR_MODES, RouteView.modeIndex(prefs.routeColours), padDp = 3, fill = true) {
            prefs.routeColours = RouteView.MODE_VALUES[it]
            showRoute()
        }
        val shareImage = ui.button("Share Image", Ui.Btn.SECONDARY, 44) { trip()?.let { ShareSheet(host, it, route).show() } }
        routeCard = ui.card(mapFrame, modePicker, legend, roadLegend, roadStatus, shareImage, gapDp = 10, padDp = 10)
        mapsCard = ui.listCard(
            ui.row("Play on Google Maps", "Smooth turn-by-turn replay with speed slider, 3D & RoadSense", ui.text("›", 20f, Palette.MUTED)).apply {
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val ride = trip() ?: return@setOnClickListener
                    val pts = RouteStore.points(host, ride)
                    if (pts.size < 2) {
                        host.toast("Not enough GPS points for this ride")
                        return@setOnClickListener
                    }
                    val events = com.mayureshraval.accessnav.trips.RideEventLog.load(host, ride.id)
                    host.playTimelineOnMap(TripFormat.title(ride), pts, events, ride.jerks)
                }
            },
            ui.row("Replay Ride", "Playback with GPS accuracy, prompts, reroutes & export", ui.text("›", 20f, Palette.MUTED)).apply {
                isClickable = true
                isFocusable = true
                setOnClickListener { host.showReplay(this@TripDetailScreen.id) }
            },
            ui.row("Open In Google Maps", "Directions through sampled GPS points", ui.text("›", 20f, Palette.MUTED)).apply {
            isClickable = true
            isFocusable = true
            setOnClickListener { openInMaps() }
        }, ui.row("Export recorded route", "KML for Google My Maps", ui.text("›", 20f, Palette.MUTED)).apply {
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val ride = trip() ?: return@setOnClickListener
                val recorded = savedPaths
                TripMapExport.share(host, TripFormat.title(ride), "accessnav-ride") {
                    recorded.asSequence().map { TripFormat.title(ride) to it }
                }
            }
        })
        view = host.page(
            header,
            hero,
            routeCard,
            routeStatus,
            stopsCard,
            grid,
            odoCard,
            mapsCard,
            mergeCard,
            unmergeCard,
            ui.hstack(
                8,
                ui.button("Rename", Ui.Btn.SECONDARY, 48) { rename() },
                ui.button("Delete", Ui.Btn.SECONDARY, 48) { delete() }.apply { setTextColor(Palette.DANGER) },
                ui.button("Share", Ui.Btn.PRIMARY, 48) { share() },
                weighted = true,
            ),
        )
    }

    override fun onShow() = render()

    private fun merge() {
        val t = trip() ?: return
        val next = com.mayureshraval.accessnav.trips.TripMerge.next(t, TripStore.all(host)) ?: return
        val is24 = DateFormat.is24HourFormat(host)
        val gapMin = ((next.start - t.end) / 60_000).coerceAtLeast(0)
        android.app.AlertDialog.Builder(host, host.dialogTheme)
            .setTitle("Merge These Rides?")
            .setMessage(
                "${TripFormat.title(t)}, ${TripFormat.time(t.start, is24)}\n" +
                    "+ ${TripFormat.title(next)}, ${TripFormat.time(next.start, is24)}\n\n" +
                    "They become one trip: distances and riding time are added up, the routes join into one map, " +
                    "and the ${TripFormat.shortDuration(gapMin * 60)} in between counts as a stop. You can undo merge later.",
            )
            .setPositiveButton("Merge") { _, _ ->
                if (TripStore.mergeWithNext(host, t.id) != null) {
                    host.toast("Rides merged")
                    render()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun unmerge() {
        val t = trip() ?: return
        val partsCount = t.legs.size.coerceAtLeast(2)
        android.app.AlertDialog.Builder(host, host.dialogTheme)
            .setTitle("Undo Merge?")
            .setMessage("Split \"${TripFormat.title(t)}\" back into $partsCount separate rides?")
            .setPositiveButton("Split Rides") { _, _ ->
                val restored = TripStore.unmerge(host, t.id)
                if (restored != null) {
                    host.toast("Split into ${restored.size} rides")
                    host.showTab(MainActivity.Tab.TRIPS)
                } else {
                    host.toast("Could not split this trip")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun trip(): Trip? = TripStore.all(host).firstOrNull { it.id == id }

    private fun render() {
        val t = trip() ?: run { host.showTab(MainActivity.Tab.TRIPS); return }
        val is24 = DateFormat.is24HourFormat(host)
        title.text = TripFormat.title(t)
        star.text = if (t.starred) "★" else "☆"
        star.setTextColor(if (t.starred) Palette.WARN else Palette.MUTED)
        star.contentDescription = if (t.starred) "Unstar" else "Star"
        span.text = TripFormat.span(t, is24)
        stopsCard.visibility = if (t.stops > 0 || t.warmUp) View.VISIBLE else View.GONE
        stopsDetail.text = listOfNotNull(
            TripFormat.stops(t),
            if (t.warmUp) "Before moving ${TripFormat.shortDuration(t.warmUpSeconds)}" else null,
            t.stopList.mapIndexed { i, s -> TripFormat.stopName(s, i) }.takeIf { it.isNotEmpty() }?.joinToString(", "),
        ).joinToString(" · ")
        val next = com.mayureshraval.accessnav.trips.TripMerge.next(t, TripStore.all(host))
        mergeCard.visibility = if (next == null) View.GONE else View.VISIBLE
        if (next != null) {
            val gapMin = ((next.start - t.end) / 60_000).coerceAtLeast(0)
            mergeDetail.text = "${TripFormat.title(next)} · ${TripFormat.time(next.start, is24)}, " +
                TripFormat.shortDuration(gapMin * 60) + " later"
        }
        val canUndoMerge = TripStore.canUnmerge(host, t.id)
        unmergeCard.visibility = if (canUndoMerge) View.VISIBLE else View.GONE
        if (canUndoMerge) {
            val count = maxOf(t.legs.size, t.stops + 1)
            unmergeDetail.text = "Split back into $count individual rides"
        }

        val km = TripFormat.distance(t.distanceKm)
        distance.text = km
        distance.post { paintDistance() }
        grid.removeAllViews()
        val cells = listOf(
            "Moving Time" to TripFormat.duration(t.movingSeconds),
            "Signals & Traffic" to TripFormat.duration(t.trafficSeconds),
            "Average Speed" to (t.averageKmh?.let { "${it.toInt()} km/h" } ?: "-"),
            "Top Speed" to "${t.topSpeedKmh} km/h",
        )
        cells.chunked(2).forEach { pair ->
            grid.addView(ui.hstack(8, *pair.map { (k, v) -> cell(k, v) }.toTypedArray(), weighted = true))
        }
        if (t.jerks.isNotEmpty()) {
            val labels = com.mayureshraval.accessnav.roadsense.RoadSenseCorrectionStore.labelsMap(host)
            val corrected = com.mayureshraval.accessnav.roadsense.RoadSenseCorrections.applyCorrections(t.id, t.jerks, labels)
            val spots = com.mayureshraval.accessnav.roadsense.RoadSenseCorrections.findRecurringSpots(TripStore.all(host), labels)
            val counts = corrected.groupingBy { it.condition }.eachCount()
            val summary = counts.entries.joinToString(" · ") { "${it.value} ${it.key.label.lowercase(java.util.Locale.ROOT)}" }
                .ifBlank { "All events marked as false alert" }
            val recurringInRide = corrected.count {
                com.mayureshraval.accessnav.roadsense.RoadSenseCorrections.matchingSpot(it, spots) != null
            }
            val btnLabel = if (recurringInRide > 0) {
                "RoadSense · ${t.jerks.size} observations ($recurringInRide recurring)"
            } else {
                "RoadSense · ${t.jerks.size} observations"
            }
            grid.addView(ui.button(btnLabel, Ui.Btn.SECONDARY) {
                val rows = t.jerks.map { event ->
                    val key = com.mayureshraval.accessnav.roadsense.RoadSenseCorrections.eventKey(t.id, event)
                    val correction = labels[key]
                    val displayLabel = correction?.label ?: event.condition.label
                    val tag = if (correction != null) " [Edited]" else ""
                    val spot = if (correction == com.mayureshraval.accessnav.roadsense.RoadCorrectionLabel.FALSE_ALERT) null
                    else com.mayureshraval.accessnav.roadsense.RoadSenseCorrections.matchingSpot(
                        event.copy(condition = correction?.condition ?: event.condition),
                        spots,
                    )
                    val spotTag = spot?.let { " · Seen on ${it.rideCount} rides" }.orEmpty()
                    String.format(
                        java.util.Locale.US,
                        "%s%s%s · %.1f m/s² · %.0f km/h\n%.5f, %.5f (tap to relabel)",
                        displayLabel, tag, spotTag, event.peak, event.speedKmh, event.lat, event.lng,
                    )
                }
                android.app.AlertDialog.Builder(host, host.dialogTheme)
                    .setTitle("RoadSense observations")
                    .setItems(rows.toTypedArray()) { _, idx ->
                        val chosen = t.jerks[idx]
                        val options = com.mayureshraval.accessnav.roadsense.RoadCorrectionLabel.entries
                        val labelsList = options.map { it.label } + "Clear correction (use auto-detected)"
                        android.app.AlertDialog.Builder(host, host.dialogTheme)
                            .setTitle("Relabel event")
                            .setItems(labelsList.toTypedArray()) { _, optIdx ->
                                val newLabel = options.getOrNull(optIdx)
                                com.mayureshraval.accessnav.roadsense.RoadSenseCorrectionStore.setCorrection(host, t.id, chosen, newLabel)
                                host.toast(if (newLabel != null) "Marked as ${newLabel.label}" else "Correction cleared")
                                render()
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                    .setPositiveButton("Close", null)
                    .show()
            })
            grid.addView(ui.text(summary, 13f, Palette.MUTED))
            val impacts = corrected.filter { it.condition.impact }
            val peak = impacts.maxOfOrNull { it.peak }
            if (peak != null) {
                val rate = if (t.distanceKm > 0) String.format(java.util.Locale.US,
                    " · %.1f impacts/km", impacts.size / t.distanceKm) else ""
                grid.addView(ui.text(String.format(java.util.Locale.US,
                    "Peak impact %.1f m/s²%s", peak, rate), 13f, Palette.MUTED))
            }
        }
        odo.text = "${TripFormat.odo(t.startOdo)} → ${TripFormat.odo(t.endOdo)}"

        val recorded = RouteStore.points(host, t)
        savedPaths = RouteStore.ridePaths(t, recorded)
        analyzedRoad = RideHistoryAnalysis.forRide(savedPaths, t.jerks)
        route = if (recorded.size >= 2) {
            recorded
        } else if (t.startLat != null && t.startLng != null && t.endLat != null && t.endLng != null) {
            listOf(
                com.mayureshraval.accessnav.trips.RoutePoint(t.startLat, t.startLng, t.start, 0, null),
                com.mayureshraval.accessnav.trips.RoutePoint(t.endLat, t.endLng, t.end, 0, null),
            )
        } else {
            recorded
        }
        val has = route.size >= 2
        routeStatus.text = when {
            !has -> "No GPS route was recorded for this ride."
            recorded.size < 2 -> "Only the saved start and end locations are shown."
            else -> ""
        }
        routeStatus.visibility = if (routeStatus.text.isEmpty()) View.GONE else View.VISIBLE
        routeCard.visibility = if (has) View.VISIBLE else View.GONE
        mapsCard.visibility = if (has) View.VISIBLE else View.GONE
        showRoute()

        // Prefer stored place names; if missing or identical (common on short round trips),
        // resolve from the recorded GPS path so start and end show real neighbourhoods.
        var sp = t.startPlace
        var ep = t.endPlace
        applyPlaces(sp, ep)
        if ((sp == null || ep == null || sp == ep) && route.size >= 2) {
            val pts = route
            Thread {
                val (a, b) = Places.routeEnds(host, pts.map { it.lat }, pts.map { it.lng })
                host.runOnUiThread {
                    applyPlaces(a ?: sp, b ?: ep)
                    if ((a != null || b != null) && (a != t.startPlace || b != t.endPlace)) {
                        val cur = trip() ?: return@runOnUiThread
                        TripStore.update(host, cur.copy(
                            startPlace = a ?: cur.startPlace,
                            endPlace = b ?: cur.endPlace,
                        ))
                    }
                }
            }.start()
        }
    }

    private fun showRoute() {
        val t = trip()
        val mode = prefs.routeColours
        val stationary = t != null && Route.isStationary(route, t.distanceKm, t.topSpeedKmh, t.movingSeconds)
        if (!stationary && savedPaths.isNotEmpty()) routeMap.setPaths(savedPaths, mode)
        else routeMap.set(route, mode, stationaryHint = stationary)
        routeMap.roadObservations = analyzedRoad
        val roadMode = mode == Prefs.ROUTE_ROADSENSE
        val hasRoadData = routeMap.roadObservations.isNotEmpty() && !stationary
        roadLegend.visibility = if (roadMode && hasRoadData) View.VISIBLE else View.GONE
        roadStatus.visibility = if (roadMode && !hasRoadData) View.VISIBLE else View.GONE
        legend.visibility = if (!stationary && mode == Prefs.ROUTE_SPEED) View.VISIBLE else View.GONE
        legendLow.text = "Slow"
        legendHigh.text = "Fast"
    }

    private fun showFullMap(satellite: Boolean) {
        val t = trip() ?: return
        ExpandedRideMap.show(host, TripFormat.title(t), savedPaths, analyzedRoad, satellite)
    }

    private fun openInMaps() {
        TripMapExport.openDirections(host, route)
    }

    /** The distance in the accent gradient, like the speed gauge. */

    private fun applyPlaces(sp: String?, ep: String?) {
        when {
            sp != null || ep != null -> {
                placesRow.visibility = View.VISIBLE
                from.text = sp ?: "Unknown"
                to.text = ep ?: "Unknown"
            }
            else -> placesRow.visibility = View.GONE
        }
    }

    private fun paintDistance() {
        val w = distance.paint.measureText(distance.text.toString())
        if (w <= 0f) return
        val start = (distance.width - w) / 2
        distance.paint.shader = android.graphics.LinearGradient(
            start, 0f, start + w, 0f,
            intArrayOf(Palette.ACCENT_MID, Palette.ACCENT_END), null, android.graphics.Shader.TileMode.CLAMP,
        )
        distance.invalidate()
    }

    private fun number(sizeSp: Float) = android.widget.TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = sizeSp
        setTextColor(Palette.TEXT)
        gravity = Gravity.CENTER
    }

    private fun cap(s: String) = ui.caption(s)

    private fun cell(label: String, value: String, color: Int = Palette.TEXT): View =
        ui.vstack(4, cap(label).apply { gravity = Gravity.CENTER }, number(19f).apply { text = value; setTextColor(color) }).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = ui.rounded(Palette.SURFACE, 16, Palette.BORDER)
            setPadding(ui.dp(8), ui.dp(12), ui.dp(8), ui.dp(12))
        }

    private fun rename() {
        val t = trip() ?: return
        val input = EditText(host).apply {
            setText(t.name ?: TripFormat.title(t))
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            filters = arrayOf(android.text.InputFilter.LengthFilter(40))
        }
        val box = LinearLayout(host).apply {
            setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(host, host.dialogTheme)
            .setTitle("Rename Trip")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                TripStore.update(host, t.copy(name = name.ifEmpty { null }))
                render()
            }
            .setNeutralButton("Reset") { _, _ -> TripStore.update(host, t.copy(name = null)); render() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun share() {
        val t = trip() ?: return
        host.shareText(TripFormat.title(t), TripFormat.shareText(t, DateFormat.is24HourFormat(host)))
    }

    private fun delete() {
        val t = trip() ?: return
        AlertDialog.Builder(host, host.dialogTheme)
            .setTitle("Delete Trip?")
            .setMessage(TripFormat.title(t) + " will be removed.")
            .setPositiveButton("Delete") { _, _ ->
                TripStore.delete(host, t.id)
                host.showTab(MainActivity.Tab.TRIPS)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}

/** Share Image: a live preview of the PNG, what goes on it, then Save or Share. */
class ShareSheet(private val host: MainActivity, private val trip: Trip, private val route: List<RoutePoint>) {
    private val ui = host.ui
    private val prefs = host.prefs
    private val preview = android.widget.ImageView(ui.ctx).apply {
        adjustViewBounds = true
        maxHeight = ui.dp(340)
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        contentDescription = "Preview of the image"
    }
    private val statRows = ArrayList<View>()

    private fun options() = ShareImage.Options(
        background = prefs.shareBackground,
        line = prefs.shareLine,
        showStats = prefs.shareShows("stats", true),
        stats = ShareImage.STATS.filter { prefs.shareShows(it.key, it.default) }.map { it.key }.toSet(),
        showName = prefs.shareShows("name", true),
    )

    private fun refresh() {
        val o = options()
        preview.setImageBitmap(ShareImage.render(trip, route, o, scale = 0.4f))
        preview.background = when (o.background) {
            ShareImage.BG_TRANSPARENT -> ui.rounded(android.graphics.Color.rgb(58, 62, 74), 14)
            else -> null
        }
        statRows.forEach { it.alpha = if (o.showStats) 1f else 0.4f }
    }

    fun show() {
        val views = ArrayList<View>()
        views += ui.text("Share Image", 18f, Palette.TEXT, Ui.Weight.BOLD)
        views += preview
        views += ui.sectionLabel("Background")
        // The plain line is white, or black on the Light background, and says so.
        fun plainLabel() = if (prefs.shareBackground == ShareImage.BG_LIGHT) "Black" else "White"
        val lineChoice = ui.segmented(listOf("Accent", "Speed", plainLabel()), prefs.shareLine, fill = true) {
            prefs.shareLine = it
            refresh()
        }
        views += ui.segmented(listOf("Transparent", "Dark", "Light"), prefs.shareBackground, fill = true) {
            prefs.shareBackground = it
            (lineChoice.getChildAt(2) as? TextView)?.apply {
                text = plainLabel()
                contentDescription = plainLabel()
            }
            refresh()
        }
        views += ui.sectionLabel("Line")
        views += lineChoice
        views += ui.sectionLabel("Stats On The Image")
        val rows = ArrayList<View>()
        rows += ui.switchRow("Show Stats", null, prefs.shareShows("stats", true)) {
            prefs.setShareShows("stats", it)
            refresh()
        }
        ShareImage.STATS.forEach { s ->
            val available = ShareImage.value(trip, s.key) != null
            val row = ui.switchRow(s.label, if (available) null else "Not recorded for this ride", prefs.shareShows(s.key, s.default)) {
                prefs.setShareShows(s.key, it)
                refresh()
            }
            row.setPadding(row.paddingLeft + ui.dp(12), row.paddingTop, row.paddingRight, row.paddingBottom)
            statRows += row
            rows += row
        }
        rows += ui.switchRow("Trip Name", "With MAYURESH NAV at the bottom", prefs.shareShows("name", true)) {
            prefs.setShareShows("name", it)
            refresh()
        }
        views += ui.listCard(*rows.toTypedArray())

        lateinit var dialog: android.app.Dialog
        val save = ui.button("Save", Ui.Btn.SECONDARY, 48) {
            val ok = ShareImage.save(host, ShareImage.render(trip, route, options()), "mayuresh-nav-${trip.id}")
            host.toast(if (ok) "Saved to Pictures/Mayuresh Nav" else "Couldn't save the image")
        }
        val share = ui.button("Share", Ui.Btn.PRIMARY, 48) {
            if (!ShareImage.share(host, ShareImage.render(trip, route, options()))) host.toast("Couldn't make the image")
            else dialog.dismiss()
        }
        views += ui.hstack(10, save, share, weighted = true)
        refresh()
        dialog = ui.sheet(*views.toTypedArray())
    }
}
