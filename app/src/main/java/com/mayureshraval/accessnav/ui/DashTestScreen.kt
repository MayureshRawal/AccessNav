package com.mayureshraval.accessnav.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.mayureshraval.accessnav.ble.ClusterLink
import com.mayureshraval.accessnav.protocol.BottomDashAnim
import com.mayureshraval.accessnav.protocol.ClusterIcon
import com.mayureshraval.accessnav.protocol.ClusterModels
import com.mayureshraval.accessnav.protocol.SuzukiFrames
import com.mayureshraval.accessnav.service.DashService
import com.mayureshraval.accessnav.util.CodeMarks
import com.mayureshraval.accessnav.util.IconMarks

/**
 * Shows any turn icon on the dash and lets the rider mark whether it looked
 * right. Results are saved and can be shared.
 */
class DashTestScreen(host: MainActivity) : Screen(host) {

    private var current = 1
    private var cycling = false

    private val ring = TurnRingView(host.ui.ctx)
    private val idText = android.widget.TextView(host.ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = 22f
        setTextColor(Palette.TEXT)
        gravity = Gravity.CENTER
    }
    private val markText = ui.text("", 13f, Palette.MUTED).apply { gravity = Gravity.CENTER }
    private val countsText = ui.text("", 12f, Palette.MUTED)
    private val cells = ArrayList<TextView>()
    private val cycleButton: Button = ui.button("Cycle All", Ui.Btn.SECONDARY) { toggleCycle() }

    // Protocol Test: nav status and message app codes the Suzuki apps send.
    private var statusPick = 2
    private var appPick = 2
    private var lastCode: String? = null
    private val statusHint = ui.text("", 12f, Palette.MUTED)
    private val codeMarkText = ui.text("Send a code, then mark what the dash did", 13f, Palette.MUTED).apply { gravity = Gravity.CENTER }

    private val textTurn = textInput("HI", 4)
    private val textEta = textInput("RIDER", 6)
    private val textLeft = textInput("ABC1", 4)
    private var weatherPick = 3 // RAIN
    private val rawFrame7Text = ui.text("", 11f, Palette.MUTED).apply { typeface = android.graphics.Typeface.MONOSPACE }

    // Bottom 12-up + 12-below Stopwatch & ASCII Animations
    private var bottomChannel = 1 // 0 = Nav '1' (4+6+4), 1 = 12 Up + 12 Below ('6')
    private var swRunning = false
    private var swStartMs = 0L
    private var swAccumMs = 0L
    private var swLaps = 0
    private var swLastBlePushMs = 0L
    private val swClockText = TextView(host.ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = 28f
        setTextColor(Palette.TEXT)
        gravity = Gravity.CENTER
        text = "00:00.00"
    }
    private val swSubText = ui.text("Ready · 12 chars upper + 12 chars lower", 11.5f, Palette.MUTED).apply {
        typeface = android.graphics.Typeface.MONOSPACE
        gravity = Gravity.CENTER
    }
    private lateinit var swStartBtn: Button

    private var animRunning = false
    private var animPickIdx = 0 // 0..5 -> BottomDashAnim.ANIMATIONS, 6 -> Live Bike Ticker
    private var animFrameIdx = 0
    private val animPreviewText = ui.text("", 12f, Palette.ACCENT_SOFT, Ui.Weight.BOLD).apply {
        typeface = android.graphics.Typeface.MONOSPACE
        gravity = Gravity.CENTER
    }
    private lateinit var animToggleBtn: Button

    // Secret Dash Prober (Experimental factory opcodes & unused payload slots)
    private var probeTypeCode = 56 // '8' ASCII
    private var probePayloadFill = 0 // 0=Zeros, 1=FF, 2=55 alt bits, 3=ASCII TEST
    private var probeScanning = false
    private val probeTypeInput = ui.input("56", "0-255", numeric = true) {}.apply { gravity = Gravity.CENTER }
    private var probeSlotPick = 0
    private var probeSlotVal = 0
    private var probeSlotScanning = false
    private val probeSlotValInput = ui.input("0", "0-255", numeric = true) {}.apply { gravity = Gravity.CENTER }
    private val probeHexText = ui.text("No probe sent yet.", 10.5f, Palette.MUTED).apply {
        typeface = android.graphics.Typeface.MONOSPACE
    }
    private lateinit var probeTypeScanBtn: Button
    private lateinit var probeSlotSweepBtn: Button

    private val stopwatchTicker = object : Runnable {
        override fun run() {
            if (!swRunning) return
            val elapsed = swAccumMs + (System.currentTimeMillis() - swStartMs)
            updateStopwatchUi(elapsed)
            val now = System.currentTimeMillis()
            if (now - swLastBlePushMs >= 250L && DashService.linkState == ClusterLink.State.READY) {
                swLastBlePushMs = now
                pushStopwatchFrame(elapsed)
            }
            view.postDelayed(this, 80L)
        }
    }

    private val animTicker = object : Runnable {
        override fun run() {
            if (!animRunning) return
            if (DashService.linkState != ClusterLink.State.READY) {
                stopAnim()
                return
            }
            sendCurrentAnimStep()
            animFrameIdx++
            view.postDelayed(this, 360L)
        }
    }

    private val probeTypeStepper = object : Runnable {
        override fun run() {
            if (!probeScanning) return
            if (DashService.linkState != ClusterLink.State.READY) {
                stopProbeTypeScan()
                return
            }
            sendSecretTypeProbe(probeTypeCode)
            probeTypeCode = (probeTypeCode + 1) and 0xFF
            probeTypeInput.setText(probeTypeCode.toString())
            view.postDelayed(this, 700L)
        }
    }

    private val probeSlotStepper = object : Runnable {
        override fun run() {
            if (!probeSlotScanning) return
            if (DashService.linkState != ClusterLink.State.READY) {
                stopProbeSlotSweep()
                return
            }
            sendUnusedSlotProbe(probeSlotVal)
            probeSlotVal = (probeSlotVal + 17) and 0xFF
            probeSlotValInput.setText(probeSlotVal.toString())
            view.postDelayed(this, 650L)
        }
    }

    override val view: View

    private val stepper = object : Runnable {
        override fun run() {
            if (!cycling) return
            if (current >= LAST_ICON) {
                stopCycle()
                return
            }
            select(current + 1, send = true)
            view.postDelayed(this, 2_500)
        }
    }

    init {
        val currentCard = ui.card(
            cap("Selected Icon · Shown For 8 s").apply { gravity = Gravity.CENTER },
            LinearLayout(ui.ctx).apply {
                gravity = Gravity.CENTER
                addView(ring, LinearLayout.LayoutParams(ui.dp(104), ui.dp(104)))
            },
            ui.vstack(2, idText, markText),
            ui.hstack(
                8,
                ui.button("Prev", Ui.Btn.SECONDARY, 48) { select(current - 1, send = false) },
                ui.button("Send", Ui.Btn.PRIMARY, 48) { send() },
                ui.button("Next", Ui.Btn.SECONDARY, 48) { select(current + 1, send = false) },
                weighted = true,
            ),
            ui.hstack(
                8,
                ui.button("Looks Right", Ui.Btn.SECONDARY, 48) { mark(IconMarks.Mark.RIGHT) }.apply { setTextColor(Palette.OK) },
                ui.button("Looks Wrong", Ui.Btn.SECONDARY, 48) { mark(IconMarks.Mark.WRONG) }.apply { setTextColor(Palette.DANGER) },
                weighted = true,
            ),
            gapDp = 14,
            padDp = 18,
            radiusDp = 24,
        )

        val grid = GridLayout(ui.ctx).apply {
            columnCount = 8
            useDefaultMargins = false
        }
        for (id in 1..LAST_ICON) {
            val cell = android.widget.TextView(ui.ctx).apply {
                text = id.toString()
                typeface = DashFonts.numbers
                textSize = 13f
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                contentDescription = "Icon $id"
                setOnClickListener { select(id, send = true) }
            }
            val lp = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
            ).apply {
                width = 0
                height = ui.dp(36)
                setMargins(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3))
            }
            grid.addView(cell, lp)
            cells += cell
        }
        val legend = ui.hstack(
            14,
            legendItem("Right", Palette.OK),
            legendItem("Wrong", Palette.DANGER),
            legendItem("Untested", Palette.UNTESTED_BORDER),
        )
        val allCard = ui.card(
            LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.text("All Icons", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(countsText)
            },
            grid,
            legend,
            radiusDp = 22,
        )

        val textCard = ui.card(
            LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.text("Text Test", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(ui.text("Shown for 15 s", 12f, Palette.MUTED))
            },
            ui.text("Puts your text in the three number spots under the arrow. Numbers go in the way navigation sends them (50 as 0050); unused places in text show as *.", 12f, Palette.MUTED),
            ui.hstack(
                8,
                ui.vstack(4, cap("Distance"), textTurn),
                ui.vstack(4, cap("ETA"), textEta),
                ui.vstack(4, cap("Remaining"), textLeft),
                weighted = true,
            ),
            ui.button("Send Text", Ui.Btn.PRIMARY, 48) { sendText() },
            gapDp = 12,
            radiusDp = 22,
        )

        val alertCard = ui.card(
            LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.text("Alert Test", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(ui.text("Shown for about 10 s", 12f, Palette.MUTED))
            },
            ui.text("Shows the engine alerts on the dash's message screen, the way they come up on a ride.", 12f, Palette.MUTED),
            ui.hstack(
                8,
                ui.button("Warmed Up", Ui.Btn.SECONDARY, 48) { testAlert(overheat = false) },
                ui.button("Engine Hot", Ui.Btn.SECONDARY, 48) { testAlert(overheat = true) },
                weighted = true,
            ),
            gapDp = 12,
            radiusDp = 22,
        )

        val protocolCard = ui.card(
            LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.text("Protocol Test", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(ui.text("Shown for 15 s", 12f, Palette.MUTED))
            },
            ui.text("Codes other Suzuki apps send. See what your dash shows, then mark it. The status uses the selected icon above.", 12f, Palette.MUTED),
            ui.text("Navigation Status", 13f, Palette.TEXT, Ui.Weight.MEDIUM),
            ui.segmented(STATUS_CODES.map { it.toString() }, statusPick, padDp = 6, fill = true) {
                statusPick = it
                renderCodes()
            },
            statusHint,
            ui.button("Send Status", Ui.Btn.PRIMARY, 48) { sendStatus() },
            ui.text("Message From", 13f, Palette.TEXT, Ui.Weight.MEDIUM),
            ui.segmented(APP_LABELS, appPick, padDp = 6, fill = true) {
                appPick = it
                renderCodes()
            },
            ui.button("Send Message", Ui.Btn.PRIMARY, 48) { sendMessage() },
            ui.text("Weather Code (Family B)", 13f, Palette.TEXT, Ui.Weight.MEDIUM),
            ui.segmented(WEATHER_LABELS, weatherPick, padDp = 6, fill = true) { weatherPick = it },
            ui.button("Send Weather", Ui.Btn.SECONDARY, 46) { sendWeather() },
            codeMarkText,
            ui.hstack(
                8,
                ui.button("Shows Something", Ui.Btn.SECONDARY, 48) { markCode(true) }.apply { setTextColor(Palette.OK) },
                ui.button("Shows Nothing", Ui.Btn.SECONDARY, 48) { markCode(false) }.apply { setTextColor(Palette.DANGER) },
                weighted = true,
            ),
            gapDp = 10,
            radiusDp = 22,
        )

        val telemetryCard = ui.card(
            ui.text("Latest Raw Telemetry ('7' Frame)", 14f, Palette.TEXT, Ui.Weight.MEDIUM),
            rawFrame7Text,
            gapDp = 8,
            radiusDp = 22,
        )

        swStartBtn = ui.button("▶ Start", Ui.Btn.PRIMARY, 46) { toggleStopwatch() }
        val swLapBtn = ui.button("Lap", Ui.Btn.SECONDARY, 46) { lapStopwatch() }
        val swResetBtn = ui.button("↺ Reset", Ui.Btn.SECONDARY, 46) { resetStopwatch() }

        animToggleBtn = ui.button("▶ Run Animation", Ui.Btn.PRIMARY, 46) { toggleAnim() }
        val animStripRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val animChoices = BottomDashAnim.ANIMATIONS.map { "${it.badge} ${it.name}" } + "🛵 Bike Ticker"
        animChoices.forEachIndexed { idx, label ->
            val pill = ui.text(label, 11.5f, Palette.TEXT_SOFT, Ui.Weight.BOLD).apply {
                background = ui.pressable(Palette.INSET, 10, Palette.BORDER)
                setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    animPickIdx = idx
                    animFrameIdx = 0
                    updateAnimPreview()
                    host.toast("Selected: $label")
                }
            }
            animStripRow.addView(
                pill,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) marginStart = ui.dp(6)
                },
            )
        }
        val animScroll = HorizontalScrollView(ui.ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(animStripRow)
        }
        val stopwatchAnimCard = ui.card(
            ui.text("Stopwatch & 12+12 Bottom Animations", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
            ui.text(
                "Uses the 12-char upper + 12-char lower starburst text lines on your Access dash.",
                12f, Palette.MUTED,
            ),
            ui.segmented(listOf("Nav Row ('1')", "12 Up + 12 Down ('6')"), bottomChannel, padDp = 6, fill = true) {
                bottomChannel = it
                updateAnimPreview()
            },
            swClockText,
            swSubText,
            ui.hstack(8, swStartBtn, swLapBtn, swResetBtn, weighted = true),
            View(ui.ctx).apply { setBackgroundColor(Palette.BORDER) }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
            },
            animScroll,
            animPreviewText,
            animToggleBtn,
            gapDp = 10,
            radiusDp = 22,
        )
        updateAnimPreview()

        val quickTypeChipsRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val quickTypes = listOf("'0'" to 48, "'7'" to 55, "'8'" to 56, "'9'" to 57, "'A'" to 65, "'P'" to 80, "'T'" to 84, "0xFF" to 255)
        quickTypes.forEachIndexed { idx, (lbl, byteVal) ->
            val chip = ui.text(lbl, 11.5f, Palette.TEXT_SOFT, Ui.Weight.BOLD).apply {
                background = ui.pressable(Palette.INSET, 8, Palette.BORDER)
                setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    probeTypeCode = byteVal
                    probeTypeInput.setText(byteVal.toString())
                    sendSecretTypeProbe(byteVal)
                }
            }
            quickTypeChipsRow.addView(
                chip,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) marginStart = ui.dp(6)
                },
            )
        }
        val quickTypeScroll = HorizontalScrollView(ui.ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(quickTypeChipsRow)
        }
        probeTypeScanBtn = ui.button("Scan", Ui.Btn.SECONDARY, 44) { toggleProbeTypeScan() }
        probeSlotSweepBtn = ui.button("Sweep", Ui.Btn.SECONDARY, 44) { toggleProbeSlotSweep() }
        val secretProberCard = ui.card(
            ui.text("Secret Dash Prober (Experimental)", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
            ui.text(
                "Safely test undocumented command bytes (0xA5 + [type]) or unused payload bytes inside '1'/'3' to see if your cluster exposes a hidden test/LCD mode. Key OFF/ON resets anytime.",
                11.5f, Palette.MUTED,
            ),
            ui.text("1. Frame Type Byte (0..255)", 13f, Palette.TEXT, Ui.Weight.MEDIUM),
            quickTypeScroll,
            ui.segmented(listOf("0x00", "0xFF", "0x55", "TEST"), probePayloadFill, padDp = 6, fill = true) {
                probePayloadFill = it
            },
            ui.hstack(
                6,
                ui.button("-1", Ui.Btn.SECONDARY, 44) { stepProbeType(-1) },
                probeTypeInput,
                ui.button("+1", Ui.Btn.SECONDARY, 44) { stepProbeType(1) },
                ui.button("Send", Ui.Btn.PRIMARY, 44) {
                    val v = probeTypeInput.text.toString().toIntOrNull()?.coerceIn(0, 255) ?: probeTypeCode
                    probeTypeCode = v
                    sendSecretTypeProbe(v)
                },
                probeTypeScanBtn,
                weighted = true,
            ),
            ui.text("2. Unused Payload Slot Probe", 13f, Palette.TEXT, Ui.Weight.MEDIUM),
            ui.segmented(PROBE_SLOTS.map { it.first }, probeSlotPick, padDp = 4, fill = true) { probeSlotPick = it },
            ui.hstack(
                6,
                ui.button("-1", Ui.Btn.SECONDARY, 44) { stepProbeSlotVal(-1) },
                probeSlotValInput,
                ui.button("+1", Ui.Btn.SECONDARY, 44) { stepProbeSlotVal(1) },
                ui.button("Send", Ui.Btn.PRIMARY, 44) {
                    val v = probeSlotValInput.text.toString().toIntOrNull()?.coerceIn(0, 255) ?: probeSlotVal
                    probeSlotVal = v
                    sendUnusedSlotProbe(v)
                },
                probeSlotSweepBtn,
                weighted = true,
            ),
            probeHexText,
            gapDp = 10,
            radiusDp = 22,
        )

        val back = ui.text("‹", 30f, Palette.TEXT).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Back to Troubleshooting"
            setPadding(ui.dp(4), 0, ui.dp(14), ui.dp(4))
            setOnClickListener { host.showSettingsPage(SettingsScreen.PAGE_TROUBLESHOOTING) }
        }
        val header = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(back)
            addView(ui.vstack(2, ui.text("Dash Test", 22f, Palette.TEXT, Ui.Weight.BOLD),
                ui.text("Check each turn icon on your dash", 13f, Palette.MUTED)),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        view = host.page(
            header,
            currentCard,
            allCard,
            stopwatchAnimCard,
            textCard,
            alertCard,
            protocolCard,
            telemetryCard,
            secretProberCard,
            ui.text(ICON_WARNING, 12f, Palette.WARN),
            ui.hstack(8, cycleButton, ui.button("Share Results", Ui.Btn.SECONDARY) { share() }, weighted = true),
        )
    }

    override fun onShow() {
        select(current, send = false)
        renderCodes()
        rawFrame7Text.text = DashService.lastFrame7Hex ?: "No '7' frame received yet. Connect to your scooter first."
    }

    private fun sendWeather() {
        val w = WEATHER_VALUES[weatherPick]
        if (!DashService.testWeather(w)) host.toast("Connect to the bike first")
        else host.toast("Sent weather ${w.name} (${w.code}) for 15 s")
    }

    private fun sendStatus() {
        if (DashService.linkState != ClusterLink.State.READY) {
            host.toast("Connect to the bike first")
            return
        }
        val code = STATUS_CODES[statusPick]
        if (!DashService.testStatus(current, code)) {
            host.toast(NAVIGATING)
            return
        }
        lastCode = CodeMarks.status(code)
        renderCodes()
    }

    private fun sendMessage() {
        val app = APP_CODES[appPick]
        if (!DashService.testMessage(app)) {
            host.toast("Connect to the bike first")
            return
        }
        lastCode = CodeMarks.message(app)
        renderCodes()
    }

    /** Saves what the dash did with the last code sent; tapping the same verdict again clears it. */
    private fun markCode(shows: Boolean) {
        val key = lastCode ?: run {
            host.toast("Send a status or message first")
            return
        }
        val marks = prefs.codeMarks
        prefs.codeMarks = marks.with(key, if (marks[key] == shows) null else shows)
        renderCodes()
    }

    private fun renderCodes() {
        statusHint.text = "${STATUS_CODES[statusPick]}: ${STATUS_MEANINGS[statusPick]}"
        val key = lastCode
        if (key == null) {
            codeMarkText.text = "Send a code, then mark what the dash did"
            codeMarkText.setTextColor(Palette.MUTED)
            return
        }
        val what = if (key[0] == 's') "Status ${key[1]}" else "Message ${key[1]}"
        when (prefs.codeMarks[key]) {
            true -> { codeMarkText.text = "$what · Marked: Shows Something"; codeMarkText.setTextColor(Palette.OK) }
            false -> { codeMarkText.text = "$what · Marked: Shows Nothing"; codeMarkText.setTextColor(Palette.DANGER) }
            null -> { codeMarkText.text = "$what · Not Marked Yet"; codeMarkText.setTextColor(Palette.MUTED) }
        }
    }

    private fun testAlert(overheat: Boolean) {
        val sent = com.mayureshraval.accessnav.service.DashService.instance?.testThermalAlert(overheat) ?: false
        if (!sent) host.toast("Connect the bike first: turn the ignition on with the app connected")
    }

    override fun onHide() {
        stopCycle()
        stopStopwatchTimerOnly()
        stopAnim()
        stopProbeTypeScan()
        stopProbeSlotSweep()
    }

    private fun updateStopwatchUi(elapsedMs: Long) {
        val totalSecs = elapsedMs / 1000L
        val mins = (totalSecs / 60L)
        val secs = totalSecs % 60L
        val centis = (elapsedMs % 1000L) / 10L
        swClockText.text = String.format(java.util.Locale.US, "%02d:%02d.%02d", mins, secs, centis)
    }

    private fun pushStopwatchFrame(elapsedMs: Long) {
        if (DashService.linkState != ClusterLink.State.READY) return
        if (bottomChannel == 0) {
            val t = BottomDashAnim.formatStopwatchTriptych(elapsedMs, swLaps)
            DashService.testText(t.left4, t.mid6, t.right4)
            swSubText.text = "Nav Row: ${t.left4} | ${t.mid6} | ${t.right4}"
        } else {
            val twoRow = BottomDashAnim.formatStopwatchTwoRow12(elapsedMs, swRunning, swLaps)
            DashService.testHelloBanner(twoRow.toHello20(), durationMs = 15_000L)
            swSubText.text = "12 Up : ${twoRow.top12}\n12 Down: ${twoRow.bot12}"
        }
    }

    private fun toggleStopwatch() {
        if (swRunning) {
            swAccumMs += System.currentTimeMillis() - swStartMs
            swRunning = false
            view.removeCallbacks(stopwatchTicker)
            swStartBtn.text = "▶ Resume"
            pushStopwatchFrame(swAccumMs)
            return
        }
        stopAnim()
        stopCycle()
        if (DashService.linkState != ClusterLink.State.READY) {
            host.toast("Connect to scooter to mirror on dash (timer runs locally too)")
        }
        swStartMs = System.currentTimeMillis()
        swRunning = true
        swLastBlePushMs = 0L
        swStartBtn.text = "⏸ Pause"
        view.post(stopwatchTicker)
    }

    private fun lapStopwatch() {
        val elapsed = if (swRunning) swAccumMs + (System.currentTimeMillis() - swStartMs) else swAccumMs
        swLaps++
        updateStopwatchUi(elapsed)
        pushStopwatchFrame(elapsed)
        host.toast("Lap $swLaps · ${swClockText.text}")
    }

    private fun resetStopwatch() {
        swRunning = false
        swAccumMs = 0L
        swLaps = 0
        view.removeCallbacks(stopwatchTicker)
        swStartBtn.text = "▶ Start"
        updateStopwatchUi(0L)
        swSubText.text = "Ready · 12 chars upper + 12 chars lower"
        DashService.stopDashTestFrame()
    }

    private fun stopStopwatchTimerOnly() {
        if (swRunning) {
            swAccumMs += System.currentTimeMillis() - swStartMs
            swRunning = false
            view.removeCallbacks(stopwatchTicker)
            swStartBtn.text = "▶ Resume"
        }
    }

    private fun currentBikeTickerText(): String {
        val bike = DashService.liveBike
        val spd = bike?.speedKmh ?: 0
        val fuel = bike?.fuelBars?.let { "$it BARS" } ?: "-- BARS"
        val temp = bike?.engineTempC?.let { "${it}C" } ?: "--C"
        val volts = prefs.scooterBatteryVolts.takeIf { it > 0f }?.let { String.format(java.util.Locale.US, "%.1fV", it) } ?: ""
        return listOf("ACCESS $spd KMH", fuel, temp, volts).filter { it.isNotEmpty() }.joinToString(" * ")
    }

    private fun updateAnimPreview() {
        if (animPickIdx < BottomDashAnim.ANIMATIONS.size) {
            val anim = BottomDashAnim.ANIMATIONS[animPickIdx]
            if (bottomChannel == 0) {
                val f = anim.frames4_6_4[animFrameIdx % anim.frames4_6_4.size]
                animPreviewText.text = "${anim.name}: [ ${f.left4} | ${f.mid6} | ${f.right4} ]"
            } else {
                val f = anim.frames12x2[animFrameIdx % anim.frames12x2.size]
                animPreviewText.text = "${anim.name} (12+12)\n${f.top12}\n${f.bot12}"
            }
        } else {
            val win = BottomDashAnim.tickerTwoRow12(currentBikeTickerText(), animFrameIdx)
            animPreviewText.text = "Ticker (12+12)\n${win.top12}\n${win.bot12}"
        }
    }

    private fun sendCurrentAnimStep() {
        updateAnimPreview()
        if (animPickIdx < BottomDashAnim.ANIMATIONS.size) {
            val anim = BottomDashAnim.ANIMATIONS[animPickIdx]
            if (bottomChannel == 0) {
                val f = anim.frames4_6_4[animFrameIdx % anim.frames4_6_4.size]
                DashService.testText(f.left4, f.mid6, f.right4)
            } else {
                val f = anim.frames12x2[animFrameIdx % anim.frames12x2.size]
                DashService.testHelloBanner(f.toHello20(), durationMs = 15_000L)
            }
        } else {
            val win = BottomDashAnim.tickerTwoRow12(currentBikeTickerText(), animFrameIdx)
            if (bottomChannel == 0) {
                val joined = win.toHello20()
                DashService.testText(joined.substring(0, 4), joined.substring(4, 10), joined.substring(10, 14))
            } else {
                DashService.testHelloBanner(win.toHello20(), durationMs = 15_000L)
            }
        }
    }

    private fun toggleAnim() {
        if (animRunning) {
            stopAnim()
            return
        }
        if (DashService.linkState != ClusterLink.State.READY) {
            host.toast("Connect to the bike first")
            return
        }
        stopCycle()
        stopStopwatchTimerOnly()
        animRunning = true
        animFrameIdx = 0
        animToggleBtn.text = "⏹ Stop Animation"
        view.post(animTicker)
    }

    private fun stopAnim() {
        animRunning = false
        view.removeCallbacks(animTicker)
        animToggleBtn.text = "▶ Run Animation"
    }

    private fun stepProbeType(delta: Int) {
        val cur = probeTypeInput.text.toString().toIntOrNull() ?: probeTypeCode
        probeTypeCode = ((cur + delta) % 256 + 256) % 256
        probeTypeInput.setText(probeTypeCode.toString())
    }

    private fun stepProbeSlotVal(delta: Int) {
        val cur = probeSlotValInput.text.toString().toIntOrNull() ?: probeSlotVal
        probeSlotVal = ((cur + delta) % 256 + 256) % 256
        probeSlotValInput.setText(probeSlotVal.toString())
    }

    private fun buildProbePayload26(): ByteArray = when (probePayloadFill) {
        0 -> ByteArray(26) { 0x00 }
        1 -> ByteArray(26) { 0xFF.toByte() }
        2 -> ByteArray(26) { if (it % 2 == 0) 0x55 else 0xAA.toByte() }
        else -> ByteArray(26) { idx ->
            val word = "TEST"
            if (idx < 4) word[idx].code.toByte() else 0x30.toByte()
        }
    }

    private fun sendSecretTypeProbe(typeByte: Int) {
        if (DashService.linkState != ClusterLink.State.READY) {
            host.toast("Connect to the bike first")
            return
        }
        val payload = buildProbePayload26()
        val previewModel = ClusterModels.fromBleName(prefs.clusterName)
        val previewHex = SuzukiFrames.hex(SuzukiFrames.rawFrame(typeByte, payload, previewModel.checksum))
        probeHexText.text = "Type 0x%02X (%d):\n%s".format(typeByte, typeByte, previewHex)
        val ok = DashService.testSecretRawFrame { m -> SuzukiFrames.rawFrame(typeByte, payload, m.checksum) }
        if (!ok) host.toast(NAVIGATING)
    }

    private fun sendUnusedSlotProbe(value: Int) {
        if (DashService.linkState != ClusterLink.State.READY) {
            host.toast("Connect to the bike first")
            return
        }
        val (label, isStatus, byteIdx) = PROBE_SLOTS[probeSlotPick]
        val previewModel = ClusterModels.fromBleName(prefs.clusterName)
        val sample = if (isStatus) {
            SuzukiFrames.statusSlotProbe(byteIdx, value, previewModel.checksum, previewModel.statusLayout)
        } else {
            SuzukiFrames.navigationSlotProbe(current, byteIdx, value, previewModel.checksum)
        }
        probeHexText.text = "$label = 0x%02X (%d):\n%s".format(value, value, SuzukiFrames.hex(sample))
        val ok = DashService.testSecretRawFrame { m ->
            if (isStatus) {
                SuzukiFrames.statusSlotProbe(byteIdx, value, m.checksum, m.statusLayout)
            } else {
                SuzukiFrames.navigationSlotProbe(current, byteIdx, value, m.checksum)
            }
        }
        if (!ok) host.toast(NAVIGATING)
    }

    private fun toggleProbeTypeScan() {
        if (probeScanning) {
            stopProbeTypeScan()
            return
        }
        if (DashService.linkState != ClusterLink.State.READY) {
            host.toast("Connect to the bike first")
            return
        }
        stopCycle()
        stopProbeSlotSweep()
        probeTypeCode = probeTypeInput.text.toString().toIntOrNull()?.coerceIn(0, 255) ?: probeTypeCode
        probeScanning = true
        probeTypeScanBtn.text = "Stop"
        view.post(probeTypeStepper)
    }

    private fun stopProbeTypeScan() {
        probeScanning = false
        view.removeCallbacks(probeTypeStepper)
        probeTypeScanBtn.text = "Scan"
    }

    private fun toggleProbeSlotSweep() {
        if (probeSlotScanning) {
            stopProbeSlotSweep()
            return
        }
        if (DashService.linkState != ClusterLink.State.READY) {
            host.toast("Connect to the bike first")
            return
        }
        stopCycle()
        stopProbeTypeScan()
        probeSlotVal = probeSlotValInput.text.toString().toIntOrNull()?.coerceIn(0, 255) ?: probeSlotVal
        probeSlotScanning = true
        probeSlotSweepBtn.text = "Stop"
        view.post(probeSlotStepper)
    }

    private fun stopProbeSlotSweep() {
        probeSlotScanning = false
        view.removeCallbacks(probeSlotStepper)
        probeSlotSweepBtn.text = "Sweep"
    }

    private fun legendItem(label: String, color: Int): LinearLayout = LinearLayout(ui.ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(View(ui.ctx).apply { background = ui.rounded(color, 4) },
            LinearLayout.LayoutParams(ui.dp(8), ui.dp(8)).apply { marginEnd = ui.dp(6) })
        addView(ui.text(label, 11f, Palette.MUTED))
    }

    private fun cap(s: String) = ui.text(s.uppercase(java.util.Locale.US), 11f, Palette.MUTED, Ui.Weight.BOLD).apply { letterSpacing = 0.12f }

    private fun textInput(value: String, max: Int) = ui.input(value, "$max chars") {}.apply {
        filters = arrayOf(android.text.InputFilter.LengthFilter(max))
        gravity = Gravity.CENTER
        minWidth = 0
    }

    /** Grid cell: rounded tile, a ring when selected, a coloured dot once marked. */
    private fun cellBackground(selected: Boolean, mark: IconMarks.Mark?): android.graphics.drawable.Drawable {
        val base = if (selected) {
            ui.rounded(Palette.ACCENT_BG, 10).apply { setStroke(ui.dp(2), Palette.ACCENT_SOFT) }
        } else {
            ui.rounded(Palette.INSET, 10, Palette.UNTESTED_BORDER)
        }
        val dotColor = when (mark) {
            IconMarks.Mark.RIGHT -> Palette.OK
            IconMarks.Mark.WRONG -> Palette.DANGER
            null -> return android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Palette.RIPPLE), base, null)
        }
        val dot = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(dotColor)
        }
        val layers = android.graphics.drawable.LayerDrawable(arrayOf<android.graphics.drawable.Drawable>(base, dot)).apply {
            setLayerSize(1, ui.dp(6), ui.dp(6))
            setLayerGravity(1, Gravity.TOP or Gravity.END)
            setLayerInset(1, 0, ui.dp(4), ui.dp(4), 0)
        }
        return android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Palette.RIPPLE), layers, null)
    }

    private fun select(id: Int, send: Boolean) {
        current = ((id - 1 + LAST_ICON) % LAST_ICON) + 1
        if (send) send()
        render()
    }

    private fun send() {
        if (DashService.linkState != ClusterLink.State.READY) {
            host.toast("Connect to the bike first")
            stopCycle()
            return
        }
        if (!DashService.testIcon(current)) {
            host.toast(NAVIGATING)
            stopCycle()
        }
    }

    private fun sendText() {
        if (DashService.linkState != ClusterLink.State.READY) {
            host.toast("Connect to the bike first")
            return
        }
        if (!DashService.testText(textTurn.text.toString(), textEta.text.toString(), textLeft.text.toString())) {
            host.toast(NAVIGATING)
        }
    }

    /** Saves the verdict for the selected icon, then moves on and shows the next one. */
    private fun mark(m: IconMarks.Mark) {
        val marks = prefs.iconMarks
        prefs.iconMarks = marks.with(current, if (marks[current] == m) null else m)
        if (current < LAST_ICON && DashService.linkState == ClusterLink.State.READY) {
            select(current + 1, send = true)
        } else {
            render()
        }
    }

    private fun render() {
        val icon = ClusterIcon.fromId(current)
        idText.text = "Icon $current · " + (icon?.label ?: "Not In The Icon Table")
        ring.set(icon?.let { TurnArt.of(it) }, if (icon == null) null else 500.0)
        ring.contentDescription = icon?.label ?: "Icon $current"
        val marks = prefs.iconMarks
        markText.text = when (marks[current]) {
            IconMarks.Mark.RIGHT -> "Marked: Looks Right"
            IconMarks.Mark.WRONG -> "Marked: Looks Wrong"
            null -> "Not Tested Yet"
        }
        markText.setTextColor(when (marks[current]) {
            IconMarks.Mark.RIGHT -> Palette.OK
            IconMarks.Mark.WRONG -> Palette.DANGER
            null -> Palette.MUTED
        })
        val right = marks.count(IconMarks.Mark.RIGHT)
        val wrong = marks.count(IconMarks.Mark.WRONG)
        countsText.text = "$right Right · $wrong Wrong · ${LAST_ICON - right - wrong} Untested"
        cells.forEachIndexed { i, cell ->
            val id = i + 1
            cell.background = cellBackground(id == current, marks[id])
            cell.setTextColor(if (id == current) Palette.TEXT else if (marks[id] == null) Palette.MUTED else Palette.TEXT_SOFT)
        }
    }

    private fun toggleCycle() {
        if (cycling) {
            stopCycle()
            return
        }
        if (DashService.linkState != ClusterLink.State.READY) {
            host.toast("Connect to the bike first")
            return
        }
        cycling = true
        cycleButton.text = "Stop Cycle"
        select(1, send = true)
        view.postDelayed(stepper, 2_500)
    }

    private fun stopCycle() {
        cycling = false
        view.removeCallbacks(stepper)
        cycleButton.text = "Cycle All"
    }

    private fun share() {
        val model = ClusterModels.fromBleName(prefs.clusterName).displayName
        val codes = prefs.codeMarks.summary()
        val text = prefs.iconMarks.summary(model, LAST_ICON) + if (codes.isEmpty()) "" else "\n\n" + codes.trimEnd()
        host.shareText("Mayuresh Nav Dash Test", text)
    }

    companion object {
        const val LAST_ICON = 64

        private val STATUS_CODES = listOf('0', '1', '2', '3', '4', '5', '6')
        private val STATUS_MEANINGS = listOf(
            "No SIM",
            "Navigating, as on every ride",
            "Rerouting (Suzuki's international app)",
            "Via point reached (Suzuki's international app)",
            "Phone GPS off",
            "Arrived",
            "No internet",
        )
        private val APP_LABELS = listOf("SMS (N)", "WhatsApp (W)", "Other (X)")
        private val APP_CODES = listOf('N', 'W', 'X')
        private val WEATHER_VALUES = listOf(
            SuzukiFrames.Weather.CLEAR,
            SuzukiFrames.Weather.CLOUDY,
            SuzukiFrames.Weather.FOG,
            SuzukiFrames.Weather.RAIN,
            SuzukiFrames.Weather.THUNDER,
            SuzukiFrames.Weather.HOT,
        )
        private val WEATHER_LABELS = listOf("Clear", "Cloudy", "Fog", "Rain", "Storm", "Hot")
        private val PROBE_SLOTS = listOf(
            Triple("Nav[3]", false, 3),
            Triple("Nav[15]", false, 15),
            Triple("Nav[25]", false, 25),
            Triple("Nav[27]", false, 27),
            Triple("Stat[16]", true, 16),
            Triple("Stat[21]", true, 21),
        )
        const val NAVIGATING = "A route is active. Dash Test works when Google Maps isn't navigating."


        const val ICON_WARNING =
            "Some icons may not show on your dash. Icons 47 to 64 differ between left- and right-hand " +
                "traffic and between Suzuki models: on a Gixxer SF 250, 46 is a \"!\" and 47 to 64 are blank."
    }
}
