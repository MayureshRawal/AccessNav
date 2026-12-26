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

    private var _selectedIndex: Int = if (items.isEmpty()) -1 else 0
    var selectedIndex: Int
        get() = _selectedIndex
        set(value) {
            _selectedIndex = if (items.isEmpty()) -1 else value.coerceIn(0, items.lastIndex)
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
            val cur = selectedItem() ?: return false
            items[selectedIndex] = cur.copy(scale = (cur.scale * detector.scaleFactor).coerceIn(0.3f, 3.5f))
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

    fun persistAndRefresh() {
        LaunchCanvasModel.save(prefs, items)
        preview.refresh(items)
        invalidate()
    }

    fun addItem(item: CanvasItem) {
        items.add(item)
        selectedIndex = items.lastIndex
        persistAndRefresh()
    }

    fun updateSelected(transform: (CanvasItem) -> CanvasItem) {
        val cur = selectedItem() ?: return
        items[selectedIndex] = transform(cur)
        persistAndRefresh()
    }

    fun removeSelected(): Boolean {
        if (selectedIndex !in items.indices) return false
        items.removeAt(selectedIndex)
        selectedIndex = if (items.isEmpty()) -1 else selectedIndex.coerceAtMost(items.lastIndex)
        persistAndRefresh()
        return true
    }

    /** Exact PixelLab-style pixel nudge along X/Y (e.g. 1 px or 600 px). */
    fun nudgeSelected(dxPx: Float, dyPx: Float) {
        val cur = selectedItem() ?: return
        val nx = (cur.x + dxPx / screenWidth.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        val ny = (cur.y + dyPx / screenHeight.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        items[selectedIndex] = cur.copy(x = nx, y = ny)
        persistAndRefresh()
    }

    /**
     * PixelLab-style Relative Position snapping:
     * horizontal: -1 = left edge, 0 = center H, +1 = right edge
     * vertical:   -1 = top edge,  0 = center V, +1 = bottom edge
     */
    fun alignSelected(horizontal: Int? = null, vertical: Int? = null) {
        val cur = selectedItem() ?: return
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
        items[selectedIndex] = cur.copy(x = nx, y = ny)
        persistAndRefresh()
    }

    fun refresh() {
        items = LaunchCanvasModel.load(prefs)
        if (selectedIndex !in items.indices) selectedIndex = if (items.isEmpty()) -1 else 0
        preview.refresh(items)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        screenWidth = decor.width.coerceAtLeast(1)
        screenHeight = decor.height.coerceAtLeast(1)
        factor = min(w.toFloat() / screenWidth, h.toFloat() / screenHeight)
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
        paint.color = 0xFF64C7FF.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * density
        canvas.drawRect(
            preview.left + view.left * factor,
            preview.top + view.top * factor,
            preview.left + view.right * factor,
            preview.top + view.bottom * factor,
            paint,
        )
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
                return true
            }
            MotionEvent.ACTION_MOVE -> if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                val rawDx = event.x - downX
                val rawDy = event.y - downY
                if (kotlin.math.abs(rawDx) > 3f || kotlin.math.abs(rawDy) > 3f) moved = true
                val cur = selectedItem()
                if (cur != null && moved) {
                    val nx = (cur.x + rawDx / (screenWidth * factor).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    val ny = (cur.y + rawDy / (screenHeight * factor).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    items[selectedIndex] = cur.copy(x = nx, y = ny)
                    downX = event.x
                    downY = event.y
                    LaunchCanvasModel.save(prefs, items)
                    preview.refresh(items)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val remaining = if (event.actionIndex == 0) 1 else 0
                downX = event.getX(remaining)
                downY = event.getY(remaining)
            }
            MotionEvent.ACTION_UP -> {
                if (!moved && !scaleDetector.isInProgress) {
                    val localX = (event.x - preview.left) / factor.coerceAtLeast(0.01f)
                    val localY = (event.y - preview.top) / factor.coerceAtLeast(0.01f)
                    val hit = preview.hitTest(localX, localY)
                    if (hit >= 0) selectedIndex = hit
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
