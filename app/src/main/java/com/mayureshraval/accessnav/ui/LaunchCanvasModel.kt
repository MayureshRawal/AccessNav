package com.mayureshraval.accessnav.ui

import android.graphics.Color
import android.graphics.Typeface
import com.mayureshraval.accessnav.util.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class CanvasItemKind {
    TEXT,
    BUTTON,
    IMAGE;

    companion object {
        fun fromName(name: String?): CanvasItemKind =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: TEXT
    }
}

/** One movable, stylable layer inside the PixelLab-style Launch Canvas Design Studio. */
data class CanvasItem(
    val id: String = UUID.randomUUID().toString(),
    val kind: CanvasItemKind = CanvasItemKind.TEXT,
    val text: String = "Text",
    val imageUri: String? = null,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val scale: Float = 1f,
    val font: String = "global",
    val customFontPath: String? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val shadow: Boolean = true,
    val shadowRadius: Float = 5f,
    val color: Int = Color.WHITE,
    val bgColor: Int = 0xCC171D1A.toInt(),
    val outline: Boolean = true,
    val widthDp: Float = 0f,
    val heightDp: Float = 0f,
    val radiusDp: Float = -1f,
    val borderRadiusDp: Float = -1f,
    val borderWidth: Float = 1f,
    val borderColor: Int = 0xEFFFFFFF.toInt(),
    val opacity: Float = 1f,
    val surfaceOpacity: Float = -1f,
    val surfaceTextureUri: String? = null,
    val surfaceShadowDepth: Float = 0f,
    val groupName: String = "",
    val textEffect: String = "shadow",
    val paddingDp: Float = 0f,
    val paddingVerticalDp: Float = -1f,
    val paddingHorizontalDp: Float = -1f,
    val visible: Boolean = true,
    val uppercase: Boolean = false,
    val textAlign: String = "center",
    val underline: Boolean = false,
    val textTextureUri: String? = null,
    val textSp: Float = 0f,
    val rotation: Float = 0f,
    val locked: Boolean = false,
    val gradient: Boolean = false,
    val gradientColor: Int = 0xFF19D66B.toInt(),
    val gradientDirection: String = "right",
    val fillMode: String = "wipe",
    val fillDirection: String = "right",
    val fillColor: Int? = null,
    val fillColorEnd: Int? = null,
    val fillDurationMs: Int = 3000,
    val imageFit: String = "fit",
    val letterSpacing: Float = -1f,
    val shadowColor: Int = 0xCC000000.toInt(),
    val shadowX: Float = 0f,
    val shadowY: Float = 2f,
) {
    fun shortLabel(index: Int): String = when (kind) {
        CanvasItemKind.TEXT -> text.trim().take(12).ifBlank { "Text ${index + 1}" }
        CanvasItemKind.BUTTON -> "Btn: ${text.trim().take(8).ifBlank { "${index + 1}" }}"
        CanvasItemKind.IMAGE -> "Image ${index + 1}"
    }
}

/** Serialization, migration from legacy launch prefs, font helper, and wallpaper palette generator. */
object LaunchCanvasModel {

    val FONT_OPTIONS = listOf(
        "global" to "App font",
        "system" to "System Sans",
        "rounded" to "Rounded",
        "serif" to "Classic Serif",
        "mono" to "Monospace",
        "condensed" to "Condensed",
    )

    fun load(prefs: Prefs): MutableList<CanvasItem> {
        val raw = prefs.launchCanvasItemsJson
        if (raw.isNotBlank()) {
            val parsed = decode(raw)
            if (runCatching { JSONArray(raw) }.isSuccess) return parsed
        }
        return seedFromLegacy(prefs)
    }

    fun save(prefs: Prefs, items: List<CanvasItem>) {
        prefs.launchCanvasItemsJson = encode(items)
    }

    fun seedFromLegacy(prefs: Prefs): MutableList<CanvasItem> {
        val list = ArrayList<CanvasItem>()
        if (prefs.launchTitle.isNotBlank()) {
            list += CanvasItem(
                id = "legacy_title",
                kind = CanvasItemKind.TEXT,
                text = prefs.launchTitle,
                x = prefs.launchTitleX,
                y = prefs.launchTitleY,
                scale = (prefs.launchTitleSize / 24f) * prefs.launchTitleScale,
                font = prefs.launchFont,
                bold = true,
                italic = false,
                shadow = true,
                shadowRadius = 5f,
                color = prefs.launchTextColor,
            )
        }
        if (prefs.launchSubtitle.isNotBlank()) {
            list += CanvasItem(
                id = "legacy_subtitle",
                kind = CanvasItemKind.TEXT,
                text = prefs.launchSubtitle,
                x = prefs.launchSubtitleX,
                y = prefs.launchSubtitleY,
                scale = 0.62f * prefs.launchSubtitleScale,
                font = prefs.launchFont,
                bold = false,
                italic = false,
                shadow = true,
                shadowRadius = 4f,
                color = prefs.launchTextColor,
            )
        }
        list += CanvasItem(
            id = "legacy_button",
            kind = CanvasItemKind.BUTTON,
            text = prefs.launchButtonText,
            x = prefs.launchButtonX,
            y = prefs.launchButtonY,
            scale = prefs.launchButtonScale,
            font = prefs.launchFont,
            bold = true,
            italic = false,
            shadow = true,
            shadowRadius = 3f,
            color = prefs.launchButtonTextColor,
            bgColor = prefs.launchButtonColor,
            outline = prefs.launchButtonOutline,
        )
        return list
    }

    fun fontOptions(prefs: Prefs): List<Pair<String, String>> {
        val list = ArrayList(FONT_OPTIONS)
        val path = prefs.launchCustomFontPath
        if (!path.isNullOrBlank() && File(path).exists()) {
            list += "custom" to "Imported Custom"
        }
        return list
    }

    fun resolveTypeface(prefs: Prefs, item: CanvasItem, appTypeface: (Int) -> Typeface): Typeface? {
        val style = when {
            item.bold && item.italic -> Typeface.BOLD_ITALIC
            item.bold -> Typeface.BOLD
            item.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val importedPath = (item.customFontPath ?: prefs.launchCustomFontPath)?.takeIf { File(it).exists() }
        val useImported = importedPath != null && (item.font == "custom" || (item.font == "global" && prefs.launchFont == "custom"))
        return when {
            useImported -> runCatching {
                val base = Typeface.createFromFile(importedPath!!)
                Typeface.create(base, style)
            }.getOrNull()
            item.font == "system" -> Typeface.create("sans-serif", style)
            item.font == "rounded" -> Typeface.create("sans-serif-rounded", style)
            item.font == "serif" -> Typeface.create("serif", style)
            item.font == "mono" -> Typeface.create("monospace", style)
            item.font == "condensed" -> Typeface.create("sans-serif-condensed", style)
            item.font == "global" && prefs.launchFont != "global" && prefs.launchFont != "custom" ->
                resolveTypeface(prefs, item.copy(font = prefs.launchFont), appTypeface)
            else -> appTypeface(style)
        }
    }

    /** Generates harmonious colour swatches directly from the active wallpaper palette + crisp neutrals. */
    fun wallpaperPalette(prefs: Prefs): List<Pair<String, Int>> {
        val out = LinkedHashMap<Int, String>()
        val extracted = prefs.customThemeColors.orEmpty()
            .split(",")
            .mapNotNull { it.trim().toLongOrNull(16)?.toInt() }
        if (prefs.customThemeSecondary != 0) out[prefs.customThemeSecondary] = "Wallpaper Accent"
        extracted.forEachIndexed { idx, color ->
            out.putIfAbsent(color, "Wallpaper ${idx + 1}")
            out.putIfAbsent(lighten(color, 0.35f), "Wallpaper ${idx + 1} Light")
            out.putIfAbsent(darken(color, 0.35f), "Wallpaper ${idx + 1} Dark")
        }
        out.putIfAbsent(Color.WHITE, "White")
        out.putIfAbsent(Color.BLACK, "Black")
        out.putIfAbsent(0xFFFFD166.toInt(), "Gold")
        out.putIfAbsent(0xFF64C7FF.toInt(), "Sky Blue")
        out.putIfAbsent(0xFF8BE28B.toInt(), "Mint")
        out.putIfAbsent(0xFFFF6B8A.toInt(), "Coral Pink")
        return out.entries.map { (color, name) -> name to color }
    }

    private fun lighten(c: Int, amount: Float): Int = Color.argb(
        255,
        (Color.red(c) + (255 - Color.red(c)) * amount).toInt().coerceIn(0, 255),
        (Color.green(c) + (255 - Color.green(c)) * amount).toInt().coerceIn(0, 255),
        (Color.blue(c) + (255 - Color.blue(c)) * amount).toInt().coerceIn(0, 255),
    )

    private fun darken(c: Int, amount: Float): Int = Color.argb(
        255,
        (Color.red(c) * (1f - amount)).toInt().coerceIn(0, 255),
        (Color.green(c) * (1f - amount)).toInt().coerceIn(0, 255),
        (Color.blue(c) * (1f - amount)).toInt().coerceIn(0, 255),
    )

    fun encode(items: List<CanvasItem>): String {
        val arr = JSONArray()
        items.forEach { it ->
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("kind", it.kind.name)
                put("text", it.text)
                it.imageUri?.let { uri -> put("img", uri) }
                put("x", it.x.toDouble())
                put("y", it.y.toDouble())
                put("scale", it.scale.toDouble())
                put("font", it.font)
                it.customFontPath?.let { path -> put("customFontPath", path) }
                put("bold", it.bold)
                put("italic", it.italic)
                put("shadow", it.shadow)
                put("shR", it.shadowRadius.toDouble())
                put("color", it.color)
                put("bg", it.bgColor)
                put("outline", it.outline)
                put("widthDp", it.widthDp.toDouble())
                put("heightDp", it.heightDp.toDouble())
                put("radiusDp", it.radiusDp.toDouble())
                put("borderRadiusDp", it.borderRadiusDp.toDouble())
                put("borderWidth", it.borderWidth.toDouble())
                put("borderColor", it.borderColor)
                put("opacity", it.opacity.toDouble())
                put("surfaceOpacity", it.surfaceOpacity.toDouble())
                it.surfaceTextureUri?.let { uri -> put("surfaceTextureUri", uri) }
                put("surfaceShadowDepth", it.surfaceShadowDepth.toDouble())
                put("groupName", it.groupName)
                put("textEffect", it.textEffect)
                put("paddingDp", it.paddingDp.toDouble())
                put("paddingVerticalDp", it.paddingVerticalDp.toDouble())
                put("paddingHorizontalDp", it.paddingHorizontalDp.toDouble())
                put("visible", it.visible)
                put("uppercase", it.uppercase)
                put("textAlign", it.textAlign)
                put("underline", it.underline)
                it.textTextureUri?.let { uri -> put("textTextureUri", uri) }
                put("textSp", it.textSp.toDouble())
                put("rotation", it.rotation.toDouble())
                put("locked", it.locked)
                put("gradient", it.gradient)
                put("gradientColor", it.gradientColor)
                put("gradientDirection", it.gradientDirection)
                put("fillMode", it.fillMode)
                put("fillDirection", it.fillDirection)
                put("fillColor", it.fillColor)
                put("fillColorEnd", it.fillColorEnd)
                put("fillDurationMs", it.fillDurationMs)
                put("imageFit", it.imageFit)
                put("letterSpacing", it.letterSpacing.toDouble())
                put("shadowColor", it.shadowColor)
                put("shadowX", it.shadowX.toDouble())
                put("shadowY", it.shadowY.toDouble())
            })
        }
        return arr.toString()
    }

    fun decode(raw: String): MutableList<CanvasItem> = runCatching {
        val arr = JSONArray(raw)
        val out = ArrayList<CanvasItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out += CanvasItem(
                id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                kind = CanvasItemKind.fromName(o.optString("kind")),
                text = o.optString("text"),
                imageUri = o.optString("img").takeIf { it.isNotBlank() },
                x = o.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f),
                y = o.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f),
                scale = o.optDouble("scale", 1.0).toFloat().coerceIn(0.3f, 3.5f),
                font = o.optString("font", "global"),
                customFontPath = o.optString("customFontPath").takeIf { it.isNotBlank() },
                bold = o.optBoolean("bold", false),
                italic = o.optBoolean("italic", false),
                shadow = o.optBoolean("shadow", true),
                shadowRadius = o.optDouble("shR", 5.0).toFloat().coerceIn(0f, 24f),
                color = o.optInt("color", Color.WHITE),
                bgColor = o.optInt("bg", 0xCC171D1A.toInt()),
                outline = o.optBoolean("outline", true),
                widthDp = o.optDouble("widthDp", 0.0).toFloat().coerceIn(0f, 600f),
                heightDp = o.optDouble("heightDp", 0.0).toFloat().coerceIn(0f, 600f),
                radiusDp = o.optDouble("radiusDp", -1.0).toFloat().coerceIn(-1f, 150f),
                borderRadiusDp = o.optDouble("borderRadiusDp", -1.0).toFloat().coerceIn(-1f, 150f),
                borderWidth = o.optDouble("borderWidth", 1.0).toFloat().coerceIn(0f, 20f),
                borderColor = o.optInt("borderColor", 0xEFFFFFFF.toInt()),
                opacity = o.optDouble("opacity", 1.0).toFloat().coerceIn(0.05f, 1f),
                surfaceOpacity = o.optDouble("surfaceOpacity", -1.0).toFloat().coerceIn(-1f, 1f),
                surfaceTextureUri = o.optString("surfaceTextureUri").takeIf { it.isNotBlank() },
                surfaceShadowDepth = o.optDouble("surfaceShadowDepth", 0.0).toFloat().coerceIn(0f, 24f),
                groupName = o.optString("groupName").takeIf { it in listOf("A", "B", "C") }.orEmpty(),
                textEffect = o.optString("textEffect", "shadow").takeIf { it in listOf("shadow", "glow", "none") } ?: "shadow",
                paddingDp = o.optDouble("paddingDp", 0.0).toFloat().coerceIn(0f, 64f),
                paddingVerticalDp = o.optDouble("paddingVerticalDp", -1.0).toFloat().coerceIn(-1f, 64f),
                paddingHorizontalDp = o.optDouble("paddingHorizontalDp", -1.0).toFloat().coerceIn(-1f, 64f),
                visible = o.optBoolean("visible", true),
                uppercase = o.optBoolean("uppercase", false),
                textAlign = o.optString("textAlign", "center"),
                underline = o.optBoolean("underline", false),
                textTextureUri = o.optString("textTextureUri").takeIf { it.isNotBlank() },
                textSp = o.optDouble("textSp", 0.0).toFloat().coerceIn(0f, 100f),
                rotation = o.optDouble("rotation", 0.0).toFloat().coerceIn(-180f, 180f),
                locked = o.optBoolean("locked", false),
                gradient = o.optBoolean("gradient", false),
                gradientColor = o.optInt("gradientColor", 0xFF19D66B.toInt()),
                gradientDirection = o.optString("gradientDirection", "right"),
                fillMode = o.optString("fillMode", "wipe"),
                fillDirection = o.optString("fillDirection", "right"),
                fillColor = if (o.has("fillColor") && !o.isNull("fillColor")) o.optInt("fillColor") else null,
                fillColorEnd = if (o.has("fillColorEnd") && !o.isNull("fillColorEnd")) o.optInt("fillColorEnd") else null,
                fillDurationMs = o.optInt("fillDurationMs", 3000).coerceIn(500, 3000),
                imageFit = o.optString("imageFit", "fit"),
                letterSpacing = o.optDouble("letterSpacing", -1.0).toFloat().coerceIn(-1f, 0.4f),
                shadowColor = o.optInt("shadowColor", 0xCC000000.toInt()),
                shadowX = o.optDouble("shadowX", 0.0).toFloat().coerceIn(-24f, 24f),
                shadowY = o.optDouble("shadowY", 2.0).toFloat().coerceIn(-24f, 24f),
            )
        }
        out
    }.getOrDefault(mutableListOf())
}
