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

    /**
     * Formats an elapsed stopwatch duration (ms) cleanly into Suzuki's 3 Nav fields
     * (`4` chars turn, `6` chars ETA, `4` chars remaining) avoiding spaces where digits fit.
     */
    fun formatStopwatchTriptych(elapsedMs: Long, lapCount: Int = 0): AsciiTriptych {
        val clamped = elapsedMs.coerceAtLeast(0L)
        val totalTenths = clamped / 100L
        val centis = ((clamped % 1000L) / 10L).toInt()
        val totalSecs = (clamped / 1000L).toInt()
        val mins = (totalSecs / 60).coerceAtMost(99)
        val secs = totalSecs % 60
        val left4 = if (lapCount > 0) {
            "LAP${lapCount.coerceAtMost(9)}"
        } else {
            "SW${totalTenths.coerceAtMost(99).toString().padStart(2, '0')}"
        }
        val mid6 = String.format(java.util.Locale.US, "%02d%02d%02d", mins, secs, centis)
        val right4 = String.format(java.util.Locale.US, "%04d", totalSecs.coerceAtMost(9999))
        return AsciiTriptych(left4, mid6, right4)
    }

    /** Formats a 20-char ASCII stopwatch line for Hello `'6'` or Call `'2'` screens. */
    fun formatStopwatchBanner20(elapsedMs: Long, running: Boolean, lapCount: Int = 0): String {
        val clamped = elapsedMs.coerceAtLeast(0L)
        val totalSecs = (clamped / 1000L).toInt()
        val mins = (totalSecs / 60).coerceAtMost(999)
        val secs = totalSecs % 60
        val tenths = ((clamped % 1000L) / 100L).toInt()
        val stateTag = if (running) "RUN" else "PAUS"
        val lapTag = if (lapCount > 0) " L${lapCount.coerceAtMost(99)}" else ""
        val raw = String.format(java.util.Locale.US, "SW %02d:%02d.%d %s%s", mins, secs, tenths, stateTag, lapTag)
        return raw.padEnd(20, ' ').take(20)
    }

    data class AsciiAnimPreset(
        val id: String,
        val name: String,
        val badge: String,
        val frames4_6_4: List<AsciiTriptych>,
        val frames20: List<String>,
    )

    val ANIMATIONS: List<AsciiAnimPreset> = listOf(
        AsciiAnimPreset(
            id = "scanner",
            name = "Scanner",
            badge = "↔",
            frames4_6_4 = listOf(
                AsciiTriptych("=---", "------", "----"),
                AsciiTriptych("-=--", "------", "----"),
                AsciiTriptych("--=-", "------", "----"),
                AsciiTriptych("---=", "------", "----"),
                AsciiTriptych("----", "=-----", "----"),
                AsciiTriptych("----", "-=----", "----"),
                AsciiTriptych("----", "--=---", "----"),
                AsciiTriptych("----", "---=--", "----"),
                AsciiTriptych("----", "----=-", "----"),
                AsciiTriptych("----", "-----=", "----"),
                AsciiTriptych("----", "------", "=---"),
                AsciiTriptych("----", "------", "-=--"),
                AsciiTriptych("----", "------", "--=-"),
                AsciiTriptych("----", "------", "---="),
                AsciiTriptych("----", "------", "--=-"),
                AsciiTriptych("----", "------", "-=--"),
                AsciiTriptych("----", "------", "=---"),
                AsciiTriptych("----", "-----=", "----"),
                AsciiTriptych("----", "----=-", "----"),
                AsciiTriptych("----", "---=--", "----"),
                AsciiTriptych("----", "--=---", "----"),
                AsciiTriptych("----", "-=----", "----"),
                AsciiTriptych("----", "=-----", "----"),
                AsciiTriptych("---=", "------", "----"),
                AsciiTriptych("--=-", "------", "----"),
                AsciiTriptych("-=--", "------", "----"),
            ),
            frames20 = (0..18).plus(17 downTo 1).map { pos ->
                buildString(20) {
                    for (i in 0 until 20) append(if (i == pos || i == pos + 1) '=' else '-')
                }
            },
        ),
        AsciiAnimPreset(
            id = "pacman",
            name = "Pac-Dash",
            badge = "🟡",
            frames4_6_4 = listOf(
                AsciiTriptych("C...", "OOOOOO", "OOOO"),
                AsciiTriptych("-C..", "OOOOOO", "OOOO"),
                AsciiTriptych("--c.", "OOOOOO", "OOOO"),
                AsciiTriptych("---C", ".OOOOO", "OOOO"),
                AsciiTriptych("----", "-cOOOO", "OOOO"),
                AsciiTriptych("----", "--COOO", "OOOO"),
                AsciiTriptych("----", "---cOO", "OOOO"),
                AsciiTriptych("----", "----CO", "OOOO"),
                AsciiTriptych("----", "-----c", "OOOO"),
                AsciiTriptych("----", "------", "COOO"),
                AsciiTriptych("----", "------", "-cOO"),
                AsciiTriptych("----", "------", "--CO"),
                AsciiTriptych("----", "------", "---C"),
            ),
            frames20 = (0..18).map { pos ->
                val chomp = if (pos % 2 == 0) 'C' else 'c'
                buildString(20) {
                    for (i in 0 until 20) {
                        append(
                            when {
                                i < pos -> '-'
                                i == pos -> chomp
                                else -> 'o'
                            },
                        )
                    }
                }
            },
        ),
        AsciiAnimPreset(
            id = "propeller",
            name = "Propeller",
            badge = "🌀",
            frames4_6_4 = listOf(
                AsciiTriptych("|--|", "SPIN01", "|--|"),
                AsciiTriptych("/--/", "SPIN02", "/--/"),
                AsciiTriptych("----", "SPIN03", "----"),
                AsciiTriptych("\\--\\", "SPIN04", "\\--\\"),
            ),
            frames20 = listOf(
                "| ACCESS 125 ABS  | ",
                "/ ACCESS 125 ABS  / ",
                "- ACCESS 125 ABS  - ",
                "\\ ACCESS 125 ABS  \\ ",
            ),
        ),
        AsciiAnimPreset(
            id = "pulse",
            name = "Heartbeat",
            badge = "💓",
            frames4_6_4 = listOf(
                AsciiTriptych("____", "______", "____"),
                AsciiTriptych("_/\\_", "______", "____"),
                AsciiTriptych("____", "_/\\___", "____"),
                AsciiTriptych("____", "___/\\_", "____"),
                AsciiTriptych("____", "______", "_/\\_"),
                AsciiTriptych("____", "______", "__/\\"),
            ),
            frames20 = listOf(
                "____________________",
                "__/\\________________",
                "_____/\\_____________",
                "_________/\\_________",
                "_____________/\\_____",
                "_________________/\\_",
            ),
        ),
        AsciiAnimPreset(
            id = "equalizer",
            name = "Equalizer",
            badge = "🎵",
            frames4_6_4 = listOf(
                AsciiTriptych(".:|:", "::|::.", ":|:."),
                AsciiTriptych(":|::", ".::|::", "|::."),
                AsciiTriptych("|::.", "::.:|:", ".:|:"),
                AsciiTriptych(".::|", "|:.:|.", "::|."),
            ),
            frames20 = listOf(
                ".:|:..:|:..:|:..:|:.",
                ":|::.:|::.:|::.:|::.",
                "|::..|::..|::..|::..",
                ".:|:..:|::.:|::..:|:",
            ),
        ),
        AsciiAnimPreset(
            id = "rocket",
            name = "Launch",
            badge = "🚀",
            frames4_6_4 = listOf(
                AsciiTriptych("CNT3", "READY.", "0003"),
                AsciiTriptych("CNT2", "SET...", "0002"),
                AsciiTriptych("CNT1", "IGNIT.", "0001"),
                AsciiTriptych(">>>>", "ACCESS", "125!"),
                AsciiTriptych("GO>>", ">>>GO>", ">>>>"),
                AsciiTriptych(">>>>", "MAX>>>", "RPM>"),
            ),
            frames20 = listOf(
                "COUNTDOWN: 3...     ",
                "COUNTDOWN: 2...     ",
                "COUNTDOWN: 1...     ",
                ">>> LAUNCH ACCESS >>",
                "  >>>> RIDE SAFE >>>",
                ">>>>> RIDE SAFE >>>>",
            ),
        ),
    )

    /** Smoothly rotates a banner message across a 20-char LCD window. */
    fun tickerFrame20(text: String, step: Int): String {
        val clean = text.trim().ifEmpty { "ACCESS 125 ABS READY" }
        val padded = "$clean   ***   "
        if (padded.length <= 20) return padded.padEnd(20, ' ').take(20)
        val start = ((step % padded.length) + padded.length) % padded.length
        val doubled = padded + padded
        return doubled.substring(start, start + 20)
    }
}
