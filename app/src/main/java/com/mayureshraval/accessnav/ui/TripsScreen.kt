package com.mayureshraval.accessnav.ui

import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.CheckBox
import android.content.res.ColorStateList
import android.widget.Switch
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.ColorDrawable
import com.mayureshraval.accessnav.trips.Route
import com.mayureshraval.accessnav.trips.TripHistoryRow
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import com.mayureshraval.accessnav.R
import com.mayureshraval.accessnav.trips.Trip
import com.mayureshraval.accessnav.trips.TripFormat
import com.mayureshraval.accessnav.trips.RouteStore
import com.mayureshraval.accessnav.trips.TripLog
import com.mayureshraval.accessnav.trips.TripStore
import com.mayureshraval.accessnav.trips.TripSelection
import com.mayureshraval.accessnav.trips.TripBulkMerge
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
    private val empty = ui.text("Loading rides…", 14f, Palette.MUTED).apply {
        gravity = Gravity.CENTER
        setPadding(ui.dp(16), ui.dp(32), ui.dp(16), ui.dp(32))
    }
    private val main = Handler(Looper.getMainLooper())
    private var visible = false
    private var scrollingHistory = false
    private var deferredHistory: HistorySnapshot? = null
    private var requested = false
    private var loadingSnapshot = false
    private val loadHistoryJob = Runnable { loadHistory() }
    private val changed: () -> Unit = { render() }
    private var historyView: ListView? = null
    private var footerView: View? = null
    private var pendingSetting: Pair<String, (View, String) -> Unit>? = null
    private val historyAdapter = HistoryAdapter()
    private var currentRows: List<TripHistoryRow> = emptyList()
    private var currentAllTrips: List<Trip> = emptyList()
    private val selection = TripSelection()
    private var selectionBusy = false
    private val selectionCount = ui.text("", 15f, Palette.TEXT, Ui.Weight.BOLD)
    private val selectionAll = ui.button("Select all", Ui.Btn.SECONDARY, 40) { toggleAllRides() }
    private val selectionCancel = ui.button("Cancel", Ui.Btn.SECONDARY, 40) { clearRideSelection() }
    private val selectionMerge = ui.button("Merge", Ui.Btn.PRIMARY, 46) { confirmMergeSelection() }
    private val selectionDelete = ui.button("Delete", Ui.Btn.DANGER, 46) { confirmDeleteSelection() }
    private val selectionBar = LinearLayout(ui.ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = ui.rounded(Palette.SURFACE, 16, Palette.BORDER)
        setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
        visibility = View.GONE
        addView(LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(selectionCount, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(selectionAll)
            addView(selectionCancel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(4) })
        })
        addView(ui.hstack(8, selectionMerge, selectionDelete, weighted = true), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = ui.dp(5)
        })
    }
    private var currentKmpl = 50.0
    private var currentFuelPrice: Double? = null
    private var current24Hour = false
    private var currentFilter = false
    private var hasRendered = false
    private var thumbnailEpoch = 0
    private var forceRowsRefresh = false
    private var hiddenStudioKeys: Set<String> = emptySet()
    private val thumbnails = LruCache<ThumbKey, TripThumb>(128)
    private val pendingThumbs = mutableMapOf<ThumbKey, MutableList<WeakReference<RideRow>>>()
    // Keep Studio's original hierarchy for editing and active per-element overrides.
    // Recycled row views must not inadvertently inherit another trip's custom style.
    private val studioLayout = DesignStudio.editMode ||
        DesignStudio.elementStyles(host, "TRIPS").keys.any { !StudioNodes.isArchivedKey(it) } ||
        DesignStudio.screenStyle(host, "TRIPS").let { it.textColor != 0 || it.textEffect != "none" }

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
        val top = arrayOf(
            header,
            recapCard,
            monthCard,
            ui.button("Your timeline · Today", Ui.Btn.SECONDARY, 44) { TodayTimeline.show(host) },
            ui.button("Export all rides", Ui.Btn.SECONDARY, 44) {
                val app = host.applicationContext
                TripMapExport.choose(host, "AccessNav rides", "accessnav-rides",
                    getTrips = { TripStore.all(app).sortedBy { it.rideStart } },
                    getPoints = { RouteStore.points(app, it) })
            },
            ui.segmented(listOf("All", "Starred"), 0, fill = true) {
                if (starredOnly != (it == 1)) clearRideSelection()
                starredOnly = it == 1
                render()
            },
        )
        val bottom = arrayOf(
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
        val historyContent = if (studioLayout) host.page(*top, list, *bottom) else {
            val gap = DesignStudio.tokens(host).let { if (it.cardEnabled) it.cardGap else 14 }
            // ListView owns the complete scroll (including controls), not a second
            // scroll nested in a ScrollView. Only a small number of ride/day views exist.
            ListView(ui.ctx).apply {
                historyView = this
                isVerticalScrollBarEnabled = false
                clipToPadding = false
                setPadding(ui.dp(16), ui.dp(20), ui.dp(16), ui.dp(24))
                divider = ColorDrawable(Color.TRANSPARENT)
                dividerHeight = ui.dp(10)
                selector = ColorDrawable(Color.TRANSPARENT)
                addHeaderView(ui.vstack(gap, *top), null, false)
                val footer = ui.vstack(gap, *bottom)
                footerView = footer
                addFooterView(footer, null, true)
                adapter = historyAdapter
                setOnItemClickListener { _, _, position, _ ->
                    (currentRows.getOrNull(position - headerViewsCount) as? TripHistoryRow.Ride)?.let {
                        onRideTap(it.trip.id)
                    }
                }
                setOnItemLongClickListener { _, _, position, _ ->
                    (currentRows.getOrNull(position - headerViewsCount) as? TripHistoryRow.Ride)?.let {
                        onRideLongPress(it.trip.id)
                    } ?: false
                }
                setOnScrollListener(object : AbsListView.OnScrollListener {
                    override fun onScrollStateChanged(view: AbsListView, state: Int) {
                        scrollingHistory = state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE
                        if (!scrollingHistory && visible) {
                            val pending = deferredHistory
                            deferredHistory = null
                            if (pending != null && pending.starred == starredOnly) applyHistory(pending)
                            // Route thumbnails discovered during a fling update only once motion stops.
                            for (i in 0 until view.childCount) (view.getChildAt(i) as? RideRow)?.showCachedThumb()
                        }
                    }
                    override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) = Unit
                })
            }
        }
        // Non-scrolling action bar: available even at the bottom of a long history.
        view = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(selectionBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = ui.dp(12); marginEnd = ui.dp(12)
            })
            addView(historyContent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }

    private fun visibleRideIds(): Set<Long> = currentRows.filterIsInstance<TripHistoryRow.Ride>().map { it.trip.id }.toSet()

    private fun onRideTap(id: Long) {
        if (selectionBusy) return
        if (selection.active) {
            selection.toggle(id)
            refreshSelectionUi()
        } else host.showTrip(id)
    }

    private fun onRideLongPress(id: Long): Boolean {
        if (DesignStudio.editMode) return false
        if (!selectionBusy) {
            selection.toggle(id)
            refreshSelectionUi()
        }
        return true
    }

    private fun toggleAllRides() {
        if (selectionBusy) return
        selection.toggleAll(visibleRideIds())
        refreshSelectionUi()
    }

    private fun clearRideSelection() {
        selection.clear()
        refreshSelectionUi()
    }

    internal fun clearSelectionIfOpen(): Boolean {
        if (selectionBusy) return true
        if (!selection.active) return false
        clearRideSelection()
        return true
    }

    private fun refreshSelectionUi() {
        val active = selection.active || selectionBusy
        selectionBar.visibility = if (active) View.VISIBLE else View.GONE
        selectionCount.text = if (selectionBusy) "Working…" else "${selection.count} selected"
        selectionAll.text = if (selection.allSelected(visibleRideIds())) "Clear all" else "Select all"
        selectionMerge.isEnabled = !selectionBusy && selection.count >= 2
        selectionDelete.isEnabled = !selectionBusy && selection.active
        selectionAll.isEnabled = !selectionBusy
        selectionCancel.isEnabled = !selectionBusy
        listOf(selectionMerge, selectionDelete, selectionAll, selectionCancel).forEach { it.alpha = if (it.isEnabled) 1f else .5f }
        // Only repaint visible rows; recycled off-screen rows bind by trip ID.
        val rows = historyView ?: list
        for (i in 0 until rows.childCount) {
            when (val row = rows.getChildAt(i)) {
                is RideRow -> row.bindSelection()
                is DayRow -> row.bindSelection()
            }
        }
    }

    private fun confirmMergeSelection() {
        val ids = selection.snapshot()
        if (selectionBusy || ids.size < 2) return
        val parts = TripBulkMerge.parts(currentAllTrips, ids)
        if (parts == null) {
            ThemeDialogBuilder(host, host.dialogTheme)
                .setTitle("Select consecutive rides")
                .setMessage("A merged ride represents one continuous trip. Select consecutive rides in All history, without skipping or overlapping other rides. Unselected rides won't be included.")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Merge ${ids.size} rides?")
            .setMessage("The selected rides will be joined in chronological order. Gaps between them count as stops. Their GPS routes and trip data are kept, and you can undo the merge from the new ride.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Merge") { _, _ -> runBulkAction(ids, merge = true) }
            .show()
    }

    private fun confirmDeleteSelection() {
        val ids = selection.snapshot()
        if (selectionBusy || ids.isEmpty()) return
        val count = ids.size
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Delete $count ${if (count == 1) "ride" else "rides"}?")
            .setMessage("Permanently delete only the selected rides and their saved GPS routes, including any selected starred rides. This cannot be undone.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ -> runBulkAction(ids, merge = false) }
            .show()
    }

    private fun runBulkAction(ids: Set<Long>, merge: Boolean) {
        if (selectionBusy || ids.isEmpty()) return
        selectionBusy = true
        refreshSelectionUi()
        val app = host.applicationContext
        snapshotWorker.execute {
            val success = runCatching {
                if (merge) TripStore.mergeSelected(app, ids) != null
                else TripStore.deleteSelected(app, ids) == ids.size
            }.getOrDefault(false)
            main.post {
                selectionBusy = false
                if (success) {
                    selection.clear()
                    deferredHistory = null
                    invalidateThumbnails()
                }
                if (!host.isDestroyed) {
                    refreshSelectionUi()
                    if (visible) {
                        if (success) host.toast(if (merge) "${ids.size} rides merged" else "${ids.size} rides deleted")
                        else host.toast("Couldn't ${if (merge) "merge" else "delete"} the selected rides. Refresh and try again.")
                        render()
                    }
                }
            }
        }
    }

    private fun confirmCleanZeroTrips() {
        val count = TripStore.countZeroTrips(host)
        if (count == 0) {
            host.toast("No 0 m parked rides to clean")
            return
        }
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Fix Old 0 m Parked Rides")
            .setMessage("Found $count stationary 0 m ride${if (count == 1) "" else "s"} recorded in parking.\n\nDelete them or clear only their noisy GPS lines?")
            .setPositiveButton("Delete $count Rides") { _, _ ->
                val (del, clr) = TripStore.cleanZeroTrips(host, deleteZeroTrips = true)
                host.toast("Removed $del empty rides & $clr noisy routes")
                invalidateThumbnails()
                render()
            }
            .setNeutralButton("Clear Lines Only") { _, _ ->
                val (_, clr) = TripStore.cleanZeroTrips(host, deleteZeroTrips = false)
                host.toast("Cleared GPS lines on $clr 0 m rides")
                invalidateThumbnails()
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onShow() {
        if (!visible) {
            visible = true
            TripStore.addListener(changed)
        }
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
        visible = false
        clearRideSelection()
        scrollingHistory = false
        deferredHistory = null
        pendingSetting = null
        requested = false
        main.removeCallbacks(loadHistoryJob)
        TripStore.removeListener(changed)
    }

    private data class HistorySnapshot(
        val all: List<Trip>, val rows: List<TripHistoryRow>, val starred: Boolean,
        val kmpl: Double, val price: Double?, val is24: Boolean,
    )

    private fun render() {
        if (!visible) return
        requested = true
        // TripLog can deliver several place-name updates in quick succession.
        // Collapse them into one refresh instead of rebuilding while the user flings.
        main.removeCallbacks(loadHistoryJob)
        main.postDelayed(loadHistoryJob, if (hasRendered) 100L else 0L)
    }

    private fun loadHistory() {
        if (!visible || loadingSnapshot || !requested) return
        requested = false
        loadingSnapshot = true
        val filtering = starredOnly
        val is24 = DateFormat.is24HourFormat(host)
        val manualPrice = prefs.manualE20Price.takeIf { it > 0f }?.toDouble()
        val app = host.applicationContext
        snapshotWorker.execute {
            val result = runCatching {
                val all = TripStore.all(app)
                val fuel = com.mayureshraval.accessnav.fuel.FuelStore.state(app)
                val spec = com.mayureshraval.accessnav.fuel.FuelStore.spec(app)
                val kmpl = com.mayureshraval.accessnav.fuel.FuelBook.mileage(fuel.refills).average
                    ?: spec?.defaultKmpl ?: 50.0
                val paid = fuel.refills.filter {
                    (it.litres ?: 0.0) > 0.0 && (it.amount ?: 0.0) > 0.0 && !it.litresEstimated
                }.maxByOrNull { it.at }
                val price = manualPrice ?: paid?.let { it.amount!! / it.litres!! }
                HistorySnapshot(all, TripHistoryRow.build(all, filtering, java.time.ZoneId.systemDefault()),
                    filtering, kmpl, price, is24)
            }
            main.post {
                loadingSnapshot = false
                if (visible && !host.isFinishing && !host.isDestroyed && filtering == starredOnly) {
                    result.onSuccess { data ->
                        if (scrollingHistory && hasRendered && data.starred == currentFilter) deferredHistory = data
                        else {
                            deferredHistory = null
                            applyHistory(data)
                        }
                    }
                        .onFailure { com.mayureshraval.accessnav.util.AppLog.d("Trips", "History refresh failed: $it") }
                    // The trip store is warm now; retrying old place names won't cold-read trips on the UI thread.
                    TripLog.retryPlaces(host)
                }
                if (visible && requested) main.post(loadHistoryJob)
            }
        }
    }

    private fun applyHistory(data: HistorySnapshot) {
        val all = data.all
        currentAllTrips = all
        val (km, n) = TripFormat.monthTotals(all)
        monthKm.updateText(if (km < 10) String.format(Locale.US, "%.1f", km) else km.toInt().toString())
        monthRides.updateText(n.toString())
        monthTime.updateText(TripFormat.shortDuration(TripFormat.monthSeconds(all)))
        val monthLitres = if (data.kmpl > 0.0) km / data.kmpl else 0.0
        val monthCost = data.price?.let { monthLitres * it }
        monthSummary.updateText("$n ${if (n == 1) "Ride" else "Rides"} • " +
            String.format(Locale.US, "%.1f km • %.1f L • ", km, monthLitres) +
            (monthCost?.let { "₹" + String.format(Locale.US, "%.0f", it) } ?: "₹--"))
        monthCard.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE

        recap = com.mayureshraval.accessnav.trips.MonthRecap.offered()
            ?.takeIf { it.toString() != prefs.recapDismissed }
            ?.let { com.mayureshraval.accessnav.trips.MonthRecap.of(all, it) }
            ?.takeIf { it.rides > 0 }
        recapCard.visibility = if (recap == null) View.GONE else View.VISIBLE
        recap?.let { r ->
            recapTitle.updateText("Your ${r.month.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.US)} Recap")
            recapSub.updateText(RecapImage.value(r, "km") + " · " + r.rides + if (r.rides == 1) " ride" else " rides")
        }

        empty.visibility = if (data.rows.isEmpty()) View.VISIBLE else View.GONE
        empty.updateText(when {
            data.starred && all.isNotEmpty() -> "No starred trips. Star a trip to keep it; older trips are removed after 300 rides."
            !prefs.recordTrips -> "Trip recording is off. Turn on Record Trips in Settings."
            else -> "No trips yet. Rides save automatically when connected, or tap + Log Ride above."
        })

        if (!forceRowsRefresh && hasRendered && data.rows == currentRows && data.kmpl == currentKmpl &&
            data.price == currentFuelPrice && data.is24 == current24Hour && data.starred == currentFilter) return
        val scrolling = historyView
        val first = scrolling?.firstVisiblePosition ?: 0
        val top = scrolling?.let { (it.getChildAt(0)?.top ?: it.paddingTop) - it.paddingTop } ?: 0
        val oldAnchor = currentRows.getOrNull(first - 1)?.stableId
        val sameFilter = hasRendered && currentFilter == data.starred
        currentRows = data.rows
        selection.retain(visibleRideIds())
        currentKmpl = data.kmpl
        currentFuelPrice = data.price
        current24Hour = data.is24
        currentFilter = data.starred
        hasRendered = true
        forceRowsRefresh = false
        if (scrolling != null) {
            historyAdapter.notifyDataSetChanged()
            if (sameFilter) {
                val anchor = oldAnchor?.let { TripHistoryRow.anchorIndex(currentRows, it) } ?: -1
                scrolling.setSelectionFromTop(if (anchor >= 0) anchor + 1 else first.coerceAtMost(currentRows.size + 1), top)
            }
        } else {
            // Resolve visibility preferences once, not once per async route callback.
            hiddenStudioKeys = DesignStudio.elementStyles(host, "TRIPS").filterValues { it.hidden }.keys.toSet()
            list.removeAllViews()
            currentRows.forEach { item ->
                list.addView(when (item) {
                    is TripHistoryRow.Day -> DayRow().apply { bind(item) }
                    is TripHistoryRow.Ride -> RideRow().apply { bind(item.trip) }
                })
            }
            // The editor's real (non-recycled) views are now present.
            DesignStudio.attachElementInspector(host, view, "TRIPS", "trips")
        }
        refreshSelectionUi()
        revealPendingSetting()
    }

    /** Settings search may arrive before the asynchronous history has finished loading. */
    internal fun revealSetting(anchor: String, focus: (View, String) -> Unit) {
        pendingSetting = anchor to focus
        if (hasRendered) revealPendingSetting()
    }

    private fun revealPendingSetting() {
        val (anchor, focus) = pendingSetting ?: return
        pendingSetting = null
        val history = historyView
        val footer = footerView
        if (history == null || footer == null) {
            view.post { if (visible && view.isAttachedToWindow) focus(view, anchor) }
        } else {
            // Settings live in the one native ListView footer; the search target is a child of it.
            history.setSelectionFromTop(history.headerViewsCount + currentRows.size, 0)
            fun waitForFooter(attempt: Int) {
                if (!visible) return
                if (footer.isAttachedToWindow) focus(footer, anchor)
                else if (attempt < 5) history.postDelayed({ waitForFooter(attempt + 1) }, 50L)
            }
            history.post { waitForFooter(0) }
        }
    }

    private inner class HistoryAdapter : BaseAdapter() {
        override fun getCount(): Int = currentRows.size
        override fun getItem(position: Int): TripHistoryRow = currentRows[position]
        override fun getItemId(position: Int): Long = getItem(position).stableId
        override fun hasStableIds(): Boolean = true
        override fun getViewTypeCount(): Int = 2
        override fun getItemViewType(position: Int): Int = if (getItem(position) is TripHistoryRow.Day) 0 else 1

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View = when (val item = getItem(position)) {
            is TripHistoryRow.Day -> (convertView as? DayRow ?: DayRow()).apply { bind(item) }
            is TripHistoryRow.Ride -> (convertView as? RideRow ?: RideRow()).apply { bind(item.trip) }
        }
    }

    private inner class DayRow : LinearLayout(ui.ctx) {
        private val label = cap("")
        private val detail = ui.text("", 12f, Palette.MUTED)
        private var day: java.time.LocalDate? = null
        private var previous: TripHistoryRow.Day? = null
        private var previousKmpl = Double.NaN
        private var previousPrice: Double? = null
        private val timeline = ui.button("View timeline", Ui.Btn.SECONDARY, 36) {
            day?.let { TodayTimeline.show(host, it) }
        }

        init {
            orientation = VERTICAL
            addView(LinearLayout(ui.ctx).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(label, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(timeline)
            }, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(detail, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(4)
            })
        }

        fun bindSelection() { timeline.isEnabled = !selection.active && !selectionBusy }

        fun bind(item: TripHistoryRow.Day) {
            bindSelection()
            if (previous == item && previousKmpl == currentKmpl && previousPrice == currentFuelPrice) return
            previous = item
            previousKmpl = currentKmpl
            previousPrice = currentFuelPrice
            day = item.date
            val dayTrips = item.trips
            val dayKm = dayTrips.sumOf { it.distanceKm }
            val litres = if (currentKmpl > 0.0) dayKm / currentKmpl else 0.0
            val cost = currentFuelPrice?.let { litres * it }
            val dayLabel = TripFormat.day(dayTrips.minOf { it.start })
            label.text = dayLabel
            timeline.contentDescription = "View timeline for $dayLabel"
            val riding = TripFormat.shortDuration(dayTrips.sumOf { it.ridingSeconds })
            detail.text = "${dayTrips.size} ${if (dayTrips.size == 1) "Ride" else "Rides"} • " +
                String.format(Locale.US, "%.1f km • %.1f L • ", dayKm, litres) +
                (cost?.let { "₹" + String.format(Locale.US, "%.0f", it) } ?: "₹--") + " · Riding $riding"
            setPadding(ui.dp(4), if (item.first) 0 else ui.dp(6), ui.dp(4), ui.dp(2))
            if (studioLayout) {
                StudioNodes.mark(this, "history-day-${item.date}")
                StudioNodes.mark(label, "history-day-${item.date}-label")
                StudioNodes.mark(detail, "history-day-${item.date}-summary")
                StudioNodes.mark(timeline, "history-day-${item.date}-timeline")
            }
        }
    }

    private data class ThumbKey(val id: Long, val end: Long, val km: Double, val top: Int, val moving: Long) {
        constructor(t: Trip) : this(t.id, t.end, t.distanceKm, t.topSpeedKmh, t.movingSeconds)
    }

    private data class TripThumb(val xy: List<Pair<Double, Double>>, val stationary: Boolean) {
        val hasRoute get() = xy.size >= 2
    }

    private fun invalidateThumbnails() {
        thumbnailEpoch++
        thumbnails.evictAll()
        pendingThumbs.clear()
        forceRowsRefresh = true
    }

    private fun requestThumb(trip: Trip, row: RideRow) {
        val key = ThumbKey(trip)
        thumbnails.get(key)?.let { row.showThumb(key, it); return }
        pendingThumbs[key]?.let { waiters ->
            // A fast fling can bind the same view many times. Keep at most one live waiter per view.
            waiters.removeAll { it.get() == null || it.get() === row }
            waiters.add(WeakReference(row))
            return
        }
        pendingThumbs[key] = mutableListOf(WeakReference(row))
        val epoch = thumbnailEpoch
        val app = host.applicationContext
        thumbnailWorker.execute {
            val thumb = runCatching {
                // No RouteStore.has/stat, route parsing, or coordinate projection on the UI thread.
                val points = Route.thin(RouteStore.points(app, trip), 60)
                TripThumb(Route.project(points),
                    Route.isStationary(points, trip.distanceKm, trip.topSpeedKmh, trip.movingSeconds))
            }.getOrElse { TripThumb(emptyList(), false) }
            main.post {
                if (epoch != thumbnailEpoch) return@post
                thumbnails.put(key, thumb)
                val waiters = pendingThumbs.remove(key).orEmpty()
                if (historyView == null || !scrollingHistory) {
                    waiters.forEach { it.get()?.showThumb(key, thumb) }
                }
            }
        }
    }

    private fun TextView.updateText(value: String) {
        if (text.toString() != value) text = value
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

    private inner class RideRow : LinearLayout(ui.ctx) {
        private var trip: Trip? = null
        private var key: ThumbKey? = null
        private var subtitle = ""
        private var bound24 = false
        private var boundEpoch = -1
        private val title = ui.text("", 15f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        private val sub = ui.text("", 12f, Palette.MUTED)
        private val star = ui.text("★", 18f, Palette.WARN)
        private var lastSelectionLook: Boolean? = null
        private val checkbox = CheckBox(ui.ctx).apply {
            visibility = View.GONE
            buttonTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Palette.ACCENT, Palette.MUTED),
            )
            minHeight = ui.dp(48)
            isFocusable = false
            setOnClickListener { trip?.let { onRideTap(it.id) } }
        }
        private val km = small("")
        private val duration = small("")
        private val average = small("")
        private val topSpeedText = small("")
        private val thumb = ThumbnailView(ui.ctx).apply {
            clipToOutline = true
            background = ui.rounded(Palette.INSET, 12)
        }

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.pressable(Palette.SURFACE, 18, Palette.BORDER)
            setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
            minimumHeight = ui.dp(100)
            isClickable = true
            isFocusable = true
            setOnClickListener { trip?.let { onRideTap(it.id) } }
            setOnLongClickListener { trip?.let { onRideLongPress(it.id) } ?: false }
            addView(checkbox, LayoutParams(ui.dp(40), ui.dp(48)).apply { marginEnd = ui.dp(2) })
            addView(thumb, LayoutParams(ui.dp(72), ui.dp(72)).apply { marginEnd = ui.dp(12) })
            val heading = LinearLayout(ui.ctx).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.vstack(2, title, sub), LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(star)
            }
            val body = ui.vstack(12, heading, ui.hstack(
                0,
                column(km, "km"),
                column(duration, "Riding"),
                column(average, "Avg"),
                column(topSpeedText, "Top"),
                weighted = true,
            ))
            addView(body, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        fun bindSelection() {
            val t = trip ?: return
            val active = (selection.active || selectionBusy) && !DesignStudio.editMode
            val checked = active && selection.contains(t.id)
            checkbox.visibility = if (active) View.VISIBLE else View.GONE
            checkbox.isChecked = checked
            checkbox.isEnabled = !selectionBusy
            checkbox.contentDescription = "Select " + TripFormat.title(t)
            if (!studioLayout && lastSelectionLook != checked) {
                background = if (checked) ui.pressable(Palette.ACCENT_BG, 18, Palette.ACCENT)
                    else ui.pressable(Palette.SURFACE, 18, Palette.BORDER)
                lastSelectionLook = checked
            }
        }

        fun bind(t: Trip) {
            if (trip == t && bound24 == current24Hour && boundEpoch == thumbnailEpoch) {
                bindSelection()
                return
            }
            val epochChanged = boundEpoch != thumbnailEpoch
            bound24 = current24Hour
            boundEpoch = thumbnailEpoch
            trip = t
            bindSelection()
            val newKey = ThumbKey(t)
            val changed = key != newKey || epochChanged
            key = newKey
            title.text = TripFormat.title(t)
            subtitle = TripFormat.time(t.rideStart, current24Hour) + " – " + TripFormat.time(t.end, current24Hour) +
                (TripFormat.stops(t)?.let { " · $it" } ?: "")
            sub.text = subtitle
            star.visibility = if (t.starred) View.VISIBLE else View.GONE
            km.text = if (t.distanceKm < 1.0) String.format(Locale.US, "%.2f", t.distanceKm)
                else String.format(Locale.US, "%.1f", t.distanceKm)
            duration.text = TripFormat.shortDuration(t.ridingSeconds)
            average.text = t.averageKmh?.toInt()?.toString() ?: "-"
            topSpeedText.text = t.topSpeedKmh.toString()
            contentDescription = TripFormat.title(t) + ", " + TripFormat.distance(t.distanceKm)
            if (changed) {
                thumb.setThumb(null)
                thumb.visibility = View.GONE
            }
            if (studioLayout) {
                val base = "history-ride-${t.id}"
                StudioNodes.mark(this, base)
                StudioNodes.mark(thumb, "$base-route")
                StudioNodes.mark(title, "$base-title")
                StudioNodes.mark(sub, "$base-subtitle")
                StudioNodes.mark(star, "$base-star")
                StudioNodes.mark(km, "$base-distance")
                StudioNodes.mark(duration, "$base-duration")
                StudioNodes.mark(average, "$base-average")
                StudioNodes.mark(topSpeedText, "$base-top")
            }
            requestThumb(t, this)
        }

        fun showCachedThumb() {
            val current = key ?: return
            thumbnails.get(current)?.let { showThumb(current, it) }
        }

        fun showThumb(forKey: ThumbKey, data: TripThumb) {
            if (key != forKey) return // A recycled view may now represent a different ride.
            val t = trip ?: return
            thumb.setThumb(data.takeIf { it.hasRoute })
            val hiddenByStudio = studioLayout && !DesignStudio.editMode &&
                StudioIdentity.stable("trips", "history-ride-${t.id}-route") in hiddenStudioKeys
            val visibility = if (data.hasRoute && !hiddenByStudio) View.VISIBLE else View.GONE
            if (thumb.visibility != visibility) thumb.visibility = visibility
            val routeStatus = when {
                data.hasRoute -> null
                t.startLat != null && t.startLng != null && t.endLat != null && t.endLng != null -> "Start and end only"
                else -> "No GPS route"
            }
            val text = subtitle + (routeStatus?.let { " · $it" } ?: "")
            if (sub.text.toString() != text) sub.text = text
        }
    }

    /** Static route thumbnails keep their geometry until data/size changes; drawing a fling is allocation-free. */
    private class ThumbnailView(ctx: android.content.Context) : View(ctx) {
        private val density = resources.displayMetrics.density
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private var model: TripThumb? = null

        fun setThumb(value: TripThumb?) {
            if (model === value) return
            model = value
            rebuildPath()
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            rebuildPath()
        }

        private fun rebuildPath() {
            path.reset()
            val m = model ?: return
            if (!m.hasRoute || m.stationary || width <= 0 || height <= 0) return
            val minX = m.xy.minOf { it.first }; val maxX = m.xy.maxOf { it.first }
            val minY = m.xy.minOf { it.second }; val maxY = m.xy.maxOf { it.second }
            val spanX = (maxX - minX).coerceAtLeast(1.0)
            val spanY = (maxY - minY).coerceAtLeast(1.0)
            val pad = 8 * density
            val scale = minOf((width - 2 * pad).coerceAtLeast(1f) / spanX,
                (height - 2 * pad).coerceAtLeast(1f) / spanY)
            val ox = (width - spanX * scale) / 2 - minX * scale
            val oy = (height - spanY * scale) / 2 - minY * scale
            m.xy.forEachIndexed { i, (x, y) ->
                val px = (x * scale + ox).toFloat(); val py = (y * scale + oy).toFloat()
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(if (Palette.isLight) Color.rgb(236, 237, 242) else Color.rgb(18, 19, 24))
            val m = model ?: return
            if (m.stationary) {
                dot.color = Color.argb(60, 74, 222, 128)
                canvas.drawCircle(width / 2f, height / 2f, 10 * density, dot)
                dot.color = Palette.OK
                canvas.drawCircle(width / 2f, height / 2f, 4.5f * density, dot)
            } else {
                line.color = Palette.ACCENT
                canvas.drawPath(path, line)
            }
        }
    }

    private companion object {
        val snapshotWorker = Executors.newSingleThreadExecutor()
        val thumbnailWorker = Executors.newFixedThreadPool(2)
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
        ThemeDialogBuilder(host, host.dialogTheme)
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
