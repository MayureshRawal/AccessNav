package com.mayureshraval.accessnav.util

/**
 * The rider's Dash Test verdicts for protocol codes: for each one ("s2" nav
 * status 2, "mX" message app X), whether the dash showed something. Stored as
 * a compact string ("s2:Y,mX:N").
 */
class CodeMarks(private val marks: Map<String, Boolean> = emptyMap()) {

    operator fun get(key: String): Boolean? = marks[key]

    fun with(key: String, shows: Boolean?): CodeMarks =
        CodeMarks(if (shows == null) marks - key else marks + (key to shows))

    fun encode(): String = marks.toSortedMap().entries.joinToString(",") { "${it.key}:${if (it.value) 'Y' else 'N'}" }

    /** Plain-text lines for sharing, or empty when nothing is marked. */
    fun summary(): String = buildString {
        if (marks.isEmpty()) return@buildString
        append("Protocol Test:\n")
        for ((k, v) in marks.toSortedMap()) {
            val what = when (k[0]) {
                's' -> "Nav status ${k.drop(1)}"
                'm' -> "Message app ${k.drop(1)}"
                else -> k
            }
            append(what).append(": ").append(if (v) "shows something" else "shows nothing").append('\n')
        }
    }

    companion object {
        fun status(code: Char) = "s$code"
        fun message(app: Char) = "m$app"

        fun decode(s: String?): CodeMarks {
            if (s.isNullOrBlank()) return CodeMarks()
            val map = HashMap<String, Boolean>()
            for (part in s.split(',')) {
                val (k, v) = part.split(':').takeIf { it.size == 2 } ?: continue
                if (k.isNotBlank() && (v == "Y" || v == "N")) map[k.trim()] = v == "Y"
            }
            return CodeMarks(map)
        }
    }
}
