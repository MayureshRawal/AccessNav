package com.mayureshraval.accessnav.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.min
import kotlin.math.roundToInt

/** Fonts for the live dash panel; system fonts, so nothing extra is bundled. */
object DashFonts {
    val numbers: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
}

private fun Context.dpf(v: Float) = v * resources.displayMetrics.density

private fun strokePaint(width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeWidth = width
    strokeCap = Paint.Cap.ROUND
}

private fun withAlpha(color: Int, alpha: Float) =
    Color.argb((Color.alpha(color) * alpha).roundToInt(), Color.red(color), Color.green(color), Color.blue(color))

/**
 * Speedometer: a 270° arc that fills through the three accent colours, with a
 * soft glow, and the speed in large digits. Null speed shows "--".
 */
class SpeedGaugeView(ctx: Context) : View(ctx) {

    private val stroke = ctx.dpf(10f)
    private val track = strokePaint(stroke)
    private val arc = strokePaint(stroke)
    private val glow = strokePaint(stroke).apply { maskFilter = BlurMaskFilter(ctx.dpf(7f), BlurMaskFilter.Blur.NORMAL) }
    private val digits = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = DashFonts.numbers }
    private val unit = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val oval = RectF()

    private var shown = 0f
    private var speed: Int? = null
    private var animator: ValueAnimator? = null

    /** Top of the scale, km/h. */
    var max = 160f

    init {
        // Blur needs software drawing on older Android versions.
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    }

    fun setSpeed(kmh: Int?) {
        speed = kmh
        val target = (kmh ?: 0).toFloat()
        animator?.cancel()
        animator = ValueAnimator.ofFloat(shown, target).apply {
            duration = 450
            interpolator = DecelerateInterpolator()
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
        contentDescription = if (kmh == null) "Speed unknown" else "$kmh km/h"
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val size = min(w, h).toFloat()
        val pad = stroke + context.dpf(8f)
        val left = (w - size) / 2 + pad
        val top = (h - size) / 2 + pad
        oval.set(left, top, left + size - 2 * pad, top + size - 2 * pad)
        val shader = LinearGradient(
            oval.left, oval.bottom, oval.right, oval.top,
            intArrayOf(Palette.ACCENT, Palette.ACCENT_MID, Palette.ACCENT_END),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP,
        )
        arc.shader = shader
        glow.shader = shader
    }

    override fun onDraw(canvas: Canvas) {
        track.color = Palette.TRACK
        canvas.drawArc(oval, 135f, 270f, false, track)
        val sweep = 270f * (shown / max).coerceIn(0f, 1f)
        if (sweep > 0.5f) {
            glow.alpha = 150
            if (!Palette.isLight) canvas.drawArc(oval, 135f, sweep, false, glow)
            canvas.drawArc(oval, 135f, sweep, false, arc)
        }
        val cx = oval.centerX()
        val cy = oval.centerY()
        digits.color = Palette.TEXT
        digits.textSize = oval.height() * 0.40f
        canvas.drawText(if (speed == null) "--" else shown.roundToInt().toString(), cx, cy + digits.textSize * 0.33f, digits)
        unit.color = Palette.MUTED
        unit.textSize = oval.height() * 0.085f
        canvas.drawText("km/h", cx, cy + digits.textSize * 0.33f + unit.textSize * 2f, unit)
    }
}

/**
 * The next turn: its arrow in a frosted circle, ringed by the distance to
 * the turn. The ring is full at 500 m or more and empties as the turn gets
 * closer, the same scale as the bar on the dash.
 */
class TurnRingView(ctx: Context) : View(ctx) {

    private val stroke = ctx.dpf(5f)
    private val track = strokePaint(stroke)
    private val ring = strokePaint(stroke)
    private val glow = strokePaint(stroke).apply { maskFilter = BlurMaskFilter(ctx.dpf(4f), BlurMaskFilter.Blur.NORMAL) }
    private val inner = Paint(Paint.ANTI_ALIAS_FLAG)
    private val innerEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(1f) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()

    private var art: TurnArt.Art? = null
    private var shown = 0f
    private var animator: ValueAnimator? = null

    init {
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    }

    /** [art] null when there is no route. */
    fun set(art: TurnArt.Art?, metersToTurn: Double?) {
        this.art = art
        val target = if (art == null || metersToTurn == null) 0f else (metersToTurn / 500.0).toFloat().coerceIn(0f, 1f)
        animator?.cancel()
        animator = ValueAnimator.ofFloat(shown, target).apply {
            duration = 400
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
        alpha = if (art == null) 0.35f else 1f
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val size = min(w, h).toFloat()
        val pad = stroke / 2 + context.dpf(3f)
        val left = (w - size) / 2 + pad
        val top = (h - size) / 2 + pad
        oval.set(left, top, left + size - 2 * pad, top + size - 2 * pad)
        val shader = LinearGradient(
            oval.left, oval.top, oval.right, oval.bottom,
            Palette.ACCENT_MID, Palette.ACCENT, Shader.TileMode.CLAMP,
        )
        ring.shader = shader
        glow.shader = shader
    }

    override fun onDraw(canvas: Canvas) {
        track.color = Palette.TRACK
        canvas.drawOval(oval, track)
        val sweep = 360f * shown
        if (sweep > 0.5f) {
            glow.alpha = 150
            if (!Palette.isLight) canvas.drawArc(oval, -90f, sweep, false, glow)
            canvas.drawArc(oval, -90f, sweep, false, ring)
        }
        val cx = oval.centerX()
        val cy = oval.centerY()
        val r = oval.width() / 2 - stroke * 1.5f
        inner.color = Palette.GLASS
        innerEdge.color = Palette.GLASS_BORDER
        canvas.drawCircle(cx, cy, r, inner)
        canvas.drawCircle(cx, cy, r, innerEdge)

        val a = art
        if (a == null) {
            dot.color = Palette.MUTED
            canvas.drawCircle(cx, cy, context.dpf(4f), dot)
            return
        }
        val half = r * 0.62f
        if (a.shape != TurnArt.Shape.DRAWABLE) {
            if (a.shape == TurnArt.Shape.ROUNDABOUT) {
                drawRoundabout(canvas, cx, cy, half, a)
            } else {
                drawAccessShape(canvas, cx, cy, half, a)
            }
            return
        }
        val d = context.getDrawable(a.res)?.mutate() ?: return
        d.setTint(Palette.TEXT)
        val halfPx = half.roundToInt()
        d.setBounds((cx - halfPx).roundToInt(), (cy - halfPx).roundToInt(), (cx + halfPx).roundToInt(), (cy + halfPx).roundToInt())
        canvas.save()
        canvas.rotate(a.rotation, cx, cy)
        if (a.mirrored) canvas.scale(-1f, 1f, cx, cy)
        d.draw(canvas)
        canvas.restore()
    }

    private fun drawArrowHead(canvas: Canvas, x: Float, y: Float, angleRad: Double, headLen: Float, paint: Paint) {
        val w1 = angleRad + Math.toRadians(142.0)
        val w2 = angleRad - Math.toRadians(142.0)
        canvas.drawLine(x, y, x + headLen * Math.cos(w1).toFloat(), y + headLen * Math.sin(w1).toFloat(), paint)
        canvas.drawLine(x, y, x + headLen * Math.cos(w2).toFloat(), y + headLen * Math.sin(w2).toFloat(), paint)
    }

    /** Crisp vector shapes matching the Suzuki Access 125 LCD dot-matrix icons. */
    private fun drawAccessShape(canvas: Canvas, cx: Float, cy: Float, half: Float, a: TurnArt.Art) {
        val s = half * 0.88f
        val strokeW = maxOf(context.dpf(2.4f), half * 0.15f)
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = withAlpha(Palette.TEXT, 0.30f)
        }
        val activePaint = Paint(basePaint).apply { color = Palette.TEXT }
        val headLen = half * 0.34f
        canvas.save()
        canvas.translate(cx, cy)
        if (a.mirrored) canvas.scale(-1f, 1f)
        when (a.shape) {
            TurnArt.Shape.SHARP -> {
                // Tall stem going up, cutting sharply 135 deg down-right (mirror = Sharp Left).
                val p = android.graphics.Path().apply {
                    moveTo(-0.46f * s, 0.85f * s)
                    lineTo(-0.46f * s, -0.78f * s)
                    lineTo(0.68f * s, 0.36f * s)
                }
                canvas.drawPath(p, activePaint)
                drawArrowHead(canvas, 0.68f * s, 0.36f * s, Math.toRadians(45.0), headLen, activePaint)
            }
            TurnArt.Shape.RAMP -> {
                // Adjacent straight vertical lane + continuing main road + 45 deg off-ramp branch.
                canvas.drawLine(-0.56f * s, 0.86f * s, -0.56f * s, -0.84f * s, basePaint)
                canvas.drawLine(-0.14f * s, 0.86f * s, -0.14f * s, -0.84f * s, basePaint)
                val p = android.graphics.Path().apply {
                    moveTo(-0.14f * s, 0.86f * s)
                    lineTo(-0.14f * s, 0.22f * s)
                    quadTo(-0.14f * s, -0.02f * s, 0.08f * s, -0.22f * s)
                    lineTo(0.68f * s, -0.68f * s)
                }
                canvas.drawPath(p, activePaint)
                drawArrowHead(canvas, 0.68f * s, -0.68f * s, Math.toRadians(-38.0), headLen, activePaint)
            }
            TurnArt.Shape.BRANCH -> {
                // Continuous vertical road with a 90 deg side branch mid-trunk.
                canvas.drawLine(-0.34f * s, 0.86f * s, -0.34f * s, -0.84f * s, basePaint)
                val p = android.graphics.Path().apply {
                    moveTo(-0.34f * s, 0.86f * s)
                    lineTo(-0.34f * s, 0.16f * s)
                    quadTo(-0.34f * s, -0.04f * s, -0.12f * s, -0.04f * s)
                    lineTo(0.76f * s, -0.04f * s)
                }
                canvas.drawPath(p, activePaint)
                drawArrowHead(canvas, 0.76f * s, -0.04f * s, 0.0, headLen, activePaint)
            }
            TurnArt.Shape.END_OF_ROAD -> {
                // T-junction: flat horizontal cap extending opposite side, turning 90 deg to exit.
                canvas.drawLine(-0.72f * s, -0.44f * s, -0.16f * s, -0.44f * s, basePaint)
                val p = android.graphics.Path().apply {
                    moveTo(-0.16f * s, 0.86f * s)
                    lineTo(-0.16f * s, -0.22f * s)
                    quadTo(-0.16f * s, -0.44f * s, 0.08f * s, -0.44f * s)
                    lineTo(0.76f * s, -0.44f * s)
                }
                canvas.drawPath(p, activePaint)
                drawArrowHead(canvas, 0.76f * s, -0.44f * s, 0.0, headLen, activePaint)
            }
            TurnArt.Shape.KEEP -> {
                // Continuing vertical road + angled split arrow (Keep Right; mirrored = Keep Left).
                canvas.drawLine(-0.26f * s, 0.86f * s, -0.26f * s, -0.84f * s, basePaint)
                val p = android.graphics.Path().apply {
                    moveTo(-0.26f * s, 0.86f * s)
                    lineTo(-0.26f * s, 0.24f * s)
                    lineTo(0.64f * s, -0.66f * s)
                }
                canvas.drawPath(p, activePaint)
                drawArrowHead(canvas, 0.64f * s, -0.66f * s, Math.toRadians(-45.0), headLen, activePaint)
            }
            TurnArt.Shape.FORK_SHARP -> {
                // Full-height vertical road with sharp 135 deg branch down-right (mirror = Fork Sharp Left).
                canvas.drawLine(-0.46f * s, 0.86f * s, -0.46f * s, -0.84f * s, basePaint)
                val p = android.graphics.Path().apply {
                    moveTo(-0.46f * s, 0.86f * s)
                    lineTo(-0.46f * s, -0.56f * s)
                    lineTo(0.66f * s, 0.44f * s)
                }
                canvas.drawPath(p, activePaint)
                drawArrowHead(canvas, 0.66f * s, 0.44f * s, Math.toRadians(42.0), headLen, activePaint)
            }
            TurnArt.Shape.BEAR -> {
                // Symmetric Y-fork with active branch arrowhead (Bear Right; mirror = Bear Left).
                canvas.drawLine(0f, 0.10f * s, -0.54f * s, -0.46f * s, basePaint)
                val p = android.graphics.Path().apply {
                    moveTo(0f, 0.86f * s)
                    lineTo(0f, 0.10f * s)
                    lineTo(0.58f * s, -0.58f * s)
                }
                canvas.drawPath(p, activePaint)
                drawArrowHead(canvas, 0.58f * s, -0.58f * s, Math.toRadians(-48.0), headLen, activePaint)
            }
            TurnArt.Shape.CONTINUE_STRAIGHT -> {
                // Straight upward arrow crossing horizontal side road bar.
                canvas.drawLine(-0.74f * s, 0.18f * s, 0.74f * s, 0.18f * s, basePaint)
                canvas.drawLine(0f, 0.86f * s, 0f, -0.80f * s, activePaint)
                drawArrowHead(canvas, 0f, -0.80f * s, Math.toRadians(-90.0), headLen, activePaint)
            }
            TurnArt.Shape.CURVE_SHARP -> {
                // Sweeps up and loops tightly to horizontal arrow (Right; mirror = Left).
                val p = android.graphics.Path().apply {
                    moveTo(-0.34f * s, 0.82f * s)
                    cubicTo(-0.72f * s, 0.35f * s, -0.54f * s, -0.78f * s, 0.08f * s, -0.68f * s)
                    lineTo(0.72f * s, -0.34f * s)
                }
                canvas.drawPath(p, activePaint)
                drawArrowHead(canvas, 0.72f * s, -0.34f * s, Math.toRadians(28.0), headLen, activePaint)
            }
            TurnArt.Shape.CURVE -> {
                // S-curve chicane bending right then pointing straight UP (mirror = Curve Left).
                val p = android.graphics.Path().apply {
                    moveTo(-0.42f * s, 0.86f * s)
                    lineTo(-0.24f * s, 0.28f * s)
                    lineTo(0.46f * s, 0.04f * s)
                    lineTo(0.10f * s, -0.78f * s)
                }
                canvas.drawPath(p, activePaint)
                drawArrowHead(canvas, 0.10f * s, -0.78f * s, Math.toRadians(-108.0), headLen, activePaint)
            }
            else -> Unit
        }
        canvas.restore()
    }

    /**
     * Roundabout drawn the way Google Maps does it: the whole ring faint, the
     * road in along the bottom, the arc actually travelled round the ring in
     * full colour, then a filled arrow leaving the ring at the exit.
     *
     * [TurnArt.Art.roundaboutExitDeg] is the angle travelled round the ring
     * from the entry (6 o'clock), clockwise on left-hand-traffic roads.
     * Without an exit angle the ring is drawn with just a direction-of-travel
     * arrowhead, as Maps does when it has no exit to show.
     */
    private fun drawRoundabout(canvas: Canvas, cx: Float, cy: Float, half: Float, a: TurnArt.Art) {
        val u = half * 1.12f
        val strokeW = maxOf(context.dpf(2.6f), u * 0.15f)
        val faint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = withAlpha(Palette.TEXT, 0.28f)
        }
        val bold = Paint(faint).apply { color = Palette.TEXT }
        val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = strokeW * 0.3f
            strokeJoin = Paint.Join.ROUND
            color = Palette.TEXT
        }

        val ringR = u * 0.44f
        val rcx = cx
        val rcy = cy - u * 0.18f
        val ringBox = RectF(rcx - ringR, rcy - ringR, rcx + ringR, rcy + ringR)
        val headLen = u * 0.36f
        val headW = u * 0.40f

        canvas.drawOval(ringBox, faint)
        // Road in from the bottom, meeting the ring at 6 o'clock.
        canvas.drawLine(cx, cy + u * 0.95f, cx, rcy + ringR, bold)

        val exitDeg = a.roundaboutExitDeg
        if (exitDeg == null) {
            // Exit unknown: most of the ring plus an arrowhead showing which way traffic circulates.
            val sweep = if (a.roundaboutClockwise) 225f else -225f
            canvas.drawArc(ringBox, 90f, sweep, false, bold)
            val phi = Math.toRadians((90f + sweep).toDouble())
            val tangent = phi + if (a.roundaboutClockwise) Math.PI / 2 else -Math.PI / 2
            val tx = rcx + ringR * Math.cos(phi).toFloat() + headLen * 0.55f * Math.cos(tangent).toFloat()
            val ty = rcy + ringR * Math.sin(phi).toFloat() + headLen * 0.55f * Math.sin(tangent).toFloat()
            fillArrowHead(canvas, tx, ty, tangent, headLen, headW, solid)
            return
        }

        // Keep the exit arrow clear of the entry road for U-turn style exits.
        val mag = exitDeg.coerceIn(40f, 320f)
        val sweep = if (a.roundaboutClockwise) mag else -mag
        canvas.drawArc(ringBox, 90f, sweep, false, bold)
        val phi = Math.toRadians((90f + sweep).toDouble())
        val cosP = Math.cos(phi).toFloat()
        val sinP = Math.sin(phi).toFloat()
        val tipR = ringR + u * 0.50f
        val baseR = tipR - headLen * 0.8f
        canvas.drawLine(rcx + ringR * cosP, rcy + ringR * sinP, rcx + baseR * cosP, rcy + baseR * sinP, bold)
        fillArrowHead(canvas, rcx + tipR * cosP, rcy + tipR * sinP, phi, headLen, headW, solid)
    }

    private val headPath = Path()

    /** Filled triangle with its point at ([tipX], [tipY]) facing [angleRad]. */
    private fun fillArrowHead(canvas: Canvas, tipX: Float, tipY: Float, angleRad: Double, len: Float, wid: Float, paint: Paint) {
        val dx = Math.cos(angleRad).toFloat()
        val dy = Math.sin(angleRad).toFloat()
        val bx = tipX - len * dx
        val by = tipY - len * dy
        val px = -dy * wid / 2f
        val py = dx * wid / 2f
        headPath.reset()
        headPath.moveTo(tipX, tipY)
        headPath.lineTo(bx + px, by + py)
        headPath.lineTo(bx - px, by - py)
        headPath.close()
        canvas.drawPath(headPath, paint)
    }
}

/**
 * Fuel (or battery) drawn like the dash's fuel gauge: six pieces edge to edge,
 * the first one the E bar (bar 1) and the rest slanted segments. Green with
 * plenty left, orange from 3 bars, red from 2. The E bar is steady while it is
 * just the last bar and pulses red at 0 bars, the reserve, as it blinks on the
 * dash. Battery has no E bar, so all six are segments.
 */
class FuelCellsView(ctx: Context) : View(ctx) {

    private val gap = ctx.dpf(6f)
    private val cellHeight = ctx.dpf(18f)
    private val radius = ctx.dpf(4f)
    private val corner = android.graphics.CornerPathEffect(ctx.dpf(3f))
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { pathEffect = corner }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        pathEffect = corner
        maskFilter = BlurMaskFilter(ctx.dpf(6f), BlurMaskFilter.Blur.NORMAL)
    }
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply { pathEffect = corner }
    private val letter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = DashFonts.numbers
        textSize = ctx.dpf(13f)
    }
    private val path = Path()
    private val rect = RectF()

    private var filled = 0
    private var total = 6
    private var pulse = 1f
    private var pulser: ValueAnimator? = null

    /** The first piece is the E bar; off for battery, which has no reserve bar. */
    var showE = true
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    /** Renders bars along a Red -> Orange -> Yellow -> Lime -> Full Green fuel gradient. */
    var useGradientScale = false
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    init {
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    }

    /** The colour the pieces (and the pump icon) use for this level. */
    val levelColor: Int
        get() = when {
            useGradientScale && total <= 5 -> when {
                filled <= 1 -> 0xFFEF4444.toInt() // Red
                filled == 2 -> 0xFFFB923C.toInt() // Orange-Red
                filled == 3 -> 0xFFFACC15.toInt() // Yellow
                filled == 4 -> 0xFF84CC16.toInt() // Greenish-Yellow
                else -> 0xFF22C55E.toInt()        // Full Green
            }
            total <= 5 && filled <= 1 -> 0xFFFF5A4E.toInt()
            total <= 5 && filled == 2 -> 0xFFFFB547.toInt()
            total <= 5 -> 0xFF4ADE9A.toInt()
            filled <= 2 -> 0xFFFF5A4E.toInt()
            filled == 3 -> 0xFFFFB547.toInt()
            else -> 0xFF4ADE9A.toInt()
        }

    fun set(filled: Int, total: Int) {
        this.filled = filled.coerceIn(0, total)
        this.total = total
        // Fuel pulses only in reserve (0 bars), as the E bar blinks on the dash;
        // battery has no reserve, so it pulses on its last step.
        val low = if (showE) filled == 0 else filled <= 1
        if (low && pulser == null) {
            pulser = ValueAnimator.ofFloat(1f, 0.35f).apply {
                duration = 1_100
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
                start()
            }
        } else if (!low) {
            pulser?.cancel()
            pulser = null
            pulse = 1f
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        pulser?.cancel()
        pulser = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (cellHeight + context.dpf(10f)).roundToInt()
        setMeasuredDimension(View.MeasureSpec.getSize(widthMeasureSpec), h)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val top = (height - cellHeight) / 2
        val bottom = top + cellHeight
        val color = levelColor
        val fuelShader = if (useGradientScale && w > 0f) {
            val stopCols = intArrayOf(
                withAlpha(0xFFEF4444.toInt(), pulse),
                withAlpha(0xFFFB923C.toInt(), pulse),
                withAlpha(0xFFFACC15.toInt(), pulse),
                withAlpha(0xFF84CC16.toInt(), pulse),
                withAlpha(0xFF22C55E.toInt(), pulse),
            )
            LinearGradient(0f, top, w, top, stopCols, floatArrayOf(0f, 0.25f, 0.50f, 0.75f, 1f), Shader.TileMode.CLAMP)
        } else null
        val slotW = (w - gap * (total - 1)) / total
        val slant = cellHeight * 0.25f
        for (i in 0 until total) {
            val left = i * (slotW + gap)
            val isE = showE && i == 0
            // The E bar also shows while the gauge reads 0: that is the reserve blinking.
            val on = i < filled || (isE && filled == 0)
            path.reset()
            if (isE) {
                rect.set(left, top, left + slotW - slant / 2, bottom)
                path.addRoundRect(rect, radius, radius, Path.Direction.CW)
            } else {
                path.moveTo(left, bottom)
                path.lineTo(left + slotW - slant, bottom)
                path.lineTo(left + slotW, top)
                path.lineTo(left + slant, top)
                path.close()
            }
            if (on) {
                val cellGlowColor = if (useGradientScale) {
                    when (i) {
                        0 -> 0xFFEF4444.toInt()
                        1 -> 0xFFFB923C.toInt()
                        2 -> 0xFFFACC15.toInt()
                        3 -> 0xFF84CC16.toInt()
                        else -> 0xFF22C55E.toInt()
                    }
                } else color
                glow.color = withAlpha(cellGlowColor, 0.55f * pulse)
                if (!Palette.isLight) canvas.drawPath(path, glow)
                fill.shader = fuelShader
                fill.color = withAlpha(cellGlowColor, pulse)
                canvas.drawPath(path, fill)
                shine.shader = LinearGradient(0f, top, 0f, top + cellHeight / 2, 0x59FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
                canvas.drawPath(path, shine)
            } else {
                fill.shader = null
                fill.color = Palette.TRACK
                canvas.drawPath(path, fill)
            }
            if (isE) {
                letter.color = if (on) 0xFF0B0B0B.toInt() else Palette.MUTED
                canvas.drawText("E", rect.centerX(), (top + bottom) / 2 - (letter.ascent() + letter.descent()) / 2, letter)
            }
        }
    }
}

/**
 * Engine temperature as a bar running blue (cold), green, amber to red (hot),
 * with a marker at the current reading. The scale is fixed at 20 to 130 °C so
 * the marker means the same thing every ride; it stretches if the engine
 * ever reads hotter.
 */
class EngineHeatView(ctx: Context) : View(ctx) {

    private val barHeight = ctx.dpf(7f)
    private val markerWidth = ctx.dpf(4f)
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val markerGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        maskFilter = BlurMaskFilter(ctx.dpf(5f), BlurMaskFilter.Blur.NORMAL)
    }
    private val chPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = DashFonts.numbers
        textSize = ctx.dpf(11f)
        textAlign = Paint.Align.CENTER
    }
    private val segPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var tempC: Int? = null
    private var barMode = false
    private var barCount = 0

    init {
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    }

    fun set(c: Int?) {
        barMode = false
        tempC = c
        invalidate()
    }

    fun setBars(bars: Int?) {
        barMode = true
        tempC = bars
        barCount = (bars ?: 0).coerceIn(0, 6)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(View.MeasureSpec.getSize(widthMeasureSpec), context.dpf(18f).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val cy = height / 2f
        if (barMode) {
            val edge = context.dpf(14f)
            val gap = context.dpf(4f)
            val segW = (w - edge * 2 - gap * 5) / 6f
            val h = context.dpf(10f)
            val top = cy - h / 2f
            val baseY = cy - (chPaint.ascent() + chPaint.descent()) / 2f
            chPaint.color = COLD
            canvas.drawText("C", edge / 2f, baseY, chPaint)
            chPaint.color = HOT
            canvas.drawText("H", w - edge / 2f, baseY, chPaint)
            for (i in 0 until 6) {
                val left = edge + i * (segW + gap)
                rect.set(left, top, left + segW, top + h)
                val lit = tempC != null && i < barCount
                segPaint.color = if (lit) {
                    when {
                        i <= 1 -> COLD
                        i <= 3 -> NORMAL
                        i == 4 -> WARM
                        else -> HOT
                    }
                } else {
                    Palette.TRACK
                }
                canvas.drawRoundRect(rect, context.dpf(2.5f), context.dpf(2.5f), segPaint)
            }
            return
        }
        rect.set(0f, cy - barHeight / 2, w, cy + barHeight / 2)
        bar.shader = LinearGradient(
            0f, 0f, w, 0f,
            intArrayOf(COLD, NORMAL, NORMAL, WARM, HOT),
            floatArrayOf(0f, 0.38f, 0.7f, 0.82f, 1f),
            Shader.TileMode.CLAMP,
        )
        bar.alpha = if (tempC == null) 70 else 230
        canvas.drawRoundRect(rect, barHeight / 2, barHeight / 2, bar)
        val t = tempC ?: return
        val top = maxOf(SCALE_MAX, t + 5)
        val frac = ((t - SCALE_MIN).toFloat() / (top - SCALE_MIN)).coerceIn(0f, 1f)
        val x = (markerWidth / 2 + frac * (w - markerWidth)).coerceIn(markerWidth / 2, w - markerWidth / 2)
        rect.set(x - markerWidth / 2, 0f, x + markerWidth / 2, height.toFloat())
        if (!Palette.isLight) canvas.drawRoundRect(rect, markerWidth, markerWidth, markerGlow)
        marker.color = if (Palette.isLight) Palette.TEXT else Color.WHITE
        canvas.drawRoundRect(rect, markerWidth / 2, markerWidth / 2, marker)
    }

    companion object {
        private const val SCALE_MIN = 20
        private const val SCALE_MAX = 130
        val COLD = 0xFF5AA9FF.toInt()
        val NORMAL = 0xFF4ADE9A.toInt()
        val WARM = 0xFFFFC966.toInt()
        val HOT = 0xFFFF5A6E.toInt()
    }
}
