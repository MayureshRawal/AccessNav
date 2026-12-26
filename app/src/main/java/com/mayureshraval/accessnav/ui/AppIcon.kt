package com.mayureshraval.accessnav.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import kotlin.math.pow

/** Switches the launcher entry point to a palette-coloured adaptive icon. */
object AppIcon {
    private val variants = listOf(
        Triple("Blue", 0xFF2563EB.toInt(), "ui.IconBlue"),
        Triple("Green", 0xFF16A34A.toInt(), "ui.IconGreen"),
        Triple("Red", 0xFFDC2626.toInt(), "ui.IconRed"),
        Triple("Purple", 0xFF9333EA.toInt(), "ui.IconPurple"),
        Triple("Amber", 0xFFD97706.toInt(), "ui.IconAmber"),
        Triple("Cyan", 0xFF0891B2.toInt(), "ui.IconCyan"),
    )

    fun apply(context: Context, preference: String, accent: Int) {
        val selected = variants.firstOrNull { it.first.equals(preference, true) }
            ?: variants.minBy { (_, color, _) -> distance(color, accent) }
        val pm = context.packageManager
        variants.forEach { (name, _, className) ->
            val component = ComponentName(context, context.packageName + "." + className)
            val state = if (name == selected.first) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            runCatching {
                if (pm.getComponentEnabledSetting(component) != state) {
                    pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
                }
            }
        }
    }

    private fun distance(a: Int, b: Int): Double {
        val dr = android.graphics.Color.red(a) - android.graphics.Color.red(b)
        val dg = android.graphics.Color.green(a) - android.graphics.Color.green(b)
        val db = android.graphics.Color.blue(a) - android.graphics.Color.blue(b)
        return dr.toDouble().pow(2) + dg.toDouble().pow(2) + db.toDouble().pow(2)
    }
}
