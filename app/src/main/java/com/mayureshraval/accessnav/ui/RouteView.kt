package com.mayureshraval.accessnav.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.mayureshraval.accessnav.trips.RideHistoryAnalysis
import com.mayureshraval.accessnav.trips.Route
import com.mayureshraval.accessnav.trips.RoutePoint
import com.mayureshraval.accessnav.util.Prefs

/**
 * A ride's route on a plain dark background, Strava style: coloured by
 * speed, by engine temperature, or in the accent colour. [zoomable] lets
 * the full-screen view pinch, pan and double-tap to reset.
 */
class RouteView(ctx: Context, private val thumbnail: Boolean = false, private val zoomable: Boolean = false) : View(ctx) {

    private val d = resources.displayMetrics.density
    private var points: List<RoutePoint> = emptyList()
    private var xy: List<Pair<Double, Double>> = emptyList()
    private var mode = Prefs.ROUTE_SPEED
    private var warmC = 0
    private var hotC = 0
    private var stationary = false
    private var segmentStarts = emptySet<Int>()

    private val grid = Paint().apply { strokeWidth = 1f * d }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(140, 0, 0, 0)
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 11 * d }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private data class MapPin(val x: Float, val y: Float, val observations: MutableList<RideHistoryAnalysis.Observation>)
    private val observationPins = ArrayList<MapPin>()
    internal var onObservationTap: ((List<RideHistoryAnalysis.Observation>) -> Unit)? = null


    // Zoom and pan for the full-screen map.
    private val view = Matrix()
    private var scale = 1f
    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean {
            val next = (scale * g.scaleFactor).coerceIn(1f, 12f)
            val f = next / scale
            scale = next
            view.postScale(f, f, g.focusX, g.focusY)
            invalidate()
            return true
        }
    })
    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scale <= 1f) return false
            view.postTranslate(-dx, -dy)
            invalidate()
            return true
        }

        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val action = onObservationTap ?: return false
            val pin = observationPins.minByOrNull { (x, y) -> (e.x - x) * (e.x - x) + (e.y - y) * (e.y - y) }
                ?.takeIf { (e.x - it.x) * (e.x - it.x) + (e.y - it.y) * (e.y - it.y) <= (22 * d) * (22 * d) }
                ?: return false
            action(pin.observations.sortedWith(compareByDescending(::rideObservationPriority)))
            performClick()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            view.reset()
            scale = 1f
            invalidate()
            return true
        }
    })

    fun set(points: List<RoutePoint>, mode: Int, warmC: Int, hotC: Int, stationaryHint: Boolean = false) {
        this.points = points
        segmentStarts = emptySet()
        this.stationary = stationaryHint
        this.xy = Route.project(points)
        this.mode = mode
        this.warmC = warmC
        this.hotC = hotC
        contentDescription = if (points.size < 2 || stationaryHint) "No route recorded" else "Route of this ride"
        invalidate()
    }

    /** Draws each ride separately so a missing route or a stop never becomes a connecting line. */
    fun setPaths(paths: List<List<RoutePoint>>, mode: Int = Prefs.ROUTE_PLAIN, warmC: Int = 0, hotC: Int = 0) {
        val recorded = paths.filter { it.size >= 2 }
        set(recorded.flatten(), mode, warmC, hotC)
        var start = 0
        segmentStarts = recorded.map { segment ->
            start.also { start += segment.size }
        }.toSet()
        contentDescription = "Recorded GPS routes today"
        invalidate()
    }

    /** Where the trip stopped, drawn as amber dots. */
    var stops: List<Pair<Double, Double>> = emptyList()
        set(v) { field = v; invalidate() }

    internal var roadObservations: List<RideHistoryAnalysis.Observation> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    override fun performClick(): Boolean = super.performClick()

    fun hasEngine(): Boolean = points.any { it.engineC != null }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!zoomable) return super.onTouchEvent(event)
        parent?.requestDisallowInterceptTouchEvent(true)
        scaler.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    override fun onDraw(canvas: Canvas) {
        observationPins.clear()
        val wf = width.toFloat()
        val hf = height.toFloat()
        canvas.drawColor(if (Palette.isLight) Color.rgb(236, 237, 242) else Color.rgb(18, 19, 24))
        if (!thumbnail) drawGrid(canvas)
        if (xy.size < 2 || stationary || Route.isStationary(points)) {
            val cx = wf / 2f
            val cy = hf / 2f
            if (xy.isEmpty()) {
                if (thumbnail) {
                    label.color = Palette.MUTED
                    label.textSize = 10 * d
                    canvas.drawText("No route", cx, cy + 4 * d, label)
                }
                return
            }
            dot.color = Color.argb(60, 74, 222, 128)
            canvas.drawCircle(cx, cy, (if (thumbnail) 10 else 18) * d, dot)
            dot.color = Palette.OK
            canvas.drawCircle(cx, cy, (if (thumbnail) 4.5f else 7f) * d, dot)
            if (!thumbnail) {
                label.color = Palette.MUTED
                label.textSize = 12 * d
                canvas.drawText("Parked · Stationary", cx, cy + 28 * d, label)
            }
            return
        }
        val pad = (if (thumbnail) 8 else 26) * d
        val minX = xy.minOf { it.first }
        val maxX = xy.maxOf { it.first }
        val minY = xy.minOf { it.second }
        val maxY = xy.maxOf { it.second }
        val spanX = (maxX - minX).coerceAtLeast(1.0)
        val spanY = (maxY - minY).coerceAtLeast(1.0)
        val s = minOf((wf - 2 * pad) / spanX, (hf - 2 * pad) / spanY)
        val ox = (wf - spanX * s) / 2 - minX * s
        val oy = (hf - spanY * s) / 2 - minY * s
        val pts = FloatArray(xy.size * 2)
        xy.forEachIndexed { i, (x, y) ->
            pts[2 * i] = (x * s + ox).toFloat()
            pts[2 * i + 1] = (y * s + oy).toFloat()
        }
        if (zoomable) view.mapPoints(pts)

        val w = (if (thumbnail) 3f else 4f) * d
        path.reset()
        path.moveTo(pts[0], pts[1])
        for (i in 1 until xy.size) {
            if (i in segmentStarts) path.moveTo(pts[2 * i], pts[2 * i + 1])
            else path.lineTo(pts[2 * i], pts[2 * i + 1])
        }
        if (!thumbnail) {
            shadow.strokeWidth = w + 3 * d
            canvas.drawPath(path, shadow)
        }
        line.strokeWidth = w
        if (thumbnail || mode == Prefs.ROUTE_PLAIN || mode == Prefs.ROUTE_ROADSENSE ||
            (mode == Prefs.ROUTE_ENGINE && !hasEngine())) {
            line.color = if (mode == Prefs.ROUTE_ROADSENSE) {
                if (Palette.isLight) 0xFF475569.toInt() else 0xFF9CAABD.toInt()
            } else Palette.ACCENT
            canvas.drawPath(path, line)
        } else {
            val top = (points.maxOf { it.speedKmh }).coerceAtLeast(30)
            for (i in 1 until xy.size) {
                if (i in segmentStarts) continue
                val p = points[i]
                line.color = if (mode == Prefs.ROUTE_SPEED) speedColor(p.speedKmh, top)
                else engineColor(p.engineC, warmC, hotC)
                canvas.drawLine(pts[2 * i - 2], pts[2 * i - 1], pts[2 * i], pts[2 * i + 1], line)
            }
        }
        if (thumbnail) return

        // Start (green) and end (white ring).
        val r = 6 * d
        dot.color = Color.rgb(18, 19, 24)
        canvas.drawCircle(pts[0], pts[1], r + 2 * d, dot)
        dot.color = Palette.OK
        canvas.drawCircle(pts[0], pts[1], r, dot)
        val ex = pts[pts.size - 2]
        val ey = pts[pts.size - 1]
        dot.color = Color.rgb(18, 19, 24)
        canvas.drawCircle(ex, ey, r + 2 * d, dot)
        dot.color = Color.WHITE
        canvas.drawCircle(ex, ey, r, dot)
        dot.color = Color.rgb(18, 19, 24)
        canvas.drawCircle(ex, ey, r * 0.4f, dot)

        // Stops and RoadSense observations are plotted at their recorded GPS coordinates.
        val lat0 = (points.minOf { it.lat } + points.maxOf { it.lat }) / 2
        val lngScale = Math.cos(Math.toRadians(lat0)) * 111_320.0
        fun marker(lat: Double, lng: Double, color: Int, radius: Float) {
            val position = floatArrayOf((lng * lngScale * s + ox).toFloat(), (-lat * 111_320.0 * s + oy).toFloat())
            if (zoomable) view.mapPoints(position)
            dot.color = Color.rgb(18, 19, 24)
            canvas.drawCircle(position[0], position[1], radius + 1.5f * d, dot)
            dot.color = color
            canvas.drawCircle(position[0], position[1], radius, dot)
        }
        for ((lat, lng) in stops) marker(lat, lng, Palette.WARN, r * 0.85f)
        if (mode == Prefs.ROUTE_ROADSENSE) {
            for (observation in roadObservations.sortedWith(compareByDescending(::rideObservationPriority))) {
                val event = observation.event
                val position = floatArrayOf((event.lng * lngScale * s + ox).toFloat(),
                    (-event.lat * 111_320.0 * s + oy).toFloat())
                if (zoomable) view.mapPoints(position)
                val (x, y) = position
                if (x !in 0f..wf || y !in 0f..hf) continue
                val nearby = observationPins.firstOrNull { (px, py) ->
                    (x - px) * (x - px) + (y - py) * (y - py) < (19 * d) * (19 * d)
                }
                if (nearby == null) observationPins += MapPin(x, y, mutableListOf(observation))
                else nearby.observations += observation
            }
            for ((x, y, observations) in observationPins) {
                val event = observations.first().event
                val count = observations.size
                val radius = (if (count > 1) 9f else 5.5f) * d
                dot.color = Color.rgb(18, 19, 24)
                canvas.drawCircle(x, y, radius + 1.5f * d, dot)
                dot.color = roadConditionColor(event.condition, event.peak)
                canvas.drawCircle(x, y, radius, dot)
                if (count > 1) {
                    label.color = Color.BLACK
                    label.textSize = (if (count < 100) 9f else 7f) * d
                    canvas.drawText(if (count > 99) "99+" else "$count", x, y + 3f * d, label)
                }
            }
        }

        // Top speed marker.
        val f = Route.fastest(points)
        if (mode == Prefs.ROUTE_SPEED && f >= 0 && points[f].speedKmh > 0) {
            val fx = pts[2 * f]
            val fy = pts[2 * f + 1]
            val text = "${points[f].speedKmh} km/h"
            label.textSize = 11 * d
            val tw = label.measureText(text)
            val by = (fy - 14 * d).coerceAtLeast(14 * d)
            val box = RectF(fx - tw / 2 - 8 * d, by - 12 * d, fx + tw / 2 + 8 * d, by + 6 * d)
            pill.color = Color.argb(210, 11, 11, 13)
            canvas.drawRoundRect(box, 9 * d, 9 * d, pill)
            label.color = Color.rgb(255, 138, 138)
            canvas.drawText(text, fx, by + 1 * d, label)
            dot.color = Color.rgb(255, 138, 138)
            canvas.drawCircle(fx, fy, 3 * d, dot)
        }
    }

    private fun drawGrid(canvas: Canvas) {
        grid.color = if (Palette.isLight) Color.rgb(225, 227, 233) else Color.rgb(27, 29, 36)
        val wf = width.toFloat()
        val hf = height.toFloat()
        val step = 28 * d
        var x = step / 2
        while (x < wf) { canvas.drawLine(x, 0f, x, hf, grid); x += step }
        var y = step / 2
        while (y < hf) { canvas.drawLine(0f, y, wf, y, grid); y += step }
    }

    companion object {
        internal val COLOUR_MODES = listOf("Speed", "Engine temp", "Plain", "RoadSense")
        /** Slow to fast: blue, green, amber, red. Also used for the legend. */
        val SPEED_COLORS = intArrayOf(Color.rgb(63, 182, 255), Color.rgb(95, 211, 141), Color.rgb(245, 184, 74), Color.rgb(255, 107, 107))

        internal fun engineColor(c: Int?, warmC: Int, hotC: Int): Int = when {
            c == null -> Palette.MUTED
            hotC > 0 && c >= hotC -> SPEED_COLORS[3]
            warmC > 0 && c < warmC -> SPEED_COLORS[0]
            hotC > 0 && c >= hotC - 8 -> SPEED_COLORS[2]
            else -> SPEED_COLORS[1]
        }

        fun speedColor(kmh: Int, top: Int): Int {
            val f = (kmh.toFloat() / top).coerceIn(0f, 1f) * (SPEED_COLORS.size - 1)
            val i = f.toInt().coerceAtMost(SPEED_COLORS.size - 2)
            return blend(SPEED_COLORS[i], SPEED_COLORS[i + 1], f - i)
        }

        private fun blend(a: Int, b: Int, t: Float): Int = Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
        )
    }
}
