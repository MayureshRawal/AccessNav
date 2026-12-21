package com.mayureshraval.accessnav.ui

import android.app.AlertDialog
import android.content.Context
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
        val prefs = host.getSharedPreferences("local_rsa", Context.MODE_PRIVATE)
        val name = prefs.getString("provider", "").orEmpty()
        val phone = prefs.getString("phone", "").orEmpty()
        val notes = prefs.getString("notes", "").orEmpty()
        val numbers = linkedMapOf("Police / Emergency" to "112", "Ambulance" to "108",
            "ICICI Lombard assistance" to "1800 2666")
        val choices = numbers.map { "${it.key} · ${it.value}" }.toMutableList()
        val phones = numbers.values.toMutableList()
        if (phone.isNotBlank()) {
            choices += "${name.ifBlank { "My RSA" }} · $phone"
            phones += phone
        }
        choices += "Edit roadside assistance details"
        AlertDialog.Builder(host, host.dialogTheme)
            .setTitle(if (notes.isBlank()) "Emergency" else "Emergency\n$notes")
            .setItems(choices.toTypedArray()) { _, index ->
                if (index < phones.size) {
                    val uri = Uri.fromParts("tel", phones[index].replace(" ", ""), null)
                    try {
                        host.startActivity(Intent(Intent.ACTION_DIAL, uri))
                    } catch (_: android.content.ActivityNotFoundException) {
                        host.toast("No dialler available · ${phones[index]}")
                    }
                } else {
                    val form = LinearLayout(host).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(host.ui.dp(20), 0, host.ui.dp(20), 0)
                    }
                    fun field(label: String, value: String) = EditText(host).apply {
                        hint = label
                        setText(value)
                        form.addView(this)
                    }
                    val provider = field("Provider", name)
                    val contact = field("Phone", phone).apply { inputType = InputType.TYPE_CLASS_PHONE }
                    val detail = field("Assistance notes", notes)
                    AlertDialog.Builder(host, host.dialogTheme).setTitle("Roadside assistance · on this phone")
                        .setView(form).setNegativeButton("Cancel", null)
                        .setPositiveButton("Save") { _, _ ->
                            prefs.edit().putString("provider", provider.text.toString().trim())
                                .putString("phone", contact.text.toString().trim())
                                .putString("notes", detail.text.toString().trim()).apply()
                            show(host)
                        }.show()
                }
            }.setNegativeButton("Close", null).show()
    }
}
