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
        variant: PanelVariant = PanelVariant.DEFAULT,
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
            variant = if (role == PanelRole.CARD || role == PanelRole.GROUP) variant else PanelVariant.DEFAULT,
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
    private val variant: PanelVariant,
    private val level: () -> Int,
) : Drawable() {
    private val face = Path()
    private val box = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val kind = role.artworkKind
    private val majorSurface = when (kind) {
        PanelArtworkKind.EMBLEM, PanelArtworkKind.PROFILE, PanelArtworkKind.GROUP_EDGE,
        PanelArtworkKind.CARD_CORNER, PanelArtworkKind.DIALOG_CORNER, PanelArtworkKind.GAUGE -> true
        else -> false
    }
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
            VisualTheme.Y2K_FUTURISM, VisualTheme.MECH_ARMOR, VisualTheme.MAKING_IT_MOVE -> role == PanelRole.HEADER || role == PanelRole.INSTRUMENT
            VisualTheme.HALFTONE, VisualTheme.NEON_CLAW -> role == PanelRole.PROFILE || role == PanelRole.INSTRUMENT
            else -> false
        }
        val brutalOffset = if (style == VisualTheme.NEUBRUTALISM && role != PanelRole.SCREEN && role != PanelRole.NAVIGATION && role != PanelRole.ROW) {
            4f * density
        } else 0f
        if (brutalOffset > 0f) {
            box.right -= brutalOffset
            box.bottom -= brutalOffset
        }
        val bl = box.left; val bt = box.top; val br = box.right; val bb = box.bottom
        if (cut && radius > 1) {
            face.moveTo(bl + radius, bt)
            face.lineTo(br - radius, bt)
            face.lineTo(br, bt + radius)
            face.lineTo(br, bb - radius)
            face.lineTo(br - radius, bb)
            face.lineTo(bl + radius, bb)
            face.lineTo(bl, bb - radius)
            face.lineTo(bl, bt + radius)
            face.close()
        } else face.addRoundRect(box, radius, radius, Path.Direction.CW)

        artwork = when (kind) {
            PanelArtworkKind.BARE, PanelArtworkKind.AMBIENT, PanelArtworkKind.KEYLINE -> null
            else -> PanelArtwork(style, kind, box.width() / density, box.height() / density, variant)
        }
        val maxBlast = style == VisualTheme.SODA_POP || style == VisualTheme.WIZARD_CASTLE ||
            style == VisualTheme.WEB_SLINGER || style == VisualTheme.MECH_ARMOR ||
            style == VisualTheme.NEON_CLAW || style == VisualTheme.AERO_CHARGE
        val glossy = style == VisualTheme.Y2K_FUTURISM || style == VisualTheme.HYPERBLOOM || maxBlast
        val isFlat = style == VisualTheme.FLAT_UI || style == VisualTheme.MINIMAL_UI || style == VisualTheme.NEUBRUTALISM
        surfaceShader = when {
            isFlat -> null
            gradientEnd != null && style != VisualTheme.NEO_SWISS ->
                LinearGradient(bl, bt, br, bb, fill, gradientEnd, Shader.TileMode.CLAMP)
            style == VisualTheme.CLAYMORPHISM && role != PanelRole.SCREEN && Color.alpha(fill) > 120 -> {
                val topClay = Accents.blend(fill, Color.WHITE, if (light) .24f else .14f)
                val botClay = Accents.blend(fill, Color.BLACK, if (light) .08f else .22f)
                LinearGradient(bl, bt, bl, bb, intArrayOf(topClay, fill, botClay), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
            }
            maxBlast && majorSurface && Color.alpha(fill) > 110 && fill != Color.BLACK -> {
                // Content panels share the same palette but use a different material light angle.
                // Keep the text area close to the base fill, especially for dense control lists.
                val topGlow = Accents.blend(fill, accents[0], if (light) .10f else .16f)
                val edge = Accents.blend(fill, accents[2], if (light) .07f else .12f)
                val personal = Accents.blend(fill, accents[1], if (light) .08f else .14f)
                when (variant) {
                    PanelVariant.ROUTE -> LinearGradient(bl, bb, br, bt, intArrayOf(fill, fill, topGlow),
                        floatArrayOf(0f, .64f, 1f), Shader.TileMode.CLAMP)
                    PanelVariant.TELEMETRY -> LinearGradient(bl, bt, br, bt, intArrayOf(fill, fill, edge),
                        floatArrayOf(0f, .72f, 1f), Shader.TileMode.CLAMP)
                    PanelVariant.CONTROLS -> LinearGradient(bl, bt, bl, bb, intArrayOf(fill, fill, edge),
                        floatArrayOf(0f, .82f, 1f), Shader.TileMode.CLAMP)
                    PanelVariant.PERSONAL -> LinearGradient(bl, bt, br, bb, intArrayOf(fill, fill, personal),
                        floatArrayOf(0f, .57f, 1f), Shader.TileMode.CLAMP)
                    PanelVariant.DEFAULT -> LinearGradient(bl, bt, br, bb, intArrayOf(topGlow, fill, edge),
                        floatArrayOf(0f, .52f, 1f), Shader.TileMode.CLAMP)
                }
            }
            glossy && (kind == PanelArtworkKind.EMBLEM || kind == PanelArtworkKind.PROFILE || kind == PanelArtworkKind.GAUGE) &&
                Color.alpha(fill) > 170 && fill != Color.BLACK -> {
                val glint = Accents.blend(fill, if (light) foreground else accents[1], if (light) .05f else .14f)
                LinearGradient(bl, bt, bl, bb, intArrayOf(glint, fill, fill), floatArrayOf(0f, .49f, 1f), Shader.TileMode.CLAMP)
            }
            else -> null
        }
        ambientShader = if (kind == PanelArtworkKind.AMBIENT && !isFlat) {
            val centerX = if (style == VisualTheme.HYPERBLOOM || style == VisualTheme.CLAYMORPHISM) .31f else .82f
            val alpha = when {
                maxBlast -> if (light) 58 else 86
                style == VisualTheme.MAKING_IT_MOVE -> if (light) 28 else 52
                else -> if (light) 17 else 28
            }
            RadialGradient(bl + box.width() * centerX, bt + box.height() * .14f, min(box.width() * .82f, box.height() * .44f),
                Accents.withAlpha(accents[0], alpha), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        } else null
        artworkShader = if (glossy && (kind == PanelArtworkKind.EMBLEM || kind == PanelArtworkKind.PROFILE)) {
            LinearGradient(box.width() / density - 98, 0f, box.width() / density - 12, box.height() / density,
                intArrayOf(Accents.withAlpha(accents[0], if (maxBlast) 150 else 55),
                    Accents.withAlpha(if (style == VisualTheme.Y2K_FUTURISM || maxBlast) foreground else accents[1], if (maxBlast) 210 else 160),
                    Accents.withAlpha(accents[2], if (maxBlast) 140 else 55)), null, Shader.TileMode.CLAMP)
        } else null
    }

    override fun draw(canvas: Canvas) {
        if (face.isEmpty) return
        val intensity = level()
        val maxBlast = style == VisualTheme.SODA_POP || style == VisualTheme.WIZARD_CASTLE ||
            style == VisualTheme.WEB_SLINGER || style == VisualTheme.MECH_ARMOR ||
            style == VisualTheme.NEON_CLAW || style == VisualTheme.AERO_CHARGE
        // Hard zero-blur solid black offset drop shadow for Neubrutalism
        if (style == VisualTheme.NEUBRUTALISM && role != PanelRole.SCREEN && role != PanelRole.NAVIGATION && role != PanelRole.ROW) {
            val offset = 4f * density
            canvas.save()
            canvas.translate(offset, offset)
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = Color.BLACK
            paint.alpha = drawableAlpha
            canvas.drawPath(face, paint)
            canvas.restore()
        }
        paint.style = Paint.Style.FILL
        paint.color = fill
        paint.alpha = Color.alpha(fill) * drawableAlpha / 255
        paint.shader = if (intensity > 1 || gradientEnd != null || maxBlast || style == VisualTheme.CLAYMORPHISM) surfaceShader else null
        if (paint.shader != null) paint.alpha = drawableAlpha
        canvas.drawPath(face, paint)
        paint.shader = null

        if (intensity > 0) {
            val emphasis = (if (light) .82f else 1f) * (if (maxBlast) 1.38f else if (style == VisualTheme.MAKING_IT_MOVE) 1.18f else 1f) * when (intensity) {
                1 -> .38f
                2 -> .82f
                else -> 1f
            }
            if (intensity > 1) {
                ambientShader?.let {
                    paint.shader = it
                    paint.alpha = (emphasis.coerceAtMost(1.2f) * drawableAlpha).toInt().coerceIn(0, 255)
                    canvas.drawPath(face, paint)
                    paint.shader = null
                }
            }
            canvas.save()
            canvas.clipPath(face)
            // Glossy top specular highlight band for max-blast pop themes & clay inner bevel
            if (maxBlast && majorSurface && intensity > 1) {
                paint.style = Paint.Style.FILL
                paint.shader = LinearGradient(box.left, box.top, box.left, box.top + box.height() * .42f,
                    intArrayOf(0x36FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
                paint.alpha = drawableAlpha
                canvas.drawRect(box, paint)
                paint.shader = null
            } else if (style == VisualTheme.CLAYMORPHISM && majorSurface && intensity > 1) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3f * density
                paint.color = Color.WHITE
                paint.alpha = (75 * drawableAlpha / 255).coerceIn(0, 255)
                canvas.drawPath(face, paint)
            }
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

        if (style == VisualTheme.NEUBRUTALISM && role != PanelRole.SCREEN && role != PanelRole.NAVIGATION && role != PanelRole.ROW) {
            path(canvas, face, Color.BLACK, drawableAlpha.toFloat(), 2.8f * density)
        } else border?.takeIf { Color.alpha(it) > 0 }?.let {
            val edge = when {
                maxBlast && (role == PanelRole.HEADER || role == PanelRole.PROFILE || role == PanelRole.BUTTON || role == PanelRole.CARD) ->
                    Accents.blend(it, accents[0], .62f)
                style == VisualTheme.MAKING_IT_MOVE && role != PanelRole.ROW ->
                    Accents.blend(it, accents[0], .42f)
                intensity == 0 || role == PanelRole.CHOOSER || role == PanelRole.BUTTON -> it
                else -> Accents.blend(it, Accents.withAlpha(foreground, if (light) 58 else 103), .35f)
            }
            val strokeW = when {
                maxBlast && (role == PanelRole.HEADER || role == PanelRole.BUTTON || role == PanelRole.PROFILE) -> 2.3f * density
                style == VisualTheme.MINIMAL_UI -> 1.0f * density
                else -> 1.7f * density
            }
            canvas.save()
            canvas.clipPath(face)
            path(canvas, face, edge, Color.alpha(edge).toFloat(), strokeW)
            canvas.restore()
        }
    }

    private fun drawArtwork(canvas: Canvas, marks: PanelArtwork, emphasis: Float) {
        val identity = (when (kind) {
            PanelArtworkKind.EMBLEM -> 1f
            PanelArtworkKind.PROFILE -> .84f
            PanelArtworkKind.GROUP_EDGE -> .62f
            PanelArtworkKind.CARD_CORNER -> .58f
            PanelArtworkKind.GAUGE -> .58f
            PanelArtworkKind.DIALOG_CORNER -> .70f
            PanelArtworkKind.ACTIVE_MARK -> 1.4f
            else -> 0f
        } * emphasis).coerceAtMost(1.8f)
        val shiny = artworkShader
        if (shiny != null && style == VisualTheme.Y2K_FUTURISM && !marks.lines.isEmpty) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (kind == PanelArtworkKind.EMBLEM) 5.4f else 4.3f
            paint.strokeCap = Paint.Cap.ROUND
            paint.shader = shiny
            paint.alpha = (identity * 200f * drawableAlpha / 255f).toInt().coerceIn(0, 255)
            canvas.drawPath(marks.lines, paint)
            paint.shader = null
        } else {
            path(canvas, marks.lines, accents[0], 132 * identity, if (kind == PanelArtworkKind.EMBLEM) 2.2f else 1.5f)
        }
        if (shiny != null && style == VisualTheme.HYPERBLOOM && !marks.shapes.isEmpty) {
            paint.style = Paint.Style.FILL
            paint.shader = shiny
            paint.alpha = (identity * 200f * drawableAlpha / 255f).toInt().coerceIn(0, 255)
            canvas.drawPath(marks.shapes, paint)
            paint.shader = null
        } else path(canvas, marks.shapes, accents[0], 138 * identity)
        val pointColor = if (style == VisualTheme.K_DESIGN || style == VisualTheme.HYPERBLOOM || style == VisualTheme.MAKING_IT_MOVE) accents[1] else accents[0]
        path(canvas, marks.points, pointColor, 165 * identity, if (style == VisualTheme.NEO_SWISS || style == VisualTheme.MINIMAL_UI) 1f else 0f)
        val highlightStroke = when (style) {
            VisualTheme.Y2K_FUTURISM, VisualTheme.HALFTONE, VisualTheme.NEO_SWISS, VisualTheme.MINIMAL_UI, VisualTheme.NEUBRUTALISM ->
                if (kind == PanelArtworkKind.PROFILE && style == VisualTheme.HALFTONE) 0f else 1.85f
            else -> 0f
        }
        path(canvas, marks.highlight, if (style == VisualTheme.HALFTONE) accents[1] else foreground,
            138 * identity, highlightStroke)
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
