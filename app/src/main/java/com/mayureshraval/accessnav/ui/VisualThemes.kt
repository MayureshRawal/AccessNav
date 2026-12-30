package com.mayureshraval.accessnav.ui

import android.content.Context
import android.graphics.Typeface
import com.mayureshraval.accessnav.R
import com.mayureshraval.accessnav.util.Prefs

private fun themeColors(vararg values: Long) = IntArray(values.size) { values[it].toInt() }

/** Artwork and typography for the built-in graphic themes. */
internal enum class VisualTheme(
    val id: Int,
    val title: String,
    val fontName: String,
    val asset: String,
    val variableFont: Boolean,
    val cornerScale: Float,
    val accent: IntArray,
    val wallpaper: Int,
    val thumbnail: Int,
) {
    Y2K_FUTURISM(
        Prefs.THEME_Y2K_FUTURISM, "Y2K Futurism", "Oxanium", "y2k_futurism", true,
        .63f,
        themeColors(0xFF93DDFF, 0xFFA3E8FE, 0xFFC9F84B, 0xFF08182C),
        R.drawable.theme_y2k_futurism, R.drawable.theme_y2k_futurism_preview,
    ),
    K_DESIGN(
        Prefs.THEME_K_DESIGN, "K-Design", "Space Grotesk", "k_design", true,
        .94f,
        themeColors(0xFF2448D8, 0xFF2B52DF, 0xFF1F359A, 0xFFFFFFFF),
        R.drawable.theme_k_design, R.drawable.theme_k_design_preview,
    ),
    HALFTONE(
        Prefs.THEME_HALFTONE, "Halftone", "Barlow Condensed", "halftone", false,
        .60f,
        themeColors(0xFFBCFA42, 0xFFD3FA83, 0xFF77D94A, 0xFF14210B),
        R.drawable.theme_halftone, R.drawable.theme_halftone_preview,
    ),
    HYPERBLOOM(
        Prefs.THEME_HYPERBLOOM, "Hyperbloom", "Bricolage Grotesque", "hyperbloom", true,
        1.28f,
        themeColors(0xFFF9A9DC, 0xFFF5CEFF, 0xFFAA92FF, 0xFF2C103C),
        R.drawable.theme_hyperbloom, R.drawable.theme_hyperbloom_preview,
    ),
    NEO_SWISS(
        Prefs.THEME_NEO_SWISS, "Neo-Swiss", "Inter", "neo_swiss", true,
        .27f,
        themeColors(0xFF334723, 0xFF426028, 0xFF20431D, 0xFFFFFFFF),
        R.drawable.theme_neo_swiss, R.drawable.theme_neo_swiss_preview,
    );

    fun accentFor(mode: Palette.Mode, light: Boolean): IntArray {
        if (mode == Palette.Mode.CRIMSON) {
            return themeColors(0xFFFF9BAD, 0xFFFFB2BD, 0xFFF17C90, 0xFF291018)
        }
        if (mode == Palette.Mode.FOREST) {
            return themeColors(0xFF88E6BE, 0xFFA0EACE, 0xFF62C99B, 0xFF092319)
        }
        if (mode == Palette.Mode.NORDIC) {
            return themeColors(0xFF9BC9F4, 0xFFBEDAFB, 0xFF9EBCE9, 0xFF122238)
        }
        if (light) return when (this) {
            K_DESIGN, NEO_SWISS -> accent
            Y2K_FUTURISM -> themeColors(0xFF10467C, 0xFF246197, 0xFF254778, 0xFFFFFFFF)
            HALFTONE -> themeColors(0xFF3E5E12, 0xFF54791E, 0xFF395310, 0xFFFFFFFF)
            HYPERBLOOM -> themeColors(0xFF742C7B, 0xFF83387D, 0xFF5A3790, 0xFFFFFFFF)
        }
        return when (this) {
            K_DESIGN -> themeColors(0xFF9EB8FF, 0xFFABC8FF, 0xFFD2B5EF, 0xFF141F48)
            NEO_SWISS -> themeColors(0xFFD1EA97, 0xFFD7EDAD, 0xFFC5DC8A, 0xFF202A17)
            else -> accent
        }
    }

    companion object {
        const val ACCENT_KEY = "theme"
        private val faces = mutableMapOf<Pair<VisualTheme, Int>, Typeface>()

        fun find(id: Int) = entries.firstOrNull { it.id == id }

        /** Choosing a photo in Appearance still overrides the bundled artwork. */
        fun launchArt(prefs: Prefs) = find(prefs.visualTheme)
            ?.takeUnless { prefs.accent == "custom-image" && !prefs.customThemeImage.isNullOrBlank() }

        fun typeface(context: Context, theme: VisualTheme, style: Int): Typeface =
            faces.getOrPut(theme to style) {
                runCatching {
                    val path = "theme_fonts/${theme.asset}.ttf"
                    if (theme.variableFont) {
                        val weight = if (style and Typeface.BOLD != 0) 700 else 400
                        val face = checkNotNull(Typeface.Builder(context.assets, path)
                            .setFontVariationSettings("'wght' $weight").setWeight(weight).build())
                        if (style and Typeface.ITALIC != 0) Typeface.create(face, weight, true) else face
                    } else {
                        Typeface.create(Typeface.createFromAsset(context.assets, path), style)
                    }
                }.getOrElse { Typeface.create(Typeface.DEFAULT, style) }
            }

    }
}
