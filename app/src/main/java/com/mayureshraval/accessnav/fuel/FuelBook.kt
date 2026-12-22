package com.mayureshraval.accessnav.fuel

/**
 * A refill: the fuel bars went up (or the rider added one by hand).
 * [litres] and [amount] are what the rider typed in; both may be missing.
 */
data class Refill(
    /** When it was noticed, in ms; also the refill's id. */
    val at: Long,
    val odoKm: Int,
    /** Bars before and after; -1 when added by hand. */
    val barsBefore: Int,
    val barsAfter: Int,
    val litres: Double? = null,
    /** True when [litres] was worked out from [amount] and an earlier price. */
    val litresEstimated: Boolean = false,
    /** Amount paid, in rupees. */
    val amount: Double? = null,
    /** Filled to the top. */
    val full: Boolean = false,
    /** The rider saved or skipped the prompt. */
    val answered: Boolean = false,
    /** Trip A distance at the pump before the rider reset it. */
    val tripABeforeKm: Double? = null,
    val tripAReset: Boolean = false,
    /** Rider-supplied reading takes precedence over a later dashboard snapshot. */
    val tripAEdited: Boolean = false,
) {
    val id: Long get() = at
    val manual: Boolean get() = barsBefore < 0
}

/** Km ridden on one fuel bar, summed over every time it was seen from start to end. */
data class BarStat(val km: Double = 0.0, val samples: Int = 0) {
    val average: Double? get() = if (samples > 0) km / samples else null
    fun add(sampleKm: Double) = BarStat(km + sampleKm, samples + 1)
}

/**
 * Everything the fuel tracker remembers. Range is learned from [bars]: the
 * km ridden while the gauge showed each bar. [segBar] is the bar being
 * watched now, since [segStartKm]; [segClean] is false when the start of
 * that bar was not seen (the app was not connected when it changed).
 */
data class FuelState(
    val refills: List<Refill> = emptyList(),
    val bars: List<BarStat> = List(FuelBook.MAX_BARS + 1) { BarStat() },
    val gaugeBars: Int? = null,
    val lastOdoKm: Int? = null,
    val segBar: Int? = null,
    val segStartKm: Int = 0,
    val segClean: Boolean = false,
    val pendingBars: Int? = null,
    val pendingCount: Int = 0,
    val lastTripAKm: Double? = null,
    val lastTripAOdoKm: Int? = null,
    val recentTripAReset: TripAReset? = null,
)

data class TripAReset(val at: Long, val odoKm: Int, val beforeKm: Double)

/** Tank size, reserve and a starting mileage for a model; see [FuelBook.specFor]. */
data class FuelSpec(val tankLitres: Double, val reserveLitres: Double, val defaultKmpl: Double)

data class Range(val km: Int, val estimate: Boolean)

data class Mileage(
    /** Average km/l over every full tank to full tank stretch with litres known. */
    val average: Double?,
    /** The latest such stretch. */
    val last: Double?,
    /** Each stretch, oldest first. */
    val perTank: List<Double>,
    /** Rupees per km, from stretches where every refill has an amount. */
    val costPerKm: Double?,
)

/**
 * Fuel tracking worked out from the fuel bars and the ODO the dash sends.
 * Pure logic; [FuelStore] keeps the state and calls in here.
 */
object FuelBook {

    const val MAX_BARS = 5

    /** Whether strip piece [segment] (1..[MAX_BARS], piece 1 being the E bar) is lit steadily while the gauge shows [bars]. */
    fun segmentLit(bars: Int?, segment: Int): Boolean = bars != null && segment in 1..bars

    /** The E bar, the last bar, blinks while the gauge shows 0 bars: the reserve. */
    fun reserveLit(bars: Int?): Boolean = bars == 0

    /** A new gauge level must show this many readings in a row (about 15 s). */
    private const val STABLE_READINGS = 3

    /** A bar change seen within this many km of the previous reading counts as seen live. */
    private const val LIVE_GAP_KM = 1

    /** No real bar lasts longer than this; longer samples are ignored. */
    private const val MAX_BAR_KM = 400

    /**
     * Suzuki Access 125 ABS Ride Connect (non-TFT): 5.3 L fuel tank, ~1.0 L
     * reserve when the E bar blinks, 50 km/l baseline. Overridable in Settings > Fuel.
     */
    fun specFor(modelName: String): FuelSpec? = FuelSpec(5.3, 1.0, 50.0)

    /**
     * Feeds one reading from the dash. Returns the new state and, when the
     * bars went up enough to be a refill, that refill (already added).
     */
    fun onReading(
        state: FuelState,
        odoKm: Int,
        bars: Int?,
        now: Long,
        maxBars: Int = MAX_BARS,
        tripAKm: Double? = null,
    ): Pair<FuelState, Refill?> {
        val s = withTripA(state, odoKm, tripAKm, now)
        if (bars == null) return s to null
        val shown = s.gaugeBars
        val lastOdo = s.lastOdoKm
        if (shown == null || lastOdo == null) {
            return s.copy(gaugeBars = bars, lastOdoKm = odoKm, segBar = bars, segStartKm = odoKm, segClean = false) to null
        }
        val live = odoKm - lastOdo in 0..LIVE_GAP_KM
        if (bars == shown) {
            return s.copy(lastOdoKm = odoKm, pendingBars = null, pendingCount = 0) to null
        }
        // While connected, a new level has to hold for a few readings: the
        // gauge can flicker on a slope. After a gap it is taken at once.
        val count = if (s.pendingBars == bars) s.pendingCount + 1 else 1
        if (live && count < STABLE_READINGS) {
            // Keep the ODO of the last steady reading, so the change is placed
            // where it started.
            return s.copy(pendingBars = bars, pendingCount = count) to null
        }
        val base = s.copy(lastOdoKm = odoKm, pendingBars = null, pendingCount = 0)

        if (bars > shown) {
            val refill = bars - shown >= 2 || bars >= maxBars
            if (!refill) return base to null // A single bar up: gauge noise.
            val r = applyTripAReset(
                Refill(at = now, odoKm = odoKm, barsBefore = shown, barsAfter = bars,
                    tripABeforeKm = tripAKm?.takeIf { it.isFinite() && it > 0.0 }),
                s.recentTripAReset,
            )
            return base.copy(
                refills = listOf(r) + s.refills,
                recentTripAReset = s.recentTripAReset.takeUnless { r.tripAReset },
                gaugeBars = bars,
                segBar = bars,
                segStartKm = odoKm,
                segClean = live && bars == maxBars,
            ) to r
        }

        // Bars went down.
        var learned = s.bars
        val km = odoKm - s.segStartKm
        if (live && shown - bars == 1 && s.segClean && s.segBar == shown && km in 1..MAX_BAR_KM) {
            learned = learned.toMutableList().also { it[shown] = it[shown].add(km.toDouble()) }
        }
        return base.copy(
            bars = learned,
            gaugeBars = bars,
            segBar = bars,
            segStartKm = odoKm,
            segClean = live && shown - bars == 1,
        ) to null
    }

    private const val RESET_WINDOW_MS = 15 * 60_000L

    fun applyTripAReset(refill: Refill, reset: TripAReset?): Refill {
        if (reset == null || refill.tripAEdited || refill.tripAReset ||
            kotlin.math.abs(refill.at - reset.at) > RESET_WINDOW_MS ||
            kotlin.math.abs(refill.odoKm - reset.odoKm) > 1
        ) return refill
        return refill.copy(tripABeforeKm = reset.beforeKm, tripAReset = true)
    }

    private fun withTripA(s: FuelState, odoKm: Int, tripAKm: Double?, now: Long): FuelState {
        val current = tripAKm?.takeIf { it.isFinite() && it >= 0 } ?: return s
        val previous = s.lastTripAKm
        val previousOdo = s.lastTripAOdoKm
        val reset = if (previous != null && previousOdo != null && odoKm - previousOdo in 0..1 &&
            current <= 0.3 && previous - current >= 0.5
        ) TripAReset(now, odoKm, previous) else null
        val candidate = if (reset == null) null else s.refills.firstOrNull {
            applyTripAReset(it, reset) != it
        }
        val refills = if (candidate == null) s.refills else s.refills.map {
            if (it.id == candidate.id) applyTripAReset(it, reset) else it
        }
        return s.copy(lastTripAKm = current, lastTripAOdoKm = odoKm,
            recentTripAReset = if (candidate != null) null else reset ?: s.recentTripAReset, refills = refills)
    }

    /** Nominal tank capacity minus litres added at a full fill. */
    fun fuelBeforeFill(litresAdded: Double?, full: Boolean, spec: FuelSpec): Double? {
        val added = litresAdded ?: return null
        if (!full || !added.isFinite() || added <= 0 || added > spec.tankLitres) return null
        return spec.tankLitres - added
    }

    /** Km/l from full tank to full tank, counting every refill in between. */
    fun mileage(refills: List<Refill>): Mileage {
        val list = refills.sortedBy { it.at }
        val perTank = ArrayList<Double>()
        var totalKm = 0.0
        var totalLitres = 0.0
        var costKm = 0.0
        var costAmount = 0.0
        var anchor: Refill? = null
        var litres = 0.0
        var amount = 0.0
        var exact = true
        var allPaid = true
        for (r in list) {
            if (anchor != null) {
                val l = r.litres
                if (l == null || r.litresEstimated) exact = false else litres += l
                val a = r.amount
                if (a == null) allPaid = false else amount += a
                if (r.full) {
                    val odoDistance = (r.odoKm - anchor.odoKm).toDouble()
                    val trip = r.tripABeforeKm
                    // Trip A has tenths of a kilometre. Use it only if its reset
                    // aligns with the previous full tank and the ODO corroborates it.
                    val km = if (anchor.tripAReset && odoDistance >= 0 && trip != null &&
                        trip.isFinite() && trip > 0 && kotlin.math.abs(trip - odoDistance) <= 1.0
                    ) trip else odoDistance
                    if (exact && litres > 0 && km > 0) {
                        perTank += km / litres
                        totalKm += km
                        totalLitres += litres
                        if (allPaid && amount > 0) {
                            costKm += km
                            costAmount += amount
                        }
                    }
                }
            }
            if (r.full) {
                anchor = r
                litres = 0.0
                amount = 0.0
                exact = true
                allPaid = true
            }
        }
        return Mileage(
            average = if (totalLitres > 0) totalKm / totalLitres else null,
            last = perTank.lastOrNull(),
            perTank = perTank,
            costPerKm = if (costKm > 0) costAmount / costKm else null,
        )
    }

    /**
     * Litres for a refill where only the amount was typed in, from the
     * price per litre of the latest earlier refill that had both.
     */
    fun litresFromAmount(refills: List<Refill>, amount: Double, before: Long): Double? {
        val ref = refills.filter { it.at < before && !it.litresEstimated && (it.litres ?: 0.0) > 0 && (it.amount ?: 0.0) > 0 }
            .maxByOrNull { it.at } ?: return null
        val perLitre = ref.amount!! / ref.litres!!
        return amount / perLitre
    }

    /**
     * Km a full bar [b] lasts: learned if seen, else from the tank size.
     * Bar 0 is the reserve: the gauge shows 0 bars while E blinks, and the
     * litres left then are the model's Reserve. It never runs out while the
     * app is watching, so it is never learned. Bars 1..6 share the rest.
     */
    fun kmForBar(s: FuelState, b: Int, spec: FuelSpec, kmpl: Double, maxBars: Int = MAX_BARS): Double {
        val learned = if (b in 1..maxBars) s.bars[b].average else null
        if (learned != null) return learned
        val litres = if (b <= 0) spec.reserveLitres else (spec.tankLitres - spec.reserveLitres) / maxBars
        return litres * kmpl
    }

    /** Ignore an upward flicker until onReading confirms a refill. */
    fun planningBars(state: FuelState, live: Int?): Int? {
        val stable = state.gaugeBars ?: return live
        return minOf(stable, live ?: stable)
    }

    /** Planning distance to reserve. Never promise the unmeasured fuel below E. */
    data class Budget(val remaining: Double, val lowerBars: List<Double>, val estimated: Boolean) {
        val km = remaining + lowerBars.sum()
    }

    fun budget(s: FuelState, odoKm: Int, spec: FuelSpec, mileage: Mileage, maxBars: Int = MAX_BARS): Budget? {
        val bars = s.gaugeBars?.coerceIn(0, maxBars) ?: return null
        if (bars == 0) return Budget(0.0, emptyList(), true)
        val kmpl = mileage.average ?: spec.defaultKmpl
        val same = s.segBar == bars && odoKm >= s.segStartKm
        val clean = same && s.segClean
        // With no observed drop, budget half a bar, or a quarter on the last bar.
        val fraction = when {
            clean -> 1.0
            bars == 1 -> 0.25
            else -> 0.5
        }
        val ridden = if (same) odoKm - s.segStartKm else 0
        // A long historical sample must not override poorer current mileage.
        val nominal = (spec.tankLitres - spec.reserveLitres).coerceAtLeast(0.0) * kmpl / maxBars
        fun full(b: Int) = kmForBar(s, b, spec, kmpl, maxBars).coerceIn(0.0, nominal)
        val remaining = (full(bars) * fraction - ridden).coerceAtLeast(0.0)
        val lower = (bars - 1 downTo 1).map { full(it) }
        return Budget(remaining, lower, !clean || mileage.average == null || (1..bars).any { s.bars[it].samples == 0 })
    }

    fun range(s: FuelState, odoKm: Int, spec: FuelSpec, mileage: Mileage, maxBars: Int = MAX_BARS): Range? =
        budget(s, odoKm, spec, mileage, maxBars)?.let { Range(it.km.toInt(), it.estimated) }
}
