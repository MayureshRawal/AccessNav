package com.mayureshraval.accessnav.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.mayureshraval.accessnav.fuel.FuelBook
import com.mayureshraval.accessnav.fuel.FuelStore
import com.mayureshraval.accessnav.fuel.Range
import com.mayureshraval.accessnav.fuel.Refill
import com.mayureshraval.accessnav.service.DashService
import com.mayureshraval.accessnav.trips.TripFormat
import java.util.Locale

/** Number formats shared by the fuel screens. */
object FuelFormat {
    fun kmpl(v: Double?) = v?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
    fun litres(v: Double) = String.format(Locale.US, if (v >= 10) "%.1f" else "%.2f", v).trimEnd('0').trimEnd('.')
    fun rupees(v: Double) = "₹" + String.format(Locale.US, "%,.0f", v)
    fun range(r: Range?) = r?.let { "≈ ${it.km} km" } ?: "--"
}

/**
 * Mileage and range: what is left in the tank, km/l per tank, km per bar as
 * learned so far, and every refill.
 */
class FuelScreen(host: MainActivity) : Screen(host) {

    private val rangeText = TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = 46f
        gravity = Gravity.CENTER
        setTextColor(Palette.TEXT)
    }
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
    private val rangeNote = ui.text("", 12f, Palette.MUTED).apply { gravity = Gravity.CENTER }
    private val average = number(20f)
    private val lastTank = number(20f)
    private val cost = number(20f)
    private val chart = KmplBarsView(ui.ctx)
    private val chartCard: LinearLayout
    private val barCells = List(FuelBook.MAX_BARS) { number(16f) }
    // Piece 1 is the E bar, as on the dash: steady while it is just the last bar, in reserve when it blinks.
    private val segCells = List(FuelBook.MAX_BARS) { GaugeCellView(ui.ctx, isE = it == 0) }
    private val barCols = ArrayList<LinearLayout>()
    private val refillList = ui.vstack(0)
    private val refillCard: LinearLayout
    private val empty = ui.text(
        "No refills yet. They show up when the fuel bars go up while the app is connected, or add one below.",
        13f, Palette.MUTED,
    ).apply { setPadding(ui.dp(4), 0, ui.dp(4), 0) }

    private val changed: () -> Unit = { render() }

    override val view: View

    init {
        val header = host.bikeHeader(MainActivity.BIKE_FUEL)
        val hero = ui.card(cap("Range to Reserve").apply { gravity = Gravity.CENTER }, rangeText, rangeNote, gapDp = 4, padDp = 18)
        val stats = ui.hstack(
            8,
            stat("Average", average, "km/l"),
            stat("Last Tank", lastTank, "km/l"),
            stat("Cost", cost, "per km"),
            weighted = true,
        )
        chartCard = ui.card(
            LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.text("km/l Per Tank", 14f, Palette.TEXT, Ui.Weight.MEDIUM),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(ui.text("Full tank to full tank", 11f, Palette.MUTED))
            },
            chart,
            gapDp = 10,
        )
        // The card gives its children wrap-content height; the chart needs a fixed one.
        chart.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(80))

        // One strip across the card like the dash's fuel gauge: the E bar (bar 1),
        // then five slanted segments, each lit while the gauge shows that bar.
        val barsRow = LinearLayout(ui.ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0 until FuelBook.MAX_BARS) {
            val column = ui.vstack(
                2,
                segCells[i],
                barCells[i].apply { gravity = Gravity.CENTER },
            )
            barCols += column
            barsRow.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val barsCard = ui.card(
            ui.text("km Per Bar", 14f, Palette.TEXT, Ui.Weight.MEDIUM),
            barsRow,
            reserveBanner,
            ui.text("Learned while the app is connected. \"--\" is still the estimate from the tank size; Reserve starts when E blinks.", 11f, Palette.MUTED),
            gapDp = 10,
        )
        val note = ui.infoNote("How Accurate Is This?") { host.showInfo("How Accurate Is This?", ACCURACY_NOTE) }

        refillCard = ui.listCard(refillList)
        view = host.page(
            header,
            hero,
            stats,
            chartCard,
            barsCard,
            cap("Refills").apply { setPadding(ui.dp(4), ui.dp(6), 0, 0) },
            refillCard,
            empty,
            ui.button("Add Refill", Ui.Btn.SECONDARY, 48) { RefillSheet(host, null).show() },
            ui.sectionHeader(com.mayureshraval.accessnav.R.drawable.ic_fuel, "Fuel Settings"),
            settingsCard(),
            note,
        )
    }

    override fun onShow() {
        FuelStore.addListener(changed)
        DashService.addStateListener(changed)
        render()
    }

    override fun onHide() {
        FuelStore.removeListener(changed)
        DashService.removeStateListener(changed)
    }

    private fun render() {
        val state = FuelStore.state(host)
        val maxBars = FuelStore.maxBars(host)
        val mileage = FuelBook.mileage(state.refills)
        val live = DashService.liveBike
        val data = live ?: prefs.lastBike
        val odo = data?.odoKm ?: state.lastOdoKm ?: 0
        val bars = live?.fuelBars ?: data?.fuelBars ?: state.gaugeBars
        val range = FuelStore.range(host, odo, bars)
        rangeText.text = FuelFormat.range(range)
        rangeText.post { gradientText(rangeText) }
        val learnedBars = (1..maxBars).count { state.bars[it].samples > 0 }
        rangeNote.text = when {
            bars == null -> "Turn the ignition on with the app connected to read the fuel gauge"
            bars == 0 -> "On reserve · Refuel now"
            bars == 1 -> "Last bar · Refuel now"
            range?.estimate == true -> "$bars of $maxBars bars · Estimate, still learning"
            else -> "$bars of $maxBars bars · learned from $learnedBars bars"
        }

        average.text = FuelFormat.kmpl(mileage.average)
        lastTank.text = FuelFormat.kmpl(mileage.last)
        cost.text = mileage.costPerKm?.let { String.format(Locale.US, "₹%.1f", it) } ?: "--"
        chart.set(mileage.perTank.takeLast(8))
        chartCard.visibility = if (mileage.perTank.isNotEmpty()) View.VISIBLE else View.GONE

        segCells[0].reserve = FuelBook.reserveLit(bars)
        // The E bar is blinking on the dash: say so in words under the strip.
        reserveBanner.visibility = if (FuelBook.reserveLit(bars)) View.VISIBLE else View.GONE
        reserveBanner.text = "On reserve • Refuel now" + (range?.let { " about ${it.km} km to reserve" } ?: "")
        for (i in 0 until FuelBook.MAX_BARS) {
            barCols[i].visibility = if (i < maxBars) View.VISIBLE else View.GONE
            val bar = i + 1
            segCells[i].lit = FuelBook.segmentLit(bars, bar)
            val avg = state.bars[bar].average
            barCells[i].text = avg?.let { it.toInt().toString() } ?: "--"
            barCells[i].setTextColor(if (avg == null) Palette.MUTED else Palette.TEXT)
        }

        refillList.removeAllViews()
        state.refills.forEach { r -> refillList.addView(refillRow(r)) }
        refillCard.visibility = if (state.refills.isEmpty()) View.GONE else View.VISIBLE
        empty.visibility = if (state.refills.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun refillRow(r: Refill): View {
        val detail = buildList {
            r.litres?.let { add((if (r.litresEstimated) "≈ " else "") + FuelFormat.litres(it) + " L") }
            r.amount?.let { add(FuelFormat.rupees(it)) }
            if (r.full) add("Full")
            r.tripABeforeKm?.let { add("Trip A ${FuelFormat.litres(it)} km") }
            val tank = FuelStore.spec(host)
            if (tank != null) FuelBook.fuelBeforeFill(r.litres, r.full, tank)?.let {
                add("≈ ${FuelFormat.litres(it)} L left before filling")
            }
            if (r.litres == null && r.amount == null) add("Not filled in")
            if (!r.manual) add("${r.barsBefore} → ${r.barsAfter} bars") else add("Added by hand")
        }.joinToString(" · ")
        return ui.navRow(TripFormat.day(r.at) + " · " + String.format(Locale.US, "%,d km", r.odoKm)) {
            RefillSheet(host, r).show()
        }.apply {
            val texts = getChildAt(0) as LinearLayout
            texts.addView(ui.text(detail, 12f, if (r.answered) Palette.MUTED else Palette.WARN))
        }
    }

    private fun settingsCard(): LinearLayout {
        val model = FuelStore.modelSpec(host)
        fun litresInput(value: Float, default: Double?, save: (Float) -> Unit) =
            ui.input(if (value > 0f) FuelFormat.litres(value.toDouble()) else "", default?.let { FuelFormat.litres(it) + " L" } ?: "Auto",
                decimal = true) {
                save(it.replace(',', '.').toFloatOrNull()?.takeIf { v -> v > 0f } ?: 0f)
                render()
            }.apply { filters = arrayOf(android.text.InputFilter.LengthFilter(5)) }
        val resetLearning = ui.navRow("Reset Learned Range") {
            confirm("Reset Learned Range?", "Range goes back to the estimate from the tank size and learns again. Refills and mileage are kept.") {
                FuelStore.resetLearning(host)
                host.toast("Learned range reset")
            }
        }
        val deleteFuel = ui.navRow("Delete All Fuel Data") {
            confirm("Delete All Fuel Data?", "Every refill, the mileage history and the learned range will be removed.") {
                FuelStore.deleteAll(host)
                host.toast("Fuel data deleted")
            }
        }
        listOf(resetLearning, deleteFuel).forEach { ((it.getChildAt(0) as LinearLayout).getChildAt(0) as TextView).setTextColor(Palette.DANGER) }
        return ui.listCard(
            ui.row("Tank Size", "Litres. Empty uses your bike's" + (model?.let { " (${FuelFormat.litres(it.tankLitres)} L)" } ?: ""),
                litresInput(prefs.fuelTank, model?.tankLitres) { prefs.fuelTank = it }),
            ui.row("Reserve", "Litres left when the last bar blinks" + (model?.let { " (${FuelFormat.litres(it.reserveLitres)} L)" } ?: ""),
                litresInput(prefs.fuelReserve, model?.reserveLitres) { prefs.fuelReserve = it }),
            ui.switchRow("Ask At Refill", "Litres and amount paid, after the fuel bars go up", prefs.askAtRefill) {
                prefs.askAtRefill = it
            },
            ui.row("Low Range Warning", "km, on the Ride tab. Empty to turn off",
                ui.input(prefs.lowRangeKm.takeIf { it > 0 }?.toString() ?: "", "Off", numeric = true) {
                    prefs.lowRangeKm = it.toIntOrNull()?.coerceIn(0, 999) ?: 0
                }),
            resetLearning,
            deleteFuel,
        )
    }

    private fun confirm(title: String, message: String, action: () -> Unit) {
        AlertDialog.Builder(host, host.dialogTheme)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Confirm") { _, _ -> action() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun gradientText(t: TextView) {
        val w = t.paint.measureText(t.text.toString())
        if (w <= 0f) return
        val start = (t.width - w) / 2
        t.paint.shader = LinearGradient(start, 0f, start + w, 0f,
            intArrayOf(Palette.ACCENT_MID, Palette.ACCENT_END), null, Shader.TileMode.CLAMP)
        t.invalidate()
    }

    private fun number(sizeSp: Float) = TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = sizeSp
        setTextColor(Palette.TEXT)
        gravity = Gravity.CENTER
    }

    private fun cap(s: String) = ui.caption(s)

    private fun stat(label: String, value: TextView, unit: String): LinearLayout =
        ui.vstack(2, cap(label).apply { gravity = Gravity.CENTER }, value, cap(unit).apply { gravity = Gravity.CENTER }).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = ui.rounded(Palette.SURFACE, 16, Palette.BORDER)
            setPadding(ui.dp(6), ui.dp(10), ui.dp(6), ui.dp(10))
        }

    companion object {
        const val ACCURACY_NOTE =
            "Access Nav works out mileage and range from the 5 fuel bars (5.3 L tank) and the ODO, not from a fuel sensor, so the " +
                "numbers are rough at first: the first tank is an estimate from the tank size.\n\n" +
                "Range excludes reserve fuel. An uncertain reading counts as half a bar, or a quarter on the last bar. Range is learned from the moment each bar drops, which the app only sees while it is connected. " +
                "Rides without the app still count towards km/l (the ODO keeps counting) but not towards range, and " +
                "refills made with the app off are missed unless you add them by hand.\n\n" +
                "For the best numbers, keep the phone connected for whole tanks, such as on long rides and tours, " +
                "and fill to the top when you can."
    }
}

/** Bottom sheet to fill in (or add by hand) a refill: litres, amount paid, full tank. */
class RefillSheet(private val host: MainActivity, private val refill: Refill?) {
    private val ui = host.ui

    fun show() {
        val r = refill
        val odoInput = field(
            r?.odoKm?.toString() ?: (DashService.liveBike?.odoKm ?: host.prefs.lastBike?.odoKm)?.toString() ?: "",
            "ODO km", decimal = false,
        )
        val litresInput = field(r?.takeIf { !it.litresEstimated }?.litres?.let { FuelFormat.litres(it) } ?: "", "Litres", decimal = true)
        val amountInput = field(r?.amount?.let { String.format(Locale.US, "%.0f", it) } ?: "", "Amount Paid ₹", decimal = true)
        val full = Switch(ui.ctx).apply { isChecked = r?.full ?: false }
        val initialTripA = r?.tripABeforeKm
        val tripInput = field(initialTripA?.let(FuelFormat::litres).orEmpty(), "Before reset, km", decimal = true)
        val resetTripA = Switch(ui.ctx).apply { isChecked = r?.tripAReset ?: false }
        val fuelLeft = ui.text("", 12f, Palette.MUTED)
        val spec = FuelStore.spec(host)

        fun updateFuelLeft() {
            val added = litresInput.text.toString().positiveNumber()
            val before = if (spec != null && added != null) {
                FuelBook.fuelBeforeFill(added, full.isChecked, spec)
            } else null
            fuelLeft.text = when {
                before != null -> "Estimated fuel before refill · ${FuelFormat.litres(before)} L"
                !full.isChecked -> "Turn on Filled to the top if you filled the tank completely."
                else -> "Enter litres added to estimate how much fuel was left."
            }
        }
        full.setOnCheckedChangeListener { _, _ -> updateFuelLeft() }
        litresInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = updateFuelLeft()
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        updateFuelLeft()

        val title = when {
            r == null -> "Add Refill"
            r.answered -> "Edit Refill"
            else -> "Refuelled?"
        }
        val sub = when {
            r == null -> "For a refill the app missed. Use the ODO reading at the pump."
            r.manual -> "Added by hand at ${String.format(Locale.US, "%,d", r.odoKm)} km"
            else -> "Fuel went from ${r.barsBefore} to ${r.barsAfter} bars at ${String.format(Locale.US, "%,d", r.odoKm)} km"
        }
        val views = ArrayList<View>()
        views += ui.vstack(2, ui.text(title, 18f, Palette.TEXT, Ui.Weight.BOLD), ui.text(sub, 13f, Palette.MUTED))
        if (r == null) views += labelled("Odo", odoInput)
        views += ui.hstack(10, labelled("Litres filled", litresInput), labelled("Amount Paid", amountInput), weighted = true)
        views += ui.text("Use litres from the pump receipt for the best mileage estimate.", 12f, Palette.MUTED)
        views += ui.row("Filled to the top", "Enables a fuel-left estimate and full-to-full mileage", full)
            .apply { setOnClickListener { full.toggle() } }
        views += fuelLeft
        views += labelled("Trip A at the pump", tripInput)
        views += ui.row("Reset Trip A at this refill", "Marks the start of the next Trip A distance", resetTripA)
            .apply { setOnClickListener { resetTripA.toggle() } }

        lateinit var dialog: android.app.Dialog
        val save = ui.button("Save Refill", Ui.Btn.PRIMARY, 48) {
            if (saveFrom(odoInput, litresInput, amountInput, full.isChecked, tripInput, resetTripA.isChecked)) dialog.dismiss()
        }
        val second = when {
            r == null -> ui.button("Cancel", Ui.Btn.SECONDARY, 48) { dialog.dismiss() }
            !r.answered -> ui.button("I didn't refuel", Ui.Btn.SECONDARY, 48) {
                FuelStore.rejectDetectedRefill(host, r)
                host.toast("False fuel-bar increase ignored")
                dialog.dismiss()
            }
            else -> ui.button("Delete", Ui.Btn.SECONDARY, 48) {
                dialog.dismiss()
                confirmDelete(r)
            }.apply { setTextColor(Palette.DANGER) }
        }
        views += ui.hstack(10, second, save, weighted = true)
        if (r != null && !r.answered) {
            views += ui.text("Use “I didn't refuel” if the gauge jumped because of a bump or temporary reading.", 11f, Palette.MUTED)
                .apply { gravity = Gravity.CENTER }
        }
        dialog = ui.sheet(*views.toTypedArray())
    }

    private fun String.positiveNumber(): Double? =
        trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

    private fun saveFrom(
        odoInput: EditText, litresInput: EditText, amountInput: EditText, full: Boolean,
        tripInput: EditText, reset: Boolean,
    ): Boolean {
        val r = refill
        val odo = if (r == null) odoInput.text.toString().trim().toIntOrNull() else r.odoKm
        if (odo == null || odo <= 0) { host.toast("Enter the ODO reading"); return false }
        val litresText = litresInput.text.toString().trim()
        val typedLitres = litresText.positiveNumber()
        if (litresText.isNotEmpty() && typedLitres == null) {
            litresInput.error = "Enter litres greater than zero"
            return false
        }
        val amount = amountInput.text.toString().replace(",", "").positiveNumber()
        val tripText = tripInput.text.toString().trim()
        val tripA = tripText.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
        if (tripText.isNotEmpty() && tripA == null) {
            tripInput.error = "Enter Trip A in kilometres"
            return false
        }
        val tripEdited = tripText != r?.tripABeforeKm?.let(FuelFormat::litres).orEmpty() ||
            reset != (r?.tripAReset ?: false)
        val spec = FuelStore.spec(host)
        if (typedLitres != null && spec != null && typedLitres > spec.tankLitres * 1.1) {
            host.toast("That's more than the ${FuelFormat.litres(spec.tankLitres)} L tank. Check the litres or the Tank Size in Settings.")
            return false
        }
        val at = r?.at ?: System.currentTimeMillis()
        val estimated = if (typedLitres == null && amount != null) FuelBook.litresFromAmount(FuelStore.refills(host), amount, at) else null
        FuelStore.save(
            host,
            Refill(
                at = at,
                odoKm = odo,
                barsBefore = r?.barsBefore ?: -1,
                barsAfter = r?.barsAfter ?: -1,
                litres = typedLitres ?: estimated,
                litresEstimated = typedLitres == null && estimated != null,
                amount = amount,
                full = full,
                answered = true,
                tripABeforeKm = tripA,
                tripAReset = reset,
                tripAEdited = tripEdited || r?.tripAEdited == true,
            ),
        )
        return true
    }

    private fun confirmDelete(r: Refill) {
        AlertDialog.Builder(host, host.dialogTheme)
            .setTitle("Delete Refill?")
            .setMessage("The refill at ${String.format(Locale.US, "%,d", r.odoKm)} km will be removed from mileage.")
            .setPositiveButton("Delete") { _, _ -> FuelStore.delete(host, r.id) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun field(value: String, hint: String, decimal: Boolean) =
        ui.input(value, hint, numeric = !decimal, decimal = decimal) {}.apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            textSize = 16f
            minWidth = 0
            setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        }

    private fun labelled(label: String, input: EditText): LinearLayout =
        ui.vstack(6, ui.caption(label), input)
}

/** Small bar chart of km/l per tank, oldest on the left. */
class KmplBarsView(ctx: Context) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = DashFonts.numbers
    }
    private val rect = RectF()
    private var values: List<Double> = emptyList()

    fun set(v: List<Double>) {
        values = v
        contentDescription = "km per litre per tank: " + v.joinToString { FuelFormat.kmpl(it) }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (values.isEmpty()) return
        val gap = 6 * d
        val top = 14 * d
        val w = (width - gap * (values.size - 1)) / values.size
        val max = values.max()
        val min = (values.min() * 0.8).coerceAtMost(max * 0.8)
        label.color = Palette.MUTED
        label.textSize = 10 * d
        values.forEachIndexed { i, v ->
            val frac = ((v - min) / (max - min).coerceAtLeast(0.001)).toFloat().coerceIn(0.15f, 1f)
            val left = i * (w + gap)
            val barTop = top + (height - top) * (1 - frac)
            rect.set(left, barTop, left + w, height.toFloat())
            paint.shader = LinearGradient(0f, barTop, 0f, height.toFloat(), Palette.ACCENT_MID, Palette.ACCENT, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(rect, 4 * d, 4 * d, paint)
            canvas.drawText(FuelFormat.kmpl(v), left + w / 2, barTop - 3 * d, label)
        }
    }
}

/**
 * One piece of the fuel strip, drawn like the dash's gauge: a slanted segment,
 * or the E bar (bar 1). Filled while [lit]; the E bar also shows red while
 * [reserve], the blinking last bar. An outline otherwise.
 */
class GaugeCellView(ctx: Context, private val isE: Boolean) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { pathEffect = CornerPathEffect(3 * d) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = d
        pathEffect = CornerPathEffect(3 * d)
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = DashFonts.numbers
        textSize = 13 * d
    }
    private val path = Path()
    private val box = RectF()

    var lit = false
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    /** Only for the E bar: the gauge reads 0 bars, the last bar blinking. */
    var reserve = false
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    /** 24 dp tall unless the parent says otherwise, so it shows inside a wrap-content column. */
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthSpec), resolveSize((24 * d).toInt(), heightSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val warn = isE && reserve
        val on = lit || warn
        fill.color = if (warn) Palette.DANGER else Palette.TEXT
        line.color = if (on) fill.color else Palette.MUTED
        val m = 4 * d
        if (isE) {
            box.set(m, d / 2, w - m, h - d / 2)
            if (on) canvas.drawRoundRect(box, 4 * d, 4 * d, fill)
            canvas.drawRoundRect(box, 4 * d, 4 * d, line)
            label.color = if (on) Palette.SHEET else Palette.TEXT
            canvas.drawText("E", w / 2, h / 2 - (label.ascent() + label.descent()) / 2, label)
            return
        }
        val slant = h * 0.25f
        path.reset()
        path.moveTo(m, h - d / 2)
        path.lineTo(w - m - slant, h - d / 2)
        path.lineTo(w - m, d / 2)
        path.lineTo(m + slant, d / 2)
        path.close()
        if (lit) canvas.drawPath(path, fill)
        canvas.drawPath(path, line)
    }
}
