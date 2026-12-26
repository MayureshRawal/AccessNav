package com.mayureshraval.accessnav.ui

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.DashPathEffect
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
import com.mayureshraval.accessnav.roadsense.CalibrationAnalyzer
import com.mayureshraval.accessnav.roadsense.CalibrationProfile
import com.mayureshraval.accessnav.roadsense.LabEvent
import com.mayureshraval.accessnav.roadsense.LabSample
import com.mayureshraval.accessnav.roadsense.LabStage
import com.mayureshraval.accessnav.roadsense.LowPassFilter3D
import com.mayureshraval.accessnav.roadsense.RoadSenseDataRepository
import com.mayureshraval.accessnav.roadsense.RollingSensorBuffer
import com.mayureshraval.accessnav.service.DashService
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Simplified 5-stage RoadSense Lab matching the dark-glass card design:
 * - Segmented calibration progress (X / 5)
 * - 5 selectable stage cards with radio/check indicators
 * - Single interactive bottom card switching cleanly between:
 *   PROMPT (Yes / No), RECORDING (mint vertical-bar waveform), and SIZE_PICK (Small/Medium/Large curves)
 * - Low-pass filtered (~7 Hz) impact detection that automatically asks on screen
 *   when a speed breaker or pothole hits.
 */
class RoadSenseLabScreen(host: MainActivity) : Screen(host), SensorEventListener {

    private enum class CardMode { PROMPT, RECORDING, SIZE_PICK }

    private val repo = RoadSenseDataRepository.get(host)
    private val sensorManager = host.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val handler = Handler(Looper.getMainLooper())
    private val rollingBuffer = RollingSensorBuffer(windowMs = 12_000L, preImpactMs = 5_000L, postImpactMs = 7_000L)
    private val lowPass = LowPassFilter3D(cutoffHz = 7.0)

    private var activeStage: LabStage = LabStage.ENGINE_IDLE
    private var cardMode: CardMode = CardMode.PROMPT
    private var recording = false
    private var stageStartedAtMs = 0L
    private var pendingEventId: String? = null
    private var cachedProfile: CalibrationProfile = CalibrationProfile()
    private var completedStages: Set<LabStage> = emptySet()

    private var lastSampleAtMs = 0L
    private var lastFilteredMag = 0.0
    private var lastDbSampleAtMs = 0L
    private var lastAutoEventAtMs = 0L
    private var latestGx = 0.0
    private var latestGy = 0.0
    private var latestGz = 0.0
    private var latestAccel = 0.0
    private var latestJerk = 0.0

    private var audioPrompts = true
    private var anonymizeGps = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val barHistory = ArrayDeque<Float>()

    private lateinit var progressCountTxt: TextView
    private lateinit var progressSegments: List<View>
    private lateinit var stageListContainer: LinearLayout
    private lateinit var interactiveCard: LinearLayout
    private lateinit var promptPane: LinearLayout
    private lateinit var recordPane: LinearLayout
    private lateinit var sizePane: LinearLayout
    private lateinit var promptQuestionTxt: TextView
    private lateinit var yesBtn: TextView
    private lateinit var noBtn: TextView
    private lateinit var recTimerTxt: TextView
    private lateinit var barWaveView: VerticalBarWaveformView
    private lateinit var sizeCardRow: LinearLayout
    private lateinit var footerMetaTxt: TextView

    private val uiTicker = object : Runnable {
        override fun run() {
            updateRecordingClock()
            barWaveView.invalidate()
            handler.postDelayed(this, 100L)
        }
    }

    override val view: View by lazy { build() }

    private fun build(): View {
        // Header
        val menuBtn = ui.text("⋮", 20f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            minimumWidth = ui.dp(38)
            minimumHeight = ui.dp(38)
            background = ui.pressable(0x00000000, 19, null)
            isClickable = true
            isFocusable = true
            contentDescription = "Lab options"
            setOnClickListener { showOptionsDialog() }
        }
        val header = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                ui.vstack(
                    1,
                    ui.text("RoadSense Lab", 20f, Palette.TEXT, Ui.Weight.BOLD),
                    ui.text("Access 125 · auto-filtered calibration", 11.5f, Palette.MUTED),
                ),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(menuBtn)
        }

        // Calibration Progress Card
        progressCountTxt = ui.text("0 / 5", 11.5f, Palette.TEXT, Ui.Weight.BOLD)
        val segs = ArrayList<View>(5)
        val segRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            for (i in 0 until 5) {
                val seg = View(host).apply {
                    background = ui.rounded(0xFF283044.toInt(), 3)
                }
                segs += seg
                addView(
                    seg,
                    LinearLayout.LayoutParams(0, ui.dp(5), 1f).apply {
                        marginEnd = if (i < 4) ui.dp(6) else 0
                    },
                )
            }
        }
        progressSegments = segs
        val progressCard = ui.vstack(
            8,
            LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    ui.text("CALIBRATION PROGRESS", 10.5f, Palette.MUTED, Ui.Weight.BOLD).apply {
                        letterSpacing = 0.08f
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(progressCountTxt)
            },
            segRow,
        ).apply {
            background = ui.cardSurface(0xFF141A26.toInt(), 14, 0xFF232C3F.toInt())
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
        }

        // 5 Stage Cards
        stageListContainer = ui.vstack(8)

        // Interactive Card (Prompt / Recording / Size Picker)
        val handsFreeRow = ui.text("●  Hands-free response supported", 11.5f, 0xFF6EE7B7.toInt(), Ui.Weight.MEDIUM).apply {
            gravity = Gravity.CENTER
        }

        // State A: Prompt
        promptQuestionTxt = ui.text("", 20f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            setLineSpacing(ui.dp(2).toFloat(), 1.0f)
        }
        yesBtn = ui.text("Yes", 16f, 0xFF86EFAC.toInt(), Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            minimumHeight = ui.dp(54)
            background = ui.pressable(0xFF1E4438.toInt(), 14, 0xFF2E6352.toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { onYesTapped() }
        }
        noBtn = ui.text("No", 16f, 0xFFFCA5A5.toInt(), Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            minimumHeight = ui.dp(54)
            background = ui.pressable(0xFF4B2830.toInt(), 14, 0xFF6D3944.toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { onNoTapped() }
        }
        promptPane = ui.vstack(
            16,
            promptQuestionTxt,
            ui.hstack(10, yesBtn, noBtn, weighted = true),
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, ui.dp(4), 0, ui.dp(2))
        }

        // State B: Recording
        barWaveView = VerticalBarWaveformView(host)
        recTimerTxt = ui.text("30–60 seconds", 15f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
        }
        val finishBtn = ui.text("Finish sample & continue", 13.5f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            minimumHeight = ui.dp(44)
            background = ui.pressable(0xFF2A3242.toInt(), 22, 0xFF3E495F.toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { finishSampleAndAdvance() }
        }
        recordPane = ui.vstack(
            12,
            ui.text("Calibration recording", 18f, Palette.TEXT, Ui.Weight.BOLD).apply { gravity = Gravity.CENTER },
            ui.text("● RECORDING", 11.5f, 0xFFFCA5A5.toInt(), Ui.Weight.BOLD).apply {
                gravity = Gravity.CENTER
                letterSpacing = 0.08f
            },
            barWaveView,
            recTimerTxt,
            finishBtn,
        ).apply {
            visibility = View.GONE
        }

        // State C: Size Picker (Small / Medium / Large with custom amber hump/dip curves)
        sizeCardRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sizePane = ui.vstack(
            14,
            ui.text("How large was the road obstacle?", 19f, Palette.TEXT, Ui.Weight.BOLD).apply {
                gravity = Gravity.CENTER
            },
            sizeCardRow,
        ).apply {
            visibility = View.GONE
        }

        interactiveCard = ui.vstack(
            12,
            handsFreeRow,
            promptPane,
            recordPane,
            sizePane,
        ).apply {
            background = ui.cardSurface(0xFF101520.toInt(), 20, 0xFF273145.toInt())
            setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16))
        }

        // Compact Footer matching the screenshot
        footerMetaTxt = ui.text("Shared RoadSense training dataset", 12f, Palette.MUTED).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val exportIconBtn = ui.text("⤓ ZIP", 11.5f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(12), ui.dp(7), ui.dp(12), ui.dp(7))
            background = ui.pressable(0xFF1C2333.toInt(), 10, 0xFF2F3A52.toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { exportTrainingZip() }
        }
        val footer = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(6))
            addView(footerMetaTxt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = ui.dp(8)
            })
            addView(exportIconBtn)
        }

        val body = ui.vstack(
            12,
            header,
            progressCard,
            stageListContainer,
            interactiveCard,
            footer,
        ).apply {
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(22))
        }

        return ScrollView(host).apply {
            isFillViewport = true
            addView(body)
        }.also {
            renderStages()
            renderInteractiveCard()
            refreshData()
        }
    }

    override fun onShow() {
        refreshData()
        lowPass.reset()
        initTts()
        accelSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        gyroSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        handler.removeCallbacks(uiTicker)
        handler.post(uiTicker)
    }

    override fun onHide() {
        sensorManager.unregisterListener(this)
        handler.removeCallbacks(uiTicker)
        recording = false
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val now = System.currentTimeMillis()
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                latestGx = event.values[0].toDouble()
                latestGy = event.values[1].toDouble()
                latestGz = event.values[2].toDouble()
            }
            Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_ACCELEROMETER -> {
                val rawAx = event.values[0].toDouble()
                val rawAy = event.values[1].toDouble()
                var rawAz = event.values[2].toDouble()
                if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                    rawAz -= SensorManager.GRAVITY_EARTH.toDouble()
                }
                // Low-pass filter (~7 Hz) strips out Access 125 handlebar buzz while keeping D-shaped bumps.
                val (fx, fy, fz) = lowPass.filter(now, rawAx, rawAy, rawAz)
                val filtMag = sqrt(fx * fx + fy * fy + fz * fz)
                val dtSec = if (lastSampleAtMs > 0L) ((now - lastSampleAtMs) / 1000.0).coerceAtLeast(0.01) else 0.02
                val jerk = abs(filtMag - lastFilteredMag) / dtSec
                lastFilteredMag = filtMag
                lastSampleAtMs = now
                latestAccel = filtMag
                latestJerk = jerk

                barHistory.addLast(filtMag.toFloat().coerceAtMost(12f))
                while (barHistory.size > 34) barHistory.removeFirst()

                val speedKmh = (DashService.liveBike?.speedKmh ?: 0).toDouble()
                val sample = LabSample(
                    atMs = now,
                    ax = fx, ay = fy, az = fz,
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

                // Auto-detect real bumper/pothole pulses using dynamic baseline + minimum speed floor.
                val isImpactStage = activeStage == LabStage.SPEED_BREAKER || activeStage == LabStage.POTHOLE
                if (recording && isImpactStage && cardMode == CardMode.RECORDING &&
                    speedKmh >= 6.0 && now - lastAutoEventAtMs >= 4_000L
                ) {
                    val threshold = CalibrationAnalyzer.dynamicImpactThreshold(activeStage, cachedProfile, speedKmh)
                    if (filtMag >= threshold) {
                        lastAutoEventAtMs = now
                        pendingEventId = captureEventSnapshot(activeStage, filtMag, jerk, speedKmh, verifiedLabel = null, deferred = true)
                        cardMode = CardMode.PROMPT
                        renderInteractiveCard()
                        speak(questionFor(activeStage))
                    }
                }
            }
        }
    }

    private fun onYesTapped() {
        when (activeStage) {
            LabStage.ENGINE_IDLE, LabStage.SMOOTH_ROAD, LabStage.ROUGH_ROAD -> {
                recording = true
                stageStartedAtMs = System.currentTimeMillis()
                lastDbSampleAtMs = 0L
                cardMode = CardMode.RECORDING
                renderInteractiveCard()
                speak("${shortTitle(activeStage)} recording started.")
            }
            LabStage.SPEED_BREAKER, LabStage.POTHOLE -> {
                if (pendingEventId == null) {
                    val speedKmh = (DashService.liveBike?.speedKmh ?: 0).toDouble()
                    pendingEventId = captureEventSnapshot(activeStage, latestAccel, latestJerk, speedKmh, verifiedLabel = null, deferred = true)
                }
                cardMode = CardMode.SIZE_PICK
                renderInteractiveCard()
                speak("How large was it? Small, medium, or large?")
            }
        }
    }

    private fun onNoTapped() {
        when (activeStage) {
            LabStage.ENGINE_IDLE -> {
                repo.recordUserLabel(activeStage, "engine_off", source = "button")
                host.toast("Saved: Engine off")
            }
            LabStage.SMOOTH_ROAD, LabStage.ROUGH_ROAD -> {
                recording = false
                host.toast("Paused — tap Yes when ready")
            }
            LabStage.SPEED_BREAKER, LabStage.POTHOLE -> {
                pendingEventId?.let { id ->
                    repo.confirmEventLabel(id, activeStage, "false_alert", source = "button")
                } ?: repo.recordUserLabel(activeStage, "false_alert", source = "button")
                pendingEventId = null
                recording = true
                cardMode = CardMode.RECORDING
                renderInteractiveCard()
                host.toast("Marked false alert · listening")
                refreshData()
                return
            }
        }
        refreshData()
    }

    private fun onSizePicked(size: String) {
        val evId = pendingEventId
        if (evId != null) {
            repo.confirmEventLabel(evId, activeStage, size, source = "button")
        } else {
            captureEventSnapshot(
                activeStage,
                latestAccel,
                latestJerk,
                (DashService.liveBike?.speedKmh ?: 0).toDouble(),
                verifiedLabel = size,
                deferred = false,
            )
        }
        pendingEventId = null
        completedStages = completedStages + activeStage
        host.toast("Saved ${shortTitle(activeStage)}: ${size.replaceFirstChar { it.uppercase() }}")
        recording = true
        stageStartedAtMs = System.currentTimeMillis()
        cardMode = CardMode.RECORDING
        renderStages()
        renderInteractiveCard()
        refreshData()
    }

    private fun finishSampleAndAdvance() {
        val wasRecording = recording
        recording = false
        if (wasRecording && !activeStage.isEventBased) {
            val label = when (activeStage) {
                LabStage.ENGINE_IDLE -> "idle_on"
                LabStage.SMOOTH_ROAD -> "smooth_baseline"
                LabStage.ROUGH_ROAD -> "rough_surface"
                else -> "verified"
            }
            repo.recordUserLabel(activeStage, label, source = "button")
            completedStages = completedStages + activeStage
            Thread {
                val p = repo.recomputeAndSaveProfile()
                handler.post { cachedProfile = p }
            }.start()
        }
        val order = LabStage.entries
        val nextIdx = (order.indexOf(activeStage) + 1) % order.size
        activeStage = order[nextIdx]
        pendingEventId = null
        cardMode = if (activeStage.isEventBased) {
            recording = true
            stageStartedAtMs = System.currentTimeMillis()
            CardMode.RECORDING
        } else {
            CardMode.PROMPT
        }
        renderStages()
        renderInteractiveCard()
        refreshData()
        speak(if (cardMode == CardMode.PROMPT) questionFor(activeStage) else "Listening for ${shortTitle(activeStage)}")
    }

    private fun captureEventSnapshot(
        stage: LabStage,
        peakAccel: Double,
        peakJerk: Double,
        speedKmh: Double,
        verifiedLabel: String?,
        deferred: Boolean,
    ): String {
        val now = System.currentTimeMillis()
        val id = "ev_${UUID.randomUUID().toString().take(8)}"
        val window = rollingBuffer.snapshotAround(now)
        val ev = LabEvent(
            id = id,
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
            repo.confirmEventLabel(id, stage, verifiedLabel, source = "button")
        }
        return id
    }

    private fun renderStages() {
        stageListContainer.removeAllViews()
        val doneCount = completedStages.size.coerceAtMost(5)
        progressCountTxt.text = "$doneCount / 5"
        progressSegments.forEachIndexed { idx, seg ->
            val lit = idx < doneCount || (doneCount == 0 && idx == LabStage.entries.indexOf(activeStage))
            seg.background = ui.rounded(if (lit) 0xFF818CF8.toInt() else 0xFF283044.toInt(), 3)
        }
        for (stage in LabStage.entries) {
            val selected = stage == activeStage
            val done = stage in completedStages
            val iconGlyph = when (stage) {
                LabStage.ENGINE_IDLE -> "🏍"
                LabStage.SMOOTH_ROAD -> "〰"
                LabStage.ROUGH_ROAD -> "⚡"
                LabStage.SPEED_BREAKER -> "△"
                LabStage.POTHOLE -> "⊘"
            }
            val rightDot = ui.text(if (done) "✓" else if (selected) "◉" else "●", 16f,
                when {
                    done -> 0xFF4ADE80.toInt()
                    selected -> 0xFF93C5FD.toInt()
                    else -> 0xFF64748B.toInt()
                },
                Ui.Weight.BOLD,
            ).apply {
                gravity = Gravity.CENTER
            }
            val row = LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
                background = if (selected) {
                    ui.cardSurface(0xFF1E2940.toInt(), 14, 0xFF3E5278.toInt())
                } else {
                    ui.cardSurface(0xFF131823.toInt(), 14, 0xFF1F2737.toInt())
                }
                isClickable = true
                isFocusable = true
                addView(
                    ui.text(iconGlyph, 17f, if (selected) 0xFF93C5FD.toInt() else Palette.MUTED).apply {
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)).apply { marginEnd = ui.dp(10) }
                    },
                )
                addView(
                    ui.vstack(
                        2,
                        ui.text(shortTitle(stage), 14.5f, Palette.TEXT, Ui.Weight.BOLD),
                        ui.text(subtitleFor(stage), 11.5f, Palette.MUTED),
                    ),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(rightDot, LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)))
                setOnClickListener {
                    activeStage = stage
                    pendingEventId = null
                    if (stage.isEventBased) {
                        recording = true
                        stageStartedAtMs = System.currentTimeMillis()
                        cardMode = CardMode.RECORDING
                    } else {
                        recording = false
                        cardMode = CardMode.PROMPT
                    }
                    renderStages()
                    renderInteractiveCard()
                }
            }
            stageListContainer.addView(row)
        }
    }

    private fun renderInteractiveCard() {
        promptPane.visibility = if (cardMode == CardMode.PROMPT) View.VISIBLE else View.GONE
        recordPane.visibility = if (cardMode == CardMode.RECORDING) View.VISIBLE else View.GONE
        sizePane.visibility = if (cardMode == CardMode.SIZE_PICK) View.VISIBLE else View.GONE

        promptQuestionTxt.text = questionFor(activeStage)
        yesBtn.text = "Yes"
        noBtn.text = if (activeStage == LabStage.SMOOTH_ROAD || activeStage == LabStage.ROUGH_ROAD) "Not yet" else "No"

        if (cardMode == CardMode.SIZE_PICK) {
            sizeCardRow.removeAllViews()
            val isPothole = activeStage == LabStage.POTHOLE
            listOf("small" to "Small", "medium" to "Medium", "large" to "Large").forEachIndexed { idx, (key, lbl) ->
                val depth = when (key) {
                    "small" -> 0.35f
                    "medium" -> 0.65f
                    else -> 0.98f
                }
                val tile = ui.vstack(
                    8,
                    ObstacleProfileView(host, isPothole, depth),
                    ui.text(lbl, 13.5f, Palette.TEXT, Ui.Weight.BOLD).apply { gravity = Gravity.CENTER },
                ).apply {
                    gravity = Gravity.CENTER
                    setPadding(ui.dp(8), ui.dp(12), ui.dp(8), ui.dp(12))
                    background = ui.pressable(0xFF1A2232.toInt(), 14, 0xFF2D384E.toInt())
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onSizePicked(key) }
                }
                sizeCardRow.addView(
                    tile,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = if (idx < 2) ui.dp(8) else 0
                    },
                )
            }
        }
        updateRecordingClock()
    }

    private fun updateRecordingClock() {
        if (cardMode != CardMode.RECORDING) return
        if (activeStage.isEventBased) {
            val spd = DashService.liveBike?.speedKmh ?: 0
            recTimerTxt.text = "Automatic event capture · $spd km/h"
        } else {
            val sec = ((System.currentTimeMillis() - stageStartedAtMs) / 1000L).coerceAtLeast(0L)
            recTimerTxt.text = "${sec}s · target ${activeStage.suggestedSec}s"
        }
    }

    private fun showOptionsDialog() {
        val items = arrayOf(
            "Audio prompts: ${if (audioPrompts) "On" else "Off"}",
            "Anonymize GPS on export: ${if (anonymizeGps) "On" else "Off"}",
            "Compute calibration profile",
            "Review deferred impacts",
            "Clear lab data",
        )
        AlertDialog.Builder(host, host.dialogTheme)
            .setTitle("RoadSense Lab Options")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        audioPrompts = !audioPrompts
                        host.toast("Audio prompts ${if (audioPrompts) "enabled" else "muted"}")
                    }
                    1 -> {
                        anonymizeGps = !anonymizeGps
                        host.toast("GPS anonymization ${if (anonymizeGps) "enabled" else "off"}")
                    }
                    2 -> Thread {
                        val p = repo.recomputeAndSaveProfile()
                        handler.post {
                            cachedProfile = p
                            host.toast("Updated · rough ≥ ${p.roughThreshold}, breaker ≥ ${p.breakerThreshold}")
                        }
                    }.start()
                    3 -> showDeferredQueueDialog()
                    4 -> AlertDialog.Builder(host, host.dialogTheme)
                        .setTitle("Clear RoadSense Lab data?")
                        .setMessage("Deletes all samples, events, labels, and saved calibration profiles.")
                        .setPositiveButton("Clear") { _, _ ->
                            repo.clearAll()
                            rollingBuffer.clear()
                            completedStages = emptySet()
                            handler.postDelayed({ refreshData() }, 250L)
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            .show()
    }

    private fun showDeferredQueueDialog() {
        Thread {
            val list = repo.deferredEvents(15)
            handler.post {
                if (list.isEmpty()) {
                    host.toast("No pending impacts right now")
                    return@post
                }
                val labels = list.map {
                    "${shortTitle(it.stage)} · ${String.format(Locale.US, "%.1f", it.peakAccel)} m/s² (${it.speedKmh.toInt()} km/h)"
                }.toTypedArray()
                AlertDialog.Builder(host, host.dialogTheme)
                    .setTitle("Pending impacts (${list.size})")
                    .setItems(labels) { _, idx ->
                        val ev = list[idx]
                        activeStage = ev.stage
                        pendingEventId = ev.id
                        cardMode = CardMode.PROMPT
                        renderStages()
                        renderInteractiveCard()
                    }
                    .show()
            }
        }.start()
    }

    private fun refreshData() {
        Thread {
            val stats = repo.stats()
            val profile = repo.latestProfile()
            handler.post {
                cachedProfile = profile
                completedStages = stats.stageCounts.filter { it.value > 0 }.keys
                footerMetaTxt.text = "Shared dataset · ${stats.sampleCount} samples · ${stats.verifiedLabelCount} verified"
                renderStages()
            }
        }.start()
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

    private fun shortTitle(stage: LabStage): String = when (stage) {
        LabStage.ENGINE_IDLE -> "Engine vibration"
        LabStage.SMOOTH_ROAD -> "Smooth road"
        LabStage.ROUGH_ROAD -> "Bad / rough road"
        LabStage.SPEED_BREAKER -> "Speed breaker"
        LabStage.POTHOLE -> "Pothole"
    }

    private fun subtitleFor(stage: LabStage): String = when (stage) {
        LabStage.ENGINE_IDLE -> "Stationary engine vibration baseline"
        LabStage.SMOOTH_ROAD -> "Normal riding vibration baseline"
        LabStage.ROUGH_ROAD -> "Continuous uneven surface calibration"
        LabStage.SPEED_BREAKER -> "Positive bump detection"
        LabStage.POTHOLE -> "Negative bump detection"
    }

    private fun questionFor(stage: LabStage): String = when (stage) {
        LabStage.ENGINE_IDLE -> "Is the engine running while the scooter is stationary?"
        LabStage.SMOOTH_ROAD -> "Are you about to start riding on a smooth road?"
        LabStage.ROUGH_ROAD -> "Are you entering a rough road section?"
        LabStage.SPEED_BREAKER -> "Was the detected impact a speed breaker?"
        LabStage.POTHOLE -> "Was the detected impact a pothole?"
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

    /** Mint-green animated vertical-bar waveform matching the RoadSense Lab design. */
    private inner class VerticalBarWaveformView(context: Context) : View(context) {
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF6EE7B7.toInt()
            strokeCap = Paint.Cap.ROUND
            strokeWidth = ui.dp(3).toFloat()
        }

        init {
            minimumHeight = ui.dp(56)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val mid = h * 0.5f
            val count = 28
            val step = w / count
            for (i in 0 until count) {
                val sampleIdx = (barHistory.size - count + i)
                val raw = if (sampleIdx in barHistory.indices) barHistory.elementAt(sampleIdx) else 1.2f
                val norm = (raw / 10f).coerceIn(0.14f, 1.0f)
                val half = norm * (h * 0.44f)
                val x = (i + 0.5f) * step
                canvas.drawLine(x, mid - half, x, mid + half, barPaint)
            }
        }
    }

    /** Custom amber hump (speed breaker) or dip (pothole) curve for Small / Medium / Large tiles. */
    private inner class ObstacleProfileView(
        context: Context,
        private val pothole: Boolean,
        private val magnitude: Float,
    ) : View(context) {
        private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF5C46B.toInt()
            style = Paint.Style.STROKE
            strokeWidth = ui.dp(3).toFloat()
            strokeCap = Paint.Cap.ROUND
        }
        private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x5594A3B8
            style = Paint.Style.STROKE
            strokeWidth = ui.dp(1).toFloat()
            pathEffect = DashPathEffect(floatArrayOf(ui.dp(4).toFloat(), ui.dp(4).toFloat()), 0f)
        }
        private val path = Path()

        init {
            minimumWidth = ui.dp(68)
            minimumHeight = ui.dp(42)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val baseY = if (pothole) h * 0.34f else h * 0.66f
            val dashY = h * 0.78f
            canvas.drawLine(ui.dp(4).toFloat(), dashY, w - ui.dp(4).toFloat(), dashY, basePaint)
            val amp = h * 0.42f * magnitude
            val peakY = if (pothole) (baseY + amp).coerceAtMost(h - 6f) else (baseY - amp).coerceAtLeast(6f)
            path.reset()
            path.moveTo(ui.dp(4).toFloat(), baseY)
            path.lineTo(w * 0.24f, baseY)
            path.cubicTo(w * 0.36f, baseY, w * 0.38f, peakY, w * 0.5f, peakY)
            path.cubicTo(w * 0.62f, peakY, w * 0.64f, baseY, w * 0.76f, baseY)
            path.lineTo(w - ui.dp(4).toFloat(), baseY)
            canvas.drawPath(path, curvePaint)
        }
    }
}
