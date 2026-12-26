package com.mayureshraval.accessnav.ui

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.mayureshraval.accessnav.roadsense.CalibrationProfile
import com.mayureshraval.accessnav.roadsense.LabEvent
import com.mayureshraval.accessnav.roadsense.LabSample
import com.mayureshraval.accessnav.roadsense.LabStage
import com.mayureshraval.accessnav.roadsense.RoadSenseDataRepository
import com.mayureshraval.accessnav.roadsense.RollingSensorBuffer
import com.mayureshraval.accessnav.roadsense.SpeedBucket
import com.mayureshraval.accessnav.service.DashService
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 5-stage RoadSense Calibration Lab tailored for the Suzuki Access 125.
 * Logs raw sensor samples, rolling 12-second event windows, and verified user
 * labels into `roadsense_master.db` with one-tap `RoadSense_Training_Export.zip` export.
 */
class RoadSenseLabScreen(host: MainActivity) : Screen(host), SensorEventListener {

    private val repo = RoadSenseDataRepository.get(host)
    private val sensorManager = host.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val handler = Handler(Looper.getMainLooper())
    private val rollingBuffer = RollingSensorBuffer(windowMs = 12_000L, preImpactMs = 5_000L, postImpactMs = 7_000L)

    private var activeStage: LabStage = LabStage.ENGINE_IDLE
    private var recording = false
    private var stageStartedAtMs = 0L
    private var lastSampleAtMs = 0L
    private var lastAccelMag = 0.0
    private var lastDbSampleAtMs = 0L
    private var lastAutoEventAtMs = 0L
    private var latestGx = 0.0
    private var latestGy = 0.0
    private var latestGz = 0.0
    private var latestAccel = 0.0
    private var latestGyro = 0.0
    private var latestJerk = 0.0
    private var audioPrompts = false
    private var anonymizeGps = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val waveHistory = ArrayDeque<Float>()

    private lateinit var stageChipRow: LinearLayout
    private lateinit var stagePromptTitle: TextView
    private lateinit var stagePromptSub: TextView
    private lateinit var primaryBtn: TextView
    private lateinit var secondaryBtn: TextView
    private lateinit var detailRow: LinearLayout
    private lateinit var recordBtn: TextView
    private lateinit var timerTxt: TextView
    private lateinit var accelTxt: TextView
    private lateinit var gyroTxt: TextView
    private lateinit var speedTxt: TextView
    private lateinit var bufferTxt: TextView
    private lateinit var waveView: WaveformView
    private lateinit var deferredContainer: LinearLayout
    private lateinit var profileSummary: TextView
    private lateinit var statsSummary: TextView
    private lateinit var audioToggleBtn: TextView
    private lateinit var anonToggleBtn: TextView

    private val uiTicker = object : Runnable {
        override fun run() {
            refreshLiveMetrics()
            handler.postDelayed(this, 180L)
        }
    }

    override val view: View by lazy { build() }

    private fun build(): View {
        stageChipRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        stagePromptTitle = ui.text("", 18f, Palette.TEXT, Ui.Weight.BOLD)
        stagePromptSub = ui.text("", 12.5f, Palette.MUTED)

        primaryBtn = makeBigActionButton(activeStage.primaryLabel, Palette.ACCENT, Palette.ON_ACCENT) {
            onPrimaryAnswer()
        }
        secondaryBtn = makeBigActionButton(activeStage.secondaryLabel, Palette.INSET, Palette.TEXT) {
            onSecondaryAnswer()
        }
        detailRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val promptCard = ui.vstack(
            10,
            ui.text("ROADSENSE LAB · ACCESS 125", 10.5f, Palette.ACCENT, Ui.Weight.BOLD).apply {
                letterSpacing = 0.08f
            },
            stagePromptTitle,
            stagePromptSub,
            ui.hstack(10, primaryBtn, secondaryBtn, weighted = true),
            detailRow,
        ).apply {
            background = ui.cardSurface(Palette.SHEET, 18, Palette.BORDER)
            setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
        }

        timerTxt = ui.text("Ready", 12.5f, Palette.ACCENT, Ui.Weight.BOLD)
        recordBtn = ui.text("● Start Capture", 13f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            minimumHeight = ui.dp(42)
            setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8))
            background = ui.accentPressable(14)
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleRecording() }
        }
        accelTxt = ui.text("0.00 m/s²", 14f, Palette.TEXT, Ui.Weight.BOLD)
        gyroTxt = ui.text("0.00 rad/s", 14f, Palette.TEXT, Ui.Weight.BOLD)
        speedTxt = ui.text("0 km/h · 0-10", 14f, Palette.TEXT, Ui.Weight.BOLD)
        bufferTxt = ui.text("12s buffer · 0 samples", 11.5f, Palette.MUTED)
        waveView = WaveformView(host)

        val liveCard = ui.vstack(
            10,
            LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    ui.text("Live Sensors & Rolling Buffer", 14f, Palette.TEXT, Ui.Weight.BOLD),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(timerTxt)
            },
            waveView,
            ui.hstack(
                8,
                metricBox("ACCEL", accelTxt),
                metricBox("GYRO", gyroTxt),
                metricBox("SPEED", speedTxt),
                weighted = true,
            ),
            LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(bufferTxt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(recordBtn)
            },
        ).apply {
            background = ui.cardSurface(Palette.SHEET, 18, Palette.BORDER)
            setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
        }

        deferredContainer = ui.vstack(8)
        val deferredCard = ui.vstack(
            8,
            ui.text("Deferred Confirmations", 14f, Palette.TEXT, Ui.Weight.BOLD),
            ui.text("Auto-detected impacts stay unverified until you confirm them below.", 11.5f, Palette.MUTED),
            deferredContainer,
        ).apply {
            background = ui.cardSurface(Palette.SHEET, 18, Palette.BORDER)
            setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
        }

        profileSummary = ui.text("", 12f, Palette.TEXT)
        statsSummary = ui.text("", 12f, Palette.MUTED)
        audioToggleBtn = makeToggleChip("Audio Prompts: Off") {
            audioPrompts = !audioPrompts
            if (audioPrompts) initTts()
            audioToggleBtn.text = if (audioPrompts) "Audio Prompts: On" else "Audio Prompts: Off"
            styleToggleChip(audioToggleBtn, audioPrompts)
        }
        anonToggleBtn = makeToggleChip("Anonymize GPS: Off") {
            anonymizeGps = !anonymizeGps
            anonToggleBtn.text = if (anonymizeGps) "Anonymize GPS: On" else "Anonymize GPS: Off"
            styleToggleChip(anonToggleBtn, anonymizeGps)
        }
        val computeBtn = ui.button("Compute Profile", Ui.Btn.SECONDARY, 42) {
            Thread {
                val p = repo.recomputeAndSaveProfile()
                handler.post {
                    renderProfile(p)
                    host.toast("Calibration profile updated (${p.verifiedEventCount} verified events)")
                }
            }.start()
        }
        val exportBtn = ui.button("Export ZIP", Ui.Btn.PRIMARY, 42) {
            exportTrainingZip()
        }
        val clearBtn = ui.button("Clear Lab Data", Ui.Btn.SECONDARY, 40) {
            AlertDialog.Builder(host, host.dialogTheme)
                .setTitle("Clear RoadSense Lab data?")
                .setMessage("Deletes all samples, events, labels, and saved calibration profiles from roadsense_master.db.")
                .setPositiveButton("Clear") { _, _ ->
                    repo.clearAll()
                    rollingBuffer.clear()
                    handler.postDelayed({ refreshAll() }, 250L)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        val labCard = ui.vstack(
            10,
            ui.text("Collective Database & Export", 14f, Palette.TEXT, Ui.Weight.BOLD),
            statsSummary,
            profileSummary,
            ui.hstack(8, audioToggleBtn, anonToggleBtn, weighted = true),
            ui.hstack(8, computeBtn, exportBtn, weighted = true),
            ui.text(
                "Optional face-tracking landmarks & voice keywords stay on-device only (no video saved).",
                11f,
                Palette.MUTED,
            ),
            clearBtn,
        ).apply {
            background = ui.cardSurface(Palette.SHEET, 18, Palette.BORDER)
            setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
        }

        val body = ui.vstack(
            12,
            ui.text("Activity · RoadSense Lab", 22f, Palette.TEXT, Ui.Weight.BOLD),
            stageChipRow,
            promptCard,
            liveCard,
            deferredCard,
            labCard,
        ).apply {
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(24))
        }

        return ScrollView(host).apply {
            isFillViewport = true
            addView(body)
        }.also {
            renderStageChips()
            renderActiveStage()
            refreshAll()
        }
    }

    override fun onShow() {
        refreshAll()
        accelSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        gyroSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        handler.removeCallbacks(uiTicker)
        handler.post(uiTicker)
    }

    override fun onHide() {
        sensorManager.unregisterListener(this)
        handler.removeCallbacks(uiTicker)
        if (recording) {
            recording = false
            updateRecordButton()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val now = System.currentTimeMillis()
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                latestGx = event.values[0].toDouble()
                latestGy = event.values[1].toDouble()
                latestGz = event.values[2].toDouble()
                latestGyro = sqrt(latestGx * latestGx + latestGy * latestGy + latestGz * latestGz)
            }
            Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0].toDouble()
                val ay = event.values[1].toDouble()
                var az = event.values[2].toDouble()
                if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                    az -= SensorManager.GRAVITY_EARTH.toDouble()
                }
                val mag = sqrt(ax * ax + ay * ay + az * az)
                val dtSec = if (lastSampleAtMs > 0L) ((now - lastSampleAtMs) / 1000.0).coerceAtLeast(0.01) else 0.02
                val jerk = abs(mag - lastAccelMag) / dtSec
                lastAccelMag = mag
                lastSampleAtMs = now
                latestAccel = mag
                latestJerk = jerk

                waveHistory.addLast(mag.toFloat().coerceAtMost(14f))
                while (waveHistory.size > 64) waveHistory.removeFirst()

                val speedKmh = (DashService.liveBike?.speedKmh ?: 0).toDouble()
                val sample = LabSample(
                    atMs = now,
                    ax = ax, ay = ay, az = az,
                    gx = latestGx, gy = latestGy, gz = latestGz,
                    jerk = jerk,
                    speedKmh = speedKmh,
                    lat = null, lng = null,
                    stage = activeStage,
                )
                rollingBuffer.add(sample)

                if (recording && now - lastDbSampleAtMs >= 100L) {
                    lastDbSampleAtMs = now
                    repo.recordSample(sample)
                }

                // Auto-capture strong impact events into the deferred confirmation queue using the 12s buffer.
                if (recording && activeStage.isEventBased && mag >= 4.2 && now - lastAutoEventAtMs >= 3_500L) {
                    lastAutoEventAtMs = now
                    captureEventSnapshot(activeStage, mag, jerk, speedKmh, verifiedLabel = null, deferred = true)
                    speak(activeStage.prompt)
                }
            }
        }
    }

    private fun toggleRecording() {
        recording = !recording
        if (recording) {
            stageStartedAtMs = System.currentTimeMillis()
            lastDbSampleAtMs = 0L
            speak("${activeStage.title} started. ${activeStage.prompt}")
            host.toast("Capturing ${activeStage.shortTitle}…")
        } else {
            host.toast("Capture paused")
            refreshAll()
        }
        updateRecordButton()
    }

    private fun updateRecordButton() {
        recordBtn.text = if (recording) "■ Stop Capture" else "● Start Capture"
        recordBtn.background = if (recording) {
            ui.rounded(Palette.DANGER, 14)
        } else {
            ui.accentPressable(14)
        }
        recordBtn.setTextColor(0xFFFFFFFF.toInt())
    }

    private fun onPrimaryAnswer() {
        if (activeStage.isEventBased) {
            val label = when (activeStage) {
                LabStage.SPEED_BREAKER -> "breaker_yes"
                LabStage.POTHOLE -> "pothole_yes"
                else -> "yes"
            }
            captureEventSnapshot(
                stage = activeStage,
                peakAccel = latestAccel,
                peakJerk = latestJerk,
                speedKmh = (DashService.liveBike?.speedKmh ?: 0).toDouble(),
                verifiedLabel = label,
                deferred = false,
            )
        } else {
            val label = when (activeStage) {
                LabStage.ENGINE_IDLE -> "idle_on"
                LabStage.SMOOTH_ROAD -> "smooth_${SpeedBucket.of((DashService.liveBike?.speedKmh ?: 0).toDouble()).label}"
                LabStage.ROUGH_ROAD -> "moderately_rough"
                else -> "yes"
            }
            repo.recordUserLabel(activeStage, label, source = "button")
        }
        host.toast("Saved: ${activeStage.primaryLabel}")
        refreshAll()
    }

    private fun onSecondaryAnswer() {
        val label = when (activeStage) {
            LabStage.ENGINE_IDLE -> "engine_off"
            LabStage.SMOOTH_ROAD -> "not_smooth"
            LabStage.ROUGH_ROAD -> "extremely_rough"
            LabStage.SPEED_BREAKER, LabStage.POTHOLE -> "false_alert"
        }
        repo.recordUserLabel(activeStage, label, source = "button")
        host.toast("Saved: ${activeStage.secondaryLabel}")
        refreshAll()
    }

    private fun captureEventSnapshot(
        stage: LabStage,
        peakAccel: Double,
        peakJerk: Double,
        speedKmh: Double,
        verifiedLabel: String?,
        deferred: Boolean,
    ) {
        val now = System.currentTimeMillis()
        val window = rollingBuffer.snapshotAround(now)
        val ev = LabEvent(
            id = "ev_${UUID.randomUUID().toString().take(8)}",
            stage = stage,
            startedAtMs = window.firstOrNull()?.atMs ?: (now - 5_000L),
            peakAtMs = now,
            endedAtMs = window.lastOrNull()?.atMs ?: now,
            peakAccel = peakAccel,
            peakJerk = peakJerk,
            speedKmh = speedKmh,
            lat = null,
            lng = null,
            predicted = stage.name.lowercase(Locale.US),
            verifiedLabel = verifiedLabel,
            deferred = deferred,
            sampleCount = window.size,
        )
        repo.recordEvent(ev, window)
        if (verifiedLabel != null) {
            repo.confirmEventLabel(ev.id, stage, verifiedLabel, source = "button")
        }
    }

    private fun renderStageChips() {
        stageChipRow.removeAllViews()
        val stats = repo.stats()
        for (stage in LabStage.entries) {
            val selected = stage == activeStage
            val count = stats.stageCounts[stage] ?: 0
            val label = if (count > 0) "${stage.shortTitle} ✓" else stage.shortTitle
            val chip = ui.text(label, 11.5f, if (selected) Palette.ON_ACCENT else Palette.TEXT, Ui.Weight.BOLD).apply {
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(ui.dp(6), ui.dp(8), ui.dp(6), ui.dp(8))
                background = if (selected) ui.rounded(Palette.ACCENT, 12) else ui.rounded(Palette.INSET, 12, Palette.BORDER)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    activeStage = stage
                    stageStartedAtMs = if (recording) System.currentTimeMillis() else 0L
                    renderStageChips()
                    renderActiveStage()
                    speak(stage.prompt)
                }
            }
            stageChipRow.addView(
                chip,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (stage != LabStage.entries.last()) ui.dp(5) else 0
                },
            )
        }
    }

    private fun renderActiveStage() {
        stagePromptTitle.text = activeStage.prompt
        stagePromptSub.text = if (activeStage.suggestedSec > 0) {
            "${activeStage.title} · target ~${activeStage.suggestedSec}s"
        } else {
            "${activeStage.title} · logs 12s pre/post impact window"
        }
        primaryBtn.text = activeStage.primaryLabel
        secondaryBtn.text = activeStage.secondaryLabel
        detailRow.removeAllViews()
        for (choice in activeStage.detailChoices) {
            val nice = choice.replace('_', ' ').replaceFirstChar { it.uppercase() }
            val btn = ui.text(nice, 11.5f, Palette.TEXT, Ui.Weight.BOLD).apply {
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8))
                background = ui.pressable(Palette.INSET, 10, Palette.BORDER)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (activeStage.isEventBased) {
                        captureEventSnapshot(
                            stage = activeStage,
                            peakAccel = latestAccel,
                            peakJerk = latestJerk,
                            speedKmh = (DashService.liveBike?.speedKmh ?: 0).toDouble(),
                            verifiedLabel = choice,
                            deferred = false,
                        )
                    } else {
                        repo.recordUserLabel(activeStage, choice, source = "button")
                    }
                    host.toast("Logged: $nice")
                    refreshAll()
                }
            }
            detailRow.addView(
                btn,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (choice != activeStage.detailChoices.last()) ui.dp(6) else 0
                },
            )
        }
    }

    private fun refreshLiveMetrics() {
        accelTxt.text = String.format(Locale.US, "%.2f m/s²", latestAccel)
        gyroTxt.text = String.format(Locale.US, "%.2f rad/s", latestGyro)
        val spd = (DashService.liveBike?.speedKmh ?: 0).toDouble()
        speedTxt.text = "${spd.toInt()} km/h · ${SpeedBucket.of(spd).label}"
        bufferTxt.text = "12s buffer · ${rollingBuffer.size()} samples (${rollingBuffer.spanMs() / 1000}s)"
        timerTxt.text = if (recording) {
            val sec = ((System.currentTimeMillis() - stageStartedAtMs) / 1000L).coerceAtLeast(0L)
            if (activeStage.suggestedSec > 0) "REC ${sec}s / ${activeStage.suggestedSec}s" else "REC ${sec}s"
        } else {
            "Ready"
        }
        waveView.invalidate()
    }

    private fun refreshAll() {
        Thread {
            val stats = repo.stats()
            val deferred = repo.deferredEvents(8)
            val profile = repo.latestProfile()
            handler.post {
                renderStageChips()
                statsSummary.text = "Samples: ${stats.sampleCount} · Events: ${stats.eventCount} · Verified labels: ${stats.verifiedLabelCount} · Pending: ${stats.deferredEventCount}"
                renderProfile(profile)
                renderDeferred(deferred)
            }
        }.start()
    }

    private fun renderProfile(p: CalibrationProfile) {
        profileSummary.text = String.format(
            Locale.US,
            "Idle RMS %.2f · Rough ≥ %.2f · Breaker ≥ %.2f · Pothole ≥ %.2f (%d verified)",
            p.engineIdleRms, p.roughThreshold, p.breakerThreshold, p.potholeThreshold, p.verifiedEventCount,
        )
    }

    private fun renderDeferred(events: List<LabEvent>) {
        deferredContainer.removeAllViews()
        if (events.isEmpty()) {
            deferredContainer.addView(ui.text("No pending impacts right now.", 12f, Palette.MUTED))
            return
        }
        for (ev in events) {
            val row = ui.vstack(
                6,
                ui.text(
                    "${ev.stage.title} · peak ${String.format(Locale.US, "%.1f", ev.peakAccel)} m/s² · ${ev.sampleCount} samples",
                    12.5f,
                    Palette.TEXT,
                    Ui.Weight.BOLD,
                ),
                ui.hstack(
                    6,
                    deferredBtn("Small") { confirmDeferred(ev, "small") },
                    deferredBtn("Medium") { confirmDeferred(ev, "medium") },
                    deferredBtn("Large") { confirmDeferred(ev, "large") },
                    deferredBtn("False") { confirmDeferred(ev, "false_alert") },
                    weighted = true,
                ),
            ).apply {
                background = ui.rounded(Palette.INSET, 12, Palette.BORDER)
                setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
            }
            deferredContainer.addView(row)
        }
    }

    private fun deferredBtn(label: String, onClick: () -> Unit): TextView =
        ui.text(label, 11.5f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(6), ui.dp(7), ui.dp(6), ui.dp(7))
            background = ui.pressable(Palette.SHEET, 8, Palette.BORDER)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun confirmDeferred(ev: LabEvent, label: String) {
        repo.confirmEventLabel(ev.id, ev.stage, label, source = "deferred")
        host.toast("Confirmed: $label")
        refreshAll()
    }

    private fun exportTrainingZip() {
        host.toast("Building ${RoadSenseDataRepository.EXPORT_ZIP_NAME}…")
        Thread {
            runCatching {
                val file = repo.exportZip(anonymizeGps = anonymizeGps)
                handler.post {
                    val uri = Uri.parse("content://${ShareFileProvider.authority(host)}/${file.name}")
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("application/zip")
                        .putExtra(Intent.EXTRA_SUBJECT, "AccessNav RoadSense Training Export")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    host.startActivity(
                        Intent.createChooser(send, "Share RoadSense ZIP")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    )
                }
            }.onFailure { err ->
                handler.post { host.toast("Export failed: ${err.message}") }
            }
        }.start()
    }

    private fun initTts() {
        if (tts != null) return
        tts = TextToSpeech(host) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tts?.language = Locale.ENGLISH
        }
    }

    private fun speak(text: String) {
        if (!audioPrompts || !ttsReady) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "roadsense_lab")
    }

    private fun makeBigActionButton(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView =
        ui.text(label, 14f, fg, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            minimumHeight = ui.dp(52)
            setPadding(ui.dp(10), ui.dp(12), ui.dp(10), ui.dp(12))
            background = ui.pressable(bg, 14, if (bg == Palette.ACCENT) Palette.ACCENT else Palette.BORDER)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun makeToggleChip(label: String, onClick: () -> Unit): TextView =
        ui.text(label, 11.5f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            setPadding(ui.dp(8), ui.dp(9), ui.dp(8), ui.dp(9))
            background = ui.pressable(Palette.INSET, 10, Palette.BORDER)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun styleToggleChip(view: TextView, active: Boolean) {
        view.setTextColor(if (active) Palette.ON_ACCENT else Palette.TEXT)
        view.background = ui.rounded(if (active) Palette.ACCENT else Palette.INSET, 10, if (active) Palette.ACCENT else Palette.BORDER)
    }

    private fun metricBox(label: String, valueView: TextView): LinearLayout =
        ui.vstack(
            2,
            ui.text(label, 9.5f, Palette.MUTED, Ui.Weight.BOLD),
            valueView,
        ).apply {
            background = ui.rounded(Palette.INSET, 10, Palette.BORDER)
            setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
        }

    private inner class WaveformView(context: Context) : View(context) {
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Palette.ACCENT
            strokeWidth = ui.dp(2).toFloat()
            style = Paint.Style.STROKE
        }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Palette.BORDER
            strokeWidth = ui.dp(1).toFloat()
        }
        private val path = Path()

        init {
            minimumHeight = ui.dp(56)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val mid = h * 0.5f
            canvas.drawLine(0f, mid, w, mid, gridPaint)
            if (waveHistory.size < 2) return
            path.reset()
            val step = w / (waveHistory.size - 1).coerceAtLeast(1)
            waveHistory.forEachIndexed { idx, v ->
                val x = idx * step
                val y = (h - 6f) - (v / 14f).coerceIn(0f, 1f) * (h - 12f)
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, linePaint)
        }
    }
}
