package com.mayureshraval.accessnav.ui

import android.content.Context
import android.graphics.*
import android.app.Activity
import android.widget.FrameLayout
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.mayureshraval.accessnav.util.Prefs
import kotlin.math.min

/** Direct-manipulation launch-screen canvas. Drag to position; pinch to resize selected element. */
class LaunchCanvasEditor(context: Context, private val prefs: Prefs) : FrameLayout(context) {
    enum class Element { TITLE, SUBTITLE, BUTTON }
    var selected: Element = Element.TITLE
        set(value) { field = value; invalidate() }
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val preview = LaunchLayout(context, prefs)
    private val decor = (context as Activity).window.decorView
    private var factor = 1f
    private var screenWidth = 1
    private var screenHeight = 1
    private var downX = 0f
    private var downY = 0f
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            when (selected) {
                Element.TITLE -> prefs.launchTitleScale = (prefs.launchTitleScale * detector.scaleFactor).coerceIn(.5f, 3f)
                Element.SUBTITLE -> prefs.launchSubtitleScale = (prefs.launchSubtitleScale * detector.scaleFactor).coerceIn(.5f, 3f)
                Element.BUTTON -> prefs.launchButtonScale = (prefs.launchButtonScale * detector.scaleFactor).coerceIn(.5f, 2f)
            }
            refresh()
            return true
        }
    })

    init {
        contentDescription = "Launch screen preview. Drag the selected item to move it. Pinch to resize."
        addView(preview)
        preview.pivotX = 0f
        preview.pivotY = 0f
    }

    fun refresh() {
        preview.refresh()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        screenWidth = decor.width.coerceAtLeast(1)
        screenHeight = decor.height.coerceAtLeast(1)
        factor = min(w.toFloat() / screenWidth, h.toFloat() / screenHeight)
        preview.measure(MeasureSpec.makeMeasureSpec(screenWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(screenHeight, MeasureSpec.EXACTLY))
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
        val view = preview.selectedView(selected) ?: return
        paint.color = 0xFF64C7FF.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * density
        canvas.drawRect(preview.left + view.left * factor, preview.top + view.top * factor,
            preview.left + view.right * factor, preview.top + view.bottom * factor, paint)
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = true

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; return true }
            MotionEvent.ACTION_MOVE -> if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                val dx = (event.x-downX)/(screenWidth * factor).coerceAtLeast(1f)
                val dy = (event.y-downY)/(screenHeight * factor).coerceAtLeast(1f)
                when (selected) {
                    Element.TITLE -> { prefs.launchTitleX += dx; prefs.launchTitleY += dy }
                    Element.SUBTITLE -> { prefs.launchSubtitleX += dx; prefs.launchSubtitleY += dy }
                    Element.BUTTON -> { prefs.launchButtonX += dx; prefs.launchButtonY += dy }
                }
                downX = event.x; downY = event.y; preview.requestLayout(); invalidate()
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val remaining = if (event.actionIndex == 0) 1 else 0
                downX = event.getX(remaining)
                downY = event.getY(remaining)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { performClick(); return true }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
