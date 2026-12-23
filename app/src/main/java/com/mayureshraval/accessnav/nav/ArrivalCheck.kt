package com.mayureshraval.accessnav.nav

/** Detects arrival candidates even when the road route loops past the destination or GPS goes quiet. */
internal class ArrivalCheck {
    data class Fix(
        val at: Long,
        val point: RouteNavigator.LatLngPoint,
        val distanceToDestination: Double,
        val accuracyM: Float,
        val speedKmh: Double?,
        val altitudeM: Double? = null,
        val verticalAccuracyM: Float? = null,
    )

    enum class Hint { NONE, HOLD_GUIDANCE, ASK }

    private var lastNear: Fix? = null
    private var stopAnchor: Fix? = null
    private var dashStoppedAt: Long? = null
    private var weakSince: Long? = null
    private var altitudeReference: Fix? = null
    private var lastDescentAt: Long? = null
    private var deferUntil = 0L

    fun reset() {
        lastNear = null
        stopAnchor = null
        dashStoppedAt = null
        weakSince = null
        altitudeReference = null
        lastDescentAt = null
        deferUntil = 0L
    }

    fun keepNavigating(now: Long) {
        deferUntil = now + 90_000L
    }

    fun observe(fix: Fix) {
        val previous = lastNear
        if (previous != null && fix.at <= previous.at) return
        if (fix.accuracyM !in 0f..45f || !fix.distanceToDestination.isFinite() ||
            (previous != null && fix.accuracyM > 25f &&
                RouteNavigator.haversineMeters(previous.point, fix.point) > 65.0)
        ) {
            if (previous != null && weakSince == null) weakSince = fix.at
            return
        }
        if (fix.distanceToDestination > 150.0) {
            if (fix.distanceToDestination > 180.0) reset()
            return
        }
        lastNear = fix
        weakSince = null

        val anchor = stopAnchor
        if (anchor == null || RouteNavigator.haversineMeters(anchor.point, fix.point) > 16.0) {
            stopAnchor = fix
        }

        val altitude = fix.altitudeM ?: return
        val error = fix.verticalAccuracyM?.takeIf { it in 0f..8f } ?: return
        if (fix.accuracyM > 30f) return
        val reference = altitudeReference
        val refAltitude = reference?.altitudeM
        if (reference == null || refAltitude == null || fix.at - reference.at > 35_000L || altitude >= refAltitude) {
            altitudeReference = fix
        } else if (refAltitude - altitude >= maxOf(6.0, error.toDouble() + (reference.verticalAccuracyM ?: 8f))) {
            lastDescentAt = fix.at
        }
    }

    fun hasFreshDestinationFix(now: Long): Boolean = lastNear?.let {
        now - it.at in 0L..8_000L && it.distanceToDestination <= 35.0 && it.accuracyM <= 30f
    } == true

    fun evaluate(now: Long, dashSpeedKmh: Int?): Hint {
        val near = lastNear ?: return Hint.NONE
        val age = now - near.at
        if (age !in 0L..60_000L || now < deferUntil) return Hint.NONE
        if (dashSpeedKmh != null && dashSpeedKmh > 5) {
            dashStoppedAt = null
            stopAnchor = null
            return Hint.NONE
        }
        if (dashSpeedKmh != null && dashSpeedKmh <= 3) {
            if (dashStoppedAt == null) dashStoppedAt = now
        } else dashStoppedAt = null

        val weakAge = now - (weakSince ?: (near.at + 8_000L))
        val recentlyDescending = lastDescentAt?.let { now - it in 0L..25_000L } == true
        val dashStationary = dashStoppedAt?.let { now - it >= 15_000L } == true
        // A frozen speed is common indoors. Give contradictory GPS speed more time to settle.
        val stopWait = if ((near.speedKmh ?: 0.0) > 5.0) 28_000L else 20_000L
        val positionStationary = stopAnchor?.let { near.at - it.at >= stopWait } == true && age <= 8_000L
        val weakWait = if (recentlyDescending) 6_000L else 12_000L

        return when {
            dashStationary || positionStationary -> Hint.ASK
            weakAge >= weakWait -> Hint.ASK
            weakAge >= 0L -> Hint.HOLD_GUIDANCE
            else -> Hint.NONE
        }
    }
}
