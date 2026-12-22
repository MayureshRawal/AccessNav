package com.mayureshraval.accessnav.trips

import com.mayureshraval.accessnav.roadsense.Jerk
import com.mayureshraval.accessnav.roadsense.RoadCondition
import kotlin.math.abs

internal object RideHistoryAnalysis {
    data class Observation(val event: Jerk, val inferred: Boolean = false) {
        val label get() = when {
            !inferred -> event.condition.label
            event.condition == RoadCondition.SPEED_BUMP -> "Possible speed breaker · inferred"
            else -> "Possible braking · inferred"
        }
    }

    fun forRide(paths: List<List<RoutePoint>>, events: List<Jerk>): List<Observation> {
        val unused = events.toMutableList()
        val plotted = paths.flatMap { path ->
            val range = path.first().at..path.last().at
            val local = unused.filter { it.at in range }
            unused.removeAll(local.toSet())
            observations(path, local)
        }
        return (plotted + observations(emptyList(), unused)).sortedBy { it.event.at }
    }

    fun observations(path: List<RoutePoint>, events: List<Jerk>): List<Observation> {
        val points = path.sortedBy { it.at }
        val recorded = events.filter { it.lat in -90.0..90.0 && it.lng in -180.0..180.0 }
        val brakes = recorded.filter { it.condition == RoadCondition.BRAKING }.map { it.at }.sorted()
        val result = recorded.mapTo(ArrayList()) { event ->
            if (event.condition == RoadCondition.JERK && hasSpeedDip(points, event)) {
                Observation(event.copy(condition = RoadCondition.SPEED_BUMP), inferred = true)
            } else Observation(event)
        }
        var lastBrake: Long? = null
        for (i in 1 until points.lastIndex) {
            val before = points[i - 1]
            val after = points[i]
            val confirmation = points[i + 1]
            val dt = after.at - before.at
            val drop = before.speedKmh - after.speedKmh
            if (dt !in 800L..4_000L || confirmation.at - after.at !in 700L..4_000L ||
                after.speedKmh < 5 || drop < 12 || drop / 3.6 / (dt / 1_000.0) < 2.4 ||
                confirmation.speedKmh !in 1..(after.speedKmh + 4) ||
                Route.metres(before, after) / (dt / 1_000.0) !in 2.5..38.0 ||
                lastBrake?.let { after.at - it < 12_000 } == true
            ) continue
            val brakeIndex = brakes.binarySearch(after.at - 8_000).let { if (it < 0) -it - 1 else it }
            if (brakes.getOrNull(brakeIndex)?.let { it <= after.at + 8_000 } == true) continue
            result += Observation(Jerk(after.at, after.lat, after.lng, drop / 3.6 / (dt / 1_000.0),
                after.speedKmh.toDouble(), RoadCondition.BRAKING), inferred = true)
            lastBrake = after.at
        }
        return result.sortedBy { it.event.at }
    }

    private fun hasSpeedDip(points: List<RoutePoint>, event: Jerk): Boolean {
        if (event.peak !in 4.0..11.9 || event.speedKmh !in 7.0..25.0) return false
        val index = points.binarySearchBy(event.at - 10_000L) { it.at }.let { if (it < 0) -it - 1 else it }
        val nearby = points.subList(index, points.size).asSequence().takeWhile { it.at <= event.at + 12_000L }
            .filter { it.speedKmh > 0 && Route.distanceM(it.lat, it.lng, event.lat, event.lng) <= 100.0 }.toList()
        val atImpact = nearby.filter { abs(it.at - event.at) <= 2_500 }.minOfOrNull { it.speedKmh } ?: return false
        val before = nearby.filter { it.at < event.at - 2_500 }.maxOfOrNull { it.speedKmh } ?: return false
        val after = nearby.filter { it.at > event.at + 2_500 }.maxOfOrNull { it.speedKmh } ?: return false
        return atImpact in 6..23 && before - atImpact >= 9 && after - atImpact >= 9 &&
            abs(event.speedKmh - atImpact) <= 7
    }
}
