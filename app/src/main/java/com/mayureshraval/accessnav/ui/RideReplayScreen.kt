package com.mayureshraval.accessnav.ui

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import com.mayureshraval.accessnav.roadsense.RoadSenseCorrectionStore
import com.mayureshraval.accessnav.roadsense.RoadSenseCorrections
import com.mayureshraval.accessnav.trips.ProblemSpot
import com.mayureshraval.accessnav.trips.ReplayEvent
import com.mayureshraval.accessnav.trips.ReplayEventKind
import com.mayureshraval.accessnav.trips.RideEventLog
import com.mayureshraval.accessnav.trips.RideReplay
import com.mayureshraval.accessnav.trips.RoutePoint
import com.mayureshraval.accessnav.trips.RouteStore
import com.mayureshraval.accessnav.trips.Trip
import com.mayureshraval.accessnav.trips.TripFormat
import com.mayureshraval.accessnav.trips.TripStore
import com.mayureshraval.accessnav.util.Prefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Interactive trip replay with GPS accuracy, speed, prompts, reroutes, RoadSense events, jump-to-spot, and section export. */
class RideReplayScreen(host: MainActivity, private val tripId: Long) : Screen(host) {

    private val handler = Handler(Looper.getMainLooper())
    private var trip: Trip? = null
    private var points: List<RoutePoint> = emptyList()
    private var events: List<ReplayEvent> = emptyList()
    private var problems: List<ProblemSpot> = emptyList()
    private var currentIndex = 0
    private var playing = false
    private var speedMultiplier = 2

    private val title = ui.text("Ride Replay", 20f, Palette.TEXT, Ui.Weight.BOLD)
    private val subtitle = ui.text("", 12f, Palette.MUTED)
    private val mapView = RouteView(ui.ctx, zoomable = true)
    private val timeText = ui.text("--:--:--", 15f, Palette.TEXT, Ui.Weight.BOLD)
    private val speedText = ui.text("0 km/h", 15f, Palette.ACCENT, Ui.Weight.BOLD)
    private val accuracyText = ui.text("GPS: —", 12f, Palette.MUTED)
    private val promptText = ui.text("No spoken prompt at this moment", 13f, Palette.TEXT)
    private val eventBadge = ui.text("", 12f, Palette.WARN)
    private val scrubber = SeekBar(ui.ctx)
    private val playBtn = ui.button("Play", Ui.Btn.PRIMARY, 44) { togglePlay() }
    private val speedBtn = ui.button("2×", Ui.Btn.SECONDARY, 44) { cycleSpeed() }
    private val exportBtn = ui.button("Export Section", Ui.Btn.SECONDARY, 44) { exportCurrentSection() }
    private val spotsList = ui.listCard()

    private val ticker = object : Runnable {
        override fun run() {
            if (!playing || points.isEmpty()) return
            val step = speedMultiplier.coerceAtLeast(1)
            val next = (currentIndex + step).coerceAtMost(points.lastIndex)
            currentIndex = next
            renderFrame()
            if (currentIndex >= points.lastIndex) {
                playing = false
                playBtn.text = "Play"
            } else {
                handler.postDelayed(this, 350L)
            }
        }
    }

    override val view: View

    init {
        val back = ui.text("‹", 30f, Palette.TEXT).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Back to Trip"
            setPadding(ui.dp(4), 0, ui.dp(14), ui.dp(4))
            setOnClickListener { host.showTrip(tripId) }
        }
        val header = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(back)
            addView(ui.vstack(2, title, subtitle), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        mapView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(250))

        scrubber.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && points.isNotEmpty()) {
                    currentIndex = progress.coerceIn(0, points.lastIndex)
                    renderFrame()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        val telemetryRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(timeText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(speedText)
        }

        val mapCard = ui.card(mapView, scrubber, telemetryRow, accuracyText, promptText, eventBadge, gapDp = 8, padDp = 12)
        val controlsRow = ui.hstack(8, playBtn, speedBtn, exportBtn, weighted = true)

        view = host.page(
            header,
            mapCard,
            controlsRow,
            ui.text("Jump to problem spots", 16f, Palette.TEXT, Ui.Weight.BOLD),
            spotsList,
        )
    }

    override fun onShow() {
        val loadedTrip = TripStore.all(host).firstOrNull { it.id == tripId }
        if (loadedTrip == null) {
            host.showTab(MainActivity.Tab.TRIPS)
            return
        }
        trip = loadedTrip
        title.text = "Replay · ${TripFormat.title(loadedTrip)}"
        subtitle.text = TripFormat.span(loadedTrip, DateFormat.is24HourFormat(host))

        val loadedPts = RouteStore.points(host, loadedTrip)
        points = loadedPts
        events = RideEventLog.load(host, loadedTrip.id)
        val corrections = RoadSenseCorrectionStore.labelsMap(host)
        val correctedJerks = RoadSenseCorrections.applyCorrections(loadedTrip.id, loadedTrip.jerks, corrections)
        problems = RideReplay.findProblemSpots(points, events, correctedJerks)

        mapView.set(points, Prefs.ROUTE_SPEED)
        val problemIndices = problems.mapNotNull { spot ->
            RideReplay.indexAt(points, spot.atMs).takeIf { it >= 0 }
        }.toSet()
        mapView.setProblemSpots(problemIndices)

        scrubber.max = (points.size - 1).coerceAtLeast(0)
        currentIndex = 0
        playing = false
        playBtn.text = "Play"
        playBtn.isEnabled = points.size >= 2
        exportBtn.isEnabled = points.isNotEmpty() || events.isNotEmpty()

        renderSpotsList()
        renderFrame()
    }

    override fun onHide() {
        playing = false
        handler.removeCallbacks(ticker)
    }

    private fun togglePlay() {
        if (points.size < 2) return
        playing = !playing
        playBtn.text = if (playing) "Pause" else "Play"
        handler.removeCallbacks(ticker)
        if (playing) {
            if (currentIndex >= points.lastIndex) currentIndex = 0
            handler.post(ticker)
        }
    }

    private fun cycleSpeed() {
        speedMultiplier = when (speedMultiplier) {
            1 -> 2
            2 -> 4
            4 -> 8
            else -> 1
        }
        speedBtn.text = "${speedMultiplier}×"
    }

    private fun renderSpotsList() {
        spotsList.removeAllViews()
        if (problems.isEmpty()) {
            spotsList.addView(ui.text("No reroutes, GPS drops, or RoadSense impacts logged for this ride.", 13f, Palette.MUTED))
            return
        }
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        problems.forEach { spot ->
            val icon = when (spot.kind) {
                ReplayEventKind.REROUTE -> "↻ Reroute"
                ReplayEventKind.LOW_ACCURACY -> "◎ GPS drop"
                ReplayEventKind.ROADSENSE -> "⚠ RoadSense"
                else -> spot.kind.label
            }
            spotsList.addView(
                ui.row(
                    "$icon · ${fmt.format(Date(spot.atMs))}",
                    "${spot.reason} · ${String.format(Locale.US, "%.5f, %.5f", spot.lat, spot.lng)}",
                    trailing = ui.text("Jump ›", 13f, Palette.ACCENT),
                ).apply {
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        playing = false
                        playBtn.text = "Play"
                        handler.removeCallbacks(ticker)
                        val idx = RideReplay.indexAt(points, spot.atMs)
                        if (idx >= 0) {
                            currentIndex = idx
                            renderFrame()
                        }
                    }
                },
            )
        }
    }

    private fun renderFrame() {
        if (points.isEmpty()) {
            timeText.text = "No GPS track"
            speedText.text = "—"
            accuracyText.text = "GPS: unavailable"
            promptText.text = "No recorded route points for this trip."
            eventBadge.visibility = View.GONE
            return
        }
        val p = points[currentIndex.coerceIn(0, points.lastIndex)]
        scrubber.progress = currentIndex
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        timeText.text = fmt.format(Date(p.at))
        speedText.text = "${p.speedKmh} km/h"

        val acc = RideReplay.accuracyAt(events, p.at)
        accuracyText.text = if (acc != null) {
            "GPS ±${acc.toInt()} m · ${String.format(Locale.US, "%.5f, %.5f", p.lat, p.lng)}"
        } else {
            "GPS accuracy not logged · ${String.format(Locale.US, "%.5f, %.5f", p.lat, p.lng)}"
        }

        val prompt = RideReplay.promptAt(events, p.at)
        promptText.text = prompt?.detail?.takeIf { it.isNotBlank() }?.let { "Prompt: $it" }
            ?: "No spoken prompt nearby"

        val nearbyProblem = problems.firstOrNull { kotlin.math.abs(it.atMs - p.at) <= 8_000L }
        if (nearbyProblem != null) {
            eventBadge.visibility = View.VISIBLE
            eventBadge.text = "Problem spot: ${nearbyProblem.reason}"
        } else {
            eventBadge.visibility = View.GONE
        }

        mapView.setReplayCursor(currentIndex, acc)
    }

    private fun exportCurrentSection() {
        val t = trip ?: return
        val center = points.getOrNull(currentIndex)?.at ?: t.start
        val corrections = RoadSenseCorrectionStore.labelsMap(host)
        val correctedJerks = RoadSenseCorrections.applyCorrections(t.id, t.jerks, corrections)
        val csv = RideReplay.exportSectionCsv(
            tripTitle = TripFormat.title(t),
            points = points,
            events = events,
            jerks = correctedJerks,
            centerAtMs = center,
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_SUBJECT, "AccessNav Replay: ${TripFormat.title(t)}")
            putExtra(Intent.EXTRA_TEXT, csv)
        }
        host.startActivity(Intent.createChooser(send, "Export replay section"))
    }
}
