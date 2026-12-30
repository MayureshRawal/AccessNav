package com.mayureshraval.accessnav.ui

import android.app.AlertDialog
import android.content.Context
import android.view.View
import android.widget.TextView

/** Keeps the platform dialog's accessibility, layout and button semantics. */
internal class ThemeDialogBuilder(context: Context, theme: Int = 0) : AlertDialog.Builder(context, theme) {
    override fun create(): AlertDialog = super.create().apply {
        if (ThemeDecor.design != null) {
            setOnShowListener {
                val ui = Ui(context)
                findViewById<View>(android.R.id.content)?.background =
                    ui.themedSurface(Palette.SHEET, 19, PanelRole.DIALOG)
                findViewById<TextView>(android.R.id.message)?.let {
                    it.typeface = ui.selectedTypeface(android.graphics.Typeface.NORMAL)
                }
                for (which in listOf(android.content.DialogInterface.BUTTON_POSITIVE,
                    android.content.DialogInterface.BUTTON_NEGATIVE, android.content.DialogInterface.BUTTON_NEUTRAL)) {
                    getButton(which)?.apply {
                        typeface = ui.selectedTypeface(android.graphics.Typeface.BOLD)
                        setTextColor(Palette.ACCENT_SOFT)
                    }
                }
            }
        }
    }
}
