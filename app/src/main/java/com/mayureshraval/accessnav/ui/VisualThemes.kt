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
    val baseMode: Palette.Mode,
    val background: Long,
    val surface: Long,
    val accent: IntArray,
    val wallpaper: Int,
    val thumbnail: Int,
) {
    Y2K_FUTURISM(
        Prefs.THEME_Y2K_FUTURISM, "Y2K Futurism", "Oxanium", "y2k_futurism", true,
        Palette.Mode.NORDIC, 0xFF090F23, 0xFF131F39,
        themeColors(0xFF93DDFF, 0xFFA3E8FE, 0xFFC9F84B, 0xFF08182C),
        R.drawable.theme_y2k_futurism, R.drawable.theme_y2k_futurism_preview,
    ),
    K_DESIGN(
        Prefs.THEME_K_DESIGN, "K-Design", "Space Grotesk", "k_design", true,
        Palette.Mode.LIGHT, 0xFFF0F2FC, 0xFFFBFAFF,
        themeColors(0xFF2448D8, 0xFF2B52DF, 0xFF1F359A, 0xFFFFFFFF),
        R.drawable.theme_k_design, R.drawable.theme_k_design_preview,
    ),
    HALFTONE(
        Prefs.THEME_HALFTONE, "Halftone", "Barlow Condensed", "halftone", false,
        Palette.Mode.DARK, 0xFF111513, 0xFF202621,
        themeColors(0xFFBCFA42, 0xFFD3FA83, 0xFF77D94A, 0xFF14210B),
        R.drawable.theme_halftone, R.drawable.theme_halftone_preview,
    ),
    HYPERBLOOM(
        Prefs.THEME_HYPERBLOOM, "Hyperbloom", "Bricolage Grotesque", "hyperbloom", true,
        Palette.Mode.DARK, 0xFF1C102B, 0xFF2C193F,
        themeColors(0xFFF9A9DC, 0xFFF5CEFF, 0xFFAA92FF, 0xFF2C103C),
        R.drawable.theme_hyperbloom, R.drawable.theme_hyperbloom_preview,
    ),
    NEO_SWISS(
        Prefs.THEME_NEO_SWISS, "Neo-Swiss", "Inter", "neo_swiss", true,
        Palette.Mode.PAPER, 0xFFECEEE7, 0xFFF9FAF4,
        themeColors(0xFF334723, 0xFF426028, 0xFF20431D, 0xFFFFFFFF),
        R.drawable.theme_neo_swiss, R.drawable.theme_neo_swiss_preview,
    );

    companion object {
        const val ACCENT_KEY = "theme"
        private val faces = mutableMapOf<Pair<VisualTheme, Int>, Typeface>()

        fun find(id: Int) = entries.firstOrNull { it.id == id }

        /** Choosing a photo in Appearance still overrides the bundled artwork. */
        fun launchArt(prefs: Prefs) = find(prefs.theme)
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
