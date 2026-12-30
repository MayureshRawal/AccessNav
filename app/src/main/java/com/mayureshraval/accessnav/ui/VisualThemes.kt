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
    val homeTag: String = "SuperAccess 125",
    val startRideLabel: String = "Start Ride",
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
    ),
    SODA_POP(
        Prefs.THEME_SODA_POP, "Fizz Can", "Barlow Condensed", "halftone", false,
        1.05f,
        themeColors(0xFFC8102E, 0xFFF4F6F9, 0xFF8F0A20, 0xFFFFFFFF),
        R.drawable.theme_soda_pop, R.drawable.theme_soda_pop_preview,
        homeTag = "Ice Cold Ride", startRideLabel = "Pop & Ride",
    ),
    WIZARD_CASTLE(
        Prefs.THEME_WIZARD_CASTLE, "Arcane Crest", "Bricolage Grotesque", "hyperbloom", true,
        .78f,
        themeColors(0xFFF5C451, 0xFFFFDF8A, 0xFF9A2338, 0xFF241605),
        R.drawable.theme_wizard_castle, R.drawable.theme_wizard_castle_preview,
        homeTag = "Enchanted Route", startRideLabel = "Cast & Ride",
    ),
    WEB_SLINGER(
        Prefs.THEME_WEB_SLINGER, "Web-Slinger", "Barlow Condensed", "halftone", false,
        .52f,
        themeColors(0xFFC9182B, 0xFF5DA0FF, 0xFF1D4ED8, 0xFFFFFFFF),
        R.drawable.theme_web_slinger, R.drawable.theme_web_slinger_preview,
        homeTag = "Friendly Patrol", startRideLabel = "Swing Out",
    ),
    MECH_ARMOR(
        Prefs.THEME_MECH_ARMOR, "Arc Reactor", "Oxanium", "y2k_futurism", true,
        .42f,
        themeColors(0xFF38E8FF, 0xFFF5B700, 0xFF9A1B24, 0xFF061E26),
        R.drawable.theme_mech_armor, R.drawable.theme_mech_armor_preview,
        homeTag = "HUD Online", startRideLabel = "Engage",
    ),
    NEON_CLAW(
        Prefs.THEME_NEON_CLAW, "Volt Claw", "Oxanium", "y2k_futurism", true,
        .46f,
        themeColors(0xFF7CFF2B, 0xFFB8FF78, 0xFF22C55E, 0xFF0A1F04),
        R.drawable.theme_neon_claw, R.drawable.theme_neon_claw_preview,
        homeTag = "Unleashed", startRideLabel = "Unleash",
    ),
    AERO_CHARGE(
        Prefs.THEME_AERO_CHARGE, "Turbo Bull", "Space Grotesk", "k_design", true,
        .68f,
        themeColors(0xFFC8102E, 0xFFFFD12A, 0xFF1D4ED8, 0xFFFFFFFF),
        R.drawable.theme_aero_charge, R.drawable.theme_aero_charge_preview,
        homeTag = "Full Aero", startRideLabel = "Launch",
    ),
    FLAT_UI(
        Prefs.THEME_FLAT_UI, "Flat Pop", "Space Grotesk", "k_design", true,
        .76f,
        themeColors(0xFF5B3FF8, 0xFFE63946, 0xFF3F29C4, 0xFFFFFFFF),
        R.drawable.theme_flat_ui, R.drawable.theme_flat_ui_preview,
        homeTag = "Flat Crisp", startRideLabel = "Go Ride",
    ),
    MINIMAL_UI(
        Prefs.THEME_MINIMAL_UI, "Minimal", "Inter", "neo_swiss", true,
        .20f,
        themeColors(0xFFF5F3EE, 0xFFDDD7CC, 0xFFC9C1B4, 0xFF141311),
        R.drawable.theme_minimal_ui, R.drawable.theme_minimal_ui_preview,
        homeTag = "Clean Route", startRideLabel = "Ride",
    ),
    CLAYMORPHISM(
        Prefs.THEME_CLAYMORPHISM, "Clay 3D", "Bricolage Grotesque", "hyperbloom", true,
        1.48f,
        themeColors(0xFFC8B6FF, 0xFFFFC8DD, 0xFFA685F8, 0xFF1F1135),
        R.drawable.theme_claymorphism, R.drawable.theme_claymorphism_preview,
        homeTag = "Soft 3D Ride", startRideLabel = "Roll Out",
    ),
    NEUBRUTALISM(
        Prefs.THEME_NEUBRUTALISM, "Neubrutalism", "Barlow Condensed", "halftone", false,
        .16f,
        themeColors(0xFFFCD34D, 0xFF93B4FF, 0xFFF59E0B, 0xFF000000),
        R.drawable.theme_neubrutalism, R.drawable.theme_neubrutalism_preview,
        homeTag = "BOLD ROUTE", startRideLabel = "RIDE NOW",
    ),
    MAKING_IT_MOVE(
        Prefs.THEME_MAKING_IT_MOVE, "Make It Move", "Oxanium", "y2k_futurism", true,
        .24f,
        themeColors(0xFFC6FF3D, 0xFF35E8FF, 0xFF8CEB22, 0xFF090B0E),
        R.drawable.theme_making_it_move, R.drawable.theme_making_it_move_preview,
        homeTag = "DITHER // FX", startRideLabel = "INIT RIDE",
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
            K_DESIGN, NEO_SWISS, FLAT_UI, NEUBRUTALISM -> accent
            Y2K_FUTURISM -> themeColors(0xFF10467C, 0xFF246197, 0xFF254778, 0xFFFFFFFF)
            HALFTONE -> themeColors(0xFF3E5E12, 0xFF54791E, 0xFF395310, 0xFFFFFFFF)
            HYPERBLOOM -> themeColors(0xFF742C7B, 0xFF83387D, 0xFF5A3790, 0xFFFFFFFF)
            SODA_POP -> themeColors(0xFFC8102E, 0xFFE31B3B, 0xFF8F0A20, 0xFFFFFFFF)
            WIZARD_CASTLE -> themeColors(0xFF7C4D08, 0xFF9E640B, 0xFF7A1C2E, 0xFFFFFFFF)
            WEB_SLINGER -> themeColors(0xFFC9182B, 0xFF1D4ED8, 0xFF991B1B, 0xFFFFFFFF)
            MECH_ARMOR -> themeColors(0xFF0369A1, 0xFFB45309, 0xFF991B1B, 0xFFFFFFFF)
            NEON_CLAW -> themeColors(0xFF2A7A00, 0xFF3F9E00, 0xFF166534, 0xFFFFFFFF)
            AERO_CHARGE -> themeColors(0xFF0B2561, 0xFFC8102E, 0xFFB45309, 0xFFFFFFFF)
            MINIMAL_UI -> themeColors(0xFF1A1815, 0xFF3F3A33, 0xFF2B2823, 0xFFFFFFFF)
            CLAYMORPHISM -> themeColors(0xFF5B3EA8, 0xFF8A56D4, 0xFF462E86, 0xFFFFFFFF)
            MAKING_IT_MOVE -> themeColors(0xFF0D1117, 0xFF2A3B10, 0xFF1B2818, 0xFFF2EFE9)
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
