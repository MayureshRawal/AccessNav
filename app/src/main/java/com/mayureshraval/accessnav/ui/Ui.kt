package com.mayureshraval.accessnav.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.mayureshraval.accessnav.util.Prefs

/**
 * The app's colours. [apply] picks the theme (Dark, AMOLED or Light) and the
 * accent before the screens are built.
 */
object Palette {
    var isLight = false
        private set
    var isAmoled = false
        private set
    var currentMode = Mode.DARK
        private set
    var surfaceStyle = SurfaceStyle.FLAT
        private set

    enum class SurfaceStyle { FLAT, NEUMORPHISM, GLASSMORPHISM, SKEUOMORPHISM, POLYMORPHISM }

    /** Opaque surface for sheets and dialogs. */
    var SHEET = 0
    var BG = 0; var SURFACE = 0; var BORDER = 0; var INSET = 0; var INPUT_BORDER = 0; var NAV_BG = 0
    var TEXT = 0; var TEXT_SOFT = 0; var MUTED = 0
    /** Accent: [ACCENT] is the start colour, [ACCENT_SOFT] the one used for text and icons. */
    var ACCENT = 0; var ACCENT_SOFT = 0; var ACCENT_BG = 0
    /** The three gauge colours, start to end, and the end of the button gradient. */
    var ACCENT_MID = 0; var ACCENT_END = 0; var BUTTON_END = 0
    /** Text on accent buttons. */
    var ON_ACCENT = 0
    /** Glow around accent rings and arcs; 0 in Light. */
    var ACCENT_GLOW = 0
    /** Background glows (see AuroraBackground); 0 in AMOLED. */
    var BG_GLOW_1 = 0; var BG_GLOW_2 = 0
    var OK = 0; var OK_BG = 0; var OK_BORDER = 0
    var WARN = 0; var WARN_BG = 0; var WARN_BORDER = 0
    var DANGER = 0; var DANGER_BG = 0; var DANGER_BORDER = 0
    /** Icon tile behind the bike, step badges. */
    var TILE = 0
    /** Line above the tab bar. */
    var DIVIDER = 0
    /** Touch feedback over surfaces. */
    var RIPPLE = 0
    var SWITCH_THUMB_OFF = 0
    // Dash Test marks.
    var MARK_RIGHT_FG = 0; var MARK_WRONG_BG = 0; var MARK_WRONG_FG = 0; var UNTESTED_BORDER = 0
    // Live dash panel on the Ride tab.
    var PANEL_TOP = 0; var PANEL_BOTTOM = 0; var GLASS = 0; var GLASS_BORDER = 0; var TRACK = 0

    enum class Mode {
        DARK, AMOLED, LIGHT, NORDIC, CRIMSON, FOREST, PAPER,
        NEUMORPHIC, GLASSMORPHIC, SKEUOMORPHIC, POLYMORPHIC,
    }

    private data class ThemeSpec(
        val light: Boolean,
        val amoled: Boolean,
        val bg: Long,
        val surface: Long,
        val border: Long,
        val inset: Long,
        val inputBorder: Long,
        val sheet: Long,
        val navBg: Long,
        val text: Long,
        val textSoft: Long,
        val muted: Long,
        val tile: Long,
        val divider: Long,
        val glass: Long,
        val glassBorder: Long,
        val track: Long,
        val glow1Alpha: Int,
        val glow2Alpha: Int,
        val style: SurfaceStyle = SurfaceStyle.FLAT,
    )

    private val specs: Map<Mode, ThemeSpec> = mapOf(
        Mode.DARK to ThemeSpec(
            light = false, amoled = false,
            bg = 0xFF070A10, surface = 0x0FFFFFFF, border = 0x17FFFFFF, inset = 0x0AFFFFFF,
            inputBorder = 0x21FFFFFF, sheet = 0xFF0D111A, navBg = 0xFF0A0D14,
            text = 0xFFEEF2F8, textSoft = 0xFFC9D0DC, muted = 0xFF8792A6,
            tile = 0x14FFFFFF, divider = 0x14FFFFFF, glass = 0x0DFFFFFF, glassBorder = 0x17FFFFFF, track = 0x17FFFFFF,
            glow1Alpha = 0x52, glow2Alpha = 0x24,
        ),
        Mode.AMOLED to ThemeSpec(
            light = false, amoled = true,
            bg = 0xFF000000, surface = 0xFF0A0B0E, border = 0xFF18191E, inset = 0xFF050506,
            inputBorder = 0xFF1F2026, sheet = 0xFF0A0B0E, navBg = 0xFF000000,
            text = 0xFFF2F4F8, textSoft = 0xFFC9CFD9, muted = 0xFF7C8496,
            tile = 0xFF121318, divider = 0xFF141519, glass = 0xFF0F1014, glassBorder = 0xFF1C1D22, track = 0xFF16171C,
            glow1Alpha = 0, glow2Alpha = 0,
        ),
        Mode.LIGHT to ThemeSpec(
            light = true, amoled = false,
            bg = 0xFFF2F4F9, surface = 0xD8FFFFFF, border = 0x14101828, inset = 0x08101828,
            inputBorder = 0x1F101828, sheet = 0xFFFFFFFF, navBg = 0xFFF7F8FB,
            text = 0xFF0E1422, textSoft = 0xFF2E3746, muted = 0xFF667085,
            tile = 0x0F101828, divider = 0x14101828, glass = 0x0A101624, glassBorder = 0x14101624, track = 0x17101624,
            glow1Alpha = 0x24, glow2Alpha = 0x16,
        ),
        Mode.NORDIC to ThemeSpec(
            light = false, amoled = false,
            bg = 0xFF0C131E, surface = 0xFF151F30, border = 0xFF24344B, inset = 0xFF101826,
            inputBorder = 0xFF2E405B, sheet = 0xFF131D2D, navBg = 0xFF0F1724,
            text = 0xFFEAF1F9, textSoft = 0xFFC5D2E3, muted = 0xFF8396AE,
            tile = 0xFF1D2A3F, divider = 0xFF223147, glass = 0xFF182436, glassBorder = 0xFF283A53, track = 0xFF202F45,
            glow1Alpha = 0x3D, glow2Alpha = 0x1A,
        ),
        Mode.CRIMSON to ThemeSpec(
            light = false, amoled = false,
            bg = 0xFF10070B, surface = 0xFF1B0D13, border = 0xFF331823, inset = 0xFF140A0E,
            inputBorder = 0xFF42202E, sheet = 0xFF190C11, navBg = 0xFF13080D,
            text = 0xFFF7ECF0, textSoft = 0xFFD9C3CB, muted = 0xFFA28490,
            tile = 0xFF26121A, divider = 0xFF2E1620, glass = 0xFF211017, glassBorder = 0xFF381B27, track = 0xFF2B151E,
            glow1Alpha = 0x45, glow2Alpha = 0x1F,
        ),
        Mode.FOREST to ThemeSpec(
            light = false, amoled = false,
            bg = 0xFF06110E, surface = 0xFF0E1D18, border = 0xFF1C352C, inset = 0xFF0A1612,
            inputBorder = 0xFF254439, sheet = 0xFF0D1A15, navBg = 0xFF081410,
            text = 0xFFEAF6F0, textSoft = 0xFFC0D9CE, muted = 0xFF7B9B8E,
            tile = 0xFF142821, divider = 0xFF193028, glass = 0xFF11231C, glassBorder = 0xFF203B31, track = 0xFF182F26,
            glow1Alpha = 0x40, glow2Alpha = 0x1A,
        ),
        Mode.PAPER to ThemeSpec(
            light = true, amoled = false,
            bg = 0xFFF5F1E8, surface = 0xFFFFFDF8, border = 0xFFE3DCCD, inset = 0xFFECE6D8,
            inputBorder = 0xFFD5CCB8, sheet = 0xFFFFFEFA, navBg = 0xFFFAF6EE,
            text = 0xFF1A1815, textSoft = 0xFF3F3A33, muted = 0xFF736B5E,
            tile = 0xFFEAE3D4, divider = 0xFFE3DCCD, glass = 0xFFEBE4D6, glassBorder = 0xFFDAD2C1, track = 0xFFE2DACB,
            glow1Alpha = 0x1A, glow2Alpha = 0x10,
        ),
        Mode.NEUMORPHIC to ThemeSpec(
            light = false, amoled = false,
            bg = 0xFF1D2330, surface = 0xFF232A39, border = 0xFF39445C, inset = 0xFF161B26,
            inputBorder = 0xFF2F3A50, sheet = 0xFF202735, navBg = 0xFF1E2432,
            text = 0xFFF2F6FC, textSoft = 0xFFCED8E8, muted = 0xFF8C9BB5,
            tile = 0xFF293245, divider = 0xFF2F3A50, glass = 0xFF242C3C, glassBorder = 0xFF3D4963, track = 0xFF141822,
            glow1Alpha = 0x24, glow2Alpha = 0x16,
            style = SurfaceStyle.NEUMORPHISM,
        ),
        Mode.GLASSMORPHIC to ThemeSpec(
            light = false, amoled = false,
            bg = 0xFF120F24, surface = 0x26FFFFFF, border = 0x55FFFFFF, inset = 0x1EFFFFFF,
            inputBorder = 0x5EFFFFFF, sheet = 0xCF1A1533, navBg = 0xC41A1533,
            text = 0xFFFFFFFF, textSoft = 0xFFEAE8FF, muted = 0xFFC5C4DE,
            tile = 0x2EFFFFFF, divider = 0x28FFFFFF, glass = 0x30FFFFFF, glassBorder = 0x72FFFFFF, track = 0x30FFFFFF,
            glow1Alpha = 0x62, glow2Alpha = 0x50,
            style = SurfaceStyle.GLASSMORPHISM,
        ),
        Mode.SKEUOMORPHIC to ThemeSpec(
            light = false, amoled = false,
            bg = 0xFF14161A, surface = 0xFF23262E, border = 0xFF3F4552, inset = 0xFF101216,
            inputBorder = 0xFF353A46, sheet = 0xFF1E2128, navBg = 0xFF1B1E24,
            text = 0xFFF3F5F8, textSoft = 0xFFCDD3DC, muted = 0xFF8C94A2,
            tile = 0xFF2B2F39, divider = 0xFF2F343F, glass = 0xFF262A33, glassBorder = 0xFF474E5E, track = 0xFF0E1014,
            glow1Alpha = 0x16, glow2Alpha = 0x0C,
            style = SurfaceStyle.SKEUOMORPHISM,
        ),
        Mode.POLYMORPHIC to ThemeSpec(
            light = false, amoled = false,
            bg = 0xFF0C0C1A, surface = 0xFF191930, border = 0x42FFFFFF, inset = 0xFF121224,
            inputBorder = 0x36FFFFFF, sheet = 0xF015162B, navBg = 0xEB17172E,
            text = 0xFFF2F3FF, textSoft = 0xFFCFD3F2, muted = 0xFF939AC4,
            tile = 0x24FFFFFF, divider = 0x24FFFFFF, glass = 0x29FFFFFF, glassBorder = 0x4CFFFFFF, track = 0x26FFFFFF,
            glow1Alpha = 0x6E, glow2Alpha = 0x4A,
            style = SurfaceStyle.POLYMORPHISM,
        ),
    )

    init { apply(null, Mode.DARK, Accents.DEFAULT) }

    fun apply(ctx: Context?, mode: Mode, accentKey: String) {
        val preferences = ctx?.let(::Prefs)
        val design = preferences?.let { VisualTheme.find(it.visualTheme) }
        val base = specs.getValue(mode)
        val spec = if (mode == Mode.AMOLED && design != null) base.copy(
            surface = 0xFF000000, inset = 0xFF000000, sheet = 0xFF000000,
        ) else base
        ThemeDecor.configure(design, preferences?.themeIntensity ?: 1, preferences?.themeDecorations ?: true)
        val light = spec.light
        currentMode = mode
        if (ctx != null) {
            DashFonts.themeNumbers = if (design != null && preferences?.fontStyle == "theme")
                VisualTheme.typeface(ctx, design, Typeface.BOLD) else null
        }
        isLight = light
        isAmoled = spec.amoled
        surfaceStyle = spec.style
        fun sem(dark: Long, lightColor: Long) = (if (light) lightColor else dark).toInt()
        BG = spec.bg.toInt()
        SURFACE = spec.surface.toInt()
        BORDER = spec.border.toInt()
        INSET = spec.inset.toInt()
        INPUT_BORDER = spec.inputBorder.toInt()
        SHEET = spec.sheet.toInt()
        NAV_BG = spec.navBg.toInt()
        TEXT = spec.text.toInt()
        TEXT_SOFT = spec.textSoft.toInt()
        MUTED = spec.muted.toInt()
        OK = sem(0xFF4ADE9A, 0xFF16884A)
        OK_BG = sem(0x244ADE9A, 0xFFE3F6EA)
        OK_BORDER = sem(0x474ADE9A, 0xFFA9DEBE)
        WARN = sem(0xFFFFC966, 0xFF8F5D00)
        WARN_BG = sem(0x24FFC966, 0xFFFFF3D6)
        WARN_BORDER = sem(0x47FFC966, 0xFFEBCB86)
        DANGER = sem(0xFFFF7A8A, 0xFFC62F2F)
        DANGER_BG = sem(0x1FFF5A6E, 0xFFFDECEC)
        DANGER_BORDER = sem(0x47FF5A6E, 0xFFF2B8B8)
        TILE = spec.tile.toInt()
        DIVIDER = spec.divider.toInt()
        RIPPLE = sem(0x22FFFFFF, 0x1A000000)
        SWITCH_THUMB_OFF = if (light) 0xFFFFFFFF.toInt() else MUTED
        MARK_RIGHT_FG = sem(0xFFBFF3D4, 0xFF0E5A30)
        MARK_WRONG_BG = sem(0x3DFF5A6E, 0xFFFBE0E3)
        MARK_WRONG_FG = sem(0xFFFFB3BD, 0xFFA3192B)
        UNTESTED_BORDER = INPUT_BORDER
        PANEL_TOP = SURFACE
        PANEL_BOTTOM = SURFACE
        GLASS = spec.glass.toInt()
        GLASS_BORDER = spec.glassBorder.toInt()
        TRACK = spec.track.toInt()

        val a = if (design != null && (accentKey == VisualTheme.ACCENT_KEY || accentKey == Accents.DEFAULT)) design.accentFor(mode, light)
            else Accents.resolve(ctx, accentKey, light)
        ACCENT = a[0]
        ACCENT_MID = a[1]
        ACCENT_END = a[2]
        ON_ACCENT = a[3]
        BUTTON_END = Accents.blend(a[0], a[2], 0.45f)
        ACCENT_SOFT = if (light) a[0] else a[1]
        ACCENT_BG = Accents.withAlpha(ACCENT, if (light) 0x1F else 0x2E)
        ACCENT_GLOW = if (light) 0 else Accents.withAlpha(ACCENT_MID, 0x8C)
        BG_GLOW_1 = if (spec.glow1Alpha == 0) 0 else Accents.withAlpha(ACCENT, spec.glow1Alpha)
        BG_GLOW_2 = if (spec.glow2Alpha == 0) 0 else Accents.withAlpha(ACCENT_END, spec.glow2Alpha)

        // User-selected image palette overrides only the accent roles; semantic
        // warning/success colours and high-contrast text remain stable.
        if (ctx != null && accentKey == "custom-image") {
            val custom = Prefs(ctx).customThemeColors.orEmpty().split(",")
                .mapNotNull { it.toLongOrNull(16)?.toInt() }
            if (custom.size >= 3) {
                ACCENT = custom[0]
                ACCENT_MID = custom.getOrElse(1) { custom[0] }
                ACCENT_END = custom.getOrElse(2) { custom[1] }
                BUTTON_END = Accents.blend(ACCENT, ACCENT_END, 0.45f)
                ACCENT_SOFT = if (light) ACCENT else ACCENT_MID
                ACCENT_BG = Accents.withAlpha(ACCENT, if (light) 0x1F else 0x2E)
                ACCENT_GLOW = if (light) 0 else Accents.withAlpha(ACCENT_MID, 0x8C)
                ON_ACCENT = if (Accents.luminance(ACCENT) > 0.42) Color.BLACK else Color.WHITE
            }
            val customPrefs = Prefs(ctx)
            if (customPrefs.customThemeBackground != 0) BG = customPrefs.customThemeBackground
            if (customPrefs.customThemeSecondary != 0) ACCENT_MID = customPrefs.customThemeSecondary
            if (customPrefs.customThemeHighlight != 0) {
                ACCENT_END = customPrefs.customThemeHighlight
                BUTTON_END = Accents.blend(ACCENT, ACCENT_END, 0.45f)
            }
            // Automatically choose readable text from the actual custom background.
            // This avoids forcing riders to manually flip light/dark text after each palette edit.
            val bgLuminance = Accents.luminance(BG)
            val useLightText = bgLuminance < 0.46f
            val foreground = if (useLightText) 0xFFF7F9FC.toInt() else 0xFF101820.toInt()
            val softForeground = if (useLightText) 0xFFE0E7EF.toInt() else 0xFF303B49.toInt()
            val mutedForeground = if (useLightText) 0xFFB3C0CE.toInt() else 0xFF566474.toInt()
            // Keep cards, sheets and inputs in the same tonal family as the chosen background,
            // so automatically selected text also remains readable on every themed surface.
            val surfaceTint = if (useLightText) Color.WHITE else Color.BLACK
            SURFACE = Accents.blend(BG, surfaceTint, 0.09f)
            SHEET = Accents.blend(BG, surfaceTint, 0.13f)
            INSET = Accents.blend(BG, surfaceTint, 0.06f)
            NAV_BG = Accents.blend(BG, surfaceTint, 0.04f)
            PANEL_TOP = SURFACE
            PANEL_BOTTOM = SHEET
            GLASS = Accents.withAlpha(surfaceTint, 0x18)
            GLASS_BORDER = Accents.withAlpha(foreground, 0x32)
            BORDER = Accents.withAlpha(foreground, 0x25)
            INPUT_BORDER = Accents.withAlpha(foreground, 0x35)
            DIVIDER = Accents.withAlpha(foreground, 0x20)
            TEXT = foreground
            TEXT_SOFT = softForeground
            MUTED = mutedForeground
        }
    }

    fun modeFor(context: Context, choice: Int): Mode = when (choice) {
        Prefs.THEME_LIGHT -> Palette.Mode.LIGHT
        Prefs.THEME_DARK -> Palette.Mode.DARK
        Prefs.THEME_AMOLED -> Palette.Mode.AMOLED
        Prefs.THEME_NORDIC -> Palette.Mode.NORDIC
        Prefs.THEME_CRIMSON -> Palette.Mode.CRIMSON
        Prefs.THEME_FOREST -> Palette.Mode.FOREST
        Prefs.THEME_PAPER -> Palette.Mode.PAPER
        Prefs.THEME_NEUMORPHIC -> Palette.Mode.NEUMORPHIC
        Prefs.THEME_GLASSMORPHIC -> Palette.Mode.GLASSMORPHIC
        Prefs.THEME_SKEUOMORPHIC -> Palette.Mode.SKEUOMORPHIC
        Prefs.THEME_POLYMORPHIC -> Palette.Mode.POLYMORPHIC
        else -> if ((context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        ) Palette.Mode.DARK else Palette.Mode.LIGHT
    }

    /** Older callers: Dark or Light with the default accent. */
    fun apply(light: Boolean) = apply(null, if (light) Mode.LIGHT else Mode.DARK, Accents.DEFAULT)
}

/** Small view factory so every screen shares one look. Built in code; no AndroidX. */
class Ui(val ctx: Context) {

    enum class Weight { REGULAR, MEDIUM, BOLD }
    enum class Btn { PRIMARY, SECONDARY, DANGER, OK, WARN }

    private val density = ctx.resources.displayMetrics.density
    private val fontPrefs = Prefs(ctx)

    internal fun selectedTypeface(style: Int): Typeface {
        if (fontPrefs.fontStyle == "theme") {
            VisualTheme.find(fontPrefs.visualTheme)?.let { return VisualTheme.typeface(ctx, it, style) }
        }
        // An imported face is active only when the rider explicitly selected it.
        // Built-in System/Rounded/Serif/etc. must never be shadowed by a stale file.
        val imported = if (fontPrefs.fontStyle == "custom") {
            fontPrefs.customFontPath?.let { path ->
                try { Typeface.createFromFile(path) } catch (_: Exception) { null }
            }
        } else null
        val family = when (fontPrefs.fontStyle) {
            "rounded" -> "sans-serif-rounded"
            "serif" -> "serif"
            "mono" -> "monospace"
            "condensed" -> "sans-serif-condensed"
            else -> "sans-serif"
        }
        return Typeface.create(imported ?: Typeface.create(family, Typeface.NORMAL), style)
    }

    private fun withFontOpacity(color: Int): Int {
        val alpha = (android.graphics.Color.alpha(color) * fontPrefs.fontOpacity).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (alpha shl 24)
    }

    private data class TypographySpec(val sizeSp: Float, val style: Int, val color: Int)
    private val typographySpecs = java.util.WeakHashMap<TextView, TypographySpec>()

    /** Apply the rider's typography settings to any TextView, including native search fields. */
    fun applyTypography(view: TextView, baseSizeSp: Float, style: Int = view.typeface?.style ?: Typeface.NORMAL) {
        val originalColor = typographySpecs[view]?.color ?: view.currentTextColor
        typographySpecs[view] = TypographySpec(baseSizeSp, style, originalColor)
        view.textSize = baseSizeSp * fontPrefs.fontSizeScale
        view.typeface = selectedTypeface(style)
        view.setTextColor(withFontOpacity(originalColor))
        view.setLineSpacing(0f, fontPrefs.fontLineSpacing)
        view.letterSpacing = fontPrefs.fontLetterSpacing
    }

    /** Reapply live slider changes without leaving the current Settings sub-page. */
    fun refreshTypography() {
        typographySpecs.entries.toList().forEach { (view, spec) ->
            applyTypography(view, spec.sizeSp, spec.style)
        }
    }

    fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    fun rounded(color: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }

    internal fun themedSurface(
        color: Int, radiusDp: Int, role: PanelRole, stroke: Int? = Palette.BORDER,
        variant: PanelVariant = PanelVariant.DEFAULT,
    ): Drawable = ThemeDecor.drawable(density, color, radiusDp.toFloat(), stroke, role, variant = variant)
        ?: rounded(color, radiusDp, stroke)

    internal fun themedPressable(
        color: Int, radiusDp: Int, role: PanelRole, stroke: Int? = Palette.BORDER,
    ): Drawable {
        val base = ThemeDecor.drawable(density, color, radiusDp.toFloat(), stroke, role)
            ?: return pressable(color, radiusDp, stroke)
        val feedback = if (Color.alpha(color) < 40) rounded(Color.WHITE, radiusDp) else null
        return RippleDrawable(ColorStateList.valueOf(Palette.RIPPLE), base, feedback)
    }

    internal fun screenBackground(): Drawable =
        ThemeDecor.drawable(density, Palette.BG, 0f, null, PanelRole.SCREEN)
            ?: if (Palette.surfaceStyle == Palette.SurfaceStyle.GLASSMORPHISM) GlassAuroraBackground()
            else SpaceStarfieldBackground()

    internal fun styleSlider(slider: android.widget.SeekBar) {
        slider.thumbTintList = ColorStateList.valueOf(Palette.ACCENT)
        slider.progressTintList = ColorStateList.valueOf(Palette.ACCENT)
        slider.progressBackgroundTintList = ColorStateList.valueOf(Palette.INPUT_BORDER)
    }

    /** Recessed dual-shadow well for inputs and tracks in Neumorphism mode. */
    private fun neumorphicInset(color: Int, radiusDp: Int): Drawable {
        val r = dp(radiusDp).toFloat()
        val topShade = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xAA07090F.toInt(), color, 0x3894A8D1),
        ).apply { cornerRadius = r }
        val innerWell = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Accents.blend(color, 0xFF0A0D14.toInt(), 0.30f),
                color,
                Accents.blend(color, 0xFF6B80AC.toInt(), 0.14f),
            ),
        ).apply {
            cornerRadius = (r - dp(1)).coerceAtLeast(0f)
            setStroke(dp(1), 0x33000000)
        }
        return LayerDrawable(arrayOf<Drawable>(topShade, innerWell)).apply {
            val d2 = dp(2)
            setLayerInset(1, d2, d2, d2, d2)
        }
    }

    /** Multi-layer tactile card/panel background matching [Palette.surfaceStyle]. */
    fun cardSurface(color: Int, radiusDp: Int, stroke: Int? = Palette.BORDER): Drawable {
        ThemeDecor.drawable(density, color, radiusDp.toFloat(), stroke, PanelRole.CARD)?.let { return it }
        val r = dp(radiusDp).toFloat()
        return when (Palette.surfaceStyle) {
            Palette.SurfaceStyle.NEUMORPHISM -> {
                // Soft extruded 3D dual-shadow stack (deep cool bottom-right + bright top-left highlight)
                val topLight = Accents.blend(color, 0xFFB8CBF2.toInt(), 0.18f)
                val botDark = Accents.blend(color, 0xFF060911.toInt(), 0.30f)
                val shadowOuter = GradientDrawable().apply {
                    setColor(0x5505070D)
                    cornerRadius = r + dp(2)
                }
                val shadowInner = GradientDrawable().apply {
                    setColor(0x99060911.toInt())
                    cornerRadius = r
                }
                val glowOuter = GradientDrawable().apply {
                    setColor(0x28BACDF2)
                    cornerRadius = r + dp(1)
                }
                val glowInner = GradientDrawable().apply {
                    setColor(0x42D2E2FF)
                    cornerRadius = r
                }
                val face = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(topLight, color, botDark),
                ).apply {
                    cornerRadius = r
                    setStroke(dp(1), 0x45A8BFE8)
                }
                LayerDrawable(arrayOf<Drawable>(shadowOuter, shadowInner, glowOuter, glowInner, face)).apply {
                    val d1 = dp(1)
                    val d2 = dp(2)
                    val d3 = dp(3)
                    val d5 = dp(5)
                    setLayerInset(0, d5, d5, 0, 0)
                    setLayerInset(1, d3, d3, d1, d1)
                    setLayerInset(2, 0, 0, d5, d5)
                    setLayerInset(3, d1, d1, d3, d3)
                    setLayerInset(4, d2, d2, d2, d2)
                }
            }
            Palette.SurfaceStyle.GLASSMORPHISM -> {
                glassSurface(color, radiusDp, stroke)
            }
            Palette.SurfaceStyle.SKEUOMORPHISM -> {
                val topBevel = Accents.blend(color, 0xFFFFFFFF.toInt(), 0.18f)
                val botBevel = Accents.blend(color, 0xFF000000.toInt(), 0.28f)
                val outerRim = GradientDrawable().apply {
                    setColor(0xFF090A0D.toInt())
                    cornerRadius = r
                }
                val body = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(topBevel, color, botBevel),
                ).apply {
                    cornerRadius = (r - dp(1)).coerceAtLeast(0f)
                    setStroke(dp(1), 0x42FFFFFF)
                }
                LayerDrawable(arrayOf<Drawable>(outerRim, body)).apply {
                    val d1 = dp(1)
                    setLayerInset(1, d1, d1, d1, dp(2))
                }
            }
            Palette.SurfaceStyle.POLYMORPHISM -> {
                val c1 = Accents.blend(color, Palette.ACCENT, 0.20f)
                val c2 = Accents.blend(color, Palette.ACCENT_MID, 0.08f)
                val c3 = Accents.blend(color, Palette.ACCENT_END, 0.16f)
                val shadow = GradientDrawable().apply {
                    setColor(0x88050510.toInt())
                    cornerRadius = r
                }
                val prism = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(c1, c2, c3),
                ).apply {
                    cornerRadius = r
                    setStroke(dp(1), Accents.withAlpha(Palette.ACCENT_MID, 0x70))
                }
                LayerDrawable(arrayOf<Drawable>(shadow, prism)).apply {
                    setLayerInset(0, dp(2), dp(3), 0, 0)
                    setLayerInset(1, 0, 0, dp(1), dp(2))
                }
            }
            Palette.SurfaceStyle.FLAT -> rounded(color, radiusDp, stroke)
        }
    }

    /** Modern glossy frosted glass: translucent milky tint + top specular sheen + crisp white rim. */
    private fun glassSurface(color: Int, radiusDp: Int, stroke: Int?): Drawable {
        val r = dp(radiusDp).toFloat()
        val body = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Accents.blend(color, Color.WHITE, 0.24f),
                color,
                Accents.blend(color, Accents.withAlpha(Palette.ACCENT_END, Color.alpha(color).coerceAtLeast(0x30)), 0.16f),
            ),
        ).apply {
            cornerRadius = r
        }
        val sheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x48FFFFFF, 0x16FFFFFF, 0x00FFFFFF, 0x12FFFFFF),
        ).apply {
            cornerRadius = r
        }
        val rim = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = r
            setStroke((density * 1.25f).toInt().coerceAtLeast(1), stroke ?: Palette.GLASS_BORDER)
        }
        return LayerDrawable(arrayOf<Drawable>(body, sheen, rim))
    }

    /** A dark backing keeps floating controls readable over a bright map or photo. */
    fun floatingPanel(color: Int, radiusDp: Int, stroke: Int = Palette.BORDER): Drawable =
        ThemeDecor.drawable(density, color, radiusDp.toFloat(), stroke, PanelRole.DIALOG)
            ?: if (Palette.surfaceStyle == Palette.SurfaceStyle.GLASSMORPHISM) glassSurface(Palette.SHEET, radiusDp, stroke)
            else rounded(color, radiusDp, stroke)

    fun blurGlassWindow(window: android.view.Window?) {
        if (ThemeDecor.design == null && Palette.surfaceStyle == Palette.SurfaceStyle.GLASSMORPHISM && android.os.Build.VERSION.SDK_INT >= 31) {
            window?.setBackgroundBlurRadius(dp(24))
        }
    }

    /** The accent gradient, start to [Palette.BUTTON_END], left to right. */
    fun accentGradient(radiusDp: Int): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Palette.ACCENT, Palette.BUTTON_END)).apply {
            cornerRadius = dp(radiusDp).toFloat()
        }

    /** Accent gradient with touch ripple, for main buttons. */
    fun accentPressable(radiusDp: Int): Drawable {
        ThemeDecor.drawable(density, Palette.ACCENT, radiusDp.toFloat(), Palette.INPUT_BORDER,
            PanelRole.BUTTON, Palette.BUTTON_END)?.let {
            return RippleDrawable(ColorStateList.valueOf(Palette.RIPPLE), it, null)
        }
        val base: Drawable = when (Palette.surfaceStyle) {
            Palette.SurfaceStyle.NEUMORPHISM -> {
                val r = dp(radiusDp).toFloat()
                val shadow = GradientDrawable().apply { setColor(0x9905070D.toInt()); cornerRadius = r }
                val glow = GradientDrawable().apply { setColor(0x38D0E0FF); cornerRadius = r }
                val face = accentGradient(radiusDp).apply { setStroke(dp(1), 0x48FFFFFF) }
                LayerDrawable(arrayOf<Drawable>(shadow, glow, face)).apply {
                    val d1 = dp(1); val d3 = dp(3)
                    setLayerInset(0, d3, d3, 0, 0)
                    setLayerInset(1, 0, 0, d3, d3)
                    setLayerInset(2, d1, d1, d1, d1)
                }
            }
            Palette.SurfaceStyle.SKEUOMORPHISM -> {
                val r = dp(radiusDp).toFloat()
                val sheen = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x52FFFFFF, 0x00FFFFFF, 0x33000000),
                ).apply { cornerRadius = r }
                LayerDrawable(arrayOf<Drawable>(accentGradient(radiusDp).apply { setStroke(dp(1), 0x66000000) }, sheen))
            }
            Palette.SurfaceStyle.GLASSMORPHISM -> {
                val r = dp(radiusDp).toFloat()
                val sheen = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x58FFFFFF, 0x10FFFFFF, 0x00FFFFFF),
                ).apply { cornerRadius = r }
                LayerDrawable(arrayOf<Drawable>(accentGradient(radiusDp).apply { setStroke(dp(1), 0x88FFFFFF.toInt()) }, sheen))
            }
            Palette.SurfaceStyle.POLYMORPHISM -> {
                accentGradient(radiusDp).apply { setStroke(dp(1), 0x55FFFFFF) }
            }
            else -> accentGradient(radiusDp)
        }
        return RippleDrawable(ColorStateList.valueOf(Palette.RIPPLE), base, rounded(Color.WHITE, radiusDp))
    }

    /** Background with touch ripple. */
    fun pressable(color: Int, radiusDp: Int, stroke: Int? = null): Drawable {
        val semantic = color == Palette.WARN_BG || color == Palette.DANGER_BG || color == Palette.OK_BG
        val base = if (semantic) rounded(color, radiusDp, stroke) else cardSurface(color, radiusDp, stroke)
        val mask = if (semantic || ThemeDecor.design == null) rounded(Color.WHITE, radiusDp) else null
        return RippleDrawable(ColorStateList.valueOf(Palette.RIPPLE), base, mask)
    }

    private fun gap(dpSize: Int, color: Int = Color.TRANSPARENT): Drawable =
        GradientDrawable().apply {
            setColor(color)
            setSize(dp(dpSize), dp(dpSize))
        }

    fun text(
        s: CharSequence,
        sizeSp: Float = 15f,
        color: Int = Palette.TEXT,
        weight: Weight = Weight.REGULAR,
    ): TextView = TextView(ctx).apply {
        text = s
        setTextColor(color)
        applyTypography(this, sizeSp, when (weight) {
            Weight.REGULAR -> Typeface.NORMAL
            Weight.MEDIUM -> Typeface.BOLD
            Weight.BOLD -> Typeface.BOLD
        })
    }

    fun title(s: String, sizeSp: Float = 26f) = text(s, sizeSp, Palette.TEXT, Weight.BOLD).apply {
        val style = ThemeDecor.design
        if (style == VisualTheme.HALFTONE && fontPrefs.fontStyle == "theme") {
            applyTypography(this, sizeSp, Typeface.BOLD_ITALIC)
        }
        letterSpacing = when (style) {
            VisualTheme.Y2K_FUTURISM, VisualTheme.MECH_ARMOR, VisualTheme.NEON_CLAW -> .035f
            VisualTheme.HALFTONE, VisualTheme.WEB_SLINGER, VisualTheme.AERO_CHARGE -> .016f
            VisualTheme.NEO_SWISS -> -.035f
            else -> -.01f
        }
    }

    /** Small grey label above or below a figure, e.g. "Range Left" or "km/h". */
    fun caption(s: String, sizeSp: Float = 12f, color: Int = Palette.MUTED) = text(s, sizeSp, color, Weight.MEDIUM)

    fun sectionLabel(s: String) = text(s, 13f, Palette.MUTED, Weight.MEDIUM).apply {
        setPadding(dp(4), dp(4), dp(4), 0)
    }

    /** Accent-coloured section heading with a small icon, e.g. "Calls". */
    fun sectionHeader(iconRes: Int, s: String): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(10), dp(4), 0)
        addView(icon(iconRes, 14, Palette.ACCENT_SOFT), LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(8) })
        addView(text(s, 13f, Palette.ACCENT_SOFT, Weight.MEDIUM))
    }

    fun vstack(gapDp: Int, vararg views: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        if (gapDp > 0) {
            dividerDrawable = gap(gapDp)
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
        views.forEach { addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
    }

    /** Horizontal row; views passed in [weighted] fill the space evenly. */
    fun hstack(gapDp: Int, vararg views: View, weighted: Boolean = false): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        if (gapDp > 0) {
            dividerDrawable = gap(gapDp)
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
        views.forEach {
            val lp = if (weighted) {
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            } else {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            addView(it, lp)
        }
    }

    /** A flexible spacer for [hstack]. */
    fun spring(): View = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
    }

    /**
     * A card's existing heading is a decorative hint only: stable across sibling reordering and
     * independent of Studio's style IDs. Callers without a clear textual title can pass a fixed key.
     * Never read editable text fields or use a global counter (which changes on screen rebuild).
     */
    private fun panelVariant(views: Array<out View>, artworkKey: String?): PanelVariant {
        if (artworkKey != null) return PanelVariant.fromHint(artworkKey)
        fun heading(view: View, depth: Int): String? {
            if (depth > 4 || view is EditText || view.visibility == View.GONE) return null
            if (view is TextView && view !is Button && view !is Switch) {
                val label = view.text?.toString()?.lineSequence()?.firstOrNull()?.trim().orEmpty()
                if (label.length in 2..96 && label.any(Char::isLetter) && !label.first().isDigit()) return label
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) {
                heading(view.getChildAt(i), depth + 1)?.let { return it }
            }
            return null
        }
        return PanelVariant.fromHint(views.firstNotNullOfOrNull { heading(it, 0) })
    }

    fun card(vararg views: View, gapDp: Int = 12, padDp: Int = 16, radiusDp: Int = 20,
             artworkKey: String? = null): LinearLayout {
        val dt = DesignStudio.tokens(ctx)
        val effectiveGap = if (dt.cardEnabled) dt.cardGap else gapDp
        val effectivePad = if (dt.cardEnabled) dt.cardPad else padDp
        return vstack(effectiveGap, *views).apply {
            background = if (dt.cardEnabled) {
                val endCol = if (dt.cardGradient) Accents.blend(Palette.SURFACE, Palette.ACCENT, 0.16f) else null
                DesignStudio.buildBoxDrawable(
                    density, Palette.SURFACE, endCol, dt.cardRadius, dt.cardBorderW, Palette.BORDER,
                    dt.cardShadowX, dt.cardShadowY, dt.cardElevation,
                )
            } else if (ThemeDecor.design != null) {
                themedSurface(Palette.SURFACE, radiusDp, PanelRole.CARD,
                    variant = panelVariant(views, artworkKey))
            } else {
                cardSurface(Palette.SURFACE, radiusDp, Palette.BORDER)
            }
            if (dt.cardEnabled) {
                elevation = dp(dt.cardElevation).toFloat()
            } else if (Palette.surfaceStyle == Palette.SurfaceStyle.NEUMORPHISM ||
                Palette.surfaceStyle == Palette.SurfaceStyle.SKEUOMORPHISM ||
                Palette.surfaceStyle == Palette.SurfaceStyle.POLYMORPHISM
            ) {
                elevation = dp(4).toFloat()
            }
            setPadding(dp(effectivePad), dp(effectivePad), dp(effectivePad), dp(effectivePad))
        }
    }

    /** A card of rows separated by hairlines. */
    fun listCard(vararg rows: View, artworkKey: String? = null): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = if (ThemeDecor.design != null) themedSurface(Palette.SURFACE, 18, PanelRole.GROUP,
            variant = panelVariant(rows, artworkKey))
            else cardSurface(Palette.SURFACE, 20, Palette.BORDER)
        if (Palette.surfaceStyle == Palette.SurfaceStyle.NEUMORPHISM ||
            Palette.surfaceStyle == Palette.SurfaceStyle.SKEUOMORPHISM ||
            Palette.surfaceStyle == Palette.SurfaceStyle.POLYMORPHISM
        ) {
            elevation = dp(4).toFloat()
        }
        setPadding(dp(16), dp(2), dp(16), dp(2))
        dividerDrawable = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            if (ThemeDecor.design != null) intArrayOf(Palette.BORDER, Palette.INPUT_BORDER, Palette.BORDER)
            else intArrayOf(Palette.BORDER, Palette.BORDER),
        ).apply { setSize(1, dp(1)) }
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        rows.forEach { addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
    }

    /** Title (+ optional subtitle) on the left, [trailing] on the right. */
    fun row(title: String, subtitle: String? = null, trailing: View? = null, leading: View? = null, tag: String? = null): LinearLayout {
        val head: View = if (tag == null) text(title, 15f, Palette.TEXT, Weight.MEDIUM) else LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(text(title, 15f, Palette.TEXT, Weight.MEDIUM))
            addView(
                text(tag, 11f, Palette.MUTED, Weight.MEDIUM).apply {
                    background = rounded(Color.TRANSPARENT, 999, Palette.BORDER)
                    setPadding(dp(6), dp(1), dp(6), dp(1))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) },
            )
        }
        val texts = vstack(2, head).apply {
            if (subtitle != null) addView(text(subtitle, 12f, Palette.MUTED))
        }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(0, dp(10), 0, dp(10))
            if (leading != null) {
                addView(leading, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(12) })
            }
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (trailing != null) {
                addView(trailing, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
            }
        }
    }

    /** A row that is itself a button, with a chevron or a value on the right. */
    fun navRow(title: String, value: String? = null, onClick: () -> Unit): LinearLayout =
        row(title, trailing = text(value ?: "›", if (value == null) 20f else 13f, Palette.MUTED)).apply {
            isClickable = true
            isFocusable = true
            background = RippleDrawable(ColorStateList.valueOf(Palette.RIPPLE), null, rounded(Color.WHITE, 8))
            setOnClickListener { onClick() }
        }

    fun switchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val sw = Switch(ctx).apply {
            isChecked = checked
            contentDescription = title
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.WHITE, Palette.SWITCH_THUMB_OFF),
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Palette.ACCENT, Palette.INPUT_BORDER),
            )
            setOnCheckedChangeListener { _, c -> onChange(c) }
        }
        return row(title, subtitle, sw).apply {
            if (ThemeDecor.design != null) background = themedPressable(Color.TRANSPARENT, 8, PanelRole.ROW, null)
            setOnClickListener { sw.toggle() }
        }
    }

    fun button(label: String, style: Btn = Btn.PRIMARY, heightDp: Int = 52, onClick: () -> Unit): Button {
        val dt = DesignStudio.tokens(ctx)
        return Button(ctx).apply {
            text = label
            isAllCaps = dt.textUppercase
            stateListAnimator = null
            minHeight = dp(heightDp)
            minimumHeight = dp(heightDp)
            val ph = if (dt.btnEnabled) dp(dt.btnPadH) else dp(14)
            setPadding(ph, 0, ph, 0)
            val (bg, fg, stroke) = when (style) {
                Btn.PRIMARY -> Triple(Palette.ACCENT, Palette.ON_ACCENT, null)
                Btn.SECONDARY -> Triple(Palette.SURFACE, Palette.TEXT, Palette.INPUT_BORDER)
                Btn.DANGER -> Triple(Palette.DANGER_BG, Palette.DANGER, Palette.DANGER_BORDER)
                Btn.OK -> Triple(Palette.OK_BG, Palette.OK, Palette.OK_BORDER)
                Btn.WARN -> Triple(Palette.WARN_BG, Palette.WARN, Palette.WARN_BORDER)
            }
            background = if (dt.btnEnabled) {
                val endCol = if (dt.btnGradient && style == Btn.PRIMARY) Palette.BUTTON_END
                    else if (dt.btnGradient) Accents.blend(bg, Palette.ACCENT, 0.14f) else null
                val box = DesignStudio.buildBoxDrawable(
                    density, bg, endCol, dt.btnRadius, dt.btnBorderW, stroke ?: Palette.INPUT_BORDER,
                    dt.btnShadowX, dt.btnShadowY, dt.btnShadowZ,
                )
                RippleDrawable(ColorStateList.valueOf(Palette.RIPPLE), box, null)
            } else {
                if (style == Btn.PRIMARY) accentPressable(16) else pressable(bg, 16, stroke)
            }
            if (dt.btnEnabled) elevation = dp(dt.btnShadowZ).toFloat()
            DesignStudio.attachPressAnim(this, dt.btnAnim)
            setTextColor(fg)
            applyTypography(this, 15f, Typeface.BOLD)
            if (dt.textShadowR > 0) setShadowLayer(dt.textShadowR * density, 0f, density, 0x88000000.toInt())
            setOnClickListener { onClick() }
        }
    }

    /** Small rounded label, e.g. "Connected". */
    fun pill(label: String, fg: Int, bg: Int): TextView = text(label, 12f, fg, Weight.BOLD).apply {
        background = rounded(bg, 999)
        setPadding(dp(10), dp(5), dp(10), dp(5))
    }

    /** Round status badge: a tick, a "!" or a step number. */
    fun badge(kind: Badge): TextView = text("", 12f, Palette.TEXT, Weight.BOLD).apply {
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
        setWidth(dp(26))
        setHeight(dp(26))
        setLineSpacing(0f, 1f)
        when (kind) {
            is Badge.Done -> { text = "✓"; setTextColor(Palette.OK); background = rounded(Palette.OK_BG, 13) }
            is Badge.Todo -> { text = "!"; setTextColor(Palette.WARN); background = rounded(Palette.WARN_BG, 13) }
            is Badge.Step -> { text = kind.n.toString(); setTextColor(Palette.MUTED); background = rounded(Color.TRANSPARENT, 13, Palette.INPUT_BORDER) }
        }
    }

    sealed class Badge {
        object Done : Badge()
        object Todo : Badge()
        class Step(val n: Int) : Badge()
    }

    fun icon(resId: Int, sizeDp: Int, tint: Int, description: String? = null): ImageView = ImageView(ctx).apply {
        setImageResource(resId)
        imageTintList = ColorStateList.valueOf(tint)
        contentDescription = description
        importantForAccessibility = if (description == null) View.IMPORTANT_FOR_ACCESSIBILITY_NO else View.IMPORTANT_FOR_ACCESSIBILITY_YES
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        minimumWidth = dp(sizeDp)
        minimumHeight = dp(sizeDp)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    /** A boxed icon, as used for the bike and the guidance arrow. */
    fun iconTile(resId: Int, boxDp: Int, iconDp: Int, tint: Int, bg: Int, radiusDp: Int): LinearLayout =
        LinearLayout(ctx).apply {
            gravity = Gravity.CENTER
            val border = if (ThemeDecor.design != null) Accents.withAlpha(tint, 56) else null
            background = themedSurface(bg, radiusDp, PanelRole.ICON, border)
            addView(icon(resId, iconDp, tint), LinearLayout.LayoutParams(dp(iconDp), dp(iconDp)))
            layoutParams = LinearLayout.LayoutParams(dp(boxDp), dp(boxDp))
            minimumWidth = dp(boxDp)
            minimumHeight = dp(boxDp)
        }

    fun input(value: String, hint: String, numeric: Boolean = false, decimal: Boolean = false, onChange: (String) -> Unit): EditText =
        EditText(ctx).apply {
            setText(value)
            this.hint = hint
            setTextColor(Palette.TEXT)
            setHintTextColor(withFontOpacity(Palette.MUTED))
            applyTypography(this, 14f)
            background = if (ThemeDecor.design != null) themedSurface(Palette.INSET, 10, PanelRole.INPUT, Palette.INPUT_BORDER)
                else when (Palette.surfaceStyle) {
                    Palette.SurfaceStyle.GLASSMORPHISM -> glassSurface(Palette.INSET, 10, Palette.INPUT_BORDER)
                    Palette.SurfaceStyle.NEUMORPHISM -> neumorphicInset(Palette.INSET, 10)
                    else -> rounded(Palette.INSET, 10, Palette.INPUT_BORDER)
                }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            minWidth = dp(120)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            isSingleLine = true
            inputType = if (decimal) {
                android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            } else if (numeric) {
                android.text.InputType.TYPE_CLASS_NUMBER
            } else {
                android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            }
            contentDescription = hint
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { onChange(s?.toString()?.trim().orEmpty()) }
            })
        }

    /** Two-option segmented control. Returns the view; [onPick] gets 0 or 1. */
    fun segmented(left: String, right: String, selected: Int, onPick: (Int) -> Unit): LinearLayout =
        segmented(listOf(left, right), selected, onPick = onPick)

    /** "Shown For" row with a 3 / 5 / 10 / 15 s picker, for text shown on the dash. */
    fun durationRow(seconds: Int, onPick: (Int) -> Unit): LinearLayout {
        val choices = com.mayureshraval.accessnav.util.Prefs.MESSAGE_SECONDS
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(12))
            addView(text("Shown For", 13f, Palette.MUTED, Weight.MEDIUM))
            addView(
                segmented(choices.map { "$it s" }, choices.indexOf(seconds).coerceAtLeast(0), fill = true) { onPick(choices[it]) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) },
            )
        }
    }

    /** "ⓘ How Accurate Is This?": one quiet line that opens the full explanation. */
    fun infoNote(label: String, onClick: () -> Unit): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(6), dp(4), dp(6))
        isClickable = true
        isFocusable = true
        contentDescription = label
        addView(text("ⓘ", 15f, Palette.ACCENT_SOFT), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = dp(8) })
        addView(text(label, 13f, Palette.ACCENT_SOFT, Weight.MEDIUM))
        setOnClickListener { onClick() }
    }

    /** Segmented control; [onPick] gets the index of the chosen option. */
    /** [fill]: the options share the full width equally, for a control on its own line. */
    /** [stay]: false keeps the highlight where it was, for a switcher that opens another page. */
    fun segmented(labels: List<String>, selected: Int, padDp: Int = 14, fill: Boolean = false, stay: Boolean = true, onPick: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            background = if (Palette.surfaceStyle == Palette.SurfaceStyle.GLASSMORPHISM) {
                glassSurface(Palette.INSET, 12, Palette.INPUT_BORDER)
            } else rounded(Palette.INSET, 12, Palette.INPUT_BORDER)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val buttons = labels.map { label ->
            text(label, 13f, Palette.MUTED, Weight.BOLD).apply {
                gravity = Gravity.CENTER
                setPadding(dp(padDp), dp(7), dp(padDp), dp(7))
                isClickable = true
                isFocusable = true
                contentDescription = label
            }
        }
        fun paint(sel: Int) {
            buttons.forEachIndexed { i, b ->
                b.setTextColor(if (i == sel) Palette.ON_ACCENT else Palette.MUTED)
                b.background = if (i == sel) accentPressable(9) else null
                b.isSelected = i == sel
            }
        }
        buttons.forEachIndexed { i, b ->
            b.setOnClickListener { if (stay) paint(i); onPick(i) }
            if (fill) {
                box.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            } else {
                box.addView(b)
            }
        }
        paint(selected)
        return box
    }

    /** Dot + label, e.g. "● Scanning". */
    fun dotLabel(label: String, color: Int): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(
            View(ctx).apply { background = rounded(color, 4) },
            LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) },
        )
        addView(text(label, 12f, color, Weight.MEDIUM))
    }

    /**
     * Grid of accent swatches, three per row. [onPick] gets the preset key.
     * The Wallpaper option shows only where the phone supports it.
     */
    fun accentPicker(selected: String, onPick: (String) -> Unit): LinearLayout {
        val keys = ArrayList<String>()
        if (Accents.wallpaperSupported) keys += Accents.WALLPAPER
        Accents.presets.forEach { keys += it.key }
        val grid = vstack(12)
        keys.chunked(3).forEach { rowKeys ->
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until 3) {
                val key = rowKeys.getOrNull(i)
                if (key == null) { row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f)); continue }
                val a = Accents.resolve(ctx, key, Palette.isLight)
                val chosen = key == selected
                val cell = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(SwatchView(ctx, intArrayOf(a[0], a[1], a[2]), chosen),
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))
                    addView(text(Accents.name(key), 12f, if (chosen) Palette.TEXT else Palette.MUTED, if (chosen) Weight.BOLD else Weight.MEDIUM)
                        .apply { gravity = Gravity.CENTER },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
                }.apply {
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Accent ${Accents.name(key)}"
                    isSelected = chosen
                    background = RippleDrawable(ColorStateList.valueOf(Palette.RIPPLE), null, rounded(Color.WHITE, 14))
                    setPadding(0, dp(4), 0, dp(4))
                    setOnClickListener { onPick(key) }
                }
                row.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            grid.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        return grid
    }

    /**
     * A sheet that slides up from the bottom, with a grab handle, holding
     * [views]. Returns the dialog, already shown.
     */
    fun sheet(vararg views: View): android.app.Dialog {
        val dialog = android.app.Dialog(ctx)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val body = vstack(14, *views).apply {
            setPadding(dp(20), dp(10), dp(20), dp(20))
            background = if (ThemeDecor.design != null) themedSurface(Palette.SHEET, 21, PanelRole.DIALOG)
            else if (Palette.surfaceStyle == Palette.SurfaceStyle.GLASSMORPHISM) {
                glassSurface(Palette.SHEET, 24, Palette.GLASS_BORDER)
            } else GradientDrawable().apply {
                setColor(Palette.SHEET)
                val r = dp(26).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            addView(View(ctx).apply { background = rounded(Palette.BORDER, 3) }, 0,
                LinearLayout.LayoutParams(dp(36), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        }
        dialog.setContentView(android.widget.ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; addView(body) })
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.show()
        blurGlassWindow(dialog.window)
        return dialog
    }
}
