package com.mayureshraval.accessnav.ui

import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.mayureshraval.accessnav.ble.ClusterLink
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
    private val rawIconInput = ui.input("65", "0-255", numeric = true) {}.apply { gravity = Gravity.CENTER }
    private var weatherPick = 3 // RAIN
    private val rawFrame7Text = ui.text("", 11f, Palette.MUTED).apply { typeface = android.graphics.Typeface.MONOSPACE }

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

        val probeCard = ui.card(
            ui.text("Custom Icon Probe & Raw Frame '7'", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
            ui.text(
                "Note: Your Access LCD reads turn icons from its internal ROM via a 1-byte ID (0–255); " +
                    "BLE cannot upload custom pixel bitmaps into empty ROM slots. Probe IDs 65–255 here to find any hidden firmware icons, or use Text Test above for custom text.",
                12f, Palette.MUTED,
            ),
            ui.hstack(
                8,
                rawIconInput,
                ui.button("Send ID (0–255)", Ui.Btn.PRIMARY, 46) { sendRawIcon() },
                weighted = true,
            ),
            ui.text("Latest Raw Telemetry ('7' Frame)", 13f, Palette.TEXT, Ui.Weight.MEDIUM),
            rawFrame7Text,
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
            textCard,
            alertCard,
            protocolCard,
            probeCard,
            ui.text(ICON_WARNING, 12f, Palette.WARN),
            ui.hstack(8, cycleButton, ui.button("Share Results", Ui.Btn.SECONDARY) { share() }, weighted = true),
        )
    }

    override fun onShow() {
        select(current, send = false)
        renderCodes()
        rawFrame7Text.text = DashService.lastFrame7Hex ?: "No '7' frame received yet. Connect to your scooter first."
    }

    private fun sendRawIcon() {
        val id = rawIconInput.text.toString().trim().toIntOrNull()
        if (id == null || id !in 0..255) {
            host.toast("Enter an icon ID between 0 and 255")
            return
        }
        if (DashService.linkState != ClusterLink.State.READY) {
            host.toast("Connect to the bike first")
            return
        }
        if (!DashService.testIcon(id)) host.toast(NAVIGATING) else host.toast("Sent raw icon ID $id")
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
        const val NAVIGATING = "A route is active. Dash Test works when Google Maps isn't navigating."


        const val ICON_WARNING =
            "Some icons may not show on your dash. Icons 47 to 64 differ between left- and right-hand " +
                "traffic and between Suzuki models: on a Gixxer SF 250, 46 is a \"!\" and 47 to 64 are blank."
    }
}
