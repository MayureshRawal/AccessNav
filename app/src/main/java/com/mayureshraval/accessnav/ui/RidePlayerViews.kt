package com.mayureshraval.accessnav.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/** Pure helpers for formatting Ride Player timeline durations and seek fractions. */
object RidePlayerMath {
    fun formatDuration(totalSeconds: Int): String {
        val safe = totalSeconds.coerceAtLeast(0)
        val h = safe / 3600
        val m = (safe % 3600) / 60
        val s = safe % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun progressFraction(currentMeters: Double, totalMeters: Double): Float {
        if (totalMeters <= 0.0) return 0f
        return (currentMeters / totalMeters).toFloat().coerceIn(0f, 1f)
    }

    fun metersForSeek(progress: Int, max: Int, totalMeters: Double): Double {
        if (max <= 0 || totalMeters <= 0.0) return 0.0
        return (progress.toDouble() / max.toDouble()).coerceIn(0.0, 1.0) * totalMeters
    }

    fun seekForMeters(currentMeters: Double, totalMeters: Double, max: Int): Int {
        if (max <= 0 || totalMeters <= 0.0) return 0
        return ((currentMeters / totalMeters).coerceIn(0.0, 1.0) * max).toInt()
    }
}

/**
 * Circular dark speedometer gauge with a glowing cyan/green sweep arc,
 * bold speed readout, and `km/h` label matching the premium Test Ride UI.
 */
class SpeedArcGaugeView(context: Context, private val dp: (Int) -> Int) : View(context) {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE60D1522.toInt()
        style = Paint.Style.FILL
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x55334155
        style = Paint.Style.STROKE
        strokeWidth = dp(4).toFloat()
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(4).toFloat()
        strokeCap = Paint.Cap.ROUND
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x4438BDF8
        style = Paint.Style.STROKE
        strokeWidth = dp(1).toFloat()
    }
    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        typeface = DashFonts.numbers
        textSize = dp(20).toFloat()
        textAlign = Paint.Align.CENTER
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF94A3B8.toInt()
        textSize = dp(9).toFloat()
        textAlign = Paint.Align.CENTER
    }
    private val oval = RectF()
    private var speedKmh = 0

    fun setSpeed(kmh: Int) {
        val clamped = kmh.coerceAtLeast(0)
        if (speedKmh == clamped) return
        speedKmh = clamped
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        arcPaint.shader = LinearGradient(
            0f, h.toFloat(), w.toFloat(), 0f,
            intArrayOf(0xFF22C55E.toInt(), 0xFF38BDF8.toInt()),
            null,
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = (minOf(width, height) * 0.5f) - dp(3)
        canvas.drawCircle(cx, cy, r, bgPaint)
        canvas.drawCircle(cx, cy, r, borderPaint)
        val pad = dp(5).toFloat()
        oval.set(cx - r + pad, cy - r + pad, cx + r - pad, cy + r - pad)
        canvas.drawArc(oval, 135f, 270f, false, trackPaint)
        val frac = (speedKmh / 80f).coerceIn(0f, 1f)
        if (frac > 0.01f) {
            canvas.drawArc(oval, 135f, 270f * frac, false, arcPaint)
        }
        val text = if (speedKmh > 0) speedKmh.toString() else "--"
        canvas.drawText(text, cx, cy + dp(5), numPaint)
        canvas.drawText("km/h", cx, cy + dp(17), unitPaint)
    }
}

/** Thin glowing mint-green progress bar inside the Test Ride top navigation card. */
class NavProgressBarView(context: Context, private val dp: (Int) -> Int) : View(context) {
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x55334155
        strokeWidth = dp(3).toFloat()
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4ADE80.toInt()
        strokeWidth = dp(3).toFloat()
        strokeCap = Paint.Cap.ROUND
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.FILL
    }
    private var fraction = 0f

    fun setProgress(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (fraction == clamped) return
        fraction = clamped
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val y = height * 0.5f
        val left = dp(5).toFloat()
        val right = width - dp(5).toFloat()
        if (right <= left) return
        canvas.drawLine(left, y, right, y, trackPaint)
        val x = left + (right - left) * fraction
        canvas.drawLine(left, y, x, y, fillPaint)
        canvas.drawCircle(x, y, dp(4).toFloat(), knobPaint)
    }
}

/** Compact rounded vector-icon-over-label tile used in the Ride Player bottom row. */
class RidePlayerTile(
    context: Context,
    private val ui: Ui,
    private var iconRes: Int,
    label: String,
    onClick: () -> Unit,
) : LinearLayout(context) {
    private val iconView: android.widget.ImageView
    private val labelTxt: TextView

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        minimumHeight = ui.dp(50)
        setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(6))
        isClickable = true
        isFocusable = true
        iconView = android.widget.ImageView(context).apply {
            setImageResource(iconRes)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }
        labelTxt = ui.text(label, 10.5f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
        }
        addView(iconView, LayoutParams(ui.dp(20), ui.dp(20)).apply { bottomMargin = ui.dp(2) })
        addView(labelTxt)
        setState(active = false)
        setOnClickListener { onClick() }
    }

    fun setState(active: Boolean, iconRes: Int? = null, label: String? = null, accentColor: Int = 0xFF38BDF8.toInt()) {
        if (iconRes != null && iconRes != this.iconRes) {
            this.iconRes = iconRes
            iconView.setImageResource(iconRes)
        }
        if (label != null) labelTxt.text = label
        val bg = if (active) 0xFF162A3E.toInt() else 0xFF131B2A.toInt()
        val stroke = if (active) accentColor else 0xFF28344B.toInt()
        val fg = if (active) accentColor else 0xFFE2E8F0.toInt()
        background = ui.pressable(bg, 12, stroke)
        iconView.setColorFilter(fg)
        labelTxt.setTextColor(if (active) 0xFFFFFFFF.toInt() else 0xFFCBD5E1.toInt())
    }
}
