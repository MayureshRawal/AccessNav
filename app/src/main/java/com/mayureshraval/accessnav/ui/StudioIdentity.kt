package com.mayureshraval.accessnav.ui

import java.security.MessageDigest

/** Durable semantic IDs for authored nodes, and fail-closed fallbacks for anonymous layout nodes. */
internal object StudioIdentity {
    enum class Policy { FULL, APPEARANCE_ONLY, PROTECTED }

    val essentialHomeSections = setOf("connect", "bonded", "low_range", "panel", "chips", "ride")
    fun ridingSurface(tab: String) = tab == "RIDE" || tab == "MAPS"
    fun safeHomeHidden(hidden: Set<String>) = hidden - essentialHomeSections

    fun stable(scope: String, semantic: String): String = "stable:${scope}:${semantic}"

    /** A generic path is deliberately version-, screen-, and structure-scoped. Never reuse a raw positional path. */
    fun guarded(version: String, scope: String, trail: String, signature: String): String =
        "${guardedPrefix(version)}${digest("$scope\u0000$trail\u0000$signature")}"

    fun guardedPrefix(version: String) = "layout:${digest(version)}:"
    fun staleGuarded(key: String, version: String) = key.startsWith("layout:") && !key.startsWith(guardedPrefix(version))

    fun legacyPositional(key: String) = key == "bar" || key == "0" ||
        key.matches(Regex("(?:bar|0)(?:\\.\\d+)+"))

    /** Imported tab colors cannot make essential text the same color as its background. */
    fun readableForeground(requested: Int, background: Int, fallback: Int): Int {
        fun luminance(c: Int): Double {
            fun channel(shift: Int): Double {
                val n = ((c ushr shift) and 255) / 255.0
                return if (n <= 0.04045) n / 12.92 else Math.pow((n + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
        }
        fun contrast(fg: Int): Double {
            if ((fg ushr 24) != 255) return 0.0
            val a = luminance(fg); val b = luminance(background)
            return (maxOf(a, b) + .05) / (minOf(a, b) + .05)
        }
        return when {
            contrast(requested) >= 4.5 -> requested
            contrast(fallback) >= 4.5 -> fallback
            contrast(0xff000000.toInt()) >= contrast(0xffffffff.toInt()) -> 0xff000000.toInt()
            else -> 0xffffffff.toInt()
        }
    }

    fun digest(value: String): String {
        val chars = "0123456789abcdef"
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return buildString(bytes.size * 2) {
            for (byte in bytes) {
                val n = byte.toInt() and 255
                append(chars[n ushr 4]); append(chars[n and 15])
            }
        }
    }
}
