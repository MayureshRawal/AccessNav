package com.mayureshraval.accessnav.ui

import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.mayureshraval.accessnav.R
import com.mayureshraval.accessnav.ble.ClusterLink
import com.mayureshraval.accessnav.fuel.FuelStore
import com.mayureshraval.accessnav.maint.MaintStore
import com.mayureshraval.accessnav.media.MusicControl
import com.mayureshraval.accessnav.nav.NavRepository
import com.mayureshraval.accessnav.nav.NavSnapshot
import com.mayureshraval.accessnav.protocol.EngineState
import com.mayureshraval.accessnav.service.DashService
import com.mayureshraval.accessnav.trips.TripFormat
import com.mayureshraval.accessnav.trips.TripLog
import com.mayureshraval.accessnav.trips.TripStore
import com.mayureshraval.accessnav.util.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Home tab: the bike, live guidance and what is being sent to the dash. */
class RideScreen(host: MainActivity) : Screen(host) {

    private val panel = DashPanel(host)
    private val musicStrip = MusicControl.Strip(ui, floatingOverlay = false)
    private val statusSlot = FrameLayout(host.ui.ctx)
    private val dateLine = ui.caption("")

    private val rideValue = ui.text("", 16f, Palette.TEXT, Ui.Weight.MEDIUM)
    private val rideTop = ui.text("", 13f, Palette.MUTED)
    private val rideTime = ui.text("", 12f, Palette.MUTED)
    private val rideHint = ui.text("", 12f, Palette.TEXT_SOFT)
    private val endRideButton: Button = ui.button("End Ride", Ui.Btn.SECONDARY, heightDp = 40) { endRide() }
    private val rideOffRow: LinearLayout
    private val rideMain: LinearLayout
    private val startRideRow: LinearLayout
    private val startRideButton: Button = ui.button("Start Ride", Ui.Btn.SECONDARY, heightDp = 40) {
        TripLog.startManualRide(host)
        refresh()
    }.apply { setPadding(ui.dp(12), 0, ui.dp(12), 0) }
    private val savedText = ui.text("", 14f, Palette.TEXT, Ui.Weight.MEDIUM)
    private val undoButton: Button = ui.button("Undo", Ui.Btn.SECONDARY, heightDp = 40) { undoEnd() }
    private val savedRow: LinearLayout
    private val roadSense = RoadSenseFeed(ui)
    private val roadSenseTicker = object : Runnable {
        override fun run() {
            roadSense.render(com.mayureshraval.accessnav.roadsense.RoadSenseLive.state, prefs.recordRoute)
            roadSense.view.postDelayed(this, 700L)
        }
    }
    private val roadSenseListener: (com.mayureshraval.accessnav.roadsense.RoadSenseLive.State) -> Unit = {
        roadSense.render(it, prefs.recordRoute)
    }
    private val rideCard: LinearLayout

    /** The ride End Ride just saved, while Undo is offered. */
    private var ended: TripLog.Ended? = null
    private val endedTimeout = Runnable {
        ended = null
        refresh()
    }
    private val tripListener: () -> Unit = { view.post { refresh() } }

    private val avatar = AvatarView(host.ui.ctx)
    private val linkButton: Button = ui.button("Connect") { toggleLink() }

    private val navListener: (NavSnapshot?) -> Unit = { refresh() }
    private val stateListener: () -> Unit = { view.post { refresh() } }
    private val fuelListener: () -> Unit = { refresh() }
    private val monthCard = MonthCard(host)
    private val monthListener: () -> Unit = { reloadMonth() }
    private val parkedListener: () -> Unit = { refresh() }

    private val lowRangeTitle = ui.text("", 14f, Palette.WARN, Ui.Weight.BOLD)
    private val lowRangeCard = ui.card(
        lowRangeTitle,
        ui.text("Below your Low Range Warning. Tap for Fuel.", 12f, Palette.TEXT_SOFT),
        gapDp = 2,
        padDp = 14,
    ).apply {
        background = ui.pressable(Palette.WARN_BG, 20, Palette.WARN_BORDER)
        isClickable = true
        isFocusable = true
        setOnClickListener { host.showFuel() }
    }

    private val bondedCard = ui.card(
        ui.text("Bike Paired In Android Settings", 14f, Palette.WARN, Ui.Weight.BOLD),
        ui.text(
            "The dash won't let SuperAccess connect while the bike is paired in your phone's Bluetooth settings. " +
                "Tap here, open the bike there and tap Forget (or Unpair).",
            12f, Palette.TEXT_SOFT,
        ),
        gapDp = 2,
        padDp = 14,
    ).apply {
        background = ui.pressable(Palette.WARN_BG, 20, Palette.WARN_BORDER)
        isClickable = true
        isFocusable = true
        setOnClickListener {
            try {
                host.startActivity(android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    private val scooterSubText = ui.text("Matte Black ABS · Ride Connect", 12f, Palette.MUTED).apply {
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val scooterMetaChip = ui.text("SuperAccess 125", 10f, Palette.ACCENT_SOFT, Ui.Weight.BOLD).apply {
        background = ui.rounded(Palette.ACCENT_BG, 8)
        setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3))
    }
    private val scooterHeroCard: LinearLayout

    override val view: View

    init {
        avatar.apply {
            isClickable = true
            isFocusable = true
            setOnClickListener { AvatarSheet(host, onPhoto = { host.pickAvatarPhoto() }, onSaved = { refresh() }).show() }
        }
        val titleRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ui.title("Ride"), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(10) })
            addView(statusSlot)
        }
        val header = LinearLayout(ui.ctx).apply {
            StudioNodes.mark(this, "header-emergency", StudioIdentity.Policy.PROTECTED)
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(4), 0, 0, 0)
            addView(ui.vstack(2, dateLine, titleRow), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Emergency.button(host) { Emergency.show(host) }, LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)).apply { marginEnd = ui.dp(8) })
            addView(avatar, LinearLayout.LayoutParams(ui.dp(46), ui.dp(46)))
        }

        rideOffRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(rideHint, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(10) })
            addView(endRideButton)
        }
        rideMain = ui.vstack(
            6,
            ui.caption("Current Ride"),
            LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(rideValue, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(rideTop)
            },
            rideTime,
            rideOffRow,
        )
        savedRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(savedText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(10) })
            addView(undoButton)
        }
        startRideRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                ui.vstack(2, ui.text("No Active Ride", 14f, Palette.TEXT, Ui.Weight.MEDIUM), ui.text("Start tracking or log a past ride", 12f, Palette.MUTED)),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(10) },
            )
            addView(startRideButton)
            addView(
                ui.button("Log", Ui.Btn.SECONDARY, heightDp = 40) {
                    LogRideSheet.show(host) { refresh() }
                }.apply { setPadding(ui.dp(12), 0, ui.dp(12), 0) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = ui.dp(8)
                },
            )
        }
        rideCard = ui.card(rideMain, savedRow, startRideRow, gapDp = 0).apply {
            isClickable = true
            isFocusable = true
            setOnClickListener { host.showTab(MainActivity.Tab.TRIPS) }
        }


        val scooterImg = ImageView(ui.ctx).apply {
            StudioNodes.mark(this, "scooter-artwork")
            setImageResource(R.drawable.img_access_matte_black)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Suzuki Access 125 Matte Black"
        }
        StudioNodes.mark(scooterSubText, "scooter-subtitle")
        StudioNodes.mark(scooterMetaChip, "scooter-meta")
        val scooterLeft = ui.vstack(
            4,
            scooterMetaChip,
            ui.text("Suzuki Access 125", 17f, Palette.TEXT, Ui.Weight.BOLD),
            scooterSubText,
        ).apply {
            scooterMetaChip.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        scooterHeroCard = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.pressable(Palette.SURFACE, 20, Palette.BORDER)
            setPadding(ui.dp(16), ui.dp(10), ui.dp(12), ui.dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { host.showTab(MainActivity.Tab.BIKE) }
            addView(scooterLeft, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) })
            addView(scooterImg, LinearLayout.LayoutParams(ui.dp(132), ui.dp(84)))
        }

        val sections = mapOf<String, View>(
            "scooter" to scooterHeroCard,
            "connect" to linkButton,
            "bonded" to bondedCard,
            "low_range" to lowRangeCard,
            "panel" to panel.view,
            "chips" to panel.chips,
            "roadsense" to roadSense.view,
            "music" to musicStrip.view,
            "ride" to rideCard,
            "month" to monthCard.view,
        )
        for ((section, node) in sections) {
            StudioNodes.mark(node, "home-$section", if (section in StudioIdentity.essentialHomeSections)
                StudioIdentity.Policy.PROTECTED else StudioIdentity.Policy.APPEARANCE_ONLY)
        }
        val dt = DesignStudio.tokens(host)
        val ordered = ArrayList<View>()
        ordered += header
        for (key in dt.homeOrder) {
            val v = sections[key] ?: continue
            v.tag = "home:$key"
            if (key in StudioIdentity.safeHomeHidden(dt.homeHidden)) v.visibility = View.GONE
            ordered += v
        }
        sections.forEach { (k, v) ->
            if (k !in dt.homeOrder) {
                v.tag = "home:$k"
                ordered += v
            }
        }
        view = host.page(*ordered.toTypedArray())
        // The month card only fills spare room: re-checked whenever the page is laid out.
        view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitMonthCard() }
    }

    override fun onShow() {
        FuelStore.addListener(fuelListener)
        NavRepository.addListener(navListener)
        DashService.addStateListener(stateListener)
        TripStore.addListener(monthListener)
        com.mayureshraval.accessnav.trips.Parking.addListener(parkedListener)
        MaintStore.addListener(monthListener)
        TripLog.addListener(tripListener)
        com.mayureshraval.accessnav.roadsense.RoadSenseLive.addListener(roadSenseListener)
        roadSense.view.removeCallbacks(roadSenseTicker)
        roadSense.view.post(roadSenseTicker)
        MusicControl.startListening(host, musicStrip.listener)
        musicStrip.view.visibility = if (prefs.showMusicBar) View.VISIBLE else View.GONE
        reloadMonth()
        refresh()
        view.postDelayed(clockTick, 30_000)
    }

    override fun onHide() {
        ThemeDecor.setRiding(false)
        NavRepository.removeListener(navListener)
        FuelStore.removeListener(fuelListener)
        DashService.removeStateListener(stateListener)
        TripStore.removeListener(monthListener)
        com.mayureshraval.accessnav.trips.Parking.removeListener(parkedListener)
        MaintStore.removeListener(monthListener)
        TripLog.removeListener(tripListener)
        com.mayureshraval.accessnav.roadsense.RoadSenseLive.removeListener(roadSenseListener)
        roadSense.view.removeCallbacks(roadSenseTicker)
        MusicControl.stopListening(musicStrip.listener)
        view.removeCallbacks(clockTick)
    }

    private val clockTick = object : Runnable {
        override fun run() {
            reloadMonth()
            refresh()
            view.postDelayed(this, 30_000)
        }
    }

    private fun refresh() {
        val name = prefs.clusterName
        val state = DashService.linkState
        val running = DashService.instance != null

        // Maps updates about every second: only rebuild the pill when it changes.
        val pillKey = "$state $running ${DashService.bluetoothOff}"
        if (pillKey != shownPill) {
            shownPill = pillKey
            statusSlot.removeAllViews()
            statusSlot.addView(pill(state, running))
        }

        avatar.show(prefs.avatar, prefs.riderName)
        val nav = NavRepository.current
        dateLine.text = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE", Locale.US)) +
            " · " + formatTime(LocalTime.now())
        val live = DashService.liveBike
        ThemeDecor.setRiding((live?.speedKmh ?: 0) >= 5)
        val data = live ?: prefs.lastBike
        val range = data?.takeIf { it.fuelBars != null }?.let { FuelStore.range(host, it.odoKm, it.fuelBars) }
        val activeTheme = VisualTheme.find(prefs.visualTheme)
        scooterMetaChip.text = activeTheme?.homeTag ?: "SuperAccess 125"
        scooterMetaChip.setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3))
        startRideButton.text = activeTheme?.startRideLabel ?: "Start Ride"
        startRideButton.setPadding(ui.dp(12), 0, ui.dp(12), 0)
        scooterSubText.text = if (live != null) "Live telemetry · Matte Black ABS" else "Matte Black ABS · Ride Connect"
        bondedCard.visibility = if (DashService.isBikeBonded(host)) View.VISIBLE else View.GONE
        val low = prefs.lowRangeKm
        lowRangeCard.visibility = if (live != null && range != null && low > 0 && range.km < low) View.VISIBLE else View.GONE
        lowRangeTitle.text = "Low Range · ≈ ${range?.km ?: 0} km"
        panel.render(
            nav = nav,
            data = data,
            live = live != null,
            etaText = nav?.eta?.let { formatTime(it) },
            range = range,
            syncNote = when {
                live != null || data != null -> null
                name != null -> "Turn the ignition on once to see fuel, ODO and trip meters here."
                else -> "Pair your bike in Settings to get started."
            },
            // Hidden while live, and during a route so turn instructions get the full width.
            syncedAt = if (live == null && data != null && nav == null) formatWhen(prefs.lastBikeAt) else null,
            parked = if (live == null && nav == null) {
                com.mayureshraval.accessnav.trips.Parking.retryName(host)
                com.mayureshraval.accessnav.trips.Parking.get(host)
            } else {
                null
            },
        )

        val ride = if (prefs.recordTrips) TripLog.active(host) else null
        val justEnded = ended
        rideCard.visibility = View.VISIBLE
        rideMain.visibility = if (ride != null) View.VISIBLE else View.GONE
        savedRow.visibility = if (ride == null && justEnded != null) View.VISIBLE else View.GONE
        startRideRow.visibility = if (ride == null && justEnded == null) View.VISIBLE else View.GONE
        if (justEnded != null) savedText.text = "Ride Saved · " + TripFormat.distance(justEnded.trip.distanceKm)
        if (ride != null) {
            val trip = ride.toTrip()
            rideValue.text = TripFormat.distance(ride.distanceKm) + " · " + TripFormat.duration(trip.durationSeconds)
            rideTop.text = "Top ${ride.topSpeed} km/h"
            val still = trip.trafficSeconds
            rideTime.text = "Riding ${TripFormat.duration(trip.movingSeconds)}" +
                (if (still >= 60) " · Stationary ${TripFormat.duration(still)}" else "") +
                (if (trip.stops > 0) " · ${trip.stops} " + (if (trip.stops == 1) "stop" else "stops") else "")
            val endsAt = TripLog.endsAt(host)
            rideOffRow.visibility = View.VISIBLE
            rideHint.text = when {
                endsAt == null -> "Active ride · tap Trips to view history"
                com.mayureshraval.accessnav.nav.RouteWatch.isOpen(host) -> "Route open · ride continues"
                else -> {
                    val leftMs = (endsAt - Clock.now()).coerceAtLeast(1_000L)
                    if (leftMs <= 60_000L) "Key off · ends in ${(leftMs + 999) / 1000} s"
                    else {
                        val left = (leftMs + 59_999) / 60_000
                        "Key off · ends in $left min"
                    }
                }
            }
        }

        // Follows the actual link: while the bike is away the app keeps looking
        // for it in the background, and the button stops that instead.
        when {
            state == ClusterLink.State.READY -> {
                linkButton.text = "Disconnect"
                linkButton.background = ui.accentPressable(16)
                linkButton.setTextColor(Palette.ON_ACCENT)
            }
            running -> {
                linkButton.text = "Stop Searching For Bike"
                linkButton.background = ui.pressable(Palette.SURFACE, 16, Palette.BORDER)
                linkButton.setTextColor(Palette.TEXT)
            }
            else -> {
                linkButton.text = "Connect"
                linkButton.background = ui.accentPressable(16)
                linkButton.setTextColor(Palette.ON_ACCENT)
            }
        }
    }

    private var shownPill: String? = null

    private fun pill(state: ClusterLink.State, running: Boolean): View = when (state) {
        ClusterLink.State.READY -> ui.pill("Connected", Palette.OK, Palette.OK_BG)
        ClusterLink.State.CONNECTING -> ui.pill("Waiting", Palette.WARN, Palette.WARN_BG)
        ClusterLink.State.DISCONNECTED -> when {
            running && DashService.bluetoothOff -> ui.pill("Bluetooth Off", Palette.WARN, Palette.WARN_BG)
            else -> ui.pill(if (running) "Searching" else "Stopped", Palette.MUTED, Palette.INSET)
        }
    }

    /** End Ride: saves the ride now, with Undo offered for a few seconds. */
    private fun endRide() {
        val e = TripLog.endRide(host)
        if (e == null) {
            host.toast("Ride ended · too short to save")
        } else {
            ended = e
            view.removeCallbacks(endedTimeout)
            view.postDelayed(endedTimeout, UNDO_MS)
        }
        refresh()
    }

    private fun undoEnd() {
        val e = ended ?: return
        ended = null
        view.removeCallbacks(endedTimeout)
        TripLog.undoEnd(host, e)
        refresh()
    }

    private fun reloadMonth() {
        monthCard.reload()
        fitMonthCard()
    }

    /**
     * Shows as much of the month card as fits above the tab bar without making
     * the page scroll: the reminder line goes first, then the whole card.
     */
    private fun fitMonthCard() {
        val page = view as? ViewGroup ?: return
        val column = page.getChildAt(0) as? LinearLayout ?: return
        if (page.height == 0 || rideCard.bottom == 0) return
        val card = monthCard.view
        val row = monthCard.reminderRow
        val gap = ui.dp(14)
        // Page height without the card in it.
        val shown = card.visibility == View.VISIBLE
        val without: Int = rideCard.bottom + column.paddingBottom - (if (shown) card.height + gap else 0)
        val room: Int = page.height - without - gap
        // Measuring alone never asks for a new layout, so this can't loop.
        val inner = column.width - column.paddingLeft - column.paddingRight
        val any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        card.measure(View.MeasureSpec.makeMeasureSpec(inner, View.MeasureSpec.EXACTLY), any)
        row.measure(View.MeasureSpec.makeMeasureSpec(inner - card.paddingLeft - card.paddingRight, View.MeasureSpec.EXACTLY), any)
        val lineH = row.measuredHeight + ui.dp(10)
        val withoutLine: Int = card.measuredHeight - (if (row.visibility == View.VISIBLE) lineH else 0)
        fun heightWith(line: Boolean): Int = withoutLine + (if (line) lineH else 0)
        val wantLine = monthCard.hasReminder && heightWith(true) <= room
        val wantCard = wantLine || heightWith(false) <= room
        val lineVis = if (wantLine) View.VISIBLE else View.GONE
        val cardVis = if (wantCard) View.VISIBLE else View.GONE
        // Only touch what changed, so this settles after one more layout.
        if (row.visibility == lineVis && card.visibility == cardVis) return
        // Changed after this layout pass, not during it: a change made inside
        // the pass can be dropped, leaving a blank gap where the card was.
        view.post {
            row.visibility = lineVis
            card.visibility = cardVis
            view.requestLayout()
        }
    }

    /** Two short lines, the day then the time: "Today" / "3:22 PM". */
    private fun formatWhen(ms: Long): String? {
        if (ms <= 0) return null
        val t = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
        val today = java.time.LocalDate.now()
        val time = formatTime(t.toLocalTime())
        val day = when (t.toLocalDate()) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> t.format(DateTimeFormatter.ofPattern("d MMM", Locale.US))
        }
        return "$day\n$time"
    }

    private fun toggleLink() {
        if (DashService.instance != null) DashService.stop(host) else host.startLink()
        view.postDelayed({ refresh() }, 400)
    }

    private fun formatDistance(m: Double): String =
        if (m < 1000) "${(m / 10).toInt() * 10} m" else String.format(Locale.US, "%.1f km", m / 1000)

    private fun formatTime(t: LocalTime): String =
        t.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(host)) "HH:mm" else "h:mm a", Locale.US))

    private companion object {
        /** How long Undo is offered after End Ride. */
        const val UNDO_MS = 5_000L
    }
}
