package com.mayureshraval.accessnav.ui

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

object Emergency {
    fun button(host: MainActivity, action: () -> Unit) = TextView(host).apply {
        text = "!"
        textSize = 26f
        gravity = Gravity.CENTER
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(Color.WHITE)
        background = host.ui.rounded(0xffc52232.toInt(), 24)
        contentDescription = "Emergency assistance"
        setOnClickListener { action() }
    }

    fun show(host: MainActivity) {
        val ui = host.ui
        val prefs = host.getSharedPreferences("local_rsa", Context.MODE_PRIVATE)
        val name = prefs.getString("provider", "").orEmpty()
        val phone = prefs.getString("phone", "").orEmpty()
        val notes = prefs.getString("notes", "").orEmpty()
        val insurance = com.mayureshraval.accessnav.papers.PaperStore.get(host, 2)
        val model = com.mayureshraval.accessnav.protocol.ClusterModels.fromBleName(host.prefs.clusterName).displayName
        var sheet: android.app.Dialog? = null
        fun row(title: String, subtitle: String?, icon: String, action: String, click: () -> Unit) =
            ui.row(title, subtitle, leading = ui.text(icon, 18f, Palette.TEXT_SOFT),
                trailing = ui.text(action, 13f, Palette.ACCENT_SOFT, Ui.Weight.BOLD)).apply {
                minimumHeight = ui.dp(64)
                isFocusable = true
                contentDescription = listOfNotNull(title, subtitle, action).joinToString(", ")
                setOnClickListener { click() }
            }

        fun call(title: String, number: String, icon: String) = row(title, number, icon, "Dial") {
            val uri = Uri.fromParts("tel", number.replace(" ", ""), null)
            try {
                host.startActivity(Intent(Intent.ACTION_DIAL, uri))
            } catch (_: android.content.ActivityNotFoundException) {
                host.toast("No dialler available · $number")
            }
        }

        val contacts = mutableListOf(
            call("Police / Emergency services", "112", "⚠"),
            call("Ambulance", "108", "✚"),
            call("ICICI Lombard assistance", "1800 2666", "⚒"),
        )
        if (phone.isNotBlank()) contacts += call(name.ifBlank { "Alternate roadside contact" }, phone, "☎")

        val actions = mutableListOf<android.view.View>()
        if (insurance != null && (insurance.pages.isNotEmpty() || insurance.expires != null)) {
            val expiry = insurance.expires?.let {
                java.time.LocalDate.ofEpochDay(it).format(
                    java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.getDefault()))
            }
            val summary = expiry?.let { "Expiry $it" } ?: "Saved on this phone"
            if (insurance.pages.isNotEmpty()) {
                actions += row("Insurance policy", summary, "▤", "View") {
                    PaperViewer(host, insurance.pages.map { insurance.name to it }).show()
                }
            } else actions += ui.row("Insurance policy", summary)
        }
        lateinit var copy: LinearLayout
        copy = row("Copy current GPS location", null, "⌖", "Copy") {
            if (!com.mayureshraval.accessnav.util.Places.hasForeground(host)) {
                host.requestMapLocation()
            } else {
                copy.isEnabled = false
                host.toast("Getting current location…")
                copyLocation(host) { copy.isEnabled = true }
            }
        }
        actions += copy
        actions += row("Edit roadside assistance", notes.takeIf(String::isNotBlank), "⚙", "Edit") {
            sheet?.dismiss()
            edit(host, prefs, name, phone, notes)
        }
        sheet = ui.sheet(
            ui.vstack(4,
                ui.text("Emergency assistance", 21f, Palette.TEXT, Ui.Weight.BOLD),
                ui.text(model, 13f, Palette.MUTED),
            ),
            ui.listCard(*contacts.toTypedArray()),
            ui.listCard(*actions.toTypedArray()),
            ui.button("Close", Ui.Btn.SECONDARY, 44) { sheet?.dismiss() },
        )
    }

    private fun edit(host: MainActivity, prefs: android.content.SharedPreferences, name: String, phone: String, notes: String) {
        val form = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(host.ui.dp(20), 0, host.ui.dp(20), 0)
        }
        fun field(label: String, value: String) = EditText(host).apply {
            hint = label
            setText(value)
            form.addView(this)
        }
        val provider = field("Provider or contact name", name)
        val contact = field("Phone", phone).apply { inputType = InputType.TYPE_CLASS_PHONE }
        val detail = field("Assistance notes", notes)
        AlertDialog.Builder(host, host.dialogTheme).setTitle("Roadside assistance · on this phone")
            .setView(form).setNegativeButton("Cancel") { _, _ -> show(host) }
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putString("provider", provider.text.toString().trim())
                    .putString("phone", contact.text.toString().trim())
                    .putString("notes", detail.text.toString().trim()).apply()
                show(host)
            }.show()
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun copyLocation(host: MainActivity, done: () -> Unit) {
        val manager = host.getSystemService(LocationManager::class.java) ?: run {
            done()
            host.toast("Location unavailable")
            return
        }
        val handler = Handler(Looper.getMainLooper())
        var complete = false
        lateinit var listener: LocationListener
        fun finish(location: android.location.Location?) {
            if (complete) return
            complete = true
            manager.removeUpdates(listener)
            done()
            if (location == null) host.toast("Couldn't get a current location")
            else {
                val link = java.lang.String.format(java.util.Locale.US,
                    "https://maps.google.com/?q=%.6f,%.6f", location.latitude, location.longitude)
                host.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Current location", link))
                host.toast("Location copied")
            }
        }
        listener = LocationListener {
            val age = android.os.SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos
            if (age in 0L..15_000_000_000L) finish(it)
        }
        runCatching {
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { manager.isProviderEnabled(it) }
            var registered = false
            for (provider in providers) {
                registered = runCatching {
                    manager.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                }.isSuccess || registered
            }
            if (registered) handler.postDelayed({ finish(null) }, 12_000L) else finish(null)
        }.onFailure { finish(null) }
    }
}
