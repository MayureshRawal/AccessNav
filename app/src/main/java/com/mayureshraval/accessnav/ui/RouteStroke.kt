package com.mayureshraval.accessnav.ui

import kotlin.math.ceil
import kotlin.math.hypot

/** Estimate overlap in screen space, rather than using a GPS sample count. */
internal fun routeStrokeWidth(
    points: FloatArray,
    rideStarts: Set<Int>,
    width: Float,
    height: Float,
    density: Float,
): Float {
    val normal = 4f * density
    if (width <= 0f || height <= 0f) return normal
    val cell = 24f * density
    val cols = ceil(width / cell).toInt()
    val rows = ceil(height / cell).toInt()
    val seen = BooleanArray(cols * rows)
    var occupied = 0
    var visibleLength = 0f
    for (i in 1 until points.size / 2) {
        if (i in rideStarts) continue
        val x = points[2 * i - 2]
        val y = points[2 * i - 1]
        val endX = points[2 * i]
        val endY = points[2 * i + 1]
        if (maxOf(x, endX) < 0f || minOf(x, endX) >= width ||
            maxOf(y, endY) < 0f || minOf(y, endY) >= height) continue
        val dx = endX - x
        val dy = endY - y
        val length = hypot(dx, dy)
        if (length <= 0f) continue
        val count = ceil(length / (cell * 0.5f)).toInt()
        for (part in 0 until count) {
            val t = (part + 0.5f) / count
            val px = x + dx * t
            val py = y + dy * t
            if (px < 0f || px >= width || py < 0f || py >= height) continue
            val index = (py / cell).toInt() * cols + (px / cell).toInt()
            if (!seen[index]) {
                occupied++
                seen[index] = true
            }
            visibleLength += length / count
        }
    }
    if (occupied == 0) return normal
    val crowding = visibleLength / (occupied * cell)
    return (normal * 1.55f / crowding).coerceIn(1.6f * density, normal)
}
