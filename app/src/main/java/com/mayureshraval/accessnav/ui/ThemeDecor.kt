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
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import java.util.WeakHashMap
import kotlin.math.min

internal enum class PanelRole {
    SCREEN, HEADER, PROFILE, GROUP, CARD, ROW, INPUT, BUTTON, SELECTED, ICON, NAVIGATION, INSTRUMENT, DIALOG, CHOOSER,
}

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
        role: PanelRole, gradientEnd: Int? = null,
    ): Drawable? {
        val style = design ?: return null
        val light = Palette.isLight
        val colors = intArrayOf(Palette.ACCENT, Palette.ACCENT_MID, Palette.ACCENT_END)
        val accents = if (style == VisualTheme.K_DESIGN &&
            Palette.currentMode != Palette.Mode.CRIMSON && Palette.currentMode != Palette.Mode.FOREST) {
            intArrayOf(colors[0], if (light) 0xFFD23B75.toInt() else 0xFFFF78A8.toInt(), colors[2])
        } else colors
        val panelFill = if (role != PanelRole.SCREEN && Color.alpha(fill) in 4..170 &&
            (fill == Palette.SURFACE || fill == Palette.INSET)) {
            // Opaque faces prevent screen artwork showing through the artwork inside a panel.
            Accents.blend(Palette.BG, fill or Color.BLACK, Color.alpha(fill) / 255f)
        } else fill
        return ThemePanelDrawable(style, density, role, panelFill, radius, border, accents,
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
    private val box = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val kind = role.artworkKind
    private var artwork: PanelArtwork? = null
    private var surfaceShader: Shader? = null
    private var ambientShader: Shader? = null
    private var artworkShader: Shader? = null
    private var drawableAlpha = 255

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
        val radius = min(radiusDp * density * style.cornerScale, min(w, h) / 2)
        val cut = when (style) {
            VisualTheme.Y2K_FUTURISM, VisualTheme.MECH_ARMOR -> role == PanelRole.HEADER || role == PanelRole.INSTRUMENT
            VisualTheme.HALFTONE, VisualTheme.NEON_CLAW -> role == PanelRole.PROFILE || role == PanelRole.INSTRUMENT
            else -> false
        }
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

        artwork = when (kind) {
            PanelArtworkKind.BARE, PanelArtworkKind.AMBIENT, PanelArtworkKind.KEYLINE -> null
            else -> PanelArtwork(style, kind, w / density, h / density)
        }
        val glossy = style == VisualTheme.Y2K_FUTURISM || style == VisualTheme.HYPERBLOOM
        surfaceShader = when {
            gradientEnd != null && style != VisualTheme.NEO_SWISS ->
                LinearGradient(l, t, r, b, fill, gradientEnd, Shader.TileMode.CLAMP)
            glossy && (kind == PanelArtworkKind.EMBLEM || kind == PanelArtworkKind.PROFILE || kind == PanelArtworkKind.GAUGE) &&
                Color.alpha(fill) > 170 && fill != Color.BLACK -> {
                val glint = Accents.blend(fill, if (light) foreground else accents[1], if (light) .045f else .11f)
                LinearGradient(l, t, l, b, intArrayOf(glint, fill, fill), floatArrayOf(0f, .49f, 1f), Shader.TileMode.CLAMP)
            }
            else -> null
        }
        ambientShader = if (kind == PanelArtworkKind.AMBIENT) {
            val centerX = if (style == VisualTheme.HYPERBLOOM) .31f else .85f
            RadialGradient(l + w * centerX, t + h * .12f, min(w * .72f, h * .35f),
                Accents.withAlpha(accents[0], if (light) 17 else 24), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        } else null
        artworkShader = if (glossy && (kind == PanelArtworkKind.EMBLEM || kind == PanelArtworkKind.PROFILE)) {
            LinearGradient(w / density - 98, 0f, w / density - 12, h / density,
                intArrayOf(Accents.withAlpha(accents[0], 45),
                    Accents.withAlpha(if (style == VisualTheme.Y2K_FUTURISM) foreground else accents[1], 150),
                    Accents.withAlpha(accents[2], 45)), null, Shader.TileMode.CLAMP)
        } else null
    }

    override fun draw(canvas: Canvas) {
        if (face.isEmpty) return
        val intensity = level()
        paint.style = Paint.Style.FILL
        paint.color = fill
        paint.alpha = Color.alpha(fill) * drawableAlpha / 255
        paint.shader = if (intensity > 1 || gradientEnd != null) surfaceShader else null
        if (paint.shader != null) paint.alpha = drawableAlpha
        canvas.drawPath(face, paint)
        paint.shader = null

        if (intensity > 0) {
            val emphasis = (if (light) .76f else 1f) * when (intensity) {
                1 -> .32f
                2 -> .73f
                else -> 1f
            }
            if (intensity > 1) {
                ambientShader?.let {
                    paint.shader = it
                    paint.alpha = (emphasis * drawableAlpha).toInt()
                    canvas.drawPath(face, paint)
                    paint.shader = null
                }
            }
            canvas.save()
            canvas.clipPath(face)
            // Only major surfaces get illustrations. Stacked child controls use quiet edge details.
            artwork?.takeIf { intensity > 1 || role == PanelRole.SELECTED }?.let { marks ->
                canvas.save()
                canvas.translate(box.left, box.top)
                canvas.scale(density, density)
                drawArtwork(canvas, marks, emphasis)
                canvas.restore()
            }
            drawKeyline(canvas, emphasis)
            canvas.restore()
        }

        border?.takeIf { Color.alpha(it) > 0 }?.let {
            val edge = if (intensity == 0 || role == PanelRole.CHOOSER || role == PanelRole.BUTTON) it
            else Accents.blend(it, Accents.withAlpha(foreground, if (light) 58 else 103), .35f)
            canvas.save()
            canvas.clipPath(face)
            path(canvas, face, edge, Color.alpha(edge).toFloat(), 1.7f * density)
            canvas.restore()
        }
    }

    private fun drawArtwork(canvas: Canvas, marks: PanelArtwork, emphasis: Float) {
        val identity = when (kind) {
            PanelArtworkKind.EMBLEM -> 1f
            PanelArtworkKind.PROFILE -> .82f
            PanelArtworkKind.GROUP_EDGE -> .60f
            PanelArtworkKind.CARD_CORNER -> .56f
            PanelArtworkKind.GAUGE -> .55f
            PanelArtworkKind.DIALOG_CORNER -> .69f
            PanelArtworkKind.ACTIVE_MARK -> 1.4f
            else -> 0f
        } * emphasis
        val shiny = artworkShader
        if (shiny != null && style == VisualTheme.Y2K_FUTURISM && !marks.lines.isEmpty) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (kind == PanelArtworkKind.EMBLEM) 5.4f else 4.3f
            paint.strokeCap = Paint.Cap.ROUND
            paint.shader = shiny
            paint.alpha = (identity * drawableAlpha).toInt().coerceIn(0, 255)
            canvas.drawPath(marks.lines, paint)
            paint.shader = null
        } else {
            path(canvas, marks.lines, accents[0], 118 * identity, if (kind == PanelArtworkKind.EMBLEM) 1.95f else 1.35f)
        }
        if (shiny != null && style == VisualTheme.HYPERBLOOM && !marks.shapes.isEmpty) {
            paint.style = Paint.Style.FILL
            paint.shader = shiny
            paint.alpha = (identity * drawableAlpha).toInt().coerceIn(0, 255)
            canvas.drawPath(marks.shapes, paint)
            paint.shader = null
        } else path(canvas, marks.shapes, accents[0], 126 * identity)
        val pointColor = if (style == VisualTheme.K_DESIGN || style == VisualTheme.HYPERBLOOM) accents[1] else accents[0]
        path(canvas, marks.points, pointColor, 153 * identity, if (style == VisualTheme.NEO_SWISS) 1f else 0f)
        val highlightStroke = when (style) {
            VisualTheme.Y2K_FUTURISM, VisualTheme.HALFTONE, VisualTheme.NEO_SWISS ->
                if (kind == PanelArtworkKind.PROFILE && style == VisualTheme.HALFTONE) 0f else 1.7f
            else -> 0f
        }
        path(canvas, marks.highlight, if (style == VisualTheme.HALFTONE) accents[1] else foreground,
            128 * identity, highlightStroke)
    }

    private fun drawKeyline(canvas: Canvas, emphasis: Float) {
        val w = box.width()
        val h = box.height()
        val lineHeight = density * if (style == VisualTheme.NEO_SWISS) 1.55f else 1.3f
        paint.style = Paint.Style.STROKE
        paint.strokeCap = if (style == VisualTheme.HYPERBLOOM || style == VisualTheme.K_DESIGN) Paint.Cap.ROUND else Paint.Cap.BUTT
        paint.strokeWidth = lineHeight
        paint.color = accents[0]
        when (role) {
            PanelRole.HEADER -> {
                val start = box.left + density * 15
                val y = box.top + density * 8
                paint.alpha = (122 * emphasis * drawableAlpha / 255).toInt()
                canvas.drawLine(start, y, start + min(w * .075f, 28 * density), y, paint)
            }
            PanelRole.NAVIGATION -> {
                val offset = min(15 * density, w * .08f)
                val y = box.top + density
                paint.alpha = (85 * emphasis * drawableAlpha / 255).toInt()
                canvas.drawLine(box.left + offset, y, box.right - offset, y, paint)
            }
            PanelRole.INPUT -> {
                val y = box.bottom - density * 3
                paint.alpha = (43 * emphasis * drawableAlpha / 255).toInt()
                canvas.drawLine(box.right - min(w * .12f, 40 * density), y, box.right - density * 9, y, paint)
            }
            PanelRole.SELECTED -> Unit // Its style-specific active mark sits below the label.
            else -> Unit
        }
    }

    private fun path(canvas: Canvas, path: Path, color: Int, alpha: Float, stroke: Float = 0f) {
        if (path.isEmpty) return
        paint.style = if (stroke > 0) Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.ROUND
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
