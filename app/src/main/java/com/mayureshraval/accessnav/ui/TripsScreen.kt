package com.mayureshraval.accessnav.ui

import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Switch
import com.mayureshraval.accessnav.R
import com.mayureshraval.accessnav.trips.Trip
import com.mayureshraval.accessnav.trips.TripFormat
import com.mayureshraval.accessnav.trips.RouteStore
import com.mayureshraval.accessnav.trips.TripLog
import com.mayureshraval.accessnav.trips.TripStore
import com.mayureshraval.accessnav.util.Places
import java.util.Locale

/** Trips tab: every saved ride, newest first, with a Starred filter. */
class TripsScreen(host: MainActivity) : Screen(host) {

    private var starredOnly = false
    private val monthKm = stat()
    private val monthRides = stat()
    private val monthTime = stat()
    private val monthSummary = ui.text("", 12f, Palette.MUTED, Ui.Weight.MEDIUM).apply { gravity = Gravity.CENTER }
    private val monthCard: LinearLayout
    private val list = ui.vstack(10)
    private val recapTitle = ui.text("", 15f, Palette.TEXT, Ui.Weight.MEDIUM)
    private val recapSub = ui.text("", 12f, Palette.MUTED)
    private var recap: com.mayureshraval.accessnav.trips.MonthRecap? = null
    private val recapCard: LinearLayout = LinearLayout(ui.ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ui.pressable(Palette.SURFACE, 20, Palette.BORDER)
        setPadding(ui.dp(14), ui.dp(12), ui.dp(8), ui.dp(12))
        isClickable = true
        isFocusable = true
        setOnClickListener { recap?.let { RecapSheet(host, it).show() } }
        addView(ui.iconTile(R.drawable.ic_sec_route, 40, 20, Palette.ACCENT_SOFT, Palette.ACCENT_BG, 12),
            LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)).apply { marginEnd = ui.dp(12) })
        addView(ui.vstack(2, recapTitle, recapSub), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(ui.text("Share", 13f, Palette.ACCENT_SOFT, Ui.Weight.MEDIUM))
        addView(ui.text("✕", 15f, Palette.MUTED).apply {
            setPadding(ui.dp(12), ui.dp(8), ui.dp(8), ui.dp(8))
            contentDescription = "Hide this recap"
            isClickable = true
            setOnClickListener {
                prefs.recapDismissed = recap?.month?.toString()
                render()
            }
        })
    }
    private val empty = ui.text("", 14f, Palette.MUTED).apply {
        gravity = Gravity.CENTER
        setPadding(ui.dp(16), ui.dp(32), ui.dp(16), ui.dp(32))
    }
    private val changed: () -> Unit = { render() }

    private val placesRow = ui.switchRow(
        "Start And End Places",
        "Names where each ride starts and ends. Needs location, allowed all the time.",
        prefs.tripPlaces && Places.hasPermission(host),
    ) { on -> setTripPlaces(on) }
    private val placesSwitch = placesRow.getChildAt(placesRow.childCount - 1) as Switch
    private val routeRow = ui.switchRow(
        "Record Route",
        "Saves a GPS point every few seconds while riding, to draw each trip on a map. Needs location, allowed all the time.",
        prefs.recordRoute && Places.hasPermission(host),
    ) { on -> setRecordRoute(on) }
    private val routeSwitch = routeRow.getChildAt(routeRow.childCount - 1) as Switch
    private val zeroSubText = ui.text("", 12f, Palette.MUTED)
    private val zeroRow = ui.row("Clean Up 0 m Parked Rides", "Fix wrong 0 m ghost rides & GPS jitter webs", ui.text("›", 20f, Palette.MUTED)).apply {
        isClickable = true
        isFocusable = true
        setOnClickListener { confirmCleanZeroTrips() }
    }
    private var syncingPlaces = false

    override val view: View

    init {
        monthCard = ui.card(
            cap("This Month").apply { gravity = Gravity.CENTER },
            monthSummary,
            ui.hstack(0, column(monthKm, "km"), column(monthRides, "Rides"), column(monthTime, "Riding"), weighted = true),
            gapDp = 10,
        )
        val header = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(4), 0, 0, 0)
            addView(ui.title("Trips"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(ui.button("+ Log Ride", Ui.Btn.SECONDARY, heightDp = 38) {
                LogRideSheet.show(host) { render() }
            })
        }
        view = host.page(
            header,
            recapCard,
            monthCard,
            ui.button("Your timeline · Today", Ui.Btn.SECONDARY, 44) { TodayTimeline.show(host) },
            ui.button("Export all rides for Google My Maps", Ui.Btn.SECONDARY, 44) {
                val app = host.applicationContext
                TripMapExport.share(host, "AccessNav rides", "accessnav-rides") {
                    TripStore.all(app).asSequence().sortedBy { it.rideStart }.map { trip ->
                        TripFormat.title(trip) to RouteStore.points(app, trip)
                    }
                }
            },
            ui.segmented(listOf("All", "Starred"), 0, fill = true) { starredOnly = it == 1; render() },
            list,
            empty,
            ui.sectionHeader(R.drawable.ic_sec_route, "Trip Settings"),
            ui.listCard(
                ui.switchRow("Record Trips", "Save each ride, ignition on to ignition off", prefs.recordTrips) {
                    prefs.recordTrips = it
                    if (!it) TripLog.stopRecording(host)
                    render()
                },
                ui.switchRow("Skip Short Rides", "Don't save rides under ${(TripLog.SHORT_RIDE_KM * 1000).toInt()} m", prefs.skipShortTrips) {
                    prefs.skipShortTrips = it
                },
                placesRow,
                routeRow,
                zeroRow,
            ),
        )
    }

    private fun confirmCleanZeroTrips() {
        val count = TripStore.countZeroTrips(host)
        if (count == 0) {
            host.toast("No 0 m parked rides to clean")
            return
        }
        android.app.AlertDialog.Builder(host, host.dialogTheme)
            .setTitle("Fix Old 0 m Parked Rides")
            .setMessage("Found $count stationary 0 m ride${if (count == 1) "" else "s"} recorded in parking.\n\nDelete them or clear only their noisy GPS lines?")
            .setPositiveButton("Delete $count Rides") { _, _ ->
                val (del, clr) = TripStore.cleanZeroTrips(host, deleteZeroTrips = true)
                host.toast("Removed $del empty rides & $clr noisy routes")
                render()
            }
            .setNeutralButton("Clear Lines Only") { _, _ ->
                val (_, clr) = TripStore.cleanZeroTrips(host, deleteZeroTrips = false)
                host.toast("Cleared GPS lines on $clr 0 m rides")
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onShow() {
        com.mayureshraval.accessnav.trips.TripLog.retryPlaces(host)
        TripStore.addListener(changed)
        // A ride left open while the app was closed is saved now.
        TripLog.finishIfIdle(host)
        // Location may have been taken away in Android's settings.
        if (!host.askingLocation) {
            showPlaces(prefs.tripPlaces && Places.hasPermission(host))
            showSwitch(routeSwitch, prefs.recordRoute && Places.hasPermission(host))
        }
        render()
    }

    private fun setTripPlaces(on: Boolean) {
        if (syncingPlaces) return
        if (!on) { prefs.tripPlaces = false; return }
        host.requestTripLocation { granted ->
            prefs.tripPlaces = granted
            showPlaces(granted)
            if (!granted) host.toast("Start And End Places needs location allowed all the time")
        }
    }

    private fun setRecordRoute(on: Boolean) {
        if (syncingPlaces) return
        if (!on) {
            prefs.recordRoute = false
            com.mayureshraval.accessnav.trips.RouteRecorder.stop()
            return
        }
        host.requestTripLocation { granted ->
            prefs.recordRoute = granted
            showSwitch(routeSwitch, granted)
            if (!granted) host.toast("Record Route needs location allowed all the time")
            else host.toast("Your next ride's route will be recorded")
        }
    }

    private fun showSwitch(sw: Switch, on: Boolean) {
        if (sw.isChecked == on) return
        syncingPlaces = true
        sw.isChecked = on
        syncingPlaces = false
    }

    private fun showPlaces(on: Boolean) {
        if (placesSwitch.isChecked == on) return
        syncingPlaces = true
        placesSwitch.isChecked = on
        syncingPlaces = false
    }

    override fun onHide() {
        TripStore.removeListener(changed)
    }

    private fun render() {
        val all = TripStore.all(host)
        val (km, n) = TripFormat.monthTotals(all)
        monthKm.text = if (km < 10) String.format(Locale.US, "%.1f", km) else km.toInt().toString()
        monthRides.text = n.toString()
        monthTime.text = TripFormat.shortDuration(TripFormat.monthSeconds(all))
        val fuelStateForMonth = com.mayureshraval.accessnav.fuel.FuelStore.state(host)
        val fuelSpecForMonth = com.mayureshraval.accessnav.fuel.FuelStore.spec(host)
        val monthKmpl = com.mayureshraval.accessnav.fuel.FuelBook.mileage(fuelStateForMonth.refills).average
            ?: fuelSpecForMonth?.defaultKmpl ?: 50.0
        val monthLitres = if (monthKmpl > 0.0) km / monthKmpl else 0.0
        val monthRefill = fuelStateForMonth.refills
            .filter { (it.litres ?: 0.0) > 0.0 && (it.amount ?: 0.0) > 0.0 && !it.litresEstimated }
            .maxByOrNull { it.at }
        val monthPrice = prefs.manualE20Price.takeIf { it > 0f }?.toDouble()
            ?: monthRefill?.let { it.amount!! / it.litres!! }
        val monthCost = monthPrice?.let { monthLitres * it }
        monthSummary.text = "$n ${if (n == 1) "Ride" else "Rides"} • " +
            String.format(Locale.US, "%.1f km • %.1f L • ", km, monthLitres) +
            (monthCost?.let { "₹" + String.format(Locale.US, "%.0f", it) } ?: "₹--")
        monthCard.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE

        // Last month's recap, offered during the first week of the month.
        recap = com.mayureshraval.accessnav.trips.MonthRecap.offered()
            ?.takeIf { it.toString() != prefs.recapDismissed }
            ?.let { com.mayureshraval.accessnav.trips.MonthRecap.of(all, it) }
            ?.takeIf { it.rides > 0 }
        recapCard.visibility = if (recap == null) View.GONE else View.VISIBLE
        recap?.let { r ->
            recapTitle.text = "Your ${r.month.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.US)} Recap"
            recapSub.text = RecapImage.value(r, "km") + " · " + r.rides + if (r.rides == 1) " ride" else " rides"
        }

        val shown = if (starredOnly) all.filter { it.starred } else all
        list.removeAllViews()
        val fuelState = com.mayureshraval.accessnav.fuel.FuelStore.state(host)
        val fuelSpec = com.mayureshraval.accessnav.fuel.FuelStore.spec(host)
        val kmPerLitre = com.mayureshraval.accessnav.fuel.FuelBook.mileage(fuelState.refills).average
            ?: fuelSpec?.defaultKmpl ?: 50.0
        val lastPaidRefill = fuelState.refills
            .filter { (it.litres ?: 0.0) > 0.0 && (it.amount ?: 0.0) > 0.0 && !it.litresEstimated }
            .maxByOrNull { it.at }
        val fuelPricePerLitre = prefs.manualE20Price.takeIf { it > 0f }?.toDouble()
            ?: lastPaidRefill?.let { it.amount!! / it.litres!! }
        val zone = java.time.ZoneId.systemDefault()
        val grouped = shown.groupBy {
            java.time.Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate()
        }.toSortedMap(compareByDescending { it })
        grouped.entries.forEachIndexed { dayIndex, entry ->
            val dayTrips = entry.value
            val dayKm = dayTrips.sumOf { it.distanceKm }
            val dayLitres = if (kmPerLitre > 0.0) dayKm / kmPerLitre else 0.0
            val dayCost = fuelPricePerLitre?.let { dayLitres * it }
            val dayLabel = TripFormat.day(dayTrips.minOf { it.start })
            val dayRiding = TripFormat.shortDuration(dayTrips.sumOf { it.ridingSeconds })
            val summary = "${dayTrips.size} ${if (dayTrips.size == 1) "Ride" else "Rides"} • " + String.format(Locale.US, "%.1f km", dayKm) +
                " • " + String.format(Locale.US, "%.1f L", dayLitres) +
                " • " + (dayCost?.let { "₹" + String.format(Locale.US, "%.0f", it) } ?: "₹--")
            list.addView(LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(cap(dayLabel), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(ui.vstack(2, ui.text(summary, 12f, Palette.MUTED, Ui.Weight.MEDIUM),
                    ui.text("Riding: $dayRiding", 12f, Palette.MUTED).apply { gravity = Gravity.END }))
                setPadding(ui.dp(4), if (dayIndex == 0) 0 else ui.dp(6), ui.dp(4), ui.dp(2))
                contentDescription = "$dayLabel total: $summary, riding $dayRiding"
            })
            dayTrips.sortedByDescending { it.start }.forEach { list.addView(row(it)) }
        }
        empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        empty.text = when {
            starredOnly && all.isNotEmpty() -> "No starred trips. Star a trip to keep it; older trips are removed after 300 rides."
            !prefs.recordTrips -> "Trip recording is off. Turn on Record Trips in Settings."
            else -> "No trips yet. Rides save automatically when connected, or tap + Log Ride above."
        }
    }

    private fun stat() = android.widget.TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = 24f
        setTextColor(Palette.TEXT)
        gravity = Gravity.CENTER
    }

    private fun cap(s: String) = ui.caption(s)

    private fun column(value: android.widget.TextView, label: String): LinearLayout =
        ui.vstack(0, value, cap(label).apply { gravity = Gravity.CENTER }).apply { gravity = Gravity.CENTER_HORIZONTAL }

    private fun row(t: Trip): View {
        val thumbPoints = if (RouteStore.has(host, t.id)) RouteStore.thumb(host, t) else emptyList()
        val routeStatus = when {
            thumbPoints.size >= 2 -> null
            t.startLat != null && t.startLng != null && t.endLat != null && t.endLng != null -> "Start and end only"
            else -> "No GPS route"
        }
        val is24 = DateFormat.is24HourFormat(host)
        val title = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ui.vstack(
                2,
                ui.text(TripFormat.title(t), 15f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                },
                ui.text(
                    TripFormat.time(t.rideStart, is24) + " – " + TripFormat.time(t.end, is24) +
                        (TripFormat.stops(t)?.let { " · $it" } ?: "") +
                        (routeStatus?.let { " · $it" } ?: ""),
                    12f, Palette.MUTED,
                ),
            ), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (t.starred) addView(ui.text("★", 18f, Palette.WARN))
        }
        val isZeroStationary = com.mayureshraval.accessnav.trips.Route.isStationary(
            thumbPoints, t.distanceKm, t.topSpeedKmh, t.movingSeconds,
        )
        val distance = if (t.distanceKm < 1.0) String.format(Locale.US, "%.2f", t.distanceKm) else String.format(Locale.US, "%.1f", t.distanceKm)
        val numbers = ui.hstack(
            0,
            column(small(distance), "km"),
            column(small(TripFormat.shortDuration(t.ridingSeconds)), "Riding"),
            column(small(t.averageKmh?.toInt()?.toString() ?: "-"), "Avg"),
            column(small(t.topSpeedKmh.toString()), "Top"),
            weighted = true,
        )
        val body = ui.vstack(12, title, numbers)
        val content: View = if (thumbPoints.size >= 2) {
            LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(RouteView(ui.ctx, thumbnail = true).apply {
                    set(thumbPoints, com.mayureshraval.accessnav.util.Prefs.ROUTE_PLAIN, 0, 0, stationaryHint = isZeroStationary)
                    clipToOutline = true
                    background = ui.rounded(Palette.INSET, 12)
                }, LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)).apply { marginEnd = ui.dp(12) })
                addView(body, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        } else body
        return ui.vstack(0, content).apply {
            background = ui.pressable(Palette.SURFACE, 18, Palette.BORDER)
            setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
            isClickable = true
            isFocusable = true
            contentDescription = TripFormat.title(t) + ", " + TripFormat.distance(t.distanceKm)
            setOnClickListener { host.showTrip(t.id) }
        }
    }

    private fun small(s: String) = stat().apply { text = s; textSize = 19f }
}

/** Dialog to manually log a completed ride into TripStore. */
object LogRideSheet {
    fun show(host: MainActivity, onSaved: () -> Unit) {
        val ui = host.ui
        val titleIn = android.widget.EditText(ui.ctx).apply { hint = "Ride name (e.g. Office commute)" }
        val distIn = android.widget.EditText(ui.ctx).apply {
            hint = "Distance (km)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val minsIn = android.widget.EditText(ui.ctx).apply {
            hint = "Duration (minutes)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val topIn = android.widget.EditText(ui.ctx).apply {
            hint = "Top speed km/h (optional)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val odoDefault = (com.mayureshraval.accessnav.service.DashService.liveBike ?: host.prefs.lastBike)?.odoKm ?: 0
        val odoIn = android.widget.EditText(ui.ctx).apply {
            hint = "Start ODO km"
            if (odoDefault > 0) setText(odoDefault.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val box = ui.vstack(8, titleIn, distIn, minsIn, topIn, odoIn).apply {
            setPadding(ui.dp(18), ui.dp(8), ui.dp(18), 0)
        }
        android.app.AlertDialog.Builder(host, host.dialogTheme)
            .setTitle("Log A Ride")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val km = distIn.text.toString().replace(',', '.').toDoubleOrNull()
                val mins = minsIn.text.toString().toLongOrNull()
                if (km == null || km <= 0.0 || mins == null || mins <= 0L) {
                    host.toast("Enter valid distance and duration")
                    return@setPositiveButton
                }
                val top = topIn.text.toString().toIntOrNull() ?: ((km * 60.0 / mins).toInt())
                val odo = odoIn.text.toString().toIntOrNull() ?: odoDefault
                TripLog.logManualTrip(host, titleIn.text.toString(), km, mins, top, odo)
                host.toast("Ride logged")
                onSaved()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
