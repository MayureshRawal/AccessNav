package com.mayureshraval.accessnav.ui

import com.mayureshraval.accessnav.roadsense.RoadCondition
import com.mayureshraval.accessnav.trips.RideHistoryAnalysis
import com.mayureshraval.accessnav.trips.Route
import com.mayureshraval.accessnav.trips.RoutePoint

internal fun rideObservationPriority(observation: RideHistoryAnalysis.Observation): Int = when (observation.event.condition) {
    RoadCondition.POTHOLE, RoadCondition.SPEED_BUMP -> 5
    RoadCondition.BRAKING -> 4
    RoadCondition.JERK -> if (observation.event.peak >= 7) 3 else 2
    RoadCondition.ROUGH -> 2
    RoadCondition.SMOOTH -> 1
}

/** The selected observation for the segment ending at each recorded point. */
internal fun roadSenseSegments(
    points: List<RoutePoint>,
    starts: Set<Int>,
    observations: List<RideHistoryAnalysis.Observation>,
): List<RideHistoryAnalysis.Observation?> {
    val sorted = observations.sortedBy { it.event.at }
    return points.indices.map { i ->
        if (i == 0 || i in starts) return@map null
        val a = points[i - 1]
        val b = points[i]
        // Colour only the recorded stretch near the event. Leave gaps in coverage neutral.
        if (b.at - a.at !in 0L..15_000L) return@map null
        val from = a.at - 1_500L
        val to = b.at + 1_500L
        var j = sorted.binarySearchBy(from) { it.event.at }.let { if (it < 0) -it - 1 else it }
        while (j > 0 && sorted[j - 1].event.at == from) j--
        var best: RideHistoryAnalysis.Observation? = null
        var priority = 0
        while (j < sorted.size && sorted[j].event.at <= to) {
            val candidate = sorted[j++]
            val rank = rideObservationPriority(candidate)
            if (rank < priority) continue
            val elapsed = (b.at - a.at).coerceAtLeast(1L)
            val fraction = ((candidate.event.at - a.at).toDouble() / elapsed).coerceIn(0.0, 1.0)
            val lat = a.lat + (b.lat - a.lat) * fraction
            val lng = a.lng + (b.lng - a.lng) * fraction
            if (Route.distanceM(lat, lng, candidate.event.lat, candidate.event.lng) > 55.0) continue
            if (rank > priority || best == null || candidate.event.peak > best.event.peak) {
                best = candidate
                priority = rank
            }
        }
        best
    }
}
