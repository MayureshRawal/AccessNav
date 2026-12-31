package com.mayureshraval.accessnav.util

import android.content.Context
import android.content.SharedPreferences
import com.mayureshraval.accessnav.alerts.Alert
import com.mayureshraval.accessnav.alerts.ParkedAlerts
import com.mayureshraval.accessnav.protocol.BikeData

enum class MapProvider(val label: String) {
    GOOGLE("Google Maps"),
    MAPLIBRE("MapLibre"),
    OFFLINE("Offline map"),
}

/** All user settings, in one SharedPreferences file. */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("mayuresh_nav", Context.MODE_PRIVATE)

    init {
        // Clear any stale pre-v1.0.37 false key-exhaustion state triggered by non-429 console warnings.
        if (!sp.getBoolean("quota_strict_429_v2", false)) {
            sp.edit()
                .putString(K_MAPS_KEY_EXHAUSTED, "")
                .putBoolean("quota_strict_429_v2", true)
                .apply()
        }
    }

    // The manual override lasts for this app session. Cold starts use connectivity again.
    private var manualOffline = false
    var mapProvider: MapProvider
        get() = if (manualOffline) MapProvider.OFFLINE else onlineProvider
        set(value) {
            manualOffline = value == MapProvider.OFFLINE
            if (!manualOffline) sp.edit().putString("map_provider", value.name).apply()
        }

    val onlineProvider: MapProvider
        get() {
            val stored = sp.getString("map_provider", null)
            val provider = if (stored == "OFFLINE") sp.getString("online_provider", null) else stored
            return if (provider == "MAPLIBRE") MapProvider.MAPLIBRE else MapProvider.GOOGLE
        }

    var coverageRequested: Boolean
        get() = sp.getBoolean("show_map_coverage", false)
        set(value) = sp.edit().putBoolean("show_map_coverage", value).apply()

    var minimalExplicit: Boolean
        get() = sp.getBoolean("manual_minimal",false)
        set(value) = sp.edit().putBoolean("manual_minimal",value).apply()

    var mapTilt: Boolean
        get() = sp.getBoolean("map_tilt", true)
        set(value) = sp.edit().putBoolean("map_tilt", value).apply()

    var autoOffline: Boolean
        get() = sp.getBoolean("auto_offline", true)
        set(value) = sp.edit().putBoolean("auto_offline", value).apply()

    var mapAppearance: String
        get() = sp.getString("map_appearance", null) ?: "system"
        set(value) {
            val edit = sp.edit().putString("map_appearance", value)
            if (value == "light" || value == "grey") edit.putString("map_vector_appearance", value)
            edit.apply()
        }

    val lastVectorAppearance: String
        get() = if (sp.getString("map_vector_appearance", null) == "light") "light" else "grey"

    var elevatedMap: Boolean
        get() = sp.getBoolean("map_elevated", false)
        set(value) = sp.edit().putBoolean("map_elevated", value).apply()

    var liveTraffic: Boolean
        get() = sp.getBoolean("live_traffic", false)
        set(value) = sp.edit().putBoolean("live_traffic", value).apply()

    val trafficAllowed get() = !sp.contains("live_traffic") || liveTraffic

    var clusterAddress: String?
        get() = sp.getString(K_ADDR, null)
        set(v) = sp.edit().putString(K_ADDR, v).apply()

    var clusterName: String?
        get() = sp.getString(K_NAME, null)
        set(v) = sp.edit().putString(K_NAME, v).apply()

    var riderName: String
        get() = sp.getString(K_RIDER, "") ?: ""
        set(v) = sp.edit().putString(K_RIDER, v).apply()

    /** Offer to choose the route when Google Maps navigation starts. */
    var askDestinationOnGmapsNav: Boolean
        get() = sp.getBoolean("ask_dest_gmaps_nav", true)
        set(v) = sp.edit().putBoolean("ask_dest_gmaps_nav", v).apply()

    /** India drives on the left, which decides U-turn and roundabout artwork. */
    var leftHandTraffic: Boolean
        get() = sp.getBoolean(K_LHT, true)
        set(v) = sp.edit().putBoolean(K_LHT, v).apply()

    /** 0 = off. */
    var speedAlertKmh: Int
        get() = sp.getInt(K_SPEED, 0)
        set(v) = sp.edit().putInt(K_SPEED, v).apply()

    var autoConnect: Boolean
        get() = sp.getBoolean(K_AUTO, true)
        set(v) = sp.edit().putBoolean(K_AUTO, v).apply()

    /** Show incoming and missed calls on the dash. */
    var callAlerts: Boolean
        get() = sp.getBoolean(K_CALLS, true)
        set(v) = sp.edit().putBoolean(K_CALLS, v).apply()

    /** Show new WhatsApp and SMS messages on the dash. */
    var messageAlerts: Boolean
        get() = sp.getBoolean(K_MSGS, true)
        set(v) = sp.edit().putBoolean(K_MSGS, v).apply()

    /** Start the dash link when the phone boots. */
    var startOnBoot: Boolean
        get() = sp.getBoolean(K_BOOT, true)
        set(v) = sp.edit().putBoolean(K_BOOT, v).apply()


    /** Missed calls from numbers you haven't saved aren't kept on the dash. */
    var missedSavedOnly: Boolean
        get() = sp.getBoolean(K_MISSED_SAVED_ONLY, true)
        set(v) = sp.edit().putBoolean(K_MISSED_SAVED_ONLY, v).apply()

    /**
     * Missed While Parked: missed calls from while the bike was off show on
     * the next ride ([ParkedAlerts]: Never, 30 Min, 1 Hr, Always).
     */
    var parkedCalls: Int
        get() = sp.getInt(K_PARKED_ALERTS, ParkedAlerts.NEVER).coerceIn(ParkedAlerts.NEVER, ParkedAlerts.ALWAYS)
        set(v) = sp.edit().putInt(K_PARKED_ALERTS, v).apply()

    /** Unread While Parked: the same for unread messages. */
    var parkedMessages: Int
        get() = sp.getInt(K_PARKED_MESSAGES, ParkedAlerts.NEVER).coerceIn(ParkedAlerts.NEVER, ParkedAlerts.ALWAYS)
        set(v) = sp.edit().putInt(K_PARKED_MESSAGES, v).apply()

    /** Which of the two applies to [alert]. */
    fun parkedFor(alert: Alert): Int = if (alert is Alert.Message) parkedMessages else parkedCalls

    /** Chats and SMS from numbers you haven't saved pop up on the dash, but aren't kept as unread. */
    var messagesSavedOnly: Boolean
        get() = sp.getBoolean(K_MESSAGES_SAVED_ONLY, true)
        set(v) = sp.edit().putBoolean(K_MESSAGES_SAVED_ONLY, v).apply()

    /** Spin the compass arrow on the dash after "Welcome", when no route is active. */
    var startupAnimation: Boolean
        get() = sp.getBoolean(K_SPLASH, false)
        set(v) = sp.edit().putBoolean(K_SPLASH, v).apply()

    /** Short text shown on the dash after "Welcome"; empty for none. */
    var startupGreeting: String
        get() = sp.getString(K_GREETING, "") ?: ""
        set(v) = sp.edit().putString(K_GREETING, v.trim()).apply()

    /** The base colour mode and the graphic design are independent. */
    var theme: Int
        get() = ThemeChoices.migrate(sp.getInt(K_THEME, THEME_SYSTEM)).mode
        set(value) {
            sp.edit().putInt(K_THEME, value).putInt("visual_theme", visualTheme).apply()
        }

    var visualTheme: Int
        get() = sp.getInt("visual_theme", ThemeChoices.migrate(sp.getInt(K_THEME, THEME_SYSTEM)).style)
        set(value) { sp.edit().putInt(K_THEME, theme).putInt("visual_theme", value).apply() }

    var themeIntensity: Int
        get() = sp.getInt("theme_decoration_intensity", 1).coerceIn(0, 2)
        set(value) = sp.edit().putInt("theme_decoration_intensity", value.coerceIn(0, 2)).apply()

    var themeDecorations: Boolean
        get() = sp.getBoolean("theme_decorative_backgrounds", true)
        set(value) = sp.edit().putBoolean("theme_decorative_backgrounds", value).apply()



    /**
     * Active Google Maps API key saved only on this device (never baked into APKs or backups).
     * Automatically stays in sync with [mapsApiKeys] so adding or rotating keys works everywhere.
     */
    var mapsApiKey: String
        get() {
            val keys = mapsApiKeys
            if (keys.isEmpty()) return ""
            val idx = mapsActiveKeyIndex.coerceIn(0, keys.lastIndex)
            val chosen = keys[idx]
            if (!isMapsKeyExhaustedToday(chosen)) return chosen
            val nextIdx = keys.indexOfFirst { !isMapsKeyExhaustedToday(it) }
            return if (nextIdx >= 0) {
                sp.edit().putInt(K_MAPS_API_KEY_INDEX, nextIdx).putString(K_MAPS_API_KEY, keys[nextIdx]).apply()
                keys[nextIdx]
            } else {
                chosen
            }
        }
        set(v) {
            val clean = v.trim()
            if (clean.isEmpty()) {
                clearAllMapsApiKeys()
                return
            }
            val current = mapsApiKeys.toMutableList()
            val existingIdx = current.indexOf(clean)
            val idx = if (existingIdx >= 0) {
                existingIdx
            } else {
                current.add(clean)
                current.lastIndex
            }
            saveMapsKeyPool(current, idx)
        }

    /** Ordered list of all personal Google Maps API keys stored on this device. */
    var mapsApiKeys: List<String>
        get() {
            val stored = sp.getString(K_MAPS_API_KEYS, null)
            val parsed = stored?.let { ApiKeyPool.parseKeys(it) }.orEmpty()
            if (parsed.isNotEmpty()) return parsed
            val legacy = sp.getString(K_MAPS_API_KEY, "")?.trim().orEmpty()
            return if (legacy.isNotEmpty()) listOf(legacy) else emptyList()
        }
        set(v) {
            val clean = v.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (clean.isEmpty()) {
                clearAllMapsApiKeys()
            } else {
                val idx = mapsActiveKeyIndex.coerceIn(0, clean.lastIndex)
                saveMapsKeyPool(clean, idx)
            }
        }

    var mapsActiveKeyIndex: Int
        get() = sp.getInt(K_MAPS_API_KEY_INDEX, 0).coerceAtLeast(0)
        set(v) {
            val keys = mapsApiKeys
            if (keys.isEmpty()) return
            val clamped = v.coerceIn(0, keys.lastIndex)
            sp.edit()
                .putInt(K_MAPS_API_KEY_INDEX, clamped)
                .putString(K_MAPS_API_KEY, keys[clamped])
                .apply()
        }

    private fun saveMapsKeyPool(keys: List<String>, activeIndex: Int) {
        val clamped = if (keys.isEmpty()) 0 else activeIndex.coerceIn(0, keys.lastIndex)
        sp.edit()
            .putString(K_MAPS_API_KEYS, keys.joinToString("\n"))
            .putInt(K_MAPS_API_KEY_INDEX, clamped)
            .putString(K_MAPS_API_KEY, keys.getOrElse(clamped) { "" })
            .apply()
    }

    fun clearAllMapsApiKeys() {
        sp.edit()
            .putString(K_MAPS_API_KEYS, "")
            .putInt(K_MAPS_API_KEY_INDEX, 0)
            .putString(K_MAPS_API_KEY, "")
            .putString(K_MAPS_KEY_EXHAUSTED, "")
            .apply()
    }

    fun addMapsApiKeys(rawText: String): Int {
        val incoming = ApiKeyPool.parseKeys(rawText)
        if (incoming.isEmpty()) return 0
        val merged = (mapsApiKeys + incoming).distinct()
        val addedCount = merged.size - mapsApiKeys.size
        val idx = if (mapsApiKeys.isEmpty()) 0 else mapsActiveKeyIndex.coerceIn(0, merged.lastIndex)
        saveMapsKeyPool(merged, idx)
        return addedCount
    }

    fun removeMapsApiKeyAt(index: Int) {
        val keys = mapsApiKeys.toMutableList()
        if (index !in keys.indices) return
        keys.removeAt(index)
        if (keys.isEmpty()) {
            clearAllMapsApiKeys()
        } else {
            val nextIdx = mapsActiveKeyIndex.coerceIn(0, keys.lastIndex)
            saveMapsKeyPool(keys, nextIdx)
        }
    }

    fun exhaustedKeysToday(today: String = java.time.LocalDate.now().toString()): Set<String> {
        val raw = sp.getString(K_MAPS_KEY_EXHAUSTED, "") ?: ""
        if (raw.isBlank()) return emptySet()
        return try {
            val obj = org.json.JSONObject(raw)
            if (obj.optString("date") != today) return emptySet()
            val arr = obj.optJSONArray("keys") ?: return emptySet()
            buildSet {
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun isMapsKeyExhaustedToday(key: String, today: String = java.time.LocalDate.now().toString()): Boolean =
        key in exhaustedKeysToday(today)

    fun resetExhaustedKeysToday() {
        sp.edit().putString(K_MAPS_KEY_EXHAUSTED, "").apply()
    }

    fun allMapsKeysExhaustedToday(today: String = java.time.LocalDate.now().toString()): Boolean {
        val keys = mapsApiKeys
        if (keys.isEmpty()) return false
        val ex = exhaustedKeysToday(today)
        return keys.all { it in ex }
    }

    /**
     * Marks [key] exhausted for today (due to HTTP 429, OverQuotaMapError, or daily cap)
     * and rotates immediately to the next ready key in [mapsApiKeys].
     */
    fun rotateMapsKeyOnExhaustion(
        key: String,
        today: String = java.time.LocalDate.now().toString(),
    ): ApiKeyPool.RotationResult {
        val keys = mapsApiKeys
        val exhausted = (exhaustedKeysToday(today) + key).filter { it.isNotBlank() }.toSet()
        val obj = org.json.JSONObject()
            .put("date", today)
            .put("keys", org.json.JSONArray(exhausted.toList()))
        val res = ApiKeyPool.findNextAvailable(keys, key, exhausted)
        val ed = sp.edit().putString(K_MAPS_KEY_EXHAUSTED, obj.toString())
        if (!res.allExhausted && res.nextKey != null) {
            ed.putInt(K_MAPS_API_KEY_INDEX, res.nextIndex)
            ed.putString(K_MAPS_API_KEY, res.nextKey)
        }
        ed.apply()
        return res
    }

    /**
     * Per-key manual soft daily limit (`0` = Off / only rotate automatically on server 429 or quota error).
     */
    var mapsDailyLimit: Int
        get() = sp.getInt(K_MAPS_DAILY_LIMIT, 0).coerceIn(0, 500)
        set(v) = sp.edit().putInt(K_MAPS_DAILY_LIMIT, v.coerceIn(0, 500)).apply()

    /** How many Google Maps API uses happened today across the current device. */
    fun mapsApiUsedToday(today: String = java.time.LocalDate.now().toString()): Int =
        if (sp.getString(K_MAPS_API_DATE, null) == today) sp.getInt(K_MAPS_API_COUNT, 0) else 0

    /** True if the optional manual daily soft limit is set (> 0) and reached across all saved keys. */
    fun isMapsManualLimitReached(today: String = java.time.LocalDate.now().toString()): Boolean {
        val lim = mapsDailyLimit
        if (lim <= 0) return false
        val totalCap = lim * mapsApiKeys.size.coerceAtLeast(1)
        return mapsApiUsedToday(today) >= totalCap
    }

    /** Human-readable quota summary for UI pills and settings. */
    fun mapsQuotaBadge(today: String = java.time.LocalDate.now().toString()): String {
        val used = mapsApiUsedToday(today)
        val lim = mapsDailyLimit
        return if (lim <= 0) "$used/∞ (429 auto)" else "$used/${lim * mapsApiKeys.size.coerceAtLeast(1)}"
    }

    /** Increments today's Google Maps API counter and returns the new total. */
    fun recordMapsApiUse(today: String = java.time.LocalDate.now().toString()): Int {
        val next = mapsApiUsedToday(today) + 1
        sp.edit().putString(K_MAPS_API_DATE, today).putInt(K_MAPS_API_COUNT, next).apply()
        return next
    }





    /** Maintenance reminders notify this many km before they are due. */
    var maintEarlyKm: Int
        get() = sp.getInt(K_MAINT_EARLY, 50)
        set(v) = sp.edit().putInt(K_MAINT_EARLY, v).apply()

    /** Seconds the startup greeting stays on the dash, one of [MESSAGE_SECONDS]. */
    var greetingSeconds: Int
        get() = seconds(K_GREETING_SECS)
        set(v) = sp.edit().putInt(K_GREETING_SECS, v).apply()



    private fun seconds(key: String): Int =
        sp.getInt(key, MESSAGE_SECONDS[0]).takeIf { it in MESSAGE_SECONDS } ?: MESSAGE_SECONDS[0]

    /** Fuel tank size in litres; 0 or less uses the bike model's. */
    var fuelTank: Float
        get() = sp.getFloat(K_FUEL_TANK, 0f)
        set(v) = sp.edit().putFloat(K_FUEL_TANK, v).apply()

    /** Fuel left when the last bar blinks, in litres; 0 or less uses the model's. */
    var fuelReserve: Float
        get() = sp.getFloat(K_FUEL_RESERVE, 0f)
        set(v) = sp.edit().putFloat(K_FUEL_RESERVE, v).apply()

    /** Ask for litres and amount paid after a refill. */
    var askAtRefill: Boolean
        get() = sp.getBoolean(K_FUEL_ASK, true)
        set(v) = sp.edit().putBoolean(K_FUEL_ASK, v).apply()

    /** Warn on the Ride tab when range drops below this many km; 0 for never. */
    var lowRangeKm: Int
        get() = sp.getInt(K_FUEL_LOW, 30)
        set(v) = sp.edit().putInt(K_FUEL_LOW, v).apply()

    /** Rider avatar: "initial", an icon key such as "helmet", or "photo". */
    var avatar: String
        get() = sp.getString(K_AVATAR, null) ?: "initial"
        set(v) = sp.edit().putString(K_AVATAR, v).apply()

    /** Accent preset key, see Accents; "wallpaper" follows the phone's wallpaper colours. */
    var accent: String
        get() = sp.getString(K_ACCENT, null) ?: "aurora"
        set(v) = sp.edit().putString(K_ACCENT, v).apply()

    /** User-selected custom theme image URI and extracted colour roles. */
    var customThemeImage: String?
        get() = sp.getString("custom_theme_image", null)
        set(v) = sp.edit().putString("custom_theme_image", v).apply()

    var customThemeColors: String?
        get() = sp.getString("custom_theme_colors", null)
        set(v) = sp.edit().putString("custom_theme_colors", v).apply()

    var customThemeLightText: Boolean
        get() = sp.getBoolean("custom_theme_light_text", true)
        set(v) = sp.edit().putBoolean("custom_theme_light_text", v).apply()

    /** Launcher icon colour: auto follows the active accent, or a named palette preset. */
    var appIconColor: String
        get() = sp.getString("app_icon_color", "auto") ?: "auto"
        set(v) = sp.edit().putString("app_icon_color", v).apply()

    /** Launch screen studio preferences. Empty text hides that line; defaults preserve branding. */
    var launchTitle: String
        get() = sp.getString("launch_title", "SuperAccess") ?: "SuperAccess"
        set(v) = sp.edit().putString("launch_title", v.take(48)).apply()
    var launchSubtitle: String
        get() = sp.getString("launch_subtitle", "by Mayuresh") ?: "by Mayuresh"
        set(v) = sp.edit().putString("launch_subtitle", v.take(64)).apply()
    var launchButtonText: String
        get() = sp.getString("launch_button_text", "LET'S RIDE   ›") ?: "LET'S RIDE   ›"
        set(v) = sp.edit().putString("launch_button_text", v.take(32)).apply()
    var launchFont: String
        get() = sp.getString("launch_font", "global") ?: "global"
        set(v) = sp.edit().putString("launch_font", v).apply()
    /** Launch-only imported typeface; deliberately independent from the app-wide font. */
    var launchCustomFontPath: String?
        get() = sp.getString("launch_custom_font_path", null)
        set(v) = sp.edit().putString("launch_custom_font_path", v).apply()
    var launchAnimation: String
        get() = sp.getString("launch_animation", "pulse") ?: "pulse"
        set(v) = sp.edit().putString("launch_animation", v).apply()
    var launchTitleSize: Float
        get() = sp.getFloat("launch_title_size", 29f).coerceIn(16f, 48f)
        set(v) = sp.edit().putFloat("launch_title_size", v.coerceIn(16f, 48f)).apply()

    /** Normalized launch canvas coordinates (0..1) and independent zoom for title/subtitle/button. */
    var launchTitleX: Float get() = sp.getFloat("launch_title_x", .5f).coerceIn(0f, 1f); set(v) = sp.edit().putFloat("launch_title_x", v.coerceIn(0f, 1f)).apply()
    var launchTitleY: Float get() = sp.getFloat("launch_title_y", .12f).coerceIn(0f, 1f); set(v) = sp.edit().putFloat("launch_title_y", v.coerceIn(0f, 1f)).apply()
    var launchTitleScale: Float get() = sp.getFloat("launch_title_scale", 1f).coerceIn(.5f, 3f); set(v) = sp.edit().putFloat("launch_title_scale", v.coerceIn(.5f, 3f)).apply()
    var launchSubtitleX: Float get() = sp.getFloat("launch_subtitle_x", .5f).coerceIn(0f, 1f); set(v) = sp.edit().putFloat("launch_subtitle_x", v.coerceIn(0f, 1f)).apply()
    var launchSubtitleY: Float get() = sp.getFloat("launch_subtitle_y", .22f).coerceIn(0f, 1f); set(v) = sp.edit().putFloat("launch_subtitle_y", v.coerceIn(0f, 1f)).apply()
    var launchSubtitleScale: Float get() = sp.getFloat("launch_subtitle_scale", 1f).coerceIn(.5f, 3f); set(v) = sp.edit().putFloat("launch_subtitle_scale", v.coerceIn(.5f, 3f)).apply()
    var launchButtonX: Float get() = sp.getFloat("launch_button_x", .5f).coerceIn(0f, 1f); set(v) = sp.edit().putFloat("launch_button_x", v.coerceIn(0f, 1f)).apply()
    var launchButtonY: Float get() = sp.getFloat("launch_button_y", .86f).coerceIn(0f, 1f); set(v) = sp.edit().putFloat("launch_button_y", v.coerceIn(0f, 1f)).apply()
    var launchButtonScale: Float get() = sp.getFloat("launch_button_scale", 1f).coerceIn(.5f, 2f); set(v) = sp.edit().putFloat("launch_button_scale", v.coerceIn(.5f, 2f)).apply()
    var launchTextColor: Int get() = sp.getInt("launch_text_color", android.graphics.Color.WHITE); set(v) = sp.edit().putInt("launch_text_color", v).apply()
    var launchButtonColor: Int get() = sp.getInt("launch_button_color", 0xCC171D1A.toInt()); set(v) = sp.edit().putInt("launch_button_color", v).apply()
    var launchButtonTextColor: Int get() = sp.getInt("launch_button_text_color", android.graphics.Color.WHITE); set(v) = sp.edit().putInt("launch_button_text_color", v).apply()
    var launchButtonRadius: Float get() = sp.getFloat("launch_button_radius", 40f).coerceIn(0f, 60f); set(v) = sp.edit().putFloat("launch_button_radius", v.coerceIn(0f, 60f)).apply()
    var launchButtonHeight: Float get() = sp.getFloat("launch_button_height", 60f).coerceIn(36f, 110f); set(v) = sp.edit().putFloat("launch_button_height", v.coerceIn(36f, 110f)).apply()
    var launchButtonOutline: Boolean get() = sp.getBoolean("launch_button_outline", true); set(v) = sp.edit().putBoolean("launch_button_outline", v).apply()
    /** Optional rider-entered local pump price, retained until explicitly cleared. */
    var manualE20Price: Float
        get() = sp.getFloat("manual_e20_price", 0f).coerceIn(0f, 250f)
        set(v) = sp.edit().putFloat("manual_e20_price", v.coerceIn(0f, 250f)).apply()
    var manualE20City: String
        get() = sp.getString("manual_e20_city", "") ?: ""
        set(v) = sp.edit().putString("manual_e20_city", v.take(80)).apply()
    var manualE20UpdatedAt: Long
        get() = sp.getLong("manual_e20_updated_at", 0L)
        set(v) = sp.edit().putLong("manual_e20_updated_at", v).apply()

    /** Independent colour roles selected from the extracted image palette. */
    var customThemeBackground: Int
        get() = sp.getInt("custom_theme_background", 0)
        set(v) = sp.edit().putInt("custom_theme_background", v).apply()
    var customThemeSecondary: Int
        get() = sp.getInt("custom_theme_secondary", 0)
        set(v) = sp.edit().putInt("custom_theme_secondary", v).apply()
    var customThemeHighlight: Int
        get() = sp.getInt("custom_theme_highlight", 0)
        set(v) = sp.edit().putInt("custom_theme_highlight", v).apply()

    /** Typeface choice: system, rounded, serif, mono, condensed, or imported. */
    var fontStyle: String
        get() = sp.getString("font_style", "theme") ?: "theme"
        set(v) = sp.edit().putString("font_style", v).apply()
    var customFontPath: String?
        get() = sp.getString("custom_font_path", null)
        set(v) = sp.edit().putString("custom_font_path", v).apply()

    /** Global typography controls. Size is a multiplier; spacing values are Android text units. */
    var fontSizeScale: Float
        get() = sp.getFloat("font_size_scale", 1f).coerceIn(0.75f, 1.5f)
        set(v) = sp.edit().putFloat("font_size_scale", v.coerceIn(0.75f, 1.5f)).apply()
    var fontOpacity: Float
        get() = sp.getFloat("font_opacity", 1f).coerceIn(0.35f, 1f)
        set(v) = sp.edit().putFloat("font_opacity", v.coerceIn(0.35f, 1f)).apply()
    var fontLineSpacing: Float
        get() = sp.getFloat("font_line_spacing", 1.15f).coerceIn(0.9f, 1.6f)
        set(v) = sp.edit().putFloat("font_line_spacing", v.coerceIn(0.9f, 1.6f)).apply()
    var fontLetterSpacing: Float
        get() = sp.getFloat("font_letter_spacing", 0f).coerceIn(-0.05f, 0.2f)
        set(v) = sp.edit().putFloat("font_letter_spacing", v.coerceIn(-0.05f, 0.2f)).apply()

    /** Only visual settings used by Design Studio's portable pack. */
    internal data class StudioVisualSettings(
        val theme: Int, val visualTheme: Int, val accent: String,
        val intensity: Int, val decorations: Boolean,
        val themeImage: String?, val themeColors: String?, val lightText: Boolean,
        val background: Int, val secondary: Int, val highlight: Int,
        val fontStyle: String, val fontPath: String?, val fontSize: Float,
        val fontOpacity: Float, val fontSpacing: Float, val fontLetterSpacing: Float,
        val appIconColor: String,
    )

    internal fun studioVisualSettings() = StudioVisualSettings(
        theme, visualTheme, accent, themeIntensity, themeDecorations,
        customThemeImage, customThemeColors, customThemeLightText,
        customThemeBackground, customThemeSecondary, customThemeHighlight,
        fontStyle, customFontPath, fontSizeScale, fontOpacity, fontLineSpacing, fontLetterSpacing,
        appIconColor,
    )

    /** Single commit; never consumes arbitrary keys supplied by an imported JSON object. */
    internal fun applyStudioVisualSettings(s: StudioVisualSettings): Boolean =
        sp.edit()
            .putInt(K_THEME, s.theme).putInt("visual_theme", s.visualTheme).putString(K_ACCENT, s.accent)
            .putInt("theme_decoration_intensity", s.intensity.coerceIn(0, 2))
            .putBoolean("theme_decorative_backgrounds", s.decorations)
            .putString("custom_theme_image", s.themeImage).putString("custom_theme_colors", s.themeColors)
            .putBoolean("custom_theme_light_text", s.lightText)
            .putInt("custom_theme_background", s.background)
            .putInt("custom_theme_secondary", s.secondary)
            .putInt("custom_theme_highlight", s.highlight)
            .putString("font_style", s.fontStyle).putString("custom_font_path", s.fontPath)
            .putFloat("font_size_scale", s.fontSize.coerceIn(0.75f, 1.5f))
            .putFloat("font_opacity", s.fontOpacity.coerceIn(0.35f, 1f))
            .putFloat("font_line_spacing", s.fontSpacing.coerceIn(0.9f, 1.6f))
            .putFloat("font_letter_spacing", s.fontLetterSpacing.coerceIn(-0.05f, 0.2f))
            .putString("app_icon_color", s.appIconColor)
            .commit()

    /** Look for a new release when the app starts. */
    var checkUpdatesOnLaunch: Boolean
        get() = sp.getBoolean(K_UPDATE_AUTO, true)
        set(v) = sp.edit().putBoolean(K_UPDATE_AUTO, v).apply()

    /** Last fuel, ODO and trip readings from the dash, kept after the ignition is off. */
    var lastBike: BikeData?
        get() = BikeData.decode(sp.getString(K_BIKE, null))
        set(v) = sp.edit().putString(K_BIKE, v?.encode()).apply()

    /** When [lastBike] was received, in ms. */
    var lastBikeAt: Long
        get() = sp.getLong(K_BIKE_AT, 0)
        set(v) = sp.edit().putLong(K_BIKE_AT, v).apply()

    /** Save each ride as a trip. */
    var recordTrips: Boolean
        get() = sp.getBoolean(K_TRIPS, true)
        set(v) = sp.edit().putBoolean(K_TRIPS, v).apply()

    /** Don't save rides under half a kilometre (default false so every ride logs). */
    var skipShortTrips: Boolean
        get() = sp.getBoolean(K_TRIPS_SHORT, false)
        set(v) = sp.edit().putBoolean(K_TRIPS_SHORT, v).apply()

    /** Note where each ride starts and ends (needs location). */
    var tripPlaces: Boolean
        get() = sp.getBoolean(K_TRIPS_PLACES, true)
        set(v) = sp.edit().putBoolean(K_TRIPS_PLACES, v).apply()

    /** Record each ride's GPS route (default true so route map attaches automatically). */
    var recordRoute: Boolean
        get() = sp.getBoolean(K_TRIPS_ROUTE, true)
        set(v) = sp.edit().putBoolean(K_TRIPS_ROUTE, v).apply()

    /** How the trip map colours the route: [ROUTE_SPEED], [ROUTE_ENGINE], [ROUTE_PLAIN] or [ROUTE_ROADSENSE]. */
    var routeColours: Int
        get() = sp.getInt(K_ROUTE_COLOURS, ROUTE_SPEED).takeUnless { it == ROUTE_ENGINE } ?: ROUTE_SPEED
        set(v) = sp.edit().putInt(K_ROUTE_COLOURS, v).apply()

    /** The rider's own stop labels, newest first, at most 3. */
    val recentStopLabels: List<String>
        get() = sp.getString(K_STOP_LABELS, null)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()

    fun rememberStopLabel(label: String) {
        val list = (listOf(label) + recentStopLabels.filterNot { it.equals(label, ignoreCase = true) }).take(3)
        sp.edit().putString(K_STOP_LABELS, list.joinToString("\n")).apply()
    }

    /** Backup & Restore: the folder backups go to (a content:// tree address). */
    var backupFolder: String?
        get() = sp.getString(K_BACKUP_FOLDER, null)
        set(v) = sp.edit().putString(K_BACKUP_FOLDER, v).apply()

    /** The latest backup file in that folder, deleted when the next one is written. */
    var backupUri: String?
        get() = sp.getString(K_BACKUP_URI, null)
        set(v) = sp.edit().putString(K_BACKUP_URI, v).apply()
    var backupLastAt: Long
        get() = sp.getLong(K_BACKUP_LAST, 0L)
        set(v) = sp.edit().putLong(K_BACKUP_LAST, v).apply()
    var backupLastSize: Long
        get() = sp.getLong(K_BACKUP_LAST_SIZE, 0L)
        set(v) = sp.edit().putLong(K_BACKUP_LAST_SIZE, v).apply()

    /** Update the backup file after every saved trip or engine shutoff. */
    var backupAfterTrip: Boolean
        get() = sp.getBoolean(K_BACKUP_AFTER_TRIP, true)
        set(v) = sp.edit().putBoolean(K_BACKUP_AFTER_TRIP, v).apply()

    /** Every setting with its type, for a backup; [skip] keys are left out. */
    fun exportAll(skip: Set<String>): org.json.JSONObject {
        val o = org.json.JSONObject()
        for ((k, v) in sp.all) {
            if (k in skip || v == null) continue
            val (t, value) = when (v) {
                is Boolean -> "b" to v
                is Int -> "i" to v
                is Long -> "l" to v
                is Float -> "f" to v.toDouble()
                is String -> "s" to v
                is Set<*> -> "S" to org.json.JSONArray(v.map { it.toString() })
                else -> continue
            }
            o.put(k, org.json.JSONObject().put("t", t).put("v", value))
        }
        return o
    }

    /** Replaces the settings with a backup's, keeping the [keep] keys as they are. */
    fun importAll(o: org.json.JSONObject, keep: Set<String>) {
        val e = sp.edit()
        for (k in sp.all.keys) if (k !in keep) e.remove(k)
        for (k in o.keys()) {
            if (k in keep) continue
            val item = o.optJSONObject(k) ?: continue
            when (item.optString("t")) {
                "b" -> e.putBoolean(k, item.optBoolean("v"))
                "i" -> e.putInt(k, item.optInt("v"))
                "l" -> e.putLong(k, item.optLong("v"))
                "f" -> e.putFloat(k, item.optDouble("v").toFloat())
                "s" -> e.putString(k, item.optString("v"))
                "S" -> {
                    val a = item.optJSONArray("v") ?: continue
                    e.putStringSet(k, (0 until a.length()).map { a.optString(it) }.toSet())
                }
            }
        }
        e.commit()
    }

    /** Reject Unknown Callers: decline phone calls from numbers not in the contacts. */
    var rejectUnknown: Boolean
        get() = sp.getBoolean(K_REJECT, false)
        set(v) = sp.edit().putBoolean(K_REJECT, v).apply()

    /** Reject even when the bike isn't connected (otherwise only while riding). */
    var rejectAlways: Boolean
        get() = sp.getBoolean(K_REJECT_ALWAYS, false)
        set(v) = sp.edit().putBoolean(K_REJECT_ALWAYS, v).apply()

    /** Let a second call from the same unknown number within 5 minutes ring through. */
    var rejectAllowRepeat: Boolean
        get() = sp.getBoolean(K_REJECT_REPEAT, true)
        set(v) = sp.edit().putBoolean(K_REJECT_REPEAT, v).apply()

    /** The month (yyyy-MM) whose recap card was closed on the Trips tab. */
    var recapDismissed: String?
        get() = sp.getString(K_RECAP_DISMISSED, null)
        set(v) = sp.edit().putString(K_RECAP_DISMISSED, v).apply()

    /** Where the bike was parked: "lat;lng;time;place", or null. */
    var parkedSpot: String?
        get() = sp.getString(K_PARKED, null)
        set(v) = sp.edit().putString(K_PARKED, v).apply()

    /** Answer WhatsApp chats while the bike is connected. */
    var autoReply: Boolean
        get() = sp.getBoolean(K_AUTO_REPLY, false)
        set(v) = sp.edit().putBoolean(K_AUTO_REPLY, v).apply()

    /** What the auto-reply says. */
    var autoReplyText: String
        get() = sp.getString(K_AUTO_REPLY_TEXT, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_AUTO_REPLY
        set(v) = sp.edit().putString(K_AUTO_REPLY_TEXT, v.trim()).apply()

    /** Skip numbers that aren't saved contacts, and group chats. */
    var autoReplyContactsOnly: Boolean
        get() = sp.getBoolean(K_AUTO_REPLY_CONTACTS, true)
        set(v) = sp.edit().putBoolean(K_AUTO_REPLY_CONTACTS, v).apply()

    /** Minutes before the same chat gets another reply; 0 means once per ride. */
    var autoReplyEveryMin: Int
        get() = sp.getInt(K_AUTO_REPLY_EVERY, 30)
        set(v) = sp.edit().putInt(K_AUTO_REPLY_EVERY, v).apply()

    /** Show REJECTED CALL on the dash for a moment. */
    var rejectShowOnDash: Boolean
        get() = sp.getBoolean(K_REJECT_DASH, false)
        set(v) = sp.edit().putBoolean(K_REJECT_DASH, v).apply()

    /** Share Image: background, line colour and what to show; see ShareImage. */
    var shareBackground: Int
        get() = sp.getInt(K_SHARE_BG, 0)
        set(v) = sp.edit().putInt(K_SHARE_BG, v).apply()
    var shareLine: Int
        get() = sp.getInt(K_SHARE_LINE, 0)
        set(v) = sp.edit().putInt(K_SHARE_LINE, v).apply()

    /** One Share Image switch, e.g. "stats", "distance", "engine"; [default] when never set. */
    fun shareShows(item: String, default: Boolean): Boolean = sp.getBoolean("share_show_$item", default)
    fun setShareShows(item: String, on: Boolean) = sp.edit().putBoolean("share_show_$item", on).apply()

    /** The ride in progress, see TripRecorder.Active. */
    var activeTrip: String?
        get() = sp.getString(K_TRIP_ACTIVE, null)
        set(v) = sp.edit().putString(K_TRIP_ACTIVE, v).apply()

    /** Shown on the setup screen after a restore, until setup is finished. */
    var restoredNote: String?
        get() = sp.getString(K_RESTORED_NOTE, null)
        set(v) = sp.edit().putString(K_RESTORED_NOTE, v).apply()

    /** Times the rider said no to the Contacts prompt; after two Android stops asking, so Allow opens App Info. */
    var contactsDenials: Int
        get() = sp.getInt(K_CONTACTS_DENIALS, 0)
        set(v) = sp.edit().putInt(K_CONTACTS_DENIALS, v).apply()

    /** Whether a Maps route is open, see RouteState. */
    var routeState: String?
        get() = sp.getString(K_ROUTE_STATE, null)
        set(v) = sp.edit().putString(K_ROUTE_STATE, v).apply()

    /** Dash Test results. */
    var iconMarks: IconMarks
        get() = IconMarks.decode(sp.getString(K_MARKS, null))
        set(v) = sp.edit().putString(K_MARKS, v.encode()).apply()

    /** Dash Test results for nav statuses and message apps. */
    var codeMarks: CodeMarks
        get() = CodeMarks.decode(sp.getString(K_CODE_MARKS, null))
        set(v) = sp.edit().putString(K_CODE_MARKS, v.encode()).apply()

    /**
     * Voice guidance mode during turn-by-turn navigation:
     * [VOICE_MUTE] (0), [VOICE_ALERTS] (1), [VOICE_ALL] (2) or [VOICE_CONCISE] (3).
     * Migrates cleanly from legacy [navVoice] boolean.
     */
    var voiceMode: Int
        get() = if (sp.contains(K_VOICE_MODE)) {
            sp.getInt(K_VOICE_MODE, VOICE_ALL).coerceIn(VOICE_MUTE, VOICE_CONCISE)
        } else {
            if (sp.getBoolean(K_NAV_VOICE, true)) VOICE_ALL else VOICE_MUTE
        }
        set(v) {
            val clamped = v.coerceIn(VOICE_MUTE, VOICE_CONCISE)
            sp.edit()
                .putInt(K_VOICE_MODE, clamped)
                .putBoolean(K_NAV_VOICE, clamped != VOICE_MUTE)
                .apply()
        }

    /** Navigation speech volume: 0 low, 1 medium, 2 high. */
    var navVoiceVolume: Int
        get() = sp.getInt(K_NAV_VOICE_VOLUME, 2).coerceIn(0, 2)
        set(v) = sp.edit().putInt(K_NAV_VOICE_VOLUME, v.coerceIn(0, 2)).apply()

    /** Navigation speech locale/voice family. */
    var navVoiceLocale: String
        get() = sp.getString(K_NAV_VOICE_LOCALE, "en-IN")?.takeIf { it in setOf("en-IN", "en-GB", "en-US") } ?: "en-IN"
        set(v) = sp.edit().putString(K_NAV_VOICE_LOCALE, v.takeIf { it in setOf("en-IN", "en-GB", "en-US") } ?: "en-IN").apply()

    /** Speak turn-by-turn voice instructions during in-app 3D navigation. */
    var navVoice: Boolean
        get() = voiceMode != VOICE_MUTE
        set(v) {
            voiceMode = if (v) {
                if (voiceMode == VOICE_MUTE) VOICE_ALL else voiceMode
            } else {
                VOICE_MUTE
            }
        }

    /** Show compact music playback bar on Maps & Ride screens. */
    var showMusicBar: Boolean
        get() = sp.getBoolean(K_SHOW_MUSIC_BAR, true)
        set(v) = sp.edit().putBoolean(K_SHOW_MUSIC_BAR, v).apply()

    /** Show simulated cars and bikes on the 3D map. */
    var showMapVehicles: Boolean
        get() = sp.getBoolean("show_map_vehicles", true)
        set(v) = sp.edit().putBoolean("show_map_vehicles", v).apply()

    /** Maps travel mode: [TRAVEL_BIKE] (0), [TRAVEL_CAR] (1), [TRAVEL_WALK] (2). */
    var travelMode: Int
        get() = sp.getInt(K_TRAVEL_MODE, TRAVEL_BIKE).coerceIn(TRAVEL_BIKE, TRAVEL_WALK)
        set(v) = sp.edit().putInt(K_TRAVEL_MODE, v.coerceIn(TRAVEL_BIKE, TRAVEL_WALK)).apply()

    /** Remembers whether user stayed in 3D API Map mode across tab switches / restarts. */
    var mapsView3d: Boolean
        get() = sp.getBoolean(K_MAPS_VIEW_3D, false)
        set(v) = sp.edit().putBoolean(K_MAPS_VIEW_3D, v).apply()

    /** Saved 3D active route & turn-by-turn navigation JSON for state restoration. */
    var activeNavJson: String
        get() = sp.getString(K_ACTIVE_NAV_JSON, "") ?: ""
        set(v) = sp.edit().putString(K_ACTIVE_NAV_JSON, v).apply()

    /** Last time in-app navigation was known to be running; a saved session this old is not resumed. */
    var navAliveAtMs: Long
        get() = sp.getLong(K_NAV_ALIVE_AT, 0L)
        set(v) = sp.edit().putLong(K_NAV_ALIVE_AT, v).apply()

    /** Clusters this phone has already said hello to (decides 'F' vs 'R'). */
    fun isFirstPairing(clusterName: String): Boolean =
        !(sp.getStringSet(K_SEEN, emptySet()) ?: emptySet()).contains(clusterName)

    fun markPaired(clusterName: String) {
        val set = HashSet(sp.getStringSet(K_SEEN, emptySet()) ?: emptySet())
        if (set.add(clusterName)) sp.edit().putStringSet(K_SEEN, set).apply()
    }

    companion object {
        /** Choices for how long a greeting or alert stays on the dash, in seconds. */
        val MESSAGE_SECONDS = listOf(3, 5, 10, 15)

        private const val K_ADDR = "cluster_address"
        private const val K_NAME = "cluster_name"
        private const val K_RIDER = "rider_name"
        private const val K_LHT = "left_hand_traffic"
        private const val K_SPEED = "speed_alert_kmh"
        private const val K_AUTO = "auto_connect"
        private const val K_SEEN = "seen_clusters"
        private const val K_BOOT = "start_on_boot"
        private const val K_MARKS = "icon_marks"
        private const val K_CODE_MARKS = "code_marks"
        private const val K_CALLS = "call_alerts"
        private const val K_BIKE = "last_bike"
        private const val K_TRIPS = "record_trips"
        private const val K_TRIPS_SHORT = "skip_short_trips"
        private const val K_TRIPS_PLACES = "trip_places"
        private const val K_TRIP_ACTIVE = "active_trip"
        private const val K_ROUTE_STATE = "route_state"
        private const val K_RESTORED_NOTE = "restored_note"
        const val K_CONTACTS_DENIALS = "contacts_denials"
        private const val K_BIKE_AT = "last_bike_at"
        private const val K_UPDATE_AUTO = "update_check_on_launch"
        private const val K_THEME = "theme"
        private const val K_SPLASH = "startup_animation"
        private const val K_SKIP_BIZ_SMS = "skip_business_sms"
        private const val K_MISSED_SAVED_ONLY = "missed_saved_only"
        private const val K_PARKED_ALERTS = "parked_alerts"
        private const val K_PARKED_MESSAGES = "parked_messages"
        private const val K_MESSAGES_SAVED_ONLY = "messages_saved_only"
        private const val K_GREETING = "startup_greeting"

        const val THEME_SYSTEM = 0
        const val THEME_LIGHT = 1
        const val THEME_DARK = 2
        const val THEME_AMOLED = 3
        const val THEME_NORDIC = 4
        const val THEME_CRIMSON = 5
        const val THEME_FOREST = 6
        const val THEME_PAPER = 7
        const val THEME_NEUMORPHIC = 8
        const val THEME_GLASSMORPHIC = 9
        const val THEME_SKEUOMORPHIC = 10
        const val THEME_POLYMORPHIC = 11
        const val THEME_Y2K_FUTURISM = 12
        const val THEME_K_DESIGN = 13
        const val THEME_HALFTONE = 14
        const val THEME_HYPERBLOOM = 15
        const val THEME_NEO_SWISS = 16
        const val THEME_SODA_POP = 17
        const val THEME_WIZARD_CASTLE = 18
        const val THEME_WEB_SLINGER = 19
        const val THEME_MECH_ARMOR = 20
        const val THEME_NEON_CLAW = 21
        const val THEME_AERO_CHARGE = 22
        const val THEME_FLAT_UI = 23
        const val THEME_MINIMAL_UI = 24
        const val THEME_CLAYMORPHISM = 25
        const val THEME_NEUBRUTALISM = 26
        const val THEME_MAKING_IT_MOVE = 27
        private const val K_ACCENT = "accent"
        private const val K_AVATAR = "avatar"
        private const val K_FUEL_TANK = "fuel_tank"
        private const val K_ENGINE_WARM = "engine_warm_c"
        private const val K_ENGINE_HOT = "engine_hot_c"
        private const val K_ENGINE_BAR_MODE = "engine_bar_mode"
        private const val K_SCOOTER_VOLTS = "scooter_battery_volts"
        const val K_MAPS_API_KEY = "maps_api_key"
        const val K_MAPS_API_KEYS = "maps_api_keys"
        const val K_MAPS_API_KEY_INDEX = "maps_api_key_index"
        const val K_MAPS_KEY_EXHAUSTED = "maps_key_exhausted"
        private const val K_MAPS_DAILY_LIMIT = "maps_daily_limit"
        private const val K_MAPS_API_DATE = "maps_api_date"
        private const val K_MAPS_API_COUNT = "maps_api_count"
        private const val K_ALERT_WARM = "alert_warmed_up_dash"
        private const val K_ALERT_HOT = "alert_overheat_dash"
        private const val K_GREETING_SECS = "greeting_seconds"
        private const val K_TRIPS_ROUTE = "trips_route"
        private const val K_ROUTE_COLOURS = "route_colours"
        private const val K_SHARE_BG = "share_background"
        private const val K_REJECT = "reject_unknown"
        const val K_BACKUP_URI = "backup_uri"
        private const val K_STOP_LABELS = "stop_labels_recent"
        const val K_BACKUP_FOLDER = "backup_folder"
        const val K_BACKUP_LAST = "backup_last"
        const val K_BACKUP_LAST_SIZE = "backup_last_size"
        const val K_BACKUP_AFTER_TRIP = "backup_after_trip"
        private const val K_REJECT_ALWAYS = "reject_unknown_always"
        private const val K_REJECT_REPEAT = "reject_unknown_repeat"
        private const val K_REJECT_DASH = "reject_unknown_dash"
        private const val K_AUTO_REPLY = "auto_reply"
        private const val K_PARKED = "parked_spot"
        private const val K_RECAP_DISMISSED = "recap_dismissed"
        private const val K_AUTO_REPLY_TEXT = "auto_reply_text"
        private const val K_AUTO_REPLY_CONTACTS = "auto_reply_contacts_only"
        private const val K_AUTO_REPLY_EVERY = "auto_reply_every_min"
        const val DEFAULT_AUTO_REPLY = "Riding right now, I'll get back to you once I stop."
        /** Choices for [autoReplyEveryMin]; 0 is once per ride. */
        val AUTO_REPLY_EVERY = listOf(15, 30, 0)
        private const val K_SHARE_LINE = "share_line"
        const val ROUTE_SPEED = 0
        const val ROUTE_ENGINE = 1
        const val ROUTE_PLAIN = 2
        const val ROUTE_ROADSENSE = 3
        private const val K_MAINT_EARLY = "maint_early_km"
        private const val K_ALERT_WARM_SECS = "alert_warmed_up_seconds"
        private const val K_ALERT_HOT_SECS = "alert_overheat_seconds"
        private const val K_FUEL_RESERVE = "fuel_reserve"
        private const val K_FUEL_ASK = "fuel_ask_at_refill"
        private const val K_FUEL_LOW = "fuel_low_range_km"
        private const val K_MSGS = "message_alerts"
        private const val K_NAV_VOICE = "nav_voice"
        private const val K_VOICE_MODE = "nav_voice_mode"
        private const val K_NAV_VOICE_VOLUME = "nav_voice_volume"
        private const val K_NAV_VOICE_LOCALE = "nav_voice_locale"
        const val VOICE_MUTE = 0
        const val VOICE_ALERTS = 1
        const val VOICE_ALL = 2
        const val VOICE_CONCISE = 3
        private const val K_SHOW_MUSIC_BAR = "show_music_bar"
        private const val K_TRAVEL_MODE = "maps_travel_mode"
        private const val K_MAPS_VIEW_3D = "maps_view_3d"
        private const val K_ACTIVE_NAV_JSON = "maps_active_nav"
        private const val K_NAV_ALIVE_AT = "maps_nav_alive_at"
        private const val K_RIDING_VIEW = "maps_riding_view"
        const val TRAVEL_BIKE = 0
        const val TRAVEL_CAR = 1
        const val TRAVEL_WALK = 2
    }

    /** Simplified, high-contrast Riding view with tucked-away controls and a large re-centre button. */
    var ridingView: Boolean
        get() = sp.getBoolean(K_RIDING_VIEW, false)
        set(v) = sp.edit().putBoolean(K_RIDING_VIEW, v).apply()

    var ridingRememberChoice: Boolean
        get() = sp.getBoolean("maps_riding_remember", false)
        set(v) = sp.edit().putBoolean("maps_riding_remember", v).apply()

    var ridingHideSheet: Boolean
        get() = sp.getBoolean("maps_riding_hide_sheet", true)
        set(v) = sp.edit().putBoolean("maps_riding_hide_sheet", v).apply()

    var ridingHideSideControls: Boolean
        get() = sp.getBoolean("maps_riding_hide_side", true)
        set(v) = sp.edit().putBoolean("maps_riding_hide_side", v).apply()

    var ridingHideMusic: Boolean
        get() = sp.getBoolean("maps_riding_hide_music", true)
        set(v) = sp.edit().putBoolean("maps_riding_hide_music", v).apply()

    var ridingHideBanners: Boolean
        get() = sp.getBoolean("maps_riding_hide_banners", true)
        set(v) = sp.edit().putBoolean("maps_riding_hide_banners", v).apply()

    var launchCanvasItemsJson: String
        get() = sp.getString("launch_canvas_items_json", "") ?: ""
        set(v) = sp.edit().putString("launch_canvas_items_json", v).apply()


}
