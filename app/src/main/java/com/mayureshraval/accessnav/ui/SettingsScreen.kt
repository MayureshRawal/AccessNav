package com.mayureshraval.accessnav.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.mayureshraval.accessnav.R
import com.mayureshraval.accessnav.alerts.ParkedAlerts
import com.mayureshraval.accessnav.nav.MapsIconTemplates
import com.mayureshraval.accessnav.nav.NavRepository
import com.mayureshraval.accessnav.ble.ClusterLink
import com.mayureshraval.accessnav.protocol.ClusterModels
import com.mayureshraval.accessnav.service.DashService
import com.mayureshraval.accessnav.util.Prefs

/**
 * Settings as a short menu: the rider card, then one row per topic. Most
 * rows open their own page (see [makePage]); Connect Automatically is a
 * switch right here.
 */
class SettingsScreen(host: MainActivity) : Screen(host) {

    private val avatar = AvatarView(ui.ctx)
    private val riderName = ui.text("", 16f, Palette.TEXT, Ui.Weight.MEDIUM)
    private val riderDetail = ui.text("", 12f, Palette.MUTED)
    private val summaries = HashMap<String, TextView>()
    private var wakeRow: View? = null
    private val wakeSummary = ui.text("", 12f, Palette.MUTED)
    private val wakeAction = ui.text("", 12f, Palette.ON_ACCENT, Ui.Weight.BOLD)
    private val bannerDetail = ui.text("", 12f, Palette.WARN)

    /** Shown only when something the app needs is missing. */
    private val setupBanner = LinearLayout(ui.ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ui.rounded(Palette.WARN_BG, 18, Palette.WARN_BORDER)
        setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
        isClickable = true
        isFocusable = true
        addView(
            ui.vstack(2, ui.text("Setup Needs Attention", 15f, Palette.WARN, Ui.Weight.BOLD), bannerDetail),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        addView(ui.text("›", 20f, Palette.WARN))
        setOnClickListener { host.showSettingsPage(PAGE_CHECKLIST) }
        visibility = View.GONE
    }

    /** Search: while something is typed, results replace the menu. */
    private val results = ui.listCard().apply { visibility = View.GONE }
    private val noResults = ui.text("Nothing matches. Try another word, like \"fuel\" or \"calls\".", 13f, Palette.MUTED)
        .apply { visibility = View.GONE }
    private val menuParts = ArrayList<View>()
    private lateinit var searchBox: android.widget.EditText
    private val searchHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingSearch: Runnable? = null
    private var launchSearchEditor: ((String) -> Unit)? = null

    override val view: View

    init {
        val riderCard = LinearLayout(ui.ctx).apply {
            StudioNodes.mark(this, "rider-card")
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.themedPressable(Palette.SURFACE, 18, PanelRole.PROFILE)
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            isClickable = true
            isFocusable = true
            addView(avatar, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)).apply { marginEnd = ui.dp(12) })
            addView(ui.vstack(2, riderName, riderDetail), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(ui.text("›", 20f, Palette.MUTED))
            setOnClickListener { host.showSettingsPage(PAGE_RIDER) }
        }

        wakeRow = if (com.mayureshraval.accessnav.service.Wake.supported(host)) wakeRow() else null
        val connect = ui.switchRow(
            "Connect Automatically", "On ignition and after the phone restarts",
            prefs.autoConnect,
        ) {
            prefs.autoConnect = it
            prefs.startOnBoot = it
        }
        StudioNodes.mark(connect, "auto-connect")
        connect.addView(icon(R.drawable.ic_set_bluetooth), 0, iconParams())

        searchBox = ui.input("", "Search Settings") { queueSearch(it) }.apply {
            StudioNodes.mark(this, "settings-search")
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            ui.applyTypography(this, 15f)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            background = ui.themedSurface(Palette.SURFACE, 14, PanelRole.INPUT)
            setCompoundDrawablesRelativeWithIntrinsicBounds(android.R.drawable.ic_menu_search, 0, 0, 0)
            compoundDrawablePadding = ui.dp(8)
            compoundDrawablesRelative[0]?.setTint(Palette.MUTED)
        }
        view = host.page(
            ui.title("Settings").apply {
                StudioNodes.mark(this, "settings-heading")
                if (ThemeDecor.design != null) {
                    background = ui.themedSurface(Palette.INSET, 15, PanelRole.HEADER)
                    setPadding(ui.dp(16), ui.dp(15), ui.dp(16), ui.dp(13))
                } else setPadding(ui.dp(4), 0, 0, 0)
            },
            searchBox,
            results,
            noResults,
            riderCard,
            setupBanner,
            ui.listCard(
                menuRow(PAGE_DASH, R.drawable.ic_turn_right, "Navigation & Voice"),
                menuRow(PAGE_MAPS, R.drawable.ic_turn_right, "Maps & Offline Downloads"),
                menuRow(PAGE_CALLS, R.drawable.ic_set_dialer, "Calls"),
                menuRow(PAGE_MESSAGES, R.drawable.ic_sec_message, "Messages"),
            ).apply { StudioNodes.mark(this, "navigation-communication-group") },
            ui.listCard(
                menuRow(PAGE_APPEARANCE, R.drawable.ic_sec_palette, "Appearance"),
                menuRow(PAGE_LAUNCH, R.drawable.ic_sec_palette, "Launch Screen Studio"),
                connect,
                *listOfNotNull(wakeRow).toTypedArray(),
                menuRow(PAGE_BACKUP, R.drawable.ic_set_backup, "Backup & Restore"),
                menuRow(PAGE_UPDATES, R.drawable.ic_sec_download, "Updates"),
            ).apply { StudioNodes.mark(this, "appearance-updates-group") },
            *listOfNotNull(
                // Mayuresh Sim only.
                fakeAlertsPage?.let { ui.listCard(menuRow(PAGE_FAKE_ALERTS, R.drawable.ic_sec_phone, "Fake Alerts")) },
            ).toTypedArray(),
            ui.listCard(
                menuRow(PAGE_CHECKLIST, R.drawable.ic_sec_wrench, "Setup Checklist"),
                menuRow(PAGE_TROUBLESHOOTING, R.drawable.ic_sec_wrench, "Troubleshooting"),
                menuRow(null, R.drawable.ic_heart, "About & Support") { host.showAbout() },
            ).apply { StudioNodes.mark(this, "support-group") },
            ui.text("SuperAccess ${host.versionName()} · Unofficial, not affiliated with Suzuki", 12f, Palette.MUTED)
                .apply { gravity = Gravity.CENTER },
        )
        (noResults.parent as? android.view.ViewGroup)?.let { box ->
            // The page itself takes focus first, so the keyboard doesn't pop up on its own.
            box.isFocusableInTouchMode = true
            box.descendantFocusability = android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS
            for (i in box.indexOfChild(noResults) + 1 until box.childCount) menuParts += box.getChildAt(i)
        }
    }

    private var searching = false
    private var resultLimit = 24
    private var lastQuery = ""

    private fun queueSearch(query: String) {
        pendingSearch?.let { searchHandler.removeCallbacks(it) }
        if (query.isBlank()) { pendingSearch = null; search(query); return }
        // Coalesce keyboard bursts and do not allow a result from an earlier query to be tapped.
        results.removeAllViews()
        noResults.visibility = View.GONE
        val task = Runnable { pendingSearch = null; search(query) }
        pendingSearch = task
        searchHandler.postDelayed(task, 100L)
    }

    /** Shows the settings matching [query] in place of the menu. */
    private fun search(query: String) {
        if (query != lastQuery) { resultLimit = 24; lastQuery = query }
        val found = SettingsIndex.search(query).filter { e ->
            fakeAlertsPage != null || (e.target as? SettingsIndex.Target.Page)?.key != PAGE_FAKE_ALERTS
        }
        val active = query.isNotBlank()
        if (active != searching) {
            searching = active
            menuParts.forEach { it.visibility = if (active) View.GONE else View.VISIBLE }
            // The banner decides for itself when the menu is back.
            if (!active) onShow()
        }
        results.removeAllViews()
        results.visibility = if (active && found.isNotEmpty()) View.VISIBLE else View.GONE
        noResults.visibility = if (active && found.isEmpty()) View.VISIBLE else View.GONE
        if (active && found.isNotEmpty()) results.addView(ui.text("${found.size} matches", 12f, Palette.MUTED))
        for (e in found.take(resultLimit)) {
            val texts = ui.vstack(
                2,
                ui.text(e.title, 15f, Palette.TEXT, Ui.Weight.MEDIUM),
                ui.text(e.detail, 12f, Palette.MUTED).apply { if (e.detail.isBlank()) visibility = View.GONE },
                ui.text(e.path, 11f, Palette.ACCENT_SOFT, Ui.Weight.BOLD),
            )
            val row = LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, ui.dp(10), 0, ui.dp(10))
                isClickable = true
                isFocusable = true
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Palette.RIPPLE), null, ui.rounded(android.graphics.Color.WHITE, 8),
                )
                addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(ui.text("›", 20f, Palette.MUTED))
                setOnClickListener { open(e) }
            }
            results.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        if (found.size > resultLimit) {
            results.addView(ui.button("Show more (${found.size - resultLimit} remaining)", Ui.Btn.SECONDARY, 44) {
                resultLimit += 24
                search(query)
            })
        }
    }

    private fun open(entry: SettingsIndex.Entry) {
        hideKeyboard()
        val anchor = entry.anchor
        when (val target = entry.target) {
            is SettingsIndex.Target.Page ->
                if (target.key == SettingsKeys.MENU) {
                    searchBox.setText("")
                    if (entry.title == "Wake On Ignition" && wakeRow == null) host.toast("Wake On Ignition is not available on this device")
                    else SettingsSearchFocus.reveal(view, anchor)
                } else host.showSettingsPage(target.key, anchor)
            is SettingsIndex.Target.Bike -> {
                host.showBikeSection(target.section)
                host.revealCurrentSetting(anchor)
            }
            SettingsIndex.Target.Trips -> {
                host.showTab(MainActivity.Tab.TRIPS)
                host.revealCurrentSetting(anchor)
            }
            SettingsIndex.Target.Checklist -> host.showSettingsPage(PAGE_CHECKLIST, anchor)
            SettingsIndex.Target.About -> { host.showAbout(); host.revealCurrentSetting(anchor) }
            SettingsIndex.Target.LaunchCanvas -> {
                host.showSettingsPage(PAGE_LAUNCH)
                launchSearchEditor?.invoke(anchor)
            }
            SettingsIndex.Target.Offline -> host.startActivity(android.content.Intent(host, OfflineMapsActivity::class.java)
                .putExtra(OfflineMapsActivity.EXTRA_SEARCH_ANCHOR, anchor))
            is SettingsIndex.Target.Studio -> {
                host.showSettingsPage(PAGE_APPEARANCE)
                when (target.section) {
                    "tokens" -> DesignStudio.showGlobalTokensSheet(host, anchor)
                    "bar" -> DesignStudio.showTabBarStudioSheet(host, anchor)
                    "screen" -> DesignStudio.showScreenSheet(host, MainActivity.Tab.SETTINGS, anchor)
                    "home" -> DesignStudio.showHomeReorderSheet(host, anchor)
                    "profiles" -> ThemeProfiles.show(host)
                    else -> Unit
                }
            }
        }
    }

    private fun hideKeyboard() {
        searchBox.clearFocus()
        host.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(searchBox.windowToken, 0)
    }

    override fun onShow() {
        if (searching) return
        if (wakeRow != null) showWake()
        avatar.show(prefs.avatar, prefs.riderName)
        riderName.text = prefs.riderName.ifBlank { "Rider" }
        val bike = prefs.clusterName
        riderDetail.text = if (bike == null) "No bike chosen · tap to set up" else ClusterModels.fromBleName(bike).displayName
        summaries[PAGE_DASH]?.text = listOfNotNull(
            prefs.speedAlertKmh.takeIf { it > 0 }?.let { "Speed alert $it" } ?: "Speed alert off",
            "animation".takeIf { prefs.startupAnimation },
            "greeting".takeIf { prefs.startupGreeting.isNotBlank() },
        ).joinToString(" · ")
        summaries[PAGE_CALLS]?.text = listOfNotNull(
            if (prefs.callAlerts) "Alerts on" else "Alerts off",
            "rejecting unknown".takeIf { prefs.rejectUnknown },
        ).joinToString(" · ")
        summaries[PAGE_MESSAGES]?.text = if (prefs.messageAlerts) "On · WhatsApp and SMS" else "Off"
        summaries[PAGE_APPEARANCE]?.text = listOfNotNull(VisualTheme.find(prefs.visualTheme)?.title, themeName(prefs.theme)).joinToString(" · ")
        summaries[PAGE_UPDATES]?.text = "Installed v${host.versionName()}"
        summaries[PAGE_BACKUP]?.text = if (prefs.backupLastAt > 0) "Last backup " + whenText(prefs.backupLastAt) else "No backup yet"
        summaries[PAGE_TROUBLESHOOTING]?.text = "Dash Test, arrows, logs"
        summaries[PAGE_FAKE_ALERTS]?.text = "Calls and messages, without anyone calling"
        val items = SetupChecklist.items(host) {}
        val problems = items.filter { it.needed && !it.ok }
        val total = items.count { it.needed }
        val optionalLeft = items.count { !it.needed && !it.ok }
        setupBanner.visibility = if (problems.isEmpty()) View.GONE else View.VISIBLE
        if (problems.isNotEmpty()) {
            bannerDetail.text = problems.first().title + (if (problems.size > 1) " and ${problems.size - 1} more" else "") +
                " · ${total - problems.size} of $total done"
        }
        val optionalText = if (optionalLeft > 0) " · $optionalLeft optional left" else ""
        summaries[PAGE_CHECKLIST]?.text = when {
            problems.isNotEmpty() -> "${problems.size} to fix$optionalText"
            optionalLeft > 0 -> "All needed done$optionalText"
            else -> "All set"
        }
        summaries[PAGE_CHECKLIST]?.setTextColor(
            when {
                problems.isNotEmpty() -> Palette.WARN
                optionalLeft > 0 -> Palette.ACCENT_SOFT
                else -> Palette.OK
            },
        )
    }

    /** Wake On Ignition: Set Up, or On with a tap to turn it off. */
    private fun wakeRow(): View = LinearLayout(ui.ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = ui.dp(60)
        setPadding(0, ui.dp(8), 0, ui.dp(8))
        isClickable = true
        isFocusable = true
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(Palette.RIPPLE), null, ui.rounded(android.graphics.Color.WHITE, 8),
        )
        addView(icon(R.drawable.ic_set_wake), iconParams())
        addView(
            ui.vstack(2, ui.text("Wake On Ignition", 15f, Palette.TEXT, Ui.Weight.MEDIUM), wakeSummary),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        addView(wakeAction)
        setOnClickListener { onWakeTap() }
    }

    private fun showWake() {
        val on = com.mayureshraval.accessnav.service.Wake.isSetUp(host)
        wakeSummary.text = if (on) "On · the app sleeps while the bike is parked" else "Saves battery while the bike is parked"
        wakeSummary.setTextColor(if (on) Palette.OK else Palette.MUTED)
        wakeAction.text = if (on) "›" else "Set Up"
        wakeAction.textSize = if (on) 20f else 12f
        wakeAction.setTextColor(if (on) Palette.MUTED else Palette.ON_ACCENT)
        wakeAction.background = if (on) null else ui.accentGradient(9)
        wakeAction.setPadding(if (on) 0 else ui.dp(10), ui.dp(5), if (on) 0 else ui.dp(10), ui.dp(5))
    }

    private fun onWakeTap() {
        val wake = com.mayureshraval.accessnav.service.Wake
        if (wake.isSetUp(host)) {
            ThemeDialogBuilder(host, host.dialogTheme)
                .setTitle("Wake On Ignition")
                .setMessage(
                    "While the bike is parked, SuperAccess stops completely. Android watches for your bike with the phone's own " +
                        "Bluetooth and wakes SuperAccess when the ignition comes on. Bluetooth has to stay on for this.",
                )
                .setPositiveButton("OK", null)
                .setNegativeButton("Turn Off") { _, _ ->
                    wake.turnOff(host)
                    showWake()
                }
                .show()
            return
        }
        if (prefs.clusterAddress == null) {
            host.toast("Set up your bike first")
            return
        }
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Turn The Ignition On")
            .setMessage(
                "Android needs to see your bike once. Turn the ignition on and tap Continue: SuperAccess lets go of the dash " +
                    "for a moment so Android can find it, then shows your bike in a list. Pick it and allow access. " +
                    "After that, SuperAccess sleeps while the bike is parked and wakes when you turn it on.",
            )
            .setPositiveButton("Continue") { _, _ ->
                host.setUpWake { ok ->
                    showWake()
                    host.toast(if (ok) "Wake On Ignition is on" else "Couldn't set it up. Is the ignition on?")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** One menu row: icon, title, a short summary of what's set, and ›. */
    private fun menuRow(page: String?, iconRes: Int, title: String, onClick: (() -> Unit)? = null): View {
        val menuId = "menu-${page ?: "about"}"
        val summary = ui.text("", 12f, Palette.MUTED).apply { StudioNodes.mark(this, "$menuId-summary") }
        if (page != null) summaries[page] = summary
        return LinearLayout(ui.ctx).apply {
            StudioNodes.mark(this, menuId)
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ui.dp(60)
            setPadding(0, ui.dp(8), 0, ui.dp(8))
            isClickable = true
            isFocusable = true
            background = if (ThemeDecor.design != null) ui.themedPressable(android.graphics.Color.TRANSPARENT, 9, PanelRole.ROW, null)
            else android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Palette.RIPPLE), null, ui.rounded(android.graphics.Color.WHITE, 8),
            )
            addView(icon(iconRes).apply {
                StudioNodes.mark(this, "$menuId-icon-tile")
                if (childCount > 0) StudioNodes.mark(getChildAt(0), "$menuId-icon")
            }, iconParams())
            addView(
                ui.vstack(2, ui.text(title, 15f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
                    StudioNodes.mark(this, "$menuId-title")
                }).apply { if (page != null) addView(summary) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(ui.text("›", 20f, Palette.MUTED))
            setOnClickListener { if (onClick != null) onClick() else if (page != null) host.showSettingsPage(page) }
        }
    }

    private fun icon(res: Int) = ui.iconTile(res, 32, 17, Palette.ACCENT_SOFT, Palette.ACCENT_BG, 10)

    private fun iconParams() = LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)).apply { marginEnd = ui.dp(12) }

    private fun themeName(t: Int) = when (t) {
        Prefs.THEME_LIGHT -> "Light"
        Prefs.THEME_DARK -> "Midnight"
        Prefs.THEME_AMOLED -> "AMOLED"
        Prefs.THEME_NORDIC -> "Nordic Slate"
        Prefs.THEME_CRIMSON -> "Crimson"
        Prefs.THEME_FOREST -> "Forest"
        Prefs.THEME_PAPER -> "Paper"
        Prefs.THEME_NEUMORPHIC -> "Neumorphism"
        Prefs.THEME_GLASSMORPHIC -> "Glassmorphism"
        Prefs.THEME_SKEUOMORPHIC -> "Skeuomorphism"
        Prefs.THEME_POLYMORPHIC -> "Polymorphism"
        else -> "System"
    }

    // ---- pages ------------------------------------------------------------

    /** Builds one Settings page. */
    fun makePage(key: String): SettingsPage = when (key) {
        PAGE_RIDER -> riderPage()
        PAGE_DASH -> dashPage()
        PAGE_MAPS -> mapSettingsPage()
        PAGE_CALLS -> callsPage()
        PAGE_MESSAGES -> messagesPage()
        PAGE_APPEARANCE -> appearancePage()
        PAGE_LAUNCH -> launchPage()
        PAGE_UPDATES -> updatesPage()
        PAGE_BACKUP -> backupPage()
        PAGE_CHECKLIST -> SetupChecklist.page(host) { onWakeTap() }
        PAGE_FAKE_ALERTS -> fakeAlertsPage?.invoke(host) ?: troubleshootingPage()
        else -> troubleshootingPage()
    }

    private fun mapSettingsPage(): SettingsPage {
        val panel = MapSettingsPanel(ui, prefs, changed = { key ->
            if (key == "coverage")
                host.showTab(MainActivity.Tab.MAPS)
        }, manage = {
            host.startActivity(android.content.Intent(host, OfflineMapsActivity::class.java))
        }, minimal = {
            prefs.mapsView3d = false
            prefs.minimalExplicit = true
            host.showTab(MainActivity.Tab.MAPS)
        })
        return SettingsPage(host, "Map settings", listOf(ui.card(panel.view)), showHook = panel::refresh)
    }

    private fun riderPage(): SettingsPage {
        val bikeName = ui.text("", 15f, Palette.TEXT, Ui.Weight.MEDIUM)
        val bikeDetail = ui.text("", 12f, Palette.MUTED)
        val riderInput = ui.input(prefs.riderName, "Your Name") { prefs.riderName = it }.apply {
            filters = arrayOf(android.text.InputFilter.LengthFilter(20))
        }
        val changeBike = ui.button("Change Bike", Ui.Btn.SECONDARY, 38) { host.showSetup() }.apply {
            textSize = 13f
            setPadding(ui.dp(14), 0, ui.dp(14), 0)
        }
        val bikeRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ui.dp(64)
            setPadding(0, ui.dp(10), 0, ui.dp(10))
            addView(ui.iconTile(R.drawable.ic_sec_bike, 40, 22, Palette.ACCENT_SOFT, Palette.ACCENT_BG, 20),
                LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)).apply { marginEnd = ui.dp(12) })
            addView(ui.vstack(2, bikeName, bikeDetail), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(changeBike)
        }
        return SettingsPage(
            host, "Rider & Bike",
            listOf(ui.listCard(ui.row("Rider Name", "Shown on the dash when it connects", riderInput), bikeRow)),
            showHook = {
                // Setup may have changed these since the page was built.
                if (riderInput.text.toString().trim() != prefs.riderName) riderInput.setText(prefs.riderName)
                val name = prefs.clusterName
                bikeName.text = if (name == null) "No Bike Chosen" else ClusterModels.fromBleName(name).displayName
                bikeDetail.text = if (name == null) "Pair your bike to get started" else "$name · Paired"
            },
        )
    }

    private fun dashPage(): SettingsPage {
        val greetingTime = ui.durationRow(prefs.greetingSeconds) { prefs.greetingSeconds = it }.apply {
            contentDescription = "Greeting Duration"
            visibility = if (prefs.startupGreeting.isNotBlank()) View.VISIBLE else View.GONE
        }
        val keyStatus = ui.text("", 13f, Palette.MUTED)
        fun refreshKeyStatus() {
            val keys = prefs.mapsApiKeys
            val active = prefs.mapsApiKey.trim()
            if (keys.isEmpty() || active.isEmpty()) {
                keyStatus.text = "Not set (Minimal HUD)"
                keyStatus.setTextColor(Palette.MUTED)
                return
            }
            val activeIdx = (keys.indexOf(active).takeIf { it >= 0 } ?: 0) + 1
            val exCount = prefs.exhaustedKeysToday().count { it in keys }
            val tail = com.mayureshraval.accessnav.util.ApiKeyPool.maskKey(active)
            keyStatus.text = when {
                keys.size == 1 && exCount > 0 -> "Exhausted ($tail)"
                keys.size == 1 -> "1 key ($tail)"
                exCount > 0 -> "Key $activeIdx/${keys.size} ($tail · $exCount ex)"
                else -> "Key $activeIdx/${keys.size} ($tail)"
            }
            keyStatus.setTextColor(if (exCount >= keys.size) Palette.DANGER else Palette.OK)
        }
        fun askMapsApiKey() {
            val dialogBox = LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(6))
            }
            val listCol = LinearLayout(ui.ctx).apply { orientation = LinearLayout.VERTICAL }
            val infoLine = ui.text(
                "Stored strictly on this phone (never in APKs/backups). Automatically switches to the next key on HTTP 429 / OverQuotaMapError.",
                12f, Palette.MUTED,
            )
            val input = android.widget.EditText(ui.ctx).apply {
                hint = "Add key(s): AIza... (one or multiple lines)"
                setSingleLine(false)
                maxLines = 3
                setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
            }
            fun rebuildKeyList() {
                listCol.removeAllViews()
                val keys = prefs.mapsApiKeys
                val active = prefs.mapsApiKey
                val exhausted = prefs.exhaustedKeysToday()
                if (keys.isEmpty()) {
                    listCol.addView(ui.text("No keys saved yet.", 12f, Palette.MUTED))
                } else {
                    keys.forEachIndexed { idx, k ->
                        val isActive = k == active
                        val isEx = k in exhausted
                        val badge = when {
                            isEx -> "429 EXHAUSTED"
                            isActive -> "ACTIVE"
                            else -> "READY"
                        }
                        val row = LinearLayout(ui.ctx).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(ui.dp(10), ui.dp(8), ui.dp(6), ui.dp(8))
                            background = ui.rounded(if (isActive) Palette.ACCENT_BG else Palette.INSET, 10, Palette.BORDER)
                            isClickable = true
                            isFocusable = true
                            setOnClickListener {
                                prefs.mapsActiveKeyIndex = idx
                                refreshKeyStatus()
                                rebuildKeyList()
                                host.toast("Switched active key to #${idx + 1}")
                            }
                            addView(
                                ui.text(
                                    "#${idx + 1}  ${com.mayureshraval.accessnav.util.ApiKeyPool.maskKey(k)}  ·  $badge",
                                    12.5f,
                                    when {
                                        isEx -> Palette.DANGER
                                        isActive -> Palette.ACCENT_SOFT
                                        else -> Palette.TEXT
                                    },
                                    Ui.Weight.MEDIUM,
                                ),
                                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                            )
                            val delBtn = ui.text("✕", 14f, Palette.DANGER, Ui.Weight.BOLD).apply {
                                setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
                                isClickable = true
                                isFocusable = true
                                setOnClickListener {
                                    prefs.removeMapsApiKeyAt(idx)
                                    refreshKeyStatus()
                                    rebuildKeyList()
                                }
                            }
                            addView(delBtn)
                        }
                        listCol.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = ui.dp(6)
                        })
                    }
                }
            }
            rebuildKeyList()
            dialogBox.addView(infoLine)
            dialogBox.addView(listCol, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(8)
            })
            dialogBox.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(10)
            })

            val b = ThemeDialogBuilder(host, host.dialogTheme)
                .setTitle("Google Maps API Key Pool")
                .setView(dialogBox)
                .setPositiveButton("Add & Save") { _, _ ->
                    val raw = input.text.toString().trim()
                    if (raw.isNotEmpty()) {
                        val added = prefs.addMapsApiKeys(raw)
                        host.toast(if (added > 0) "Added $added API key(s) · Total ${prefs.mapsApiKeys.size}" else "Key already in pool")
                    }
                    refreshKeyStatus()
                }
                .setNegativeButton("Close", null)
            if (prefs.exhaustedKeysToday().isNotEmpty()) {
                b.setNeutralButton("Reset 429 Status") { _, _ ->
                    prefs.resetExhaustedKeysToday()
                    refreshKeyStatus()
                    host.toast("All keys marked ready again")
                }
            } else if (prefs.mapsApiKeys.isNotEmpty()) {
                b.setNeutralButton("Clear All") { _, _ ->
                    prefs.clearAllMapsApiKeys()
                    refreshKeyStatus()
                    host.toast("All Maps API keys removed")
                }
            }
            b.show()
        }
        refreshKeyStatus()
        return SettingsPage(
            host, "Navigation & Voice",
            listOf(
                ui.listCard(
                    ui.row("Speed Alert", "The dash warns above this, km/h. Empty to turn off.",
                        ui.input(prefs.speedAlertKmh.takeIf { it > 0 }?.toString() ?: "", "Off", numeric = true) {
                            prefs.speedAlertKmh = it.toIntOrNull()?.coerceIn(0, 999) ?: 0
                            DashService.instance?.wake()
                        }),
                ),
                ui.sectionHeader(R.drawable.ic_sec_wave, "Welcome"),
                ui.listCard(
                    ui.switchRow("Startup Animation", "Spins the arrow on the dash after Welcome. Skipped during a route.", prefs.startupAnimation) {
                        prefs.startupAnimation = it
                    },
                    ui.row("Startup Greeting", "Shown after Welcome, on the dash's call screen under \"CALLER:\"",
                        ui.input(prefs.startupGreeting, "None") {
                            prefs.startupGreeting = it
                            greetingTime.visibility = if (prefs.startupGreeting.isNotBlank()) View.VISIBLE else View.GONE
                        }.apply {
                            filters = arrayOf(android.text.InputFilter.LengthFilter(20))
                        }),
                    greetingTime,
                ),
                ui.sectionHeader(R.drawable.ic_turn_right, "In-App 3D Maps"),
                ui.listCard(
                    ui.row("Google Maps API Keys", "Multi-key pool (on-device only) · demo key gives 100 free req/day per API · rotates only on server 429", keyStatus).apply {
                        isClickable = true
                        isFocusable = true
                        background = android.graphics.drawable.RippleDrawable(
                            android.content.res.ColorStateList.valueOf(Palette.RIPPLE), null, ui.rounded(android.graphics.Color.WHITE, 8),
                        )
                        setOnClickListener { askMapsApiKey() }
                    },
                    ui.row("Maps Daily Limit", "Optional manual soft cap per key · 0 = auto-rotate on 429 errors only",
                        ui.input(prefs.mapsDailyLimit.toString(), "0 (429 Auto)", numeric = true) {
                            it.toIntOrNull()?.let { v -> prefs.mapsDailyLimit = v }
                        }),
                    ui.switchRow("Voice Turn Prompts", "Speak English turns in earphones while riding (ducks music automatically)", prefs.navVoice) {
                        prefs.navVoice = it
                    },
                    ui.row("Speech Volume", "Navigation prompt loudness",
                        ui.segmented(listOf("Low", "Medium", "High"), prefs.navVoiceVolume, fill = true) {
                            prefs.navVoiceVolume = it
                        }),
                    ui.row("Speech Voice", "Choose the English voice used for navigation",
                        ui.segmented(listOf("India", "UK", "US"), prefs.navVoiceLocale.let {
                            when (it) { "en-GB" -> 1; "en-US" -> 2; else -> 0 }
                        }, fill = true) {
                            prefs.navVoiceLocale = when (it) { 1 -> "en-GB"; 2 -> "en-US"; else -> "en-IN" }
                        }),
                    ui.switchRow("In-App Music Controls", "Show track info and play/pause/skip bar on Maps & Ride tabs", prefs.showMusicBar) {
                        prefs.showMusicBar = it
                    },
                    ui.switchRow("Ask Destination On Google Maps Nav", "When you start navigation in Google Maps, offer to pick the same destination here so the route line can be drawn", prefs.askDestinationOnGmapsNav) {
                        prefs.askDestinationOnGmapsNav = it
                    },
                ),
            ),
            showHook = { refreshKeyStatus() },
        )
    }

    /** Show On The Next Ride: Never, 30 Min, 1 Hr or Always, for Missed or Unread While Parked. */
    private fun parkedRow(selected: Int, hint: String, onPick: (Int) -> Unit): View =
        ui.vstack(
            8,
            ui.text("Show On The Next Ride", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
            ui.segmented(ParkedAlerts.LABELS, selected, padDp = 8, fill = true, onPick = onPick),
            ui.text(hint, 12f, Palette.MUTED),
        ).apply { setPadding(0, ui.dp(10), 0, ui.dp(12)) }

    private fun callsPage(): SettingsPage {
        val extras = ArrayList<View>()
        fun showExtras(on: Boolean) = extras.forEach { it.visibility = if (on) View.VISIBLE else View.GONE }
        val whenRow = ui.vstack(
            8,
            ui.text("When", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
            ui.segmented(listOf("While Riding", "Always"), if (prefs.rejectAlways) 1 else 0, fill = true) {
                prefs.rejectAlways = it == 1
            },
            ui.text("While Riding means while the bike is connected.", 12f, Palette.MUTED),
        ).apply { setPadding(0, ui.dp(10), 0, ui.dp(12)) }
        val repeat = ui.switchRow(
            "Allow Repeat Callers", "A second call from the same number within 5 min rings through, in case it's urgent",
            prefs.rejectAllowRepeat,
        ) { prefs.rejectAllowRepeat = it }
        val onDash = ui.switchRow("Show On Dash", "Shows REJECTED on the dash's message screen. During a route it sits below the arrow", prefs.rejectShowOnDash) {
            prefs.rejectShowOnDash = it
        }
        // Without Contacts, a number that comes with a network name looks like a saved one.
        val contactsHint = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            background = ui.rounded(Palette.WARN_BG, 14, Palette.WARN_BORDER)
            setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
            addView(
                ui.text(
                    "Without Contacts, a number that comes with a network name can't be told apart from a saved one, " +
                        "so some unknown callers may ring through.",
                    12f, Palette.WARN,
                ),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(10) },
            )
            addView(ui.button("Allow", Ui.Btn.PRIMARY, 34) { host.requestContactsPermission() }.apply {
                textSize = 12.5f
                setPadding(ui.dp(12), 0, ui.dp(12), 0)
            })
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = ui.dp(10) }
        }
        fun showHint() {
            contactsHint.visibility = if (prefs.rejectUnknown && !host.hasContactsPermission()) View.VISIBLE else View.GONE
        }
        extras.addAll(listOf(whenRow, repeat, onDash))
        showExtras(prefs.rejectUnknown)
        showHint()
        return SettingsPage(
            host, "Calls",
            listOf(
                ui.listCard(
                    ui.switchRow("Call Alerts", "Incoming and missed calls on the dash, phone and WhatsApp", prefs.callAlerts) {
                        prefs.callAlerts = it
                    },
                    ui.switchRow(
                        "Missed Calls From Saved Contacts Only",
                        "Numbers you haven't saved still ring on the dash, but their missed calls stay on the phone",
                        prefs.missedSavedOnly,
                    ) {
                        prefs.missedSavedOnly = it
                    },
                ),
                ui.sectionHeader(R.drawable.ic_sec_bike, "Missed While Parked"),
                ui.listCard(
                    parkedRow(
                        prefs.parkedCalls,
                        "Missed calls from while the bike was off. Never leaves them on the phone. " +
                            "Ones from a dash dropout mid-ride always show.",
                    ) { prefs.parkedCalls = it },
                ),
                ui.sectionHeader(R.drawable.ic_set_dialer, "Unknown Callers"),
                ui.listCard(
                    ui.switchRow(
                        "Reject Unknown Callers",
                        "Phone calls from numbers not in your contacts are declined straight away. They still show as missed calls.",
                        prefs.rejectUnknown,
                    ) {
                        prefs.rejectUnknown = it
                        showExtras(it)
                        showHint()
                    },
                    whenRow,
                    repeat,
                    onDash,
                ),
                contactsHint,
                ui.infoNote("How Unknown Callers Are Spotted") {
                    host.showInfo(
                        "Unknown Callers",
                        "With Contacts allowed, SuperAccess checks the caller's number against your saved contacts. Without it, " +
                            "it goes by your phone app's incoming-call notification: a saved contact shows a name, " +
                            "anyone else a number, Unknown or Private number. It then presses the notification's own " +
                            "Decline button, so it doesn't replace your caller ID app.\n\nIt needs a phone app with a Decline " +
                            "button on that notification, as on most phones with Android 12 or newer. WhatsApp calls aren't " +
                            "affected. Without Contacts, if the network or a caller ID app shows a name for a number you haven't saved, " +
                            "that call rings through.",
                    )
                },
            ),
            showHook = { showHint() },
        )
    }

    private fun messagesPage(): SettingsPage {
        val extras = ArrayList<View>()
        fun showExtras(on: Boolean) = extras.forEach { it.visibility = if (on) View.VISIBLE else View.GONE }
        val replyText = ui.vstack(
            8,
            ui.text("Reply", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
            ui.input(prefs.autoReplyText, Prefs.DEFAULT_AUTO_REPLY) { prefs.autoReplyText = it }.apply {
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                isSingleLine = false
                maxLines = 4
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                    android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            },
        ).apply { setPadding(0, ui.dp(10), 0, ui.dp(12)) }
        val contacts = ui.switchRow("Contacts Only", "Skip numbers you haven't saved, and group chats", prefs.autoReplyContactsOnly) {
            prefs.autoReplyContactsOnly = it
        }
        val choices = Prefs.AUTO_REPLY_EVERY
        val every = ui.vstack(
            8,
            ui.text("Reply Again After", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
            ui.segmented(choices.map { if (it == 0) "Once" else "$it min" }, choices.indexOf(prefs.autoReplyEveryMin).coerceAtLeast(0), fill = true) {
                prefs.autoReplyEveryMin = choices[it]
            },
            ui.text("Once means one reply per chat per ride.", 12f, Palette.MUTED),
        ).apply { setPadding(0, ui.dp(10), 0, ui.dp(12)) }
        extras.addAll(listOf(replyText, contacts, every))
        showExtras(prefs.autoReply)
        return SettingsPage(
            host, "Messages",
            listOf(
                ui.listCard(
                    ui.switchRow("Message Alerts", "New WhatsApp messages on the dash (SMS & OTPs blocked)", prefs.messageAlerts) {
                        prefs.messageAlerts = it
                    },
                    ui.switchRow(
                        "Unread From Saved Contacts Only",
                        "Messages from numbers you haven't saved pop up, but don't stay as unread. Group messages never do",
                        prefs.messagesSavedOnly,
                    ) {
                        prefs.messagesSavedOnly = it
                    },
                    ui.row("SMS & OTP Protection", "All SMS and OTP notifications are blocked in code before reading"),
                ),
                ui.sectionHeader(R.drawable.ic_sec_message, "Unread While Parked"),
                ui.listCard(
                    parkedRow(
                        prefs.parkedMessages,
                        "Unread messages from while the bike was off. Never leaves them on the phone. " +
                            "Ones from a dash dropout mid-ride always show.",
                    ) { prefs.parkedMessages = it },
                ),
                ui.sectionHeader(R.drawable.ic_sec_message, "Auto-Reply"),
                ui.listCard(
                    ui.switchRow("Auto-Reply While Riding", "WhatsApp chats, while the bike is connected", prefs.autoReply) {
                        prefs.autoReply = it
                        showExtras(it)
                    },
                    replyText,
                    contacts,
                    every,
                ),
                ui.infoNote("How Auto-Reply Works") {
                    host.showInfo(
                        "Auto-Reply",
                        "When a WhatsApp message arrives while the bike is connected, SuperAccess presses the Reply button on " +
                            "WhatsApp's own notification and sends your reply, the same as replying from the notification " +
                            "yourself. Each chat gets one reply per window, however many messages it sends.\n\n" +
                            "SMS isn't answered: that would need the Send SMS permission. WhatsApp calls aren't answered either. " +
                            "If WhatsApp's notifications are turned off or hidden, there is no Reply button to press.",
                    )
                },
            ),
        )
    }

    private fun launchPage(): SettingsPage {
        fun editText(title: String, value: String, hint: String, save: (String) -> Unit) {
            val field = android.widget.EditText(host).apply {
                setText(value); this.hint = hint; setSingleLine(true); textSize = 16f
                setTextColor(Palette.TEXT); setHintTextColor(Palette.MUTED)
                setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
                background = ui.rounded(Palette.INSET, 12, Palette.BORDER)
            }
            ThemeDialogBuilder(host, host.dialogTheme).setTitle(title).setView(field)
                .setPositiveButton("Apply") { _, _ -> save(field.text.toString()); host.showSettingsPage(PAGE_LAUNCH) }
                .setNegativeButton("Cancel", null).show()
        }
        fun editorDialog(searchAnchor: String? = null) {
            var nudgeStepPx = 20
            var toolsExpanded = true
            var editorOpen = true
            var fontImportLayerId: String? = null
            var refreshChips: (() -> Unit)? = null
            var syncStyleButtons: (() -> Unit)? = null
            lateinit var canvas: LaunchCanvasEditor

            val chipsRow = LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val chipsScroll = android.widget.HorizontalScrollView(host).apply {
                isHorizontalScrollBarEnabled = false
                addView(chipsRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }

            var editSelectedText: (() -> Unit)? = null
            var openTools: (() -> Unit)? = null
            canvas = LaunchCanvasEditor(
                host,
                prefs,
                onSelectionChanged = {
                    refreshChips?.invoke()
                    syncStyleButtons?.invoke()
                    openTools?.invoke()
                },
                onItemDoubleTapped = {
                    editSelectedText?.invoke()
                },
            )

            // Whenever a custom font finishes importing, apply it directly to the selected layer!
            host.onLaunchCustomFontImported = { path ->
                if (editorOpen && canvas.selectedItem()?.id == fontImportLayerId) canvas.updateSelected { it.copy(font = "custom", customFontPath = path) }
                refreshChips?.invoke()
                syncStyleButtons?.invoke()
            }

            val boldBtn = android.widget.Button(host).apply { text = "B"; contentDescription = "Bold"; isAllCaps = false; textSize = 13f }
            val italicBtn = android.widget.Button(host).apply { text = "I"; contentDescription = "Italic"; isAllCaps = false; textSize = 13f }
            val shadowBtn = android.widget.Button(host).apply { text = "S"; contentDescription = "Shadow"; isAllCaps = false; textSize = 13f }
            val stepLabel = ui.text("Move step: $nudgeStepPx px", 11.5f, Palette.MUTED)

            refreshChips = {
                chipsRow.removeAllViews()
                canvas.items.forEachIndexed { idx, item ->
                    val selected = idx == canvas.selectedIndex
                    val chip = ui.text((if (!item.visible) "Hidden · " else "") + (if (item.locked) "🔒 " else "") + item.shortLabel(idx), 12f, if (selected) 0xFFFFFFFF.toInt() else Palette.TEXT, Ui.Weight.BOLD).apply {
                        setPadding(ui.dp(12), ui.dp(7), ui.dp(12), ui.dp(7))
                        background = ui.rounded(if (selected) Palette.ACCENT else Palette.INSET, 16, if (selected) Palette.ACCENT else Palette.BORDER)
                        setOnClickListener { canvas.selectedIndex = idx }
                    }
                    chipsRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = ui.dp(6)
                    })
                }
            }

            syncStyleButtons = {
                val cur = canvas.selectedItem()
                boldBtn.alpha = if (cur?.bold == true) 1f else 0.5f
                italicBtn.alpha = if (cur?.italic == true) 1f else 0.5f
                shadowBtn.alpha = if (cur?.shadow == true) 1f else 0.5f
            }

            fun miniBtn(label: String, click: () -> Unit) = android.widget.Button(host).apply {
                text = label
                contentDescription = when (label) {
                    "+ Text" -> "Add Text"
                    "+ Button" -> "Add Button"
                    "+ Image" -> "Add Image"
                    "Delete" -> "Delete Element"
                    "Text" -> "Edit Element Text"
                    else -> null
                }
                isAllCaps = false
                textSize = 11f
                setPadding(ui.dp(4), 0, ui.dp(4), 0)
                setOnClickListener { click() }
            }

            // Preview has its own measured viewport, so the tools never cover the selected layer.
            val root = LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(android.graphics.Color.BLACK)
                clipChildren = true
            }

            val drawerPanel = LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(12))
                background = ui.rounded(Palette.SURFACE, 20, Palette.BORDER)
            }
            val drawerScroll = android.widget.ScrollView(host).apply {
                addView(drawerPanel)
            }

            // Layer chips + Add/Remove row
            drawerPanel.addView(chipsScroll)
            val addRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            addRow.addView(miniBtn("+ Text") {
                canvas.addItem(CanvasItem(kind = CanvasItemKind.TEXT, text = "New Text", x = 0.5f, y = 0.42f, scale = 0.9f, bold = true, color = android.graphics.Color.WHITE))
                refreshChips?.invoke(); syncStyleButtons?.invoke()
            }, LinearLayout.LayoutParams(0, ui.dp(38), 1f).apply { marginEnd = ui.dp(3) })
            addRow.addView(miniBtn("+ Button") {
                canvas.addItem(CanvasItem(kind = CanvasItemKind.BUTTON, text = "Let's Go", x = 0.5f, y = 0.78f, scale = 0.9f, bold = true, color = android.graphics.Color.WHITE, bgColor = Palette.ACCENT, outline = true))
                refreshChips?.invoke(); syncStyleButtons?.invoke()
            }, LinearLayout.LayoutParams(0, ui.dp(38), 1f).apply { marginEnd = ui.dp(3) })
            addRow.addView(miniBtn("+ Image") {
                host.pickLaunchLayerImage { uri ->
                    if (!editorOpen) return@pickLaunchLayerImage
                    canvas.addItem(CanvasItem(kind = CanvasItemKind.IMAGE, text = "Image", imageUri = uri.toString(), x = 0.5f, y = 0.30f, scale = 0.9f))
                    refreshChips?.invoke(); syncStyleButtons?.invoke()
                }
            }, LinearLayout.LayoutParams(0, ui.dp(38), 1f).apply { marginEnd = ui.dp(3) })
            addRow.addView(miniBtn("Delete") {
                if (canvas.removeSelected()) {
                    refreshChips?.invoke(); syncStyleButtons?.invoke()
                }
            }, LinearLayout.LayoutParams(0, ui.dp(38), 1f))
            drawerPanel.addView(addRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(4) })

            editSelectedText = {
                val cur = canvas.selectedItem()
                if (cur != null && cur.kind != CanvasItemKind.IMAGE) {
                    val field = android.widget.EditText(host).apply {
                        setText(cur.text); hint = "Enter text"; setSingleLine(true); textSize = 16f
                        setTextColor(Palette.TEXT); setHintTextColor(Palette.MUTED)
                        setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
                        background = ui.rounded(Palette.INSET, 12, Palette.BORDER)
                    }
                    ThemeDialogBuilder(host, host.dialogTheme).setTitle("Edit label").setView(field)
                        .setPositiveButton("Apply") { _, _ ->
                            canvas.updateSelected { it.copy(text = field.text.toString()) }
                            refreshChips?.invoke()
                        }.setNegativeButton("Cancel", null).show()
                }
            }
            // Text / Font / Color / Size row
            val editRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            editRow.addView(miniBtn("Text") {
                val cur = canvas.selectedItem() ?: return@miniBtn
                if (cur.kind == CanvasItemKind.IMAGE) { host.toast("Images don't have text"); return@miniBtn }
                editSelectedText?.invoke()
            }, LinearLayout.LayoutParams(0, ui.dp(40), 1f).apply { marginEnd = ui.dp(3) })

            editRow.addView(miniBtn("Font") {
                val cur = canvas.selectedItem() ?: return@miniBtn
                val list = LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8))
                }
                lateinit var fontDlg: android.app.AlertDialog
                val sample = cur.text.ifBlank { "AccessNav" }.take(18)
                (LaunchCanvasModel.fontOptions(prefs) + if (cur.customFontPath != null && LaunchCanvasModel.fontOptions(prefs).none { it.first == "custom" }) listOf("custom" to "Imported layer font") else emptyList()).forEach { (key, label) ->
                    val row = android.widget.TextView(host).apply {
                        text = "$label  ·  $sample"
                        textSize = 17f
                        setTextColor(if (cur.font == key) Palette.ACCENT else Palette.TEXT)
                        typeface = LaunchCanvasModel.resolveTypeface(prefs, cur.copy(font = key), ui::selectedTypeface)
                        setPadding(ui.dp(10), ui.dp(11), ui.dp(10), ui.dp(11))
                        setOnClickListener {
                            canvas.updateSelected { it.copy(font = key, customFontPath = if (key == "custom") it.customFontPath else null) }
                            fontDlg.dismiss()
                        }
                    }
                    list.addView(row)
                }
                val importRow = android.widget.TextView(host).apply {
                    text = "+ Import custom TTF / OTF…"
                    textSize = 15f
                    setTextColor(Palette.ACCENT)
                    setPadding(ui.dp(10), ui.dp(12), ui.dp(10), ui.dp(10))
                    setOnClickListener { fontDlg.dismiss(); fontImportLayerId = canvas.selectedItem()?.id; host.pickLaunchCustomFont() }
                }
                list.addView(importRow)
                fontDlg = ThemeDialogBuilder(host, host.dialogTheme)
                    .setTitle("Live Font Preview")
                    .setView(android.widget.ScrollView(host).apply { addView(list) })
                    .setNegativeButton("Cancel", null)
                    .show()
            }, LinearLayout.LayoutParams(0, ui.dp(40), 1f).apply { marginEnd = ui.dp(3) })

            editRow.addView(miniBtn("Color") {
                val swatches = LaunchCanvasModel.wallpaperPalette(prefs)
                val grid = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8)) }
                lateinit var colorDlg: android.app.AlertDialog
                swatches.forEach { (name, col) ->
                    val row = LinearLayout(host).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(ui.dp(6), ui.dp(8), ui.dp(6), ui.dp(8))
                        setOnClickListener {
                            canvas.updateSelected { it.copy(color = col) }
                            colorDlg.dismiss()
                        }
                    }
                    val dot = View(host).apply {
                        background = android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.OVAL
                            setColor(col)
                            setStroke(ui.dp(1), Palette.BORDER)
                        }
                    }
                    row.addView(dot, LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)).apply { marginEnd = ui.dp(12) })
                    row.addView(ui.text(name, 14f, Palette.TEXT))
                    grid.addView(row)
                }
                colorDlg = ThemeDialogBuilder(host, host.dialogTheme)
                    .setTitle("Wallpaper Palette & Colors")
                    .setView(android.widget.ScrollView(host).apply { addView(grid) })
                    .setNegativeButton("Cancel", null)
                    .show()
            }, LinearLayout.LayoutParams(0, ui.dp(40), 1f).apply { marginEnd = ui.dp(3) })

            editRow.addView(miniBtn("Size") {
                val cur = canvas.selectedItem() ?: return@miniBtn
                val seek = android.widget.SeekBar(host).apply {
                    max = 320
                    progress = ((cur.scale - 0.3f) * 100f).toInt().coerceIn(0, 320)
                }
                seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) canvas.updateSelected { it.copy(scale = 0.3f + p / 100f) }
                    }
                    override fun onStartTrackingTouch(sb: android.widget.SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: android.widget.SeekBar?) = Unit
                })
                ThemeDialogBuilder(host, host.dialogTheme).setTitle("Object size").setView(seek)
                    .setPositiveButton("Apply", null).setNegativeButton("Cancel") { _, _ -> canvas.updateSelected { cur } }
                    .show().setOnCancelListener { canvas.updateSelected { cur } }
            }, LinearLayout.LayoutParams(0, ui.dp(40), 1f))
            drawerPanel.addView(editRow)

            // Style row: Bold, Italic, Shadow, BG / Outline, Animation
            val styleRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            boldBtn.setOnClickListener { canvas.updateSelected { it.copy(bold = !it.bold) }; syncStyleButtons?.invoke() }
            italicBtn.setOnClickListener { canvas.updateSelected { it.copy(italic = !it.italic) }; syncStyleButtons?.invoke() }
            shadowBtn.setOnClickListener {
                val cur = canvas.selectedItem() ?: return@setOnClickListener
                val toggle = !cur.shadow
                canvas.updateSelected { it.copy(shadow = toggle, shadowRadius = if (toggle && it.shadowRadius < 2f) 6f else it.shadowRadius) }
                syncStyleButtons?.invoke()
            }
            shadowBtn.setOnLongClickListener {
                val cur = canvas.selectedItem() ?: return@setOnLongClickListener true
                val seek = android.widget.SeekBar(host).apply { max = 24; progress = cur.shadowRadius.toInt().coerceIn(0, 24) }
                seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) canvas.updateSelected { it.copy(shadow = p > 0, shadowRadius = p.toFloat()) }
                    }
                    override fun onStartTrackingTouch(sb: android.widget.SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: android.widget.SeekBar?) = Unit
                })
                ThemeDialogBuilder(host, host.dialogTheme).setTitle("Shadow blur").setView(seek)
                    .setPositiveButton("Apply", null).setNegativeButton("Cancel") { _, _ -> canvas.updateSelected { cur }; syncStyleButtons?.invoke() }
                    .show().setOnCancelListener { canvas.updateSelected { cur }; syncStyleButtons?.invoke() }
                true
            }
            styleRow.addView(boldBtn, LinearLayout.LayoutParams(0, ui.dp(40), 1f).apply { marginEnd = ui.dp(3) })
            styleRow.addView(italicBtn, LinearLayout.LayoutParams(0, ui.dp(40), 1f).apply { marginEnd = ui.dp(3) })
            styleRow.addView(shadowBtn, LinearLayout.LayoutParams(0, ui.dp(40), 1f).apply { marginEnd = ui.dp(3) })
            styleRow.addView(miniBtn("Btn BG") {
                val cur = canvas.selectedItem() ?: return@miniBtn
                if (cur.kind != CanvasItemKind.BUTTON) { host.toast("Select a button to change its fill"); return@miniBtn }
                val swatches = LaunchCanvasModel.wallpaperPalette(prefs)
                val labels = swatches.map { it.first }.toTypedArray() + "Toggle Outline"
                ThemeDialogBuilder(host, host.dialogTheme).setTitle("Button background")
                    .setItems(labels) { _, which ->
                        if (which == swatches.size) canvas.updateSelected { it.copy(outline = !it.outline) }
                        else canvas.updateSelected { it.copy(bgColor = swatches[which].second) }
                    }.show()
            }, LinearLayout.LayoutParams(0, ui.dp(40), 1.3f).apply { marginEnd = ui.dp(3) })
            styleRow.addView(miniBtn("Anim") {
                val labels = arrayOf("Fade", "Pulse", "Slide up", "Slide down", "None")
                val keys = arrayOf("fade", "pulse", "slide_up", "slide_down", "none")
                ThemeDialogBuilder(host, host.dialogTheme).setTitle("Launch animation")
                    .setItems(labels) { _, which -> canvas.entranceAnimation = keys[which] }.show()
            }, LinearLayout.LayoutParams(0, ui.dp(40), 1.1f))
            drawerPanel.addView(styleRow)


            // Style controls retain the same per-layer draft; selection Apply/Cancel below
            // governs all edits, and the final Done is the only persistent write.
            fun slider(label: String, min: Int, max: Int, start: Int, update: (Int) -> Unit) {
                val before = canvas.selectedItem() ?: return
                val labelView = ui.text("$label: $start", 14f, Palette.TEXT)
                val seek = android.widget.SeekBar(host).apply {
                    this.max = max - min
                    progress = (start - min).coerceIn(0, this.max)
                }
                seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) { labelView.text = "$label: ${p + min}"; update(p + min) }
                    }
                    override fun onStartTrackingTouch(sb: android.widget.SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: android.widget.SeekBar?) = Unit
                })
                val box = LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
                    addView(labelView); addView(seek)
                }
                ThemeDialogBuilder(host, host.dialogTheme).setTitle(label).setView(box)
                    .setPositiveButton("Apply", null)
                    .setNegativeButton("Cancel") { _, _ -> canvas.updateSelected { before } }
                    .show().setOnCancelListener { canvas.updateSelected { before } }
            }
            fun choices(label: String, labels: Array<String>, select: (Int) -> Unit) {
                ThemeDialogBuilder(host, host.dialogTheme).setTitle(label).setItems(labels) { _, which -> select(which) }
                    .setNegativeButton("Cancel", null).show()
            }
            fun palette(label: String, update: (Int) -> Unit) {
                val swatches = LaunchCanvasModel.wallpaperPalette(prefs)
                val labels = swatches.map { it.first }.toTypedArray() + arrayOf("Custom ARGB hex", "Transparent")
                choices(label, labels) { which ->
                    when (which) {
                        swatches.size -> {
                            val field = android.widget.EditText(host).apply {
                                hint = "#AARRGGBB or #RRGGBB"; setSingleLine(true); setTextColor(Palette.TEXT)
                            }
                            ThemeDialogBuilder(host, host.dialogTheme).setTitle("Custom color").setView(field)
                                .setPositiveButton("Apply") { _, _ ->
                                    val value = runCatching { android.graphics.Color.parseColor(field.text.toString().trim()) }.getOrNull()
                                    if (value == null) host.toast("Enter a valid hex color") else update(value)
                                }.setNegativeButton("Cancel", null).show()
                        }
                        swatches.size + 1 -> update(android.graphics.Color.TRANSPARENT)
                        else -> update(swatches[which].second)
                    }
                }
            }
            fun propertyRow(vararg properties: Pair<String, () -> Unit>) {
                val row = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
                properties.forEach { (label, action) ->
                    row.addView(miniBtn(label, action), LinearLayout.LayoutParams(0, ui.dp(44), 1f))
                }
                drawerPanel.addView(row)
            }
            drawerPanel.addView(ui.text("Layout & transform", 14f, Palette.TEXT, Ui.Weight.BOLD))
            propertyRow(
                "Width" to { canvas.selectedItem()?.let { c -> slider("Width dp (0 = auto)", 0, 600, c.widthDp.toInt()) { v -> canvas.updateSelected { it.copy(widthDp = v.toFloat()) } } } },
                "Height" to { canvas.selectedItem()?.let { c -> slider("Height dp (0 = auto)", 0, 600, c.heightDp.toInt()) { v -> canvas.updateSelected { it.copy(heightDp = v.toFloat()) } } } },
                "Rotate" to { canvas.selectedItem()?.let { c -> slider("Rotation degrees", -180, 180, c.rotation.toInt()) { v -> canvas.updateSelected { it.copy(rotation = v.toFloat()) } } } },
            )
            propertyRow(
                "Opacity" to { canvas.selectedItem()?.let { c -> slider("Opacity %", 5, 100, (c.opacity * 100).toInt()) { v -> canvas.updateSelected { it.copy(opacity = v / 100f) } } } },
                "Padding H" to { canvas.selectedItem()?.let { c -> slider("Horizontal padding dp", 0, 64, (c.paddingHorizontalDp.takeIf { it >= 0f } ?: c.paddingDp).toInt()) { v -> canvas.updateSelected { it.copy(paddingHorizontalDp = v.toFloat()) } } } },
                "Lock / unlock" to { canvas.updateSelected { it.copy(locked = !it.locked) }; refreshChips?.invoke() },
            )
            propertyRow(
                "Padding V" to { canvas.selectedItem()?.let { c -> slider("Vertical padding dp", 0, 64, (c.paddingVerticalDp.takeIf { it >= 0f } ?: c.paddingDp).toInt()) { v -> canvas.updateSelected { it.copy(paddingVerticalDp = v.toFloat()) } } } },
                "Show / hide" to { canvas.updateSelected { it.copy(visible = !it.visible) }; refreshChips?.invoke() },
                "Text align" to { choices("Text alignment", arrayOf("Left", "Center", "Right")) { i -> canvas.updateSelected { it.copy(textAlign = arrayOf("left", "center", "right")[i]) } } },
            )
            propertyRow("Back layer" to { canvas.moveLayer(-1) }, "Forward layer" to { canvas.moveLayer(1) },
                "Duplicate" to { canvas.selectedItem()?.let { canvas.addItem(it.copy(id = java.util.UUID.randomUUID().toString(), x = (it.x + .03f).coerceAtMost(1f), y = (it.y + .03f).coerceAtMost(1f))) } })
            drawerPanel.addView(ui.text("Text, shape & surface", 14f, Palette.TEXT, Ui.Weight.BOLD))
            propertyRow(
                "Text size" to { canvas.selectedItem()?.let { c -> slider("Text sp (0 = auto)", 0, 100, c.textSp.toInt()) { v -> canvas.updateSelected { it.copy(textSp = v.toFloat()) } } } },
                "Spacing" to { canvas.selectedItem()?.let { c -> slider("Letter spacing (−1 = auto)", -1, 40, if (c.letterSpacing < 0) -1 else (c.letterSpacing * 100).toInt()) { v -> canvas.updateSelected { it.copy(letterSpacing = if (v < 0) -1f else v / 100f) } } } },
                "Corner radius" to { canvas.selectedItem()?.let { c -> slider("Corner radius dp (−1 = auto)", -1, 150, c.radiusDp.toInt()) { v -> canvas.updateSelected { it.copy(radiusDp = v.toFloat()) } } } },
            )
            propertyRow(
                "Uppercase" to { canvas.updateSelected { it.copy(uppercase = !it.uppercase) } },
                "Underline" to { canvas.updateSelected { it.copy(underline = !it.underline) } },
                "Text texture" to { val chosen = canvas.selectedItem(); if (chosen != null && chosen.kind != CanvasItemKind.IMAGE) choices("Text texture", arrayOf("Choose image", "Remove texture")) { i ->
                    if (i == 0) host.pickLaunchLayerImage { uri -> if (editorOpen && canvas.selectedItem()?.id == chosen.id) canvas.updateSelected { it.copy(textTextureUri = uri.toString()) } }
                    else canvas.updateSelected { it.copy(textTextureUri = null) }
                } else host.toast("Select text or a button") },
            )
            propertyRow(
                "Fill color" to { palette("Surface fill") { color -> canvas.updateSelected { it.copy(bgColor = color, radiusDp = if (it.kind == CanvasItemKind.BUTTON) it.radiusDp else it.radiusDp.coerceAtLeast(0f)) } } },
                "Gradient" to { choices("Surface gradient", arrayOf("Solid", "Left to right", "Right to left", "Top to bottom", "Bottom to top", "Gradient end color")) { i ->
                    if (i == 5) palette("Gradient end color") { color -> canvas.updateSelected { it.copy(gradient = true, gradientColor = color) } }
                    else canvas.updateSelected { it.copy(gradient = i != 0, gradientDirection = arrayOf("right","right","left","down","up")[i]) }
                } },
                "Border" to { choices("Border", arrayOf("Toggle border", "Width", "Color")) { i ->
                    when (i) {
                        0 -> canvas.updateSelected { it.copy(outline = !it.outline, radiusDp = if (it.kind == CanvasItemKind.BUTTON) it.radiusDp else it.radiusDp.coerceAtLeast(0f)) }
                        1 -> canvas.selectedItem()?.let { c -> slider("Border width dp", 0, 20, c.borderWidth.toInt()) { v -> canvas.updateSelected { it.copy(outline = v > 0, borderWidth = v.toFloat(), radiusDp = if (it.kind == CanvasItemKind.BUTTON) it.radiusDp else it.radiusDp.coerceAtLeast(0f)) } } }
                        else -> palette("Border color") { color -> canvas.updateSelected { it.copy(outline = true, borderColor = color, radiusDp = if (it.kind == CanvasItemKind.BUTTON) it.radiusDp else it.radiusDp.coerceAtLeast(0f)) } }
                    }
                } },
            )
            propertyRow(
                "Shadow settings" to { choices("Shadow settings", arrayOf("Toggle", "Blur", "Color", "Offset X", "Offset Y")) { i ->
                    val c = canvas.selectedItem() ?: return@choices
                    when (i) {
                        0 -> canvas.updateSelected { it.copy(shadow = !it.shadow) }
                        1 -> slider("Shadow blur", 0, 24, c.shadowRadius.toInt()) { v -> canvas.updateSelected { it.copy(shadow = v > 0, shadowRadius = v.toFloat()) } }
                        2 -> palette("Shadow color") { color -> canvas.updateSelected { it.copy(shadow = true, shadowColor = color) } }
                        3 -> slider("Shadow X", -24, 24, c.shadowX.toInt()) { v -> canvas.updateSelected { it.copy(shadow = true, shadowX = v.toFloat()) } }
                        4 -> slider("Shadow Y", -24, 24, c.shadowY.toInt()) { v -> canvas.updateSelected { it.copy(shadow = true, shadowY = v.toFloat()) } }
                    }
                } },
                "Image fit" to { if (canvas.selectedItem()?.kind == CanvasItemKind.IMAGE) choices("Image fit", arrayOf("Fit", "Crop", "Stretch")) { i -> canvas.updateSelected { it.copy(imageFit = arrayOf("fit", "crop", "stretch")[i]) } } else host.toast("Select an image") },
                "Replace image" to { val chosen = canvas.selectedItem(); if (chosen != null && chosen.kind == CanvasItemKind.IMAGE) host.pickLaunchLayerImage { uri -> if (editorOpen && canvas.selectedItem()?.id == chosen.id) canvas.updateSelected { it.copy(imageUri = uri.toString()) } } else host.toast("Select an image") },
            )
            drawerPanel.addView(ui.text("Button fill animation", 14f, Palette.TEXT, Ui.Weight.BOLD))
            fun withButton(action: () -> Unit) { if (canvas.selectedItem()?.kind == CanvasItemKind.BUTTON) action() else host.toast("Select a button") }
            propertyRow(
                "Fill style" to { withButton { choices("Fill animation style", arrayOf("Wipe", "Fade", "None")) { i -> canvas.updateSelected { it.copy(fillMode = arrayOf("wipe","fade","none")[i]) }; canvas.playSelectedFill() } } },
                "Direction" to { withButton { choices("Fill animation direction", arrayOf("Left to right", "Right to left", "Top to bottom", "Bottom to top")) { i -> canvas.updateSelected { it.copy(fillDirection = arrayOf("right","left","down","up")[i]) }; canvas.playSelectedFill() } } },
                "Duration" to { withButton { canvas.selectedItem()?.let { c -> slider("Fill duration ms (launch stays 3s)", 500, 3000, c.fillDurationMs) { v -> canvas.updateSelected { it.copy(fillDurationMs = v) } } } } },
            )
            propertyRow(
                "Fill start color" to { withButton { palette("Animation start color") { color -> canvas.updateSelected { it.copy(fillColor = color) }; canvas.playSelectedFill() } } },
                "Fill end color" to { withButton { palette("Animation end color") { color -> canvas.updateSelected { it.copy(fillColorEnd = color) }; canvas.playSelectedFill() } } },
                "Preview fill" to { withButton { canvas.playSelectedFill() } },
            )
            propertyRow("Theme fill colors" to { withButton { canvas.updateSelected { it.copy(fillColor = null, fillColorEnd = null) }; canvas.playSelectedFill() } })

            // PixelLab-style exact pixel position nudge bar (1 px -> 600 px slider!)
            drawerPanel.addView(stepLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(6) })
            val stepSeek = android.widget.SeekBar(host).apply {
                max = 599
                progress = nudgeStepPx - 1
            }
            stepSeek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                    nudgeStepPx = p + 1
                    stepLabel.text = "Move step: $nudgeStepPx px"
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) = Unit
            })
            drawerPanel.addView(stepSeek)
            val relPosPanel = LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(2))
                background = ui.rounded(Palette.INSET, 14, Palette.BORDER)
            }
            val relTitle = ui.text("Relative Position", 11f, Palette.MUTED, Ui.Weight.BOLD).apply {
                gravity = Gravity.CENTER
            }
            val relRow1 = LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                addView(miniBtn("|←  Left") { canvas.alignSelected(horizontal = -1) }, LinearLayout.LayoutParams(0, ui.dp(42), 1f).apply { marginEnd = ui.dp(4) })
                addView(miniBtn("→|← Center H") { canvas.alignSelected(horizontal = 0) }, LinearLayout.LayoutParams(0, ui.dp(42), 1f).apply { marginEnd = ui.dp(4) })
                addView(miniBtn("→|  Right") { canvas.alignSelected(horizontal = 1) }, LinearLayout.LayoutParams(0, ui.dp(42), 1f))
            }
            val relRow2 = LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                addView(miniBtn("↑̄  Top") { canvas.alignSelected(vertical = -1) }, LinearLayout.LayoutParams(0, ui.dp(42), 1f).apply { marginEnd = ui.dp(4) })
                addView(miniBtn("↓/↑ Center V") { canvas.alignSelected(vertical = 0) }, LinearLayout.LayoutParams(0, ui.dp(42), 1f).apply { marginEnd = ui.dp(4) })
                addView(miniBtn("↓̲  Bottom") { canvas.alignSelected(vertical = 1) }, LinearLayout.LayoutParams(0, ui.dp(42), 1f))
            }
            val relDone = miniBtn("✓ Done") { relPosPanel.visibility = View.GONE }
            relPosPanel.addView(relTitle)
            relPosPanel.addView(relRow1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(4) })
            relPosPanel.addView(relRow2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(4) })
            relPosPanel.addView(relDone, LinearLayout.LayoutParams(-1, ui.dp(36)).apply { topMargin = ui.dp(4) })

            val nudgeRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; contentDescription = "Nudge Element" }
            nudgeRow.addView(miniBtn("←") { canvas.nudgeSelected(-nudgeStepPx.toFloat(), 0f) }, LinearLayout.LayoutParams(0, ui.dp(40), 1f).apply { marginEnd = ui.dp(3) })
            nudgeRow.addView(miniBtn("↑") { canvas.nudgeSelected(0f, -nudgeStepPx.toFloat()) }, LinearLayout.LayoutParams(0, ui.dp(40), 1f).apply { marginEnd = ui.dp(3) })
            nudgeRow.addView(miniBtn("↓") { canvas.nudgeSelected(0f, nudgeStepPx.toFloat()) }, LinearLayout.LayoutParams(0, ui.dp(40), 1f).apply { marginEnd = ui.dp(3) })
            nudgeRow.addView(miniBtn("→") { canvas.nudgeSelected(nudgeStepPx.toFloat(), 0f) }, LinearLayout.LayoutParams(0, ui.dp(40), 1f).apply { marginEnd = ui.dp(3) })
            nudgeRow.addView(miniBtn("⌖ Rel Pos") {
                relPosPanel.visibility = if (relPosPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }, LinearLayout.LayoutParams(0, ui.dp(40), 1.45f))
            drawerPanel.addView(nudgeRow)
            drawerPanel.addView(relPosPanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(6) })

            lateinit var dialog: android.app.Dialog
            val toggleToolsBtn = ui.text("Tools ⌄", 12f, 0xFFFFFFFF.toInt(), Ui.Weight.BOLD).apply {
                setPadding(ui.dp(13), ui.dp(8), ui.dp(13), ui.dp(8))
                background = ui.pressable(Palette.ACCENT, 18, Palette.ACCENT)
            }
            val closeBtn = ui.text("✓ Done", 14f, Palette.TEXT, Ui.Weight.BOLD).apply {
                setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
                background = ui.pressable(0xCC161B22.toInt(), 18, Palette.BORDER)
                setOnClickListener { canvas.commit(); dialog.dismiss() }
            }
            val topBar = LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(6))
                addView(closeBtn)
                addView(ui.text("Launch Canvas Studio", 13f, Palette.TEXT, Ui.Weight.BOLD), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(8) })
                addView(toggleToolsBtn)
            }

            val actionBar = LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(ui.dp(6), ui.dp(4), ui.dp(6), ui.dp(4))
                background = ui.rounded(Palette.SURFACE, 12, Palette.BORDER)
                addView(miniBtn("Cancel edit") { canvas.cancelSelection(); drawerScroll.visibility = View.GONE; toolsExpanded = false; toggleToolsBtn.text = "Tools ⌃" }, LinearLayout.LayoutParams(0, ui.dp(44), 1f))
                addView(miniBtn("Apply edit") { canvas.applySelection(); drawerScroll.visibility = View.GONE; toolsExpanded = false; toggleToolsBtn.text = "Tools ⌃" }, LinearLayout.LayoutParams(0, ui.dp(44), 1f))
                addView(miniBtn("Undo") { canvas.undoSelection() }, LinearLayout.LayoutParams(0, ui.dp(44), .7f))
                addView(miniBtn("Discard all") { dialog.dismiss() }, LinearLayout.LayoutParams(0, ui.dp(44), 1f))
            }
            root.addView(topBar, LinearLayout.LayoutParams(-1, -2))
            root.addView(canvas, LinearLayout.LayoutParams(-1, 0, 1f))
            root.addView(drawerScroll, LinearLayout.LayoutParams(-1, 0))
            root.addView(actionBar, LinearLayout.LayoutParams(-1, -2))
            fun resizeDock() {
                val available = (root.height - topBar.height - actionBar.height).coerceAtLeast(0)
                val target = (available * .46f).toInt()
                if (drawerScroll.layoutParams.height != target) {
                    drawerScroll.layoutParams.height = target
                    drawerScroll.requestLayout()
                }
            }
            root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> resizeDock() }
            root.post { resizeDock() }
            toggleToolsBtn.setOnClickListener {
                toolsExpanded = !toolsExpanded
                drawerScroll.visibility = if (toolsExpanded) View.VISIBLE else View.GONE
                toggleToolsBtn.text = if (toolsExpanded) "Tools ⌄" else "Tools ⌃"
            }

            openTools = {
                toolsExpanded = true
                drawerScroll.visibility = View.VISIBLE
                toggleToolsBtn.text = "Tools ⌄"
            }
            refreshChips?.invoke()
            syncStyleButtons?.invoke()

            dialog = android.app.Dialog(host, android.R.style.Theme_Black_NoTitleBar_Fullscreen).apply {
                setContentView(root)
                setOnDismissListener { editorOpen = false; host.onLaunchCustomFontImported = null }
                window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
            dialog.show()
            SettingsSearchFocus.reveal(root, searchAnchor)
        }
        launchSearchEditor = { anchor -> editorDialog(anchor) }
        return SettingsPage(host, "Launch Screen Studio", listOf(
            ui.card(
                ui.text("Design your launch screen visually", 17f, Palette.TEXT, Ui.Weight.BOLD),
                ui.text("Move every element freely, pinch to resize, import fonts and style the launch button. Use Apply edit to keep a layer change, Cancel edit to undo it, or Done to save your entire design for the next launch.", 12f, Palette.MUTED),
                ui.button("Open visual canvas editor", Ui.Btn.PRIMARY, 48) { editorDialog() },
                ui.button(if (prefs.customThemeImage.isNullOrBlank()) "Choose background image" else "Change background image", Ui.Btn.SECONDARY, 44) { host.pickCustomThemeImage() },
                ui.button("Edit title", Ui.Btn.SECONDARY, 42) { editText("Main title", prefs.launchTitle, "Blank hides title") { prefs.launchTitle = it } },
                ui.button("Edit subtitle", Ui.Btn.SECONDARY, 42) { editText("Subtitle", prefs.launchSubtitle, "Blank hides subtitle") { prefs.launchSubtitle = it } },
                ui.button("Edit button label", Ui.Btn.SECONDARY, 42) { editText("Button label", prefs.launchButtonText, "Let's ride") { prefs.launchButtonText = it } },
                ui.button("Reset launch screen design", Ui.Btn.SECONDARY, 42) {
                    prefs.launchTitle = "SuperAccess"; prefs.launchSubtitle = "by Mayuresh"
                    prefs.launchButtonText = "LET'S RIDE   ›"
                    prefs.launchTitleX = .5f; prefs.launchTitleY = .12f; prefs.launchTitleScale = 1f
                    prefs.launchSubtitleX = .5f; prefs.launchSubtitleY = .22f; prefs.launchSubtitleScale = 1f
                    prefs.launchButtonX = .5f; prefs.launchButtonY = .86f; prefs.launchButtonScale = 1f
                    prefs.launchTextColor = android.graphics.Color.WHITE
                    prefs.launchButtonColor = 0xCC171D1A.toInt()
                    prefs.launchButtonTextColor = android.graphics.Color.WHITE
                    prefs.launchButtonHeight = 60f; prefs.launchButtonRadius = 40f; prefs.launchButtonOutline = true
                    prefs.launchFont = "global"; prefs.launchAnimation = "pulse"; prefs.launchCanvasItemsJson = ""
                    host.showSettingsPage(PAGE_LAUNCH)
                },
                gapDp = 12,
            ),
        ))
    }

    private fun themeSample(design: VisualTheme): View = android.widget.ImageView(ui.ctx).apply {
        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
        setImageResource(design.thumbnail)
        background = ui.rounded(Palette.SHEET, 9)
        clipToOutline = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun appearancePreview(): View {
        val selected = ui.text("Ride", 12f, Palette.ACCENT_SOFT, Ui.Weight.BOLD).apply { gravity = Gravity.CENTER }
        val navigation = ui.segmented(listOf("Ride", "Maps", "Settings"), 0, padDp = 5, fill = true) {
            selected.text = listOf("Ride", "Maps", "Settings")[it]
        }.apply { background = ui.themedSurface(Palette.NAV_BG, 12, PanelRole.NAVIGATION) }
        return ui.vstack(7,
            ui.text("Live Preview", 14f, Palette.TEXT, Ui.Weight.BOLD),
            ui.card(
                ui.row("Navigation & Voice", "Alerts on",
                    leading = ui.iconTile(R.drawable.ic_turn_right, 34, 18, Palette.ACCENT_SOFT, Palette.ACCENT_BG, 9)),
                ui.switchRow("Voice guidance", null, true) { selected.text = if (it) "Voice on" else "Voice off" },
                ui.hstack(7,
                    ui.button("Start Ride", Ui.Btn.PRIMARY, 42) { selected.text = "Ride selected" },
                    selected,
                ).apply { gravity = Gravity.CENTER_VERTICAL },
                navigation,
                gapDp = 5, padDp = 11, radiusDp = 13,
            ),
        )
    }

    private fun appearancePage(): SettingsPage {
        data class ThemeOpt(val id: Int, val label: String, val bg: Int, val card: Int, val dot: Int)
        val options = listOf(
            ThemeOpt(Prefs.THEME_SYSTEM, "System", 0xFF141824.toInt(), 0xFF22283A.toInt(), Palette.ACCENT),
            ThemeOpt(Prefs.THEME_DARK, "Midnight", 0xFF070A10.toInt(), 0xFF151B28.toInt(), 0xFF60A5FA.toInt()),
            ThemeOpt(Prefs.THEME_AMOLED, "AMOLED", 0xFF000000.toInt(), 0xFF0E1015.toInt(), 0xFF94A3B8.toInt()),
            ThemeOpt(Prefs.THEME_LIGHT, "Light", 0xFFF2F4F9.toInt(), 0xFFFFFFFF.toInt(), 0xFF2563EB.toInt()),
            ThemeOpt(Prefs.THEME_NORDIC, "Nordic Slate", 0xFF0C131E.toInt(), 0xFF182436.toInt(), 0xFF38BDF8.toInt()),
            ThemeOpt(Prefs.THEME_CRIMSON, "Crimson", 0xFF10070B.toInt(), 0xFF241118.toInt(), 0xFFFB7185.toInt()),
            ThemeOpt(Prefs.THEME_FOREST, "Forest", 0xFF06110E.toInt(), 0xFF12261E.toInt(), 0xFF34D399.toInt()),
            ThemeOpt(Prefs.THEME_PAPER, "Warm Paper", 0xFFF5F1E8.toInt(), 0xFFFFFDF8.toInt(), 0xFFB45309.toInt()),
            ThemeOpt(Prefs.THEME_NEUMORPHIC, "Neumorphism", 0xFF1A1F2B.toInt(), 0xFF262D3E.toInt(), 0xFF7D93BD.toInt()),
            ThemeOpt(Prefs.THEME_GLASSMORPHIC, "Glassmorphism", 0xFF0A0F24.toInt(), 0x40FFFFFF, 0xFF7FE0FF.toInt()),
            ThemeOpt(Prefs.THEME_SKEUOMORPHIC, "Skeuomorphism", 0xFF14161A.toInt(), 0xFF333842.toInt(), 0xFFFBBF24.toInt()),
            ThemeOpt(Prefs.THEME_POLYMORPHIC, "Polymorphism", 0xFF0C0C1A.toInt(), 0xFF282046.toInt(), 0xFFFF4F8B.toInt()),
        )
        val themeGrid = ui.vstack(8)
        options.chunked(2).forEach { pair ->
            val row = LinearLayout(ui.ctx).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { idx, opt ->
                val chosen = prefs.theme == opt.id
                val swatch = LinearLayout(ui.ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10))
                    background = ui.themedPressable(
                        if (chosen) Palette.SURFACE else Palette.INSET,
                        10,
                        PanelRole.CHOOSER,
                        if (chosen) Palette.ACCENT_MID else Palette.BORDER,
                    )
                    isClickable = true
                    isFocusable = true
                    addView(
                        FrameLayout(ui.ctx).apply {
                            background = ui.rounded(opt.bg, 8, opt.dot)
                            addView(
                                View(ui.ctx).apply { background = ui.rounded(opt.card, 4) },
                                FrameLayout.LayoutParams(ui.dp(14), ui.dp(10), Gravity.CENTER),
                            )
                        },
                        LinearLayout.LayoutParams(ui.dp(28), ui.dp(22)).apply { marginEnd = ui.dp(8) },
                    )
                    addView(
                        ui.text(opt.label, 12.5f, if (chosen) Palette.TEXT else Palette.TEXT_SOFT, if (chosen) Ui.Weight.BOLD else Ui.Weight.MEDIUM)
                            .apply { maxLines = 1 },
                    )
                    setOnClickListener { host.setThemeChoice(opt.id) }
                }
                row.addView(
                    swatch,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx == 0) marginEnd = ui.dp(8)
                    },
                )
            }
            themeGrid.addView(row)
        }
        val graphicThemes = ui.vstack(8)
        VisualTheme.entries.chunked(2).forEach { designs ->
            val row = LinearLayout(ui.ctx).apply { orientation = LinearLayout.HORIZONTAL }
            for ((index, design) in designs.withIndex()) {
                val selected = prefs.visualTheme == design.id
                val card = ui.vstack(6).apply {
                    isClickable = true
                    isFocusable = true
                    isSelected = selected
                    contentDescription = "${design.title}, ${design.fontName}" +
                        if (selected) ", selected" else ""
                    background = ui.themedPressable(Palette.SHEET, 13, PanelRole.CHOOSER,
                        if (selected) Palette.ACCENT else Palette.BORDER)
                    setPadding(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(10))
                    addView(themeSample(design), LinearLayout.LayoutParams(-1, ui.dp(94)))
                    addView(ui.text(design.title + if (selected) " ✓" else "", 13f, Palette.TEXT).apply {
                        typeface = VisualTheme.typeface(host, design, android.graphics.Typeface.BOLD)
                        setPadding(ui.dp(5), 0, ui.dp(5), 0)
                    })
                    addView(ui.text(design.fontName, 11f, Palette.MUTED).apply {
                        setPadding(ui.dp(5), 0, ui.dp(5), 0)
                    })
                    setOnClickListener { host.setVisualTheme(design.id) }
                }
                row.addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (index == 0) marginEnd = ui.dp(8)
                })
            }
            if (designs.size == 1) row.addView(View(ui.ctx), LinearLayout.LayoutParams(0, 1, 1f))
            graphicThemes.addView(row)
        }
        fun roleButton(label: String, role: String, selected: Int): View {
            val swatches = prefs.customThemeColors.orEmpty().split(",")
                .mapNotNull { it.toLongOrNull(16)?.toInt() }.take(6)
            val choices = swatches.ifEmpty { listOf(Palette.ACCENT, Palette.ACCENT_MID, Palette.ACCENT_END) }
            val shown = if (selected == 0) "Auto" else String.format(java.util.Locale.US, "#%06X", selected and 0xFFFFFF)
            return ui.button("$label · $shown", Ui.Btn.SECONDARY, 42) {
                val labels = choices.map { String.format(java.util.Locale.US, "#%06X", it and 0xFFFFFF) }.toTypedArray()
                ThemeDialogBuilder(host, host.dialogTheme)
                    .setTitle("Choose $label colour")
                    .setItems(labels) { _, which -> host.setCustomThemeColorRole(role, choices[which]) }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
        fun fontSlider(
            label: String,
            initial: Float,
            minimum: Float,
            maximum: Float,
            suffix: String,
            save: (Float) -> Unit,
        ): View {
            val valueText = ui.text("", 12f, Palette.ACCENT_SOFT, Ui.Weight.MEDIUM)
            fun display(value: Float): String = when (suffix) {
                "%" -> "${(value * 100).toInt()}%"
                "em" -> String.format(java.util.Locale.US, "%.2f em", value)
                else -> String.format(java.util.Locale.US, "%.2f%s", value, suffix)
            }
            valueText.text = display(initial)
            val seek = android.widget.SeekBar(ui.ctx).apply {
                ui.styleSlider(this)
                max = 100
                progress = (((initial - minimum) / (maximum - minimum)) * 100f).toInt().coerceIn(0, 100)
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
                    override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        val value = minimum + (maximum - minimum) * progress / 100f
                        save(value)
                        valueText.text = display(value)
                    }
                    override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {
                        ui.refreshTypography()
                    }
                })
            }
            return LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(LinearLayout(ui.ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(ui.text(label, 13f, Palette.TEXT, Ui.Weight.MEDIUM),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(valueText)
                })
                addView(seek, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }

        return SettingsPage(
            host, "Appearance",
            listOf(
                ui.card(
                    ui.text("Design Studio (Native)", 17f, Palette.TEXT, Ui.Weight.BOLD),
                    ui.text("CSS-like controls for buttons, cards, texts, images, shadows X/Y/Z, gradients, animations, Home Screen order, Bottom Bar & per-screen ⋮ styles.", 12f, Palette.MUTED),
                    ui.hstack(6,
                        ui.button("Design Tokens", Ui.Btn.PRIMARY, 42) { DesignStudio.showGlobalTokensSheet(host) },
                        ui.button("Home Order", Ui.Btn.SECONDARY, 42) { DesignStudio.showHomeReorderSheet(host) },
                        weighted = true,
                    ),
                    ui.hstack(6,
                        ui.button("Bottom Bar", Ui.Btn.SECONDARY, 42) { DesignStudio.showTabBarStudioSheet(host) },
                        ui.button("Screen ⋮ Style", Ui.Btn.SECONDARY, 42) { DesignStudio.showScreenSheet(host, MainActivity.Tab.SETTINGS) },
                        weighted = true,
                    ),
                    ui.hstack(6,
                        ui.button("Export / Drive", Ui.Btn.SECONDARY, 40) { host.exportStylePack() },
                        ui.button("Import Pack", Ui.Btn.SECONDARY, 40) { host.importStylePack() },
                        weighted = true,
                    ),
                    gapDp = 8, padDp = 14, radiusDp = 16,
                ),
                ui.card(
                    ui.text("Theme Style", 17f, Palette.TEXT, Ui.Weight.BOLD),
                    graphicThemes,
                    ui.button(if (prefs.visualTheme == 0) "Classic ✓" else "Classic", Ui.Btn.SECONDARY, 42) {
                        host.setVisualTheme(0)
                    }.apply {
                        background = ui.themedPressable(Palette.INSET, 11, PanelRole.CHOOSER,
                            if (prefs.visualTheme == 0) Palette.ACCENT else Palette.BORDER)
                    },
                    if (VisualTheme.find(prefs.visualTheme) != null) ui.button("Preview launch wallpaper", Ui.Btn.SECONDARY, 44) {
                        LaunchExperience.show(host, prefs)
                    }.apply { background = ui.themedPressable(Palette.INSET, 11, PanelRole.CHOOSER) }
                    else View(ui.ctx).apply { visibility = View.GONE },
                    ui.text("Colour Mode", 15f, Palette.TEXT, Ui.Weight.BOLD),
                    themeGrid,
                    ui.text("Decoration Intensity", 15f, Palette.TEXT, Ui.Weight.BOLD),
                    ui.segmented(listOf("Minimal", "Balanced", "Expressive"), prefs.themeIntensity, padDp = 5, fill = true) {
                        host.setThemeIntensity(it)
                    },
                    ui.switchRow("Decorative Backgrounds", "Artwork in panels and behind screens",
                        prefs.themeDecorations, host::setThemeDecorations),
                    appearancePreview(),
                    ui.vstack(
                        2,
                        ui.text("Accent", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
                        ui.text(
                            if (Accents.wallpaperSupported) "Colours for the gauge, rings and buttons. Wallpaper takes them from your phone's wallpaper."
                            else "Colours for the gauge, rings and buttons",
                            12f, Palette.MUTED,
                        ),
                    ),
                    ui.accentPicker(prefs.accent) { host.setAccentChoice(it) },
                    if (VisualTheme.find(prefs.visualTheme) != null) ui.button("Use theme accent", Ui.Btn.SECONDARY, 42) {
                        host.setAccentChoice(VisualTheme.ACCENT_KEY)
                    } else View(ui.ctx).apply { visibility = View.GONE },
                    ui.text("Custom image theme", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
                    ui.text("Choose any photo. Colours are analysed on this phone and can be customised later.", 12f, Palette.MUTED),
                    LinearLayout(ui.ctx).apply {
                        gravity = Gravity.CENTER
                        setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
                        background = ui.pressable(Palette.ACCENT_BG, 10, Palette.ACCENT)
                        isClickable = true
                        isFocusable = true
                        addView(ui.text(if (prefs.customThemeImage.isNullOrBlank()) "Choose background image" else "Change background image", 13f, Palette.TEXT, Ui.Weight.MEDIUM))
                        setOnClickListener { host.pickCustomThemeImage() }
                    },
                    if (!prefs.customThemeColors.isNullOrBlank()) {
                        val swatches = prefs.customThemeColors!!.split(",").mapNotNull { it.toLongOrNull(16)?.toInt() }
                        LinearLayout(ui.ctx).apply {
                            orientation = LinearLayout.HORIZONTAL
                            swatches.take(6).forEach { color ->
                                addView(View(ui.ctx).apply {
                                    background = ui.rounded(color, 8, Palette.BORDER)
                                    isClickable = true
                                    contentDescription = "Use detected colour as primary accent"
                                    setOnClickListener { host.setCustomThemeAccent(color) }
                                }, LinearLayout.LayoutParams(ui.dp(34), ui.dp(28)).apply { marginEnd = ui.dp(6) })
                            }
                        }
                    } else ui.text("No custom image selected yet.", 12f, Palette.MUTED),
                    ui.text("Colour roles", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
                    ui.text("Set the background, secondary accent and highlight independently using colours detected in your image.", 12f, Palette.MUTED),
                    *listOf(
                        roleButton("Background", "background", prefs.customThemeBackground),
                        roleButton("Secondary accent", "secondary", prefs.customThemeSecondary),
                        roleButton("Highlight", "highlight", prefs.customThemeHighlight),
                    ).toTypedArray(),
                    ui.text("Typography", 15f, Palette.TEXT, Ui.Weight.MEDIUM),
                    ui.text("Control the typeface and how every screen reads. Imported fonts stay on this phone.", 12f, Palette.MUTED),
                    ui.button("Font style · " + when (prefs.fontStyle) {
                        "theme" -> VisualTheme.find(prefs.visualTheme)?.fontName ?: "System"
                        "custom" -> "Imported"
                        "rounded" -> "Rounded"
                        "serif" -> "Serif"
                        "mono" -> "Monospace"
                        "condensed" -> "Condensed"
                        else -> "System"
                    }, Ui.Btn.SECONDARY, 42) {
                        val choices = if (prefs.customFontPath.isNullOrBlank()) {
                            arrayOf("Theme font", "System", "Rounded", "Serif", "Monospace", "Condensed")
                        } else {
                            arrayOf("Theme font", "System", "Rounded", "Serif", "Monospace", "Condensed", "Imported font")
                        }
                        val keys = if (prefs.customFontPath.isNullOrBlank()) {
                            arrayOf("theme", "system", "rounded", "serif", "mono", "condensed")
                        } else {
                            arrayOf("theme", "system", "rounded", "serif", "mono", "condensed", "custom")
                        }
                        ThemeDialogBuilder(host, host.dialogTheme)
                            .setTitle("Choose font style")
                            .setItems(choices) { _, which -> host.chooseFontStyle(keys[which]) }
                            .setNegativeButton("Cancel", null)
                            .show()
                    },
                    ui.button(if (prefs.customFontPath.isNullOrBlank()) "Import TTF / OTF font" else "Replace imported font", Ui.Btn.SECONDARY, 42) {
                        host.pickCustomFont()
                    },
                    ui.button("Reset typography to System defaults", Ui.Btn.SECONDARY, 42) {
                        host.resetTypography()
                    },
                    ui.text("Aa Bb 123 · Map search preview", 18f, Palette.TEXT, Ui.Weight.MEDIUM),
                    fontSlider("Font size", prefs.fontSizeScale, 0.75f, 1.5f, "×") { prefs.fontSizeScale = it },
                    fontSlider("Font opacity", prefs.fontOpacity, 0.35f, 1f, "%") { prefs.fontOpacity = it },
                    fontSlider("Line spacing", prefs.fontLineSpacing, 0.9f, 1.6f, "×") { prefs.fontLineSpacing = it },
                    fontSlider("Letter spacing", prefs.fontLetterSpacing, -0.05f, 0.2f, "em") { prefs.fontLetterSpacing = it },
                    ui.text("Smart text contrast · Automatic", 13f, Palette.TEXT, Ui.Weight.MEDIUM),
                    ui.text("Text switches between light and dark automatically using the selected background's brightness. No manual adjustment needed.", 12f, Palette.MUTED),
                    ui.text("Fuel and warning colours stay consistent across themes.", 12f, Palette.MUTED),
                    gapDp = 14,
                ),
            ),
        )
    }

    private fun updatesPage(): SettingsPage {
        val updates = UpdatesSection(host)
        return SettingsPage(host, "Updates", updates.views, showHook = { updates.onShow() }, hideHook = { updates.onHide() })
    }

    private fun backupPage(): SettingsPage {
        val fileValue = ui.text("", 12f, Palette.MUTED)
        val lastValue = ui.text("", 12f, Palette.MUTED)
        val invScooter = ui.text("Loading…", 12.5f, Palette.TEXT_SOFT)
        val invRides = ui.text("Loading…", 12.5f, Palette.TEXT_SOFT)
        val invRoadSense = ui.text("Loading…", 12.5f, Palette.TEXT_SOFT)
        val invOther = ui.text("Loading…", 12.5f, Palette.TEXT_SOFT)
        val invSize = ui.text("", 12f, Palette.ACCENT_SOFT, Ui.Weight.MEDIUM)
        val busy = arrayOf(false)

        fun refresh() {
            val folder = prefs.backupFolder?.let { android.net.Uri.parse(it) }
            fileValue.text = if (folder == null) "Not chosen yet (auto-snapshot still runs locally)"
            else com.mayureshraval.accessnav.backup.Backup.displayName(host, folder, tree = true) ?: "Chosen folder"
            val last = prefs.backupUri?.let { com.mayureshraval.accessnav.backup.Backup.displayName(host, android.net.Uri.parse(it), tree = false) }
            lastValue.text = if (prefs.backupLastAt > 0) {
                listOfNotNull(whenText(prefs.backupLastAt), sizeText(prefs.backupLastSize), last).joinToString(" · ")
            } else "Never"
            lastValue.setTextColor(if (prefs.backupLastAt > 0) Palette.OK else Palette.MUTED)
            Thread {
                val inv = com.mayureshraval.accessnav.backup.Backup.inspectInventory(host)
                host.runOnUiThread {
                    val odoStr = inv.odoKm?.let { "$it km odo" } ?: "Odo not recorded yet"
                    val barsStr = inv.fuelBars?.let { "$it/5 fuel bars" } ?: "Fuel synced"
                    invScooter.text = "Scooty & Odo: $odoStr · $barsStr · ${inv.fuelEntries} fill-ups · ${inv.maintItems} reminders"
                    invRides.text = "Rides: ${inv.trips} trips (${String.format(java.util.Locale.US, "%.1f", inv.totalKm)} km) · ${inv.routes} route maps · ${inv.rideEvents} event logs"
                    invRoadSense.text = "RoadSense: ${inv.rsEvents} events · ${inv.rsLabels} verified labels · ${inv.rsSamples} samples · ${inv.rsCorrections} corrections"
                    invOther.text = "Also included: ${inv.papers} papers · ${inv.entrances} saved entrances · ${inv.recentSearches} searches · avatar, fonts & settings"
                    invSize.text = "Estimated raw size: ${sizeText(inv.estimatedBytes)} (compressed smaller as .zip)"
                }
            }.start()
        }

        fun backUp() {
            if (busy[0]) return
            busy[0] = true
            host.toast("Backing up…")
            Thread {
                val ok = com.mayureshraval.accessnav.backup.Backup.toSavedFolder(host)
                com.mayureshraval.accessnav.backup.Backup.writeAutoSnapshot(host)
                host.runOnUiThread {
                    busy[0] = false
                    refresh()
                    if (ok) host.toast("Complete backup saved") else {
                        host.toast("Couldn't save to the folder. Pick the folder again.")
                        prefs.backupFolder = null
                        refresh()
                    }
                }
            }.start()
        }

        fun saveToFiles() {
            if (busy[0]) return
            val suggested = com.mayureshraval.accessnav.backup.Backup
                .fileName(System.currentTimeMillis())
                .replace("MayureshNav-", "MayureshNav-Complete-")
            host.saveBackupFile(suggested) { uri ->
                if (uri == null) return@saveBackupFile
                busy[0] = true
                host.toast("Saving complete backup…")
                Thread {
                    runCatching {
                        val out = host.contentResolver.openOutputStream(uri, "wt")
                            ?: error("Couldn't open selected file for writing")
                        out.use { com.mayureshraval.accessnav.backup.Backup.write(host, it) }
                    }.onSuccess { info ->
                        prefs.backupLastAt = info.createdAt
                        prefs.backupLastSize = info.bytes
                        val name = com.mayureshraval.accessnav.backup.Backup.displayName(host, uri, tree = false) ?: suggested
                        host.runOnUiThread {
                            busy[0] = false
                            refresh()
                            host.toast("Saved $name (${sizeText(info.bytes)})")
                        }
                    }.onFailure { err ->
                        host.runOnUiThread {
                            busy[0] = false
                            host.toast("Save failed: ${err.message}")
                        }
                    }
                }.start()
            }
        }

        fun exportAndShare() {
            if (busy[0]) return
            busy[0] = true
            host.toast("Preparing complete backup .zip…")
            Thread {
                runCatching {
                    com.mayureshraval.accessnav.backup.Backup.exportShareZip(host)
                }.onSuccess { file ->
                    host.runOnUiThread {
                        busy[0] = false
                        val uri = android.net.Uri.parse("content://${ShareFileProvider.authority(host)}/${file.name}")
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "application/zip"
                            putExtra(android.content.Intent.EXTRA_SUBJECT, "AccessNav Complete Backup (${file.name})")
                            putExtra(android.content.Intent.EXTRA_STREAM, uri)
                            clipData = android.content.ClipData.newRawUri("Complete Backup", uri)
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        host.startActivity(
                            android.content.Intent.createChooser(send, "Share Complete Backup")
                                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        )
                    }
                }.onFailure { err ->
                    host.runOnUiThread {
                        busy[0] = false
                        host.toast("Export failed: ${err.message}")
                    }
                }
            }.start()
        }

        fun choose(thenBackUp: Boolean) {
            host.chooseBackupFolder { uri ->
                if (uri == null) return@chooseBackupFolder
                com.mayureshraval.accessnav.backup.Backup.keepAccess(host, uri)
                prefs.backupFolder = uri.toString()
                refresh()
                if (thenBackUp) backUp()
            }
        }

        fun restore() = host.restoreFromBackup()

        val fileRow = ui.row("Backup Folder", null, ui.text("Change", 13f, Palette.ACCENT_SOFT, Ui.Weight.MEDIUM)).apply {
            ((getChildAt(0) as? LinearLayout) ?: this).addView(fileValue)
            isClickable = true
            isFocusable = true
            setOnClickListener { choose(thenBackUp = false) }
        }
        val inventoryCard = ui.card().apply {
            addView(ui.text("What's Included In Complete Export", 14f, Palette.TEXT, Ui.Weight.BOLD))
            addView(invScooter)
            addView(invRides)
            addView(invRoadSense)
            addView(invOther)
            addView(invSize)
        }
        return SettingsPage(
            host, "Backup & Restore",
            listOf(
                inventoryCard,
                ui.button("Save Backup To Files / Device (.zip)", Ui.Btn.PRIMARY, 50) { saveToFiles() },
                ui.button("Share Complete Backup (.zip)", Ui.Btn.SECONDARY, 48) { exportAndShare() },
                ui.listCard(
                    fileRow,
                    ui.row("Last Backup").apply { ((getChildAt(0) as? LinearLayout) ?: this).addView(lastValue) },
                    ui.switchRow("Auto-Backup Rides & Engine Off", "Saves a fresh complete backup after each ride or key shutoff", prefs.backupAfterTrip) {
                        prefs.backupAfterTrip = it
                        if (it && prefs.backupFolder == null) choose(thenBackUp = true)
                    },
                ),
                ui.button("Back Up To Folder Now", Ui.Btn.SECONDARY, 48) { if (prefs.backupFolder == null) choose(thenBackUp = true) else backUp() },
                ui.button("Restore From Backup", Ui.Btn.SECONDARY, 48) { restore() },
                ui.text(
                    "Use 'Save Backup To Files / Device' to save directly via Files by Google, Downloads, or any local file manager. " +
                        "Each backup contains your rides, route maps, scooter odometer & telemetry, fuel logs, maintenance reminders, " +
                        "RoadSense database & corrections, papers, saved entrances, recent searches, custom fonts, avatar, Maps API keys, " +
                        "launch wallpaper & canvas images, and settings (plus readable JSON summaries in summary/). Downloaded 3D flyover packs are skipped/preserved.",
                    12f, Palette.MUTED,
                ).apply { setPadding(ui.dp(4), 0, ui.dp(4), 0) },
            ),
            showHook = { refresh() },
        )
    }

    private fun whenText(at: Long): String {
        val zone = java.time.ZoneId.systemDefault()
        val d = java.time.Instant.ofEpochMilli(at).atZone(zone)
        val today = java.time.LocalDate.now(zone)
        val time = d.toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern(
            if (android.text.format.DateFormat.is24HourFormat(host)) "HH:mm" else "h:mm a", java.util.Locale.US,
        ))
        return when (d.toLocalDate()) {
            today -> "today, $time"
            today.minusDays(1) -> "yesterday, $time"
            else -> d.toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.US)) + ", $time"
        }
    }

    private fun sizeText(bytes: Long): String = when {
        bytes >= 1_048_576 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_048_576.0)
        bytes >= 1024 -> "${bytes / 1024} KB"
        else -> "$bytes B"
    }

    private fun troubleshootingPage(): SettingsPage {
        val arrowStatus = ui.text("", 13f, Palette.MUTED)
        val reload = ui.navRow("Reload Maps Arrows", "Tap To Load") {}
        val reloadValue = reload.getChildAt(reload.childCount - 1) as? TextView
        reload.setOnClickListener {
            reloadValue?.text = "Loading…"
            Thread {
                val n = MapsIconTemplates.matcher(host).size
                reload.post { reloadValue?.text = "$n Loaded" }
            }.start()
        }
        val dashTest = ui.row("Dash Test", "Check turn icons and text on your dash", ui.text("›", 20f, Palette.MUTED)).apply {
            isClickable = true
            isFocusable = true
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Palette.RIPPLE), null, ui.rounded(android.graphics.Color.WHITE, 8),
            )
            setOnClickListener { host.showDashTest() }
        }
        return SettingsPage(
            host, "Troubleshooting",
            listOf(
                ui.listCard(
                    dashTest,
                    ui.row("Arrow Status", "What SuperAccess is sending to the dash right now", arrowStatus),
                    ui.row("Traffic Side", "Decides roundabout and U-turn icons",
                        ui.segmented("Left", "Right", if (prefs.leftHandTraffic) 0 else 1) { prefs.leftHandTraffic = it == 0 }),
                    reload,
                    ui.navRow("View Log") { host.showLogDialog() },
                    ui.navRow("Share Log") { host.shareLog() },
                ),
                ui.text("Right-hand traffic uses roundabout icons 47 and up, which some dashes (e.g. Gixxer SF 250) leave blank.", 12f, Palette.WARN)
                    .apply { setPadding(ui.dp(4), 0, ui.dp(4), 0) },
            ),
            showHook = {
                val nav = NavRepository.current
                val ready = DashService.linkState == ClusterLink.State.READY
                arrowStatus.text = when {
                    !ready -> "Not Connected"
                    nav == null -> "Clock Only"
                    else -> "Sending · " + when (nav.iconSource) {
                        "maps-icon" -> "Maps Arrow"
                        "text" -> "Instruction Text"
                        "previous" -> "Previous Turn"
                        else -> "None"
                    }
                }
                arrowStatus.setTextColor(if (ready) Palette.OK else Palette.MUTED)
            },
        )
    }

    companion object {
        const val PAGE_RIDER = SettingsKeys.RIDER
        const val PAGE_DASH = SettingsKeys.DASH
        const val PAGE_MAPS = SettingsKeys.MAPS
        const val PAGE_CALLS = SettingsKeys.CALLS
        const val PAGE_MESSAGES = SettingsKeys.MESSAGES
        const val PAGE_APPEARANCE = SettingsKeys.APPEARANCE
        const val PAGE_LAUNCH = SettingsKeys.LAUNCH
        const val PAGE_UPDATES = SettingsKeys.UPDATES
        const val PAGE_BACKUP = SettingsKeys.BACKUP
        const val PAGE_TROUBLESHOOTING = SettingsKeys.TROUBLESHOOTING
        const val PAGE_CHECKLIST = SettingsKeys.CHECKLIST
        const val PAGE_FAKE_ALERTS = "fake_alerts"

        /** Mayuresh Sim's Fake Alerts page; null in the real app. */
        @Volatile var fakeAlertsPage: ((MainActivity) -> SettingsPage)? = null
    }
}

/** One page under Settings, with a ‹ back to the menu. */
class SettingsPage(
    host: MainActivity,
    title: String,
    content: List<View>,
    private val showHook: () -> Unit = {},
    private val hideHook: () -> Unit = {},
) : Screen(host) {

    override val view: View

    init {
        val back = ui.text("‹", 30f, Palette.TEXT).apply {
            StudioNodes.mark(this, "back-to-settings", StudioIdentity.Policy.PROTECTED)
            isClickable = true
            isFocusable = true
            contentDescription = "Back to Settings"
            setPadding(ui.dp(4), 0, ui.dp(14), ui.dp(4))
            setOnClickListener { host.showTab(MainActivity.Tab.SETTINGS) }
        }
        val header = LinearLayout(ui.ctx).apply {
            StudioNodes.mark(this, "page-header")
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            if (ThemeDecor.design != null) {
                background = ui.themedSurface(Palette.INSET, 14, PanelRole.HEADER)
                setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
            }
            addView(back)
            addView(ui.title(title, 22f))
        }
        view = host.page(header, *content.toTypedArray())
    }

    override fun onShow() = showHook()

    override fun onHide() = hideHook()
}
