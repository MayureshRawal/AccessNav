package com.mayureshraval.accessnav.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.LruCache
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.mayureshraval.accessnav.nav.OfflineMapTiles
import com.mayureshraval.accessnav.nav.OfflineStreetMaps
import com.mayureshraval.accessnav.nav.RegionRoads
import com.mayureshraval.accessnav.nav.VectorRegions
import java.util.concurrent.Executors
import kotlin.math.*

/** Local raster viewer. It uses the same downloaded files as the offline map manager. */
internal class OfflineMapView(context: Context, private val onPan: () -> Unit) : View(context) {
    private data class XY(val x: Double, val y: Double)
    private data class XYBounds(val west: Double, val top: Double, val east: Double, val bottom: Double)
    private data class Street(val path: List<XY>, val limits: XYBounds, val priority: Int, val name: String)
    private data class StreetArea(val limits: XYBounds, val streets: List<Street>)
    private data class FrameTile(val tile: OfflineMapTiles.CachedTile, val box: RectF)

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val raster = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bitmaps = LruCache<OfflineMapTiles.CachedTile, Bitmap>(24)
    private val loading = mutableSetOf<OfflineMapTiles.CachedTile>()
    private val failed = mutableSetOf<OfflineMapTiles.CachedTile>()
    private var tiles = emptyList<OfflineMapTiles.CachedTile>()
    private var overview = emptyList<OfflineMapTiles.CachedTile>()
    private var areas = emptyList<StreetArea>()
    private var vectorRegions = emptyList<VectorRegions.Saved>()
    private val vectorTiles = LruCache<String, StreetArea>(32)
    private val vectorPending = mutableSetOf<String>()
    private var vectorGeneration = 0
    private var route: List<XY> = emptyList()
    private var rider: XY? = null
    private var center = XY(0.5, 0.5)
    private var zoom = 2.0
    private var fitPending = false
    private var scan = 0
    var highlight = false
    private var showAerial = false
    private val worldSize get() = 256.0 * 2.0.pow(zoom)
    private val pan = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onDoubleTap(e: MotionEvent): Boolean {
            changeZoom(2.0, e.x, e.y)
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scale.isInProgress || e2.pointerCount > 1) return true
            center = XY((center.x + dx / worldSize).coerceIn(0.0, 1.0),
                (center.y + dy / worldSize).coerceIn(0.0, 1.0))
            onPan()
            invalidate()
            return true
        }
    })
    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            changeZoom(detector.scaleFactor.toDouble(), detector.focusX, detector.focusY)
            return true
        }
    })

    init {
        contentDescription = "Downloaded map coverage. Drag to pan and pinch to zoom."
    }

    fun reload(fit: Boolean, preferSatellite: Boolean) {
        showAerial = preferSatellite
        val revision = ++scan
        executor.execute {
            val app = context.applicationContext
            val cached = OfflineMapTiles.cachedTiles(app)
            val streets = OfflineStreetMaps.load(app).map { area ->
                val b = area.bounds
                val nw = project(b.north, b.west)
                val se = project(b.south, b.east)
                val limits = XYBounds(nw.x, nw.y, se.x, se.y)
                StreetArea(limits, area.roads.map { road ->
                    val path = road.points.map { project(it.lat, it.lng) }
                    Street(path, XYBounds(path.minOf { it.x }, path.minOf { it.y },
                        path.maxOf { it.x }, path.maxOf { it.y }), road.priority, road.name)
                }.sortedBy { it.priority })
            }
            post {
                if (revision != scan) return@post
                val changed = tiles != cached || areas.map { it.limits } != streets.map { it.limits }
                if (changed) {
                    bitmaps.evictAll()
                    failed.clear()
                }
                tiles = cached
                areas = streets
                val keys = cached.map { it.coord }.toSet()
                overview = cached.distinctBy { it.coord }.filter { tile ->
                    val t = tile.coord
                    (0 until t.z).none { z ->
                        val shift = t.z - z
                        OfflineMapTiles.TileCoord(z, t.x shr shift, t.y shr shift) in keys
                    }
                }
                if (fit) fitCoverage()
                else if (changed && zoom < 10) {
                    if (rider!=null) { center=rider!!; zoom=15.0 } else fitCoverage()
                }
                invalidate()
            }
        }
    }

    fun showVectorRegions(regions: List<VectorRegions.Saved>, lat: Double, lng: Double, mapZoom: Double) {
        if (regions.map { it.dir } != vectorRegions.map { it.dir }) {
            vectorGeneration++
            vectorTiles.evictAll()
            vectorPending.clear()
        }
        vectorRegions = regions
        center = project(lat, lng)
        zoom = (mapZoom + 1).coerceIn(1.0, 19.0)
        invalidate()
    }

    private fun drawVectors(canvas: Canvas) {
        val z = floor(zoom).toInt().coerceIn(0, 14)
        val span = 1 shl z
        val halfWidth = width / (worldSize * 2)
        val halfHeight = height / (worldSize * 2)
        val xs = floor((center.x - halfWidth) * span).toInt().coerceIn(0, span - 1)..
            floor((center.x + halfWidth) * span).toInt().coerceIn(0, span - 1)
        val ys = floor((center.y - halfHeight) * span).toInt().coerceIn(0, span - 1)..
            floor((center.y + halfHeight) * span).toInt().coerceIn(0, span - 1)
        val regions = vectorRegions
        for (x in xs) for (y in ys) {
            val key = "tile/$z/$x/$y"
            val cached = vectorTiles.get(key)
            if (cached != null) {
                drawStreets(canvas, cached)
            } else if (vectorPending.add(key)) {
                val generation = vectorGeneration
                executor.execute {
                    val streets = mutableListOf<Street>()
                    runCatching {
                        val bytes = VectorRegions.input(regions, key)?.use { it.readBytes() }
                        if (bytes != null) RegionRoads.extract(bytes, z, x, y) { points ->
                            val path = points.map { XY(it.first, it.second) }
                            streets.add(Street(path, XYBounds(path.minOf { it.x }, path.minOf { it.y },
                                path.maxOf { it.x }, path.maxOf { it.y }), 2, ""))
                        }
                    }
                    val bounds = XYBounds(x.toDouble() / span, y.toDouble() / span,
                        (x + 1.0) / span, (y + 1.0) / span)
                    post {
                        if (generation == vectorGeneration) {
                            vectorPending.remove(key)
                            vectorTiles.put(key, StreetArea(bounds, streets))
                            invalidate()
                        }
                    }
                }
            }
        }
    }

    fun fitCoverage() {
        if (width <= 0 || height <= 0) {
            fitPending = true
            return
        }
        fitPending = false
        val bounds = if (vectorRegions.isNotEmpty()) vectorRegions.map {
            val nw = project(it.shape.north, it.shape.west)
            val se = project(it.shape.south, it.shape.east)
            XYBounds(nw.x, nw.y, se.x, se.y)
        } else areas.map { it.limits } + overview.map { tile ->
            val span = 2.0.pow(tile.coord.z)
            XYBounds(tile.coord.x / span, tile.coord.y / span, (tile.coord.x + 1) / span, (tile.coord.y + 1) / span)
        }
        if (bounds.isEmpty()) return
        val left = bounds.minOf { it.west }
        val top = bounds.minOf { it.top }
        val right = bounds.maxOf { it.east }
        val bottom = bounds.maxOf { it.bottom }
        val fitting = min((width - 40 * d).coerceAtLeast(1f) / (right - left),
            (height - 240 * d).coerceAtLeast(height * 0.40f) / (bottom - top))
        center = XY((left + right) / 2, (top + bottom) / 2)
        zoom = log2(fitting / 256).coerceIn(0.0, 19.0)
        onPan()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (fitPending) fitCoverage()
    }

    fun showNavigation(points: List<Pair<Double, Double>>, lat: Double?, lng: Double?, follow: Boolean) {
        route = points.map { project(it.first, it.second) }
        rider = if (lat != null && lng != null) project(lat, lng) else null
        if (follow) rider?.let { center = it }
        invalidate()
    }

    private fun project(lat: Double, lng: Double): XY {
        val sinLat = sin(Math.toRadians(lat.coerceIn(-85.051129, 85.051129)))
        return XY((lng + 180) / 360, 0.5 - ln((1 + sinLat) / (1 - sinLat)) / (4 * PI))
    }

    private fun screenX(x: Double) = ((x - center.x) * worldSize + width / 2f).toFloat()
    private fun screenY(y: Double) = ((y - center.y) * worldSize + height / 2f).toFloat()

    private fun changeZoom(factor: Double, x: Float, y: Float) {
        if (!factor.isFinite() || factor <= 0) return
        val dx = x - width / 2.0
        val dy = y - height / 2.0
        val oldScale = worldSize
        zoom = (zoom + log2(factor)).coerceIn(0.0, 19.0)
        center = XY((center.x + dx / oldScale - dx / worldSize).coerceIn(0.0, 1.0),
            (center.y + dy / oldScale - dy / worldSize).coerceIn(0.0, 1.0))
        onPan()
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scale.onTouchEvent(event)
        pan.onTouchEvent(event)
        return true
    }

    private fun frame(tile: OfflineMapTiles.CachedTile): FrameTile? {
        val t = tile.coord
        val tilesPerAxis = 2.0.pow(t.z)
        val box = RectF(screenX(t.x / tilesPerAxis), screenY(t.y / tilesPerAxis),
            screenX((t.x + 1) / tilesPerAxis), screenY((t.y + 1) / tilesPerAxis))
        if (box.left >= width || box.right <= 0 || box.top >= height || box.bottom <= 0) return null
        return FrameTile(tile, box)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0xFF172331.toInt())
        if (vectorRegions.isEmpty()) drawLegacyTiles(canvas)
        if (vectorRegions.isNotEmpty()) drawVectors(canvas)
        else for (area in areas) drawStreets(canvas, area)
        drawOverlays(canvas)
    }

    private fun drawLegacyTiles(canvas: Canvas) {
        val lowest = tiles.minOfOrNull { it.coord.z } ?: 0
        val level = max(lowest, ceil(zoom).toInt())
        val preferred = if (showAerial) "sat" else "osm"
        val visible = tiles.asSequence().filter { it.coord.z <= level }
            .mapNotNull(::frame)
            .groupBy { it.tile.coord }.values.map { options ->
                options.firstOrNull { it.tile.source == preferred } ?: options.first()
            }.sortedWith(compareByDescending<FrameTile> { it.tile.coord.z }
                .thenBy { abs(it.box.centerX() - width / 2) + abs(it.box.centerY() - height / 2) })
            .take(16).asReversed()
        for ((tile, box) in visible) {
            val bitmap = bitmaps.get(tile)
            if (bitmap != null) canvas.drawBitmap(bitmap, null, box, raster)
            else requestTile(tile)
        }

    }

    private fun drawOverlays(canvas: Canvas) {
        val coverage = Path()
        if (highlight && vectorRegions.isEmpty()) for (area in areas) coverage.addRect(screen(area.limits), Path.Direction.CW)
        if (highlight && vectorRegions.isEmpty()) for (tile in overview) frame(tile)?.let {
            coverage.op(Path().apply { addRect(it.box, Path.Direction.CW) }, Path.Op.UNION)
        }
        paint.style = Paint.Style.FILL
        paint.color = 0x2934D399
        canvas.drawPath(coverage, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.4f * d
        paint.color = 0xCC5EEAD4.toInt()
        canvas.drawPath(coverage, paint)

        if (route.size >= 2) {
            val path = Path()
            route.forEachIndexed { i, p ->
                if (i == 0) path.moveTo(screenX(p.x), screenY(p.y))
                else path.lineTo(screenX(p.x), screenY(p.y))
            }
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = 5f * d
            paint.color = 0xFF818CF8.toInt()
            canvas.drawPath(path, paint)
        }
        paint.style = Paint.Style.FILL
        rider?.let {
            paint.color = Color.WHITE
            canvas.drawCircle(screenX(it.x), screenY(it.y), 7 * d, paint)
            paint.color = 0xFF2563EB.toInt()
            canvas.drawCircle(screenX(it.x), screenY(it.y), 5 * d, paint)
        }
        paint.color = Color.WHITE
        paint.textSize = 12 * d
        val label = when {
            vectorRegions.isNotEmpty() -> "Downloaded streets · © OpenStreetMap contributors"
            tiles.isEmpty() && areas.isEmpty() -> "No offline coverage. Download a street map."
            tiles.isNotEmpty() -> "Downloaded coverage · © OpenStreetMap contributors / Esri"
            else -> "Downloaded coverage · © OpenStreetMap contributors"
        }
        canvas.drawText(label, 12 * d, height * 0.69f, paint)
    }

    private fun screen(limits: XYBounds) = RectF(screenX(limits.west), screenY(limits.top),
        screenX(limits.east), screenY(limits.bottom))

    private fun drawStreets(canvas: Canvas, area: StreetArea) {
        val box = screen(area.limits)
        if (box.left >= width || box.right <= 0 || box.top >= height || box.bottom <= 0) return
        canvas.save()
        canvas.clipRect(box)
        val path = Path()
        val labels = HashSet<String>()
        val cells = HashSet<Pair<Int, Int>>()
        for (road in area.streets) {
            if (road.priority == 0 && zoom < 13) continue
            if (road.priority == 1 && zoom < 11) continue
            val roadBox = screen(road.limits)
            if (roadBox.left > width || roadBox.right < 0 || roadBox.top > height || roadBox.bottom < 0) continue
            path.rewind()
            road.path.forEachIndexed { i, p ->
                if (i == 0) path.moveTo(screenX(p.x), screenY(p.y)) else path.lineTo(screenX(p.x), screenY(p.y))
            }
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = d * (if (road.priority == 2) 3f else if (road.priority == 1) 2f else 1f)
            paint.color = when (road.priority) {
                2 -> 0xFFB3C4DA.toInt()
                1 -> 0xFF91A8C4.toInt()
                else -> 0xFF59728D.toInt()
            }
            canvas.drawPath(path, paint)
            val x = roadBox.centerX()
            val y = roadBox.centerY()
            if (zoom >= 15 && road.priority > 0 && road.name.isNotBlank() && labels.size < 18 &&
                x in 0f..width.toFloat() && y in 0f..height.toFloat() && road.name !in labels &&
                cells.add((x / (105 * d)).toInt() to (y / (35 * d)).toInt())) {
                labels.add(road.name)
                paint.style = Paint.Style.FILL
                paint.color = 0xFFE2E8F0.toInt()
                paint.textSize = 10 * d
                canvas.drawText(road.name.take(34), x, y - 4 * d, paint)
            }
        }
        canvas.restore()
    }

    private fun requestTile(tile: OfflineMapTiles.CachedTile) {
        if (tile in failed || !loading.add(tile)) return
        executor.execute {
            val bitmap = BitmapFactory.decodeFile(tile.file.absolutePath)
            post {
                loading.remove(tile)
                if (tile in tiles) {
                    if (bitmap == null) failed.add(tile) else bitmaps.put(tile, bitmap)
                    invalidate()
                }
            }
        }
    }

    private companion object {
        val executor = Executors.newSingleThreadExecutor()
    }
}
