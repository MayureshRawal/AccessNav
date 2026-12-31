package com.mayureshraval.accessnav.ui

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout
import com.mayureshraval.accessnav.util.Prefs
import kotlin.math.min

/**
 * PixelLab-style direct-manipulation launch-screen canvas.
 * Tap any object to select, double-tap text/button to edit, drag to move, pinch to resize,
 * nudge by exact pixels (1 px..600 px), or snap using the 6-button Relative Position panel.
 */
class LaunchCanvasEditor(
    context: Context,
    private val prefs: Prefs,
    private val onSelectionChanged: ((Int) -> Unit)? = null,
    private val onItemDoubleTapped: ((Int) -> Unit)? = null,
) : FrameLayout(context) {

    var items: MutableList<CanvasItem> = LaunchCanvasModel.load(prefs)
        private set

    private var checkpoint = items.toList()
    private var checkpointSelection = if (items.isEmpty()) -1 else 0
    private var entranceCheckpoint = prefs.launchAnimation
    var entranceAnimation = prefs.launchAnimation
    private data class Snapshot(val items: List<CanvasItem>, val selection: Int, val animation: String)
    private val undo = java.util.ArrayDeque<Snapshot>()
    private val redo = java.util.ArrayDeque<Snapshot>()
    private var _selectedIndex: Int = if (items.isEmpty()) -1 else 0
    var selectedIndex: Int
        get() = _selectedIndex
        set(value) {
            val next = if (items.isEmpty()) -1 else value.coerceIn(0, items.lastIndex)
            if (next != _selectedIndex) applySelection()
            _selectedIndex = next
            checkpointSelection = next
            invalidate()
            onSelectionChanged?.invoke(_selectedIndex)
        }

    fun selectedItem(): CanvasItem? = items.getOrNull(_selectedIndex)

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val preview = LaunchLayout(context, prefs)
    private val decor = (context as Activity).window.decorView
    private var factor = 1f
    private var screenWidth = 1
    private var screenHeight = 1
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var draggingItem = false

    private val tapDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            val localX = (e.x - preview.left) / factor.coerceAtLeast(0.01f)
            val localY = (e.y - preview.top) / factor.coerceAtLeast(0.01f)
            val hit = preview.hitTest(localX, localY)
            if (hit >= 0) {
                selectedIndex = hit
                onItemDoubleTapped?.invoke(hit)
                return true
            }
            return false
        }
    })

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val cur = selectedItem()?.takeUnless { it.locked || !draggingItem } ?: return false
            val ratio = detector.scaleFactor
            redo.clear()
            items[selectedIndex] = cur.copy(
                scale = (cur.scale * ratio).coerceIn(0.3f, 3.5f),
                widthDp = if (cur.widthDp > 0) (cur.widthDp * ratio).coerceIn(1f, 600f) else 0f,
                heightDp = if (cur.heightDp > 0) (cur.heightDp * ratio).coerceIn(1f, 600f) else 0f,
                textSp = if (cur.textSp > 0) (cur.textSp * ratio).coerceIn(8f, 100f) else 0f,
            )
            persistAndRefresh()
            return true
        }
    })

    init {
        contentDescription = "Launch screen design canvas. Tap to select, double-tap to edit text, drag to move, pinch to resize."
        addView(preview)
        preview.pivotX = 0f
        preview.pivotY = 0f
    }

    private val queuedPreviewRefresh = Runnable { persistAndRefresh() }
    private var refreshQueued = false

    fun persistAndRefresh() {
        if (refreshQueued) removeCallbacks(queuedPreviewRefresh)
        refreshQueued = false
        preview.refresh(items)
        invalidate()
    }

    private fun schedulePreview() {
        if (refreshQueued) return
        refreshQueued = true
        postOnAnimation(queuedPreviewRefresh)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(queuedPreviewRefresh)
        refreshQueued = false
        super.onDetachedFromWindow()
    }

    /** Work-in-progress never reaches preferences until Done. */
    fun applySelection() {
        if (checkpoint != items || entranceCheckpoint != entranceAnimation) {
            undo.addLast(Snapshot(checkpoint, checkpointSelection, entranceCheckpoint))
            redo.clear()
            if (undo.size > 40) undo.removeFirst()
        }
        checkpoint = items.toList()
        checkpointSelection = _selectedIndex
        entranceCheckpoint = entranceAnimation
    }

    fun cancelSelection() {
        items = checkpoint.toMutableList()
        _selectedIndex = checkpointSelection.coerceAtMost(items.lastIndex)
        entranceAnimation = entranceCheckpoint
        persistAndRefresh()
        onSelectionChanged?.invoke(_selectedIndex)
    }

    fun undoSelection() {
        if (checkpoint != items || entranceAnimation != entranceCheckpoint) {
            redo.addLast(Snapshot(items.toList(), _selectedIndex, entranceAnimation))
            cancelSelection()
            return
        }
        val previous = undo.pollLast() ?: return
        redo.addLast(Snapshot(items.toList(), _selectedIndex, entranceAnimation))
        restoreSnapshot(previous)
    }

    fun redoSelection() {
        if (checkpoint != items || entranceAnimation != entranceCheckpoint) return
        val next = redo.pollLast() ?: return
        undo.addLast(Snapshot(items.toList(), _selectedIndex, entranceAnimation))
        restoreSnapshot(next)
    }

    private fun restoreSnapshot(previous: Snapshot) {
        items = previous.items.toMutableList()
        _selectedIndex = previous.selection.coerceAtMost(items.lastIndex).coerceAtLeast(if (items.isEmpty()) -1 else 0)
        entranceAnimation = previous.animation
        entranceCheckpoint = entranceAnimation
        checkpoint = items.toList()
        checkpointSelection = _selectedIndex
        persistAndRefresh()
        onSelectionChanged?.invoke(_selectedIndex)
    }

    fun commit() {
        LaunchCanvasModel.save(prefs, items)
        prefs.launchAnimation = entranceAnimation
    }

    fun changeEntranceAnimation(value: String) {
        if (entranceAnimation != value) { redo.clear(); entranceAnimation = value }
    }

    fun playSelectedFill() { if (refreshQueued) persistAndRefresh(); preview.playButtonFills(selectedIndex) }

    fun moveLayer(delta: Int, notify: Boolean = true) {
        val from = selectedIndex
        if (from !in items.indices) return
        val to = (from + delta).coerceIn(0, items.lastIndex)
        if (to == from) return
        redo.clear()
        items.add(to, items.removeAt(from))
        _selectedIndex = to
        if (notify) { persistAndRefresh(); onSelectionChanged?.invoke(to) } else schedulePreview()
    }

    fun addItem(item: CanvasItem) {
        applySelection()
        redo.clear()
        items.add(item)
        _selectedIndex = items.lastIndex
        persistAndRefresh()
        onSelectionChanged?.invoke(_selectedIndex)
    }

    fun updateSelected(live: Boolean = false, transform: (CanvasItem) -> CanvasItem) {
        val cur = selectedItem() ?: return
        val next = transform(cur)
        if (next == cur) return
        redo.clear()
        items[selectedIndex] = next
        if (live) schedulePreview() else persistAndRefresh()
    }

    fun scaleSelectedTo(value: Float) {
        val cur = selectedItem() ?: return
        if (cur.locked) return
        val scale = value.coerceIn(0.3f, 3.5f)
        val ratio = scale / cur.scale.coerceAtLeast(.3f)
        updateSelected(live = true) { it.copy(
            scale = scale,
            widthDp = if (it.widthDp > 0f) (it.widthDp * ratio).coerceIn(1f, 600f) else 0f,
            heightDp = if (it.heightDp > 0f) (it.heightDp * ratio).coerceIn(1f, 600f) else 0f,
            textSp = if (it.textSp > 0f) (it.textSp * ratio).coerceIn(8f, 100f) else 0f,
        ) }
    }

    fun setSelectedPosition(x: Float? = null, y: Float? = null, live: Boolean = false) {
        val cur = selectedItem()?.takeUnless { it.locked } ?: return
        val peers = items.indices.filter { i ->
            i == selectedIndex || (cur.groupName.isNotBlank() && items[i].groupName == cur.groupName && !items[i].locked)
        }
        val dx = ((x ?: cur.x) - cur.x).coerceIn(-peers.minOf { items[it].x }, 1f - peers.maxOf { items[it].x })
        val dy = ((y ?: cur.y) - cur.y).coerceIn(-peers.minOf { items[it].y }, 1f - peers.maxOf { items[it].y })
        if (dx == 0f && dy == 0f) return
        redo.clear()
        peers.forEach { i -> items[i] = items[i].copy(x = (items[i].x + dx).coerceIn(0f, 1f), y = (items[i].y + dy).coerceIn(0f, 1f)) }
        if (live) schedulePreview() else persistAndRefresh()
    }

    fun removeSelected(): Boolean {
        if (selectedIndex !in items.indices) return false
        redo.clear()
        items.removeAt(selectedIndex)
        _selectedIndex = if (items.isEmpty()) -1 else selectedIndex.coerceAtMost(items.lastIndex)
        persistAndRefresh()
        onSelectionChanged?.invoke(_selectedIndex)
        return true
    }

    /** Exact PixelLab-style pixel nudge along X/Y (e.g. 1 px or 600 px). */
    fun nudgeSelected(dxPx: Float, dyPx: Float) {
        val cur = selectedItem()?.takeUnless { it.locked } ?: return
        val nx = (cur.x + dxPx / screenWidth.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        val ny = (cur.y + dyPx / screenHeight.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        setSelectedPosition(nx, ny)
    }

    /**
     * PixelLab-style Relative Position snapping:
     * horizontal: -1 = left edge, 0 = center H, +1 = right edge
     * vertical:   -1 = top edge,  0 = center V, +1 = bottom edge
     */
    fun alignSelected(horizontal: Int? = null, vertical: Int? = null) {
        val cur = selectedItem()?.takeUnless { it.locked } ?: return
        val v = preview.viewAt(selectedIndex)
        val halfW = if (v != null && screenWidth > 0) (v.measuredWidth / 2f) / screenWidth else 0.08f
        val halfH = if (v != null && screenHeight > 0) (v.measuredHeight / 2f) / screenHeight else 0.04f
        val nx = when (horizontal) {
            -1 -> halfW.coerceIn(0f, 0.5f)
            0 -> 0.5f
            1 -> (1f - halfW).coerceIn(0.5f, 1f)
            else -> cur.x
        }
        val ny = when (vertical) {
            -1 -> halfH.coerceIn(0f, 0.5f)
            0 -> 0.5f
            1 -> (1f - halfH).coerceIn(0.5f, 1f)
            else -> cur.y
        }
        setSelectedPosition(nx, ny)
    }

    fun refresh() {
        // Keep draft intact, even after a resource import.
        preview.refresh(items)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        if (screenWidth <= 1 || screenHeight <= 1) {
            screenWidth = decor.width.coerceAtLeast(1)
            screenHeight = decor.height.coerceAtLeast(1)
        }
        factor = min(w.toFloat() / screenWidth, h.toFloat() / screenHeight).coerceAtLeast(.001f)
        preview.measure(
            MeasureSpec.makeMeasureSpec(screenWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(screenHeight, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val x = ((width - screenWidth * factor) / 2).toInt()
        val y = ((height - screenHeight * factor) / 2).toInt()
        preview.layout(x, y, x + screenWidth, y + screenHeight)
        preview.scaleX = factor
        preview.scaleY = factor
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val view = preview.viewAt(selectedIndex) ?: return
        paint.color = Palette.ACCENT
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * density
        canvas.save()
        canvas.translate(preview.left + view.left * factor, preview.top + view.top * factor)
        canvas.scale(factor, factor)
        canvas.concat(view.matrix)
        paint.strokeWidth = 2f * density / factor
        canvas.drawRect(0f, 0f, view.width.toFloat(), view.height.toFloat(), paint)
        canvas.restore()
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = true

    override fun onTouchEvent(event: MotionEvent): Boolean {
        tapDetector.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                moved = false
                val hit = preview.hitTest((event.x - preview.left) / factor, (event.y - preview.top) / factor)
                if (hit >= 0 && hit != selectedIndex) selectedIndex = hit
                draggingItem = hit >= 0
                return true
            }
            MotionEvent.ACTION_MOVE -> if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                val rawDx = event.x - downX
                val rawDy = event.y - downY
                if (kotlin.math.abs(rawDx) > 3f || kotlin.math.abs(rawDy) > 3f) moved = true
                val cur = selectedItem()
                if (cur != null && !cur.locked && draggingItem && moved) {
                    val nx = (cur.x + rawDx / (screenWidth * factor).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    val ny = (cur.y + rawDy / (screenHeight * factor).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    setSelectedPosition(nx, ny, live = true)
                    downX = event.x
                    downY = event.y
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val remaining = if (event.actionIndex == 0) 1 else 0
                downX = event.getX(remaining)
                downY = event.getY(remaining)
            }
            MotionEvent.ACTION_UP -> {
                if (draggingItem) {
                    onSelectionChanged?.invoke(_selectedIndex)
                }
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                performClick()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
