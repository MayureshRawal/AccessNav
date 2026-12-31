package com.mayureshraval.accessnav.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.mayureshraval.accessnav.util.Prefs
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

/**
 * Native CRED-style Design Studio engine for AccessNav.
 *
 * Supports:
 * - Global CSS-like tokens (buttons, cards, texts, images, borders, X/Y/Z shadows, gradients, anims)
 * - Reorderable Home Screen sections & hide/show toggles
 * - Reorderable & fully customizable Bottom Tab Bar
 * - Per-screen 3-dot overrides (bg, text, accent, padding, X/Y offset, z-index, text FX, enter anim)
 * - Live Edit Mode: tap ANY wrapper "div", inner box, button, text, or image to inspect/style it,
 *   or drag directly with your finger to reposition it and persist its X/Y coordinates
 * - Export / Import portable theme & layout packs to Offline Files or Google Drive
 */
object DesignStudio {

    private const val PREF_FILE = "accessnav_design_studio"
    private const val K_TOKENS = "tokens_json"
    private const val K_SCREEN_PREFIX = "screen_style_"
    private const val K_ELEMENTS_PREFIX = "element_styles_"

    /** Toggleable live Edit Mode for tap-to-select & drag-to-rearrange on every screen. */
    @Volatile
    var editMode: Boolean = false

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
        var btnAnim: String = "scale",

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
        var tabStyle: String = "dock",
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
        var textEffect: String = "none",
        var enterAnim: String = "none",
    )

    /** Per-element ("div", inner box, text, button, image) style override. */
    data class ElementStyle(
        var bgColor: Int = 0,
        var bgTransparent: Boolean = false,
        var bgAlphaPct: Int = 100,
        var bgImagePath: String = "",
        var textColor: Int = 0,
        var textTexturePath: String = "",
        var imgReplacePath: String = "",
        var borderColor: Int = 0,
        var borderW: Int = 0,
        var borderRadius: Int = -1, // -1 = follow corner radius
        var radius: Int = -1,
        var padH: Int = -1,
        var padV: Int = -1,
        var widthDp: Int = 0,
        var heightDp: Int = 0,
        var offsetX: Float = 0f, // dp
        var offsetY: Float = 0f, // dp
        var zIndex: Int = -1,
        var scalePct: Int = 100,
        var rotation: Int = 0,
        var alphaPct: Int = 100,
        var shadowX: Int = 0,
        var shadowY: Int = 0,
        var shadowZ: Int = 0,
        var shadowSpread: Int = 0,
        var shadowColor: Int = 0,
        var gradient: Boolean = false,
        var textSizeSp: Int = 0, // 0 = unchanged
        var textBold: Boolean = false,
        var textUppercase: Boolean = false,
        var textEffect: String = "none", // none, shadow, glow
        var hidden: Boolean = false,
        var locked: Boolean = false,
        var groupName: String = "",
    )

    private const val MAX_HISTORY = 100
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var activeInspectorFlush: (() -> Unit)? = null
    private var activeBarCancel: (() -> Unit)? = null

    internal fun cancelBarDraft() {
        val cancel = activeBarCancel
        activeBarCancel = null
        if (cancel != null) {
            flushActiveInspector()
            cancel()
        }
    }
    private var styleClipboard: ElementStyle? = null
    private val liveViewsByTab = mutableMapOf<String, MutableMap<String, java.lang.ref.WeakReference<View>>>()
    private val warnedLegacyTabs = mutableSetOf<String>()

    internal fun canEditNow(): Boolean =
        (com.mayureshraval.accessnav.service.DashService.liveBike?.speedKmh ?: 0) < 5


    fun flushActiveInspector() {
        val fn = activeInspectorFlush
        activeInspectorFlush = null
        fn?.invoke()
    }

    private var cached: Tokens? = null
    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    val undoCount: Int get() = undoStack.size
    val redoCount: Int get() = redoStack.size

    private val ALL_ELEMENT_KEYS = DEFAULT_TAB_ORDER + "_TABBAR_"

    /** Raw positional keys and older-build guarded keys are retained, but never guessed onto another node. */
    fun archivedStyleCount(ctx: Context): Int = ALL_ELEMENT_KEYS.sumOf { tab ->
        elementStyles(ctx, tab).keys.count(StudioNodes::isArchivedKey)
    }

    private fun captureState(ctx: Context): String {
        val o = JSONObject()
        o.put("tokens", encodeTokens(tokens(ctx)))
        val screensObj = JSONObject()
        val elementsObj = JSONObject()
        for (tab in DEFAULT_TAB_ORDER) {
            screensObj.put(tab, encodeScreenStyle(screenStyle(ctx, tab)))
        }
        for (key in ALL_ELEMENT_KEYS) {
            val elMap = elementStyles(ctx, key)
            if (elMap.isNotEmpty()) {
                val m = JSONObject()
                elMap.forEach { (k, v) -> m.put(k, encodeElementStyle(v)) }
                elementsObj.put(key, m)
            }
        }
        o.put("screens", screensObj)
        o.put("elements", elementsObj)
        return o.toString()
    }

    private fun restoreState(ctx: Context, raw: String) {
        val o = JSONObject(raw)
        o.optJSONObject("tokens")?.let { saveTokens(ctx, parseTokens(it), recordHistory = false) }
        o.optJSONObject("screens")?.let { sObj ->
            for (tab in DEFAULT_TAB_ORDER) {
                if (sObj.has(tab)) saveScreenStyle(ctx, tab, parseScreenStyle(sObj.getJSONObject(tab)), recordHistory = false)
                else clearScreenStyle(ctx, tab, recordHistory = false)
            }
        }
        val eObj = o.optJSONObject("elements")
        for (key in ALL_ELEMENT_KEYS) {
            val mObj = eObj?.optJSONObject(key)
            if (mObj == null) {
                clearAllElementStyles(ctx, key)
            } else {
                val map = mutableMapOf<String, ElementStyle>()
                val mk = mObj.keys()
                while (mk.hasNext()) {
                    val path = mk.next()
                    map[path] = parseElementStyle(mObj.getJSONObject(path))
                }
                saveElementStyles(ctx, key, map)
            }
        }
    }

    private data class DraftState(
        val styles: String, val undo: List<String>, val redo: List<String>, val clipboard: ElementStyle?,
    )

    private fun beginDraft(ctx: Context) = StudioDraftCheckpoint(
        DraftState(captureState(ctx), undoStack.toList(), redoStack.toList(), styleClipboard?.copy())
    )

    private fun restoreDraft(ctx: Context, state: DraftState) {
        restoreState(ctx, state.styles)
        undoStack.clear(); undoStack.addAll(state.undo)
        redoStack.clear(); redoStack.addAll(state.redo)
        styleClipboard = state.clipboard?.copy()
    }

    private fun draftFooter(ui: Ui, cancel: () -> Unit, apply: () -> Unit): View =
        ui.hstack(8,
            ui.button("Cancel", Ui.Btn.SECONDARY, 44, cancel),
            ui.button("Apply", Ui.Btn.PRIMARY, 44, apply),
            weighted = true,
        ).apply {
            background = ui.rounded(Palette.SHEET, 0, Palette.BORDER)
            setPadding(ui.dp(12), ui.dp(5), ui.dp(12), ui.dp(8))
        }

    /** Shared non-modal Studio dock: continuously resize by dragging, tap to collapse/expand. */
    private fun bindDockResize(
        host: MainActivity, handle: View, title: TextView, chevron: TextView, scroll: View,
        label: String, initial: Int, onHeight: (Int) -> Unit,
    ) {
        val ui = host.ui
        val screen = host.window.decorView.height.takeIf { it > 0 } ?: host.resources.displayMetrics.heightPixels
        val max = (screen * .65f).toInt().coerceAtLeast(1)
        val min = ui.dp(112).coerceAtMost(max)
        val default = initial.coerceIn(min, max)
        var height = default
        var remembered = default
        var start = height
        var downY = 0f
        var moved = false
        fun resize(next: Int) {
            height = next.coerceIn(min, max)
            val collapsed = height <= min
            scroll.visibility = if (collapsed) View.GONE else View.VISIBLE
            title.text = label
            title.visibility = View.VISIBLE
            chevron.text = if (collapsed) "⌃" else "⌄"
            onHeight(height)
        }
        handle.contentDescription = "$label. Drag to resize; tap to collapse or expand"
        handle.isClickable = true
        handle.setOnClickListener {
            if (height <= min) resize(remembered.coerceAtLeast(default))
            else { remembered = height; resize(min) }
        }
        @Suppress("ClickableViewAccessibility")
        handle.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { start = height; downY = event.rawY; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(event.rawY - downY) > ui.dp(6)) moved = true
                    if (moved) resize(StudioDockGeometry.height(start, downY, event.rawY, min, max))
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        if (height > min) remembered = height
                    } else v.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> { resize(start); true }
                else -> true
            }
        }
        resize(default)
    }

    private fun studioDock(host: MainActivity, label: String, content: View, footer: View? = null): android.app.Dialog {
        val ui = host.ui
        val d = android.app.Dialog(host)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val scroll = ScrollView(host).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
        }
        val title = ui.text(label, 13f, Palette.TEXT_SOFT, Ui.Weight.BOLD)
        val chevron = ui.text("⌄", 16f, Palette.ACCENT_SOFT, Ui.Weight.BOLD)
        val handle = ui.vstack(3,
            View(host).apply { background = ui.rounded(Palette.BORDER, 3) },
            ui.hstack(8, title, ui.spring(), chevron),
        ).apply { setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(6)) }
        handle.getChildAt(0).layoutParams = LinearLayout.LayoutParams(ui.dp(40), ui.dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val shell = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = studioDockBackground(ui)
            content.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(16))
            addView(handle, LinearLayout.LayoutParams(-1, -2))
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(footer ?: ui.button("Close", Ui.Btn.SECONDARY, 44) { d.dismiss() },
                LinearLayout.LayoutParams(-1, -2))
        }
        d.setContentView(shell)
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setGravity(Gravity.BOTTOM)
        }
        d.show()
        bindDockResize(host, handle, title, chevron, scroll, label, ((host.window.decorView.height.takeIf { it > 0 } ?: host.resources.displayMetrics.heightPixels) * .46f).toInt()) {
            d.window?.setLayout(-1, it)
        }
        return d
    }

    private fun studioDockBackground(ui: Ui): Drawable = GradientDrawable().apply {
        setColor(Palette.SHEET)
        val r = ui.dp(22).toFloat()
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        setStroke(ui.dp(1), Palette.BORDER)
    }

    /** Records a snapshot before mutating any style (capped at 100 steps). */
    fun pushHistory(ctx: Context) {
        val snap = runCatching { captureState(ctx) }.getOrNull() ?: return
        if (undoStack.lastOrNull() == snap) return
        if (undoStack.size >= MAX_HISTORY) undoStack.removeFirst()
        undoStack.addLast(snap)
        redoStack.clear()
    }

    fun undo(host: MainActivity, rebuild: Boolean = true): Boolean {
        if (undoStack.isEmpty()) return false
        runCatching { redoStack.addLast(captureState(host)) }
        val prev = undoStack.removeLast()
        runCatching { restoreState(host, prev) }
        if (rebuild) {
            if (host.tabBarEditActive) host.refreshTabBarLive() else host.reapplyStudioUi()
        }
        return true
    }

    fun redo(host: MainActivity, rebuild: Boolean = true): Boolean {
        if (redoStack.isEmpty()) return false
        runCatching { undoStack.addLast(captureState(host)) }
        val next = redoStack.removeLast()
        runCatching { restoreState(host, next) }
        if (rebuild) {
            if (host.tabBarEditActive) host.refreshTabBarLive() else host.reapplyStudioUi()
        }
        return true
    }

    fun tokens(ctx: Context): Tokens {
        cached?.let { return it }
        val raw = sp(ctx).getString(K_TOKENS, null) ?: return Tokens().also { cached = it }
        val t = runCatching { parseTokens(JSONObject(raw)) }.getOrElse { Tokens() }
        cached = t
        return t
    }

    /** Imported slider values must stay within the editor's usable bounds. */
    internal fun sanitizedTokens(t: Tokens): Tokens = t.copy(
        btnRadius = t.btnRadius.coerceIn(0, 36), btnPadH = t.btnPadH.coerceIn(4, 32), btnPadV = t.btnPadV.coerceIn(0, 16),
        btnBorderW = t.btnBorderW.coerceIn(0, 5), btnShadowX = t.btnShadowX.coerceIn(-10, 10),
        btnShadowY = t.btnShadowY.coerceIn(-10, 12), btnShadowZ = t.btnShadowZ.coerceIn(0, 20),
        cardRadius = t.cardRadius.coerceIn(0, 36), cardPad = t.cardPad.coerceIn(4, 28), cardGap = t.cardGap.coerceIn(0, 24),
        cardBorderW = t.cardBorderW.coerceIn(0, 5), cardShadowX = t.cardShadowX.coerceIn(-10, 10),
        cardShadowY = t.cardShadowY.coerceIn(-10, 12), cardElevation = t.cardElevation.coerceIn(0, 20),
        textShadowX = t.textShadowX.coerceIn(-10, 10), textShadowY = t.textShadowY.coerceIn(-10, 12),
        textShadowR = t.textShadowR.coerceIn(0, 14), textLetterSpacing = if (t.textLetterSpacing.isFinite()) t.textLetterSpacing.coerceIn(-0.05f, 0.20f) else 0f,
        imgRadius = t.imgRadius.coerceIn(0, 36), imgBorderW = t.imgBorderW.coerceIn(0, 5), imgElevation = t.imgElevation.coerceIn(0, 20),
        homeHidden = StudioIdentity.safeHomeHidden(t.homeHidden),
        tabOrder = (t.tabOrder.filter { it in DEFAULT_TAB_ORDER } + DEFAULT_TAB_ORDER).distinct(),
        homeOrder = (t.homeOrder.filter { it in DEFAULT_HOME_ORDER } + DEFAULT_HOME_ORDER).distinct(),
        tabPadV = t.tabPadV.coerceIn(4, 16), tabIconSize = t.tabIconSize.coerceIn(16, 32),
        tabRadius = t.tabRadius.coerceIn(0, 40), tabBorderW = t.tabBorderW.coerceIn(0, 5),
        tabElevation = t.tabElevation.coerceIn(0, 16),
    )

    fun saveTokens(ctx: Context, t: Tokens, recordHistory: Boolean = true) {
        if (recordHistory) pushHistory(ctx)
        val safe = sanitizedTokens(t)
        cached = safe
        sp(ctx).edit().putString(K_TOKENS, encodeTokens(safe).toString()).apply()
    }

    fun resetTokens(ctx: Context) {
        saveTokens(ctx, Tokens())
    }

    /** Shows a confirmation dialog before resetting all visual/theme/layout customizations to factory defaults. */
    fun confirmAndFactoryReset(host: MainActivity) {
        android.app.AlertDialog.Builder(host)
            .setTitle("Reset to Factory Theme?")
            .setMessage(
                "This resets ALL theme changes to factory defaults:\n\n" +
                    "• Colors, gradients, theme & accent\n" +
                    "• Custom fonts, text styles & sizes\n" +
                    "• Element positions, sizes, borders, radii & shadows\n" +
                    "• Replaced images, textures & Free Icons\n" +
                    "• Locks, Layer Groups & hidden elements\n" +
                    "• Home order & Bottom Bar layout/icons\n\n" +
                    "AccessNav will save a private recovery snapshot (including artwork) before resetting. Recover it from Theme Profiles, or export a separate Style Pack for another device.\n\n" +
                    "Your trips, odometer, RoadSense logs, offline maps, and API keys will NOT be touched."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Reset Everything") { _, _ ->
                factoryResetAll(host)
            }
            .show()
    }

    /** Clears every visual, theme, icon, font, position, lock, group, and layout customization back to factory defaults. */
    fun factoryResetAll(host: MainActivity) {
        ThemeProfiles.resetWithRecovery(host) { factoryResetNow(host) }
    }

    private fun factoryResetNow(host: MainActivity) {
        flushActiveInspector()
        val studio = sp(host)
        val existingStudio = studio.all
        val p = host.prefs
        val existingVisual = p.studioVisualSettings()
        val resetVisual = existingVisual.copy(
            theme = Prefs.THEME_SYSTEM, visualTheme = 0, intensity = 1,
            decorations = true, accent = "aurora", themeImage = null,
            themeColors = null, lightText = true, background = 0,
            secondary = 0, highlight = 0, fontStyle = "system", fontPath = null,
            fontSize = 1f, fontOpacity = 1f, fontSpacing = 1f,
            fontLetterSpacing = 0f, appIconColor = "auto",
        )
        // Both preference stores must be durably saved before deleting any artwork.
        // SharedPreferences can return false after its in-memory map changed.
        val committed = runCatching {
            studio.edit().clear().commit() && p.applyStudioVisualSettings(resetVisual)
        }.getOrDefault(false)
        if (!committed) {
            val rollback = studio.edit().clear()
            for ((key, value) in existingStudio) when (value) {
                is String -> rollback.putString(key, value)
                is Int -> rollback.putInt(key, value)
                is Long -> rollback.putLong(key, value)
                is Float -> rollback.putFloat(key, value)
                is Boolean -> rollback.putBoolean(key, value)
                is Set<*> -> rollback.putStringSet(key, value.filterIsInstance<String>().toSet())
                else -> Unit
            }
            val studioRestored = runCatching { rollback.commit() }.getOrDefault(false)
            val visualRestored = runCatching { p.applyStudioVisualSettings(existingVisual) }.getOrDefault(false)
            cached = null
            host.toast(if (studioRestored && visualRestored) "Reset cancelled: could not save settings. Artwork kept."
                else "Reset interrupted: artwork kept. Check Theme Profiles & Recovery.")
            return
        }
        editMode = false
        styleClipboard = null
        undoStack.clear()
        redoStack.clear()
        liveViewsByTab.clear()
        cached = Tokens()
        if (host.tabBarEditActive) host.mountTabBarSheet(null, 0)

        // Only the live image cache is removed. Recovery snapshots and named
        // profiles contain independent copies outside this directory.
        runCatching {
            val dir = java.io.File(host.filesDir, "studio_textures")
            if (dir.exists()) dir.deleteRecursively()
        }
        host.toast("Reset all theme & layout changes to factory settings")
        host.recreate()
    }

    fun screenStyle(ctx: Context, key: String): ScreenStyle {
        val raw = sp(ctx).getString(K_SCREEN_PREFIX + key, null) ?: return ScreenStyle()
        return runCatching { parseScreenStyle(JSONObject(raw)) }.getOrElse { ScreenStyle() }
    }

    private fun parseScreenStyle(o: JSONObject) = ScreenStyle(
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

    private fun encodeScreenStyle(s: ScreenStyle) = JSONObject().apply {
        put("bg", s.bgColor); put("fg", s.textColor); put("ac", s.accentColor)
        put("ph", s.padH); put("pv", s.padV); put("gp", s.gap)
        put("ox", s.offsetX); put("oy", s.offsetY); put("zi", s.zIndex)
        put("te", s.textEffect); put("ea", s.enterAnim)
    }

    fun saveScreenStyle(ctx: Context, key: String, s: ScreenStyle, recordHistory: Boolean = true) {
        if (recordHistory) pushHistory(ctx)
        sp(ctx).edit().putString(K_SCREEN_PREFIX + key, encodeScreenStyle(s).toString()).apply()
    }

    fun clearScreenStyle(ctx: Context, key: String, recordHistory: Boolean = true) {
        if (recordHistory) pushHistory(ctx)
        sp(ctx).edit().remove(K_SCREEN_PREFIX + key).apply()
    }

    // ---- Per-element style storage -----------------------------------------

    fun elementStyles(ctx: Context, tabKey: String): MutableMap<String, ElementStyle> {
        val raw = sp(ctx).getString(K_ELEMENTS_PREFIX + tabKey, null) ?: return mutableMapOf()
        return runCatching {
            val o = JSONObject(raw)
            val map = mutableMapOf<String, ElementStyle>()
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                map[k] = parseElementStyle(o.getJSONObject(k))
            }
            map
        }.getOrElse { mutableMapOf() }
    }

    private fun saveElementStyles(ctx: Context, tabKey: String, map: Map<String, ElementStyle>) {
        val o = JSONObject()
        map.forEach { (k, s) -> o.put(k, encodeElementStyle(s)) }
        sp(ctx).edit().putString(K_ELEMENTS_PREFIX + tabKey, o.toString()).apply()
    }

    fun saveElementStyle(ctx: Context, tabKey: String, path: String, s: ElementStyle, recordHistory: Boolean = true) {
        if (recordHistory) pushHistory(ctx)
        val map = elementStyles(ctx, tabKey)
        map[path] = s
        saveElementStyles(ctx, tabKey, map)
    }

    fun clearElementStyle(ctx: Context, tabKey: String, path: String, recordHistory: Boolean = true) {
        if (recordHistory) pushHistory(ctx)
        val map = elementStyles(ctx, tabKey)
        map.remove(path)
        saveElementStyles(ctx, tabKey, map)
    }

    fun clearAllElementStyles(ctx: Context, tabKey: String) {
        sp(ctx).edit().remove(K_ELEMENTS_PREFIX + tabKey).apply()
    }

    private fun encodeElementStyle(s: ElementStyle) = JSONObject().apply {
        put("bg", s.bgColor); put("bgt", s.bgTransparent); put("bga", s.bgAlphaPct)
        put("bgi", s.bgImagePath); put("fg", s.textColor); put("ttp", s.textTexturePath)
        put("irp", s.imgReplacePath); put("bc", s.borderColor)
        put("bw", s.borderW); put("br", s.borderRadius); put("r", s.radius); put("ph", s.padH); put("pv", s.padV)
        put("wd", s.widthDp); put("hd", s.heightDp)
        put("ox", s.offsetX.toDouble()); put("oy", s.offsetY.toDouble())
        put("zi", s.zIndex); put("sc", s.scalePct); put("rot", s.rotation); put("al", s.alphaPct)
        put("sx", s.shadowX); put("sy", s.shadowY); put("sz", s.shadowZ)
        put("shs", s.shadowSpread); put("shc", s.shadowColor); put("gr", s.gradient)
        put("ts", s.textSizeSp); put("tb", s.textBold); put("tu", s.textUppercase)
        put("te", s.textEffect); put("h", s.hidden)
        put("lk", s.locked); put("gn", s.groupName)
    }

    private fun parseElementStyle(o: JSONObject) = ElementStyle(
        bgColor = o.optInt("bg", 0),
        bgTransparent = o.optBoolean("bgt", false),
        bgAlphaPct = o.optInt("bga", 100),
        bgImagePath = o.optString("bgi", ""),
        textColor = o.optInt("fg", 0),
        textTexturePath = o.optString("ttp", ""),
        imgReplacePath = o.optString("irp", ""),
        borderColor = o.optInt("bc", 0),
        borderW = o.optInt("bw", 0),
        borderRadius = o.optInt("br", -1),
        radius = o.optInt("r", -1),
        padH = o.optInt("ph", -1),
        padV = o.optInt("pv", -1),
        widthDp = o.optInt("wd", 0),
        heightDp = o.optInt("hd", 0),
        offsetX = o.optDouble("ox", 0.0).toFloat(),
        offsetY = o.optDouble("oy", 0.0).toFloat(),
        zIndex = o.optInt("zi", -1),
        scalePct = o.optInt("sc", 100),
        rotation = o.optInt("rot", 0),
        alphaPct = o.optInt("al", 100),
        shadowX = o.optInt("sx", 0),
        shadowY = o.optInt("sy", 0),
        shadowZ = o.optInt("sz", 0),
        shadowSpread = o.optInt("shs", 0),
        shadowColor = o.optInt("shc", 0),
        gradient = o.optBoolean("gr", false),
        textSizeSp = o.optInt("ts", 0),
        textBold = o.optBoolean("tb", false),
        textUppercase = o.optBoolean("tu", false),
        textEffect = o.optString("te", "none"),
        hidden = o.optBoolean("h", false),
        locked = o.optBoolean("lk", false),
        groupName = o.optString("gn", ""),
    )

    // ---- Tokens JSON serialization -----------------------------------------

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
            val kept = saved.filter { it in DEFAULT_TAB_ORDER }.distinct()
            kept + DEFAULT_TAB_ORDER.filter { it !in kept }
        }
        val homeO = listOf("hO", DEFAULT_HOME_ORDER).let { saved ->
            val kept = saved.filter { it in DEFAULT_HOME_ORDER }.distinct()
            kept + DEFAULT_HOME_ORDER.filter { it !in kept }
        }
        val hidden = StudioIdentity.safeHomeHidden(listOf("hH", emptyList()).toSet())
        return sanitizedTokens(Tokens(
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
            tabRadius = o.optInt("tabR", 20).coerceIn(0, 40),
            tabPadV = o.optInt("tabPV", 7).coerceIn(4, 16),
            tabBorderW = o.optInt("tabBW", 1).coerceIn(0, 5),
            tabElevation = o.optInt("tabEl", 6).coerceIn(0, 16),
            tabShowLabels = o.optBoolean("tabL", true),
            tabIconSize = o.optInt("tabIS", 21).coerceIn(16, 32),
            tabBg = o.optInt("tabBg", 0),
            tabActiveBg = o.optInt("tabABg", 0),
            tabActiveFg = o.optInt("tabAFg", 0),
            tabInactiveFg = o.optInt("tabIFg", 0),
            homeOrder = homeO,
            homeHidden = hidden,
        ))
    }

    // ---- Cloud (Google Drive) & Offline Theme Pack Export / Import ---------

    /** Snapshot on the UI thread, before the document picker or background encoding. */
    fun stylePackSnapshot(ctx: Context, prefs: Prefs): JSONObject {
        val g = prefs.studioVisualSettings()
        return JSONObject(captureState(ctx)).apply {
            put("exportedAt", System.currentTimeMillis())
            put("theme", g.theme); put("visualTheme", g.visualTheme); put("accent", g.accent)
            put("themeIntensity", g.intensity); put("themeDecorations", g.decorations)
            put("themeImage", g.themeImage.orEmpty()); put("themeColors", g.themeColors.orEmpty())
            put("themeLightText", g.lightText); put("themeBackground", g.background)
            put("themeSecondary", g.secondary); put("themeHighlight", g.highlight)
            put("fontStyle", g.fontStyle); put("fontFile", g.fontPath.orEmpty())
            put("fontSize", g.fontSize.toDouble()); put("fontOpacity", g.fontOpacity.toDouble())
            put("fontSpacing", g.fontSpacing.toDouble()); put("fontLetterSpacing", g.fontLetterSpacing.toDouble())
            put("appIconColor", g.appIconColor)
        }
    }

    private fun validatePackAsset(ctx: Context, kind: String, data: ByteArray) {
        if (kind == "image") {
            val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size, options)
            require(options.outWidth in 1..4096 && options.outHeight in 1..4096 &&
                options.outWidth.toLong() * options.outHeight <= 12_000_000) {
                "Use a valid image up to 4096 pixels per side and 12 megapixels"
            }
            val bitmap = android.graphics.BitmapFactory.decodeByteArray(
                data, 0, data.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 },
            ) ?: throw IllegalArgumentException("Invalid style image")
            bitmap.recycle()
        } else {
            val temp = java.io.File.createTempFile("studio-font-", ".font", ctx.cacheDir)
            try {
                temp.writeBytes(data)
                Typeface.createFromFile(temp)
            } finally { temp.delete() }
        }
    }

    private fun textureDirectory(ctx: Context) = java.io.File(ctx.filesDir, "studio_textures")

    fun exportBundleJson(ctx: Context, snapshot: JSONObject): String {
        require(snapshot.optString("fontStyle") != "custom" || snapshot.optString("fontFile").isNotBlank()) {
            "Custom font is unavailable. Select it again."
        }
        return StylePackCodec.export(JSONObject(snapshot.toString()), textureDirectory(ctx), { key, path ->
            if (key == "themeImage") {
                val uri = Uri.parse(path)
                if (uri.scheme == "file") {
                    val candidate = java.io.File(uri.path.orEmpty()).canonicalFile
                    val restoredMedia = java.io.File(ctx.filesDir, "restored_media").canonicalFile
                    val restoredWallpaper = candidate.takeIf {
                        it.isFile && it.parentFile == restoredMedia &&
                            it.name in listOf("launch_wallpaper.png", "launch_wallpaper.webp", "launch_wallpaper.gif", "launch_wallpaper.jpg")
                    }
                    val file = requireNotNull(StylePackCodec.ownedArtwork(uri.path.orEmpty(), textureDirectory(ctx)) ?: restoredWallpaper) {
                        "Custom wallpaper is not available. Select it again before exporting."
                    }
                    file.inputStream().use { StylePackCodec.readBounded(it, StylePackCodec.MAX_ASSET_BYTES) }
                } else {
                    require(uri.scheme == "content") { "Unsupported custom wallpaper source" }
                    val stream = requireNotNull(ctx.contentResolver.openInputStream(uri)) {
                        "Custom wallpaper is not available. Select it again before exporting."
                    }
                    stream.use { StylePackCodec.readBounded(it, StylePackCodec.MAX_ASSET_BYTES) }
                }
            } else {
                val file = java.io.File(path).canonicalFile
                val imported = StylePackCodec.ownedArtwork(path, textureDirectory(ctx))
                val oldFont = file.parentFile == ctx.filesDir.canonicalFile &&
                    file.name in listOf("rider-custom-font.ttf", "rider-custom-font.otf", "rider-custom-font.ttc")
                require(file.isFile && (imported != null || oldFont)) { "Custom font is unavailable. Select it again." }
                file.inputStream().use { StylePackCodec.readBounded(it, StylePackCodec.MAX_ASSET_BYTES) }
            }
        }, { kind, data -> validatePackAsset(ctx, kind, data) })
    }

    internal fun prepareStylePack(ctx: Context, raw: String): StylePackCodec.Prepared =
        StylePackCodec.prepare(raw, textureDirectory(ctx)) { kind, data -> validatePackAsset(ctx, kind, data) }

    /** Parse and validate every style first, then commit explicit style-only keys.
     * Keep both preference snapshots for rollback if a storage write fails. */
    internal fun applyPreparedStylePack(ctx: Context, prefs: Prefs, pack: StylePackCodec.Prepared): Int {
        val root = pack.root
        val isPortable = root.optInt("version", 1) == StylePackCodec.VERSION
        val old = prefs.studioVisualSettings()
        val studio = sp(ctx)
        val oldStudio = studio.all
        val oldTokens = cached
        var studioTouched = false
        var visualTouched = false
        try {
            fun optionalObject(key: String): JSONObject? =
                if (root.has(key)) root.getJSONObject(key) else null
            fun int(key: String, fallback: Int): Int {
                if (!root.has(key)) return fallback
                val n = root.get(key) as? Number ?: error("Invalid " + key)
                require(n.toDouble().isFinite() && n.toDouble() == n.toInt().toDouble()) { "Invalid " + key }
                return n.toInt()
            }
            fun str(key: String, fallback: String): String =
                if (!root.has(key)) fallback else (root.get(key) as? String ?: error("Invalid " + key))
            fun bool(key: String, fallback: Boolean): Boolean =
                if (!root.has(key)) fallback else (root.get(key) as? Boolean ?: error("Invalid " + key))
            fun float(key: String, fallback: Float): Float {
                if (!root.has(key)) return fallback
                val v = (root.get(key) as? Number ?: error("Invalid " + key)).toFloat()
                require(v.isFinite()) { "Invalid " + key }
                return v
            }
            val newVisual = old.copy(
                theme = int("theme", old.theme), visualTheme = int("visualTheme", old.visualTheme),
                accent = str("accent", old.accent), intensity = int("themeIntensity", old.intensity),
                decorations = bool("themeDecorations", old.decorations),
                themeImage = if (isPortable) str("themeImage", "").takeIf { it.isNotBlank() }?.let {
                    Uri.fromFile(java.io.File(it)).toString()
                } else old.themeImage,
                themeColors = if (isPortable) str("themeColors", "").takeIf { it.isNotBlank() } else old.themeColors,
                lightText = if (isPortable) bool("themeLightText", true) else old.lightText,
                background = if (isPortable) int("themeBackground", 0) else old.background,
                secondary = if (isPortable) int("themeSecondary", 0) else old.secondary,
                highlight = if (isPortable) int("themeHighlight", 0) else old.highlight,
                fontStyle = if (isPortable) str("fontStyle", "system") else old.fontStyle,
                fontPath = if (isPortable) str("fontFile", "").takeIf { it.isNotBlank() } else old.fontPath,
                fontSize = if (isPortable) float("fontSize", 1f) else old.fontSize,
                fontOpacity = if (isPortable) float("fontOpacity", 1f) else old.fontOpacity,
                fontSpacing = if (isPortable) float("fontSpacing", 1.15f) else old.fontSpacing,
                fontLetterSpacing = if (isPortable) float("fontLetterSpacing", 0f) else old.fontLetterSpacing,
                appIconColor = if (isPortable) str("appIconColor", "auto") else old.appIconColor,
            )
            require(!isPortable || newVisual.fontStyle != "custom" || newVisual.fontPath != null) {
                "Custom typeface is missing"
            }
            if (isPortable) require(listOf("tokens", "screens", "elements", "theme", "visualTheme", "accent",
                "themeIntensity", "themeDecorations", "themeImage", "themeColors", "themeLightText",
                "themeBackground", "themeSecondary", "themeHighlight", "fontStyle", "fontFile",
                "fontSize", "fontOpacity", "fontSpacing", "fontLetterSpacing", "appIconColor").all { root.has(it) }) {
                "Incomplete portable style pack"
            }
            val tokensObj = optionalObject("tokens")
            val newTokens = tokensObj?.let { validateStyleObject(it, encodeTokens(Tokens())); parseTokens(it) }
                ?: Tokens()
            newTokens.tabOrder = newTokens.tabOrder.distinct()
            newTokens.homeOrder = newTokens.homeOrder.distinct()
            val screensObj = optionalObject("screens")
            val elementsObj = optionalObject("elements")
            if (screensObj != null) require(screensObj.keys().asSequence().all { it in DEFAULT_TAB_ORDER }) {
                "Unknown screen in style pack"
            }
            if (elementsObj != null) require(elementsObj.keys().asSequence().all { it in ALL_ELEMENT_KEYS }) {
                "Unknown element screen in style pack"
            }
            val editor = studio.edit().clear().putString(K_TOKENS, encodeTokens(newTokens).toString())
            for (tab in DEFAULT_TAB_ORDER) if (screensObj?.has(tab) == true) {
                val obj = screensObj.getJSONObject(tab)
                validateStyleObject(obj, encodeScreenStyle(ScreenStyle()))
                editor.putString(K_SCREEN_PREFIX + tab, encodeScreenStyle(parseScreenStyle(obj)).toString())
            }
            for (tab in ALL_ELEMENT_KEYS) if (elementsObj?.has(tab) == true) {
                val source = elementsObj.getJSONObject(tab)
                require(source.length() <= 3000) { "Too many element overrides" }
                val entries = JSONObject()
                for (path in source.keys()) {
                    require(path.length in 1..256) { "Invalid element identifier" }
                    val obj = source.getJSONObject(path)
                    validateStyleObject(obj, encodeElementStyle(ElementStyle()))
                    entries.put(path, encodeElementStyle(parseElementStyle(obj)))
                }
                editor.putString(K_ELEMENTS_PREFIX + tab, entries.toString())
            }
            studioTouched = true
            check(editor.commit()) { "Could not save Studio settings" }
            visualTouched = true
            check(prefs.applyStudioVisualSettings(newVisual)) { "Could not save visual settings" }
            cached = newTokens
            undoStack.clear(); redoStack.clear()
            styleClipboard = null
            return pack.missing
        } catch (e: Exception) {
            if (visualTouched) prefs.applyStudioVisualSettings(old)
            if (studioTouched) {
                // Studio stores strings only. Do not clear the user's broader Prefs file.
                val rollback = studio.edit().clear()
                oldStudio.forEach { (key, value) -> if (value is String) rollback.putString(key, value) }
                rollback.commit()
            }
            cached = oldTokens
            pack.discard()
            throw e
        }
    }

    /** Reject malformed field types and oversized layout values before committing. */
    private fun validateStyleObject(obj: JSONObject, template: JSONObject) {
        val colorKeys = setOf("bg", "fg", "ac", "bc", "shc", "tabBg", "tabABg", "tabAFg", "tabIFg")
        for (key in obj.keys()) {
            if (!template.has(key)) continue // tolerate additive fields from older compatible packs
            val value = obj.get(key)
            val expected = template.get(key)
            when (expected) {
                is Boolean -> require(value is Boolean) { "Invalid style flag: " + key }
                is Number -> {
                    val n = (value as? Number)?.toDouble() ?: error("Invalid style number: " + key)
                    require(n.isFinite() && (if (key in colorKeys) n in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()
                        else n in -10000.0..10000.0)) { "Invalid style value: " + key }
                }
                is String -> require(value is String && value.length <= 4096) { "Invalid style text: " + key }
                is JSONArray -> {
                    require(value is JSONArray && value.length() <= 100) { "Invalid style list: " + key }
                    for (i in 0 until value.length()) require(value.get(i) is String) { "Invalid style list entry" }
                }
            }
        }
    }

    // ---- Native CRED-style drawable & motion builders ----------------------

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
        borderRadiusDp: Int = -1,
        shadowColor: Int = 0,
        shadowSpreadDp: Int = 0,
    ): Drawable {
        val r = radiusDp * density
        val effBorderR = (if (borderRadiusDp >= 0) borderRadiusDp else radiusDp) * density
        val strokePx = if (borderWdp > 0 && Color.alpha(borderColor) > 0) (borderWdp * density).toInt().coerceAtLeast(1) else 0
        val sameRadius = effBorderR == r

        val face = if (endColor != null && endColor != fill) {
            GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(fill, endColor))
        } else {
            GradientDrawable().apply { setColor(fill) }
        }
        face.cornerRadius = r
        if (strokePx > 0 && sameRadius) {
            face.setStroke(strokePx, borderColor)
        }

        val borderRim: Drawable? = if (strokePx > 0 && !sameRadius) {
            GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = effBorderR
                setStroke(strokePx, borderColor)
            }
        } else null

        val hasShadow = shadowZdp > 0 || shadowSpreadDp != 0 || shadowXdp != 0 || shadowYdp != 0
        if (!hasShadow) {
            return if (borderRim != null) LayerDrawable(arrayOf<Drawable>(face, borderRim)) else face
        }

        val baseCol = if (shadowColor != 0) (shadowColor and 0x00FFFFFF) else 0x000000
        val sx = (shadowXdp * density).toInt()
        val sy = (shadowYdp * density).toInt()
        val spreadPx = (shadowSpreadDp * density).toInt()
        val blurPx = (shadowZdp * density).toInt().coerceAtLeast(0)
        // Shadow starts right after the border stroke: expand shadow box outward by spread + stroke + blur
        val outerExpand = (spreadPx + strokePx + blurPx).coerceAtLeast(0)
        val faceL = (outerExpand - sx).coerceAtLeast(0)
        val faceT = (outerExpand - sy).coerceAtLeast(0)
        val faceR = (outerExpand + sx).coerceAtLeast(0)
        val faceB = (outerExpand + sy).coerceAtLeast(0)

        val layers = mutableListOf<Drawable>()
        val insets = mutableListOf<IntArray>()

        // Soft multi-layer outer blur halo (outermost -> innermost) starting after border
        val haloSteps = if (blurPx > 0) 3 else 1
        val shadowR = effBorderR
        for (step in haloSteps downTo 1) {
            val frac = step.toFloat() / haloSteps.toFloat()
            val alpha = if (shadowColor != 0) {
                (0x99 * (1.15f - frac * 0.72f)).toInt().coerceIn(22, 0xCC)
            } else {
                (0x66 * (1.1f - frac * 0.70f)).toInt().coerceIn(18, 0x88)
            }
            val expand = (spreadPx + strokePx + (blurPx * frac)).toInt()
            val shL = (faceL - expand + sx).coerceAtLeast(0)
            val shT = (faceT - expand + sy).coerceAtLeast(0)
            val shR = (faceR - expand - sx).coerceAtLeast(0)
            val shB = (faceB - expand - sy).coerceAtLeast(0)
            layers += GradientDrawable().apply {
                setColor((alpha shl 24) or baseCol)
                cornerRadius = (shadowR + (expand.coerceAtLeast(0) * 0.35f)).coerceAtLeast(0f)
            }
            insets += intArrayOf(shL, shT, shR, shB)
        }

        layers += face
        insets += intArrayOf(faceL, faceT, faceR, faceB)
        if (borderRim != null) {
            layers += borderRim
            insets += intArrayOf(faceL, faceT, faceR, faceB)
        }

        return LayerDrawable(layers.toTypedArray()).apply {
            for (i in insets.indices) {
                val ins = insets[i]
                setLayerInset(i, ins[0], ins[1], ins[2], ins[3])
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachPressAnim(view: View, kind: String) {
        if (kind == "none") {
            view.setOnTouchListener(null)
            return
        }
        view.setOnTouchListener { v, ev ->
            if (editMode) return@setOnTouchListener false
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

    fun applyScreenStyle(root: View, s: ScreenStyle, density: Float, tab: String = "") {
        // A screen-level transform or text override would also affect emergency/navigation controls.
        if (StudioIdentity.ridingSurface(tab)) return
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
                "bold" -> v.setTypeface(v.typeface, Typeface.BOLD)
                "uppercase" -> v.isAllCaps = true
            }
        } else if (v is ViewGroup) {
            for (i in 0 until v.childCount) applyTextEffectsRecursive(v.getChildAt(i), s, density)
        }
    }

    // ---- Live Div-Level Element Styling & Drag/Tap Inspector ---------------

    private fun detectCornerRadiusDp(v: View, density: Float): Int {
        fun fromDrawable(d: Drawable?): Float? {
            if (d == null) return null
            if (d is GradientDrawable) {
                if (android.os.Build.VERSION.SDK_INT >= 24) {
                    if (d.cornerRadius > 0f) return d.cornerRadius
                    val radii = runCatching { d.cornerRadii }.getOrNull()
                    val first = radii?.firstOrNull { it > 0f }
                    if (first != null && first > 0f) return first
                }
            }
            if (d is LayerDrawable) {
                for (i in 0 until d.numberOfLayers) {
                    fromDrawable(d.getDrawable(i))?.let { return it }
                }
            }
            if (android.os.Build.VERSION.SDK_INT >= 23 && d is android.graphics.drawable.DrawableWrapper) {
                fromDrawable(d.drawable)?.let { return it }
            }
            if (d is android.graphics.drawable.StateListDrawable && d.current != null && d.current !== d) {
                fromDrawable(d.current)?.let { return it }
            }
            return null
        }
        val fromBg = fromDrawable(v.background)
        if (fromBg != null && fromBg > 0f) return (fromBg / density).toInt().coerceIn(0, 40)
        if (android.os.Build.VERSION.SDK_INT >= 24 && v.width > 0 && v.height > 0) {
            val out = android.graphics.Outline()
            runCatching { v.outlineProvider?.getOutline(v, out) }
            if (out.radius > 0f) return (out.radius / density).toInt().coerceIn(0, 40)
        }
        return 0
    }

    private fun applyCornerRadiusToDrawable(d: Drawable?, radiusPx: Float): Boolean {
        if (d == null) return false
        var hit = false
        val m = d.mutate()
        if (m is GradientDrawable) {
            m.cornerRadius = radiusPx
            hit = true
        } else if (m is LayerDrawable) {
            for (i in 0 until m.numberOfLayers) {
                if (applyCornerRadiusToDrawable(m.getDrawable(i), radiusPx)) hit = true
            }
        } else if (android.os.Build.VERSION.SDK_INT >= 23 && m is android.graphics.drawable.DrawableWrapper) {
            if (applyCornerRadiusToDrawable(m.drawable, radiusPx)) hit = true
        } else if (m is android.graphics.drawable.StateListDrawable) {
            if (m.current != null && m.current !== m && applyCornerRadiusToDrawable(m.current, radiusPx)) hit = true
        }
        return hit
    }

    fun applySingleElementStyle(v: View, style: ElementStyle, density: Float) {
        val policy = StudioNodes.policy(v)
        if (policy == StudioIdentity.Policy.PROTECTED) return
        val full = policy == StudioIdentity.Policy.FULL
        // Appearance-only nodes keep native bounds, hit targets and visibility. Oversized
        // shadows/clipping can cover another control; text sizing is also layout-sensitive.
        val s = if (full) style else style.copy(
            hidden = false, alphaPct = 100, widthDp = 0, heightDp = 0, padH = -1, padV = -1,
            offsetX = 0f, offsetY = 0f, zIndex = -1, scalePct = 100, rotation = 0,
            shadowX = 0, shadowY = 0, shadowZ = 0, shadowSpread = 0, textSizeSp = 0,
        )
        if (full) {
            if (s.hidden && !editMode) {
                v.visibility = View.GONE
                return
            } else if (s.hidden && editMode) {
                v.visibility = View.VISIBLE
                v.alpha = 0.32f
            } else {
                v.alpha = (s.alphaPct.coerceIn(15, 100) / 100f)
            }
            v.translationX = s.offsetX * density
            v.translationY = s.offsetY * density
            v.scaleX = s.scalePct.coerceIn(50, 150) / 100f
            v.scaleY = s.scalePct.coerceIn(50, 150) / 100f
            v.rotation = s.rotation.toFloat()
            if (s.zIndex >= 0) v.elevation = s.zIndex * density
            if (s.widthDp > 0 || s.heightDp > 0) {
                v.layoutParams = v.layoutParams?.apply {
                    if (s.widthDp > 0) width = (s.widthDp * density).toInt()
                    if (s.heightDp > 0) height = (s.heightDp * density).toInt()
                }
            }
            if (s.padH >= 0 || s.padV >= 0) {
                val ph = if (s.padH >= 0) (s.padH * density).toInt() else v.paddingLeft
                val pv = if (s.padV >= 0) (s.padV * density).toInt() else v.paddingTop
                v.setPadding(ph, pv, ph, pv)
            }
        }
        val r = if (s.radius >= 0) s.radius else detectCornerRadiusDp(v, density)
        val effBorderR = if (s.borderRadius >= 0) s.borderRadius else r
        val bCol = if (s.borderColor != 0) s.borderColor else Palette.ACCENT
        val hasShadow = s.shadowZ > 0 || s.shadowSpread != 0 || s.shadowX != 0 || s.shadowY != 0
        when {
            s.bgTransparent -> {
                v.background = if (s.borderW > 0) {
                    GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        cornerRadius = effBorderR * density
                        setStroke((s.borderW * density).toInt().coerceAtLeast(1), bCol)
                    }
                } else null
            }
            s.bgImagePath.isNotBlank() -> {
                val bmp = runCatching { android.graphics.BitmapFactory.decodeFile(s.bgImagePath) }.getOrNull()
                if (bmp != null) {
                    val tex = android.graphics.drawable.ShapeDrawable(
                        android.graphics.drawable.shapes.RoundRectShape(FloatArray(8) { r * density }, null, null),
                    ).apply {
                        paint.shader = android.graphics.BitmapShader(bmp, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
                        paint.alpha = (s.bgAlphaPct.coerceIn(0, 100) * 255 / 100)
                    }
                    v.background = if (s.borderW > 0) {
                        val rim = GradientDrawable().apply {
                            setColor(Color.TRANSPARENT)
                            cornerRadius = effBorderR * density
                            setStroke((s.borderW * density).toInt().coerceAtLeast(1), bCol)
                        }
                        LayerDrawable(arrayOf<Drawable>(tex, rim))
                    } else tex
                }
            }
            s.bgColor != 0 || s.borderW > 0 || hasShadow -> {
                val alphaByte = (s.bgAlphaPct.coerceIn(0, 100) * 255 / 100)
                val fill = if (s.bgColor != 0) Accents.withAlpha(s.bgColor, alphaByte) else Color.TRANSPARENT
                val end = if (s.gradient && s.bgColor != 0) Accents.withAlpha(Accents.blend(s.bgColor, Palette.ACCENT, 0.35f), alphaByte) else null
                v.background = buildBoxDrawable(
                    density, fill, end, r, s.borderW, bCol,
                    s.shadowX, s.shadowY, s.shadowZ,
                    borderRadiusDp = s.borderRadius,
                    shadowColor = s.shadowColor,
                    shadowSpreadDp = s.shadowSpread,
                )
            }
            s.radius >= 0 -> {
                // Mutate existing drawable corner radius in place so the original surface/theme fill is preserved!
                applyCornerRadiusToDrawable(v.background, r * density)
                v.background?.invalidateSelf()
            }
        }
        if (hasShadow) {
            v.clipToOutline = false
            (v.parent as? ViewGroup)?.let { p ->
                p.clipChildren = false
                p.clipToPadding = false
            }
        } else if (full && s.radius >= 0) {
            // Override hardcoded ViewOutlineProvider clipping (e.g., YT Music card's fixed 20dp outline)
            val rPx = s.radius * density
            v.outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    if (rPx <= 0f) outline.setRect(0, 0, view.width, view.height)
                    else outline.setRoundRect(0, 0, view.width, view.height, rPx)
                }
            }
            v.clipToOutline = true
            v.invalidateOutline()
        }
        if (v is ImageView && s.imgReplacePath.isNotBlank()) {
            val bmp = runCatching { android.graphics.BitmapFactory.decodeFile(s.imgReplacePath) }.getOrNull()
            if (bmp != null) {
                // A replacement bottom-navigation icon must still reflect the selected tab tint.
                val navTint = if (StudioNodes.key(v)?.startsWith("stable:bottom-nav:") == true) v.imageTintList else null
                v.setImageBitmap(bmp)
                v.imageTintList = navTint
                v.scaleType = ImageView.ScaleType.FIT_CENTER
            }
        }
        if (v is TextView) {
            if (s.textTexturePath.isNotBlank()) {
                val bmp = runCatching { android.graphics.BitmapFactory.decodeFile(s.textTexturePath) }.getOrNull()
                if (bmp != null) {
                    v.paint.shader = android.graphics.BitmapShader(bmp, android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
                    v.invalidate()
                }
            } else {
                v.paint.shader = null
            }
            if (s.textColor != 0) v.setTextColor(s.textColor)
            if (s.textSizeSp > 0) v.textSize = s.textSizeSp.toFloat()
            v.setTypeface(Typeface.create(v.typeface, if (s.textBold) Typeface.BOLD else Typeface.NORMAL))
            v.isAllCaps = s.textUppercase
            when (s.textEffect) {
                "shadow" -> v.setShadowLayer(4f * density, 2f * density, 2f * density, 0xBB000000.toInt())
                "glow" -> v.setShadowLayer(10f * density, 0f, 0f, if (s.textColor != 0) s.textColor else Palette.ACCENT)
                else -> v.setShadowLayer(0f, 0f, 0f, 0)
            }
        }
    }

    /**
     * Re-applies all saved per-element styles on [root] and, when [editMode] is ON,
     * makes every wrapper div, inner box, button, text, and icon tappable to open
     * the Element Inspector and draggable to move live!
     */
    fun attachElementInspector(host: MainActivity, root: View, tabKey: String, scope: String = tabKey) {
        val density = host.resources.displayMetrics.density
        val savedMap = elementStyles(host, tabKey)
        val slop = ViewConfiguration.get(host).scaledTouchSlop.toFloat()
        liveViewsByTab[tabKey] = mutableMapOf()
        val startNode = if (root is ScrollView && root.childCount > 0) root.getChildAt(0) else root
        StudioNodes.bind(startNode, tabKey, scope)
        if (savedMap.keys.any(StudioNodes::isArchivedKey) && warnedLegacyTabs.add(tabKey)) {
            host.toast("Older positional or build-scoped styles are retained. Open Layers to review and copy them safely.")
        }
        walkAndBind(host, startNode, tabKey, savedMap, density, slop, depth = 0)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun walkAndBind(
        host: MainActivity,
        v: View,
        tabKey: String,
        savedMap: Map<String, ElementStyle>,
        density: Float,
        slop: Float,
        depth: Int,
    ) {
        val path = StudioNodes.key(v) ?: return
        val policy = StudioNodes.policy(v)
        liveViewsByTab.getOrPut(tabKey) { mutableMapOf() }[path] = java.lang.ref.WeakReference(v)
        savedMap[path]?.let { applySingleElementStyle(v, it, density) }

        if (editMode && depth >= 1 && policy != StudioIdentity.Policy.PROTECTED) {
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            var downRawX = 0f
            var downRawY = 0f
            var startTx = 0f
            var startTy = 0f
            var pickedUp = false
            var movedBeforePickup = false
            var lastSwapY = 0f
            var origElevation = v.elevation
            var origForeground: Drawable? = v.foreground
            var groupPeers: List<Triple<String, View, Pair<Float, Float>>> = emptyList()

            // Draw a subtle dashed/outlined selection guide in Edit Mode so divs are obvious
            if (v is ViewGroup && v.background == null && depth <= 2) {
                v.background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    setStroke((1 * density).toInt().coerceAtLeast(1), 0x4438E8FF, 6 * density, 4 * density)
                }
            }

            val pickupRunnable = Runnable {
                if (policy != StudioIdentity.Policy.FULL || !canEditNow()) return@Runnable
                val curStyle = elementStyles(host, tabKey)[path]
                if (curStyle?.locked == true) {
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.REJECT)
                    host.toast("🔒 Locked — tap to unlock")
                    return@Runnable
                }
                pickedUp = true
                val gName = curStyle?.groupName.orEmpty()
                if (gName.isNotBlank()) {
                    val allStyles = elementStyles(host, tabKey)
                    val viewReg = liveViewsByTab[tabKey].orEmpty()
                    groupPeers = allStyles.entries.mapNotNull { (p, st) ->
                        if (p == path || st.groupName != gName || st.locked) return@mapNotNull null
                        val pv = viewReg[p]?.get() ?: return@mapNotNull null
                        if (StudioNodes.policy(pv) != StudioIdentity.Policy.FULL) return@mapNotNull null
                        Triple(p, pv, pv.translationX to pv.translationY)
                    }
                } else {
                    groupPeers = emptyList()
                }
                origElevation = v.elevation
                origForeground = v.foreground
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                v.parent?.requestDisallowInterceptTouchEvent(true)
                v.foreground = GradientDrawable().apply {
                    setColor(0x1838E8FF)
                    cornerRadius = 14f * density
                    setStroke((2.5f * density).toInt().coerceAtLeast(2), Palette.ACCENT)
                }
                v.animate()
                    .scaleX(1.045f)
                    .scaleY(1.045f)
                    .alpha(0.94f)
                    .setDuration(140)
                    .setInterpolator(OvershootInterpolator(2.0f))
                    .start()
                v.elevation = 16f * density
                lastSwapY = downRawY
            }

            v.setOnTouchListener { view, ev ->
                if (!editMode || !canEditNow()) {
                    handler.removeCallbacks(pickupRunnable)
                    return@setOnTouchListener false
                }
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = ev.rawX
                        downRawY = ev.rawY
                        startTx = view.translationX
                        startTy = view.translationY
                        pickedUp = false
                        movedBeforePickup = false
                        handler.removeCallbacks(pickupRunnable)
                        if (policy == StudioIdentity.Policy.FULL) handler.postDelayed(pickupRunnable, 260L)
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - downRawX
                        val dy = ev.rawY - downRawY
                        if (!pickedUp) {
                            if (hypot(dx, dy) > slop) {
                                movedBeforePickup = true
                                handler.removeCallbacks(pickupRunnable)
                                return@setOnTouchListener false // let ScrollView scroll smoothly
                            }
                            return@setOnTouchListener true
                        }
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        val parentLL = view.parent as? LinearLayout
                        val isHomeSection = (view.tag as? String)?.startsWith("home:") == true
                        if (parentLL != null && parentLL.orientation == LinearLayout.VERTICAL && (depth == 1 || isHomeSection)) {
                            // Smooth vertical sibling swap drag!
                            view.translationY = startTy + (ev.rawY - lastSwapY)
                            val idx = parentLL.indexOfChild(view)
                            val loc = IntArray(2)
                            view.getLocationOnScreen(loc)
                            val myCenterY = loc[1] + view.height / 2f
                            if (idx > 0) {
                                val prev = parentLL.getChildAt(idx - 1)
                                val prevLoc = IntArray(2)
                                prev.getLocationOnScreen(prevLoc)
                                val prevTag = prev.tag as? String
                                val canSwapHeader = idx > 1 || prevTag != null
                                if (canSwapHeader && prev.visibility == View.VISIBLE && myCenterY < prevLoc[1] + prev.height / 2f) {
                                    android.transition.TransitionManager.beginDelayedTransition(
                                        parentLL,
                                        android.transition.ChangeBounds().setDuration(170L),
                                    )
                                    parentLL.removeViewAt(idx)
                                    parentLL.addView(view, idx - 1)
                                    lastSwapY = ev.rawY
                                    view.translationY = 0f
                                    view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                }
                            }
                            if (idx < parentLL.childCount - 1) {
                                val next = parentLL.getChildAt(idx + 1)
                                val nextLoc = IntArray(2)
                                next.getLocationOnScreen(nextLoc)
                                if (next.visibility == View.VISIBLE && myCenterY > nextLoc[1] + next.height / 2f) {
                                    android.transition.TransitionManager.beginDelayedTransition(
                                        parentLL,
                                        android.transition.ChangeBounds().setDuration(170L),
                                    )
                                    parentLL.removeViewAt(idx)
                                    parentLL.addView(view, idx + 1)
                                    lastSwapY = ev.rawY
                                    view.translationY = 0f
                                    view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                }
                            }
                        } else {
                            // Free-position drag for inner elements (moves unlocked group peers together!)
                            view.translationX = startTx + dx
                            view.translationY = startTy + dy
                            for ((_, pv, orig) in groupPeers) {
                                pv.translationX = orig.first + dx
                                pv.translationY = orig.second + dy
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        handler.removeCallbacks(pickupRunnable)
                        if (pickedUp) {
                            pickedUp = false
                            view.foreground = origForeground
                            val parentLL = view.parent as? LinearLayout
                            val isHomeSection = (view.tag as? String)?.startsWith("home:") == true
                            if (parentLL != null && parentLL.orientation == LinearLayout.VERTICAL && (depth == 1 || isHomeSection)) {
                                view.animate()
                                    .scaleX(1f).scaleY(1f)
                                    .translationY(0f)
                                    .alpha(1f)
                                    .setDuration(180)
                                    .setInterpolator(OvershootInterpolator(1.2f))
                                    .start()
                                view.elevation = origElevation
                                if (isHomeSection) {
                                    val newOrder = mutableListOf<String>()
                                    for (i in 0 until parentLL.childCount) {
                                        val tg = parentLL.getChildAt(i).tag as? String
                                        if (tg != null && tg.startsWith("home:")) newOrder += tg.removePrefix("home:")
                                    }
                                    if (newOrder.isNotEmpty()) {
                                        val dt = tokens(host).copy()
                                        dt.homeOrder = newOrder + DEFAULT_HOME_ORDER.filter { it !in newOrder }
                                        saveTokens(host, dt)
                                        host.toast("Layout order saved")
                                    }
                                }
                            } else {
                                view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(160).start()
                                view.elevation = origElevation
                                pushHistory(host)
                                val st = elementStyles(host, tabKey)[path]?.copy() ?: ElementStyle()
                                st.offsetX = view.translationX / density
                                st.offsetY = view.translationY / density
                                saveElementStyle(host, tabKey, path, st, recordHistory = false)
                                for ((p, pv, _) in groupPeers) {
                                    val pst = elementStyles(host, tabKey)[p]?.copy() ?: ElementStyle()
                                    pst.offsetX = pv.translationX / density
                                    pst.offsetY = pv.translationY / density
                                    saveElementStyle(host, tabKey, p, pst, recordHistory = false)
                                }
                                val msg = if (groupPeers.isNotEmpty()) {
                                    "Moved group ${st.groupName} (${groupPeers.size + 1} items)"
                                } else {
                                    "Moved ${viewLabel(view)} (${st.offsetX.toInt()}, ${st.offsetY.toInt()} dp)"
                                }
                                host.toast(msg)
                            }
                            groupPeers = emptyList()
                            return@setOnTouchListener true
                        }
                        if (!movedBeforePickup && ev.actionMasked == MotionEvent.ACTION_UP) {
                            showElementInspectorSheet(host, tabKey, path, view)
                        }
                        true
                    }
                    else -> false
                }
            }
        }

        if (v is ViewGroup && depth < 6) {
            for (i in 0 until v.childCount) {
                walkAndBind(host, v.getChildAt(i), tabKey, savedMap, density, slop, depth + 1)
            }
        }
    }

    private fun viewLabel(v: View): String = when (v) {
        is Button -> "Button \"${v.text.take(18)}\""
        is TextView -> "Text \"${v.text.take(18)}\""
        is ImageView -> "Image / Icon"
        is LinearLayout -> if (v.orientation == LinearLayout.HORIZONTAL) "Row Div" else "Column Div"
        is ViewGroup -> "Wrapper Div"
        else -> v.javaClass.simpleName
    }

    private fun findScrollParent(v: View): ScrollView? {
        var p = v.parent
        while (p != null) {
            if (p is ScrollView) return p
            p = p.parent
        }
        return null
    }

    /** Half-screen live Element Inspector that keeps the selected element visible in the upper half. */
    fun showElementInspectorSheet(host: MainActivity, tabKey: String, path: String, target: View) {
        if (host.tabBarEditActive && tabKey != "_TABBAR_") { host.toast("Apply or cancel Bottom Bar Studio first"); return }
        if (!canEditNow()) { host.toast("Park before editing the design"); return }
        val policy = StudioNodes.policy(target)
        if (StudioNodes.key(target) != path || policy == StudioIdentity.Policy.PROTECTED) {
            host.toast("Protected control or unverified element identity"); return
        }
        val full = policy == StudioIdentity.Policy.FULL
        val ui = host.ui
        val density = host.resources.displayMetrics.density
        val screenH = host.resources.displayMetrics.heightPixels
        val sheetH = (screenH * 0.46f).toInt()
        var s = elementStyles(host, tabKey)[path]?.copy() ?: ElementStyle()
        val checkpoint = beginDraft(host)
        var dialog: android.app.Dialog? = null
        var previewChanged = false
        var resetPending = false
        var pendingNavigation: (() -> Unit)? = null

        // Highlight target element clearly while inspecting
        val origFg = target.foreground
        target.foreground = GradientDrawable().apply {
            setColor(0x1438E8FF)
            cornerRadius = 10f * density
            setStroke((2f * density).toInt().coerceAtLeast(2), Palette.ACCENT)
        }

        // Move only the Activity's outer preview container, never the selected element's persisted
        // translation. Scroll children first, then frame the target above this non-dimming dock.
        val previewRoot = host.findViewById<View>(android.R.id.content)
        val originalPreviewY = previewRoot?.translationY ?: 0f
        val scroller = findScrollParent(target)
        val scrollChild = scroller?.getChildAt(0)
        val origPadBottom = scrollChild?.paddingBottom ?: 0
        val origScrollY = scroller?.scrollY ?: 0
        var editorHeight = sheetH
        var previewShift = 0f
        val frame = android.graphics.Rect()
        fun revealSelection() {
            if (!checkpoint.isOpen || !target.isAttachedToWindow) return
            host.window.decorView.getWindowVisibleDisplayFrame(frame)
            val top = frame.top + ui.dp(8)
            val bottom = frame.bottom - editorHeight - ui.dp(8)
            if (bottom <= top) return
            if (scrollChild != null && scroller != null) {
                val pad = origPadBottom + editorHeight
                if (scrollChild.paddingBottom != pad) scrollChild.setPadding(scrollChild.paddingLeft, scrollChild.paddingTop, scrollChild.paddingRight, pad)
                val rect = android.graphics.Rect()
                target.getDrawingRect(rect)
                runCatching {
                    (scrollChild as? ViewGroup)?.offsetDescendantRectToMyCoords(target, rect)
                    val location = IntArray(2)
                    target.getLocationOnScreen(location)
                    val nativeTop = location[1] - previewShift.toInt()
                    if (nativeTop < top || nativeTop + target.height > bottom) {
                        scroller.scrollTo(scroller.scrollX, (rect.top - ui.dp(32)).coerceAtLeast(0))
                    }
                }
            }
            val loc = IntArray(2)
            target.getLocationOnScreen(loc)
            val nativeTop = loc[1] - previewShift.toInt()
            val previewHeight = (target.height * kotlin.math.abs(target.scaleY)).toInt().coerceAtLeast(1)
            val next = StudioDockGeometry.revealShift(nativeTop, previewHeight, top, bottom).toFloat()
            previewShift = next
            previewRoot?.translationY = originalPreviewY + next
        }
        val revealListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> target.post { revealSelection() } }
        target.addOnLayoutChangeListener(revealListener)

        var pushedThisSession = false
        var dirty = false
        var statusLine: TextView? = null
        fun updateUndoStatus() {
            val lk = if (s.locked) " · 🔒" else ""
            val gp = if (s.groupName.isNotBlank()) " · Group ${s.groupName}" else ""
            statusLine?.text = "Node: $tabKey · $path$lk$gp  (Undo: $undoCount · Redo: $redoCount)"
        }
        fun liveApply() {
            if (!checkpoint.isOpen) return
            if (!canEditNow()) { host.toast("Park before editing the design"); return }
            if (!pushedThisSession) {
                pushHistory(host)
                pushedThisSession = true
            }
            dirty = true
            previewChanged = true
            resetPending = false
            pendingNavigation = null
            saveElementStyle(host, tabKey, path, s, recordHistory = false)
            updateUndoStatus()
            applySingleElementStyle(target, s, density)
            target.post { revealSelection() }
            // Keep highlight outline visible during live edits
            target.foreground = GradientDrawable().apply {
                setColor(0x1438E8FF)
                val hlR = when {
                    s.borderRadius >= 0 -> s.borderRadius
                    s.radius >= 0 -> s.radius
                    else -> detectCornerRadiusDp(target, density)
                }
                cornerRadius = hlR * density
                setStroke((2f * density).toInt().coerceAtLeast(2), if (s.locked) 0xFFF5C451.toInt() else Palette.ACCENT)
            }
        }

        fun closeEditor(apply: Boolean, rebuild: Boolean = true) {
            if (!checkpoint.isOpen) return
            if (apply) checkpoint.apply() else checkpoint.cancel { restoreDraft(host, it) }
            activeInspectorFlush = null
            target.foreground = origFg
            target.removeOnLayoutChangeListener(revealListener)
            previewRoot?.translationY = originalPreviewY
            scroller?.scrollTo(scroller.scrollX, origScrollY)
            if (scrollChild != null) {
                scrollChild.setPadding(scrollChild.paddingLeft, scrollChild.paddingTop, scrollChild.paddingRight, origPadBottom)
            }
            dialog?.dismiss()
            if (rebuild && previewChanged && !host.isFinishing && !host.isDestroyed) {
                if (host.tabBarEditActive && tabKey == "_TABBAR_") host.refreshTabBarLive()
                else host.reapplyStudioUi()
            }
            if (rebuild && previewChanged) host.toast(if (apply) "Changes applied" else "Changes cancelled")
        }

        fun switchEditor(action: () -> Unit) {
            if (resetPending) { host.toast("Apply or Cancel the staged reset first"); return }
            if (previewChanged) {
                // Keep the preview visible rather than opening a blocking confirmation dialog.
                pendingNavigation = action
                statusLine?.text = "Apply to open the next editor, or Cancel to discard."
                host.toast("Apply opens the next editor; Cancel discards changes")
            } else { closeEditor(true, rebuild = false); action() }
        }

        val parentView = target.parent as? View
        val parentPath = parentView?.let { StudioNodes.key(it) }.orEmpty()

        val navRow = LinearLayout(ui.ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (parentPath.isNotEmpty() && parentView != null && StudioNodes.policy(parentView) != StudioIdentity.Policy.PROTECTED) {
            navRow.addView(ui.button("↑ Parent", Ui.Btn.SECONDARY, 32) {
                switchEditor { showElementInspectorSheet(host, tabKey, parentPath, parentView) }
            }.apply { setPadding(ui.dp(10), 0, ui.dp(10), 0) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(32)).apply { marginEnd = ui.dp(6) })
        }
        if (target is ViewGroup && target.childCount > 0) {
            val childScroll = HorizontalScrollView(ui.ctx).apply { isHorizontalScrollBarEnabled = false }
            val childRow = LinearLayout(ui.ctx).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until target.childCount.coerceAtMost(8)) {
                val child = target.getChildAt(i)
                val childKey = StudioNodes.key(child) ?: continue
                if (StudioNodes.policy(child) == StudioIdentity.Policy.PROTECTED) continue
                childRow.addView(ui.button("Child $i", Ui.Btn.SECONDARY, 30) {
                    switchEditor { showElementInspectorSheet(host, tabKey, childKey, child) }
                }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(30)).apply { marginEnd = ui.dp(4) })
            }
            childScroll.addView(childRow)
            navRow.addView(childScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        val styleActionRow = ui.hstack(5,
            ui.button("Match Parent", Ui.Btn.SECONDARY, 32) {
                val pView = parentView
                if (pView == null) {
                    host.toast("No parent container")
                    return@button
                }
                val pStyle = elementStyles(host, tabKey)[parentPath]
                if (pStyle != null) {
                    s.borderColor = pStyle.borderColor
                    s.borderW = pStyle.borderW
                    s.borderRadius = pStyle.borderRadius
                    s.radius = if (pStyle.radius >= 0) pStyle.radius else detectCornerRadiusDp(pView, density)
                    s.bgColor = pStyle.bgColor
                    s.bgTransparent = pStyle.bgTransparent
                    s.bgAlphaPct = pStyle.bgAlphaPct
                    s.shadowColor = pStyle.shadowColor
                    s.shadowSpread = pStyle.shadowSpread
                    s.shadowX = pStyle.shadowX
                    s.shadowY = pStyle.shadowY
                    s.shadowZ = pStyle.shadowZ
                    s.gradient = pStyle.gradient
                } else {
                    val pr = detectCornerRadiusDp(pView, density)
                    s.radius = pr
                    s.borderRadius = pr
                }
                liveApply()
                host.toast("Matched parent border & style")
            },
            ui.button("Copy", Ui.Btn.SECONDARY, 32) {
                styleClipboard = s.copy()
                host.toast("Style copied")
            },
            ui.button("Paste", Ui.Btn.SECONDARY, 32) {
                val cp = styleClipboard ?: run {
                    host.toast("Copy a style first")
                    return@button
                }
                s.borderColor = cp.borderColor
                s.borderW = cp.borderW
                s.borderRadius = cp.borderRadius
                s.radius = cp.radius
                s.bgColor = cp.bgColor
                s.bgTransparent = cp.bgTransparent
                s.bgAlphaPct = cp.bgAlphaPct
                // Copy only appearance to the explicitly selected replacement, never old layout or hide flags.
                s.bgImagePath = cp.bgImagePath
                if (target is ImageView) s.imgReplacePath = cp.imgReplacePath
                if (target is TextView) {
                    s.textColor = cp.textColor; s.textTexturePath = cp.textTexturePath
                }
                s.shadowColor = cp.shadowColor
                s.shadowSpread = cp.shadowSpread
                s.shadowX = cp.shadowX
                s.shadowY = cp.shadowY
                s.shadowZ = cp.shadowZ
                s.gradient = cp.gradient
                liveApply()
                host.toast("Style pasted")
            },
            ui.button("Layers", Ui.Btn.SECONDARY, 32) {
                switchEditor { showLayersSheet(host, tabKey) }
            },
            weighted = true,
        )

        fun alignInParent(ax: Float, ay: Float) {
            val p = target.parent as? View ?: return
            if (p.width <= 0 || p.height <= 0) return
            val availW = (p.width - p.paddingLeft - p.paddingRight - target.width).coerceAtLeast(0)
            val availH = (p.height - p.paddingTop - p.paddingBottom - target.height).coerceAtLeast(0)
            val targetX = p.paddingLeft + availW * ax
            val targetY = p.paddingTop + availH * ay
            s.offsetX = (targetX - target.left) / density
            s.offsetY = (targetY - target.top) / density
            liveApply()
        }

        val alignGrid = ui.vstack(4,
            ui.hstack(4,
                ui.button("↖ TL", Ui.Btn.SECONDARY, 32) { alignInParent(0f, 0f) },
                ui.button("↑ TC", Ui.Btn.SECONDARY, 32) { alignInParent(0.5f, 0f) },
                ui.button("↗ TR", Ui.Btn.SECONDARY, 32) { alignInParent(1f, 0f) },
                weighted = true,
            ),
            ui.hstack(4,
                ui.button("← ML", Ui.Btn.SECONDARY, 32) { alignInParent(0f, 0.5f) },
                ui.button("• C", Ui.Btn.SECONDARY, 32) { alignInParent(0.5f, 0.5f) },
                ui.button("→ MR", Ui.Btn.SECONDARY, 32) { alignInParent(1f, 0.5f) },
                weighted = true,
            ),
            ui.hstack(4,
                ui.button("↙ BL", Ui.Btn.SECONDARY, 32) { alignInParent(0f, 1f) },
                ui.button("↓ BC", Ui.Btn.SECONDARY, 32) { alignInParent(0.5f, 1f) },
                ui.button("↘ BR", Ui.Btn.SECONDARY, 32) { alignInParent(1f, 1f) },
                weighted = true,
            ),
        )

        statusLine = ui.text("Node: $tabKey · $path  (Undo: $undoCount · Redo: $redoCount)", 10.5f, Palette.MUTED)
        updateUndoStatus()
        val items = mutableListOf<View>(
            ui.hstack(6,
                ui.title((if (s.locked) "🔒 " else "") + viewLabel(target), 15.5f),
                ui.spring(),
                ui.button("↶", Ui.Btn.SECONDARY, 32) {
                    if (!undo(host, rebuild = false)) {
                        host.toast("Nothing to undo")
                        return@button
                    }
                    val restored = elementStyles(host, tabKey)[path] ?: ElementStyle()
                    s.bgColor = restored.bgColor; s.bgTransparent = restored.bgTransparent; s.bgAlphaPct = restored.bgAlphaPct
                    s.bgImagePath = restored.bgImagePath; s.textColor = restored.textColor; s.textTexturePath = restored.textTexturePath
                    s.imgReplacePath = restored.imgReplacePath; s.borderColor = restored.borderColor; s.borderW = restored.borderW
                    s.borderRadius = restored.borderRadius; s.radius = restored.radius; s.padH = restored.padH; s.padV = restored.padV
                    s.widthDp = restored.widthDp; s.heightDp = restored.heightDp; s.offsetX = restored.offsetX; s.offsetY = restored.offsetY
                    s.zIndex = restored.zIndex; s.scalePct = restored.scalePct; s.rotation = restored.rotation; s.alphaPct = restored.alphaPct
                    s.shadowX = restored.shadowX; s.shadowY = restored.shadowY; s.shadowZ = restored.shadowZ
                    s.shadowSpread = restored.shadowSpread; s.shadowColor = restored.shadowColor; s.gradient = restored.gradient
                    s.textSizeSp = restored.textSizeSp; s.textBold = restored.textBold; s.textUppercase = restored.textUppercase
                    s.textEffect = restored.textEffect; s.hidden = restored.hidden; s.locked = restored.locked; s.groupName = restored.groupName
                    previewChanged = true
                    resetPending = false
                    dirty = false; pushedThisSession = false
                    applySingleElementStyle(target, s, density)
                    target.post { revealSelection() }
                    if (tabKey == "_TABBAR_") host.refreshTabBarLive()
                    updateUndoStatus()
                    host.toast("Undid")
                }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
                ui.button("↷", Ui.Btn.SECONDARY, 32) {
                    if (!redo(host, rebuild = false)) {
                        host.toast("Nothing to redo")
                        return@button
                    }
                    val restored = elementStyles(host, tabKey)[path] ?: ElementStyle()
                    s.bgColor = restored.bgColor; s.bgTransparent = restored.bgTransparent; s.bgAlphaPct = restored.bgAlphaPct
                    s.bgImagePath = restored.bgImagePath; s.textColor = restored.textColor; s.textTexturePath = restored.textTexturePath
                    s.imgReplacePath = restored.imgReplacePath; s.borderColor = restored.borderColor; s.borderW = restored.borderW
                    s.borderRadius = restored.borderRadius; s.radius = restored.radius; s.padH = restored.padH; s.padV = restored.padV
                    s.widthDp = restored.widthDp; s.heightDp = restored.heightDp; s.offsetX = restored.offsetX; s.offsetY = restored.offsetY
                    s.zIndex = restored.zIndex; s.scalePct = restored.scalePct; s.rotation = restored.rotation; s.alphaPct = restored.alphaPct
                    s.shadowX = restored.shadowX; s.shadowY = restored.shadowY; s.shadowZ = restored.shadowZ
                    s.shadowSpread = restored.shadowSpread; s.shadowColor = restored.shadowColor; s.gradient = restored.gradient
                    s.textSizeSp = restored.textSizeSp; s.textBold = restored.textBold; s.textUppercase = restored.textUppercase
                    s.textEffect = restored.textEffect; s.hidden = restored.hidden; s.locked = restored.locked; s.groupName = restored.groupName
                    previewChanged = true
                    resetPending = false
                    dirty = false; pushedThisSession = false
                    applySingleElementStyle(target, s, density)
                    target.post { revealSelection() }
                    if (tabKey == "_TABBAR_") host.refreshTabBarLive()
                    updateUndoStatus()
                    host.toast("Redid")
                }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
                ui.button("Reset", Ui.Btn.SECONDARY, 32) {
                    clearElementStyle(host, tabKey, path)
                    previewChanged = true
                    resetPending = true
                    s = ElementStyle()
                    dirty = false
                    host.toast("Reset staged. Apply to refresh or Cancel to restore.")
                }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
            ),
            statusLine,
        )
        if (!full) items += ui.text("Appearance only: layout, visibility and hit targets stay protected.", 12f, Palette.WARN)
        if (navRow.childCount > 0) items += navRow
        items += styleActionRow
        if (full) {
        items += ui.switchRow("Lock Element", "Prevents accidental dragging in Edit Mode", s.locked) {
            s.locked = it
            liveApply()
        }
        items += ui.text("Layer Group (drag any member to move all)", 12f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM)
        items += ui.hstack(4,
            ui.button("A", Ui.Btn.SECONDARY, 30) { s.groupName = "A"; liveApply(); host.toast("Added to Group A") },
            ui.button("B", Ui.Btn.SECONDARY, 30) { s.groupName = "B"; liveApply(); host.toast("Added to Group B") },
            ui.button("C", Ui.Btn.SECONDARY, 30) { s.groupName = "C"; liveApply(); host.toast("Added to Group C") },
            ui.button("Ungroup", Ui.Btn.SECONDARY, 30) { s.groupName = ""; liveApply(); host.toast("Removed from group") },
            weighted = true,
        )

        }
        // Image / Free Icon picker pinned right at the TOP for ImageViews!
        if (target is ImageView) {
            items += ui.hstack(6,
                ui.button("Replace Image", Ui.Btn.SECONDARY, 38) {
                    host.pickStudioImage { imgPath ->
                        if (imgPath != null) {
                            s.imgReplacePath = imgPath
                            liveApply()
                        }
                    }
                },
                ui.button("Free Icon (Search)", Ui.Btn.PRIMARY, 38) {
                    host.openIconPicker { iconPath ->
                        if (iconPath != null) {
                            s.imgReplacePath = iconPath
                            liveApply()
                        }
                    }
                },
                weighted = true,
            )
            if (s.imgReplacePath.isNotBlank()) {
                items += ui.button("Restore Original Image", Ui.Btn.SECONDARY, 34) {
                    s.imgReplacePath = ""
                    liveApply()
                    resetPending = true
                    host.toast("Original image staged. Apply to refresh or Cancel to restore.")
                }
            }
        }

        if (full) {
            items += ui.text("Align Inside Parent Div", 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM)
            items += alignGrid
        }

        fun findSwitchIn(v: View): android.widget.Switch? {
            if (v is android.widget.Switch) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    findSwitchIn(v.getChildAt(i))?.let { return it }
                }
            }
            return null
        }

        val transparentRow = ui.switchRow("Transparent Background", "Clears fill completely", s.bgTransparent) {
            s.bgTransparent = it
            if (it) s.bgImagePath = ""
            liveApply()
        }
        val transparentSwitch = findSwitchIn(transparentRow)

        items += colorRow(ui, "Background Color", s.bgColor) {
            s.bgColor = it
            s.bgTransparent = false
            s.bgImagePath = ""
            transparentSwitch?.isChecked = false
            liveApply()
        }
        items += transparentRow
        items += sliderRow(ui, "Background Opacity", 0, 100, s.bgAlphaPct, "%") { s.bgAlphaPct = it; liveApply() }
        items += ui.hstack(6,
            ui.button("Bg Texture Image", Ui.Btn.SECONDARY, 36) {
                host.pickStudioImage { imgPath ->
                    if (imgPath != null) {
                        s.bgTransparent = false
                        transparentSwitch?.isChecked = false
                        s.bgImagePath = imgPath
                        liveApply()
                    }
                }
            },
            ui.button("Clear Bg Img", Ui.Btn.SECONDARY, 36) { s.bgImagePath = ""; liveApply() },
            weighted = true,
        )
        items += colorRow(ui, "Border Color", s.borderColor) { s.borderColor = it; liveApply() }
        val realRadius = if (s.radius >= 0) s.radius else detectCornerRadiusDp(target, density)
        val radiusValTv = ui.text("${realRadius}dp", 12f, Palette.ACCENT_SOFT, Ui.Weight.BOLD)
        val radiusSeek = SeekBar(ui.ctx).apply {
            ui.styleSlider(this)
            max = 40
            progress = realRadius.coerceIn(0, 40)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    radiusValTv.text = "${p}dp"
                    if (fromUser) { s.radius = p; liveApply() }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        items += ui.vstack(4,
            ui.hstack(8, ui.text("Corner Radius", 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM), ui.spring(), radiusValTv),
            radiusSeek,
            ui.hstack(4,
                ui.button("Square (0)", Ui.Btn.SECONDARY, 30) { s.radius = 0; radiusSeek.progress = 0; liveApply() },
                ui.button("Soft (12)", Ui.Btn.SECONDARY, 30) { s.radius = 12; radiusSeek.progress = 12; liveApply() },
                ui.button("Round (20)", Ui.Btn.SECONDARY, 30) { s.radius = 20; radiusSeek.progress = 20; liveApply() },
                ui.button("Pill (40)", Ui.Btn.SECONDARY, 30) { s.radius = 40; radiusSeek.progress = 40; liveApply() },
                weighted = true,
            ),
        )
        items += sliderRow(ui, "Border Width", 0, 6, s.borderW) { s.borderW = it; liveApply() }
        val initBorderR = if (s.borderRadius >= 0) s.borderRadius else realRadius
        val borderRValTv = ui.text(if (s.borderRadius >= 0) "${s.borderRadius}dp" else "Auto (${realRadius}dp)", 12f, Palette.ACCENT_SOFT, Ui.Weight.BOLD)
        val borderRSeek = SeekBar(ui.ctx).apply {
            ui.styleSlider(this)
            max = 40
            progress = initBorderR.coerceIn(0, 40)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        s.borderRadius = p
                        borderRValTv.text = "${p}dp"
                        liveApply()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        items += ui.vstack(4,
            ui.hstack(8, ui.text("Border Radius", 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM), ui.spring(), borderRValTv),
            borderRSeek,
            ui.hstack(4,
                ui.button("Match Corner", Ui.Btn.SECONDARY, 30) {
                    s.borderRadius = -1
                    val follow = if (s.radius >= 0) s.radius else realRadius
                    borderRSeek.progress = follow.coerceIn(0, 40)
                    borderRValTv.text = "Auto (${follow}dp)"
                    liveApply()
                },
                ui.button("Square (0)", Ui.Btn.SECONDARY, 30) {
                    s.borderRadius = 0
                    borderRSeek.progress = 0
                    borderRValTv.text = "0dp"
                    liveApply()
                },
                ui.button("Round (20)", Ui.Btn.SECONDARY, 30) {
                    s.borderRadius = 20
                    borderRSeek.progress = 20
                    borderRValTv.text = "20dp"
                    liveApply()
                },
                weighted = true,
            ),
        )
        if (full) {
        items += sliderRow(ui, "Width (0 = auto)", 0, 380, s.widthDp) { s.widthDp = it; liveApply() }
        items += sliderRow(ui, "Height (0 = auto)", 0, 380, s.heightDp) { s.heightDp = it; liveApply() }
        items += sliderRow(ui, "Padding H", 0, 36, s.padH.coerceAtLeast(0)) { s.padH = it; liveApply() }
        items += sliderRow(ui, "Padding V", 0, 36, s.padV.coerceAtLeast(0)) { s.padV = it; liveApply() }
        items += sliderRow(ui, "Position X", -160, 160, s.offsetX.toInt()) { s.offsetX = it.toFloat(); liveApply() }
        items += sliderRow(ui, "Position Y", -160, 160, s.offsetY.toInt()) { s.offsetY = it.toFloat(); liveApply() }
        items += sliderRow(ui, "Z-Index / Elevation", 0, 24, s.zIndex.coerceAtLeast(0)) { s.zIndex = it; liveApply() }
        items += sliderRow(ui, "Scale", 50, 150, s.scalePct, "%") { s.scalePct = it; liveApply() }
        items += sliderRow(ui, "Rotation", -30, 30, s.rotation, "°") { s.rotation = it; liveApply() }
        items += sliderRow(ui, "Opacity", 15, 100, s.alphaPct, "%") { s.alphaPct = it; liveApply() }
        items += colorRow(ui, "Shadow Color", s.shadowColor) { s.shadowColor = it; liveApply() }
        items += sliderRow(ui, "Shadow Spread (Shrink / Grow)", -12, 24, s.shadowSpread) { s.shadowSpread = it; liveApply() }
        items += sliderRow(ui, "Shadow X (Move)", -16, 16, s.shadowX) { s.shadowX = it; liveApply() }
        items += sliderRow(ui, "Shadow Y (Move)", -16, 16, s.shadowY) { s.shadowY = it; liveApply() }
        items += sliderRow(ui, "Shadow Blur / Depth (Z)", 0, 24, s.shadowZ) { s.shadowZ = it; liveApply() }
        }
        items += ui.switchRow("Gradient Fill", "Blend background with accent color", s.gradient) { s.gradient = it; liveApply() }

        if (target is TextView) {
            val effects = listOf("none", "shadow", "glow")
            items += colorRow(ui, "Text Color", s.textColor) { s.textColor = it; liveApply() }
            items += ui.hstack(6,
                ui.button("Font Texture Image", Ui.Btn.SECONDARY, 36) {
                    host.pickStudioImage { imgPath ->
                        if (imgPath != null) {
                            s.textTexturePath = imgPath
                            liveApply()
                        }
                    }
                },
                ui.button("Clear Font Tex", Ui.Btn.SECONDARY, 36) { s.textTexturePath = ""; liveApply() },
                weighted = true,
            )
            if (full) items += sliderRow(ui, "Text Size", 10, 42, if (s.textSizeSp > 0) s.textSizeSp else 15, "sp") { s.textSizeSp = it; liveApply() }
            items += ui.switchRow("Bold Text", null, s.textBold) { s.textBold = it; liveApply() }
            items += ui.switchRow("Uppercase Text", null, s.textUppercase) { s.textUppercase = it; liveApply() }
            items += ui.text("Text Effect", 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM)
            items += ui.segmented(effects, effects.indexOf(s.textEffect).coerceAtLeast(0), padDp = 6, fill = true) { s.textEffect = effects[it]; liveApply() }
        }

        if (full) items += ui.switchRow("Hide Element", "Hides when Edit Mode is turned off", s.hidden) { s.hidden = it; liveApply() }

        // Build YT-Music-style collapsible HALF-SCREEN sheet (tap or slide handle bar down to minimize!)
        val d = android.app.Dialog(host)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val body = ui.vstack(9, *items.toTypedArray()).apply {
            setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(18))
        }
        val contentScroll = ScrollView(host).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        }
        val handleChevron = ui.text("⌄", 16f, Palette.MUTED, Ui.Weight.BOLD)
        val handleTitle = ui.text(viewLabel(target), 12f, Palette.TEXT_SOFT, Ui.Weight.BOLD).apply { visibility = View.GONE }
        val handleBar = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(ui.dp(14), ui.dp(6), ui.dp(14), ui.dp(4))
            addView(
                View(host).apply { background = ui.rounded(Palette.BORDER, 3) },
                LinearLayout.LayoutParams(ui.dp(40), ui.dp(4)).apply { bottomMargin = ui.dp(3) },
            )
            addView(
                LinearLayout(host).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(handleTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(handleChevron)
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        val sheetRoot = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Palette.SHEET)
                val r = ui.dp(22).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(ui.dp(1), Palette.BORDER)
            }
            addView(handleBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(contentScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(draftFooter(ui, { closeEditor(false) }, {
                val next = pendingNavigation
                if (next != null) { closeEditor(true, rebuild = false); next() }
                else closeEditor(true)
            }))
        }
        d.setContentView(sheetRoot)
        d.setOnDismissListener { closeEditor(false) }
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, sheetH)
        }
        activeInspectorFlush = { closeEditor(false) }
        d.show()
        dialog = d
        bindDockResize(host, handleBar, handleTitle, handleChevron, contentScroll, "Editing ${viewLabel(target)}", sheetH) { h ->
            editorHeight = h
            d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, h)
            target.post { revealSelection() }
        }
    }

    /** Layers & Groups manager: select any element, lock/unlock or hide/show individuals or whole groups. */
    fun showLayersSheet(host: MainActivity, tabKey: String) {
        if (!canEditNow()) { host.toast("Park before editing the design"); return }
        val ui = host.ui
        var dialog: android.app.Dialog? = null
        val listHost = ui.vstack(6)
        fun render() {
            listHost.removeAllViews()
            val map = elementStyles(host, tabKey)
            val reg = liveViewsByTab[tabKey].orEmpty()
            if (map.isEmpty()) {
                listHost.addView(ui.text("No styled/grouped layers yet. Tap any element in Edit Mode to customize, lock, or add it to a group.", 12.5f, Palette.MUTED))
                return
            }
            val groups = map.entries.groupBy { it.value.groupName.ifBlank { "Ungrouped" } }
                .entries.sortedBy { if (it.key == "Ungrouped") "zzz" else it.key }
            for ((gName, entries) in groups) {
                val allLocked = entries.all { it.value.locked }
                val allHidden = entries.all { it.value.hidden }
                listHost.addView(ui.hstack(6,
                    ui.text(if (gName == "Ungrouped") "Ungrouped Layers" else "Group $gName (${entries.size})", 13f, Palette.ACCENT_SOFT, Ui.Weight.BOLD),
                    ui.spring(),
                    if (gName != "Ungrouped" && entries.all { reg[it.key]?.get()?.let { v -> StudioNodes.policy(v) } == StudioIdentity.Policy.FULL }) ui.button(if (allLocked) "Unlock All" else "Lock All", Ui.Btn.SECONDARY, 28) {
                        pushHistory(host)
                        entries.forEach { (p, st) -> saveElementStyle(host, tabKey, p, st.copy(locked = !allLocked), recordHistory = false) }
                        render()
                    }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) } else View(host),
                    if (gName != "Ungrouped" && entries.all { reg[it.key]?.get()?.let { v -> StudioNodes.policy(v) } == StudioIdentity.Policy.FULL }) ui.button(if (allHidden) "Show All" else "Hide All", Ui.Btn.SECONDARY, 28) {
                        pushHistory(host)
                        entries.forEach { (p, st) -> saveElementStyle(host, tabKey, p, st.copy(hidden = !allHidden), recordHistory = false) }
                        host.reapplyStudioUi()
                        render()
                    }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) } else View(host),
                ))
                for ((p, st) in entries) {
                    val liveV = reg[p]?.get()
                    val policy = liveV?.let { StudioNodes.policy(it) } ?: StudioIdentity.Policy.PROTECTED
                    val name = liveV?.let { viewLabel(it) } ?: if (StudioIdentity.legacyPositional(p)) "Archived positional style $p" else if (StudioNodes.isArchivedKey(p)) "Archived older-build style ${p.takeLast(8)}" else "Unmatched style ${p.takeLast(8)}"
                    listHost.addView(LinearLayout(ui.ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = ui.rounded(Palette.INSET, 12, if (st.locked) 0xFFF5C451.toInt() else Palette.BORDER)
                        setPadding(ui.dp(10), ui.dp(6), ui.dp(6), ui.dp(6))
                        addView(ui.text((if (st.locked) "🔒 " else "") + name, 12f, if (st.hidden) Palette.MUTED else Palette.TEXT, Ui.Weight.MEDIUM),
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        if (liveV != null && policy != StudioIdentity.Policy.PROTECTED) {
                            addView(ui.button("Edit", Ui.Btn.PRIMARY, 28) {
                                dialog?.dismiss()
                                showElementInspectorSheet(host, tabKey, p, liveV)
                            }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
                                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(28)).apply { marginEnd = ui.dp(4) })
                        }
                        if (liveV == null) {
                            addView(ui.button("Copy", Ui.Btn.SECONDARY, 28) {
                                styleClipboard = st.copy()
                                host.toast("Style copied. Select the matching element and Paste.")
                            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(28)))
                        }
                        if (policy == StudioIdentity.Policy.FULL) {
                        addView(ui.button(if (st.locked) "Unlock" else "Lock", Ui.Btn.SECONDARY, 28) {
                            saveElementStyle(host, tabKey, p, st.copy(locked = !st.locked))
                            render()
                        }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
                            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(28)).apply { marginEnd = ui.dp(4) })
                        addView(ui.button(if (st.hidden) "Show" else "Hide", Ui.Btn.SECONDARY, 28) {
                            saveElementStyle(host, tabKey, p, st.copy(hidden = !st.hidden))
                            host.reapplyStudioUi()
                            render()
                        }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
                            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(28)))
                        }
                    })
                }
            }
        }
        render()
        dialog = studioDock(host, "Layers", ui.vstack(10,
            ui.title("Layers · $tabKey", 19f),
            ui.text("Archived/unmatched styles are kept in export but never attached by guessing. Copy an old style, then select the intended element and Paste to reapply appearance. Protected controls cannot be hidden or moved.", 12f, Palette.MUTED),
            listHost,
        ))
    }

    // ---- Studio Sheets -----------------------------------------------------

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

    private fun shapeSlider(ui: Ui, label: String, value: Int, onChange: (Int) -> Unit): View {
        val readout = ui.text("${value}dp", 12f, Palette.ACCENT_SOFT, Ui.Weight.BOLD)
        val slider = SeekBar(ui.ctx).apply {
            ui.styleSlider(this)
            max = 36
            progress = value.coerceIn(0, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    readout.text = "${p}dp"
                    if (fromUser) onChange(p)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        return ui.vstack(4, ui.hstack(8, ui.text(label, 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM), ui.spring(), readout),
            slider, ui.hstack(4, *listOf("Square" to 0, "Soft" to 12, "Round" to 20, "Pill" to 36).map { (name, radius) ->
                ui.button(name, Ui.Btn.SECONDARY, 32) { slider.progress = radius; onChange(radius) }
            }.toTypedArray(), weighted = true))
    }

    private fun colorRow(ui: Ui, label: String, current: Int, onPick: (Int) -> Unit): View {
        var selected = current
        val value = ui.text(if (selected == 0) "Default" else String.format("#%08X", selected), 11f, Palette.ACCENT_SOFT, Ui.Weight.BOLD)
        val row = LinearLayout(ui.ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val chips = mutableListOf<Pair<View, Int>>()
        val custom = ui.vstack(5).apply { visibility = View.GONE }
        fun update(color: Int) {
            selected = color
            value.text = if (color == 0) "Default" else String.format("#%08X", color)
            chips.forEach { (chip, col) ->
                val bg = if (col == 0) Palette.INSET else col
                chip.background = ui.rounded(bg, 14, if (col == selected) Palette.ACCENT else Palette.BORDER)
                chip.isSelected = col == selected
            }
            onPick(color)
        }
        fun showChannels() {
            custom.removeAllViews()
            var rgba = if (selected == 0) Palette.ACCENT else selected
            val channels = listOf("Red" to 16, "Green" to 8, "Blue" to 0, "Color Alpha" to 24)
            for ((name, shift) in channels) {
                custom.addView(sliderRow(ui, name, 0, 255, (rgba ushr shift) and 255, "") { component ->
                    rgba = (rgba and (255 shl shift).inv()) or (component shl shift)
                    update(rgba)
                })
            }
        }
        COLOR_SWATCHES.forEach { (name, col) ->
            val chip = View(ui.ctx).apply {
                val bg = if (col == 0) Palette.INSET else col
                background = ui.rounded(bg, 14, if (col == current) Palette.ACCENT else Palette.BORDER)
                contentDescription = name
                isClickable = true
                isSelected = col == selected
                setOnClickListener { update(col); if (custom.visibility == View.VISIBLE) showChannels() }
            }
            chips += chip to col
            row.addView(chip, LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)).apply { marginEnd = ui.dp(6) })
        }
        val scroll = HorizontalScrollView(ui.ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        return ui.vstack(5, ui.hstack(8, ui.text(label, 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM), ui.spring(), value),
            scroll, ui.button("Custom color sliders", Ui.Btn.SECONDARY, 36) {
                if (custom.visibility == View.VISIBLE) custom.visibility = View.GONE else {
                    showChannels(); custom.visibility = View.VISIBLE
                }
            }, custom)
    }

    /** Per-activity customizer sheet opened by the non-overlapping top Studio Bar `⋮`. */
    fun showScreenSheet(host: MainActivity, tab: MainActivity.Tab) = showScreenSheet(host, tab, null)

    fun showScreenSheet(host: MainActivity, tab: MainActivity.Tab, searchAnchor: String?) {
        if (host.tabBarEditActive) { host.toast("Apply or cancel Bottom Bar Studio first"); return }
        if (!canEditNow()) { host.toast("Park before editing the design"); return }
        val ui = host.ui
        val s = screenStyle(host, tab.name)
        var dialog: android.app.Dialog? = null
        val anims = listOf("none", "fade", "slide_up", "scale_pop", "spring")
        val effects = listOf("none", "shadow", "glow", "bold", "uppercase")
        val appearanceControls: List<View> = if (StudioIdentity.ridingSurface(tab.name)) {
            listOf(ui.text("Ride and Maps protect their navigation and emergency controls from screen-wide overrides. Edit available decorative panels or use the global theme.", 12.5f, Palette.WARN))
        } else listOf(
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
            ui.button("Reset Screen", Ui.Btn.SECONDARY, 44) {
                clearScreenStyle(host, tab.name)
                clearAllElementStyles(host, tab.name)
                dialog?.dismiss()
                host.reapplyStudioUi()
            },
        )
        val content = ui.vstack(
            11,
            ui.title("Customize ${tab.label}", 20f),
            ui.button(if (editMode) "✓ Exit Edit Mode (Drag / Tap Divs)" else "✎ Turn On Edit Mode (Tap & Drag Any Item)", Ui.Btn.PRIMARY, 46) {
                if (!editMode && !canEditNow()) { host.toast("Park before editing the design"); return@button }
                editMode = !editMode
                dialog?.dismiss()
                host.reapplyStudioUi()
            },
            *appearanceControls.toTypedArray(),
            ui.text("Global Studio & Backup", 13f, Palette.MUTED, Ui.Weight.BOLD),
            ui.hstack(6,
                ui.button("Tokens", Ui.Btn.SECONDARY, 40) { dialog?.dismiss(); showGlobalTokensSheet(host) },
                ui.button("Home Order", Ui.Btn.SECONDARY, 40) { dialog?.dismiss(); showHomeReorderSheet(host) },
                ui.button("Tab Bar", Ui.Btn.SECONDARY, 40) { dialog?.dismiss(); showTabBarStudioSheet(host) },
                weighted = true,
            ),
            ui.hstack(6,
                ui.button("Export / Drive", Ui.Btn.SECONDARY, 42) { dialog?.dismiss(); host.exportStylePack() },
                ui.button("Import Pack", Ui.Btn.SECONDARY, 42) { dialog?.dismiss(); host.importStylePack() },
                weighted = true,
            ),
            ui.button("Theme Profiles & Recovery", Ui.Btn.SECONDARY, 44) { dialog?.dismiss(); ThemeProfiles.show(host) },
            ui.button("Reset All Theme & Layout to Factory", Ui.Btn.DANGER, 44) {
                dialog?.dismiss()
                confirmAndFactoryReset(host)
            },
        )
        val footer = if (StudioIdentity.ridingSurface(tab.name)) null else draftFooter(ui, { dialog?.dismiss() }, {
            saveScreenStyle(host, tab.name, s); dialog?.dismiss(); host.reapplyStudioUi()
        })
        dialog = studioDock(host, "Screen Design", content, footer)
        SettingsSearchFocus.reveal(dialog?.window?.decorView, searchAnchor)
    }

    fun showGlobalTokensSheet(host: MainActivity) = showGlobalTokensSheet(host, null)

    fun showGlobalTokensSheet(host: MainActivity, searchAnchor: String?) {
        val ui = host.ui
        val t = tokens(host).copy()
        var dialog: android.app.Dialog? = null
        val anims = listOf("none", "scale", "bounce", "lift", "glow")
        val content = ui.vstack(
            11,
            ui.title("Design Tokens Studio", 20f),
            ui.text("Tune buttons, cards, texts, images, borders, X/Y/Z drop shadows, gradients & press physics natively.", 12f, Palette.MUTED),
            ui.switchRow("Custom Button Style", "Apply radius, border, shadow & gradient to buttons", t.btnEnabled) { t.btnEnabled = it },
            shapeSlider(ui, "Button Corner Radius", t.btnRadius) { t.btnRadius = it },
            sliderRow(ui, "Button Padding H", 4, 32, t.btnPadH) { t.btnPadH = it },
            sliderRow(ui, "Button Border Width", 0, 5, t.btnBorderW) { t.btnBorderW = it },
            sliderRow(ui, "Button Shadow X", -10, 10, t.btnShadowX) { t.btnShadowX = it },
            sliderRow(ui, "Button Shadow Y", -10, 12, t.btnShadowY) { t.btnShadowY = it },
            sliderRow(ui, "Button Shadow Depth (Z)", 0, 20, t.btnShadowZ) { t.btnShadowZ = it },
            ui.switchRow("Button Gradient", "Two-tone glossy gradient fill", t.btnGradient) { t.btnGradient = it },
            ui.text("Button Press Animation", 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM),
            ui.segmented(anims, anims.indexOf(t.btnAnim).coerceAtLeast(0), padDp = 6, fill = true) { t.btnAnim = anims[it] },
            ui.switchRow("Custom Card Style", "Apply radius, padding, border & shadow to cards", t.cardEnabled) { t.cardEnabled = it },
            shapeSlider(ui, "Card Corner Radius", t.cardRadius) { t.cardRadius = it },
            sliderRow(ui, "Card Padding", 4, 28, t.cardPad) { t.cardPad = it },
            sliderRow(ui, "Card Spacing", 0, 24, t.cardGap) { t.cardGap = it },
            sliderRow(ui, "Card Border Width", 0, 5, t.cardBorderW) { t.cardBorderW = it },
            sliderRow(ui, "Card Shadow X", -10, 10, t.cardShadowX) { t.cardShadowX = it },
            sliderRow(ui, "Card Shadow Y", -10, 12, t.cardShadowY) { t.cardShadowY = it },
            sliderRow(ui, "Card Elevation (Z)", 0, 20, t.cardElevation) { t.cardElevation = it },
            ui.switchRow("Card Gradient", "Subtle diagonal bevel sheen on cards", t.cardGradient) { t.cardGradient = it },
            ui.switchRow("Uppercase All Labels", "Editorial / brutalist all-caps typography", t.textUppercase) { t.textUppercase = it },
            sliderRow(ui, "Text Shadow Blur", 0, 14, t.textShadowR) { t.textShadowR = it },
            shapeSlider(ui, "Image / Icon Tile Radius", t.imgRadius) { t.imgRadius = it },
            ui.button("Reset Tokens", Ui.Btn.SECONDARY, 46) {
                resetTokens(host); dialog?.dismiss(); host.reapplyStudioUi()
            },
            ui.hstack(6,
                ui.button("Export / Save to Drive", Ui.Btn.SECONDARY, 42) { dialog?.dismiss(); host.exportStylePack() },
                ui.button("Import Pack", Ui.Btn.SECONDARY, 42) { dialog?.dismiss(); host.importStylePack() },
                weighted = true,
            ),
            ui.button("Theme Profiles & Recovery", Ui.Btn.SECONDARY, 44) { dialog?.dismiss(); ThemeProfiles.show(host) },
            ui.button("Factory Reset All Theme Changes", Ui.Btn.DANGER, 44) {
                dialog?.dismiss()
                confirmAndFactoryReset(host)
            },
        )
        dialog = studioDock(host, "Design Tokens", content, draftFooter(ui, { dialog?.dismiss() }, {
            saveTokens(host, t); dialog?.dismiss(); host.reapplyStudioUi()
        }))
        SettingsSearchFocus.reveal(dialog?.window?.decorView, searchAnchor)
    }

    fun showHomeReorderSheet(host: MainActivity) = showHomeReorderSheet(host, null)

    fun showHomeReorderSheet(host: MainActivity, searchAnchor: String?) {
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
                    if (key in StudioIdentity.essentialHomeSections) {
                        addView(ui.text("Protected", 11f, Palette.MUTED), LinearLayout.LayoutParams(ui.dp(64), ui.dp(32)))
                    } else addView(ui.button(if (isHidden) "Show" else "Hide", Ui.Btn.SECONDARY, 32) {
                        if (isHidden) hidden.remove(key) else hidden.add(key)
                        renderList()
                    }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(32)).apply { marginEnd = ui.dp(4) })
                    addView(ui.button("↑", Ui.Btn.SECONDARY, 32) {
                        if (idx > 0) { val tmp = order[idx - 1]; order[idx - 1] = order[idx]; order[idx] = tmp; renderList() }
                    }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
                        LinearLayout.LayoutParams(ui.dp(36), ui.dp(32)).apply { marginEnd = ui.dp(4) })
                    addView(ui.button("↓", Ui.Btn.SECONDARY, 32) {
                        if (idx < order.lastIndex) { val tmp = order[idx + 1]; order[idx + 1] = order[idx]; order[idx] = tmp; renderList() }
                    }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
                        LinearLayout.LayoutParams(ui.dp(36), ui.dp(32)))
                }
                listHost.addView(row)
            }
        }
        renderList()
        val content = ui.vstack(
                12,
                ui.title("Home Screen Layout", 20f),
                ui.text("Move any section up/down and hide what you don't want. Tip: enable Edit Mode from the top bar to drag items directly on screen.", 12f, Palette.MUTED),
                listHost,
                ui.button("Reset Layout", Ui.Btn.SECONDARY, 46) {
                    order.clear(); order.addAll(DEFAULT_HOME_ORDER); hidden.clear(); renderList()
                },
            )
        dialog = studioDock(host, "Home Layout", content, draftFooter(ui, { dialog?.dismiss() }, {
            t.homeOrder = order; t.homeHidden = hidden; saveTokens(host, t)
            dialog?.dismiss(); host.reapplyStudioUi()
        }))
        SettingsSearchFocus.reveal(dialog?.window?.decorView, searchAnchor)
    }

    fun showTabBarStudioSheet(host: MainActivity) = showTabBarStudioSheet(host, null)

    fun showTabBarStudioSheet(host: MainActivity, searchAnchor: String?) {
        if (!canEditNow()) { host.toast("Park before editing the design"); return }
        val ui = host.ui
        val screenH = host.resources.displayMetrics.heightPixels
        val sheetH = (screenH * 0.46f).toInt()
        cancelBarDraft()
        val checkpoint = beginDraft(host)
        val t = tokens(host).copy()
        val order = t.tabOrder.toMutableList()
        val styles = listOf("dock", "pill", "floating", "flat")
        var pushedThisSession = false

        fun applyLive() {
            if (!checkpoint.isOpen) return
            if (!pushedThisSession) {
                pushHistory(host)
                pushedThisSession = true
            }
            t.tabOrder = order.toList()
            saveTokens(host, t, recordHistory = false)
            host.refreshTabBarLive()
        }

        val listHost = ui.vstack(6)
        fun renderTabs() {
            listHost.removeAllViews()
            order.forEachIndexed { idx, name ->
                val row = LinearLayout(ui.ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = ui.rounded(Palette.INSET, 12, Palette.BORDER)
                    setPadding(ui.dp(12), ui.dp(5), ui.dp(8), ui.dp(5))
                    addView(ui.text(name, 12.5f, Palette.TEXT, Ui.Weight.BOLD),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.button("↑", Ui.Btn.SECONDARY, 30) {
                        if (idx > 0) { val tmp = order[idx - 1]; order[idx - 1] = order[idx]; order[idx] = tmp; renderTabs(); applyLive() }
                    }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
                        LinearLayout.LayoutParams(ui.dp(34), ui.dp(30)).apply { marginEnd = ui.dp(4) })
                    addView(ui.button("↓", Ui.Btn.SECONDARY, 30) {
                        if (idx < order.lastIndex) { val tmp = order[idx + 1]; order[idx + 1] = order[idx]; order[idx] = tmp; renderTabs(); applyLive() }
                    }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
                        LinearLayout.LayoutParams(ui.dp(34), ui.dp(30)))
                }
                listHost.addView(row)
            }
        }
        renderTabs()

        val headerRow = ui.hstack(6,
            ui.title("Bottom Bar Studio", 15.5f),
            ui.spring(),
            ui.button("↶", Ui.Btn.SECONDARY, 30) {
                if (undo(host, rebuild = false)) {
                    val cur = tokens(host)
                    order.clear(); order.addAll(cur.tabOrder)
                    renderTabs()
                    host.refreshTabBarLive()
                    pushedThisSession = false
                    host.toast("Undid")
                } else host.toast("Nothing to undo")
            }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
            ui.button("↷", Ui.Btn.SECONDARY, 30) {
                if (redo(host, rebuild = false)) {
                    val cur = tokens(host)
                    order.clear(); order.addAll(cur.tabOrder)
                    renderTabs()
                    host.refreshTabBarLive()
                    pushedThisSession = false
                    host.toast("Redid")
                } else host.toast("Nothing to redo")
            }.apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) },
            ui.button("Reset", Ui.Btn.SECONDARY, 30) {
                t.tabOrder = DEFAULT_TAB_ORDER
                t.tabStyle = "dock"; t.tabRadius = 20; t.tabPadV = 7
                t.tabBorderW = 1; t.tabElevation = 6; t.tabShowLabels = true; t.tabIconSize = 21
                t.tabBg = 0; t.tabActiveBg = 0; t.tabActiveFg = 0; t.tabInactiveFg = 0
                order.clear(); order.addAll(DEFAULT_TAB_ORDER)
                saveTokens(host, t)
                clearAllElementStyles(host, "_TABBAR_")
                host.refreshTabBarLive()
                renderTabs()
            }.apply { setPadding(ui.dp(10), 0, ui.dp(10), 0) },
        )

        val body = ui.vstack(9,
            headerRow,
            ui.text("Long-press a tab icon above to style it. Tap still navigates; core Ride, Maps and Settings labels stay visible.", 11.5f, Palette.MUTED),
            ui.button("Icon Layers / Archived Styles", Ui.Btn.SECONDARY, 34) { showLayersSheet(host, "_TABBAR_") },
            ui.text("Bar Style", 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM),
            ui.segmented(styles, styles.indexOf(t.tabStyle).coerceAtLeast(0), padDp = 6, fill = true) { t.tabStyle = styles[it]; applyLive() },
            ui.switchRow("Show Text Labels", "Ride and Maps labels stay visible", t.tabShowLabels) { t.tabShowLabels = it; applyLive() },
            shapeSlider(ui, "Bar Corner Radius", t.tabRadius) { t.tabRadius = it; applyLive() },
            sliderRow(ui, "Icon Size", 16, 30, t.tabIconSize) { t.tabIconSize = it; applyLive() },
            sliderRow(ui, "Tab Padding V", 4, 16, t.tabPadV) { t.tabPadV = it; applyLive() },
            sliderRow(ui, "Border Width", 0, 4, t.tabBorderW) { t.tabBorderW = it; applyLive() },
            sliderRow(ui, "Elevation (Z)", 0, 16, t.tabElevation) { t.tabElevation = it; applyLive() },
            colorRow(ui, "Bar Background", t.tabBg) { t.tabBg = it; applyLive() },
            colorRow(ui, "Active Pill Bg", t.tabActiveBg) { t.tabActiveBg = it; applyLive() },
            colorRow(ui, "Active Icon/Text", t.tabActiveFg) { t.tabActiveFg = it; applyLive() },
            colorRow(ui, "Inactive Icon/Text", t.tabInactiveFg) { t.tabInactiveFg = it; applyLive() },
            ui.text("Reorder Tabs", 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM),
            listHost,
        ).apply {
            setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(18))
        }

        val contentScroll = ScrollView(host).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        }
        val handleChevron = ui.text("⌄", 16f, Palette.MUTED, Ui.Weight.BOLD)
        val handleTitle = ui.text("Bottom Bar Studio · Tap to expand", 12f, Palette.TEXT_SOFT, Ui.Weight.BOLD).apply { visibility = View.GONE }
        val handleBar = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(ui.dp(14), ui.dp(6), ui.dp(14), ui.dp(4))
            addView(
                View(host).apply { background = ui.rounded(Palette.BORDER, 3) },
                LinearLayout.LayoutParams(ui.dp(40), ui.dp(4)).apply { bottomMargin = ui.dp(3) },
            )
            addView(
                LinearLayout(host).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(handleTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(handleChevron)
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        val sheetRoot = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Palette.SHEET)
                val r = ui.dp(22).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(ui.dp(1), Palette.BORDER)
            }
            addView(handleBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(contentScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(draftFooter(ui, {
                host.mountTabBarSheet(null, 0)
                host.toast("Bottom bar changes cancelled")
            }, {
                flushActiveInspector()
                checkpoint.apply()
                activeBarCancel = null
                host.mountTabBarSheet(null, 0)
                host.toast("Bottom bar changes applied")
            }))
        }

        activeBarCancel = { checkpoint.cancel { restoreDraft(host, it) } }
        host.mountTabBarSheet(sheetRoot, sheetH)
        bindDockResize(host, handleBar, handleTitle, handleChevron, contentScroll, "Bottom Bar Studio", sheetH) { host.setTabBarSheetHeight(it) }
        SettingsSearchFocus.reveal(sheetRoot, searchAnchor)
    }

    /** Re-applies per-element styles on the bottom bar and makes it tappable to inspect when editing. */
    fun bindTabBarInspector(host: MainActivity, tabBarRoot: View, interactive: Boolean) {
        val density = host.resources.displayMetrics.density
        val savedMap = elementStyles(host, "_TABBAR_")
        StudioNodes.mark(tabBarRoot, "container", StudioIdentity.Policy.PROTECTED)
        StudioNodes.bind(tabBarRoot, "_TABBAR_", "bottom-nav")
        liveViewsByTab["_TABBAR_"] = mutableMapOf()
        fun walk(v: View) {
            val path = StudioNodes.key(v) ?: return
            liveViewsByTab["_TABBAR_"]?.put(path, java.lang.ref.WeakReference(v))
            savedMap[path]?.let { applySingleElementStyle(v, it, density) }
            if (interactive && StudioNodes.policy(v) != StudioIdentity.Policy.PROTECTED) {
                // Keep the ordinary single-tap navigation action reachable during editing.
                if (v is ImageView) v.setOnClickListener { (v.parent as? View)?.performClick() }
                v.setOnLongClickListener {
                    if (!canEditNow()) false
                    else { showElementInspectorSheet(host, "_TABBAR_", path, v); true }
                }
            } else {
                v.setOnLongClickListener(null)
                v.isLongClickable = false
                if (v is ImageView) { v.setOnClickListener(null); v.isClickable = false }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(tabBarRoot)
    }
}
