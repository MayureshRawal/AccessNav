package com.mayureshraval.accessnav.protocol

/**
 * Pure-Kotlin 14x8 pixel art editor model, emoji/icon presets, bitmap
 * downscaler helper, and Suzuki dash converters:
 *
 * 1. Real dot-matrix ASCII Art output (`toNavigationAscii`, 4 + 6 + 4 chars via
 *    `'1'` navigationText, plus `toGreeting20` 20-char line for call/hello frames).
 * 2. Experimental `65..255` left-strip byte mapping (`toByteStrip`) for probing
 *    unassigned cluster ROM slots `65..255` alongside your pixel grid.
 */
object PixelArtDash {

    const val GRID_W = 14
    const val GRID_H = 8

    data class Preset(val name: String, val badge: String, val rows: List<String>)

    val PRESETS = listOf(
        Preset(
            "Heart",
            "❤",
            listOf(
                "..###....###..",
                ".#####..#####.",
                "##############",
                "##############",
                ".############.",
                "..##########..",
                "....######....",
                "......##......",
            ),
        ),
        Preset(
            "Smiley",
            "😊",
            listOf(
                "....######....",
                "..##......##..",
                ".#..#....#..#.",
                ".#..........#.",
                ".#.#......#.#.",
                ".#..######..#.",
                "..##......##..",
                "....######....",
            ),
        ),
        Preset(
            "Scooter",
            "🛵",
            listOf(
                ".........###..",
                "........##.#..",
                "..#####.##....",
                ".#######.###..",
                "############..",
                "##..####..##..",
                ".##......##...",
                "..............",
            ),
        ),
        Preset(
            "Bolt",
            "⚡",
            listOf(
                "......#####...",
                ".....#####....",
                "....#####.....",
                "...#########..",
                "......#####...",
                ".....####.....",
                "....###.......",
                "...##.........",
            ),
        ),
        Preset(
            "Star",
            "★",
            listOf(
                "......##......",
                ".....####.....",
                "##############",
                "..##########..",
                "...########...",
                "..####..####..",
                ".###......###.",
                "..............",
            ),
        ),
        Preset(
            "Fuel",
            "⛽",
            listOf(
                "..#######.....",
                "..#.....#.#...",
                "..#.....#..#..",
                "..#######..#..",
                "..#######..#..",
                "..#######.##..",
                "..#######.....",
                ".#########....",
            ),
        ),
        Preset(
            "Skull",
            "💀",
            listOf(
                "...########...",
                "..##########..",
                ".###..##..###.",
                ".###..##..###.",
                "..##########..",
                "...########...",
                "....#.##.#....",
                "....#.##.#....",
            ),
        ),
        Preset(
            "Access S",
            "S",
            listOf(
                "......##......",
                "....######....",
                "..###.........",
                "...########...",
                "........###...",
                "....######....",
                "......##......",
                "..............",
            ),
        ),
    )

    fun emptyGrid(): Array<BooleanArray> = Array(GRID_H) { BooleanArray(GRID_W) }

    fun fromPreset(preset: Preset): Array<BooleanArray> {
        val g = emptyGrid()
        for (y in 0 until minOf(GRID_H, preset.rows.size)) {
            val row = preset.rows[y]
            for (x in 0 until minOf(GRID_W, row.length)) {
                g[y][x] = row[x] == '#'
            }
        }
        return g
    }

    /**
     * Converts a luminance [0..255] matrix (rows = GRID_H, cols = GRID_W) into a
     * binary pixel grid using [threshold] (and optional [invert]).
     */
    fun thresholdLuminance(luma: Array<IntArray>, threshold: Int = 128, invert: Boolean = false): Array<BooleanArray> {
        val g = emptyGrid()
        for (y in 0 until minOf(GRID_H, luma.size)) {
            for (x in 0 until minOf(GRID_W, luma[y].size)) {
                val lit = if (invert) luma[y][x] >= threshold else luma[y][x] < threshold
                g[y][x] = lit
            }
        }
        return g
    }

    /**
     * Packs each column (x in 0..13) of the 8-row grid into ASCII density art
     * split into Suzuki's 3 dot-matrix fields: (4 chars, 6 chars, 4 chars).
     */
    data class AsciiTriptych(val left4: String, val mid6: String, val right4: String)

    fun toAsciiTriptych(grid: Array<BooleanArray>): AsciiTriptych {
        val row4Top = StringBuilder(4)
        val row6Mid = StringBuilder(6)
        val row4Bot = StringBuilder(4)
        // Compress 14 columns cleanly across the 14 visible ASCII slots:
        // Columns 0..3 -> Turn (4), Columns 4..9 -> ETA (6), Columns 10..13 -> Remaining (4)
        for (x in 0 until GRID_W) {
            val ch = columnGlyph(grid, x)
            when {
                x < 4 -> row4Top.append(ch)
                x < 10 -> row6Mid.append(ch)
                else -> row4Bot.append(ch)
            }
        }
        return AsciiTriptych(row4Top.toString(), row6Mid.toString(), row4Bot.toString())
    }

    private fun columnGlyph(grid: Array<BooleanArray>, x: Int): Char {
        var topLit = 0
        var midLit = 0
        var botLit = 0
        for (y in 0 until GRID_H) {
            if (!grid[y][x]) continue
            when {
                y <= 2 -> topLit++
                y <= 5 -> midLit++
                else -> botLit++
            }
        }
        val total = topLit + midLit + botLit
        return when {
            total == 0 -> ' '
            total >= 6 -> '#'
            total >= 4 -> 'O'
            topLit > 0 && botLit > 0 -> ':'
            topLit >= 2 && botLit == 0 -> '^'
            botLit >= 2 && topLit == 0 -> '_'
            midLit >= 2 -> '-'
            else -> '.'
        }
    }

    /** Builds a 20-char ASCII pattern for the Call/Hello marquee display. */
    fun toBanner20(grid: Array<BooleanArray>): String {
        val sb = StringBuilder(GRID_W)
        for (x in 0 until GRID_W) sb.append(columnGlyph(grid, x))
        return sb.toString().padEnd(20, ' ').take(20)
    }

    /**
     * Maps the 14 pixel columns into custom `65..255` raw icon-ID probe bytes
     * (filtering empty columns or returning 14 step bytes starting at 65) so you
     * can test how each pattern affects the blank-left strip region.
     */
    fun toProbeByteSequence(grid: Array<BooleanArray>, baseByte: Int = 65): List<Int> {
        val safeBase = baseByte.coerceIn(65, 255)
        val out = ArrayList<Int>(GRID_W)
        for (x in 0 until GRID_W) {
            var colMask = 0
            for (y in 0 until GRID_H) {
                if (grid[y][x]) colMask = colMask or (1 shl y)
            }
            if (colMask != 0) {
                val mapped = 65 + ((colMask + safeBase) % (255 - 65 + 1))
                out += mapped
            }
        }
        return if (out.isEmpty()) listOf(safeBase) else out
    }
}
