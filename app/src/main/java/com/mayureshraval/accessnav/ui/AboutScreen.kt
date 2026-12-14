package com.mayureshraval.accessnav.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.mayureshraval.accessnav.R
import com.mayureshraval.accessnav.update.Updater

/** About Mayuresh Nav and its developer, links to the project, and Support The Developer. */
class AboutScreen(host: MainActivity) : Screen(host) {

    override val view: View

    init {
        val back = ui.text("‹", 30f, Palette.TEXT).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Back to Settings"
            setPadding(ui.dp(4), 0, ui.dp(14), ui.dp(4))
            setOnClickListener { host.showTab(MainActivity.Tab.SETTINGS) }
        }
        val header = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(back)
            addView(ui.text("About & Support", 22f, Palette.TEXT, Ui.Weight.BOLD),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        view = host.page(
            header,
            aboutCard(),
            ui.listCard(
                linkRow(R.drawable.ic_code, "Source Code", "github.com/${Updater.REPO}", "https://github.com/${Updater.REPO}"),
                linkRow(R.drawable.ic_bug, "Releases", "github.com/${Updater.REPO}/releases", Updater.RELEASES_PAGE),
            ),
            ui.text("Unofficial, not affiliated with Suzuki", 12f, Palette.MUTED).apply { gravity = Gravity.CENTER },
        )
    }

    private fun aboutCard(): LinearLayout {
        val icon = android.widget.ImageView(ui.ctx).apply {
            setImageResource(R.drawable.ic_launcher)
            contentDescription = null
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, ui.dp(16).toFloat())
                }
            }
            clipToOutline = true
        }
        val iconRow = LinearLayout(ui.ctx).apply {
            gravity = Gravity.CENTER
            addView(icon, LinearLayout.LayoutParams(ui.dp(64), ui.dp(64)))
        }
        return ui.card(
            iconRow,
            ui.vstack(
                2,
                ui.text("Mayuresh Access ABS RC", 18f, Palette.TEXT, Ui.Weight.BOLD).apply { gravity = Gravity.CENTER },
                ui.text("v${host.versionName()} · Personal privacy-hardened build · MIT licence", 12f, Palette.MUTED).apply { gravity = Gravity.CENTER },
            ),
            ui.text(ABOUT_NOTE, 13f, Palette.TEXT_SOFT).apply { gravity = Gravity.CENTER },
            gapDp = 10,
            padDp = 18,
        )
    }

    private fun linkRow(icon: Int, title: String, subtitle: String, url: String): LinearLayout =
        ui.row(
            title, subtitle,
            trailing = ui.text("↗", 16f, Palette.MUTED),
            leading = ui.iconTile(icon, 32, 18, Palette.ACCENT_SOFT, Palette.ACCENT_BG, 10),
        ).apply {
            isClickable = true
            isFocusable = true
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Palette.RIPPLE), null, ui.rounded(android.graphics.Color.WHITE, 8),
            )
            setOnClickListener { host.openUrl(url) }
        }

    private companion object {
        const val ABOUT_NOTE = "Personal privacy-hardened build for Suzuki Access 125 ABS Ride Connect (MIT). Updates point only to your own repository, " +
            "and all SMS and OTP notifications are blocked in code before being read."
    }
}
