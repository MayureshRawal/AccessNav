package com.mayureshraval.accessnav.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import com.mayureshraval.accessnav.roadsense.Jerk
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

/**
 * Interactive navigation-style Ride Replay:
 * - Moves a rotated bike marker along the route (single ride OR full-day timeline)
 * - Plays recorded spoken prompts aloud via TextToSpeech as the timeline reaches them
 * - Displays live GPS accuracy halo, speed, reroutes, and RoadSense events
 * - Lets you jump straight to any problem spot and export that ±60 s section as CSV
 */
class RideReplayScreen(
    host: MainActivity,
    private val tripId: Long,
    initialDayMode: Boolean = false,
) : Screen(host) {

    private val handler = Handler(Looper.getMainLooper())
    private var dayMode = initialDayMode
    private var trip: Trip? = null
    private var currentTitle = "Ride Replay"
    private var points: List<RoutePoint> = emptyList()
    private var events: List<ReplayEvent> = emptyList()
    private var jerks: List<Jerk> = emptyList()
    private var problems: List<ProblemSpot> = emptyList()
    private var currentIndex = 0
    private var lastSpokenAtMs = Long.MIN_VALUE
    private var playing = false
    private var voiceEnabled = true
    private var speedMultiplier = 2

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val title = ui.text("Ride Replay", 19f, Palette.TEXT, Ui.Weight.BOLD)
    private val subtitle = ui.text("", 12f, Palette.MUTED)
    private val scopeBtn = ui.button(if (initialDayMode) "This Ride" else "Full Day", Ui.Btn.SECONDARY, 36) { toggleScope() }
    private val mapView = RouteView(ui.ctx, zoomable = true)
    private val timeText = ui.text("--:--:--", 15f, Palette.TEXT, Ui.Weight.BOLD)
    private val speedText = ui.text("0 km/h", 15f, Palette.ACCENT, Ui.Weight.BOLD)
    private val accuracyText = ui.text("GPS: —", 12f, Palette.MUTED)
    private val promptText = ui.text("No spoken prompt at this moment", 13f, Palette.TEXT)
    private val eventBadge = ui.text("", 12f, Palette.WARN)
    private val scrubber = SeekBar(ui.ctx).also(ui::styleSlider)
    private val playBtn = ui.button("Play", Ui.Btn.PRIMARY, 44) { togglePlay() }
    private val speedBtn = ui.button("2×", Ui.Btn.SECONDARY, 44) { cycleSpeed() }
    private val voiceBtn = ui.button("Voice On", Ui.Btn.SECONDARY, 44) { toggleVoice() }
    private val exportBtn = ui.button("Export", Ui.Btn.SECONDARY, 44) { exportCurrentSection() }
    private val spotsList = ui.listCard()

    private val ticker = object : Runnable {
        override fun run() {
            if (!playing || points.isEmpty()) return
            val prevAt = points[currentIndex.coerceIn(0, points.lastIndex)].at
            val step = speedMultiplier.coerceAtLeast(1)
            val next = (currentIndex + step).coerceAtMost(points.lastIndex)
            currentIndex = next
            val currAt = points[currentIndex].at
            playPromptsBetween(prevAt, currAt)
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
            addView(scopeBtn)
        }
        mapView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(260))

        scrubber.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && points.isNotEmpty()) {
                    currentIndex = progress.coerceIn(0, points.lastIndex)
                    lastSpokenAtMs = points[currentIndex].at - 1L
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
        val controlsRow = ui.hstack(6, playBtn, speedBtn, voiceBtn, exportBtn, weighted = true)

        view = host.page(
            header,
            mapCard,
            controlsRow,
            ui.text("Jump to problem spots", 16f, Palette.TEXT, Ui.Weight.BOLD),
            spotsList,
        )
    }

    override fun onShow() {
        ensureTts()
        loadTimeline()
    }

    override fun onHide() {
        playing = false
        handler.removeCallbacks(ticker)
        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsReady = false
    }

    private fun ensureTts() {
        if (tts != null) return
        tts = TextToSpeech(host.applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                runCatching { tts?.language = Locale.forLanguageTag(prefs.navVoiceLocale.ifBlank { "en-IN" }) }
            }
        }
    }

    private fun toggleScope() {
        playing = false
        handler.removeCallbacks(ticker)
        tts?.stop()
        dayMode = !dayMode
        loadTimeline()
    }

    private fun toggleVoice() {
        voiceEnabled = !voiceEnabled
        voiceBtn.text = if (voiceEnabled) "Voice On" else "Muted"
        if (!voiceEnabled) tts?.stop()
    }

    private fun loadTimeline() {
        val allTrips = TripStore.all(host)
        val loadedTrip = allTrips.firstOrNull { it.id == tripId }
        if (loadedTrip == null) {
            host.showTab(MainActivity.Tab.TRIPS)
            return
        }
        trip = loadedTrip
        val corrections = RoadSenseCorrectionStore.labelsMap(host)
        scopeBtn.text = if (dayMode) "This Ride" else "Full Day"

        if (dayMode) {
            val dayKey = RideReplay.dayKeyOf(loadedTrip.start)
            val timeline = RideReplay.buildDayTimeline(
                dayKey = dayKey,
                allTrips = allTrips,
                routeLookup = { RouteStore.points(host, it) },
                eventsLookup = { RideEventLog.load(host, it.id) },
                jerksLookup = { RoadSenseCorrections.applyCorrections(it.id, it.jerks, corrections) },
            )
            currentTitle = "Full Day · $dayKey"
            title.text = currentTitle
            subtitle.text = "${timeline.tripCount} ride(s) stitched chronologically"
            points = timeline.points
            events = timeline.events
            jerks = timeline.jerks
            if (timeline.paths.size >= 2) {
                mapView.setPaths(timeline.paths, Prefs.ROUTE_SPEED)
            } else {
                mapView.set(points, Prefs.ROUTE_SPEED)
            }
        } else {
            currentTitle = TripFormat.title(loadedTrip)
            title.text = "Replay · $currentTitle"
            subtitle.text = TripFormat.span(loadedTrip, DateFormat.is24HourFormat(host))
            points = RouteStore.points(host, loadedTrip)
            events = RideEventLog.load(host, loadedTrip.id)
            jerks = RoadSenseCorrections.applyCorrections(loadedTrip.id, loadedTrip.jerks, corrections)
            mapView.set(points, Prefs.ROUTE_SPEED)
        }

        problems = RideReplay.findProblemSpots(points, events, jerks)
        val problemIndices = problems.mapNotNull { spot ->
            RideReplay.indexAt(points, spot.atMs).takeIf { it >= 0 }
        }.toSet()
        mapView.setProblemSpots(problemIndices)

        scrubber.max = (points.size - 1).coerceAtLeast(0)
        currentIndex = 0
        lastSpokenAtMs = points.firstOrNull()?.at?.minus(1L) ?: Long.MIN_VALUE
        playing = false
        playBtn.text = "Play"
        playBtn.isEnabled = points.size >= 2
        exportBtn.isEnabled = points.isNotEmpty() || events.isNotEmpty()

        renderSpotsList()
        renderFrame()
    }

    private fun togglePlay() {
        if (points.size < 2) return
        playing = !playing
        playBtn.text = if (playing) "Pause" else "Play"
        handler.removeCallbacks(ticker)
        if (playing) {
            if (currentIndex >= points.lastIndex) {
                currentIndex = 0
                lastSpokenAtMs = points[0].at - 1L
            }
            handler.post(ticker)
        } else {
            tts?.stop()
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

    private fun playPromptsBetween(prevAtMs: Long, currAtMs: Long) {
        if (!voiceEnabled || !ttsReady) return
        val due = events.filter {
            it.kind == ReplayEventKind.PROMPT &&
                it.detail.isNotBlank() &&
                it.atMs > maxOf(prevAtMs, lastSpokenAtMs) &&
                it.atMs <= currAtMs
        }.sortedBy { it.atMs }
        val latest = due.lastOrNull() ?: return
        lastSpokenAtMs = latest.atMs
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, (prefs.navVoiceVolume / 100f).coerceIn(0.2f, 1f))
        }
        tts?.speak(latest.detail, TextToSpeech.QUEUE_FLUSH, params, "replay_${latest.atMs}")
    }

    private fun renderSpotsList() {
        spotsList.removeAllViews()
        if (problems.isEmpty()) {
            spotsList.addView(ui.text("No reroutes, GPS drops, or RoadSense impacts logged in this timeline.", 13f, Palette.MUTED))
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
                        tts?.stop()
                        val idx = RideReplay.indexAt(points, spot.atMs)
                        if (idx >= 0) {
                            currentIndex = idx
                            lastSpokenAtMs = points[idx].at - 1L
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
            promptText.text = "No recorded route points for this timeline."
            eventBadge.visibility = View.GONE
            return
        }
        val idx = currentIndex.coerceIn(0, points.lastIndex)
        val p = points[idx]
        scrubber.progress = idx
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
        promptText.text = prompt?.detail?.takeIf { it.isNotBlank() }?.let { "🔊 Prompt: $it" }
            ?: "No spoken prompt nearby"

        val nearbyProblem = problems.firstOrNull { kotlin.math.abs(it.atMs - p.at) <= 8_000L }
        if (nearbyProblem != null) {
            eventBadge.visibility = View.VISIBLE
            eventBadge.text = "Problem spot: ${nearbyProblem.reason}"
        } else {
            eventBadge.visibility = View.GONE
        }

        val heading = if (points.size >= 2) {
            val prev = points[(idx - 1).coerceAtLeast(0)]
            val next = points[(idx + 1).coerceAtMost(points.lastIndex)]
            if (prev != next) RideReplay.bearingDeg(prev, next) else null
        } else null
        mapView.setReplayCursor(idx, acc, heading)
    }

    private fun exportCurrentSection() {
        val t = trip ?: return
        val center = points.getOrNull(currentIndex)?.at ?: t.start
        val csv = RideReplay.exportSectionCsv(
            tripTitle = currentTitle,
            points = points,
            events = events,
            jerks = jerks,
            centerAtMs = center,
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_SUBJECT, "AccessNav Replay: $currentTitle")
            putExtra(Intent.EXTRA_TEXT, csv)
        }
        host.startActivity(Intent.createChooser(send, "Export replay section"))
    }
}
