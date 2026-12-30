package com.mayureshraval.accessnav.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import java.util.WeakHashMap
import kotlin.math.min

internal enum class PanelRole { SCREEN, HEADER, CARD, ROW, INPUT, BUTTON, SELECTED, ICON, NAVIGATION, INSTRUMENT, DIALOG }

/** Only the foreground screen can request simplified artwork. Retained backgrounds invalidate on mode changes. */
internal object ThemeDecor {
    var design: VisualTheme? = null
        private set
    private var savedIntensity = 1
    private var enabled = true
    private var riding = false
    private val surfaces = WeakHashMap<ThemePanelDrawable, Unit>()

    fun configure(style: VisualTheme?, intensity: Int, decorative: Boolean) {
        design = style
        savedIntensity = intensity.coerceIn(0, 2)
        enabled = decorative
        riding = false
    }

    internal fun decorationLevel(enabled: Boolean, intensity: Int, riding: Boolean): Int =
        if (!enabled) 0 else if (riding) 1 else intensity.coerceIn(0, 2) + 1

    fun setRiding(active: Boolean) {
        if (riding == active) return
        riding = active
        invalidateSurfaces()
    }

    fun setDecorationOptions(intensity: Int, decorative: Boolean) {
        savedIntensity = intensity.coerceIn(0, 2)
        enabled = decorative
        invalidateSurfaces()
    }

    private fun invalidateSurfaces() {
        surfaces.keys.toList().forEach(Drawable::invalidateSelf)
    }

    fun drawable(
        density: Float, fill: Int, radius: Float, border: Int?,
        role: PanelRole, gradientEnd: Int? = null, preview: VisualTheme? = null,
    ): Drawable? {
        val style = preview ?: design ?: return null
        val light = Palette.isLight
        val colors = if (preview != null && preview != design) preview.accentFor(Palette.currentMode, light)
            else intArrayOf(Palette.ACCENT, Palette.ACCENT_MID, Palette.ACCENT_END)
        val accents = if (light && style == VisualTheme.K_DESIGN && Palette.currentMode != Palette.Mode.CRIMSON) {
            intArrayOf(colors[0], 0xFFD03971.toInt(), colors[2])
        } else colors
        return ThemePanelDrawable(style, density, role, fill, radius, border, accents,
            foreground = Palette.TEXT, light = light, gradientEnd = gradientEnd,
            level = { decorationLevel(enabled, savedIntensity, riding) }).also { surfaces[it] = Unit }
    }
}

private class ThemePanelDrawable(
    private val style: VisualTheme,
    private val density: Float,
    private val role: PanelRole,
    private val fill: Int,
    private val radiusDp: Float,
    private val border: Int?,
    private val accents: IntArray,
    private val foreground: Int,
    private val light: Boolean,
    private val gradientEnd: Int?,
    private val level: () -> Int,
) : Drawable() {
    private val face = Path()
    private val outline = Path()
    private val rim = Path()
    private val motif = Path()
    private val detail = Path()
    private val dots = Path()
    private val glints = Path()
    private val box = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var surfaceShader: Shader? = null
    private var chromeShader: Shader? = null
    private var drawableAlpha = 255
    private var radius = 0f

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        box.set(bounds)
        face.reset()
        val w = box.width()
        val h = box.height()
        if (w <= 0 || h <= 0) return
        val l = box.left
        val t = box.top
        val r = box.right
        val b = box.bottom
        radius = min(radiusDp * density * style.cornerScale, min(w, h) / 2)
        val cut = style == VisualTheme.Y2K_FUTURISM || style == VisualTheme.HALFTONE
        outline.reset()
        rim.reset()
        motif.reset()
        detail.reset()
        dots.reset()
        glints.reset()
        if (cut && radius > 1) {
            face.moveTo(l + radius, t)
            face.lineTo(r - radius, t)
            face.lineTo(r, t + radius)
            face.lineTo(r, b - radius)
            face.lineTo(r - radius, b)
            face.lineTo(l + radius, b)
            face.lineTo(l, b - radius)
            face.lineTo(l, t + radius)
            face.close()
        } else face.addRoundRect(box, radius, radius, Path.Direction.CW)

        outline.set(face)
        val upper = if (role == PanelRole.NAVIGATION || role == PanelRole.HEADER || role == PanelRole.SELECTED) .55f else .73f
        val span = min(w * if (role == PanelRole.ICON) .95f else upper, density * if (role == PanelRole.SCREEN) 280 else 220)
        val height = min(h, density * if (role == PanelRole.SCREEN) 238 else 155)
        val top = if (role == PanelRole.SCREEN || role == PanelRole.HEADER || role == PanelRole.NAVIGATION) t else b - height
        val end = top + height
        val x = r - span

        // A short leading rim makes headers, navigation and selected controls recognisable in every colour mode.
        val rimY = t + maxOf(density, h * if (role == PanelRole.HEADER) .16f else .06f)
        rim.moveTo(l + radius + 2 * density, rimY)
        rim.lineTo(l + radius + min(w * .20f, 76 * density), rimY)
        when (style) {
            VisualTheme.Y2K_FUTURISM -> {
                motif.moveTo(x - span * .25f, end)
                motif.cubicTo(x + span * .78f, end - height * .89f, r - span * .45f, top + height * .50f,
                    r + span * .18f, top - height * .18f)
                detail.moveTo(x + span * .38f, end)
                detail.cubicTo(x + span * .18f, top + height * .29f, r - span * .35f, end, r, top)
                glints.moveTo(r - span * .45f, top + height * .23f)
                glints.lineTo(r - 4 * density, top + height * .23f)
                chromeShader = LinearGradient(x, end, r, top, intArrayOf(
                    Accents.withAlpha(accents[0], 10), Accents.withAlpha(foreground, 78),
                    Accents.withAlpha(accents[1], 16), Accents.withAlpha(foreground, 93),
                    Accents.withAlpha(accents[0], 15),
                ), null, Shader.TileMode.CLAMP)
            }
            VisualTheme.K_DESIGN -> {
                val mid = top + height * .48f
                motif.moveTo(x, end)
                motif.lineTo(x + span * .35f, mid)
                motif.lineTo(x + span * .71f, mid)
                motif.lineTo(r, top + height * .10f)
                for ((cx, cy) in listOf(x + span * .35f to mid, x + span * .71f to mid,
                    r - span * .17f to top + height * .82f)) {
                    detail.addCircle(cx, cy, min(height * .19f, span * .13f), Path.Direction.CW)
                }
                dotField(x + span * .25f, top, span * .72f, height)
            }
            VisualTheme.HALFTONE -> {
                motif.moveTo(x - span * .25f, end)
                motif.lineTo(x + span * .69f, top)
                motif.lineTo(x + span * .95f, top)
                motif.lineTo(x + span * .04f, end)
                motif.close()
                detail.moveTo(x + span * .17f, end)
                detail.lineTo(r + span * .08f, top)
                dotField(x + span * .35f, top + height * .05f, span * .63f, height * .92f, role == PanelRole.SCREEN)
                if (role == PanelRole.SCREEN) {
                    val cx = x + span * .66f
                    val cy = top + height * .48f
                    val rr = min(span, height) * .28f
                    glints.addCircle(cx, cy, rr, Path.Direction.CW)
                    glints.addCircle(cx, cy, rr * .73f, Path.Direction.CW)
                    for (i in 0..7) {
                        val a = i * Math.PI / 4
                        glints.moveTo(cx, cy)
                        glints.lineTo(cx + rr * .72f * kotlin.math.cos(a).toFloat(), cy + rr * .72f * kotlin.math.sin(a).toFloat())
                    }
                }
            }
            VisualTheme.HYPERBLOOM -> {
                motif.moveTo(x, end + height * .11f)
                motif.cubicTo(x + span * .15f, top + height * .29f, x + span * .46f, top + height * .94f, x + span * .63f, top + height * .41f)
                motif.cubicTo(x + span * .74f, top + height * .07f, r, top + height * .50f, r + span * .13f, top)
                detail.moveTo(x + span * .27f, end)
                detail.cubicTo(x + span * .61f, top + height * .56f, r, end, r, top + height * .22f)
                sparkle(r - span * .21f, top + height * .29f, min(height, span) * .15f)
                sparkle(r - span * .40f, top + height * .14f, min(height, span) * .06f)
                chromeShader = LinearGradient(x, end, r, top, intArrayOf(
                    Accents.withAlpha(accents[1], 24), Accents.withAlpha(accents[0], 80),
                    Accents.withAlpha(accents[2], 80)), null, Shader.TileMode.CLAMP)
            }
            VisualTheme.NEO_SWISS -> {
                val cx = r - span * .19f
                val cy = top + height * .58f
                motif.addCircle(cx, cy, min(height, span) * .31f, Path.Direction.CW)
                detail.moveTo(x + span * .27f, end)
                detail.lineTo(r - span * .05f, top)
                val step = 15 * density
                var gx = x + span * .34f
                while (gx < r) { glints.moveTo(gx, top); glints.lineTo(gx, end); gx += step }
                var gy = top
                while (gy < end) { glints.moveTo(x + span * .34f, gy); glints.lineTo(r, gy); gy += step }
            }
        }

        val glossy = style == VisualTheme.Y2K_FUTURISM || style == VisualTheme.HYPERBLOOM
        surfaceShader = when {
            gradientEnd != null && style != VisualTheme.NEO_SWISS ->
                LinearGradient(l, t, r, b, fill, gradientEnd, Shader.TileMode.CLAMP)
            glossy && role != PanelRole.ROW && role != PanelRole.BUTTON && Color.alpha(fill) > 170 && fill != Color.BLACK ->
                LinearGradient(l, t, r, b, fill,
                    Accents.blend(fill, if (light) foreground else accents[2], if (light) .035f else .09f), Shader.TileMode.CLAMP)
            else -> null
        }
    }

    private fun dotField(x: Float, y: Float, width: Float, height: Float, ring: Boolean = false) {
        val step = maxOf(density * 5, width / 24, height / 17)
        var px = x
        while (px <= x + width) {
            var py = y
            while (py <= y + height) {
                val u = (px - x) / width
                val v = (py - y) / height
                val distance = kotlin.math.hypot(u - .50f, v - .53f)
                val weight = if (ring) (1 - kotlin.math.abs(distance - .31f) * 8).coerceIn(0f, 1f)
                    else ((u * .74f + v * .26f) * .62f + .18f)
                val dot = density * 1.30f * weight
                if (dot > density * .25f) dots.addCircle(px, py, dot, Path.Direction.CW)
                py += step
            }
            px += step
        }
    }

    private fun sparkle(x: Float, y: Float, r: Float) {
        glints.moveTo(x, y - r)
        glints.lineTo(x + r * .22f, y - r * .22f)
        glints.lineTo(x + r, y)
        glints.lineTo(x + r * .22f, y + r * .22f)
        glints.lineTo(x, y + r)
        glints.lineTo(x - r * .22f, y + r * .22f)
        glints.lineTo(x - r, y)
        glints.lineTo(x - r * .22f, y - r * .22f)
        glints.close()
    }

    override fun draw(canvas: Canvas) {
        val intensity = level()
        paint.style = Paint.Style.FILL
        paint.color = fill
        paint.alpha = Color.alpha(fill) * drawableAlpha / 255
        paint.shader = if (intensity > 1 || gradientEnd != null) surfaceShader else null
        if (paint.shader != null) paint.alpha = drawableAlpha
        canvas.drawPath(face, paint)
        paint.shader = null

        if (intensity > 0) {
            val lightLimit = if (light) .69f else 1f
            val strength = (when (intensity) { 1 -> .32f; 2 -> .67f; else -> 1f }) * lightLimit
            canvas.save()
            canvas.clipPath(face)
            val small = when (role) {
                PanelRole.ROW, PanelRole.INPUT, PanelRole.ICON, PanelRole.BUTTON, PanelRole.SELECTED -> true
                else -> false
            }
            val gain = if (small) .66f else 1f
            val amount = strength * gain
            if (intensity > 1) {
                when (style) {
                    VisualTheme.Y2K_FUTURISM, VisualTheme.HYPERBLOOM -> {
                        paint.style = Paint.Style.STROKE
                        paint.strokeCap = Paint.Cap.ROUND
                        paint.strokeWidth = density * if (small) 9 else 19
                        paint.shader = chromeShader
                        paint.alpha = (amount * drawableAlpha).toInt()
                        canvas.drawPath(motif, paint)
                        paint.shader = null
                        path(canvas, detail, accents[2], 52 * amount, 2.1f)
                    }
                    VisualTheme.K_DESIGN -> {
                        path(canvas, dots, accents[0], 39 * amount)
                        path(canvas, motif, accents[0], 88 * amount, if (small) 3f else 5f)
                        path(canvas, detail, accents[1], 105 * amount)
                    }
                    VisualTheme.HALFTONE -> {
                        path(canvas, motif, accents[0], 84 * amount)
                        path(canvas, detail, accents[1], 75 * amount, 1.15f)
                        path(canvas, dots, accents[0], 121 * amount)
                    }
                    VisualTheme.NEO_SWISS -> {
                        path(canvas, motif, accents[0], 45 * amount)
                        path(canvas, detail, accents[0], 123 * amount, if (small) 3f else 7f)
                    }
                }
                if (intensity >= 2) path(canvas, glints, foreground, 51 * amount,
                    if (style == VisualTheme.HYPERBLOOM) 0f else 1f)
            }
            if (role == PanelRole.HEADER || role == PanelRole.NAVIGATION || role == PanelRole.INSTRUMENT || role == PanelRole.SELECTED) {
                path(canvas, rim, accents[0], 150 * strength, 1.7f)
            }
            canvas.restore()
        }

        border?.takeIf { Color.alpha(it) > 0 }?.let {
            val edge = if (intensity == 0 || role == PanelRole.BUTTON) it else
                Accents.blend(it, Accents.withAlpha(foreground, if (light) 64 else 104), if (intensity == 1) .19f else .43f)
            canvas.save()
            canvas.clipPath(face)
            path(canvas, outline, edge, Color.alpha(edge).toFloat(), 1.8f)
            canvas.restore()
        }
    }

    private fun path(canvas: Canvas, path: Path, color: Int, alpha: Float, strokeDp: Float = 0f) {
        paint.style = if (strokeDp > 0) Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth = density * strokeDp
        paint.color = color
        paint.alpha = (alpha * drawableAlpha / 255).toInt().coerceIn(0, 255)
        canvas.drawPath(path, paint)
    }

    override fun getOutline(outline: Outline) {
        @Suppress("DEPRECATION")
        if (!face.isEmpty) outline.setConvexPath(face)
    }

    override fun setAlpha(alpha: Int) { drawableAlpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Legacy Drawable opacity")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
