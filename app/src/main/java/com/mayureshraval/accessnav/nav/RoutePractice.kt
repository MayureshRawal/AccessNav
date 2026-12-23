package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.nav.RouteNavigator.LatLngPoint
import com.mayureshraval.accessnav.nav.RouteNavigator.RouteStep
import kotlin.math.abs

/** A route ruler and an isolated navigation cursor. It never creates an Android location fix. */
internal class RoutePractice(val points: List<LatLngPoint>, val steps: List<RouteStep>) {
    data class Position(val metres: Double, val point: LatLngPoint, val segment: Int, val bearing: Float)

    init { require(points.size >= 2) }

    private val cumulative = DoubleArray(points.size).also { distances ->
        for (i in 1 until points.size) distances[i] = distances[i - 1] + distance(points[i - 1], points[i])
    }

    val length: Double get() = cumulative.lastOrNull() ?: 0.0
    private val stepEnds = measureStepEnds()

    fun at(metres: Double): Position {
        val target = metres.coerceIn(0.0, length)
        val i = segmentAt(target)
        val a = points[i]
        val b = points[i + 1]
        val size = cumulative[i + 1] - cumulative[i]
        val t = if (size > 0.0) (target - cumulative[i]) / size else 0.0
        return Position(target, LatLngPoint(
            a.latitude + (b.latitude - a.latitude) * t,
            a.longitude + (b.longitude - a.longitude) * t,
        ), i, RouteNavigator.bearingDegrees(a, b))
    }

    fun nearest(point: LatLngPoint): Position? {
        val snap = RouteNavigator.snapToRoute(point, points, maxSnapMeters = Double.POSITIVE_INFINITY) ?: return null
        return at(cumulative[snap.segmentIndex] + distance(points[snap.segmentIndex], snap.point))
    }

    fun guidance(position: Position, destination: LatLngPoint, label: String, leftHandTraffic: Boolean): RouteNavigator.GuidanceState {
        val index = stepEnds.indexOfFirst { position.metres < it }.takeIf { it >= 0 }
            ?: steps.lastIndex.coerceAtLeast(0)
        return RouteNavigator.evaluate(steps, index, position.point, destination, label,
            leftHandTraffic, position.bearing, speedKmh = 30)
    }

    private fun segmentAt(metres: Double): Int {
        var low = 0
        var high = points.lastIndex
        while (low + 1 < high) {
            val mid = (low + high) / 2
            if (cumulative[mid] <= metres) low = mid else high = mid
        }
        return low
    }

    private fun measureStepEnds(): List<Double> {
        val lengths = steps.map { it.distanceMeters.coerceAtLeast(0).toDouble() }
        val total = lengths.sum()
        if (total <= 0.0 || length <= 0.0) return emptyList()
        var estimate = 0.0
        var previous = 0.0
        return steps.mapIndexed { i, step ->
            estimate += lengths[i] * length / total
            val lower = segmentAt((estimate - 145).coerceAtLeast(previous))
            val upper = segmentAt((estimate + 145).coerceAtMost(length)).coerceAtLeast(lower)
            val snap = RouteNavigator.snapToRoute(step.end, points.subList(lower, upper + 2), maxSnapMeters = 40.0)
            val measured = snap?.let {
                val segment = lower + it.segmentIndex
                cumulative[segment] + distance(points[segment], it.point)
            }?.takeIf { abs(it - estimate) <= 150.0 }
            previous = (measured ?: estimate).coerceIn(previous, length)
            previous
        }
    }

    private fun distance(a: LatLngPoint, b: LatLngPoint) = RouteNavigator.haversineMeters(a, b)
}
