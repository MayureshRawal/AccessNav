package com.mayureshraval.accessnav.nav

import kotlin.math.*

/** Coordinates are latitude, longitude. The same shape drives preview, estimate and download. */
internal data class MapRegion(
    val mode: Mode,
    val points: List<Pair<Double, Double>>,
    val km: Int = 2,
) {
    enum class Mode { RADIUS, CUSTOM, ROUTE }

    init {
        require(km in 1..50 && points.size >= (if (mode == Mode.RADIUS) 1 else 2))
        require(points.all { it.first in -85.0..85.0 && it.second in -180.0..180.0 })
    }

    private val lat = points.map { it.first }
    private val lon = points.map { it.second }
    private val pad = if (mode == Mode.CUSTOM) 0.0 else km / 111.0
    val south = lat.min() - pad
    val north = lat.max() + pad
    private val scale = cos(Math.toRadians(max(abs(south), abs(north))))
    val west = lon.min() - pad / scale
    val east = lon.max() + pad / scale
    val areaKm2: Double get() = when (mode) {
        Mode.RADIUS -> PI * km * km
        Mode.CUSTOM -> (north - south) * (east - west) * 111 * 111 * scale
        Mode.ROUTE -> PI * km * km + 2 * km * points.zipWithNext().sumOf { (a, b) ->
            hypot(a.first - b.first, (a.second - b.second) * scale) * 111
        }
    }

    // Intersect discs with z14 cells. Include every ancestor for smooth zooming.
    // Buffer samples by half a step to cover the space between sparse route points.
    fun tiles(): Set<String> {
        require(south >= -85 && north <= 85 && west >= -180 && east <= 180 && east - west < 180) {
            "Choose an area away from the date line and polar limits"
        }
        val tiles = linkedSetOf<String>()
        val n = 1 shl 14
        fun x(lng: Double) = (lng + 180) * n / 360
        fun y(lat: Double) = (1 - asinh(tan(Math.toRadians(lat))) / PI) * n / 2
        fun add(i: Int, j: Int) {
            if (i !in 0 until n || j !in 0 until n) return
            for (z in 14 downTo 0) {
                if (!tiles.add("$z/${i shr (14 - z)}/${j shr (14 - z)}")) break
                require(tiles.size <= 3000) { "OpenFreeMap allows 3,000 tiles per download. Reduce the area or buffer." }
            }
        }
        fun disc(a: Double, b: Double, radius: Double) {
            val cx = x(b)
            val cy = y(a)
            val r = radius * n / (360 * 111 * scale)
            for (i in floor(cx - r).toInt()..floor(cx + r).toInt()) {
                for (j in floor(cy - r).toInt()..floor(cy + r).toInt()) {
                    val dx = max(0.0, abs(i + .5 - cx) - .5)
                    val dy = max(0.0, abs(j + .5 - cy) - .5)
                    if (dx * dx + dy * dy <= r * r) add(i, j)
                }
            }
        }
        when (mode) {
            Mode.RADIUS -> disc(lat.first(), lon.first(), km.toDouble())
            Mode.CUSTOM -> {
                for (i in x(west).toInt()..x(east).toInt())
                    for (j in y(north).toInt()..y(south).toInt()) add(i, j)
            }
            Mode.ROUTE -> {
                for (i in 1 until points.size) {
                    val dy = lat[i] - lat[i - 1]
                    val dx = lon[i] - lon[i - 1]
                    val distance = hypot(dy, dx) * 111
                    val steps = ceil(distance).toInt().coerceAtLeast(1)
                    for (s in 0..steps) {
                        disc(lat[i - 1] + dy * s / steps, lon[i - 1] + dx * s / steps,
                            km + distance / (2 * steps))
                    }
                }
            }
        }
        return tiles
    }
}

internal fun MapRegion.contains(lat: Double, lng: Double): Boolean {
    if (lat !in south..north || lng !in west..east) return false
    if (mode==MapRegion.Mode.CUSTOM) return true
    val k=cos(Math.toRadians(lat))
    val radius=km/111.0
    var x=(points.first().second-lng)*k
    var y=points.first().first-lat
    if (hypot(x,y)<=radius) return true
    for(i in 1 until points.size) {
        val nx=(points[i].second-lng)*k
        val ny=points[i].first-lat
        val a=nx-x
        val b=ny-y
        val t=(-(x*a+y*b)/(a*a+b*b).coerceAtLeast(1e-18)).coerceIn(0.0,1.0)
        if (hypot(x+a*t,y+b*t)<=radius) return true
        x=nx
        y=ny
    }
    return false
}
