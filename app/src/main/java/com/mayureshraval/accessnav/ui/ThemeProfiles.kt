package com.mayureshraval.accessnav.ui

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.mayureshraval.accessnav.util.Prefs
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Base64
import java.util.Date

/** Local profile library, independent of the full backup and the live texture cache. */
internal object ThemeProfiles {
    private val main = Handler(Looper.getMainLooper())
    private var busy = false

    private fun library(host: MainActivity) =
        ThemeProfileStore(File(host.filesDir, "studio_profiles"), StylePackCodec.MAX_DOCUMENT_BYTES)

    fun show(host: MainActivity) {
        val store = library(host)
        task(host, "Loading theme library…", { store.list() }) { entries ->
            val named = entries.filterNot { it.recovery }
            val recovery = entries.filter { it.recovery }
            val actions = mutableListOf("Save current look…")
            if (recovery.isNotEmpty()) actions.add("Recover previous look (${recovery.size})")
            actions.addAll(named.map { "${it.name}  ·  ${savedTime(it.savedAt)}" })
            AlertDialog.Builder(host).setTitle("Theme Profiles")
                .setItems(actions.toTypedArray()) { _, index ->
                    when {
                        index == 0 -> askName(host, "Save current look") { name -> save(host, name) }
                        recovery.isNotEmpty() && index == 1 -> showRecovery(host, recovery)
                        else -> preview(host, named[index - if (recovery.isNotEmpty()) 2 else 1])
                    }
                }
                .setNegativeButton("Close", null).show()
        }
    }

    private fun showRecovery(host: MainActivity, entries: List<ThemeProfileStore.Entry>) {
        AlertDialog.Builder(host).setTitle("Recover previous look")
            .setItems(entries.map { "${it.name}  ·  ${savedTime(it.savedAt)}" }.toTypedArray()) { _, index ->
                preview(host, entries[index])
            }.setNegativeButton("Back") { _, _ -> show(host) }.show()
    }

    private fun savedTime(at: Long) =
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at))

    private fun askName(host: MainActivity, title: String, initial: String = "", submit: (String) -> Unit) {
        val input = EditText(host).apply {
            setSingleLine(true)
            filters = arrayOf(InputFilter.LengthFilter(60))
            setText(initial)
            hint = "e.g. Night Ride"
            setSelection(text.length)
        }
        val holder = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(host.ui.dp(20), host.ui.dp(8), host.ui.dp(20), 0)
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        val dialog = AlertDialog.Builder(host)
            .setTitle(title).setView(holder).setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isEmpty()) { input.error = "Enter a name"; return@setOnClickListener }
                dialog.dismiss()
                submit(name)
            }
        }
        dialog.show()
    }

    private fun save(host: MainActivity, name: String, replacing: String? = null) {
        if (busy) { host.toast("Theme library is busy"); return }
        val snapshot = try {
            DesignStudio.flushActiveInspector()
            DesignStudio.stylePackSnapshot(host, host.prefs)
        } catch (e: Exception) { host.toast("Could not capture this look: ${message(e)}"); return }
        val app = host.applicationContext
        val store = library(host)
        task(host, "Saving look and artwork…", {
            store.saveNamed(name, DesignStudio.exportBundleJson(app, snapshot), replacing)
        }) {
            host.toast("Saved ${it.name}")
            show(host)
        }
    }

    private data class Preview(
        val base: String, val accent: String, val font: String,
        val elements: Int, val assets: Int, val legacyPositions: Int,
        val palette: List<Int>, val themeThumb: Int, val customArt: Bitmap?,
    )

    private fun previewData(raw: String): Preview {
        val root = JSONObject(raw)
        require(root.optString("format") == StylePackCodec.FORMAT && root.optInt("version") == StylePackCodec.VERSION) {
            "This look needs a newer version of AccessNav."
        }
        val art = root.getJSONObject("assets")
        val theme = VisualTheme.find(root.optInt("visualTheme"))
        val base = theme?.title ?: when (root.optInt("theme")) {
            Prefs.THEME_LIGHT -> "Light"
            Prefs.THEME_DARK -> "Dark"
            Prefs.THEME_AMOLED -> "AMOLED"
            Prefs.THEME_NORDIC -> "Nordic"
            Prefs.THEME_CRIMSON -> "Crimson"
            Prefs.THEME_FOREST -> "Forest"
            Prefs.THEME_PAPER -> "Paper"
            Prefs.THEME_NEUMORPHIC -> "Neumorphic"
            Prefs.THEME_GLASSMORPHIC -> "Glassmorphic"
            Prefs.THEME_SKEUOMORPHIC -> "Skeuomorphic"
            Prefs.THEME_POLYMORPHIC -> "Polymorphic"
            else -> "System"
        }
        val elements = root.optJSONObject("elements") ?: JSONObject()
        var overrides = 0
        var legacy = 0
        for (tab in elements.keys()) {
            val nodes = elements.getJSONObject(tab)
            overrides += nodes.length()
            for (id in nodes.keys()) if (id.matches(Regex("(0|bar)(\\.[0-9]+)*"))) legacy++
        }
        val swatches = listOf("themeBackground", "themeSecondary", "themeHighlight").map { root.optInt(it) }
            .filter { it != 0 }.ifEmpty { theme?.accent?.toList().orEmpty() }
        // Display a sampled thumbnail from bundled/embedded artwork, never an arbitrary path.
        val artId = root.optString("themeImage")
        val customArt = if (artId.startsWith("image-") && art.has(artId)) runCatching {
            val encoded = art.getString(artId)
            require(encoded.length <= ((StylePackCodec.MAX_ASSET_BYTES + 2L) / 3L) * 4)
            val bytes = Base64.getDecoder().decode(encoded)
            require(bytes.size <= StylePackCodec.MAX_ASSET_BYTES)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 480) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull() else null
        return Preview(base, root.optString("accent", "Auto"), root.optString("fontStyle", "system"),
            overrides, art.length(), legacy, swatches, theme?.thumbnail ?: 0, customArt)
    }

    private fun preview(host: MainActivity, entry: ThemeProfileStore.Entry) {
        val store = library(host)
        task(host, "Opening look preview…", { previewData(store.readPack(entry.id)) },
            onAbandoned = { it.customArt?.recycle() }) { info ->
            val body = LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(host.ui.dp(20), host.ui.dp(12), host.ui.dp(20), 0)
                if (info.customArt != null || info.themeThumb != 0) {
                    addView(ImageView(host).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        if (info.customArt != null) setImageBitmap(info.customArt)
                        else setImageResource(info.themeThumb)
                        contentDescription = "Theme artwork preview"
                    }, LinearLayout.LayoutParams(-1, host.ui.dp(140)))
                }
                if (info.palette.isNotEmpty()) {
                    addView(LinearLayout(host).apply {
                        orientation = LinearLayout.HORIZONTAL
                        for (color in info.palette) addView(android.view.View(host).apply {
                            setBackgroundColor(color)
                            contentDescription = "#%06X".format(color and 0xffffff)
                        }, LinearLayout.LayoutParams(0, host.ui.dp(24), 1f).apply { marginEnd = host.ui.dp(4) })
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = host.ui.dp(6) })
                }
                addView(TextView(host).apply {
                    text = buildString {
                        append("${info.base} · Accent: ${info.accent} · Font: ${info.font}\n")
                        append("${info.elements} element overrides · ${info.assets} embedded assets\n")
                        append("Saved ${savedTime(entry.savedAt)}\n\n")
                        append("Artwork and palette preview. Applying replaces the current look; a recovery snapshot will be saved first.")
                        if (info.legacyPositions > 0) append("\n\n${info.legacyPositions} older positional overrides are saved for review and may not be applied after layout changes.")
                    }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = host.ui.dp(10) })
            }
            AlertDialog.Builder(host).setTitle(entry.name).setView(body)
                .setPositiveButton(if (entry.recovery) "Restore look" else "Apply look") { _, _ -> apply(host, entry) }
                .setNegativeButton("Back") { _, _ -> show(host) }
                .setNeutralButton("Manage") { _, _ -> manage(host, entry) }.show()
        }
    }

    private fun manage(host: MainActivity, entry: ThemeProfileStore.Entry) {
        val choices = if (entry.recovery) arrayOf("Delete recovery snapshot")
            else arrayOf("Update with current look", "Rename", "Delete profile")
        AlertDialog.Builder(host).setTitle(entry.name).setItems(choices) { _, index ->
            if (!entry.recovery && index == 0) {
                AlertDialog.Builder(host).setMessage("Replace ${entry.name} with the current look and artwork?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Replace") { _, _ -> save(host, entry.name, entry.id) }.show()
            } else if (!entry.recovery && index == 1) {
                askName(host, "Rename profile", entry.name) { name ->
                    val store = library(host)
                    task(host, "Renaming profile…", { store.rename(entry.id, name) }) {
                        host.toast("Renamed to ${it.name}")
                        show(host)
                    }
                }
            } else {
                AlertDialog.Builder(host).setMessage("Delete ${entry.name}? Your active theme will not be changed.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        val store = library(host)
                        task(host, "Deleting snapshot…", { store.delete(entry.id) }) { show(host) }
                    }.show()
            }
        }.setNegativeButton("Back") { _, _ -> preview(host, entry) }.show()
    }

    private fun apply(host: MainActivity, entry: ThemeProfileStore.Entry) {
        val store = library(host)
        val app = host.applicationContext
        task(host, "Checking saved look…", { DesignStudio.prepareStylePack(app, store.readPack(entry.id)) },
            onAbandoned = { it.discard() }) { prepared ->
            withRecovery(host, "Before applying ${entry.name}", "Apply", { prepared.discard() }) {
                try {
                    val elements = prepared.root.optJSONObject("elements") ?: JSONObject()
                    val hasLegacy = elements.keys().asSequence().any { tab ->
                        elements.getJSONObject(tab).keys().asSequence().any { it.matches(Regex("(0|bar)(\\.[0-9]+)*")) }
                    }
                    DesignStudio.applyPreparedStylePack(host, host.prefs, prepared)
                    DesignStudio.editMode = false
                    host.toast(if (hasLegacy) "Look applied; review older positional overrides"
                        else if (entry.recovery) "Previous look restored" else "Applied ${entry.name}")
                    host.recreate()
                } catch (e: Exception) { prepared.discard(); host.toast("Could not apply look: ${message(e)}") }
            }
        }
    }

    /** A reset must not delete the only copy without an explicit second choice. */
    fun resetWithRecovery(host: MainActivity, reset: () -> Unit) =
        withRecovery(host, "Before theme factory reset", "Reset", {}, reset)

    /** Checkpoint the current look before importing a shared style pack too. */
    fun importWithRecovery(host: MainActivity, discard: () -> Unit, apply: () -> Unit) =
        withRecovery(host, "Before style pack import", "Import", discard, apply)

    private fun withRecovery(host: MainActivity, reason: String, action: String, abandon: () -> Unit, next: () -> Unit) {
        if (host.isFinishing || host.isDestroyed) { abandon(); return }
        if (busy) { abandon(); host.toast("Theme library is busy"); return }
        val snapshot = try {
            DesignStudio.flushActiveInspector()
            DesignStudio.stylePackSnapshot(host, host.prefs)
        } catch (e: Exception) { recoveryFailed(host, action, e, abandon, next); return }
        val app = host.applicationContext
        val store = library(host)
        task(host, "Saving recovery snapshot…", {
            store.saveRecovery(reason.take(60), DesignStudio.exportBundleJson(app, snapshot))
        }, onAbandoned = { abandon() }, onFailureAbandoned = abandon,
            onFailure = { recoveryFailed(host, action, it, abandon, next) }) {
            next()
        }
    }

    private fun recoveryFailed(host: MainActivity, action: String, error: Throwable, abandon: () -> Unit, next: () -> Unit) {
        if (host.isFinishing || host.isDestroyed) { abandon(); return }
        AlertDialog.Builder(host).setTitle("Recovery snapshot could not be saved")
            .setMessage("${message(error)}\n\nThe current look has not changed. Continuing without recovery may permanently remove customizations and artwork.")
            .setNegativeButton("Cancel") { _, _ -> abandon() }
            .setOnCancelListener { abandon() }
            .setPositiveButton("$action without recovery") { _, _ -> next() }.show()
    }

    private fun message(error: Throwable) = error.message?.take(180)?.ifBlank { "Unknown error" } ?: "Unknown error"

    private fun <T> task(
        host: MainActivity, title: String, worker: () -> T,
        onAbandoned: (T) -> Unit = {},
        onFailureAbandoned: () -> Unit = {},
        onFailure: (Throwable) -> Unit = { host.toast(message(it)) },
        onSuccess: (T) -> Unit,
    ) {
        if (busy || host.isFinishing || host.isDestroyed) return
        busy = true
        val row = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(host.ui.dp(20), host.ui.dp(12), host.ui.dp(20), host.ui.dp(12))
            addView(ProgressBar(host), LinearLayout.LayoutParams(host.ui.dp(28), host.ui.dp(28)))
            addView(TextView(host).apply { text = "Please wait…" },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = host.ui.dp(12) })
        }
        val progress = AlertDialog.Builder(host).setTitle(title).setView(row).setCancelable(false).show()
        Thread {
            val result = runCatching { worker() }
            main.post {
                busy = false
                progress.dismiss()
                if (host.isFinishing || host.isDestroyed) result.fold(onAbandoned) { onFailureAbandoned() }
                else result.fold(onSuccess, onFailure)
            }
        }.start()
    }
}
