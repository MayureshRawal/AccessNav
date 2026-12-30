package com.mayureshraval.accessnav.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Native CRED-style Design Studio engine for AccessNav.
 * Provides CSS-like design tokens (radius, padding, margin, borders, X/Y/Z drop
 * shadows, gradients, text effects, press/entrance animations), draggable/ordered
 * homescreen layout, customizable bottom tab bar, and per-screen 3-dot overrides
 * — all in 100% native Kotlin Views with zero WebView overhead.
 */
object DesignStudio {

    private const val PREF_FILE = "accessnav_design_studio"
    private const val K_TOKENS = "tokens_json"
    private const val K_SCREEN_PREFIX = "screen_style_"

    val DEFAULT_HOME_ORDER = listOf(
        "scooter", "connect", "bonded", "low_range",
        "panel", "chips", "roadsense", "music", "ride", "month",
    )

    val HOME_LABELS = mapOf(
        "scooter" to "Scooter Card (Hero)",
        "connect" to "Connect Button",
        "bonded" to "Bluetooth Warning",
        "low_range" to "Low Fuel Warning",
        "panel" to "Live Dash Panel",
        "chips" to "Quick Status Chips",
        "roadsense" to "RoadSense Feed",
        "music" to "Music Bar",
        "ride" to "Current Ride Card",
        "month" to "Month Summary Card",
    )

    val DEFAULT_TAB_ORDER = listOf("RIDE", "TRIPS", "MAPS", "BIKE", "ACTIVITY", "SETTINGS")

    data class Tokens(
        var btnEnabled: Boolean = false,
        var btnRadius: Int = 16,
        var btnPadH: Int = 14,
        var btnPadV: Int = 0,
        var btnBorderW: Int = 0,
        var btnShadowX: Int = 0,
        var btnShadowY: Int = 3,
        var btnShadowZ: Int = 4,
        var btnGradient: Boolean = true,
        var btnAnim: String = "scale", // none, scale, bounce, lift, glow

        var cardEnabled: Boolean = false,
        var cardRadius: Int = 20,
        var cardPad: Int = 16,
        var cardGap: Int = 12,
        var cardBorderW: Int = 1,
        var cardShadowX: Int = 0,
        var cardShadowY: Int = 4,
        var cardElevation: Int = 4,
        var cardGradient: Boolean = false,

        var textShadowX: Int = 0,
        var textShadowY: Int = 0,
        var textShadowR: Int = 0,
        var textUppercase: Boolean = false,
        var textLetterSpacing: Float = 0f,

        var imgRadius: Int = 14,
        var imgBorderW: Int = 0,
        var imgElevation: Int = 0,

        var tabOrder: List<String> = DEFAULT_TAB_ORDER,
        var tabStyle: String = "dock", // dock, pill, floating, flat
        var tabRadius: Int = 20,
        var tabPadV: Int = 7,
        var tabBorderW: Int = 1,
        var tabElevation: Int = 6,
        var tabShowLabels: Boolean = true,
        var tabIconSize: Int = 21,
        var tabBg: Int = 0,
        var tabActiveBg: Int = 0,
        var tabActiveFg: Int = 0,
        var tabInactiveFg: Int = 0,

        var homeOrder: List<String> = DEFAULT_HOME_ORDER,
        var homeHidden: Set<String> = emptySet(),
    )

    data class ScreenStyle(
        var bgColor: Int = 0,
        var textColor: Int = 0,
        var accentColor: Int = 0,
        var padH: Int = -1,
        var padV: Int = -1,
        var gap: Int = -1,
        var offsetX: Int = 0,
        var offsetY: Int = 0,
        var zIndex: Int = 0,
        var textEffect: String = "none", // none, shadow, glow, bold, uppercase
        var enterAnim: String = "none",  // none, fade, slide_up, scale_pop, spring
    )

    private var cached: Tokens? = null
    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    fun tokens(ctx: Context): Tokens {
        cached?.let { return it }
        val raw = sp(ctx).getString(K_TOKENS, null) ?: return Tokens().also { cached = it }
        val t = runCatching { parseTokens(JSONObject(raw)) }.getOrElse { Tokens() }
        cached = t
        return t
    }

    fun saveTokens(ctx: Context, t: Tokens) {
        cached = t
        sp(ctx).edit().putString(K_TOKENS, encodeTokens(t).toString()).apply()
    }

    fun resetTokens(ctx: Context) {
        val t = Tokens()
        saveTokens(ctx, t)
    }

    fun screenStyle(ctx: Context, key: String): ScreenStyle {
        val raw = sp(ctx).getString(K_SCREEN_PREFIX + key, null) ?: return ScreenStyle()
        return runCatching {
            val o = JSONObject(raw)
            ScreenStyle(
                bgColor = o.optInt("bg", 0),
                textColor = o.optInt("fg", 0),
                accentColor = o.optInt("ac", 0),
                padH = o.optInt("ph", -1),
                padV = o.optInt("pv", -1),
                gap = o.optInt("gp", -1),
                offsetX = o.optInt("ox", 0),
                offsetY = o.optInt("oy", 0),
                zIndex = o.optInt("zi", 0),
                textEffect = o.optString("te", "none"),
                enterAnim = o.optString("ea", "none"),
            )
        }.getOrElse { ScreenStyle() }
    }

    fun saveScreenStyle(ctx: Context, key: String, s: ScreenStyle) {
        val o = JSONObject().apply {
            put("bg", s.bgColor); put("fg", s.textColor); put("ac", s.accentColor)
            put("ph", s.padH); put("pv", s.padV); put("gp", s.gap)
            put("ox", s.offsetX); put("oy", s.offsetY); put("zi", s.zIndex)
            put("te", s.textEffect); put("ea", s.enterAnim)
        }
        sp(ctx).edit().putString(K_SCREEN_PREFIX + key, o.toString()).apply()
    }

    fun clearScreenStyle(ctx: Context, key: String) {
        sp(ctx).edit().remove(K_SCREEN_PREFIX + key).apply()
    }

    private fun encodeTokens(t: Tokens): JSONObject = JSONObject().apply {
        put("btnEn", t.btnEnabled); put("btnR", t.btnRadius); put("btnPH", t.btnPadH); put("btnPV", t.btnPadV)
        put("btnBW", t.btnBorderW); put("btnSX", t.btnShadowX); put("btnSY", t.btnShadowY); put("btnSZ", t.btnShadowZ)
        put("btnG", t.btnGradient); put("btnA", t.btnAnim)
        put("cEn", t.cardEnabled); put("cR", t.cardRadius); put("cP", t.cardPad); put("cG", t.cardGap)
        put("cBW", t.cardBorderW); put("cSX", t.cardShadowX); put("cSY", t.cardShadowY)
        put("cEl", t.cardElevation); put("cGr", t.cardGradient)
        put("tSX", t.textShadowX); put("tSY", t.textShadowY); put("tSR", t.textShadowR)
        put("tUp", t.textUppercase); put("tLS", t.textLetterSpacing.toDouble())
        put("iR", t.imgRadius); put("iBW", t.imgBorderW); put("iEl", t.imgElevation)
        put("tabO", JSONArray(t.tabOrder)); put("tabS", t.tabStyle); put("tabR", t.tabRadius)
        put("tabPV", t.tabPadV); put("tabBW", t.tabBorderW); put("tabEl", t.tabElevation)
        put("tabL", t.tabShowLabels); put("tabIS", t.tabIconSize)
        put("tabBg", t.tabBg); put("tabABg", t.tabActiveBg); put("tabAFg", t.tabActiveFg); put("tabIFg", t.tabInactiveFg)
        put("hO", JSONArray(t.homeOrder)); put("hH", JSONArray(t.homeHidden.toList()))
    }

    private fun parseTokens(o: JSONObject): Tokens {
        fun listOf(key: String, fallback: List<String>): List<String> {
            val a = o.optJSONArray(key) ?: return fallback
            val out = ArrayList<String>(a.length())
            for (i in 0 until a.length()) out += a.getString(i)
            return out.ifEmpty { fallback }
        }
        val tabO = listOf("tabO", DEFAULT_TAB_ORDER).let { saved ->
            val kept = saved.filter { it in DEFAULT_TAB_ORDER }
            kept + DEFAULT_TAB_ORDER.filter { it !in kept }
        }
        val homeO = listOf("hO", DEFAULT_HOME_ORDER).let { saved ->
            val kept = saved.filter { it in DEFAULT_HOME_ORDER }
            kept + DEFAULT_HOME_ORDER.filter { it !in kept }
        }
        val hidden = listOf("hH", emptyList()).toSet()
        return Tokens(
            btnEnabled = o.optBoolean("btnEn", false),
            btnRadius = o.optInt("btnR", 16),
            btnPadH = o.optInt("btnPH", 14),
            btnPadV = o.optInt("btnPV", 0),
            btnBorderW = o.optInt("btnBW", 0),
            btnShadowX = o.optInt("btnSX", 0),
            btnShadowY = o.optInt("btnSY", 3),
            btnShadowZ = o.optInt("btnSZ", 4),
            btnGradient = o.optBoolean("btnG", true),
            btnAnim = o.optString("btnA", "scale"),
            cardEnabled = o.optBoolean("cEn", false),
            cardRadius = o.optInt("cR", 20),
            cardPad = o.optInt("cP", 16),
            cardGap = o.optInt("cG", 12),
            cardBorderW = o.optInt("cBW", 1),
            cardShadowX = o.optInt("cSX", 0),
            cardShadowY = o.optInt("cSY", 4),
            cardElevation = o.optInt("cEl", 4),
            cardGradient = o.optBoolean("cGr", false),
            textShadowX = o.optInt("tSX", 0),
            textShadowY = o.optInt("tSY", 0),
            textShadowR = o.optInt("tSR", 0),
            textUppercase = o.optBoolean("tUp", false),
            textLetterSpacing = o.optDouble("tLS", 0.0).toFloat(),
            imgRadius = o.optInt("iR", 14),
            imgBorderW = o.optInt("iBW", 0),
            imgElevation = o.optInt("iEl", 0),
            tabOrder = tabO,
            tabStyle = o.optString("tabS", "dock"),
            tabRadius = o.optInt("tabR", 20),
            tabPadV = o.optInt("tabPV", 7),
            tabBorderW = o.optInt("tabBW", 1),
            tabElevation = o.optInt("tabEl", 6),
            tabShowLabels = o.optBoolean("tabL", true),
            tabIconSize = o.optInt("tabIS", 21),
            tabBg = o.optInt("tabBg", 0),
            tabActiveBg = o.optInt("tabABg", 0),
            tabActiveFg = o.optInt("tabAFg", 0),
            tabInactiveFg = o.optInt("tabIFg", 0),
            homeOrder = homeO,
            homeHidden = hidden,
        )
    }

    // ---- native CRED-style drawable & motion builders -----------------------

    fun buildBoxDrawable(
        density: Float,
        fill: Int,
        endColor: Int?,
        radiusDp: Int,
        borderWdp: Int,
        borderColor: Int,
        shadowXdp: Int,
        shadowYdp: Int,
        shadowZdp: Int,
    ): Drawable {
        val r = radiusDp * density
        val face = if (endColor != null && endColor != fill) {
            GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(fill, endColor))
        } else {
            GradientDrawable().apply { setColor(fill) }
        }
        face.cornerRadius = r
        if (borderWdp > 0 && Color.alpha(borderColor) > 0) {
            face.setStroke((borderWdp * density).toInt().coerceAtLeast(1), borderColor)
        }
        if (shadowZdp <= 0 && shadowXdp == 0 && shadowYdp == 0) return face
        val sh = GradientDrawable().apply {
            setColor(0x55000000)
            cornerRadius = r
        }
        val sx = (shadowXdp * density).toInt()
        val sy = (shadowYdp * density).toInt()
        val padL = (-sx).coerceAtLeast(0)
        val padT = (-sy).coerceAtLeast(0)
        val padR = sx.coerceAtLeast(0)
        val padB = sy.coerceAtLeast(0)
        return LayerDrawable(arrayOf<Drawable>(sh, face)).apply {
            setLayerInset(0, sx.coerceAtLeast(0), sy.coerceAtLeast(0), (-sx).coerceAtLeast(0), (-sy).coerceAtLeast(0))
            setLayerInset(1, padL, padT, padR, padB)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachPressAnim(view: View, kind: String) {
        if (kind == "none") {
            view.setOnTouchListener(null)
            return
        }
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> when (kind) {
                    "scale" -> v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(80).start()
                    "bounce" -> v.animate().scaleX(0.91f).scaleY(0.91f).setDuration(90).start()
                    "lift" -> v.animate().translationY(-6f).scaleX(1.02f).scaleY(1.02f).setDuration(90).start()
                    "glow" -> v.animate().alpha(0.84f).scaleX(0.97f).scaleY(0.97f).setDuration(80).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> when (kind) {
                    "bounce" -> v.animate().scaleX(1f).scaleY(1f).setInterpolator(OvershootInterpolator(2.8f)).setDuration(240).start()
                    "lift" -> v.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(150).start()
                    "glow" -> v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150).start()
                    else -> v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                }
            }
            false
        }
    }

    fun applyScreenStyle(root: View, s: ScreenStyle, density: Float) {
        if (s.bgColor != 0) root.setBackgroundColor(s.bgColor)
        root.translationX = s.offsetX * density
        root.translationY = s.offsetY * density
        root.elevation = s.zIndex * density
        if (s.padH >= 0 || s.padV >= 0) {
            val ph = if (s.padH >= 0) (s.padH * density).toInt() else root.paddingLeft
            val pv = if (s.padV >= 0) (s.padV * density).toInt() else root.paddingTop
            root.setPadding(ph, pv, ph, pv)
        }
        if (s.textColor != 0 || s.textEffect != "none") {
            applyTextEffectsRecursive(root, s, density)
        }
        when (s.enterAnim) {
            "fade" -> { root.alpha = 0f; root.animate().alpha(1f).setDuration(240).start() }
            "slide_up" -> { root.alpha = 0f; root.translationY = s.offsetY * density + 48f; root.animate().alpha(1f).translationY(s.offsetY * density).setDuration(260).start() }
            "scale_pop" -> { root.scaleX = 0.94f; root.scaleY = 0.94f; root.alpha = 0.3f; root.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220).start() }
            "spring" -> { root.scaleX = 0.92f; root.scaleY = 0.92f; root.animate().scaleX(1f).scaleY(1f).setInterpolator(OvershootInterpolator(1.6f)).setDuration(300).start() }
        }
    }

    private fun applyTextEffectsRecursive(v: View, s: ScreenStyle, density: Float) {
        if (v is TextView) {
            if (s.textColor != 0) v.setTextColor(s.textColor)
            when (s.textEffect) {
                "shadow" -> v.setShadowLayer(4f * density, 2f * density, 2f * density, 0xAA000000.toInt())
                "glow" -> v.setShadowLayer(10f * density, 0f, 0f, if (s.accentColor != 0) s.accentColor else Palette.ACCENT)
                "bold" -> v.setTypeface(v.typeface, android.graphics.Typeface.BOLD)
                "uppercase" -> v.isAllCaps = true
            }
        } else if (v is ViewGroup) {
            for (i in 0 until v.childCount) applyTextEffectsRecursive(v.getChildAt(i), s, density)
        }
    }

    // ---- Studio sheets (CRED-style live editors) ----------------------------

    private val COLOR_SWATCHES = listOf(
        "Default" to 0,
        "Obsidian" to 0xFF0A0F18.toInt(),
        "Carbon" to 0xFF161922.toInt(),
        "Royal Blue" to 0xFF0B2561.toInt(),
        "Crimson" to 0xFF7A0D19.toInt(),
        "Emerald" to 0xFF064E3B.toInt(),
        "Violet" to 0xFF2E1065.toInt(),
        "Parchment" to 0xFFF4EFE6.toInt(),
        "White" to 0xFFFFFFFF.toInt(),
        "Gold" to 0xFFF5C451.toInt(),
        "Cyan" to 0xFF38E8FF.toInt(),
        "Acid Lime" to 0xFFC6FF3D.toInt(),
        "Coral" to 0xFFFF6B6B.toInt(),
        "Yellow" to 0xFFFCD34D.toInt(),
    )

    private fun sliderRow(ui: Ui, label: String, min: Int, max: Int, value: Int, suffix: String = "dp", onChange: (Int) -> Unit): View {
        val valTv = ui.text("$value$suffix", 12f, Palette.ACCENT_SOFT, Ui.Weight.BOLD)
        val seek = SeekBar(ui.ctx).apply {
            ui.styleSlider(this)
            this.max = max - min
            progress = (value - min).coerceIn(0, max - min)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = p + min
                    valTv.text = "$v$suffix"
                    if (fromUser) onChange(v)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        return ui.vstack(4,
            ui.hstack(8, ui.text(label, 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM), ui.spring(), valTv),
            seek,
        )
    }

    private fun colorRow(ui: Ui, label: String, current: Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(ui.ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        COLOR_SWATCHES.forEach { (name, col) ->
            val chip = View(ui.ctx).apply {
                val bg = if (col == 0) Palette.INSET else col
                background = ui.rounded(bg, 14, if (col == current) Palette.ACCENT else Palette.BORDER)
                contentDescription = name
                isClickable = true
                setOnClickListener { onPick(col) }
            }
            row.addView(chip, LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)).apply { marginEnd = ui.dp(6) })
        }
        val scroll = android.widget.HorizontalScrollView(ui.ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        return ui.vstack(4, ui.text(label, 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM), scroll)
    }

    /** 3-dot per-activity customization sheet. */
    fun showScreenSheet(host: MainActivity, tab: MainActivity.Tab) {
        val ui = host.ui
        val s = screenStyle(host, tab.name)
        var dialog: android.app.Dialog? = null
        val anims = listOf("none", "fade", "slide_up", "scale_pop", "spring")
        val effects = listOf("none", "shadow", "glow", "bold", "uppercase")
        val content = ui.vstack(
            12,
            ui.title("Customize ${tab.label}", 20f),
            ui.text("Per-activity CSS-like controls: background, text color, spacing, X/Y offset, z-index, text FX & animation.", 12f, Palette.MUTED),
            colorRow(ui, "Background Color", s.bgColor) { s.bgColor = it },
            colorRow(ui, "Text Color", s.textColor) { s.textColor = it },
            colorRow(ui, "Accent / Glow Color", s.accentColor) { s.accentColor = it },
            sliderRow(ui, "Padding H", 0, 32, s.padH.coerceAtLeast(0)) { s.padH = it },
            sliderRow(ui, "Padding V", 0, 32, s.padV.coerceAtLeast(0)) { s.padV = it },
            sliderRow(ui, "Offset X", -32, 32, s.offsetX) { s.offsetX = it },
            sliderRow(ui, "Offset Y", -32, 32, s.offsetY) { s.offsetY = it },
            sliderRow(ui, "Z-Index / Elevation", 0, 24, s.zIndex) { s.zIndex = it },
            ui.text("Text Effect", 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM),
            ui.segmented(effects.map { it.replace('_', ' ') }, effects.indexOf(s.textEffect).coerceAtLeast(0), padDp = 6, fill = true) {
                s.textEffect = effects[it]
            },
            ui.text("Entrance Animation", 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM),
            ui.segmented(anims.map { it.replace('_', ' ') }, anims.indexOf(s.enterAnim).coerceAtLeast(0), padDp = 6, fill = true) {
                s.enterAnim = anims[it]
            },
            ui.hstack(8,
                ui.button("Apply", Ui.Btn.PRIMARY, 46) {
                    saveScreenStyle(host, tab.name, s)
                    dialog?.dismiss()
                    host.reapplyStudioUi()
                },
                ui.button("Reset", Ui.Btn.SECONDARY, 46) {
                    clearScreenStyle(host, tab.name)
                    dialog?.dismiss()
                    host.reapplyStudioUi()
                },
                weighted = true,
            ),
            ui.text("Global Layout & Design", 13f, Palette.MUTED, Ui.Weight.BOLD),
            ui.hstack(6,
                ui.button("Design Tokens", Ui.Btn.SECONDARY, 40) { dialog?.dismiss(); showGlobalTokensSheet(host) },
                ui.button("Home Order", Ui.Btn.SECONDARY, 40) { dialog?.dismiss(); showHomeReorderSheet(host) },
                ui.button("Tab Bar", Ui.Btn.SECONDARY, 40) { dialog?.dismiss(); showTabBarStudioSheet(host) },
                weighted = true,
            ),
        )
        dialog = ui.sheet(content)
    }

    /** Global CSS-like design tokens editor (Buttons, Cards, Texts, Images, Shadows, Gradients, Anim). */
    fun showGlobalTokensSheet(host: MainActivity) {
        val ui = host.ui
        val t = tokens(host).copy()
        var dialog: android.app.Dialog? = null
        val anims = listOf("none", "scale", "bounce", "lift", "glow")
        val content = ui.vstack(
            11,
            ui.title("Design Tokens Studio", 20f),
            ui.text("Tune buttons, cards, texts, images, borders, X/Y/Z drop shadows, gradients & press physics natively.", 12f, Palette.MUTED),
            ui.switchRow("Custom Button Style", "Apply radius, border, shadow & gradient to buttons", t.btnEnabled) { t.btnEnabled = it },
            sliderRow(ui, "Button Radius (0=square, 32=pill)", 0, 36, t.btnRadius) { t.btnRadius = it },
            sliderRow(ui, "Button Padding H", 4, 32, t.btnPadH) { t.btnPadH = it },
            sliderRow(ui, "Button Border Width", 0, 5, t.btnBorderW) { t.btnBorderW = it },
            sliderRow(ui, "Button Shadow X", -10, 10, t.btnShadowX) { t.btnShadowX = it },
            sliderRow(ui, "Button Shadow Y", -10, 12, t.btnShadowY) { t.btnShadowY = it },
            sliderRow(ui, "Button Shadow Depth (Z)", 0, 20, t.btnShadowZ) { t.btnShadowZ = it },
            ui.switchRow("Button Gradient", "Two-tone glossy gradient fill", t.btnGradient) { t.btnGradient = it },
            ui.text("Button Press Animation", 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM),
            ui.segmented(anims, anims.indexOf(t.btnAnim).coerceAtLeast(0), padDp = 6, fill = true) { t.btnAnim = anims[it] },
            ui.switchRow("Custom Card Style", "Apply radius, padding, border & shadow to cards", t.cardEnabled) { t.cardEnabled = it },
            sliderRow(ui, "Card Radius", 0, 36, t.cardRadius) { t.cardRadius = it },
            sliderRow(ui, "Card Padding", 4, 28, t.cardPad) { t.cardPad = it },
            sliderRow(ui, "Card Border Width", 0, 5, t.cardBorderW) { t.cardBorderW = it },
            sliderRow(ui, "Card Shadow X", -10, 10, t.cardShadowX) { t.cardShadowX = it },
            sliderRow(ui, "Card Shadow Y", -10, 12, t.cardShadowY) { t.cardShadowY = it },
            sliderRow(ui, "Card Elevation (Z)", 0, 20, t.cardElevation) { t.cardElevation = it },
            ui.switchRow("Card Gradient", "Subtle diagonal bevel sheen on cards", t.cardGradient) { t.cardGradient = it },
            ui.switchRow("Uppercase All Labels", "Editorial / brutalist all-caps typography", t.textUppercase) { t.textUppercase = it },
            sliderRow(ui, "Text Shadow Blur", 0, 14, t.textShadowR) { t.textShadowR = it },
            sliderRow(ui, "Image / Icon Tile Radius", 0, 36, t.imgRadius) { t.imgRadius = it },
            ui.hstack(8,
                ui.button("Apply Live", Ui.Btn.PRIMARY, 46) {
                    saveTokens(host, t)
                    dialog?.dismiss()
                    host.reapplyStudioUi()
                },
                ui.button("Reset All", Ui.Btn.SECONDARY, 46) {
                    resetTokens(host)
                    dialog?.dismiss()
                    host.reapplyStudioUi()
                },
                weighted = true,
            ),
        )
        dialog = ui.sheet(content)
    }

    /** Reorder & toggle visibility of every section on the Home (Ride) screen. */
    fun showHomeReorderSheet(host: MainActivity) {
        val ui = host.ui
        val t = tokens(host).copy()
        val order = t.homeOrder.toMutableList()
        val hidden = t.homeHidden.toMutableSet()
        var dialog: android.app.Dialog? = null
        val listHost = ui.vstack(6)
        fun renderList() {
            listHost.removeAllViews()
            order.forEachIndexed { idx, key ->
                val isHidden = key in hidden
                val row = LinearLayout(ui.ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = ui.rounded(Palette.INSET, 12, Palette.BORDER)
                    setPadding(ui.dp(10), ui.dp(6), ui.dp(8), ui.dp(6))
                    addView(ui.text(HOME_LABELS[key] ?: key, 13f, if (isHidden) Palette.MUTED else Palette.TEXT, Ui.Weight.MEDIUM),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val eye = ui.button(if (isHidden) "Show" else "Hide", Ui.Btn.SECONDARY, 32) {
                        if (isHidden) hidden.remove(key) else hidden.add(key)
                        renderList()
                    }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) }
                    addView(eye, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(32)).apply { marginEnd = ui.dp(4) })
                    val up = ui.button("↑", Ui.Btn.SECONDARY, 32) {
                        if (idx > 0) {
                            val tmp = order[idx - 1]; order[idx - 1] = order[idx]; order[idx] = tmp
                            renderList()
                        }
                    }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) }
                    addView(up, LinearLayout.LayoutParams(ui.dp(36), ui.dp(32)).apply { marginEnd = ui.dp(4) })
                    val dn = ui.button("↓", Ui.Btn.SECONDARY, 32) {
                        if (idx < order.lastIndex) {
                            val tmp = order[idx + 1]; order[idx + 1] = order[idx]; order[idx] = tmp
                            renderList()
                        }
                    }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) }
                    addView(dn, LinearLayout.LayoutParams(ui.dp(36), ui.dp(32)))
                }
                listHost.addView(row)
            }
        }
        renderList()
        dialog = ui.sheet(
            ui.vstack(
                12,
                ui.title("Home Screen Layout", 20f),
                ui.text("Move the Connect button, Scooter card, Dash panel, or any section up/down and hide what you don't want.", 12f, Palette.MUTED),
                listHost,
                ui.hstack(8,
                    ui.button("Save Layout", Ui.Btn.PRIMARY, 46) {
                        t.homeOrder = order
                        t.homeHidden = hidden
                        saveTokens(host, t)
                        dialog?.dismiss()
                        host.reapplyStudioUi()
                    },
                    ui.button("Reset", Ui.Btn.SECONDARY, 46) {
                        t.homeOrder = DEFAULT_HOME_ORDER
                        t.homeHidden = emptySet()
                        saveTokens(host, t)
                        dialog?.dismiss()
                        host.reapplyStudioUi()
                    },
                    weighted = true,
                ),
            ),
        )
    }

    /** Reorder & customize the Bottom Tab Bar (shape, radius, icons, labels, borders, colors). */
    fun showTabBarStudioSheet(host: MainActivity) {
        val ui = host.ui
        val t = tokens(host).copy()
        val order = t.tabOrder.toMutableList()
        var dialog: android.app.Dialog? = null
        val styles = listOf("dock", "pill", "floating", "flat")
        val listHost = ui.vstack(6)
        fun renderTabs() {
            listHost.removeAllViews()
            order.forEachIndexed { idx, name ->
                val row = LinearLayout(ui.ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = ui.rounded(Palette.INSET, 12, Palette.BORDER)
                    setPadding(ui.dp(12), ui.dp(6), ui.dp(8), ui.dp(6))
                    addView(ui.text(name, 13f, Palette.TEXT, Ui.Weight.BOLD),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.button("↑", Ui.Btn.SECONDARY, 32) {
                        if (idx > 0) { val tmp = order[idx - 1]; order[idx - 1] = order[idx]; order[idx] = tmp; renderTabs() }
                    }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
                        LinearLayout.LayoutParams(ui.dp(36), ui.dp(32)).apply { marginEnd = ui.dp(4) })
                    addView(ui.button("↓", Ui.Btn.SECONDARY, 32) {
                        if (idx < order.lastIndex) { val tmp = order[idx + 1]; order[idx + 1] = order[idx]; order[idx] = tmp; renderTabs() }
                    }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
                        LinearLayout.LayoutParams(ui.dp(36), ui.dp(32)))
                }
                listHost.addView(row)
            }
        }
        renderTabs()
        dialog = ui.sheet(
            ui.vstack(
                11,
                ui.title("Bottom Bar Studio", 20f),
                ui.text("Reorder navigation tabs and customize bar shape, colors, icons, borders & elevation.", 12f, Palette.MUTED),
                listHost,
                ui.text("Bar Style", 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM),
                ui.segmented(styles, styles.indexOf(t.tabStyle).coerceAtLeast(0), padDp = 6, fill = true) { t.tabStyle = styles[it] },
                ui.switchRow("Show Text Labels", "Hide for clean icon-only bar", t.tabShowLabels) { t.tabShowLabels = it },
                sliderRow(ui, "Bar Corner Radius", 0, 36, t.tabRadius) { t.tabRadius = it },
                sliderRow(ui, "Icon Size", 16, 30, t.tabIconSize) { t.tabIconSize = it },
                sliderRow(ui, "Tab Padding V", 2, 16, t.tabPadV) { t.tabPadV = it },
                sliderRow(ui, "Border Width", 0, 4, t.tabBorderW) { t.tabBorderW = it },
                sliderRow(ui, "Elevation (Z)", 0, 20, t.tabElevation) { t.tabElevation = it },
                colorRow(ui, "Bar Background", t.tabBg) { t.tabBg = it },
                colorRow(ui, "Active Pill Bg", t.tabActiveBg) { t.tabActiveBg = it },
                colorRow(ui, "Active Icon/Text", t.tabActiveFg) { t.tabActiveFg = it },
                colorRow(ui, "Inactive Icon/Text", t.tabInactiveFg) { t.tabInactiveFg = it },
                ui.hstack(8,
                    ui.button("Apply Bar", Ui.Btn.PRIMARY, 46) {
                        t.tabOrder = order
                        saveTokens(host, t)
                        dialog?.dismiss()
                        host.reapplyStudioUi()
                    },
                    ui.button("Reset", Ui.Btn.SECONDARY, 46) {
                        t.tabOrder = DEFAULT_TAB_ORDER
                        t.tabStyle = "dock"; t.tabRadius = 20; t.tabPadV = 7
                        t.tabBorderW = 1; t.tabElevation = 6; t.tabShowLabels = true; t.tabIconSize = 21
                        t.tabBg = 0; t.tabActiveBg = 0; t.tabActiveFg = 0; t.tabInactiveFg = 0
                        saveTokens(host, t)
                        dialog?.dismiss()
                        host.reapplyStudioUi()
                    },
                    weighted = true,
                ),
            ),
        )
    }
}
