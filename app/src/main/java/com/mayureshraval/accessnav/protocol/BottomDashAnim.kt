package com.mayureshraval.accessnav.protocol

import java.util.Locale

/**
 * Stopwatch and bottom-row dot-matrix animations formatted for Suzuki's cluster display:
 *
 * - **Two-Row 12 + 12 (`'6'` Hello channel)**: Upper line holds 12 chars (`0..11`),
 *   lower line wraps the trailing 8–12 chars (`toHello20()` packs the 20-byte `'6'` frame).
 * - **Nav Triptych (`'1'` Nav channel)**: Classic `4 | 6 | 4` fields (`Distance | ETA | Remaining`).
 */
object BottomDashAnim {

    const val LINE_WIDTH = 12
    const val HELLO_MAX = 20

    data class TwoRow12(val top12: String, val bot12: String) {
        fun toHello20(): String =
            (top12.padEnd(LINE_WIDTH, ' ').take(LINE_WIDTH) + bot12.padEnd(LINE_WIDTH, ' ').take(8))
                .take(HELLO_MAX)
    }

    data class AsciiTriptych(val left4: String, val mid6: String, val right4: String)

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
        val mid6 = String.format(Locale.US, "%02d%02d%02d", mins, secs, centis)
        val right4 = String.format(Locale.US, "%04d", totalSecs.coerceAtMost(9999))
        return AsciiTriptych(left4, mid6, right4)
    }

    /** Formats a crisp 12-up / 12-down stopwatch display. */
    fun formatStopwatchTwoRow12(elapsedMs: Long, running: Boolean, lapCount: Int = 0): TwoRow12 {
        val clamped = elapsedMs.coerceAtLeast(0L)
        val totalSecs = (clamped / 1000L).toInt()
        val mins = (totalSecs / 60).coerceAtMost(999)
        val secs = totalSecs % 60
        val centis = ((clamped % 1000L) / 10L).toInt()
        val top12 = String.format(Locale.US, "SW %02d:%02d.%02d", mins, secs, centis)
            .padEnd(LINE_WIDTH, ' ')
            .take(LINE_WIDTH)
        val state = if (running) "RUN" else "PAUS"
        val lapStr = if (lapCount > 0) " L${lapCount.coerceAtMost(99)}" else ""
        val bot12 = "$state$lapStr".padEnd(LINE_WIDTH, ' ').take(LINE_WIDTH)
        return TwoRow12(top12, bot12)
    }

    data class AsciiAnimPreset(
        val id: String,
        val name: String,
        val badge: String,
        val frames4_6_4: List<AsciiTriptych>,
        val frames12x2: List<TwoRow12>,
    )

    private fun lineWithDot(pos: Int, mark: Char = '=', fill: Char = '-'): String =
        buildString(LINE_WIDTH) {
            for (i in 0 until LINE_WIDTH) append(if (i == pos) mark else fill)
        }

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
                AsciiTriptych("----", "--=---", "----"),
                AsciiTriptych("----", "----=-", "----"),
                AsciiTriptych("----", "------", "=---"),
                AsciiTriptych("----", "------", "--=-"),
                AsciiTriptych("----", "------", "---="),
                AsciiTriptych("----", "----=-", "----"),
                AsciiTriptych("----", "--=---", "----"),
            ),
            frames12x2 = (0 until 12).map { p ->
                TwoRow12(lineWithDot(p, '=', '-'), lineWithDot(11 - p, '=', '-'))
            } + (10 downTo 1).map { p ->
                TwoRow12(lineWithDot(p, '=', '-'), lineWithDot(11 - p, '=', '-'))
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
                AsciiTriptych("----", "--COOO", "OOOO"),
                AsciiTriptych("----", "----CO", "OOOO"),
                AsciiTriptych("----", "------", "COOO"),
                AsciiTriptych("----", "------", "--CO"),
                AsciiTriptych("----", "------", "---C"),
            ),
            frames12x2 = (0 until 8).map { p ->
                val chomp = if (p % 2 == 0) 'C' else 'c'
                val top = buildString(12) {
                    for (i in 0 until 12) append(if (i < p) '-' else if (i == p) chomp else 'o')
                }
                val bot = buildString(12) {
                    for (i in 0 until 12) append(if (i == (p + 2)) chomp else if (i > (p + 2)) 'o' else '-')
                }
                TwoRow12(top, bot)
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
            frames12x2 = listOf(
                TwoRow12("|ACCESS 125|", "|ABS  RIDE |"),
                TwoRow12("/ACCESS 125/", "/ABS  RIDE /"),
                TwoRow12("-ACCESS 125-", "-ABS  RIDE -"),
                TwoRow12("\\ACCESS 125\\", "\\ABS  RIDE \\"),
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
            frames12x2 = listOf(
                TwoRow12("____________", "____________"),
                TwoRow12("_/\\_________", "_________\\/ "),
                TwoRow12("____/\\______", "______\\/____"),
                TwoRow12("_______/\\___", "___\\/_______"),
                TwoRow12("__________/\\", "\\/__________"),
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
            frames12x2 = listOf(
                TwoRow12(".:|:..:|:..:", ":|:..:|:..:|"),
                TwoRow12(":|::.:|::.:|", "|::.:|::.:|:"),
                TwoRow12("|::..|::..|:", ".:|:..:|::.:"),
                TwoRow12(".::|.:|:.:|:", "|:..:|::.|::"),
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
            ),
            frames12x2 = listOf(
                TwoRow12("COUNTDOWN 3 ", "READY       "),
                TwoRow12("COUNTDOWN 2 ", "SET...      "),
                TwoRow12("COUNTDOWN 1 ", "IGNITE      "),
                TwoRow12(">>>ACCESS>>>", "125 GO!     "),
                TwoRow12(">>>RIDE SAFE", "ALWAYS>>    "),
            ),
        ),
    )

    /** Smoothly scrolls banner text across 12 upper characters + 8–12 lower characters. */
    fun tickerTwoRow12(text: String, step: Int): TwoRow12 {
        val clean = text.trim().ifEmpty { "ACCESS 125 ABS READY" }
        val padded = "$clean   ***   "
        val minLen = 24
        val buf = if (padded.length < minLen) padded.padEnd(minLen, ' ') else padded
        val start = ((step % buf.length) + buf.length) % buf.length
        val doubled = buf + buf
        val top12 = doubled.substring(start, start + LINE_WIDTH)
        val bot12 = doubled.substring(start + LINE_WIDTH, start + LINE_WIDTH + LINE_WIDTH)
        return TwoRow12(top12, bot12)
    }
}
