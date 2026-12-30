package com.mayureshraval.accessnav.ui

import android.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** Each role has its own composition. Large motifs are reserved for headers and profiles. */
internal enum class PanelArtworkKind {
    AMBIENT, EMBLEM, PROFILE, GROUP_EDGE, CARD_CORNER, KEYLINE, ACTIVE_MARK, BARE, GAUGE, DIALOG_CORNER,
}

internal val PanelRole.artworkKind: PanelArtworkKind
    get() = when (this) {
        PanelRole.SCREEN -> PanelArtworkKind.AMBIENT
        PanelRole.HEADER -> PanelArtworkKind.EMBLEM
        PanelRole.PROFILE -> PanelArtworkKind.PROFILE
        PanelRole.GROUP -> PanelArtworkKind.GROUP_EDGE
        PanelRole.CARD -> PanelArtworkKind.CARD_CORNER
        PanelRole.NAVIGATION, PanelRole.INPUT -> PanelArtworkKind.KEYLINE
        PanelRole.SELECTED -> PanelArtworkKind.ACTIVE_MARK
        PanelRole.INSTRUMENT -> PanelArtworkKind.GAUGE
        PanelRole.DIALOG -> PanelArtworkKind.DIALOG_CORNER
        PanelRole.CHOOSER, PanelRole.ICON, PanelRole.BUTTON, PanelRole.ROW -> PanelArtworkKind.BARE
    }

/** Builds bounded, cached paths once per surface size. Positions are in dp so a wide card never stretches the art. */
internal class PanelArtwork(
    private val style: VisualTheme,
    private val kind: PanelArtworkKind,
    private val width: Float,
    private val height: Float,
) {
    val shapes = Path()
    val lines = Path()
    val points = Path()
    val highlight = Path()

    init {
        when (kind) {
            PanelArtworkKind.EMBLEM -> emblem()
            PanelArtworkKind.PROFILE -> profile()
            PanelArtworkKind.GROUP_EDGE -> groupEdge()
            PanelArtworkKind.CARD_CORNER -> cardCorner()
            PanelArtworkKind.KEYLINE -> Unit
            PanelArtworkKind.ACTIVE_MARK -> activeMark()
            PanelArtworkKind.GAUGE -> gauge()
            PanelArtworkKind.DIALOG_CORNER -> dialogCorner()
            PanelArtworkKind.AMBIENT, PanelArtworkKind.BARE -> Unit
        }
    }

    private fun emblem() {
        val r = min(height * .48f, min(width * .19f, 42f))
        val x = width - r - 12
        val y = height * .49f
        when (style) {
            VisualTheme.Y2K_FUTURISM -> {
                // Two machined rings and a specular curve recall the launch artwork's chrome knot.
                lines.addOval(x - r * 1.17f, y - r * .69f, x + r * 1.17f, y + r * .69f, Path.Direction.CW)
                lines.addOval(x - r * .70f, y - r * .93f, x + r * .70f, y + r * .93f, Path.Direction.CW)
                highlight.moveTo(x - r, y - r * .34f)
                highlight.quadTo(x - r * .49f, y - r * .76f, x + r * .20f, y - r * .59f)
                sparkle(x + r * .85f, y - r * .48f, r * .23f)
            }
            VisualTheme.K_DESIGN -> {
                lines.moveTo(x - r * 1.40f, y + r * .40f)
                lines.lineTo(x - r * .73f, y + r * .40f)
                lines.lineTo(x - r * .11f, y - r * .34f)
                lines.lineTo(x + r * .72f, y - r * .34f)
                circle(shapes, x - r * .73f, y + r * .40f, r * .34f)
                circle(points, x - r * .11f, y - r * .34f, r * .29f)
                circle(shapes, x + r * .72f, y - r * .34f, r * .39f)
                circle(highlight, x + r * .72f, y - r * .34f, r * .18f)
            }
            VisualTheme.HALFTONE -> {
                // The wheel stays in the title area. Racing stripes are reserved for the rider card.
                for (i in -9..9) for (j in -9..9) {
                    val distance = hypot(i.toFloat(), j.toFloat())
                    val rim = distance in 6.25f..8.9f
                    val spoke = distance in 2.1f..6.0f && (i == 0 || j == 0 || i == j || i == -j)
                    if (rim || spoke) circle(points, x + i * r / 9, y + j * r / 9, r * if (rim) .040f else .032f)
                }
                circle(lines, x, y, r * .20f)
                line(highlight, x + r * .78f, y + r * .52f, width - 6, y + r * .52f)
            }
            VisualTheme.HYPERBLOOM -> {
                val radius = r * .92f
                shapes.moveTo(x - radius, y)
                shapes.cubicTo(x - radius * 1.20f, y - radius, x + radius * .30f, y - radius * 1.12f, x + radius * .23f, y - radius * .32f)
                shapes.cubicTo(x + radius * .22f, y + radius * .35f, x + radius * 1.40f, y - radius * .06f, x + radius, y + radius * .59f)
                shapes.cubicTo(x + radius * .55f, y + radius * 1.36f, x - radius * .81f, y + radius * .78f, x - radius, y)
                shapes.close()
                circle(points, x + radius * .67f, y - radius * .60f, radius * .36f)
                sparkle(x - radius * .74f, y - radius * .58f, radius * .31f)
            }
            VisualTheme.NEO_SWISS -> {
                circle(lines, x, y, r * .71f)
                circle(shapes, x, y, r * .23f)
                line(highlight, x - r * .72f, y + r * .73f, x + r * .53f, y - r * .76f)
                line(points, x + r, y - r * .66f, x + r, y + r * .66f)
            }
            VisualTheme.SODA_POP -> {
                // Rising fizz bubbles and a crisp ribbon wave
                circle(shapes, x, y, r * .36f)
                circle(points, x - r * .55f, y + r * .30f, r * .20f)
                circle(points, x + r * .50f, y - r * .38f, r * .17f)
                circle(highlight, x - r * .18f, y - r * .52f, r * .11f)
                lines.moveTo(x - r * 1.15f, y + r * .28f)
                lines.quadTo(x - r * .20f, y - r * .45f, x + r * 1.05f, y + r * .05f)
            }
            VisualTheme.WIZARD_CASTLE -> {
                // Astrolabe ring with floating spark stars
                circle(lines, x, y, r * .78f)
                circle(lines, x, y, r * .42f)
                sparkle(x, y, r * .34f)
                sparkle(x + r * .70f, y - r * .46f, r * .19f)
                circle(points, x - r * .68f, y + r * .44f, r * .12f)
            }
            VisualTheme.WEB_SLINGER -> {
                // Radial comic web spokes & rings
                for (i in 0 until 6) {
                    val a = (i * PI / 3).toFloat()
                    line(lines, x, y, x + cos(a) * r * .92f, y + sin(a) * r * .92f)
                }
                circle(lines, x, y, r * .36f)
                circle(lines, x, y, r * .68f)
                circle(points, x, y, r * .14f)
            }
            VisualTheme.MECH_ARMOR -> {
                // Concentric arc-reactor core HUD rings
                circle(lines, x, y, r * .82f)
                circle(lines, x, y, r * .52f)
                circle(highlight, x, y, r * .24f)
                for (i in 0 until 4) {
                    val a = (i * PI / 2 + PI / 4).toFloat()
                    line(shapes, x + cos(a) * r * .55f, y + sin(a) * r * .55f, x + cos(a) * r * .86f, y + sin(a) * r * .86f)
                }
            }
            VisualTheme.NEON_CLAW -> {
                // Three sharp diagonal energy slashes
                for (i in -1..1) {
                    val ox = i * r * .38f
                    stripe(shapes, x + ox - r * .36f, y + r * .64f, x + ox + r * .38f, y - r * .66f, r * .14f)
                }
                sparkle(x + r * .58f, y - r * .45f, r * .18f)
            }
            VisualTheme.AERO_CHARGE -> {
                // Twin motorsport aero chevrons
                lines.moveTo(x - r * .75f, y + r * .42f)
                lines.lineTo(x - r * .05f, y - r * .32f)
                lines.lineTo(x + r * .65f, y + r * .42f)
                lines.moveTo(x - r * .42f, y + r * .62f)
                lines.lineTo(x - r * .05f, y + r * .18f)
                lines.lineTo(x + r * .32f, y + r * .62f)
                circle(points, x - r * .05f, y - r * .55f, r * .13f)
            }
        }
    }

    private fun profile() {
        val span = min(width * .32f, 136f)
        val x = width - span
        when (style) {
            VisualTheme.HALFTONE -> {
                // A pair of tight livery bands within the far edge, like a race number plate.
                stripe(shapes, x + span * .31f, height, width - span * .18f, 0f, span * .16f)
                stripe(highlight, x + span * .55f, height, width + span * .05f, 0f, 2.5f)
                fadeDots(width - span * .34f, height * .50f, span * .31f, height * .40f, 4.5f)
            }
            VisualTheme.Y2K_FUTURISM -> {
                lines.moveTo(x, height * .80f)
                lines.cubicTo(x + span * .55f, height * .72f, x + span * .13f, height * .08f, width + 8, height * .19f)
                highlight.moveTo(x + span * .25f, height * .68f)
                highlight.quadTo(x + span * .52f, height * .16f, width - 8, height * .14f)
            }
            VisualTheme.K_DESIGN -> {
                shapes.addRoundRect(x + span * .24f, height * .57f, width + 12, height * .79f, 8f, 8f, Path.Direction.CW)
                circle(points, x + span * .46f, height * .39f, min(height * .11f, 10f))
                circle(highlight, x + span * .72f, height * .28f, min(height * .065f, 5f))
            }
            VisualTheme.HYPERBLOOM -> {
                shapes.moveTo(x, height)
                shapes.cubicTo(x + span * .09f, height * .44f, x + span * .64f, height * .73f, width, height * .29f)
                shapes.lineTo(width, height)
                shapes.close()
                sparkle(x + span * .78f, height * .43f, min(height * .13f, 10f))
            }
            VisualTheme.NEO_SWISS -> {
                val tile = min(height * .36f, span * .52f)
                val left = width - tile - 18
                val top = (height - tile) / 2
                shapes.addRect(left, top, left + tile, top + tile, Path.Direction.CW)
                line(lines, left - 8, top + tile + 6, left + tile + 7, top - 6)
            }
            VisualTheme.SODA_POP -> {
                lines.moveTo(x, height * .72f)
                lines.quadTo(x + span * .45f, height * .15f, width + 6, height * .48f)
                circle(points, width - span * .28f, height * .30f, 6f)
                circle(highlight, width - span * .52f, height * .66f, 4f)
            }
            VisualTheme.WIZARD_CASTLE -> {
                circle(lines, width - span * .36f, height * .52f, min(height * .30f, 28f))
                sparkle(width - span * .36f, height * .52f, min(height * .15f, 12f))
                circle(points, width - span * .18f, height * .26f, 3f)
            }
            VisualTheme.WEB_SLINGER -> {
                fadeDots(width - span * .55f, height * .18f, span * .52f, height * .65f, 5f)
                line(lines, width - span * .15f, 0f, width - span * .48f, height)
                line(lines, width, height * .25f, width - span * .65f, height * .75f)
            }
            VisualTheme.MECH_ARMOR -> {
                val cx = width - span * .38f
                val cy = height * .50f
                val rad = min(height * .32f, 26f)
                circle(lines, cx, cy, rad)
                circle(highlight, cx, cy, rad * .52f)
                line(lines, cx - rad * 1.4f, cy, cx - rad * 1.05f, cy)
            }
            VisualTheme.NEON_CLAW -> {
                for (i in 0..2) {
                    val ox = i * 11f
                    stripe(shapes, x + span * .24f + ox, height, width - span * .28f + ox, 0f, 4.5f)
                }
            }
            VisualTheme.AERO_CHARGE -> {
                stripe(shapes, x + span * .28f, height, width - span * .10f, 0f, span * .14f)
                stripe(highlight, x + span * .54f, height, width + 4f, 0f, 3f)
            }
        }
    }

    private fun groupEdge() {
        val right = width - 9
        val bottom = height - 10
        when (style) {
            VisualTheme.HALFTONE -> fadeDots(width - min(66f, width * .26f), height - min(45f, height * .32f),
                min(54f, width * .18f), min(35f, height * .23f), 4f)
            VisualTheme.Y2K_FUTURISM -> {
                lines.moveTo(width - 39, bottom)
                lines.lineTo(right - 8, bottom)
                lines.lineTo(right, bottom - 8)
                lines.lineTo(right, bottom - 32)
                line(highlight, width - 31, bottom - 4, right - 11, bottom - 4)
            }
            VisualTheme.K_DESIGN -> {
                for (i in 0..2) circle(points, right - i * 7, bottom - 5, 1.65f)
                line(lines, right - 28, bottom - 5, right - 19, bottom - 5)
            }
            VisualTheme.HYPERBLOOM -> {
                circle(shapes, right + 4, bottom + 4, min(20f, height * .25f))
                sparkle(right - 11, bottom - 8, 4f)
            }
            VisualTheme.NEO_SWISS -> {
                line(lines, width - 43, bottom, right, bottom)
                line(lines, right, bottom - 22, right, bottom)
                line(points, right - 5, bottom - 19, right - 5, bottom - 7)
            }
            VisualTheme.SODA_POP -> {
                circle(points, right - 8, bottom - 6, 3.2f)
                circle(points, right - 18, bottom - 10, 2.1f)
                circle(highlight, right - 4, bottom - 17, 1.8f)
            }
            VisualTheme.WIZARD_CASTLE -> {
                sparkle(right - 10, bottom - 10, 5.5f)
                line(lines, right - 30, bottom - 10, right - 18, bottom - 10)
            }
            VisualTheme.WEB_SLINGER -> {
                line(lines, right, bottom - 24, right - 24, bottom)
                line(lines, right, bottom - 12, right - 12, bottom)
                fadeDots(right - 34, bottom - 16, 30f, 14f, 5f)
            }
            VisualTheme.MECH_ARMOR -> {
                lines.moveTo(width - 40, bottom)
                lines.lineTo(right - 6, bottom)
                lines.lineTo(right, bottom - 6)
                lines.lineTo(right, bottom - 26)
                circle(highlight, right - 12, bottom - 10, 2.4f)
            }
            VisualTheme.NEON_CLAW -> {
                for (i in 0..2) {
                    stripe(shapes, right - 26 + i * 7f, bottom - 2, right - 16 + i * 7f, bottom - 16, 2.4f)
                }
            }
            VisualTheme.AERO_CHARGE -> {
                stripe(shapes, right - 28, bottom - 2, right - 14, bottom - 16, 4f)
                stripe(highlight, right - 14, bottom - 2, right, bottom - 16, 2.4f)
            }
        }
    }

    private fun cardCorner() {
        val x = width - min(17f, width * .12f)
        val y = min(13f, height * .20f)
        when (style) {
            VisualTheme.Y2K_FUTURISM -> for (i in 0..2) {
                line(lines, x - 13 + i * 5, y + 4, x - 9 + i * 5, y)
            }
            VisualTheme.K_DESIGN -> {
                circle(shapes, x - 6, y, 3f)
                circle(points, x + 2, y, 2f)
            }
            VisualTheme.HALFTONE -> fadeDots(x - 24, y - 3, 26f, 12f, 4f)
            VisualTheme.HYPERBLOOM -> {
                sparkle(x - 3, y, 4f)
                circle(points, x + 6, y + 3, 1.45f)
            }
            VisualTheme.NEO_SWISS -> {
                line(lines, x - 17, y, x + 3, y)
                line(lines, x + 3, y, x + 3, y + 9)
            }
            VisualTheme.SODA_POP -> {
                circle(points, x - 5, y + 1, 2.4f)
                circle(highlight, x + 3, y - 2, 1.5f)
            }
            VisualTheme.WIZARD_CASTLE -> sparkle(x - 2, y + 1, 4.2f)
            VisualTheme.WEB_SLINGER -> {
                line(lines, x - 10, y - 4, x + 4, y + 6)
                line(lines, x - 2, y - 5, x + 4, y + 2)
            }
            VisualTheme.MECH_ARMOR -> {
                circle(lines, x - 3, y + 1, 3.8f)
                circle(highlight, x - 3, y + 1, 1.6f)
            }
            VisualTheme.NEON_CLAW -> {
                for (i in 0..2) line(shapes, x - 12 + i * 5f, y + 5, x - 8 + i * 5f, y - 3)
            }
            VisualTheme.AERO_CHARGE -> {
                lines.moveTo(x - 10, y + 3)
                lines.lineTo(x - 3, y - 3)
                lines.lineTo(x + 4, y + 3)
            }
        }
    }

    private fun activeMark() {
        val middle = width * .5f
        val y = height - 4
        when (style) {
            VisualTheme.HALFTONE, VisualTheme.NEON_CLAW, VisualTheme.AERO_CHARGE ->
                stripe(shapes, middle - 9, y, middle - 6, y - 3, 15f)
            VisualTheme.K_DESIGN, VisualTheme.SODA_POP -> {
                circle(shapes, middle - 4, y - 1.2f, 1.7f)
                circle(points, middle + 4, y - 1.2f, 1.7f)
            }
            VisualTheme.HYPERBLOOM, VisualTheme.WIZARD_CASTLE ->
                shapes.addRoundRect(middle - 9, y - 2.5f, middle + 9, y, 2f, 2f, Path.Direction.CW)
            else -> line(lines, middle - 10, y - 1, middle + 10, y - 1)
        }
    }

    private fun gauge() {
        val span = min(width * .16f, 48f)
        val x = width - span
        when (style) {
            VisualTheme.Y2K_FUTURISM, VisualTheme.MECH_ARMOR -> {
                lines.moveTo(x, 4f)
                lines.lineTo(width - 7, 4f)
                lines.lineTo(width - 4, 13f)
                lines.lineTo(width - 4, height * .55f)
                highlight.moveTo(x, height - 5)
                highlight.lineTo(width - 7, height - 5)
            }
            VisualTheme.HALFTONE, VisualTheme.NEO_SWISS, VisualTheme.NEON_CLAW, VisualTheme.AERO_CHARGE -> {
                for (i in 0..5) {
                    val y = height * (.22f + i * .11f)
                    line(lines, width - (if (i % 3 == 0) 14 else 9), y, width - 5, y)
                }
            }
            VisualTheme.K_DESIGN, VisualTheme.SODA_POP ->
                for (i in 0..2) circle(points, width - 9, height * (.31f + i * .16f), 2f)
            VisualTheme.HYPERBLOOM, VisualTheme.WIZARD_CASTLE, VisualTheme.WEB_SLINGER -> {
                lines.moveTo(width - 6, height * .25f)
                lines.quadTo(x, height * .42f, width - 7, height * .62f)
                sparkle(width - 10, height * .73f, 3f)
            }
        }
    }

    private fun dialogCorner() {
        val x = width - 20
        val y = 13f
        when (style) {
            VisualTheme.Y2K_FUTURISM, VisualTheme.MECH_ARMOR -> {
                line(lines, x - 28, y, x - 5, y)
                line(highlight, x - 21, y + 4, x + 1, y + 4)
            }
            VisualTheme.K_DESIGN, VisualTheme.SODA_POP -> {
                circle(shapes, x - 10, y, 4f)
                circle(points, x, y, 2f)
            }
            VisualTheme.HALFTONE, VisualTheme.WEB_SLINGER -> fadeDots(x - 31, y - 5, 36f, 13f, 4f)
            VisualTheme.HYPERBLOOM, VisualTheme.WIZARD_CASTLE -> sparkle(x, y + 1, 6f)
            VisualTheme.NEO_SWISS, VisualTheme.NEON_CLAW, VisualTheme.AERO_CHARGE ->
                stripe(shapes, x - 12, y + 3, x - 8, y - 1, 12f)
        }
    }

    private fun fadeDots(x: Float, y: Float, w: Float, h: Float, pitch: Float) {
        if (w <= 0 || h <= 0) return
        val cols = (w / pitch).toInt().coerceIn(1, 20)
        val rows = (h / pitch).toInt().coerceIn(1, 12)
        for (col in 0 until cols) for (row in 0 until rows) {
            val u = (col + 1f) / cols
            val v = (row + 1f) / rows
            circle(points, x + col * pitch, y + row * pitch, .35f + 1.25f * u * v)
        }
    }

    private fun sparkle(x: Float, y: Float, r: Float) {
        for (i in 0..7) {
            val angle = i * PI / 4
            val radius = if (i % 2 == 0) r else r * .25f
            val px = x + (cos(angle) * radius).toFloat()
            val py = y + (sin(angle) * radius).toFloat()
            if (i == 0) highlight.moveTo(px, py) else highlight.lineTo(px, py)
        }
        highlight.close()
    }

    private fun circle(path: Path, x: Float, y: Float, radius: Float) {
        path.addCircle(x, y, radius, Path.Direction.CW)
    }

    private fun line(path: Path, x: Float, y: Float, x2: Float, y2: Float) {
        path.moveTo(x, y)
        path.lineTo(x2, y2)
    }

    private fun stripe(path: Path, x: Float, y: Float, x2: Float, y2: Float, thickness: Float) {
        path.moveTo(x, y)
        path.lineTo(x2, y2)
        path.lineTo(x2 + thickness, y2)
        path.lineTo(x + thickness, y)
        path.close()
    }
}
