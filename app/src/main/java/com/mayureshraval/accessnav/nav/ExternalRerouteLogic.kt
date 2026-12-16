package com.mayureshraval.accessnav.nav

import kotlin.math.abs

/**
 * Guards external Google Maps reroute-preview refreshes against notification noise and
 * selects a Google Routes alternative only when its remaining distance is plausible.
 */
object ExternalRerouteLogic {

    data class RouteMetric(
        val distanceMeters: Int,
        val durationSeconds: Int,
    )

    /**
     * Remaining distance should normally fall as the rider moves. Treat a clear increase as a
     * likely Maps reroute, but ignore small rounding/progress-bar fluctuations.
     */
    fun isSignificantIncrease(
        previousMeters: Int?,
        currentMeters: Int?,
        minimumIncreaseMeters: Int = 500,
        relativeIncrease: Double = 0.15,
    ): Boolean {
        if (previousMeters == null || currentMeters == null || previousMeters <= 0 || currentMeters <= 0) {
            return false
        }
        val increase = currentMeters - previousMeters
        val threshold = maxOf(minimumIncreaseMeters, (previousMeters * relativeIncrease).toInt())
        return increase >= threshold
    }

    /**
     * Returns the index of the fastest candidate whose distance is reasonably close to the
     * remaining distance reported by Google Maps. A null Maps distance allows the fastest route.
     */
    fun fastestCompatibleRouteIndex(
        routes: List<RouteMetric>,
        googleRemainingMeters: Int?,
        minimumToleranceMeters: Int = 600,
        relativeTolerance: Double = 0.30,
    ): Int? {
        if (routes.isEmpty()) return null
        val candidates = routes.indices.filter { index ->
            val googleDistance = googleRemainingMeters
            googleDistance == null || googleDistance <= 0 ||
                abs(routes[index].distanceMeters - googleDistance) <=
                maxOf(minimumToleranceMeters.toDouble(), googleDistance * relativeTolerance)
        }
        return candidates.minByOrNull { routes[it].durationSeconds }
    }
}
