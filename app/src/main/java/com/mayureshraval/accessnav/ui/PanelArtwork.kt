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

/**
 * A content panel uses one of four complementary compositions within the same graphic theme.
 * This intentionally varies the artwork geometry, not the selected accent or typography.
 * The source labels only select a composition; no view identity or stored theme keys depend on them.
 */
internal enum class PanelVariant {
    DEFAULT, ROUTE, TELEMETRY, CONTROLS, PERSONAL;

    companion object {
        private val routeWords = setOf("navigation", "navigate", "map", "maps", "route", "routes", "trip", "trips", "ride", "traffic", "replay", "offline", "journey")
        private val telemetryWords = setOf("fuel", "range", "reserve", "speed", "odometer", "mileage", "distance", "stats", "statistics", "total", "month", "day", "battery", "voltage", "roadsense", "calibration", "economy")
        private val controlsWords = setOf("setting", "settings", "control", "controls", "notifications", "permission", "permissions", "voice", "calls", "call", "messages", "message", "alerts", "backup", "restore", "connection", "bluetooth", "sound", "audio")
        private val personalWords = setOf("rider", "profile", "appearance", "theme", "design", "studio", "font", "bike", "scooter", "avatar", "wallpaper", "icon")
        private val wordPattern = Regex("[a-z]+")

        fun fromHint(hint: String?): PanelVariant {
            val clean = hint?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
            if (clean.isEmpty()) return DEFAULT
            val words = wordPattern.findAll(clean).map { it.value }.toSet()
            if (words.isEmpty()) return DEFAULT
            return when {
                // A section headed "Navigation & Voice" is primarily navigation, whereas
                // "Map settings" is a control surface rather than the map content itself.
                "settings" in words || "setting" in words || "backup" in words || "restore" in words -> CONTROLS
                words.any { it in telemetryWords } -> TELEMETRY
                words.any { it in routeWords } -> ROUTE
                words.any { it in personalWords } -> PERSONAL
                words.any { it in controlsWords } -> CONTROLS
                else -> {
                    // Stable fallback for other static labels; unlike view order it is unaffected by
                    // inserting or reordering sibling cards. Ignore numbers in changing summaries.
                    val index = Math.floorMod(words.joinToString(" ").hashCode(), 4)
                    entries[index + 1]
                }
            }
        }
    }
}

/** Decorative region in dp; tiny panels stay bare, and the central text area remains unpainted. */
internal data class PanelArtBounds(val left: Float, val top: Float, val width: Float, val height: Float)

internal fun contentPanelBounds(width: Float, height: Float, group: Boolean): PanelArtBounds? {
    val w = min(width * .22f, if (group) 64f else 58f)
    val h = min(height * .21f, if (group) 28f else 25f)
    if (w < 17f || h < 9f) return null
    return PanelArtBounds(width - w - 9f, if (group) height - h - 7f else 8f, w, h)
}

/** Builds bounded, cached paths once per surface size. Positions are in dp so a wide card never stretches the art. */
internal class PanelArtwork(
    private val style: VisualTheme,
    private val kind: PanelArtworkKind,
    private val width: Float,
    private val height: Float,
    private val variant: PanelVariant = PanelVariant.DEFAULT,
) {
    val shapes = Path()
    val lines = Path()
    val points = Path()
    val highlight = Path()

    init {
        when (kind) {
            PanelArtworkKind.EMBLEM -> emblem()
            PanelArtworkKind.PROFILE -> profile()
            PanelArtworkKind.GROUP_EDGE -> if (variant == PanelVariant.DEFAULT) groupEdge() else contentPanel()
            PanelArtworkKind.CARD_CORNER -> if (variant == PanelVariant.DEFAULT) cardCorner() else contentPanel()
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
            VisualTheme.FLAT_UI -> {
                // Crisp overlapping flat geometry blocks
                shapes.addRect(x - r * .85f, y - r * .48f, x - r * .05f, y + r * .48f, Path.Direction.CW)
                circle(points, x + r * .28f, y, r * .44f)
                circle(highlight, x + r * .28f, y, r * .18f)
            }
            VisualTheme.MINIMAL_UI -> {
                // Single refined hairline ring and cross mark
                circle(lines, x, y, r * .62f)
                circle(points, x, y, r * .11f)
                line(highlight, x - r * .92f, y + r * .68f, x + r * .75f, y + r * .68f)
            }
            VisualTheme.CLAYMORPHISM -> {
                // Puffy overlapping matte clay orbs
                circle(shapes, x - r * .22f, y + r * .08f, r * .56f)
                circle(points, x + r * .42f, y - r * .26f, r * .34f)
                circle(highlight, x - r * .38f, y - r * .16f, r * .14f)
            }
            VisualTheme.NEUBRUTALISM -> {
                // Hard offset square badge + bold lightning mark
                shapes.addRect(x - r * .62f + 4f, y - r * .52f + 4f, x + r * .52f + 4f, y + r * .52f + 4f, Path.Direction.CW)
                lines.addRect(x - r * .62f, y - r * .52f, x + r * .52f, y + r * .52f, Path.Direction.CW)
                sparkle(x - r * .05f, y, r * .30f)
            }
            VisualTheme.MAKING_IT_MOVE -> {
                // Plexus connected node-link mesh + Bayer dither dots
                val n = arrayOf(
                    floatArrayOf(x - r * .95f, y - r * .45f),
                    floatArrayOf(x - r * .25f, y - r * .72f),
                    floatArrayOf(x + r * .62f, y - r * .35f),
                    floatArrayOf(x + r * .88f, y + r * .42f),
                    floatArrayOf(x - r * .08f, y + r * .32f),
                    floatArrayOf(x - r * .78f, y + r * .58f),
                )
                val edges = arrayOf(0 to 1, 1 to 2, 2 to 3, 3 to 4, 4 to 5, 5 to 0, 1 to 4, 2 to 4)
                for ((a, b) in edges) line(lines, n[a][0], n[a][1], n[b][0], n[b][1])
                for (pt in n) {
                    circle(points, pt[0], pt[1], r * .10f)
                    circle(highlight, pt[0], pt[1], r * .045f)
                }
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
            VisualTheme.FLAT_UI -> {
                shapes.addRect(width - span * .44f, height * .16f, width - 10f, height * .84f, Path.Direction.CW)
                circle(highlight, width - span * .22f, height * .50f, min(height * .18f, 16f))
            }
            VisualTheme.MINIMAL_UI -> {
                line(lines, x + span * .35f, height * .25f, width - 14f, height * .25f)
                line(lines, x + span * .55f, height * .75f, width - 14f, height * .75f)
                circle(points, width - 18f, height * .50f, 3.2f)
            }
            VisualTheme.CLAYMORPHISM -> {
                shapes.addRoundRect(width - span * .48f, height * .18f, width + 8f, height * .82f, 26f, 26f, Path.Direction.CW)
                circle(highlight, width - span * .24f, height * .42f, min(height * .16f, 14f))
            }
            VisualTheme.NEUBRUTALISM -> {
                val left = width - span * .42f
                shapes.addRect(left + 4f, height * .22f + 4f, width - 10f + 4f, height * .78f + 4f, Path.Direction.CW)
                lines.addRect(left, height * .22f, width - 10f, height * .78f, Path.Direction.CW)
            }
            VisualTheme.MAKING_IT_MOVE -> {
                fadeDots(width - span * .62f, height * .12f, span * .58f, height * .76f, 5.5f)
                line(lines, width - span * .45f, height * .72f, width - span * .15f, height * .24f)
                line(lines, width - span * .15f, height * .24f, width - 12f, height * .64f)
                circle(highlight, width - span * .15f, height * .24f, 3.5f)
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
            VisualTheme.FLAT_UI -> {
                shapes.addRect(right - 22, bottom - 7, right - 2, bottom - 2, Path.Direction.CW)
                circle(points, right - 30, bottom - 4.5f, 2.5f)
            }
            VisualTheme.MINIMAL_UI -> {
                line(lines, right - 32, bottom - 3, right, bottom - 3)
            }
            VisualTheme.CLAYMORPHISM -> {
                circle(shapes, right - 10, bottom - 8, 9f)
                circle(highlight, right - 12, bottom - 10, 3f)
            }
            VisualTheme.NEUBRUTALISM -> {
                shapes.addRect(right - 16, bottom - 14, right + 2, bottom + 2, Path.Direction.CW)
                lines.addRect(right - 19, bottom - 17, right - 1, bottom - 1, Path.Direction.CW)
            }
            VisualTheme.MAKING_IT_MOVE -> {
                fadeDots(right - 34, bottom - 16, 32f, 14f, 5f)
                line(lines, right - 28, bottom - 12, right - 6, bottom - 4)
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
            VisualTheme.FLAT_UI -> circle(shapes, x, y, 4f)
            VisualTheme.MINIMAL_UI -> line(lines, x - 12, y, x + 2, y)
            VisualTheme.CLAYMORPHISM -> {
                circle(shapes, x - 1, y + 1, 5f)
                circle(highlight, x - 2.5f, y - 0.5f, 1.8f)
            }
            VisualTheme.NEUBRUTALISM -> {
                shapes.addRect(x - 3, y - 2, x + 5, y + 6, Path.Direction.CW)
                lines.addRect(x - 5, y - 4, x + 3, y + 4, Path.Direction.CW)
            }
            VisualTheme.MAKING_IT_MOVE -> {
                line(lines, x - 10, y + 3, x - 2, y - 4)
                line(lines, x - 2, y - 4, x + 5, y + 2)
                circle(points, x - 2, y - 4, 2f)
            }
        }
    }

    /**
     * Keep four independent compositions in the right-side trim of content panels. A group uses
     * the lower corner; a regular card uses the upper one. Their decorations never fill the
     * whole panel or re-use a header emblem. Geometry is expressed in a local bounded box.
     */
    private fun contentPanel() {
        val bounds = contentPanelBounds(width, height, kind == PanelArtworkKind.GROUP_EDGE) ?: return
        val w = bounds.width
        val h = bounds.height
        val left = bounds.left
        val top = bounds.top
        fun x(u: Float) = left + w * u
        fun y(v: Float) = top + h * v
        fun segment(u: Float, v: Float, u2: Float, v2: Float, target: Path = lines) =
            line(target, x(u), y(v), x(u2), y(v2))
        fun dot(u: Float, v: Float, r: Float = 1.6f, target: Path = points) =
            circle(target, x(u), y(v), min(r, h * .13f))
        fun block(u: Float, v: Float, u2: Float, v2: Float, target: Path = shapes, rounded: Boolean = false) {
            if (rounded) target.addRoundRect(x(u), y(v), x(u2), y(v2), 2f, 2f, Path.Direction.CW)
            else target.addRect(x(u), y(v), x(u2), y(v2), Path.Direction.CW)
        }
        fun ribbon(u: Float, v: Float, u2: Float, v2: Float, thickness: Float, target: Path = shapes) =
            stripe(target, x(u), y(v), x(u2), y(v2), thickness)
        fun arc(u: Float, v: Float, u2: Float, v2: Float, bend: Float = .0f, target: Path = lines) {
            target.moveTo(x(u), y(v))
            target.quadTo(x((u + u2) / 2), y(bend), x(u2), y(v2))
        }
        fun angular(u: Float, v: Float, midU: Float, midV: Float, endU: Float, endV: Float) {
            lines.moveTo(x(u), y(v))
            lines.lineTo(x(midU), y(midV))
            lines.lineTo(x(endU), y(endV))
        }

        when (variant) {
            PanelVariant.ROUTE -> when (style) {
                VisualTheme.Y2K_FUTURISM -> {
                    arc(.08f, .76f, .86f, .30f, -.1f); arc(.24f, .90f, .96f, .38f, .12f)
                }
                VisualTheme.K_DESIGN -> {
                    angular(.06f, .68f, .42f, .34f, .9f, .34f); dot(.42f, .34f, 2.6f); dot(.90f, .34f)
                }
                VisualTheme.HALFTONE -> {
                    ribbon(.12f, .91f, .66f, .19f, 5f); fadeDots(x(.55f), y(.48f), w * .35f, h * .38f, 3.5f)
                }
                VisualTheme.HYPERBLOOM -> {
                    arc(.10f, .64f, .88f, .48f, -.28f); dot(.68f, .31f, 3.1f, shapes)
                }
                VisualTheme.NEO_SWISS -> {
                    segment(.05f, .75f, .67f, .75f); segment(.67f, .75f, .95f, .22f); dot(.95f, .22f, 1.4f)
                }
                VisualTheme.SODA_POP -> {
                    arc(.1f, .28f, .89f, .73f, 1.10f); dot(.29f, .27f, 2.6f); dot(.72f, .19f, 1.4f)
                }
                VisualTheme.WIZARD_CASTLE -> {
                    arc(.1f, .88f, .9f, .88f, -.54f); dot(.5f, .36f, 2.2f); sparkle(x(.9f), y(.30f), min(4f, h * .19f))
                }
                VisualTheme.WEB_SLINGER -> {
                    angular(.05f, .93f, .47f, .20f, .95f, .63f); segment(.47f, .20f, .7f, .95f)
                }
                VisualTheme.MECH_ARMOR -> {
                    angular(.03f, .80f, .34f, .34f, .94f, .34f); segment(.48f, .64f, .94f, .64f)
                }
                VisualTheme.NEON_CLAW -> {
                    ribbon(.17f, .92f, .63f, .07f, 2.7f); ribbon(.36f, .92f, .83f, .07f, 1.5f)
                }
                VisualTheme.AERO_CHARGE -> {
                    ribbon(.04f, .70f, .76f, .25f, 4f); segment(.31f, .87f, .94f, .48f)
                }
                VisualTheme.FLAT_UI -> {
                    block(.08f, .55f, .34f, .85f); block(.34f, .34f, .60f, .55f); block(.60f, .13f, .86f, .34f, points)
                }
                VisualTheme.MINIMAL_UI -> segment(.08f, .5f, .92f, .5f)
                VisualTheme.CLAYMORPHISM -> {
                    block(.11f, .48f, .66f, .85f, rounded = true); dot(.77f, .35f, 4f, shapes)
                }
                VisualTheme.NEUBRUTALISM -> {
                    block(.12f, .54f, .88f, .79f); segment(.36f, .12f, .36f, .96f)
                }
                VisualTheme.MAKING_IT_MOVE -> {
                    angular(.06f, .8f, .41f, .28f, .90f, .72f); dot(.06f, .8f); dot(.41f, .28f, 2.6f); dot(.90f, .72f)
                }
            }
            PanelVariant.TELEMETRY -> {
                // A data-register fragment, with different marks matching the design material.
                // It is deliberately a short, unlabelled trim, never a second operational gauge.
                for (i in 0..4) {
                    val u = .13f + .18f * i
                    val tall = i == 0 || i == 4
                    when (style) {
                        VisualTheme.HALFTONE, VisualTheme.WEB_SLINGER, VisualTheme.MAKING_IT_MOVE -> {
                            dot(u, .45f, if (tall) 2.2f else 1.3f)
                            dot(u, .73f, 1.1f)
                        }
                        VisualTheme.HYPERBLOOM, VisualTheme.SODA_POP, VisualTheme.CLAYMORPHISM ->
                            dot(u, .59f, if (tall) 3.2f else 1.8f, shapes)
                        VisualTheme.K_DESIGN, VisualTheme.FLAT_UI -> block(u - .045f, .26f, u + .045f, .72f, if (tall) points else shapes)
                        VisualTheme.NEUBRUTALISM -> block(u - .058f, if (tall) .2f else .4f, u + .058f, .84f)
                        VisualTheme.NEON_CLAW, VisualTheme.AERO_CHARGE -> segment(u - .05f, .8f, u + .04f, if (tall) .15f else .35f)
                        VisualTheme.NEO_SWISS, VisualTheme.MINIMAL_UI -> segment(u, .55f, u, if (tall) .25f else .39f)
                        VisualTheme.WIZARD_CASTLE -> dot(u, .54f, if (tall) 2.4f else 1.3f, if (tall) shapes else points)
                        VisualTheme.Y2K_FUTURISM, VisualTheme.MECH_ARMOR -> {
                            segment(u - .03f, .82f, u + .04f, .35f)
                            if (tall) dot(u + .04f, .18f)
                        }
                    }
                }
            }
            PanelVariant.CONTROLS -> when (style) {
                VisualTheme.Y2K_FUTURISM, VisualTheme.MECH_ARMOR -> {
                    angular(.12f, .88f, .12f, .30f, .45f, .30f); angular(.62f, .11f, .92f, .11f, .92f, .66f)
                }
                VisualTheme.K_DESIGN, VisualTheme.FLAT_UI -> {
                    block(.14f, .25f, .43f, .43f, rounded = style == VisualTheme.K_DESIGN)
                    block(.58f, .60f, .87f, .80f, points); dot(.85f, .32f)
                }
                VisualTheme.HALFTONE, VisualTheme.MAKING_IT_MOVE ->
                    fadeDots(x(.12f), y(.12f), w * .77f, h * .72f, if (style == VisualTheme.HALFTONE) 3.7f else 5f)
                VisualTheme.HYPERBLOOM, VisualTheme.CLAYMORPHISM -> {
                    block(.09f, .25f, .90f, .76f, rounded = true); dot(.75f, .5f, 3.0f, points)
                }
                VisualTheme.NEO_SWISS, VisualTheme.MINIMAL_UI -> {
                    segment(.12f, .36f, .92f, .36f); segment(.42f, .68f, .92f, .68f)
                }
                VisualTheme.SODA_POP -> {
                    dot(.27f, .57f, 3.4f, shapes); dot(.56f, .31f, 2.1f); segment(.66f, .75f, .93f, .75f)
                }
                VisualTheme.WIZARD_CASTLE -> {
                    segment(.07f, .36f, .42f, .36f); segment(.57f, .72f, .93f, .72f)
                    sparkle(x(.50f), y(.49f), min(3.7f, h * .18f))
                }
                VisualTheme.WEB_SLINGER -> {
                    angular(.13f, .13f, .13f, .88f, .46f, .88f); angular(.55f, .13f, .91f, .13f, .91f, .88f)
                    segment(.29f, .12f, .72f, .88f)
                }
                VisualTheme.NEON_CLAW, VisualTheme.AERO_CHARGE -> {
                    ribbon(.10f, .66f, .35f, .28f, 3f); ribbon(.65f, .86f, .94f, .48f, 2f)
                }
                VisualTheme.NEUBRUTALISM -> {
                    block(.16f, .22f, .38f, .78f); block(.55f, .22f, .88f, .78f, lines)
                }
            }
            PanelVariant.PERSONAL -> when (style) {
                VisualTheme.Y2K_FUTURISM -> {
                    arc(.19f, .78f, .86f, .73f, -.48f); dot(.53f, .42f, 2.1f)
                }
                VisualTheme.K_DESIGN -> {
                    dot(.32f, .56f, 4.0f, shapes); block(.53f, .30f, .89f, .73f, rounded = true)
                }
                VisualTheme.HALFTONE -> {
                    ribbon(.12f, .94f, .46f, .09f, 4f); ribbon(.54f, .94f, .84f, .09f, 4f)
                }
                VisualTheme.HYPERBLOOM -> {
                    arc(.06f, .50f, .91f, .51f, 1.28f); sparkle(x(.51f), y(.35f), min(4f, h * .22f))
                }
                VisualTheme.NEO_SWISS -> {
                    block(.32f, .16f, .60f, .83f, lines); segment(.65f, .20f, .90f, .20f)
                }
                VisualTheme.SODA_POP -> {
                    arc(.17f, .78f, .85f, .78f, -.6f); dot(.51f, .43f, 3.2f, shapes)
                }
                VisualTheme.WIZARD_CASTLE -> {
                    sparkle(x(.5f), y(.48f), min(5f, h * .23f)); dot(.22f, .65f); dot(.78f, .28f)
                }
                VisualTheme.WEB_SLINGER -> {
                    segment(.08f, .62f, .88f, .30f); fadeDots(x(.45f), y(.48f), w * .45f, h * .35f, 3.5f)
                }
                VisualTheme.MECH_ARMOR -> {
                    angular(.19f, .23f, .48f, .82f, .79f, .23f); dot(.48f, .20f, 2.6f, shapes)
                }
                VisualTheme.NEON_CLAW -> {
                    ribbon(.08f, .82f, .47f, .18f, 3f); dot(.74f, .51f, 2.9f)
                }
                VisualTheme.AERO_CHARGE -> {
                    angular(.10f, .65f, .40f, .28f, .90f, .65f); segment(.56f, .86f, .91f, .86f)
                }
                VisualTheme.FLAT_UI -> {
                    block(.22f, .22f, .47f, .75f); dot(.72f, .52f, 3.5f, points)
                }
                VisualTheme.MINIMAL_UI -> {
                    dot(.50f, .5f, 2.8f); segment(.64f, .50f, .86f, .50f)
                }
                VisualTheme.CLAYMORPHISM -> {
                    dot(.33f, .60f, 4f, shapes); dot(.58f, .43f, 3f, points); dot(.79f, .61f, 2f, shapes)
                }
                VisualTheme.NEUBRUTALISM -> {
                    block(.22f, .19f, .70f, .83f, lines); block(.30f, .31f, .79f, .96f)
                }
                VisualTheme.MAKING_IT_MOVE -> {
                    angular(.05f, .71f, .42f, .19f, .93f, .71f); dot(.42f, .19f, 3f); segment(.18f, .83f, .78f, .83f)
                }
            }
            PanelVariant.DEFAULT -> Unit
        }
    }

    private fun activeMark() {
        val middle = width * .5f
        val y = height - 4
        when (style) {
            VisualTheme.HALFTONE, VisualTheme.NEON_CLAW, VisualTheme.AERO_CHARGE, VisualTheme.NEUBRUTALISM ->
                stripe(shapes, middle - 9, y, middle - 6, y - 3, 15f)
            VisualTheme.K_DESIGN, VisualTheme.SODA_POP, VisualTheme.FLAT_UI -> {
                circle(shapes, middle - 4, y - 1.2f, 1.7f)
                circle(points, middle + 4, y - 1.2f, 1.7f)
            }
            VisualTheme.HYPERBLOOM, VisualTheme.WIZARD_CASTLE, VisualTheme.CLAYMORPHISM ->
                shapes.addRoundRect(middle - 9, y - 2.5f, middle + 9, y, 2f, 2f, Path.Direction.CW)
            VisualTheme.MINIMAL_UI, VisualTheme.MAKING_IT_MOVE ->
                line(lines, middle - 12, y - 1, middle + 12, y - 1)
            else -> line(lines, middle - 10, y - 1, middle + 10, y - 1)
        }
    }

    private fun gauge() {
        val span = min(width * .16f, 48f)
        val x = width - span
        when (style) {
            VisualTheme.Y2K_FUTURISM, VisualTheme.MECH_ARMOR, VisualTheme.MAKING_IT_MOVE -> {
                lines.moveTo(x, 4f)
                lines.lineTo(width - 7, 4f)
                lines.lineTo(width - 4, 13f)
                lines.lineTo(width - 4, height * .55f)
                highlight.moveTo(x, height - 5)
                highlight.lineTo(width - 7, height - 5)
            }
            VisualTheme.HALFTONE, VisualTheme.NEO_SWISS, VisualTheme.NEON_CLAW, VisualTheme.AERO_CHARGE, VisualTheme.MINIMAL_UI, VisualTheme.NEUBRUTALISM -> {
                for (i in 0..5) {
                    val y = height * (.22f + i * .11f)
                    line(lines, width - (if (i % 3 == 0) 14 else 9), y, width - 5, y)
                }
            }
            VisualTheme.K_DESIGN, VisualTheme.SODA_POP, VisualTheme.FLAT_UI ->
                for (i in 0..2) circle(points, width - 9, height * (.31f + i * .16f), 2f)
            VisualTheme.HYPERBLOOM, VisualTheme.WIZARD_CASTLE, VisualTheme.WEB_SLINGER, VisualTheme.CLAYMORPHISM -> {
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
            VisualTheme.Y2K_FUTURISM, VisualTheme.MECH_ARMOR, VisualTheme.MAKING_IT_MOVE -> {
                line(lines, x - 28, y, x - 5, y)
                line(highlight, x - 21, y + 4, x + 1, y + 4)
            }
            VisualTheme.K_DESIGN, VisualTheme.SODA_POP, VisualTheme.FLAT_UI -> {
                circle(shapes, x - 10, y, 4f)
                circle(points, x, y, 2f)
            }
            VisualTheme.HALFTONE, VisualTheme.WEB_SLINGER -> fadeDots(x - 31, y - 5, 36f, 13f, 4f)
            VisualTheme.HYPERBLOOM, VisualTheme.WIZARD_CASTLE, VisualTheme.CLAYMORPHISM -> sparkle(x, y + 1, 6f)
            VisualTheme.NEO_SWISS, VisualTheme.NEON_CLAW, VisualTheme.AERO_CHARGE, VisualTheme.MINIMAL_UI, VisualTheme.NEUBRUTALISM ->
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
