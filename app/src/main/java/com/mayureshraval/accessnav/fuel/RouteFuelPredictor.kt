package com.mayureshraval.accessnav.fuel

import com.mayureshraval.accessnav.nav.RouteNavigator
import com.mayureshraval.accessnav.nav.RouteNavigator.LatLngPoint
import com.mayureshraval.accessnav.nav.RouteTrafficLogic
import com.mayureshraval.accessnav.nav.RouteTrafficLogic.TrafficInterval
import com.mayureshraval.accessnav.nav.RouteTrafficLogic.TrafficSpeed
import java.util.Locale

/**
 * Predicts petrol consumed during a route (factoring in real-time traffic
 * slowdown) and computes the exact coordinates along the route polyline where
 * the Suzuki Access 125 fuel gauge bars (5 -> 4 -> 3 -> 2 -> 1 -> 0) will drop.
 */
object RouteFuelPredictor {

    data class FuelBarCheckpoint(
        val barsRemaining: Int,
        val atKmFromOrigin: Double,
        val point: LatLngPoint,
        val colorHex: String,
    )

    data class RouteFuelPlan(
        val startBars: Int?,
        val startBarsEstimated: Boolean,
        val expectedLitresUsed: Double,
        val projectedEndBars: Int?,
        val effectiveKmpl: Double,
        val checkpoints: List<FuelBarCheckpoint>,
        val dropToTwoPoint: LatLngPoint?,
        val dropToTwoKm: Double?,
        val dropToOnePoint: LatLngPoint?,
        val rangeKm: Int? = null,
    )

    fun colorHexForBars(bars: Int): String = when {
        bars >= 5 -> "#16A34A" // 5: Green
        bars == 4 -> "#84CC16" // 4: Light Green
        bars == 3 -> "#FACC15" // 3: Yellow
        bars == 2 -> "#FB923C" // 2: Light Red / Orange-Red
        else -> "#EF4444"      // 1 / 0: Red
    }

    fun colorIntForBars(bars: Int): Int = when {
        bars >= 5 -> 0xFF16A34A.toInt()
        bars == 4 -> 0xFF84CC16.toInt()
        bars == 3 -> 0xFFFACC15.toInt()
        bars == 2 -> 0xFFFB923C.toInt()
        else -> 0xFFEF4444.toInt()
    }

    fun trafficEfficiencyMultiplier(
        distanceMeters: Int,
        durationSeconds: Int,
        trafficIntervals: List<TrafficInterval>,
        pointCount: Int,
    ): Double {
        if (distanceMeters <= 0) return 1.0
        var mult = 1.0
        if (trafficIntervals.isNotEmpty() && pointCount >= 2) {
            val spans = RouteTrafficLogic.buildColoredSpans(pointCount, trafficIntervals)
            val totalPts = (pointCount - 1).coerceAtLeast(1)
            var jamFrac = 0.0
            var slowFrac = 0.0
            for (sp in spans) {
                val frac = (sp.endIdx - sp.startIdx).toDouble() / totalPts.toDouble()
                when (sp.speed) {
                    TrafficSpeed.TRAFFIC_JAM -> jamFrac += frac
                    TrafficSpeed.SLOW -> slowFrac += frac
                    TrafficSpeed.NORMAL -> Unit
                }
            }
            mult = 1.0 - (jamFrac * 0.16) - (slowFrac * 0.08)
        } else if (durationSeconds > 0) {
            val avgKmh = (distanceMeters / 1000.0) / (durationSeconds / 3600.0)
            mult = when {
                avgKmh < 18.0 -> 0.86
                avgKmh < 26.0 -> 0.93
                else -> 1.0
            }
        }
        return mult.coerceIn(0.75, 1.05)
    }

    fun predict(
        points: List<LatLngPoint>,
        distanceMeters: Int,
        durationSeconds: Int,
        trafficIntervals: List<TrafficInterval>,
        fuelState: FuelState,
        spec: FuelSpec,
        mileage: Mileage,
        odoKm: Int,
        maxBars: Int = FuelBook.MAX_BARS,
        currentBarsOverride: Int? = null,
    ): RouteFuelPlan {
        val baseKmpl = mileage.average ?: spec.defaultKmpl
        val effMult = trafficEfficiencyMultiplier(distanceMeters, durationSeconds, trafficIntervals, points.size)
        val effectiveKmpl = baseKmpl * effMult
        val totalKm = distanceMeters / 1000.0
        val expectedLitres = if (totalKm > 0.0) totalKm / effectiveKmpl else 0.0

        val liveBars = FuelBook.planningBars(fuelState, currentBarsOverride)?.coerceIn(0, maxBars)
        if (liveBars == null) {
            return RouteFuelPlan(
                startBars = null,
                startBarsEstimated = true,
                expectedLitresUsed = expectedLitres,
                projectedEndBars = null,
                effectiveKmpl = effectiveKmpl,
                checkpoints = emptyList(),
                dropToTwoPoint = null,
                dropToTwoKm = null,
                dropToOnePoint = null,
            )
        }

        val effState = if (fuelState.gaugeBars != liveBars) fuelState.copy(gaugeBars = liveBars) else fuelState
        val budget = requireNotNull(FuelBook.budget(effState, odoKm, spec, mileage, maxBars))
        val totalRangeKm = budget.km * effMult
        val checkpoints = ArrayList<FuelBarCheckpoint>()
        // Scale geometry to the provider's road distance. Traffic is already
        // included in the budget and must not shorten the route a second time.
        val lengths = points.zipWithNext { a, b -> RouteNavigator.haversineMeters(a, b) }
        val length = lengths.sum()
        var segment = 0
        var offset = 0.0
        var endBars = liveBars
        var dropKm = budget.remaining * effMult
        for (target in liveBars - 1 downTo 0) {
            if (dropKm > totalKm || totalKm <= 0) break
            endBars = target
            if (length > 0) {
                val at = length * dropKm / totalKm
                while (segment < lengths.lastIndex && offset + lengths[segment] < at) {
                    offset += lengths[segment++]
                }
                val f = ((at - offset) / lengths[segment].coerceAtLeast(1e-9)).coerceIn(0.0, 1.0)
                val a = points[segment]
                val b = points[segment + 1]
                val point = LatLngPoint(a.latitude + f * (b.latitude - a.latitude),
                    a.longitude + f * (b.longitude - a.longitude))
                checkpoints += FuelBarCheckpoint(target, dropKm, point, colorHexForBars(target))
            }
            if (target > 0) dropKm += budget.lowerBars[liveBars - target - 1] * effMult
        }
        val drop2 = checkpoints.firstOrNull { it.barsRemaining == 2 }
        val drop2Pt = when {
            liveBars <= 2 -> points.firstOrNull()
            drop2 != null -> drop2.point
            else -> null
        }
        val drop2Km = when {
            liveBars <= 2 -> 0.0
            drop2 != null -> drop2.atKmFromOrigin
            else -> null
        }
        val drop1 = checkpoints.firstOrNull { it.barsRemaining == 1 }
        val projectedEnd = if (totalKm >= totalRangeKm) 0 else endBars

        return RouteFuelPlan(
            startBars = liveBars,
            startBarsEstimated = budget.estimated,
            rangeKm = totalRangeKm.toInt(),
            expectedLitresUsed = expectedLitres,
            projectedEndBars = projectedEnd,
            effectiveKmpl = effectiveKmpl,
            checkpoints = checkpoints,
            dropToTwoPoint = drop2Pt,
            dropToTwoKm = drop2Km,
            dropToOnePoint = drop1?.point,
        )
    }

    const val E20_PETROL_RATE_INR = 111.90
    const val ACCESS_KMPL_LOW = 47.0
    const val ACCESS_KMPL_MID = 51.0
    const val ACCESS_KMPL_HIGH = 55.0

    data class E20CostEstimate(
        val distanceKm: Double,
        val expectedKmpl: Double,
        val expectedLitres: Double,
        val minCostInr: Double,
        val maxCostInr: Double,
        val expectedCostInr: Double,
        val ratePerLitreInr: Double,
    )

    /**
     * Estimates Access 125 ride fuel cost using daily E20 petrol rate (default Rs 111.90/L)
     * across the 47–55 km/L real-world mileage range scaled by traffic slowdown.
     */
    fun estimateE20Cost(
        distanceMeters: Int,
        durationSeconds: Int = 0,
        trafficIntervals: List<TrafficInterval> = emptyList(),
        pointCount: Int = 0,
        rateInrPerLitre: Double = E20_PETROL_RATE_INR,
    ): E20CostEstimate {
        if (distanceMeters <= 0) {
            return E20CostEstimate(0.0, ACCESS_KMPL_MID, 0.0, 0.0, 0.0, 0.0, rateInrPerLitre)
        }
        val km = distanceMeters / 1000.0
        val mult = trafficEfficiencyMultiplier(distanceMeters, durationSeconds, trafficIntervals, pointCount)
        val expectedKmpl = (ACCESS_KMPL_MID * mult).coerceIn(ACCESS_KMPL_LOW, ACCESS_KMPL_HIGH)
        val expectedLitres = km / expectedKmpl
        val minCost = (km / ACCESS_KMPL_HIGH) * rateInrPerLitre
        val maxCost = (km / ACCESS_KMPL_LOW) * rateInrPerLitre
        val expectedCost = expectedLitres * rateInrPerLitre
        return E20CostEstimate(km, expectedKmpl, expectedLitres, minCost, maxCost, expectedCost, rateInrPerLitre)
    }

    fun formatCostRupees(inr: Double): String = when {
        inr >= 100.0 -> "₹" + String.format(Locale.US, "%.0f", inr)
        inr >= 1.0 -> "₹" + String.format(Locale.US, "%.1f", inr)
        inr > 0.0 -> "₹" + String.format(Locale.US, "%.2f", inr)
        else -> "₹0"
    }
}
