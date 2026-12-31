package com.mayureshraval.accessnav.ui

import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import java.util.Locale

/** Locate only a public label in an opened screen, never invoke a setting's click listener. */
internal object SettingsSearchFocus {
    private val separators = Regex("[^a-z0-9]+")
    private fun normalized(value: String): String =
        value.lowercase(Locale.ROOT).split(separators).filter { it.isNotBlank() }.joinToString(" ")

    fun reveal(root: View?, anchors: String?) {
        if (root == null || anchors.isNullOrBlank()) return
        val wanted = anchors.split('|').map(::normalized).filter { it.isNotBlank() }
        if (wanted.isEmpty()) return
        fun find(): View? {
            val labels = ArrayList<Pair<View, String>>()
            fun walk(view: View) {
                if (view.visibility != View.VISIBLE) return
                // EditText can contain private user values; never inspect it.
                if (view !is EditText) {
                    if (view is TextView) view.text?.toString()?.let { labels.add(view to normalized(it)) }
                    view.contentDescription?.toString()?.let { labels.add(view to normalized(it)) }
                }
                if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
            }
            walk(root)
            for (label in wanted) {
                labels.firstOrNull { (_, text) -> text == label }?.let { return it.first }
                // Handles value suffixes (e.g. "Font style · System") without fuzzy matching.
                labels.firstOrNull { (_, text) -> text.startsWith("$label ") }?.let { return it.first }
            }
            return null
        }
        fun locate(attempt: Int) {
            if (!root.isAttachedToWindow) return
            val target = find()
            if (target == null || target.width == 0 || target.height == 0) {
                if (attempt < 2) root.postDelayed({ locate(attempt + 1) }, 160L)
                return
            }
            val rect = Rect(0, 0, target.width, target.height)
            target.requestRectangleOnScreen(rect, true)
            // A short, non-interactive outline; never replace a theme background or focus a text input.
            val d = target.resources.displayMetrics.density
            val outline = GradientDrawable().apply {
                setColor(android.graphics.Color.TRANSPARENT)
                setStroke((2 * d).toInt().coerceAtLeast(1), Palette.ACCENT)
                cornerRadius = 5 * d
                setBounds(rect)
            }
            target.overlay.add(outline)
            target.postDelayed({ target.overlay.remove(outline) }, 1800L)
        }
        root.post { locate(0) }
    }
}
