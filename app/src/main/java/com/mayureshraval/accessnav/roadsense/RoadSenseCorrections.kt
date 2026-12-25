package com.mayureshraval.accessnav.roadsense

import com.mayureshraval.accessnav.trips.Route
import com.mayureshraval.accessnav.trips.Trip
import java.util.Locale

/** Rider-supplied correction for a detected RoadSense event. */
enum class RoadCorrectionLabel(
    val code: String,
    val label: String,
    val condition: RoadCondition?,
) {
    SPEED_BREAKER("SPEED_BREAKER", "Speed breaker", RoadCondition.SPEED_BUMP),
    POTHOLE("POTHOLE", "Pothole", RoadCondition.POTHOLE),
    HARD_BRAKE("HARD_BRAKE", "Hard brake", RoadCondition.BRAKING),
    FALSE_ALERT("FALSE_ALERT", "False alert", null);

    companion object {
        fun fromCode(code: String?): RoadCorrectionLabel? =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) }
    }
}

/** A single rider correction saved on the phone. */
data class RoadCorrection(
    val eventKey: String,
    val lat: Double,
    val lng: Double,
    val originalCondition: RoadCondition,
    val label: RoadCorrectionLabel,
    val updatedAtMs: Long,
)

/** A road location where multiple distinct rides recorded the same condition. */
data class RecurringRoadSpot(
    val lat: Double,
    val lng: Double,
    val condition: RoadCondition,
    val rideCount: Int,
    val eventCount: Int,
    val tripIds: List<Long>,
)

/** Pure Kotlin logic for RoadSense relabelling and multi-ride hotspot clustering. */
object RoadSenseCorrections {

    const val DEFAULT_CLUSTER_RADIUS_M = 35.0
    const val DEFAULT_MIN_RIDES = 2

    /** Stable deterministic key identifying one event inside a specific trip. */
    fun eventKey(tripId: Long, event: Jerk): String =
        String.format(Locale.US, "%d:%d:%.5f:%.5f", tripId, event.at, event.lat, event.lng)

    /**
     * Returns a ride's events with rider corrections applied. Events marked
     * [RoadCorrectionLabel.FALSE_ALERT] are excluded.
     */
    fun applyCorrections(
        tripId: Long,
        events: List<Jerk>,
        corrections: Map<String, RoadCorrectionLabel>,
    ): List<Jerk> = events.mapNotNull { event ->
        val label = corrections[eventKey(tripId, event)] ?: return@mapNotNull event
        val replacement = label.condition ?: return@mapNotNull null
        event.copy(condition = replacement)
    }

    /**
     * Effective label shown to the rider for a single event (taking any
     * correction into account).
     */
    fun effectiveCondition(
        tripId: Long,
        event: Jerk,
        corrections: Map<String, RoadCorrectionLabel>,
    ): RoadCondition? {
        val label = corrections[eventKey(tripId, event)] ?: return event.condition
        return label.condition
    }

    /**
     * Clusters corrected, non-false events across rides and flags spots where
     * at least [minRides] distinct rides recorded the same condition within
     * [radiusMeters] metres.
     */
    fun findRecurringSpots(
        trips: List<Trip>,
        corrections: Map<String, RoadCorrectionLabel>,
        radiusMeters: Double = DEFAULT_CLUSTER_RADIUS_M,
        minRides: Int = DEFAULT_MIN_RIDES,
    ): List<RecurringRoadSpot> {
        data class Tagged(val tripId: Long, val event: Jerk)
        data class Cluster(
            val condition: RoadCondition,
            var sumLat: Double,
            var sumLng: Double,
            var count: Int,
            val tripIds: LinkedHashSet<Long>,
        ) {
            val lat get() = sumLat / count
            val lng get() = sumLng / count
        }

        val relevant = ArrayList<Tagged>()
        for (trip in trips) {
            val adjusted = applyCorrections(trip.id, trip.jerks, corrections)
            for (event in adjusted) {
                if (event.condition == RoadCondition.SMOOTH || event.condition == RoadCondition.ROUGH) continue
                if (event.lat !in -90.0..90.0 || event.lng !in -180.0..180.0) continue
                relevant += Tagged(trip.id, event)
            }
        }

        val clusters = ArrayList<Cluster>()
        for (tagged in relevant) {
            val match = clusters.firstOrNull { cluster ->
                cluster.condition == tagged.event.condition &&
                    Route.distanceM(cluster.lat, cluster.lng, tagged.event.lat, tagged.event.lng) <= radiusMeters
            }
            if (match != null) {
                match.sumLat += tagged.event.lat
                match.sumLng += tagged.event.lng
                match.count++
                match.tripIds += tagged.tripId
            } else {
                clusters += Cluster(
                    condition = tagged.event.condition,
                    sumLat = tagged.event.lat,
                    sumLng = tagged.event.lng,
                    count = 1,
                    tripIds = linkedSetOf(tagged.tripId),
                )
            }
        }

        return clusters
            .filter { it.tripIds.size >= minRides }
            .map {
                RecurringRoadSpot(
                    lat = it.lat,
                    lng = it.lng,
                    condition = it.condition,
                    rideCount = it.tripIds.size,
                    eventCount = it.count,
                    tripIds = it.tripIds.toList(),
                )
            }
            .sortedWith(compareByDescending<RecurringRoadSpot> { it.rideCount }.thenByDescending { it.eventCount })
    }

    /** Returns the recurring spot matching an event, if any. */
    fun matchingSpot(
        event: Jerk,
        spots: List<RecurringRoadSpot>,
        radiusMeters: Double = DEFAULT_CLUSTER_RADIUS_M,
    ): RecurringRoadSpot? = spots.firstOrNull { spot ->
        spot.condition == event.condition &&
            Route.distanceM(spot.lat, spot.lng, event.lat, event.lng) <= radiusMeters
    }
}
