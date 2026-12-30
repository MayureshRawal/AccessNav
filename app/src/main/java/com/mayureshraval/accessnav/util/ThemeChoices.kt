package com.mayureshraval.accessnav.util

/** Compatibility with backups and installs that stored a graphic design as their colour mode. */
internal object ThemeChoices {
    data class Selection(val mode: Int, val style: Int)

    fun migrate(value: Int): Selection = when (value) {
        Prefs.THEME_Y2K_FUTURISM -> Selection(Prefs.THEME_NORDIC, value)
        Prefs.THEME_K_DESIGN -> Selection(Prefs.THEME_LIGHT, value)
        Prefs.THEME_HALFTONE, Prefs.THEME_HYPERBLOOM -> Selection(Prefs.THEME_DARK, value)
        Prefs.THEME_NEO_SWISS -> Selection(Prefs.THEME_PAPER, value)
        in Prefs.THEME_SYSTEM..Prefs.THEME_POLYMORPHIC -> Selection(value, 0)
        else -> Selection(Prefs.THEME_SYSTEM, 0)
    }
}
