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
        val baseKmpl = mileage.average ?: ACCESS_KMPL_MID
        val effMult = trafficEfficiencyMultiplier(distanceMeters, durationSeconds, trafficIntervals, points.size)
        val effectiveKmpl = if (mileage.average != null) {
            (baseKmpl * effMult).coerceAtLeast(15.0)
        } else {
            (ACCESS_KMPL_MID * effMult).coerceIn(ACCESS_KMPL_LOW, ACCESS_KMPL_HIGH)
        }
        val barScaleKmpl = if (mileage.average != null) {
            effectiveKmpl
        } else {
            (spec.defaultKmpl * effMult).coerceIn(ACCESS_KMPL_LOW, ACCESS_KMPL_HIGH)
        }
        val totalKm = distanceMeters / 1000.0
        val expectedLitres = if (totalKm > 0.0) totalKm / effectiveKmpl else 0.0

        val liveBars = currentBarsOverride ?: fuelState.gaugeBars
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
        val isEst = liveBars == 0 || mileage.average == null || (1..liveBars).any { effState.bars[it].samples == 0 }

        // Compute remaining km thresholds where gauge transitions from liveBars down to 4, 3, 2, 1, 0.
        fun kmPerScaledBar(b: Int): Double = FuelBook.kmForBar(effState, b, spec, barScaleKmpl, maxBars)

        val curBarFullKm = kmPerScaledBar(liveBars)
        val curUsedKm = if (effState.segClean && effState.segBar == liveBars) {
            (odoKm - effState.segStartKm).coerceAtLeast(0).toDouble().coerceAtMost(curBarFullKm * 0.9)
        } else {
            curBarFullKm * 0.5
        }
        val remInCurrentBarKm = (curBarFullKm - curUsedKm).coerceAtLeast(curBarFullKm * 0.1)

        // Cumulative route km required to drop to each targetBar (nextBar = liveBars - 1 down to 0)
        val dropMilestones = ArrayList<Pair<Int, Double>>()
        var accumKm = remInCurrentBarKm
        for (targetBar in (liveBars - 1) downTo 0) {
            dropMilestones += targetBar to accumKm
            accumKm += kmPerScaledBar(targetBar)
        }
        val totalRangeKm = accumKm

        // Map route geometry with local traffic slowdown weighting per polyline segment
        val checkpoints = ArrayList<FuelBarCheckpoint>()
        if (points.size >= 2 && dropMilestones.isNotEmpty()) {
            val spans = RouteTrafficLogic.buildColoredSpans(points.size, trafficIntervals)
            val segWeight = DoubleArray(points.size - 1) { 1.0 }
            for (sp in spans) {
                val w = when (sp.speed) {
                    TrafficSpeed.TRAFFIC_JAM -> 1.18
                    TrafficSpeed.SLOW -> 1.08
                    TrafficSpeed.NORMAL -> 1.0
                }
                for (seg in sp.startIdx until sp.endIdx.coerceAtMost(segWeight.size)) {
                    segWeight[seg] = w
                }
            }

            var geomKm = 0.0
            var fuelEquivKm = 0.0
            var mIdx = 0
            for (i in 0 until points.lastIndex) {
                val segDistKm = RouteNavigator.haversineMeters(points[i], points[i + 1]) / 1000.0
                val segFuelKm = segDistKm * segWeight[i]
                while (mIdx < dropMilestones.size) {
                    val (targetBar, reqFuelKm) = dropMilestones[mIdx]
                    if (reqFuelKm <= fuelEquivKm + segFuelKm) {
                        val frac = if (segFuelKm > 1e-6) ((reqFuelKm - fuelEquivKm) / segFuelKm).coerceIn(0.0, 1.0) else 0.0
                        val pt = LatLngPoint(
                            points[i].latitude + (points[i + 1].latitude - points[i].latitude) * frac,
                            points[i].longitude + (points[i + 1].longitude - points[i].longitude) * frac,
                        )
                        val exactRouteKm = geomKm + segDistKm * frac
                        checkpoints += FuelBarCheckpoint(
                            barsRemaining = targetBar,
                            atKmFromOrigin = exactRouteKm,
                            point = pt,
                            colorHex = colorHexForBars(targetBar),
                        )
                        mIdx++
                    } else {
                        break
                    }
                }
                geomKm += segDistKm
                fuelEquivKm += segFuelKm
            }

            // Also drop visible pins every ~12 km so the route shows fuel state without zooming
            // into a single bar-transition point (long rides often only drop 1–2 bars).
            if (totalKm >= 8.0) {
                val step = when {
                    totalKm > 80 -> 18.0
                    totalKm > 40 -> 14.0
                    else -> 10.0
                }
                var nextMark = step
                var gKm = 0.0
                var fKm = 0.0
                for (i in 0 until points.lastIndex) {
                    val segDistKm = RouteNavigator.haversineMeters(points[i], points[i + 1]) / 1000.0
                    val segFuelKm = segDistKm * segWeight[i]
                    while (nextMark <= gKm + segDistKm + 1e-6 && nextMark < totalKm - 2.0) {
                        val frac = if (segDistKm > 1e-6) ((nextMark - gKm) / segDistKm).coerceIn(0.0, 1.0) else 0.0
                        val fuelAt = fKm + segFuelKm * frac
                        // Remaining bars: how many drop milestones already passed.
                        var bars = liveBars
                        for ((targetBar, reqFuelKm) in dropMilestones) {
                            if (fuelAt >= reqFuelKm) bars = targetBar else break
                        }
                        val pt = LatLngPoint(
                            points[i].latitude + (points[i + 1].latitude - points[i].latitude) * frac,
                            points[i].longitude + (points[i + 1].longitude - points[i].longitude) * frac,
                        )
                        // Skip if a transition checkpoint is already very close.
                        val nearExisting = checkpoints.any { kotlin.math.abs(it.atKmFromOrigin - nextMark) < 3.0 }
                        if (!nearExisting) {
                            checkpoints += FuelBarCheckpoint(
                                barsRemaining = bars,
                                atKmFromOrigin = nextMark,
                                point = pt,
                                colorHex = colorHexForBars(bars),
                            )
                        }
                        nextMark += step
                    }
                    gKm += segDistKm
                    fKm += segFuelKm
                }
                checkpoints.sortBy { it.atKmFromOrigin }
            }
        }

        val endBars = checkpoints.lastOrNull()?.barsRemaining ?: liveBars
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
            startBarsEstimated = isEst,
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
