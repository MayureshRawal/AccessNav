package com.mayureshraval.accessnav.ui

import android.app.AlertDialog
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.mayureshraval.accessnav.R
import com.mayureshraval.accessnav.fuel.FuelStore
import com.mayureshraval.accessnav.fuel.Range
import com.mayureshraval.accessnav.nav.NavSnapshot
import com.mayureshraval.accessnav.protocol.BikeData
import com.mayureshraval.accessnav.protocol.EngineState
import java.util.Locale

/**
 * The live card at the top of the Ride tab: the next turn with its distance
 * ring, the speedometer, fuel and ETA. The trip meters sit below it as three
 * small cards ([chips]).
 */
class DashPanel(private val host: MainActivity) {

    private val ui = host.ui
    private val prefs = host.prefs

    private val turn = TurnRingView(ui.ctx)
    /** Shown in the turn ring's place when there is a parked spot and no route. */
    private val parkIcon = ui.iconTile(R.drawable.ic_parking, 64, 28, Palette.ACCENT_SOFT, Palette.ACCENT_BG, 32).apply {
        visibility = View.GONE
    }
    private lateinit var topRow: LinearLayout
    private lateinit var topDivider: View
    private val distance = numberText(26f, Palette.TEXT)
    private val instruction = ui.text("", 13f, Palette.MUTED).apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val speed = SpeedGaugeView(ui.ctx)

    private val fuelIcon = ImageView(ui.ctx)
    private val fuel = FuelCellsView(ui.ctx).apply { useGradientScale = true }
    private val rangeText = numberText(17f, Palette.TEXT)
    private val rangeUnit = label("km")
    private val fuelRow: LinearLayout
    private val reserveBanner = ui.text("", 13f, Palette.TEXT).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = ui.dp(8).toFloat()
            setColor(0x33FF5A4E)
            setStroke(ui.dp(1), 0xFFFF5A4E.toInt())
        }
        visibility = View.GONE
    }

    private val engineIcon = ImageView(ui.ctx).apply { setImageResource(R.drawable.ic_engine_temp) }
    private val engineBar = EngineHeatView(ui.ctx)
    private val engineText = numberText(17f, Palette.TEXT)
    private val engineUnit = label("°C")
    private val engineState = ui.text("", 11f, Palette.MUTED, Ui.Weight.MEDIUM)
    private val scooterIcon = ImageView(ui.ctx).apply { setImageResource(R.drawable.ic_scooter_battery) }
    private val scooterBar = FuelCellsView(ui.ctx).apply { showE = false }
    private val scooterVoltsValue = numberText(16f, Palette.TEXT)
    private val scooterVoltsUnit = label("V")
    private val scooterVoltsText = ui.text("", 11f, Palette.MUTED)
    private val scooterHealthBadge = ui.text("", 11f, Palette.OK, Ui.Weight.MEDIUM)
    private val scooterBatteryBlock: LinearLayout

    private val battIcon = ImageView(ui.ctx).apply { setImageResource(R.drawable.ic_phone_battery) }
    private val battBar = FuelCellsView(ui.ctx).apply { showE = false }
    private val battPct = numberText(16f, Palette.TEXT)
    private val battHealthBadge = ui.text("", 11f, Palette.OK, Ui.Weight.MEDIUM)
    private val batteryBlock: LinearLayout
    private val engineBlock: LinearLayout
    private val chipsRow: LinearLayout

    private val eta = numberText(17f, Palette.TEXT)
    private val remaining = numberText(17f, Palette.TEXT)
    private val etaRow: LinearLayout

    private val odo = numberText(19f, Palette.TEXT)
    private val tripA = numberText(19f, Palette.TEXT)
    private val tripB = numberText(19f, Palette.TEXT)
    private val sync = ui.text("", 12f, Palette.MUTED).apply { gravity = Gravity.CENTER }
    /** When the numbers were last read, in the card's top right corner. */
    private val syncedAt = ui.text("", 11f, Palette.MUTED).apply {
        gravity = Gravity.END
        setLineSpacing(0f, 1.1f)
    }

    val view: View

    /** ODO, Trip A and Trip B, plus a setup hint under them before the first reading. */
    val chips: View

    init {
        val content = ui.vstack(12)
        content.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16))

        topRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(android.widget.FrameLayout(ui.ctx).apply {
                addView(turn, android.widget.FrameLayout.LayoutParams(ui.dp(64), ui.dp(64)))
                addView(parkIcon, android.widget.FrameLayout.LayoutParams(ui.dp(64), ui.dp(64)))
            }, LinearLayout.LayoutParams(ui.dp(64), ui.dp(64)).apply { marginEnd = ui.dp(12) })
            addView(ui.vstack(2, distance, instruction), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(syncedAt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP
                marginStart = ui.dp(8)
            })
        }
        content.addView(topRow)
        topDivider = View(ui.ctx).apply { setBackgroundColor(Palette.BORDER) }
        content.addView(topDivider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(1)))
        content.addView(speed, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(190)))

        fuelRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(fuelIcon, LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)).apply { marginEnd = ui.dp(10) })
            addView(fuel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(rangeText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(12) })
            addView(rangeUnit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(4) })
            isClickable = true
            isFocusable = true
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Palette.RIPPLE), null, ui.rounded(android.graphics.Color.WHITE, 10),
            )
            setOnClickListener { host.showFuel() }
        }
        content.addView(fuelRow)
        content.addView(reserveBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ui.dp(6) })

        val scooterTop = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(scooterIcon, LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)).apply { marginEnd = ui.dp(10) })
            addView(scooterBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(scooterVoltsValue, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(12) })
            addView(scooterVoltsUnit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(2) })
        }
        val scooterMeta = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(scooterVoltsText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(scooterHealthBadge)
        }
        scooterBatteryBlock = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Palette.RIPPLE), null, ui.rounded(android.graphics.Color.WHITE, 10),
            )
            setOnClickListener { askScooterVoltage() }
            addView(scooterTop)
            addView(scooterMeta, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(4)
            })
        }
        content.addView(scooterBatteryBlock)

        val battTop = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(battIcon, LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)).apply { marginEnd = ui.dp(10) })
            addView(battBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(battPct, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(12) })
            addView(label("%"), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(2) })
        }
        batteryBlock = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(battTop)
            addView(battHealthBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.END
                topMargin = ui.dp(4)
            })
        }
        content.addView(batteryBlock)

        val engineRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(engineIcon, LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)).apply { marginEnd = ui.dp(10) })
            addView(engineBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(engineText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(12) })
            addView(engineUnit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(4) })
        }
        engineBlock = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(engineRow)
            addView(engineState, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.END
                topMargin = ui.dp(6)
            })
        }
        content.addView(engineBlock)

        etaRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(label("ETA"), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(8) })
            addView(eta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(remaining, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(6) })
            addView(label("left"))
        }
        content.addView(etaRow)

        content.background = ui.cardSurface(Palette.SURFACE, 22, Palette.BORDER)
        if (Palette.surfaceStyle == Palette.SurfaceStyle.NEUMORPHISM ||
            Palette.surfaceStyle == Palette.SurfaceStyle.SKEUOMORPHISM ||
            Palette.surfaceStyle == Palette.SurfaceStyle.POLYMORPHISM
        ) {
            content.elevation = ui.dp(4).toFloat()
        }
        view = content

        chipsRow = ui.hstack(8, chip("Odo", odo), chip("Trip A", tripA), chip("Trip B", tripB), weighted = true)
        chips = ui.vstack(
            10,
            chipsRow,
            sync,
        )
    }

    /**
     * [live] is true while readings come from the dash; [data] may be the
     * last saved reading. [syncNote] is a setup hint under the trip meters;
     * [syncedAt] is the short "when" shown in the top right corner.
     */
    fun render(
        nav: NavSnapshot?, data: BikeData?, live: Boolean, etaText: String?, syncNote: String?, syncedAt: String?, range: Range?,
        parked: com.mayureshraval.accessnav.trips.Parked? = null,
    ) {
        this.syncedAt.text = syncedAt.orEmpty()
        this.syncedAt.visibility = if (syncedAt.isNullOrBlank()) View.GONE else View.VISIBLE
        this.syncedAt.contentDescription = syncedAt?.let { "Last synced " + it.replace('\n', ' ') }

        val art = nav?.let { TurnArt.of(it.icon) }
        turn.set(art, nav?.metersToTurn)
        turn.contentDescription = nav?.icon?.label ?: "No route"
        distance.text = nav?.metersToTurn?.let { formatDistance(it) } ?: "--"
        distance.setTextColor(if (nav == null) Palette.MUTED else Palette.TEXT)
        val text = when {
            nav == null -> "Start a route in Google Maps"
            !nav.instruction.isNullOrBlank() -> nav.instruction
            else -> nav.icon?.label ?: "Follow the route"
        }
        instruction.text = text
        instruction.setTextColor(if (nav == null) Palette.ACCENT_SOFT else Palette.MUTED)
        topRow.tag = if (nav == null) "idle" else "nav"
        renderParked(if (nav == null) parked else null, live)

        if (!live) {
            val hasData = data != null
            topDivider.visibility = if (hasData || nav != null) View.VISIBLE else View.GONE
            speed.visibility = View.GONE
            if (data == null) {
                fuelRow.visibility = View.GONE
                reserveBanner.visibility = View.GONE
            } else {
                fuelRow.visibility = View.VISIBLE
                val maxBars = FuelStore.maxBars(host)
                val filled = (data.fuelBars ?: 0).coerceAtMost(maxBars)
                fuel.showE = true
                fuel.set(filled, maxBars)
                fuelIcon.setImageResource(R.drawable.ic_fuel)
                fuelIcon.setColorFilter(fuel.levelColor)
                fuelRow.contentDescription =
                    "Last fuel $filled of $maxBars bars" + (range?.let { ", about ${it.km} km to reserve. Opens Fuel." } ?: "")
                val showRange = range != null
                rangeText.visibility = if (showRange) View.VISIBLE else View.GONE
                rangeUnit.visibility = rangeText.visibility
                rangeText.text = range?.let { "≈ ${it.km}" } ?: ""
                val inReserve = data.fuelBars == 0 || data.fuelBars == 1
                reserveBanner.visibility = if (inReserve) View.VISIBLE else View.GONE
                reserveBanner.text = "Last reading · Refuel now" + (range?.let { " · about ${it.km} km to reserve" } ?: "")
                fuelRow.isClickable = true
            }
            renderEngine(data?.engineTempC, false)
            renderBattery()
            etaRow.visibility = if (nav == null) View.GONE else View.VISIBLE
            eta.text = etaText ?: "--"
            remaining.text = nav?.remainingMeters?.let { formatDistance(it) } ?: "--"
            chipsRow.visibility = View.VISIBLE
            odo.text = data?.let { String.format(Locale.US, "%,d", it.odoKm) } ?: "--"
            tripA.text = data?.let { String.format(Locale.US, "%.1f", it.tripAKm) } ?: "--"
            tripB.text = data?.let { String.format(Locale.US, "%.1f", it.tripBKm) } ?: "--"
            sync.text = syncNote.orEmpty()
            sync.visibility = if (syncNote.isNullOrBlank()) View.GONE else View.VISIBLE
            sync.setTextColor(Palette.MUTED)
            return
        }

        topDivider.visibility = View.VISIBLE
        speed.visibility = View.VISIBLE
        speed.setSpeed(data?.speedKmh)

        if (data == null) {
            fuelRow.visibility = View.GONE
            reserveBanner.visibility = View.GONE
        } else {
            fuelRow.visibility = View.VISIBLE
            val maxBars = FuelStore.maxBars(host)
            val filled = (data.fuelBars ?: 0).coerceAtMost(maxBars)
            fuel.showE = true
            fuel.set(filled, maxBars)
            fuelIcon.setImageResource(R.drawable.ic_fuel)
            fuelIcon.setColorFilter(fuel.levelColor)
            fuelRow.contentDescription =
                "Fuel $filled of $maxBars bars" + (range?.let { ", about ${it.km} km to reserve. Opens Fuel." } ?: "")
            val showRange = range != null
            rangeText.visibility = if (showRange) View.VISIBLE else View.GONE
            rangeUnit.visibility = rangeText.visibility
            rangeText.text = range?.let { "≈ ${it.km}" } ?: ""
            // The gauge's E bar is blinking: say so in words, not only with the pulse.
            // The gauge's E bar is blinking on the dash: say so in words, not only with the pulse.
            val inReserve = data.fuelBars == 0 || data.fuelBars == 1
            reserveBanner.visibility = if (inReserve) View.VISIBLE else View.GONE
            reserveBanner.text = "Low fuel · Refuel now" + (range?.let { " about ${it.km} km to reserve" } ?: "")
            fuelRow.isClickable = true
        }

        renderEngine(data?.engineTempC, true)
        renderBattery()

        etaRow.visibility = if (nav == null) View.GONE else View.VISIBLE
        eta.text = etaText ?: "--"
        remaining.text = nav?.remainingMeters?.let { formatDistance(it) } ?: "--"

        chipsRow.visibility = View.VISIBLE
        odo.text = data?.let { String.format(Locale.US, "%,d", it.odoKm) } ?: "--"
        tripA.text = data?.let { String.format(Locale.US, "%.1f", it.tripAKm) } ?: "--"
        tripB.text = data?.let { String.format(Locale.US, "%.1f", it.tripBKm) } ?: "--"
        sync.text = syncNote.orEmpty()
        sync.visibility = if (syncNote.isNullOrBlank()) View.GONE else View.VISIBLE
        sync.setTextColor(Palette.OK)
    }

    /** Parked Spot takes over the disconnected/idle view with area name and map handoff. */
    private fun renderParked(p: com.mayureshraval.accessnav.trips.Parked?, live: Boolean) {
        turn.visibility = if (p == null) View.VISIBLE else View.INVISIBLE
        parkIcon.visibility = if (p == null) View.GONE else View.VISIBLE
        distance.typeface = if (p == null) DashFonts.numbers else android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        distance.textSize = if (p == null) 26f else 17f
        distance.maxLines = if (p == null) 1 else 2
        distance.ellipsize = TextUtils.TruncateAt.END
        if (p == null) {
            if (!live && topRow.tag == "idle") {
                distance.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                distance.textSize = 17f
                distance.text = "Parked · Disconnected"
                distance.setTextColor(Palette.TEXT)
                instruction.text = "Open in-app Google Maps or turn on ignition"
                instruction.setTextColor(Palette.ACCENT_SOFT)
            }
            if (topRow.tag == "idle") {
                topRow.isClickable = true
                topRow.background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Palette.RIPPLE), null, ui.rounded(android.graphics.Color.WHITE, 12),
                )
                topRow.contentDescription = "Open Google Maps"
                topRow.setOnClickListener { host.openGoogleMaps() }
            } else {
                topRow.isClickable = false
                topRow.background = null
                topRow.contentDescription = null
            }
            return
        }
        distance.text = "Parked" + (p.place?.let { " · $it" } ?: " · Last Location Saved")
        distance.setTextColor(Palette.TEXT)
        instruction.text = if (live) "Open In Maps" else "Last parked area · Tap for walking directions"
        instruction.setTextColor(Palette.ACCENT_SOFT)
        topRow.isClickable = true
        topRow.background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(Palette.RIPPLE), null, ui.rounded(android.graphics.Color.WHITE, 12),
        )
        topRow.contentDescription = "Parked" + (p.place?.let { " near $it" } ?: "") + ". Opens walking directions in Google Maps."
        topRow.setOnClickListener { openParked(p) }
    }

    private fun openParked(p: com.mayureshraval.accessnav.trips.Parked) {
        val walk = android.content.Intent(android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse("google.navigation:q=${p.lat},${p.lng}&mode=w"))
            .setPackage("com.google.android.apps.maps")
        val any = android.content.Intent(android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse("geo:${p.lat},${p.lng}?q=${p.lat},${p.lng}(Parked bike)"))
        try {
            host.startActivity(walk)
        } catch (_: Exception) {
            try { host.startActivity(any) } catch (_: Exception) { host.toast("No maps app found") }
        }
    }

    /**
     * Engine temperature row; hidden on bikes whose dash sends none. Engine
     * heat changes quickly, so without a live link it says Bike Not Connected
     * instead of showing an old reading. Labels follow the rider's limits.
     */
    private fun renderEngine(reading: Int?, live: Boolean) {
        val barMode = prefs.engineBarMode
        engineUnit.text = if (barMode) "C–H" else "°C"
        engineBlock.visibility = if (reading == null) View.GONE else View.VISIBLE
        if (reading == null) return
        if (!live) {
            val bars = EngineState.chBars(reading)
            if (barMode) {
                engineBar.setBars(bars)
                engineText.text = "$bars/6"
            } else {
                engineBar.set(reading)
                engineText.text = reading.toString()
            }
            engineText.setTextColor(Palette.MUTED)
            engineIcon.setColorFilter(Palette.MUTED)
            engineState.visibility = View.VISIBLE
            engineState.text = "Last Sync"
            engineState.setTextColor(Palette.MUTED)
            engineState.background = ui.rounded(Accents.withAlpha(Palette.MUTED, 0x1E), 8)
            engineState.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
            engineBlock.contentDescription = "Last recorded engine temp"
            return
        }
        val c = reading
        val bars = EngineState.chBars(c)
        val state = if (barMode) EngineState.ofBars(bars) else EngineState.of(c, prefs.engineWarmC, prefs.engineHotC)
        if (barMode) {
            engineBar.setBars(bars)
            engineText.text = "$bars/6"
        } else {
            engineBar.set(c)
            engineText.text = c.toString()
        }
        val color = when (state) {
            EngineState.WARMING_UP -> EngineHeatView.COLD
            EngineState.NORMAL -> Palette.OK
            EngineState.HOT -> Palette.DANGER
            null -> Palette.TEXT
        }
        engineText.setTextColor(color)
        engineIcon.setColorFilter(if (state == null) Palette.MUTED else color)
        engineState.visibility = if (state == null) View.GONE else View.VISIBLE
        engineState.text = state?.label.orEmpty()
        engineState.setTextColor(color)
        engineState.background = ui.rounded(Accents.withAlpha(color, 0x24), 8)
        engineState.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
        engineBlock.contentDescription = if (barMode) "Engine temp $bars of 6 C to H" else "Engine $c degrees Celsius"
    }

    private fun renderBattery() {
        val intent = host.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        val pct = if (level >= 0) (level * 100 / scale).coerceIn(0, 100) else 0
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val healthCode = intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_GOOD)
            ?: BatteryManager.BATTERY_HEALTH_GOOD
        val healthLabel = when (healthCode) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Health: Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Health: Overheat"
            BatteryManager.BATTERY_HEALTH_COLD -> "Health: Cold"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Health: Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Health: Over-Volt"
            else -> "Health: Check"
        }
        val healthColor = if (healthCode == BatteryManager.BATTERY_HEALTH_GOOD) Palette.OK else Palette.WARN
        val bars = ((pct * 6 + 50) / 100).coerceIn(0, 6)
        battBar.set(bars, 6)
        battPct.text = pct.toString()
        battIcon.setColorFilter(battBar.levelColor)
        battHealthBadge.text = (if (charging) "Phone Charging · " else "Phone · ") + healthLabel
        battHealthBadge.setTextColor(healthColor)
        battHealthBadge.background = ui.rounded(Accents.withAlpha(healthColor, 0x24), 8)
        battHealthBadge.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))

        val v = prefs.scooterBatteryVolts
        if (v > 0f) {
            val (state, color, barsFilled) = when {
                v > 14.8f -> Triple("Overcharging", Palette.DANGER, 6)
                v >= 13.5f -> Triple("Charging", Palette.OK, 6)
                v >= 12.6f -> Triple("Full", Palette.OK, 6)
                v >= 12.2f -> Triple("Good", Palette.OK, 5)
                v >= 12.0f -> Triple("Fair", Palette.WARN, 3)
                else -> Triple("Weak", Palette.DANGER, 1)
            }
            scooterBar.set(barsFilled, 6)
            scooterIcon.setColorFilter(color)
            scooterVoltsValue.text = String.format(Locale.US, "%.1f", v)
            scooterVoltsValue.setTextColor(color)
            scooterVoltsUnit.visibility = View.VISIBLE
            scooterVoltsText.text = "Access 12V · Tap to update"
            scooterHealthBadge.visibility = View.VISIBLE
            scooterHealthBadge.text = "Scooty · $state"
            scooterHealthBadge.setTextColor(color)
            scooterHealthBadge.background = ui.rounded(Accents.withAlpha(color, 0x24), 8)
            scooterHealthBadge.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
        } else {
            scooterBar.set(0, 6)
            scooterIcon.setColorFilter(Palette.MUTED)
            scooterVoltsValue.text = "--"
            scooterVoltsValue.setTextColor(Palette.MUTED)
            scooterVoltsUnit.visibility = View.VISIBLE
            scooterVoltsText.text = "Access 12V Battery · Tap to log from dash"
            scooterHealthBadge.visibility = View.VISIBLE
            scooterHealthBadge.text = "12.6V full"
            scooterHealthBadge.setTextColor(Palette.MUTED)
            scooterHealthBadge.background = ui.rounded(Accents.withAlpha(Palette.MUTED, 0x1E), 8)
            scooterHealthBadge.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
        }
    }

    private fun askScooterVoltage() {
        val input = EditText(ui.ctx).apply {
            hint = "e.g. 12.6"
            if (prefs.scooterBatteryVolts > 0f) setText(String.format(Locale.US, "%.1f", prefs.scooterBatteryVolts))
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
        }
        AlertDialog.Builder(host, host.dialogTheme)
            .setTitle("Access 125 12V Battery")
            .setMessage(
                "Enter voltage (V) from the scooter dash (MODE button).\n" +
                    "• 12.6–12.8V: Full\n" +
                    "• 12.2–12.5V: Good\n" +
                    "• 12.0–12.1V: Fair\n" +
                    "• 13.5–14.5V: Charging (engine on)\n" +
                    "• < 12.0V: Weak",
            )
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val v = input.text.toString().replace(',', '.').toFloatOrNull()
                prefs.scooterBatteryVolts = v?.coerceIn(8f, 16f) ?: 0f
                renderBattery()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun numberText(sizeSp: Float, color: Int) = TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = sizeSp
        setTextColor(color)
    }

    private fun label(s: String) = ui.caption(s)

    /** A centred label and number on a small card. */
    private fun chip(title: String, value: TextView): LinearLayout {
        value.gravity = Gravity.CENTER
        return ui.vstack(2, label(title).apply { gravity = Gravity.CENTER }, value).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = ui.cardSurface(Palette.SURFACE, 16, Palette.BORDER)
            setPadding(ui.dp(6), ui.dp(10), ui.dp(6), ui.dp(10))
        }
    }

    private fun formatDistance(m: Double): String =
        if (m < 1000) "${(m / 10).toInt() * 10} m" else String.format(Locale.US, "%.1f km", m / 1000)
}
