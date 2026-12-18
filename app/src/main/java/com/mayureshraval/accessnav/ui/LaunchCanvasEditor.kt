package com.mayureshraval.accessnav.ui

import android.content.Context
import android.graphics.*
import android.net.Uri
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.mayureshraval.accessnav.util.Prefs
import kotlin.math.max
import kotlin.math.min

/** Direct-manipulation launch-screen canvas. Drag to position; pinch to resize selected element. */
class LaunchCanvasEditor(context: Context, private val prefs: Prefs) : View(context) {
    enum class Element { TITLE, SUBTITLE, BUTTON }
    var selected: Element = Element.TITLE
        set(value) { field = value; invalidate() }
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var bitmap: Bitmap? = null
    private var downX = 0f
    private var downY = 0f
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            when (selected) {
                Element.TITLE -> prefs.launchTitleScale = (prefs.launchTitleScale * detector.scaleFactor).coerceIn(.5f, 3f)
                Element.SUBTITLE -> prefs.launchSubtitleScale = (prefs.launchSubtitleScale * detector.scaleFactor).coerceIn(.5f, 3f)
                Element.BUTTON -> prefs.launchButtonScale = (prefs.launchButtonScale * detector.scaleFactor).coerceIn(.5f, 2f)
            }
            invalidate()
            return true
        }
    })

    init {
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        contentDescription = "Launch screen canvas. Drag the selected item to move it; pinch to resize."
        prefs.customThemeImage?.let { raw ->
            runCatching { context.contentResolver.openInputStream(Uri.parse(raw))?.use { BitmapFactory.decodeStream(it) } }
                .onSuccess { bitmap = it }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        canvas.drawColor(Color.rgb(15, 18, 25))
        bitmap?.let { image ->
            val scale = min(w / image.width, h / image.height)
            val dw = image.width * scale; val dh = image.height * scale
            val dst = RectF((w-dw)/2f, (h-dh)/2f, (w+dw)/2f, (h+dh)/2f)
            paint.alpha = 255
            canvas.drawBitmap(image, null, dst, paint)
        }
        paint.color = 0x55000000
        canvas.drawRect(0f, 0f, w, h, paint)
        drawText(canvas, prefs.launchTitle, prefs.launchTitleX*w, prefs.launchTitleY*h, 29f*prefs.launchTitleScale, Element.TITLE)
        drawText(canvas, prefs.launchSubtitle, prefs.launchSubtitleX*w, prefs.launchSubtitleY*h, 14f*prefs.launchSubtitleScale, Element.SUBTITLE)
        val bx = prefs.launchButtonX*w; val by = prefs.launchButtonY*h
        val bw = w*.82f*prefs.launchButtonScale; val bh = prefs.launchButtonHeight*density*prefs.launchButtonScale
        val rect = RectF(bx-bw/2, by-bh/2, bx+bw/2, by+bh/2)
        paint.color = prefs.launchButtonColor
        canvas.drawRoundRect(rect, prefs.launchButtonRadius*density, prefs.launchButtonRadius*density, paint)
        if (prefs.launchButtonOutline) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.5f*density; paint.color = 0xCCFFFFFF.toInt()
            canvas.drawRoundRect(rect, prefs.launchButtonRadius*density, prefs.launchButtonRadius*density, paint)
            paint.style = Paint.Style.FILL
        }
        paint.color = prefs.launchButtonTextColor
        paint.textSize = 14f*density*prefs.launchButtonScale
        paint.typeface = launchTypeface()
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(prefs.launchButtonText, bx, by + paint.textSize*.34f, paint)
        if (selected == Element.BUTTON) selection(canvas, rect) else Unit
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = 11f*density
        paint.color = Color.WHITE
        canvas.drawText("DRAG TO MOVE  •  PINCH TO RESIZE", 12f*density, h-14f*density, paint)
    }

    private fun launchTypeface(): Typeface {
        if (prefs.launchFont == "custom") {
            prefs.launchCustomFontPath?.takeIf { java.io.File(it).exists() }?.let { path ->
                runCatching { Typeface.createFromFile(path) }.getOrNull()?.let { return it }
            }
        }
        val family = when (prefs.launchFont) {
            "system" -> "sans-serif"
            "rounded" -> "sans-serif-rounded"
            "serif" -> "serif"
            "mono" -> "monospace"
            "condensed" -> "sans-serif-condensed"
            else -> "sans-serif"
        }
        return Typeface.create(family, Typeface.BOLD)
    }

    private fun drawText(canvas: Canvas, value: String, x: Float, y: Float, size: Float, element: Element) {
        if (value.isBlank()) return
        paint.color = prefs.launchTextColor
        paint.textSize = size*density
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textAlign = Paint.Align.CENTER
        val bounds = Rect()
        paint.getTextBounds(value, 0, value.length, bounds)
        val rect = RectF(x-paint.measureText(value)/2-12*density, y-bounds.height()-10*density, x+paint.measureText(value)/2+12*density, y+10*density)
        canvas.drawText(value, x, y, paint)
        if (selected == element) selection(canvas, rect)
    }

    private fun selection(canvas: Canvas, rect: RectF) {
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f*density; paint.color = 0xFF64C7FF.toInt()
        canvas.drawRoundRect(rect, 8f*density, 8f*density, paint)
        paint.style = Paint.Style.FILL
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; return true }
            MotionEvent.ACTION_MOVE -> if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                val dx = (event.x-downX)/width.coerceAtLeast(1)
                val dy = (event.y-downY)/height.coerceAtLeast(1)
                when (selected) {
                    Element.TITLE -> { prefs.launchTitleX += dx; prefs.launchTitleY += dy }
                    Element.SUBTITLE -> { prefs.launchSubtitleX += dx; prefs.launchSubtitleY += dy }
                    Element.BUTTON -> { prefs.launchButtonX += dx; prefs.launchButtonY += dy }
                }
                downX = event.x; downY = event.y; invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { performClick(); return true }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
