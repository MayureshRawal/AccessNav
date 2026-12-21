package com.mayureshraval.accessnav.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.mayureshraval.accessnav.fuel.RouteFuelPredictor
import com.mayureshraval.accessnav.nav.RouteNavigator
import com.mayureshraval.accessnav.util.Prefs
import kotlin.math.roundToInt

/**
 * Animated 5-to-1 Access 125 fuel bar indicator for route cards:
 * - Lit bars [1..projectedEndBars] stay steady solid.
 * - Bars about to be consumed (or target drop bar) pulse smoothly to signal end-of-trip level.
 */
class RouteFuelGaugeView(
    context: Context,
    private val dp: (Int) -> Int,
) : View(context) {

    private var startBars: Int? = null
    private var endBars: Int? = null
    private var blinkAlpha = 1f
    private var animator: ValueAnimator? = null

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val barRect = RectF()

    fun setLevels(start: Int?, projectedEnd: Int?) {
        val clampedStart = start?.coerceIn(0, 5)
        val clampedEnd = projectedEnd?.coerceIn(0, 5)
        if (clampedStart == startBars && clampedEnd == endBars) return
        contentDescription = if (clampedStart == null || clampedEnd == null) "Fuel unavailable"
            else "Fuel $clampedStart of 5 bars, expected $clampedEnd at destination"
        startBars = clampedStart
        endBars = clampedEnd
        updateAnimator()
        invalidate()
    }

    private fun shouldBlink(): Boolean {
        val s = startBars ?: return false
        val e = endBars ?: return false
        return s > 0 || e == 0
    }

    private fun updateAnimator() {
        if (shouldBlink() && isAttachedToWindow && isShown && windowVisibility == VISIBLE) {
            if (animator == null) {
                animator = ValueAnimator.ofFloat(1f, 0.20f).apply {
                    duration = 720L
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener { anim ->
                        blinkAlpha = anim.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        } else {
            animator?.cancel()
            animator = null
            blinkAlpha = 1f
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimator()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        updateAnimator()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(dp(140))
        val h = dp(24)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val total = 5
        val labelPad = dp(12).toFloat()
        val gap = dp(4).toFloat()
        val usableW = (width - labelPad * 2f - gap * (total - 1)).coerceAtLeast(dp(60).toFloat())
        val barW = usableW / total
        val barH = dp(10).toFloat()
        val top = dp(2).toFloat()
        val corner = dp(3).toFloat()

        labelPaint.textSize = dp(9).toFloat()
        labelPaint.color = Palette.MUTED
        canvas.drawText("5", labelPad * 0.5f, top + barH, labelPaint)
        canvas.drawText("1", width - labelPad * 0.5f, top + barH, labelPaint)

        val s = startBars
        val e = endBars
        emptyPaint.color = Palette.INSET
        strokePaint.color = Palette.BORDER
        strokePaint.strokeWidth = dp(1).toFloat()

        // Left-to-right shows 5 -> 4 -> 3 -> 2 -> 1 (dropping down to target level)
        for (idx in 0 until total) {
            val level = total - idx // 5, 4, 3, 2, 1
            val left = labelPad + idx * (barW + gap)
            barRect.set(left, top, left + barW, top + barH)

            if (s == null || e == null) {
                canvas.drawRoundRect(barRect, corner, corner, emptyPaint)
                canvas.drawRoundRect(barRect, corner, corner, strokePaint)
                continue
            }

            val color = RouteFuelPredictor.colorIntForBars(level)
            val isReserveBlink = e == 0 && level == 1
            val isDroppedRange = e < s && level in (e + 1)..s
            val isTargetDropEdge = e > 0 && level == e && e == s
            val isSteadyKept = level <= e && !isTargetDropEdge

            when {
                isReserveBlink -> {
                    canvas.drawRoundRect(barRect, corner, corner, emptyPaint)
                    fillPaint.color = withAlphaFloat(color, blinkAlpha)
                    canvas.drawRoundRect(barRect, corner, corner, fillPaint)
                }
                isDroppedRange || isTargetDropEdge -> {
                    canvas.drawRoundRect(barRect, corner, corner, emptyPaint)
                    fillPaint.color = withAlphaFloat(color, blinkAlpha)
                    canvas.drawRoundRect(barRect, corner, corner, fillPaint)
                }
                isSteadyKept -> {
                    fillPaint.color = color
                    canvas.drawRoundRect(barRect, corner, corner, fillPaint)
                }
                else -> {
                    canvas.drawRoundRect(barRect, corner, corner, emptyPaint)
                    canvas.drawRoundRect(barRect, corner, corner, strokePaint)
                }
            }

            // Tiny bar number beneath (5..1)
            labelPaint.textSize = dp(8).toFloat()
            labelPaint.color = if (isSteadyKept || isDroppedRange || isTargetDropEdge || isReserveBlink) Palette.TEXT_SOFT else Palette.MUTED
            canvas.drawText(level.toString(), barRect.centerX(), top + barH + dp(9), labelPaint)
        }
    }

    private fun withAlphaFloat(color: Int, factor: Float): Int {
        val baseA = (color ushr 24) and 0xFF
        val a = (baseA * factor).roundToInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }
}

/** Crisp Google-Maps style vector icon for Car, Bike/Scooter, or Walk. */
class TravelModeIconView(
    context: Context,
    private val mode: Int,
    private val dp: (Int) -> Int,
) : View(context) {
    private var tintColor = Palette.MUTED
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()

    fun setTint(color: Int) {
        if (tintColor == color) return
        tintColor = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w * 0.5f
        val cy = h * 0.5f
        fillPaint.color = tintColor
        strokePaint.color = tintColor
        strokePaint.strokeWidth = dp(2).toFloat().coerceAtLeast(2.2f)

        when (mode) {
            Prefs.TRAVEL_CAR -> {
                // Sleek car silhouette
                val rw = w * 0.34f
                val rh = h * 0.24f
                path.reset()
                path.moveTo(cx - rw * 0.72f, cy - rh * 0.2f)
                path.lineTo(cx - rw * 0.45f, cy - rh)
                path.lineTo(cx + rw * 0.45f, cy - rh)
                path.lineTo(cx + rw * 0.72f, cy - rh * 0.2f)
                path.lineTo(cx + rw, cy - rh * 0.05f)
                path.lineTo(cx + rw, cy + rh * 0.65f)
                path.lineTo(cx - rw, cy + rh * 0.65f)
                path.lineTo(cx - rw, cy - rh * 0.05f)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(cx - rw * 0.55f, cy + rh * 0.78f, dp(2).toFloat(), fillPaint)
                canvas.drawCircle(cx + rw * 0.55f, cy + rh * 0.78f, dp(2).toFloat(), fillPaint)
            }
            Prefs.TRAVEL_WALK -> {
                // Crisp walker silhouette
                canvas.drawCircle(cx + dp(1), cy - h * 0.26f, dp(2).toFloat().coerceAtLeast(2.5f), fillPaint)
                path.reset()
                path.moveTo(cx, cy - h * 0.14f)
                path.lineTo(cx - dp(1), cy + h * 0.08f)
                path.lineTo(cx - dp(4), cy + h * 0.32f)
                path.moveTo(cx - dp(1), cy + h * 0.06f)
                path.lineTo(cx + dp(4), cy + h * 0.32f)
                path.moveTo(cx - dp(5), cy + h * 0.02f)
                path.lineTo(cx, cy - h * 0.10f)
                path.lineTo(cx + dp(5), cy + h * 0.02f)
                canvas.drawPath(path, strokePaint)
            }
            else -> {
                // Sport scooter / motorcycle profile
                val wheelR = dp(3).toFloat().coerceAtLeast(3.2f)
                canvas.drawCircle(cx - w * 0.24f, cy + h * 0.18f, wheelR, strokePaint)
                canvas.drawCircle(cx + w * 0.24f, cy + h * 0.18f, wheelR, strokePaint)
                path.reset()
                path.moveTo(cx - w * 0.24f, cy + h * 0.14f)
                path.lineTo(cx - w * 0.10f, cy - h * 0.02f)
                path.lineTo(cx + w * 0.12f, cy - h * 0.02f)
                path.lineTo(cx + w * 0.24f, cy + h * 0.14f)
                path.moveTo(cx + w * 0.10f, cy - h * 0.22f)
                path.lineTo(cx + w * 0.16f, cy - h * 0.02f)
                canvas.drawPath(path, strokePaint)
            }
        }
    }
}

/** Crisp branching route-fork icon button with optional alt count badge. */
class RouteForkButtonView(
    context: Context,
    private val dp: (Int) -> Int,
) : View(context) {
    private var count = 0
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val path = Path()

    fun setCount(n: Int) {
        if (count == n) return
        count = n
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = (minOf(width, height) * 0.5f) - dp(1).toFloat()
        bgPaint.color = Palette.INSET
        borderPaint.color = Palette.BORDER
        borderPaint.strokeWidth = dp(1).toFloat()
        canvas.drawCircle(cx, cy, r, bgPaint)
        canvas.drawCircle(cx, cy, r, borderPaint)

        linePaint.color = Palette.ACCENT_SOFT
        linePaint.strokeWidth = dp(2).toFloat()
        path.reset()
        // Stem from bottom splitting left and right
        path.moveTo(cx, cy + dp(7))
        path.lineTo(cx, cy + dp(1))
        path.lineTo(cx - dp(5), cy - dp(5))
        path.moveTo(cx, cy + dp(1))
        path.lineTo(cx + dp(5), cy - dp(5))
        // Arrowheads
        path.moveTo(cx - dp(7), cy - dp(2))
        path.lineTo(cx - dp(5), cy - dp(5))
        path.lineTo(cx - dp(2), cy - dp(5))
        path.moveTo(cx + dp(2), cy - dp(5))
        path.lineTo(cx + dp(5), cy - dp(5))
        path.lineTo(cx + dp(7), cy - dp(2))
        canvas.drawPath(path, linePaint)

        if (count >= 2) {
            val bx = width - dp(7).toFloat()
            val by = dp(7).toFloat()
            badgePaint.color = Palette.ACCENT
            canvas.drawCircle(bx, by, dp(6).toFloat(), badgePaint)
            badgeText.color = Palette.ON_ACCENT
            badgeText.textSize = dp(8).toFloat()
            val fm = badgeText.fontMetrics
            canvas.drawText(count.toString(), bx, by - (fm.ascent + fm.descent) * 0.5f, badgeText)
        }
    }
}

/** Google-Maps style bottom-bar mode selector (Car / Bike / Walk icon + duration + active underline). */
class TravelModeTabBar(
    ui: Ui,
    private val onPick: (Int) -> Unit,
) : LinearLayout(ui.ctx) {

    private data class TabItem(
        val mode: Int,
        val box: LinearLayout,
        val icon: TravelModeIconView,
        val durLabel: TextView,
        val underline: View,
    )

    private val items: List<TabItem>

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val order = listOf(Prefs.TRAVEL_CAR, Prefs.TRAVEL_BIKE, Prefs.TRAVEL_WALK)
        items = order.map { m ->
            val icon = TravelModeIconView(ui.ctx, m, ui::dp)
            val dur = ui.text(defaultLabel(m), 12f, Palette.MUTED, Ui.Weight.BOLD).apply {
                isSingleLine = true
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val underline = View(ui.ctx)
            val row = LinearLayout(ui.ctx).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER
                addView(icon, LayoutParams(ui.dp(18), ui.dp(18)).apply { marginEnd = ui.dp(5) })
                addView(dur)
            }
            val box = LinearLayout(ui.ctx).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                setPadding(ui.dp(4), ui.dp(5), ui.dp(4), ui.dp(2))
                isClickable = true
                isFocusable = true
                addView(row, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(underline, LayoutParams(ui.dp(44), ui.dp(2)).apply { topMargin = ui.dp(5) })
                setOnClickListener { onPick(m) }
            }
            addView(box, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            TabItem(m, box, icon, dur, underline)
        }
    }

    fun update(activeMode: Int, distanceMeters: Int?, activeDurationSec: Int?) {
        for (it in items) {
            val selected = it.mode == activeMode
            val color = if (selected) Palette.ACCENT_SOFT else Palette.MUTED
            it.icon.setTint(color)
            it.durLabel.setTextColor(color)
            it.underline.visibility = if (selected) View.VISIBLE else View.INVISIBLE
            it.underline.setBackgroundColor(Palette.ACCENT_SOFT)

            val durText = when {
                selected && activeDurationSec != null && activeDurationSec > 0 ->
                    RouteNavigator.formatDuration(activeDurationSec)
                distanceMeters != null && distanceMeters > 0 -> {
                    val speedKmh = when (it.mode) {
                        Prefs.TRAVEL_CAR -> 34.0
                        Prefs.TRAVEL_WALK -> 5.0
                        else -> 28.0
                    }
                    val estSec = ((distanceMeters / 1000.0) / speedKmh * 3600.0).toInt().coerceAtLeast(60)
                    RouteNavigator.formatDuration(estSec)
                }
                else -> defaultLabel(it.mode)
            }
            it.durLabel.text = durText
        }
    }

    private fun defaultLabel(mode: Int): String = when (mode) {
        Prefs.TRAVEL_CAR -> "Car"
        Prefs.TRAVEL_WALK -> "Walk"
        else -> "Bike"
    }
}

fun clipRoundedView(view: View, radiusPx: Float) {
    view.outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(v: View, outline: Outline) {
            outline.setRoundRect(0, 0, v.width, v.height, radiusPx)
        }
    }
    view.clipToOutline = true
}

/** Animated Google-Maps-style Infinity (Figure-8) phone calibration visualizer. */
class Figure8CalibrationView(
    context: Context,
    private val dp: (Int) -> Int,
) : View(context) {
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val phoneFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val phoneStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val figPath = Path()
    private var phase = 0f
    private var highAccuracy = false
    private val anim = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
        duration = 2_400L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    fun setCalibrated(isHigh: Boolean) {
        if (highAccuracy == isHigh) return
        highAccuracy = isHigh
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!anim.isStarted) anim.start()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(126))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w * 0.5f
        val cy = h * 0.5f
        val ax = (w * 0.34f).coerceAtMost(dp(115).toFloat())
        val ay = h * 0.30f

        figPath.reset()
        val steps = 72
        for (i in 0..steps) {
            val t = (i.toFloat() / steps) * (Math.PI * 2.0).toFloat()
            val x = cx + ax * kotlin.math.sin(t)
            val y = cy + ay * kotlin.math.sin(2f * t) * 0.85f
            if (i == 0) figPath.moveTo(x, y) else figPath.lineTo(x, y)
        }

        trackPaint.color = Palette.TRACK
        trackPaint.strokeWidth = dp(5).toFloat()
        canvas.drawPath(figPath, trackPaint)

        activePaint.color = if (highAccuracy) 0xFF4ADE80.toInt() else Palette.ACCENT_MID
        activePaint.strokeWidth = dp(3).toFloat()
        canvas.drawPath(figPath, activePaint)

        val px = cx + ax * kotlin.math.sin(phase)
        val py = cy + ay * kotlin.math.sin(2f * phase) * 0.85f
        val tiltDeg = 28f * kotlin.math.cos(phase)

        canvas.save()
        canvas.translate(px, py)
        canvas.rotate(tiltDeg)
        val pw = dp(18).toFloat()
        val ph = dp(30).toFloat()
        val phoneRect = RectF(-pw / 2f, -ph / 2f, pw / 2f, ph / 2f)
        phoneFillPaint.color = Palette.SHEET
        phoneStrokePaint.color = if (highAccuracy) 0xFF4ADE80.toInt() else Palette.ACCENT_SOFT
        phoneStrokePaint.strokeWidth = dp(2).toFloat()
        canvas.drawRoundRect(phoneRect, dp(4).toFloat(), dp(4).toFloat(), phoneFillPaint)
        canvas.drawRoundRect(phoneRect, dp(4).toFloat(), dp(4).toFloat(), phoneStrokePaint)
        phoneFillPaint.color = if (highAccuracy) 0xFF4ADE80.toInt() else Palette.ACCENT
        canvas.drawCircle(0f, -ph * 0.25f, dp(2).toFloat(), phoneFillPaint)
        canvas.restore()
    }
}
