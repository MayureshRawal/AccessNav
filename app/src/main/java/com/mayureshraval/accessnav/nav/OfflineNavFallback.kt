package com.mayureshraval.accessnav.nav

/** Connectivity & GPS reliability state during navigation. */
enum class SignalQuality { ONLINE, WEAK, OFFLINE }

/** Human-readable freshness of the last live traffic update. */
data class TrafficFreshness(
    val lastUpdatedAtMs: Long?,
    val ageSeconds: Long?,
    val stale: Boolean,
    val label: String,
)

/** Last high-confidence GPS fix retained for tunnels, flyovers, and weak signal. */
data class ReliablePosition(
    val lat: Double,
    val lng: Double,
    val accuracyM: Float,
    val bearingDeg: Float? = null,
    val speedMps: Float? = null,
    val atMs: Long,
)

/** One turn instruction preserved for offline continuation. */
data class CachedTurnStep(
    val instruction: String,
    val maneuver: String,
    val lat: Double,
    val lng: Double,
    val distanceMeters: Int,
)

/** Complete active route snapshot kept on disk for weak-signal fallback. */
data class CachedRouteSnapshot(
    val destinationName: String,
    val destLat: Double,
    val destLng: Double,
    val points: List<Pair<Double, Double>>,
    val steps: List<CachedTurnStep>,
    val savedAtMs: Long,
    val trafficUpdatedAtMs: Long?,
)

/** Pure Kotlin logic for offline navigation fallback and live-traffic freshness. */
object OfflineNavFallback {
    const val DEFAULT_STALE_TRAFFIC_MS = 180_000L
    const val DEFAULT_WEAK_GPS_AGE_MS = 12_000L
    const val DEFAULT_MAX_RELIABLE_ACCURACY_M = 35f

    fun shouldAcceptReliablePosition(
        accuracyM: Float,
        maxAccuracyM: Float = DEFAULT_MAX_RELIABLE_ACCURACY_M,
    ): Boolean = accuracyM.isFinite() && accuracyM > 0f && accuracyM <= maxAccuracyM

    fun evaluateSignal(
        networkAvailable: Boolean,
        gpsAgeMs: Long,
        accuracyM: Float?,
        weakGpsAgeMs: Long = DEFAULT_WEAK_GPS_AGE_MS,
    ): SignalQuality = when {
        !networkAvailable -> SignalQuality.OFFLINE
        gpsAgeMs > weakGpsAgeMs || (accuracyM != null && accuracyM > DEFAULT_MAX_RELIABLE_ACCURACY_M) ->
            SignalQuality.WEAK
        else -> SignalQuality.ONLINE
    }

    fun computeTrafficFreshness(
        lastUpdatedAtMs: Long?,
        nowMs: Long,
        staleAfterMs: Long = DEFAULT_STALE_TRAFFIC_MS,
    ): TrafficFreshness {
        if (lastUpdatedAtMs == null || lastUpdatedAtMs <= 0L) {
            return TrafficFreshness(null, null, stale = true, label = "Traffic: not yet updated")
        }
        val ageMs = (nowMs - lastUpdatedAtMs).coerceAtLeast(0L)
        val ageSec = ageMs / 1000L
        val stale = ageMs >= staleAfterMs
        val formatted = when {
            ageSec < 45L -> "just now"
            ageSec < 3600L -> "${ageSec / 60L}m ago"
            else -> "${ageSec / 3600L}h ago"
        }
        val label = if (stale) "Traffic $formatted (stale)" else "Traffic $formatted"
        return TrafficFreshness(lastUpdatedAtMs, ageSec, stale, label)
    }

    fun buildStatusText(
        signal: SignalQuality,
        freshness: TrafficFreshness,
        lastFixAgeSec: Long? = null,
    ): String = when (signal) {
        SignalQuality.ONLINE -> freshness.label
        SignalQuality.WEAK -> {
            val fixPart = lastFixAgeSec?.takeIf { it >= 8L }?.let { " · GPS ${it}s ago" }.orEmpty()
            "Weak signal$fixPart · ${freshness.label}"
        }
        SignalQuality.OFFLINE -> {
            val fixPart = lastFixAgeSec?.takeIf { it >= 8L }?.let { " · last fix ${it}s ago" }.orEmpty()
            "Offline · cached route$fixPart · ${freshness.label}"
        }
    }
}
