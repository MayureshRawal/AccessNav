package com.mayureshraval.accessnav.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.mayureshraval.accessnav.R
import com.mayureshraval.accessnav.protocol.EngineState
import com.mayureshraval.accessnav.service.DashService
import com.mayureshraval.accessnav.thermal.Thermals
import com.mayureshraval.accessnav.trips.Trip
import com.mayureshraval.accessnav.trips.TripFormat
import com.mayureshraval.accessnav.trips.TripStore
import java.util.Locale

/**
 * Thermals: the live engine temperature, how it has moved over the last 30
 * minutes, the hottest point of recent trips, and the rider's engine limits
 * and dash alerts.
 */
class ThermalsScreen(host: MainActivity) : Screen(host) {

    private val gauge = ThermalGaugeView(ui.ctx)
    private val stateChip = ui.text("", 12f, Palette.MUTED, Ui.Weight.MEDIUM)
    private val warmUpNote = ui.text("", 12f, Palette.MUTED).apply { gravity = Gravity.CENTER }
    private val graph = TempGraphView(ui.ctx)
    private val maxText = number()
    private val avgText = number()
    private val hotText = number()
    private val tripBars = TripHeatBarsView(ui.ctx)
    private val tripsCard: LinearLayout
    private var barTrips: List<Trip> = emptyList()
    private val sharingStatus = ui.text("", 15f, Palette.TEXT, Ui.Weight.BOLD)
    private val sharingDetail = ui.text("", 13f, Palette.TEXT_SOFT)
    private val rawDiagText = ui.text("", 11f, Palette.MUTED).apply {
        typeface = android.graphics.Typeface.MONOSPACE
    }

    private val changed: () -> Unit = { render() }

    override val view: View

    init {
        val chipRow = LinearLayout(ui.ctx).apply {
            gravity = Gravity.CENTER
            addView(stateChip)
        }
        val gaugeCard = ui.card(gauge, chipRow, warmUpNote, gapDp = 6, padDp = 14)
        gauge.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(200))

        val monitor = ui.card(
            LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.text("Temp Monitor", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(ui.text("Last 30 min", 11f, Palette.MUTED))
            },
            graph,
            ui.hstack(0, stat(maxText, "Max °C"), stat(avgText, "Avg °C"), stat(hotText, "Above Hot"), weighted = true),
            gapDp = 10,
        )
        graph.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(110))

        tripsCard = ui.card(
            LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.text("Recent Trips", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(ui.text("Max engine temp", 11f, Palette.MUTED))
            },
            tripBars,
            ui.text("Tap a bar to open that trip", 11f, Palette.MUTED),
            gapDp = 10,
        )
        tripBars.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(80))
        tripBars.onPick = { i -> barTrips.getOrNull(i)?.let { host.showTrip(it.id) } }

        view = host.page(
            host.bikeHeader(MainActivity.BIKE_THERMALS),
            ui.card(sharingStatus, sharingDetail, gapDp = 6),
            gaugeCard,
            monitor,
            tripsCard,
            ui.sectionHeader(R.drawable.ic_engine_temp, "Live BLE Frame '7' Telemetry"),
            ui.card(rawDiagText, gapDp = 6),
            ui.sectionHeader(R.drawable.ic_engine_temp, "Thermal Settings"),
            settingsCard(),
            ui.infoNote("How Dash Alerts Work") {
                host.showInfo(
                    "Dash Alerts",
                    "Dash alerts appear on the dash's call screen for the time you pick, then close by themselves. " +
                        "Warmed Up is skipped during a route. Engine Overheat still shows, for 5 s at most, so the arrows aren't hidden for long.",
                )
            },
        )
    }

    override fun onShow() {
        Thermals.addListener(changed)
        DashService.addStateListener(changed)
        render()
    }

    override fun onHide() {
        Thermals.removeListener(changed)
        DashService.removeStateListener(changed)
    }

    private fun render() {
        val s = Thermals.session
        val telemetry = DashService.liveThermalPayload
        val connected = DashService.linkState == com.mayureshraval.accessnav.ble.ClusterLink.State.READY
        val live = telemetry?.temperatureC
        val (status, detail) = when {
            !connected -> "Thermal data · Bike disconnected" to "Connect Ride Connect with the ignition on to check your scooter."
            telemetry == null -> "Thermal data · Waiting for telemetry" to "Connected. Waiting for a valid Bluetooth reading from the dash."
            live != null -> "Thermal data · Shared" to "The dash is sending engine temperature. Latest reading $live °C."
            telemetry.fuelLayout -> "Thermal data · Not shared" to
                "The latest valid dash frame carries the fuel counter. The scooter’s C–H indicator is displayed locally on the dash."
            else -> "Thermal data · No sample yet" to "The dash uses a temperature field and has no usable reading in the latest frame."
        }
        sharingStatus.text = status
        sharingDetail.text = detail
        val raw7 = DashService.lastFrame7Hex.takeIf { telemetry != null }
        rawDiagText.text = raw7?.let {
            val payload = it.split(" ").drop(25).take(3).joinToString(" ")
            "Latest valid '7' frame\n$it\nThermal / fuel bytes [25–27] · $payload"
        } ?: "No valid frame for this connection yet."

        val state = if (live != null) {
            if (prefs.engineBarMode) EngineState.ofBars(EngineState.chBars(live))
            else EngineState.of(live, prefs.engineWarmC, prefs.engineHotC)
        } else null
        val color = colorFor(state)
        gauge.set(live, color)
        when {
            live == null -> stateChip.visibility = View.GONE
            prefs.engineBarMode -> chip("${EngineState.chBars(live)}/6 C–H · ${state?.label ?: ""}".trimEnd(' ', '·'), color)
            state != null -> chip(state.label, color)
            else -> stateChip.visibility = View.GONE
        }
        warmUpNote.text = s.warmUpMs?.let { "Warmed up in ${TripFormat.shortDuration(it / 1000)}" }.orEmpty()
        warmUpNote.visibility = if (live != null && s.warmUpMs != null) View.VISIBLE else View.GONE

        graph.set(s.samples, prefs.engineWarmC, prefs.engineHotC)
        maxText.text = s.maxC?.toString() ?: "--"
        avgText.text = s.averageC?.toString() ?: "--"
        hotText.text = if (prefs.engineHotC > 0) TripFormat.shortDuration(s.aboveHotMs / 1000) else "--"

        barTrips = TripStore.all(host).filter { it.maxEngineC != null }.take(8).reversed()
        tripsCard.visibility = if (barTrips.isEmpty()) View.GONE else View.VISIBLE
        tripBars.set(barTrips.map { it.maxEngineC!! }) { colorFor(EngineState.of(it, prefs.engineWarmC, prefs.engineHotC)) }
    }

    private fun chip(text: String, color: Int) {
        stateChip.visibility = View.VISIBLE
        stateChip.text = text
        stateChip.setTextColor(color)
        stateChip.background = ui.rounded(Accents.withAlpha(color, 0x26), 9)
        stateChip.setPadding(ui.dp(10), ui.dp(3), ui.dp(10), ui.dp(3))
    }

    private fun colorFor(state: EngineState?): Int = when (state) {
        EngineState.HOT -> Palette.DANGER
        EngineState.NORMAL -> Palette.OK
        EngineState.WARMING_UP -> EngineHeatView.COLD
        null -> Palette.TEXT
    }

    private fun settingsCard(): LinearLayout {
        fun limitInput(value: Int, save: (Int) -> Unit) =
            ui.input(value.takeIf { it > 0 }?.toString() ?: "", "Off", numeric = true) {
                save(it.toIntOrNull()?.coerceIn(0, 254) ?: 0)
                render()
            }
        return ui.listCard(
            ui.switchRow(
                "C–H Bars Mode (Access LCD)",
                "Shows 6-bar C to H level instead of raw °C (recommended for Access 125 ABS)",
                prefs.engineBarMode,
            ) {
                prefs.engineBarMode = it
                render()
            },
            ui.row("Engine Warm-Up Temp", "°C. Below this: Warming Up. Empty to turn off",
                limitInput(prefs.engineWarmC) { prefs.engineWarmC = it }),
            ui.row("Engine Heat Warning", "°C. At or above this: Hot, with a warning on the Ride tab. Empty to turn off",
                limitInput(prefs.engineHotC) { prefs.engineHotC = it }),
            ui.switchRow("Warmed Up Alert On Dash", "Shows WARMED UP on the dash's message screen once per ride when the engine reaches your warm-up temp. During a route it sits below the arrow",
                prefs.warmedUpDashAlert) { prefs.warmedUpDashAlert = it },
            ui.switchRow("Overheat Alert On Dash", "Shows ENGINE HOT on the dash's message screen when the engine reaches your heat warning, then every 5 min while hot. During a route it sits below the arrow",
                prefs.overheatDashAlert) { prefs.overheatDashAlert = it },
        )
    }

    private fun number() = TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = 19f
        setTextColor(Palette.TEXT)
        gravity = Gravity.CENTER
    }

    private fun stat(value: TextView, label: String): LinearLayout =
        ui.vstack(
            0, value,
            ui.caption(label).apply { gravity = Gravity.CENTER },
        ).apply { gravity = Gravity.CENTER_HORIZONTAL }
}
