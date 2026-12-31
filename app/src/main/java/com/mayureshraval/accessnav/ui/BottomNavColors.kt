package com.mayureshraval.accessnav.ui

/** Bottom navigation contrast must use the color actually behind the icon, not transparent ARGB sentinels. */
internal object BottomNavColors {
    fun composite(over: Int, under: Int): Int {
        val alpha = (over ushr 24) and 255
        fun channel(shift: Int): Int {
            val top = (over ushr shift) and 255
            val base = (under ushr shift) and 255
            return (top * alpha + base * (255 - alpha) + 127) / 255
        }
        return 0xff000000.toInt() or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    data class Colors(val bar: Int, val selectedSurface: Int, val foreground: Int)

    fun resolve(selected: Boolean, hasSelectedFill: Boolean, dock: Int, barFill: Int,
                activeFill: Int, requestedActive: Int, requestedInactive: Int,
                accentText: Int, accent: Int, inactive: Int, text: Int): Colors {
        val bar = composite(barFill, dock)
        val selectedSurface = if (hasSelectedFill) composite(activeFill, bar) else bar
        val background = if (selected) selectedSurface else bar
        val preferred = if (selected) requestedActive.takeIf { it != 0 } ?: accentText
            else requestedInactive.takeIf { it != 0 } ?: inactive
        // Try the theme accent before falling back to neutral text when a custom color is unreadable.
        val secondary = if (selected) {
            val accessibleAccent = StudioIdentity.readableForeground(accentText, background, accent)
            if (accessibleAccent == accentText || accessibleAccent == accent) accessibleAccent
            else StudioIdentity.readableForeground(0xff36d9ed.toInt(), background, text)
        } else text
        val fg = StudioIdentity.readableForeground(preferred, background, secondary)
        return Colors(bar, selectedSurface, fg)
    }
}
