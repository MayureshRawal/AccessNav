package com.mayureshraval.accessnav.ui

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.palette.graphics.Palette as ImagePalette
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.mayureshraval.accessnav.R
import com.mayureshraval.accessnav.nav.MapsIconTemplates
import com.mayureshraval.accessnav.nav.MapsNavListener
import com.mayureshraval.accessnav.service.DashService
import com.mayureshraval.accessnav.update.Updater
import com.mayureshraval.accessnav.util.AppLog
import com.mayureshraval.accessnav.util.Places
import com.mayureshraval.accessnav.util.Prefs

/**
 * Hosts the five tabs (Ride, Trips, Fuel, Test, Settings) and the first-run Setup
 * screen. Owns everything that needs the Activity: permissions, system
 * settings screens, sharing and dialogs.
 */
class MainActivity : Activity() {

    lateinit var prefs: Prefs
        private set
    lateinit var ui: Ui
        private set

    private lateinit var content: FrameLayout
    private lateinit var tabBar: LinearLayout
    private lateinit var tabDock: FrameLayout
    private lateinit var tabBarSheetSlot: FrameLayout
    internal var tabBarEditActive: Boolean = false
    private var navInset = 0

    /** Without the tab bar (Setup or immersive Ride mode), the page itself keeps clear of the gesture bar. */
    private fun padContent() {
        content.setPadding(0, 0, 0, if (tabDock.visibility == View.VISIBLE) 0 else navInset)
    }

    fun setBottomBarHidden(hidden: Boolean) {
        if (!::tabDock.isInitialized) return
        val target = if (hidden) View.GONE else View.VISIBLE
        if (tabDock.visibility != target) {
            tabDock.visibility = target
            padContent()
        }
    }
    private val tabViews = ArrayList<Pair<Tab, LinearLayout>>()

    enum class Tab(val label: String, val icon: Int) {
        RIDE("Ride", R.drawable.ic_tab_ride),
        TRIPS("Trips", R.drawable.ic_tab_trips),
        MAPS("Maps", R.drawable.ic_turn_right),
        BIKE("Bike", R.drawable.ic_tab_bike),
        ACTIVITY("Activity", R.drawable.ic_tab_roadsense),
        SETTINGS("Settings", R.drawable.ic_tab_settings),
    }

    private val screens = HashMap<String, Screen>()
    private var current: Screen? = null
    private var currentTab: Tab? = null
    private var openedExternalTrip = -1L
    private val externalRouteListener: (com.mayureshraval.accessnav.nav.NavSnapshot?) -> Unit = { snapshot ->
        if (snapshot?.fromExternalGoogleMaps == true) runOnUiThread { openMapsForNewGoogleRide() }
    }

    private fun openMapsForNewGoogleRide(): Boolean {
        val nav = com.mayureshraval.accessnav.nav.NavRepository
        if (!resumed || !setupComplete() || !prefs.askDestinationOnGmapsNav ||
            nav.latestExternal?.fromExternalGoogleMaps != true || nav.externalTripSeq == openedExternalTrip
        ) return false
        openedExternalTrip = nav.externalTripSeq
        if (currentTab == Tab.MAPS) return false
        showTab(Tab.MAPS)
        return true
    }
    private val tabHistory = TabBackStack<Tab>()
    private var resumed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLog.attach(this)
        AppLog.installCrashLogger()
        prefs = Prefs(this)
        if (savedInstanceState == null && !intent.getBooleanExtra("skip_crash_screen", false)) {
            val prevCrash = AppLog.readLastCrash(this)
            if (!prevCrash.isNullOrBlank()) {
                super.onCreate(savedInstanceState)
                showCrashRecovery(prevCrash)
                return
            }
        }
        try {
            val mode = Palette.modeFor(this, prefs.theme)
            val light = mode == Palette.Mode.LIGHT || mode == Palette.Mode.PAPER
            Palette.apply(this, mode, prefs.accent)
            runCatching { AppIcon.apply(this, prefs.appIconColor, Palette.ACCENT) }
            setTheme(if (light) R.style.Theme_MayureshNav_Light else R.style.Theme_MayureshNav)
            super.onCreate(savedInstanceState)
            pendingRideExport = savedInstanceState?.getBundle("rideExport")?.let { TripMapExport.SaveRequest.fromBundle(it) }
            ui = Ui(this)
            setContentView(buildRoot())
            styleSystemBars(light)
            // After a theme change the app reopens on the tab it was on.
            val reopen = savedInstanceState?.getString(STATE_TAB)?.let { n -> Tab.entries.firstOrNull { it.name == n } }
            showTab(reopen ?: Tab.RIDE)
            if (reopen == Tab.SETTINGS && savedInstanceState?.getBoolean(STATE_APPEARANCE) == true) {
                showSettingsPage(SettingsScreen.PAGE_APPEARANCE)
                val scroll = current?.view as? ScrollView
                scroll?.post { scroll.scrollTo(0, savedInstanceState?.getInt(STATE_APPEARANCE_SCROLL) ?: 0) }
            }
            val afterUpdate = com.mayureshraval.accessnav.update.PostUpdate.consumeFirstLaunch(this, intent)
            if (savedInstanceState == null && !afterUpdate) {
                runCatching { LaunchExperience.show(this, prefs) }
                    .onFailure { AppLog.d("Launch", "Skipped launch overlay after error: $it") }
            }
            getSystemService(android.app.NotificationManager::class.java)
                ?.cancel(com.mayureshraval.accessnav.update.PostUpdate.NOTIFICATION)
            openRefillFrom(intent)
            openMaintenanceFrom(intent)
            openOfflineMapFrom(intent)
            com.mayureshraval.accessnav.maint.MaintNotifier.schedule(this)
            Thread { com.mayureshraval.accessnav.papers.PaperNotifier.check(applicationContext) }.start()
            // Kept for the whole time the app is open, so the Bluetooth popup also
            // closes when Bluetooth is turned on from Android's own prompt.
            val filter = android.content.IntentFilter(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(bluetoothReceiver, filter, RECEIVER_NOT_EXPORTED)
            else registerReceiver(bluetoothReceiver, filter)
        } catch (t: Throwable) {
            AppLog.saveLastCrash(this, t)
            AppLog.d("CRASH", "onCreate failed: ${android.util.Log.getStackTraceString(t)}")
            runCatching { super.onCreate(savedInstanceState) }
            showCrashRecovery(android.util.Log.getStackTraceString(t))
        }
    }

    private fun showCrashRecovery(trace: String) {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0A0F18.toInt())
            setPadding(pad, pad * 2, pad, pad)
        }
        val title = android.widget.TextView(this).apply {
            text = "SuperAccess hit a startup error"
            textSize = 20f
            setTextColor(0xFFF87171.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val hint = android.widget.TextView(this).apply {
            text = "Your rides, odometer, fuel, and RoadSense data are safe. Copy the error below to send to support, or reset only the theme/launch overlay."
            textSize = 13f
            setTextColor(0xFFCBD5E1.toInt())
            setPadding(0, pad / 2, 0, pad)
        }
        val copyBtn = android.widget.Button(this).apply {
            text = "Copy Error Log"
            setOnClickListener {
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("AccessNav Crash", trace))
                toast("Copied error log")
            }
        }
        val resetThemeBtn = android.widget.Button(this).apply {
            text = "Reset Theme & Launch Overlay"
            setOnClickListener {
                prefs.customThemeImage = null
                prefs.customThemeColors = null
                prefs.customThemeBackground = 0
                prefs.customThemeSecondary = 0
                prefs.customThemeHighlight = 0
                prefs.launchCanvasItemsJson = ""
                prefs.launchCustomFontPath = null
                prefs.theme = Prefs.THEME_DARK
                prefs.visualTheme = 0
                prefs.accent = "blue"
                AppLog.clearLastCrash(this@MainActivity)
                startActivity(Intent(this@MainActivity, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    putExtra("skip_crash_screen", true)
                })
                finish()
            }
        }
        val retryBtn = android.widget.Button(this).apply {
            text = "Continue Anyway"
            setOnClickListener {
                AppLog.clearLastCrash(this@MainActivity)
                startActivity(Intent(this@MainActivity, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    putExtra("skip_crash_screen", true)
                })
                finish()
            }
        }
        val logText = android.widget.TextView(this).apply {
            text = trace
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFFE2E8F0.toInt())
            setTextIsSelectable(true)
            setPadding(pad / 2, pad / 2, pad / 2, pad / 2)
            setBackgroundColor(0xFF111827.toInt())
        }
        val scroll = android.widget.ScrollView(this).apply {
            addView(logText)
        }
        root.addView(title)
        root.addView(hint)
        root.addView(copyBtn)
        root.addView(resetThemeBtn)
        root.addView(retryBtn)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = pad / 2 })
        setContentView(root)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        getSystemService(android.app.NotificationManager::class.java)
            ?.cancel(com.mayureshraval.accessnav.update.PostUpdate.NOTIFICATION)
        openRefillFrom(intent)
        openMaintenanceFrom(intent)
        openOfflineMapFrom(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_RIDE, false) && setupComplete()) showTab(Tab.RIDE)
    }

    private fun openOfflineMapFrom(intent: Intent?) {
        if (intent?.getBooleanExtra(OfflineMapsActivity.EXTRA_OPEN_MAP, false) != true || !setupComplete()) return
        intent.removeExtra(OfflineMapsActivity.EXTRA_OPEN_MAP)
        prefs.coverageRequested = true
        prefs.mapsView3d = true
        if (currentTab != Tab.MAPS) showTab(Tab.MAPS)
        else if (resumed) {
            current?.onHide()
            current?.onShow()
        }
    }

    /** From a maintenance reminder notification: opens the Service tab. */
    private fun openMaintenanceFrom(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_MAINTENANCE, false) != true) return
        intent.removeExtra(EXTRA_MAINTENANCE)
        if (setupComplete()) showBikeSection(BIKE_SERVICE)
    }

    /** From the "Refuelled?" notification: opens that refill's form. */
    private fun openRefillFrom(intent: Intent?) {
        val id = intent?.getLongExtra(EXTRA_REFILL, -1L) ?: -1L
        if (id < 0) return
        intent?.removeExtra(EXTRA_REFILL)
        getSystemService(android.app.NotificationManager::class.java).cancel(DashService.REFILL_NOTIF_ID)
        val refill = com.mayureshraval.accessnav.fuel.FuelStore.refills(this).firstOrNull { it.id == id } ?: return
        window.decorView.post { RefillSheet(this, refill).show() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        currentTab?.let { outState.putString(STATE_TAB, it.name) }
        pendingRideExport?.let { outState.putBundle("rideExport", it.toBundle()) }
        if (current === screens["settings:${SettingsScreen.PAGE_APPEARANCE}"] && current is SettingsPage) {
            outState.putBoolean(STATE_APPEARANCE, true)
            outState.putInt(STATE_APPEARANCE_SCROLL, current?.view?.scrollY ?: 0)
        }
    }

    fun setThemeChoice(choice: Int) {
        if (prefs.theme == choice) return
        prefs.theme = choice
        recreate()
    }

    fun setVisualTheme(choice: Int) {
        if (prefs.visualTheme == choice) return
        prefs.visualTheme = choice
        prefs.accent = if (choice == 0) Accents.DEFAULT else VisualTheme.ACCENT_KEY
        if (choice != 0) prefs.fontStyle = "theme"
        recreate()
    }

    fun setThemeIntensity(value: Int) {
        if (prefs.themeIntensity == value) return
        prefs.themeIntensity = value
        ThemeDecor.setDecorationOptions(value, prefs.themeDecorations)
    }

    fun setThemeDecorations(enabled: Boolean) {
        if (prefs.themeDecorations == enabled) return
        prefs.themeDecorations = enabled
        ThemeDecor.setDecorationOptions(prefs.themeIntensity, enabled)
    }

    /** Switches the accent colours; the screen is rebuilt in them. */
    fun setAccentChoice(key: String) {
        if (prefs.accent == key) return
        prefs.accent = key
        recreate()
    }

    fun setCustomThemeAccent(color: Int) {
        val colors = prefs.customThemeColors.orEmpty().split(",").mapNotNull { it.toLongOrNull(16)?.toInt() }
        if (colors.isEmpty()) return
        prefs.customThemeColors = (listOf(color) + colors.filterNot { it == color }).joinToString(",") {
            String.format(java.util.Locale.US, "%08X", it)
        }
        prefs.accent = "custom-image"
        recreate()
    }

    fun setCustomThemeColorRole(role: String, color: Int) {
        when (role) {
            "background" -> prefs.customThemeBackground = color
            "secondary" -> prefs.customThemeSecondary = color
            "highlight" -> prefs.customThemeHighlight = color
            "primary" -> {
                val colors = prefs.customThemeColors.orEmpty().split(",").mapNotNull { it.toLongOrNull(16)?.toInt() }
                prefs.customThemeColors = (listOf(color) + colors.filterNot { it == color }).joinToString(",") {
                    String.format(java.util.Locale.US, "%08X", it)
                }
                prefs.accent = "custom-image"
            }
        }
        recreate()
    }

    fun chooseFontStyle(style: String) {
        if (style == "system") {
            // Selecting System means the imported face is no longer retained as active.
            prefs.customFontPath?.let { java.io.File(it).delete() }
            prefs.customFontPath = null
        }
        prefs.fontStyle = style
        recreate()
    }

    fun resetTypography() {
        prefs.customFontPath?.let { java.io.File(it).delete() }
        prefs.customFontPath = null
        prefs.fontStyle = "system"
        prefs.fontSizeScale = 1f
        prefs.fontOpacity = 1f
        prefs.fontLineSpacing = 1.15f
        prefs.fontLetterSpacing = 0f
        recreate()
    }

    /** Launch Studio font picker; app typography is not touched. */
    fun pickLaunchCustomFont() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(pick, REQ_LAUNCH_CUSTOM_FONT) }
        catch (_: Exception) { toast("No font picker found") }
    }

    private var launchLayerImageCallback: ((Uri) -> Unit)? = null

    fun pickLaunchLayerImage(onPicked: (Uri) -> Unit) {
        launchLayerImageCallback = onPicked
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(pick, REQ_LAUNCH_LAYER_IMAGE) }
        catch (_: Exception) {
            launchLayerImageCallback = null
            toast("No image picker found")
        }
    }

    var onLaunchCustomFontImported: ((String) -> Unit)? = null

    private fun saveLaunchCustomFont(uri: Uri) {
        val editorCallback = onLaunchCustomFontImported
        Thread {
            val saved = try {
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                catch (_: SecurityException) { }
                val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                val extension = name?.substringAfterLast('.', "")?.lowercase()
                if (extension != "ttf" && extension != "otf" && extension != "ttc")
                    throw IllegalArgumentException("Select a TTF, OTF or TTC font file")
                val target = java.io.File(filesDir, "launch-custom-font-" + java.util.UUID.randomUUID() + "." + extension)
                (contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("Cannot read file")).use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                Typeface.createFromFile(target)
                target.absolutePath
            } catch (_: Exception) { null }
            runOnUiThread {
                if (saved == null) toast("Select a valid .ttf, .otf or .ttc font file")
                else {
                    if (editorCallback != null) {
                        if (onLaunchCustomFontImported === editorCallback) {
                            editorCallback(saved)
                            toast("Launch screen font imported into draft")
                        }
                    } else {
                        prefs.launchCustomFontPath = saved
                        prefs.launchFont = "custom"
                        toast("Launch screen font imported")
                        current?.onShow()
                    }
                }
            }
        }.start()
    }

    fun pickCustomFont() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(pick, REQ_CUSTOM_FONT) }
        catch (_: Exception) { toast("No font picker found") }
    }

    private fun saveCustomFont(uri: Uri) {
        Thread {
            val saved = try {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: SecurityException) { /* Temporary read grants are also supported. */ }
                val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                val extension = name?.substringAfterLast('.', "")?.lowercase()
                if (extension != "ttf" && extension != "otf" && extension != "ttc") {
                    throw IllegalArgumentException("Select a TTF, OTF or TTC font file")
                }
                val target = java.io.File(filesDir, "rider-custom-font." + extension)
                val source = contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("Cannot read file")
                source.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                android.graphics.Typeface.createFromFile(target)
                target.absolutePath
            } catch (_: Exception) { null }
            runOnUiThread {
                if (saved == null) toast("Select a valid .ttf, .otf or .ttc font file")
                else {
                    prefs.customFontPath = saved
                    prefs.fontStyle = "custom"
                    recreate()
                }
            }
        }.start()
    }

    fun setCustomThemeTextLight(light: Boolean) {
        if (prefs.customThemeLightText == light) return
        prefs.customThemeLightText = light
        recreate()
    }

    @Suppress("DEPRECATION")
    private fun styleSystemBars(light: Boolean) {
        window.decorView.setBackgroundColor(Palette.BG)
        window.statusBarColor = Palette.BG
        window.navigationBarColor = Palette.BG
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
        } else {
            window.decorView.systemUiVisibility = if (light) {
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            } else 0
        }
    }

    override fun onDestroy() {
        (screens["maps"] as? MapsScreen)?.onDestroyMap()
        try { unregisterReceiver(bluetoothReceiver) } catch (_: Exception) {}
        bluetoothSheet?.dismiss()
        stopForegroundUpdateChecks()
        super.onDestroy()
    }

    // A passive banner, not an install/download prompt, on every eligible foreground screen.
    private var updateChip: TextView? = null
    private var updateMonitor: com.mayureshraval.accessnav.update.ForegroundUpdateMonitor? = null
    private val updateListener: (Updater.State) -> Unit = { refreshUpdateChip() }
    private val updateRideListener: () -> Unit = { runOnUiThread { if (resumed) refreshUpdateChip() } }

    private fun startForegroundUpdateChecks() {
        if (!::ui.isInitialized || com.mayureshraval.accessnav.util.SimHooks.isSim) return
        Updater.removeListener(updateListener)
        Updater.addListener(updateListener)
        DashService.removeStateListener(updateRideListener)
        DashService.addStateListener(updateRideListener)
        if (prefs.checkUpdatesOnLaunch) {
            val monitor = updateMonitor ?: com.mayureshraval.accessnav.update.ForegroundUpdateMonitor(
                this, { versionName() }, { prefs.checkUpdatesOnLaunch && setupComplete() },
            ).also { updateMonitor = it }
            monitor.start()
        }
        refreshUpdateChip()
    }

    private fun stopForegroundUpdateChecks() {
        updateMonitor?.stop()
        Updater.removeListener(updateListener)
        DashService.removeStateListener(updateRideListener)
    }

    internal fun updateCheckPreferenceChanged() {
        if (resumed) {
            if (prefs.checkUpdatesOnLaunch) startForegroundUpdateChecks() else updateMonitor?.stop()
        }
        refreshUpdateChip()
    }

    private fun refreshUpdateChip() {
        val chip = updateChip ?: return
        val release = Updater.availableRelease
        val moving = (DashService.liveBike?.speedKmh ?: 0) >= 5
        val navigating = com.mayureshraval.accessnav.nav.NavRepository.current != null
        val visible = resumed && release != null && currentTab != Tab.MAPS && !moving && !navigating &&
            !DesignStudio.editMode && !tabBarEditActive
        if (visible && release != null) {
            chip.text = "Update v${release.version}"
            chip.contentDescription = "Update available v${release.version}. Open Updates."
        }
        chip.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        } catch (e: Exception) {
            toast("No browser found")
        }
    }

    /** Switches to the in-app Google Maps tab inside this activity. */
    fun openGoogleMaps() {
        showTab(Tab.MAPS)
    }

    /** Launches native Google Maps externally when starting live turn-by-turn dash nav. */
    fun launchExternalGoogleMaps(uri: android.net.Uri? = null) {
        val intent = if (uri != null) {
            Intent(Intent.ACTION_VIEW, uri).setPackage("com.google.android.apps.maps")
        } else {
            packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
                ?: Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q="))
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            if (uri != null) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                    return
                } catch (_: Exception) {
                }
            }
            toast("Google Maps is not installed")
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        startForegroundUpdateChecks()
        com.mayureshraval.accessnav.nav.NavRepository.addExternalListener(externalRouteListener)
        if (!openMapsForNewGoogleRide()) current?.onShow()
        checkBluetooth()
    }

    override fun onPause() {
        resumed = false
        stopForegroundUpdateChecks()
        com.mayureshraval.accessnav.nav.NavRepository.removeExternalListener(externalRouteListener)
        current?.onHide()
        // Picks up a theme change, and anything the app changed while open.
        com.mayureshraval.accessnav.widget.RangeWidget.refresh(this)
        super.onPause()
    }

    // ---- Bluetooth off popup ----------------------------------------------

    private var bluetoothSheet: android.app.Dialog? = null

    /** "Not Now" hides the popup until Bluetooth is next switched off. */
    private var bluetoothSnoozed = false

    private val bluetoothReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            when (intent.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, -1)) {
                android.bluetooth.BluetoothAdapter.STATE_ON -> {
                    bluetoothSheet?.dismiss()
                    current?.onShow()
                }
                android.bluetooth.BluetoothAdapter.STATE_OFF -> {
                    bluetoothSnoozed = false
                    if (resumed) checkBluetooth()
                }
            }
        }
    }

    fun bluetoothOn(): Boolean {
        val adapter = getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter ?: return true
        return adapter.isEnabled
    }

    /** Asks to turn Bluetooth on while it is off; closes on its own once it is on. */
    private fun checkBluetooth() {
        if (bluetoothOn()) { bluetoothSheet?.dismiss(); return }
        if (bluetoothSnoozed || bluetoothSheet != null || isFinishing) return
        val icon = ui.iconTile(R.drawable.ic_bluetooth, 60, 30, Palette.ACCENT_SOFT, Palette.ACCENT_BG, 30)
        val iconRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(icon, LinearLayout.LayoutParams(ui.dp(60), ui.dp(60)))
        }
        lateinit var sheet: android.app.Dialog
        sheet = ui.sheet(
            iconRow,
            ui.vstack(
                4,
                ui.text("Bluetooth Is Off", 18f, Palette.TEXT, Ui.Weight.BOLD).apply { gravity = Gravity.CENTER },
                ui.text("SuperAccess needs Bluetooth to talk to your dash. This closes by itself once it's on.", 13f, Palette.MUTED)
                    .apply { gravity = Gravity.CENTER },
            ),
            ui.button("Turn On Bluetooth", Ui.Btn.PRIMARY, 50) { turnOnBluetooth() },
            ui.button("Not Now", Ui.Btn.SECONDARY, 48) {
                bluetoothSnoozed = true
                sheet.dismiss()
            },
        )
        sheet.setOnDismissListener { bluetoothSheet = null }
        bluetoothSheet = sheet
    }

    /** Android's own "turn on Bluetooth?" prompt, or Bluetooth settings where that is not allowed. */
    @android.annotation.SuppressLint("MissingPermission")
    fun turnOnBluetooth() {
        val canAsk = Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT)
        try {
            if (canAsk) {
                startActivity(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } else {
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            } catch (e2: Exception) {
                toast("Turn Bluetooth on from Quick Settings")
            }
        }
    }

    @Deprecated("Back navigates through tab and sub-screen history before exiting")
    override fun onBackPressed() {
        if (tabBarEditActive) { mountTabBarSheet(null, 0); return }
        if (current is TripsScreen && (current as TripsScreen).clearSelectionIfOpen()) return
        if (current is MapsScreen && (current as MapsScreen).clearRouteIfOpen()) return
        if (current is TripDetailScreen) {
            showTab(Tab.TRIPS, recordHistory = false)
        } else if (current is StopsScreen) {
            showTrip((current as StopsScreen).tripId)
        } else if (current is DashTestScreen) {
            showSettingsPage(SettingsScreen.PAGE_TROUBLESHOOTING)
        } else if (current is AboutScreen || current is SettingsPage) {
            showTab(Tab.SETTINGS, recordHistory = false)
        } else if (current is SetupScreen && setupComplete()) {
            showTab(Tab.RIDE, recordHistory = false)
        } else if (!tabHistory.isEmpty) {
            val prev = tabHistory.popOrNull()!!
            if (prev.first == Tab.BIKE) {
                bikeSection = prev.second
            }
            showTab(prev.first, recordHistory = false)
        } else if (currentTab != null && currentTab != Tab.RIDE) {
            showTab(Tab.RIDE, recordHistory = false)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    /** Returns to the previous tab in history, or [Tab.RIDE] if none. */
    fun navigateBackTabOrHome() {
        val prev = tabHistory.popOrNull()
        if (prev != null) {
            if (prev.first == Tab.BIKE) bikeSection = prev.second
            showTab(prev.first, recordHistory = false)
        } else {
            showTab(Tab.RIDE, recordHistory = false)
        }
    }

    // ---- layout -------------------------------------------------------------

    private fun buildRoot(): View {
        content = FrameLayout(this)
        val dt = DesignStudio.tokens(this)
        val glass = Palette.surfaceStyle == Palette.SurfaceStyle.GLASSMORPHISM
        val tabBarBgColor = if (dt.tabBg != 0) dt.tabBg else Palette.NAV_BG
        tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            when {
                dt.tabStyle == "flat" -> setBackgroundColor(if (dt.tabBg != 0) dt.tabBg else android.graphics.Color.TRANSPARENT)
                dt.tabStyle == "pill" || dt.tabStyle == "floating" -> {
                    background = DesignStudio.buildBoxDrawable(
                        resources.displayMetrics.density, tabBarBgColor, null,
                        if (dt.tabStyle == "pill") 999 else dt.tabRadius,
                        dt.tabBorderW, Palette.BORDER, 0, 4, dt.tabElevation,
                    )
                    elevation = ui.dp(dt.tabElevation).toFloat()
                }
                ThemeDecor.design != null -> background = ui.themedSurface(tabBarBgColor, dt.tabRadius, PanelRole.NAVIGATION)
                glass -> background = ui.cardSurface(tabBarBgColor, dt.tabRadius, Palette.GLASS_BORDER)
                else -> background = if (dt.tabBg != 0) ui.rounded(dt.tabBg, dt.tabRadius, Palette.BORDER)
                    else { setBackgroundColor(android.graphics.Color.TRANSPARENT); null }
            }
            setPadding(ui.dp(if (glass || dt.tabStyle == "pill" || dt.tabStyle == "floating") 6 else 4), ui.dp(5),
                ui.dp(if (glass || dt.tabStyle == "pill" || dt.tabStyle == "floating") 6 else 4), ui.dp(7))
            clipChildren = false
            clipToPadding = false
        }
        tabDock = FrameLayout(this).apply {
            val sidePad = if (dt.tabStyle == "floating" || dt.tabStyle == "pill") 14 else 8
            setPadding(ui.dp(sidePad), ui.dp(5), ui.dp(sidePad), ui.dp(8))
            clipToPadding = false
            // A real, opaque underlay makes a transparent tab bar contrast predictable even over custom wallpaper.
            setBackgroundColor(Palette.BG or 0xff000000.toInt())
            if (!glass && ThemeDecor.design == null && dt.tabStyle == "dock") addView(View(this@MainActivity).apply {
                setBackgroundColor(Palette.DIVIDER)
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(1), Gravity.TOP))
            addView(tabBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val orderedTabs = dt.tabOrder.mapNotNull { n -> Tab.entries.firstOrNull { it.name == n } }
            .let { list -> list + Tab.entries.filter { it !in list } }
        for (tab in orderedTabs) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, ui.dp(dt.tabPadV), 0, ui.dp(dt.tabPadV))
                isClickable = true
                isFocusable = true
                contentDescription = tab.label
                StudioNodes.mark(this, "tab-${tab.name}", StudioIdentity.Policy.PROTECTED)
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Palette.RIPPLE),
                    null,
                    null,
                )
                addView(ui.icon(tab.icon, dt.tabIconSize, Palette.MUTED).apply {
                    StudioNodes.mark(this, "tab-${tab.name}-icon", StudioIdentity.Policy.APPEARANCE_ONLY)
                },
                    LinearLayout.LayoutParams(ui.dp(dt.tabIconSize), ui.dp(dt.tabIconSize)))
                addView(ui.text(tab.label.uppercase(), 9f, Palette.MUTED, Ui.Weight.MEDIUM).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    isSingleLine = true
                    letterSpacing = 0.04f
                    StudioNodes.mark(this, "tab-${tab.name}-label", StudioIdentity.Policy.PROTECTED)
                    visibility = if (dt.tabShowLabels || tab == Tab.RIDE || tab == Tab.MAPS || tab == Tab.SETTINGS) View.VISIBLE else View.GONE
                })
                setOnClickListener { showTab(tab) }
            }
            tabBar.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            tabViews += tab to item
        }
        DesignStudio.bindTabBarInspector(this, tabBar, interactive = DesignStudio.editMode || tabBarEditActive)
        // Dedicated slim Studio Bar ABOVE content — zero overlap with avatar, ! button, or Maps search!
        val editActive = DesignStudio.editMode
        val studioHint = ui.text(
            if (editActive) "EDIT · Tap=style · Hold=drag" else "STUDIO",
            10.5f,
            if (editActive) Palette.ON_ACCENT else Palette.MUTED,
            Ui.Weight.BOLD,
        ).apply {
            maxLines = 1
            letterSpacing = 0.05f
        }
        val barBtn = TextView(this).apply {
            text = "Bar"
            textSize = 11f
            typeface = ui.selectedTypeface(Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(if (editActive) Palette.ON_ACCENT else Palette.TEXT_SOFT)
            background = ui.rounded(if (editActive) Accents.withAlpha(Palette.ON_ACCENT, 0x22) else Palette.INSET, 12, Palette.BORDER)
            setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
            contentDescription = "Customize bottom bar"
            isClickable = true
            isFocusable = true
            setOnClickListener { DesignStudio.showTabBarStudioSheet(this@MainActivity) }
        }
        val editToggle = TextView(this).apply {
            text = if (editActive) "Done" else "Edit"
            textSize = 11f
            typeface = ui.selectedTypeface(Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(if (editActive) Palette.ON_ACCENT else Palette.TEXT_SOFT)
            background = ui.rounded(if (editActive) Palette.ACCENT else Palette.INSET, 12, Palette.BORDER)
            setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (!DesignStudio.editMode && !DesignStudio.canEditNow()) { toast("Park before editing the design"); return@setOnClickListener }
                DesignStudio.flushActiveInspector()
                if (tabBarEditActive) mountTabBarSheet(null, 0)
                DesignStudio.editMode = !DesignStudio.editMode
                reapplyStudioUi()
            }
        }
        val dotsBtn = TextView(this).apply {
            text = "⋮"
            textSize = 16f
            typeface = ui.selectedTypeface(Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(if (editActive) Palette.ON_ACCENT else Palette.TEXT_SOFT)
            background = ui.rounded(if (editActive) Accents.withAlpha(Palette.ON_ACCENT, 0x22) else Palette.INSET, 12, Palette.BORDER)
            contentDescription = "Customize screen"
            isClickable = true
            isFocusable = true
            setOnClickListener {
                DesignStudio.showScreenSheet(this@MainActivity, currentTab ?: Tab.RIDE)
            }
        }
        val undoBtn = TextView(this).apply {
            text = "↶"
            textSize = 15f
            typeface = ui.selectedTypeface(Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Palette.ON_ACCENT)
            background = ui.rounded(Accents.withAlpha(Palette.ON_ACCENT, 0x22), 12, Palette.BORDER)
            contentDescription = "Undo"
            isClickable = true
            setOnClickListener { if (!DesignStudio.undo(this@MainActivity)) toast("Nothing to undo") }
        }
        val redoBtn = TextView(this).apply {
            text = "↷"
            textSize = 15f
            typeface = ui.selectedTypeface(Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Palette.ON_ACCENT)
            background = ui.rounded(Accents.withAlpha(Palette.ON_ACCENT, 0x22), 12, Palette.BORDER)
            contentDescription = "Redo"
            isClickable = true
            setOnClickListener { if (!DesignStudio.redo(this@MainActivity)) toast("Nothing to redo") }
        }
        val layersBtn = TextView(this).apply {
            text = "Layers"
            textSize = 11f
            typeface = ui.selectedTypeface(Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Palette.ON_ACCENT)
            background = ui.rounded(Accents.withAlpha(Palette.ON_ACCENT, 0x22), 12, Palette.BORDER)
            setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val key = if (tabBarEditActive) "_TABBAR_" else (currentTab ?: Tab.RIDE).name
                DesignStudio.showLayersSheet(this@MainActivity, key)
            }
        }
        val availabilityChip = TextView(this).apply {
            textSize = 11f
            typeface = ui.selectedTypeface(Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Palette.ON_ACCENT)
            background = ui.rounded(Palette.ACCENT, 12, Palette.BORDER)
            setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4))
            maxLines = 1
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener {
                showTab(Tab.SETTINGS)
                showSettingsPage(SettingsScreen.PAGE_UPDATES)
            }
        }
        updateChip = availabilityChip
        val studioBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(14), ui.dp(4), ui.dp(12), ui.dp(4))
            setBackgroundColor(if (editActive) Palette.ACCENT else android.graphics.Color.TRANSPARENT)
            addView(studioHint, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(6) })
            if (editActive) {
                addView(undoBtn, LinearLayout.LayoutParams(ui.dp(28), ui.dp(26)).apply { marginEnd = ui.dp(4) })
                addView(redoBtn, LinearLayout.LayoutParams(ui.dp(28), ui.dp(26)).apply { marginEnd = ui.dp(4) })
                addView(layersBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(26)).apply { marginEnd = ui.dp(4) })
                addView(barBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(26)).apply { marginEnd = ui.dp(6) })
            }
            addView(availabilityChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(26)).apply { marginEnd = ui.dp(6) })
            addView(editToggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(26)).apply { marginEnd = ui.dp(6) })
            addView(dotsBtn, LinearLayout.LayoutParams(ui.dp(30), ui.dp(26)))
        }
        tabBarSheetSlot = FrameLayout(this).apply { visibility = View.GONE }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(studioBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(34)))
            addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(tabDock, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(tabBarSheetSlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0))
        }
        val wallpaper = prefs.customThemeImage.takeIf { VisualTheme.launchArt(prefs) == null }
        val root = FrameLayout(this).apply {
            if (glass && ThemeDecor.design == null) {
                addView(View(this@MainActivity).apply {
                    background = wallpaper?.let { CustomImageBackground(this@MainActivity, it) }
                        ?: GlassBackdrop()
                    if (wallpaper != null && Build.VERSION.SDK_INT >= 31) {
                        val blur = ui.dp(24).toFloat()
                        setRenderEffect(android.graphics.RenderEffect.createBlurEffect(blur, blur, android.graphics.Shader.TileMode.CLAMP))
                    }
                }, FrameLayout.LayoutParams(-1, -1))
                if (wallpaper != null) addView(View(this@MainActivity).apply {
                    setBackgroundColor(0xAD090C17.toInt())
                }, FrameLayout.LayoutParams(-1, -1))
            } else {
                background = wallpaper?.let { CustomImageBackground(this@MainActivity, it) } ?: ui.screenBackground()
            }
            addView(layout, FrameLayout.LayoutParams(-1, -1))
        }
        // Android 15 draws apps edge to edge: keep content clear of the system bars.
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                layout.setPadding(bars.left, bars.top, bars.right, 0)
                val sidePad = if (dt.tabStyle == "floating" || dt.tabStyle == "pill") 14 else 8
                tabDock.setPadding(ui.dp(sidePad), ui.dp(5), ui.dp(sidePad), ui.dp(8) + bars.bottom)
                navInset = bars.bottom
                padContent()
                insets
            }
        }
        return root
    }

    /** Rebuilds the active Activity UI live after changing DesignStudio tokens/layout/bottom bar. */
    fun reapplyStudioUi() {
        if (tabBarEditActive) { DesignStudio.cancelBarDraft(); tabBarEditActive = false }
        val activeTab = currentTab ?: Tab.RIDE
        screens.clear()
        tabViews.clear()
        setContentView(buildRoot())
        showTab(activeTab, recordHistory = false)
    }

    /** Mounts (or closes when null) the collapsible Bottom Bar Studio directly below tabDock, pushing the bar above it. */
    internal fun mountTabBarSheet(view: View?, heightPx: Int) {
        if (!::tabBarSheetSlot.isInitialized) return
        tabBarSheetSlot.removeAllViews()
        if (view == null) {
            DesignStudio.cancelBarDraft()
            tabBarEditActive = false
            tabBarSheetSlot.visibility = View.GONE
            tabBarSheetSlot.layoutParams = (tabBarSheetSlot.layoutParams as LinearLayout.LayoutParams).apply { height = 0 }
            val dt = DesignStudio.tokens(this)
            val sidePad = if (dt.tabStyle == "floating" || dt.tabStyle == "pill") 14 else 8
            tabDock.setPadding(ui.dp(sidePad), ui.dp(5), ui.dp(sidePad), ui.dp(8) + navInset)
            refreshTabBarLive()
        } else {
            tabBarEditActive = true
            tabBarSheetSlot.visibility = View.VISIBLE
            tabBarSheetSlot.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            tabBarSheetSlot.layoutParams = (tabBarSheetSlot.layoutParams as LinearLayout.LayoutParams).apply { height = heightPx }
            val dt = DesignStudio.tokens(this)
            val sidePad = if (dt.tabStyle == "floating" || dt.tabStyle == "pill") 14 else 8
            tabDock.setPadding(ui.dp(sidePad), ui.dp(5), ui.dp(sidePad), ui.dp(6))
            refreshTabBarLive()
        }
    }

    /** Smoothly resizes the docked Bottom Bar Studio drawer (expand / collapse to mini-bar). */
    internal fun setTabBarSheetHeight(heightPx: Int) {
        if (!::tabBarSheetSlot.isInitialized) return
        tabBarSheetSlot.layoutParams = (tabBarSheetSlot.layoutParams as LinearLayout.LayoutParams).apply { height = heightPx }
        tabBarSheetSlot.requestLayout()
    }

    /** Rebuilds the bottom bar styling, order, icons, labels, and tap-to-edit bindings live without closing the drawer. */
    internal fun refreshTabBarLive() {
        if (!::tabBar.isInitialized) return
        val dt = DesignStudio.tokens(this)
        val glass = Palette.surfaceStyle == Palette.SurfaceStyle.GLASSMORPHISM
        val tabBarBgColor = if (dt.tabBg != 0) dt.tabBg else Palette.NAV_BG
        when {
            dt.tabStyle == "flat" -> tabBar.setBackgroundColor(if (dt.tabBg != 0) dt.tabBg else android.graphics.Color.TRANSPARENT)
            dt.tabStyle == "pill" || dt.tabStyle == "floating" -> {
                tabBar.background = DesignStudio.buildBoxDrawable(
                    resources.displayMetrics.density, tabBarBgColor, null,
                    if (dt.tabStyle == "pill") 999 else dt.tabRadius,
                    dt.tabBorderW, Palette.BORDER, 0, 4, dt.tabElevation,
                )
                tabBar.elevation = ui.dp(dt.tabElevation).toFloat()
            }
            ThemeDecor.design != null -> tabBar.background = ui.themedSurface(tabBarBgColor, dt.tabRadius, PanelRole.NAVIGATION)
            glass -> tabBar.background = ui.cardSurface(tabBarBgColor, dt.tabRadius, Palette.GLASS_BORDER)
            else -> tabBar.background = if (dt.tabBg != 0) ui.rounded(dt.tabBg, dt.tabRadius, Palette.BORDER)
                else { tabBar.setBackgroundColor(android.graphics.Color.TRANSPARENT); null }
        }
        tabBar.setPadding(
            ui.dp(if (glass || dt.tabStyle == "pill" || dt.tabStyle == "floating") 6 else 4), ui.dp(5),
            ui.dp(if (glass || dt.tabStyle == "pill" || dt.tabStyle == "floating") 6 else 4), ui.dp(7),
        )
        tabBar.removeAllViews()
        tabViews.clear()
        val orderedTabs = dt.tabOrder.mapNotNull { n -> Tab.entries.firstOrNull { it.name == n } }
            .let { list -> list + Tab.entries.filter { it !in list } }
        for (tab in orderedTabs) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, ui.dp(dt.tabPadV), 0, ui.dp(dt.tabPadV))
                isClickable = true
                isFocusable = true
                contentDescription = tab.label
                StudioNodes.mark(this, "tab-${tab.name}", StudioIdentity.Policy.PROTECTED)
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Palette.RIPPLE), null, null,
                )
                addView(ui.icon(tab.icon, dt.tabIconSize, Palette.MUTED).apply {
                    StudioNodes.mark(this, "tab-${tab.name}-icon", StudioIdentity.Policy.APPEARANCE_ONLY)
                },
                    LinearLayout.LayoutParams(ui.dp(dt.tabIconSize), ui.dp(dt.tabIconSize)))
                addView(ui.text(tab.label.uppercase(), 9f, Palette.MUTED, Ui.Weight.MEDIUM).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    isSingleLine = true
                    letterSpacing = 0.04f
                    StudioNodes.mark(this, "tab-${tab.name}-label", StudioIdentity.Policy.PROTECTED)
                    visibility = if (dt.tabShowLabels || tab == Tab.RIDE || tab == Tab.MAPS || tab == Tab.SETTINGS) View.VISIBLE else View.GONE
                })
                setOnClickListener { showTab(tab) }
            }
            tabBar.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            tabViews += tab to item
        }
        DesignStudio.bindTabBarInspector(this, tabBar, interactive = DesignStudio.editMode || tabBarEditActive)
        currentTab?.let { applyBottomTabSelection(it) }
    }

    /** Single selection path for taps and rebuilds; apply after Studio replaces any icon bitmap. */
    private fun applyBottomTabSelection(active: Tab) {
        val dt = DesignStudio.tokens(this)
        val glass = Palette.surfaceStyle == Palette.SurfaceStyle.GLASSMORPHISM
        val styledBar = dt.tabStyle == "pill" || dt.tabStyle == "floating" ||
            (dt.tabStyle != "flat" && (ThemeDecor.design != null || glass))
        val barFill = if (dt.tabBg != 0) dt.tabBg else if (styledBar) Palette.NAV_BG else 0
        val filled = dt.tabActiveBg != 0 || styledBar
        val activeFill = if (dt.tabActiveBg != 0) dt.tabActiveBg else Palette.ACCENT_BG
        for ((tab, item) in tabViews) {
            val selected = tab == active
            val colors = BottomNavColors.resolve(selected, filled, Palette.BG or 0xff000000.toInt(),
                barFill, activeFill, dt.tabActiveFg, dt.tabInactiveFg, Palette.ACCENT_SOFT,
                Palette.ACCENT, if (ThemeDecor.design != null) Palette.TEXT_SOFT else Palette.MUTED, Palette.TEXT)
            // When decorated, a solid composited selected pill is deliberate: the rendered artwork
            // behind it can vary, but the selected icon still has a guaranteed contrasting surface.
            val face = if (selected && filled) ui.rounded(colors.selectedSurface, 14) else null
            item.background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Palette.RIPPLE), face,
                ui.rounded(android.graphics.Color.WHITE, 14))
            item.isSelected = selected
            (item.getChildAt(0) as android.widget.ImageView).apply {
                clearColorFilter()
                imageTintList = android.content.res.ColorStateList.valueOf(colors.foreground)
            }
            (item.getChildAt(1) as TextView).apply {
                setTextColor(colors.foreground)
                typeface = ui.selectedTypeface(if (selected) Typeface.BOLD else Typeface.NORMAL)
                visibility = if (dt.tabShowLabels || tab == Tab.RIDE || tab == Tab.MAPS || tab == Tab.SETTINGS) View.VISIBLE else View.GONE
            }
        }
    }

    /** Wraps a screen's content in a padded, scrolling page. */
    fun page(vararg views: View): ScrollView {
        val dt = DesignStudio.tokens(this)
        val gap = if (dt.cardEnabled) dt.cardGap else 14
        val column = ui.vstack(gap, *views).apply {
            setPadding(ui.dp(16), ui.dp(20), ui.dp(16), ui.dp(24))
        }
        return ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(column)
        }
    }

    private fun screen(key: String, make: () -> Screen): Screen = screens.getOrPut(key, make)

    private fun swapTo(next: Screen) {
        if (current === next) { next.onShow(); refreshUpdateChip(); return }
        if (resumed) current?.onHide()
        ThemeDecor.setRiding(false)
        current = next
        content.removeAllViews()
        content.addView(next.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val tabKey = currentTab?.name ?: "RIDE"
        val screenScope = screens.entries.firstOrNull { it.value === next }?.key ?: next.javaClass.name
        DesignStudio.applyScreenStyle(next.view, DesignStudio.screenStyle(this, tabKey), resources.displayMetrics.density, tabKey)
        DesignStudio.attachElementInspector(this, next.view, tabKey, screenScope)
        if (resumed) {
            next.onShow()
            updateMonitor?.navigationChanged()
            refreshUpdateChip()
        }
    }

    fun showTab(tab: Tab, recordHistory: Boolean = true) {
        val prevTab = currentTab
        if (recordHistory) {
            tabHistory.pushIfChanged(prevTab, prevBikeSectionForHistory, tab, bikeSection)
        }
        prevBikeSectionForHistory = bikeSection
        currentTab = tab
        refreshUpdateChip()
        tabDock.visibility = View.VISIBLE
        padContent()
        applyBottomTabSelection(tab)
        swapTo(
            when (tab) {
                Tab.RIDE -> screen("ride") { RideScreen(this) }
                Tab.TRIPS -> screen("trips") { TripsScreen(this) }
                Tab.MAPS -> screen("maps") { MapsScreen(this) }
                Tab.BIKE -> when (bikeSection) {
                    BIKE_SERVICE -> screen("maintenance") { MaintenanceScreen(this) }
                    else -> screen("fuel") { FuelScreen(this) }
                }
                Tab.ACTIVITY -> screen("roadsense_lab") { RoadSenseLabScreen(this) }
                Tab.SETTINGS -> screen("settings") { SettingsScreen(this) }
            },
        )
    }

    /** Opens Dash Test from Settings > Troubleshooting, with the Settings tab still selected. */
    /** Re-reads what the current screen shows, e.g. after a permission prompt. */
    fun refreshScreen() {
        current?.onShow()
    }

    fun showDashTest() = swapTo(screen("dash") { DashTestScreen(this) })

    /** Which part of the Bike tab is open: Fuel or Service. */
    private var bikeSection = BIKE_FUEL
    private var prevBikeSectionForHistory = BIKE_FUEL

    /** Opens the Bike tab on Fuel or Service. */
    fun showBikeSection(section: Int) {
        prevBikeSectionForHistory = bikeSection
        bikeSection = section
        showTab(Tab.BIKE, recordHistory = true)
    }

    /** "Bike" and the Fuel / Service switcher, at the top of each of the three. */
    fun bikeHeader(section: Int): View {
        val switcher = ui.segmented(listOf("Fuel", "Service"), section, fill = true, stay = false) { i ->
            if (i != bikeSection) showBikeSection(i)
        }
        return ui.vstack(
            10,
            ui.title("Bike").apply { setPadding(ui.dp(4), 0, 0, 0) },
            switcher,
        )
    }

    /** Opens one page of Settings (Dash, Calls, Messages...), with the Settings tab still selected. */
    fun showSettingsPage(key: String) = showSettingsPage(key, null)

    fun showSettingsPage(key: String, searchAnchor: String?) {
        val settings = screen("settings") { SettingsScreen(this) } as SettingsScreen
        val page = screen("settings:$key") { settings.makePage(key) }
        swapTo(page)
        SettingsSearchFocus.reveal(page.view, searchAnchor)
    }

    internal fun revealCurrentSetting(anchor: String) {
        val active = current
        if (active is TripsScreen) active.revealSetting(anchor) { root, label -> SettingsSearchFocus.reveal(root, label) }
        else SettingsSearchFocus.reveal(active?.view, anchor)
    }

    /** Opens the Maps tab and plays a recorded ride or full-day timeline turn-by-turn on Google Maps. */
    fun playTimelineOnMap(
        label: String,
        points: List<com.mayureshraval.accessnav.trips.RoutePoint>,
        events: List<com.mayureshraval.accessnav.trips.ReplayEvent> = emptyList(),
        jerks: List<com.mayureshraval.accessnav.roadsense.Jerk> = emptyList(),
        header: com.mayureshraval.accessnav.trips.ReplayHeader? = null,
        paths: List<List<com.mayureshraval.accessnav.trips.RoutePoint>> = listOf(points),
    ) {
        showTab(Tab.MAPS)
        val maps = screen("maps") { MapsScreen(this) } as MapsScreen
        maps.startTimelineReplay(label, points, events, jerks, header, paths)
    }

    /** A titled explanation, for the ⓘ notes. */
    fun showInfo(title: String, body: String) {
        ThemeDialogBuilder(this, dialogTheme).setTitle(title).setMessage(body).setPositiveButton("OK", null).show()
    }

    /** Opens About & Support, with the Settings tab still selected. */
    fun showAbout() = swapTo(screen("about") { AboutScreen(this) })

    /** Opens the Fuel tab, e.g. from the fuel cells on the Ride tab. */
    fun showFuel() = showBikeSection(BIKE_FUEL)

    /** Opens one trip's details, with the Trips tab still selected. */
    fun showTrip(id: Long) {
        swapTo(TripDetailScreen(this, id))
    }

    /** A merged trip's stops, with the Trips tab still selected. */
    fun showStops(tripId: Long) {
        swapTo(StopsScreen(this, tripId))
    }

    /** Opens Ride Replay for a recorded trip, with the Trips tab still selected. */
    fun showReplay(tripId: Long) {
        swapTo(RideReplayScreen(this, tripId))
    }

    /** Dialog style that matches the app. */
    val dialogTheme: Int
        get() = when {
            Palette.surfaceStyle == Palette.SurfaceStyle.GLASSMORPHISM -> R.style.Theme_MayureshNav_GlassDialog
            Palette.isLight -> android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
            else -> android.R.style.Theme_DeviceDefault_Dialog_Alert
        }

    fun showSetup() {
        currentTab = null
        tabDock.visibility = View.GONE
        padContent()
        swapTo(screen("setup") { SetupScreen(this) })
    }

    // ---- checks -------------------------------------------------------------

    fun hasBlePermissions(): Boolean =
        if (Build.VERSION.SDK_INT >= 31) {
            granted(Manifest.permission.BLUETOOTH_SCAN) && granted(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            granted(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    fun hasListenerAccess(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(this, MapsNavListener::class.java)
        return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun isInstalled(pkg: String): Boolean = try {
        packageManager.getPackageInfo(pkg, 0); true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun mapsInstalled(): Boolean = isInstalled(MapsIconTemplates.MAPS_PKG)

    /** Notifications allowed (asked for from Android 13). */
    fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)

    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33 || hasNotificationPermission()) return
        ThemeDialogBuilder(this, dialogTheme)
            .setTitle("Allow notifications?")
            .setMessage("Notifications show bike connection status and important ride alerts while Mayuresh Nav is in the background. You can still use the app if you decline.")
            .setPositiveButton("Continue") { _, _ ->
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    /** Contacts allowed, so callers show with their saved names. */
    fun hasContactsPermission(): Boolean = granted(Manifest.permission.READ_CONTACTS)

    /** Android's Contacts prompt; once it has been turned down twice Android won't show it again, so App Info opens instead. */
    fun requestContactsPermission() {
        if (hasContactsPermission()) return
        if (prefs.contactsDenials >= 2) {
            toast("Allow Contacts under Permissions")
            openAppInfo(packageName)
        } else {
            ThemeDialogBuilder(this, dialogTheme)
                .setTitle("Show caller names?")
                .setMessage("Contacts access lets Mayuresh Nav match incoming phone numbers to names saved on your phone. Contacts are read on this device and are not needed for navigation.")
                .setPositiveButton("Continue") { _, _ ->
                    requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS)
                }
                .setNegativeButton("Not now", null)
                .show()
        }
    }

    /** Android leaves the app running in the background without battery limits. */
    fun batteryUnrestricted(): Boolean =
        getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) ?: true

    /** Android's prompt to let the app run without battery limits, or its settings list where that fails. */
    @android.annotation.SuppressLint("BatteryLife")
    fun askBatteryUnrestricted() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e2: Exception) {
                openAppInfo(packageName)
            }
        }
    }

    fun setupComplete(): Boolean = hasBlePermissions() && hasListenerAccess() && prefs.clusterAddress != null

    fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    // ---- actions ------------------------------------------------------------

    fun requestBlePermissions() {
        if (hasBlePermissions()) return
        ThemeDialogBuilder(this, dialogTheme)
            .setTitle("Connect to your bike")
            .setMessage(
                "Nearby devices access lets Mayuresh Nav find and connect to your bike's dashboard over Bluetooth. " +
                    (if (Build.VERSION.SDK_INT < 31)
                        "On this Android version, Android also requires location permission to scan for nearby Bluetooth devices. "
                    else
                        "") +
                    (if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission())
                        "Notifications keep you informed while a bike connection is active. You can still use the app if you skip them."
                    else
                        "You can keep using the app without connecting a bike.")
            )
            .setPositiveButton("Continue") { _, _ ->
                val perms = ArrayList<String>()
                if (Build.VERSION.SDK_INT >= 31) {
                    perms += Manifest.permission.BLUETOOTH_SCAN
                    perms += Manifest.permission.BLUETOOTH_CONNECT
                } else {
                    perms += Manifest.permission.ACCESS_FINE_LOCATION
                }
                if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission()) {
                    perms += Manifest.permission.POST_NOTIFICATIONS
                }
                requestPermissions(perms.toTypedArray(), REQ_BLE)
            }
            .setNegativeButton("Skip for now", null)
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_LOCATION -> {
                if (Places.hasForeground(this) && !Places.hasBackground(this)) askBackgroundLocation()
                else finishLocationRequest()
            }
            REQ_LOCATION_BG -> finishLocationRequest()
            REQ_CONTACTS -> {
                if (hasContactsPermission()) prefs.contactsDenials = 0
                else if (grantResults.isNotEmpty()) prefs.contactsDenials = prefs.contactsDenials + 1
            }
            REQ_MAP_LOCATION -> Unit
            REQ_BLE -> {
                if (hasBlePermissions() && prefs.clusterAddress == null) showSetup()
            }
        }
        current?.onShow()
    }

    /** Asks foreground location permission for the in-app native 3D map. */
    fun requestMapLocation() {
        if (Places.hasForeground(this)) return
        ThemeDialogBuilder(this, dialogTheme)
            .setTitle("Show your location on the map?")
            .setMessage("Location lets the map show your current position, recenter the view and follow your progress while navigating. You can search for places without granting it.")
            .setPositiveButton("Continue") { _, _ ->
                requestPermissions(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    REQ_MAP_LOCATION,
                )
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    // ---- location for trip places -----------------------------------------

    private var locationDone: ((Boolean) -> Unit)? = null

    /** True while the location prompts for Start And End Places are open. */
    val askingLocation: Boolean get() = locationDone != null

    /**
     * Asks for location, then for "Allow all the time": a ride ends with the
     * ignition off and the app in the background, which is when the end
     * place is noted. [done] gets whether both were granted.
     */
    fun requestTripLocation(done: (Boolean) -> Unit) {
        if (Places.hasPermission(this)) { done(true); return }
        locationDone = done
        if (!Places.hasForeground(this)) {
            ThemeDialogBuilder(this, dialogTheme)
                .setTitle("Record ride start and end places?")
                .setMessage("Location lets Mayuresh Nav automatically note where each ride begins and ends. Background location is requested separately only if you want the end place recorded after the ride finishes.")
                .setPositiveButton("Continue") { _, _ ->
                    requestPermissions(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                        REQ_LOCATION,
                    )
                }
                .setNegativeButton("Not now") { _, _ -> finishLocationRequest() }
                .setOnCancelListener { finishLocationRequest() }
                .show()
        } else {
            askBackgroundLocation()
        }
    }

    private fun askBackgroundLocation() {
        val label = if (Build.VERSION.SDK_INT >= 30) packageManager.backgroundPermissionOptionLabel else "Allow all the time"
        ThemeDialogBuilder(this, dialogTheme)
            .setTitle("Location While Riding")
            .setMessage("To note where a ride ends, Mayuresh Nav needs location after the ignition is off, when the app is in the background. On the next screen choose \"$label\".")
            .setPositiveButton("Continue") { _, _ ->
                requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), REQ_LOCATION_BG)
            }
            .setNegativeButton("Not Now") { _, _ -> finishLocationRequest() }
            .setOnCancelListener { finishLocationRequest() }
            .show()
    }

    private fun finishLocationRequest() {
        val done = locationDone ?: return
        locationDone = null
        done(Places.hasPermission(this))
    }

    fun openListenerSettings() {
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
            Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
            ComponentName(this, MapsNavListener::class.java).flattenToString(),
        )
        try {
            startActivity(detail)
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    /** Suzuki Ride Connect is on the phone; it holds the dash and can cut Mayuresh Nav off mid-ride. */
    fun rideConnectInstalled(): Boolean = isInstalled(RIDE_CONNECT_PKG)

    /** Android's uninstall prompt for Suzuki Ride Connect, or its App Info page where that fails. */
    fun uninstallRideConnect() {
        try {
            startActivity(Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:$RIDE_CONNECT_PKG")))
        } catch (e: Exception) {
            openAppInfo(RIDE_CONNECT_PKG)
        }
    }

    /** Opens a package's App Info page. */
    fun openAppInfo(pkg: String) {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$pkg")))
        } catch (e: Exception) {
            toast("Could not open App Info")
        }
    }

    /** Starts the dash link if everything it needs is in place. */
    fun startLink(): Boolean {
        if (!hasBlePermissions()) { requestBlePermissions(); return false }
        if (prefs.clusterAddress == null) { showSetup(); return false }
        DashService.start(this)
        return true
    }

    fun shareText(subject: String, body: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body)
        startActivity(Intent.createChooser(send, subject))
    }

    /**
     * Sends the log as a .txt file: pasted as one long message, apps cut it
     * off after a few hundred lines.
     */
    fun shareLog() {
        val name = "mayuresh-nav-log-" + java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm", java.util.Locale.US).format(java.util.Date()) + ".txt"
        try {
            val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
            dir.listFiles { f -> f.name.startsWith("mayuresh-nav-log-") }?.forEach { it.delete() }
            // Everything kept, up to the last few days, not only what's on screen.
            java.io.File(dir, name).writeText(AppLog.full())
            val uri = android.net.Uri.parse("content://${ShareFileProvider.authority(this)}/$name")
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Mayuresh Nav log")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, "Share log").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) {
            AppLog.d("Share", "Could not write the log: $e")
            shareText("Mayuresh Nav log", AppLog.snapshot().joinToString("\n"))
        }
    }

    fun showLogDialog() {
        val body = TextView(this).apply {
            text = AppLog.snapshot().takeLast(300).joinToString("\n")
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Palette.TEXT_SOFT)
            setTextIsSelectable(true)
            setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8))
        }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(body) }
        ThemeDialogBuilder(this, dialogTheme)
            .setTitle("Log")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .setNeutralButton("Share") { _, _ -> shareLog() }
            .show()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** Opens the system picture picker for the rider avatar. */
    fun pickCustomThemeImage() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(pick, REQ_CUSTOM_THEME) }
        catch (_: Exception) { toast("No image picker found") }
    }

    private fun applyCustomThemeImage(uri: Uri) {
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        Thread {
            val colors = try {
                contentResolver.openInputStream(uri)?.use { stream ->
                    val bitmap = BitmapFactory.decodeStream(stream)
                    if (bitmap == null) null else {
                        val p = ImagePalette.from(bitmap).maximumColorCount(16).generate()
                        val selected = listOfNotNull(p.vibrantSwatch?.rgb, p.lightVibrantSwatch?.rgb, p.darkVibrantSwatch?.rgb, p.darkMutedSwatch?.rgb, p.lightMutedSwatch?.rgb, p.mutedSwatch?.rgb).distinct().take(6)
                        val safe = if (selected.size >= 3) selected else listOf(0xFF080A0B.toInt(), 0xFF19E600.toInt(), 0xFF087C32.toInt(), 0xFFBFC5C8.toInt(), 0xFFF2F5F4.toInt())
                        safe.joinToString(",") { String.format(java.util.Locale.US, "%08X", it) }
                    }
                }
            } catch (_: Exception) { null }
            runOnUiThread {
                if (colors == null) { toast("Couldn't read that image"); return@runOnUiThread }
                prefs.customThemeImage = uri.toString()
                prefs.customThemeColors = colors
                prefs.accent = "custom-image"
                recreate()
            }
        }.start()
    }

    fun pickAvatarPhoto() {
        val pick = if (Build.VERSION.SDK_INT >= 33) {
            Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
        } else {
            Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(pick, REQ_AVATAR)
        } catch (e: Exception) {
            toast("No picture picker found")
        }
    }

    private var screenRecordCallback: ((Int, Intent?) -> Unit)? = null

    fun requestScreenRecord(onResult: (Int, Intent?) -> Unit) {
        val mpm = getSystemService(android.media.projection.MediaProjectionManager::class.java)
        if (mpm == null) {
            toast("Screen recording unavailable on this device")
            return
        }
        screenRecordCallback = onResult
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_SCREEN_RECORD)
        } catch (e: Exception) {
            screenRecordCallback = null
            toast("Could not start screen recording: ${e.message}")
        }
    }

    @Deprecated("Picture picker result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SCREEN_RECORD) {
            val cb = screenRecordCallback
            screenRecordCallback = null
            cb?.invoke(resultCode, data)
            return
        }
        if (requestCode == REQ_CUSTOM_THEME && resultCode == RESULT_OK) { data?.data?.let(::applyCustomThemeImage); return }
        if (requestCode == REQ_CUSTOM_FONT && resultCode == RESULT_OK) { data?.data?.let(::saveCustomFont); return }
        if (requestCode == REQ_LAUNCH_CUSTOM_FONT && resultCode == RESULT_OK) { data?.data?.let(::saveLaunchCustomFont); return }
        if (requestCode == REQ_LAUNCH_LAYER_IMAGE) {
            val cb = launchLayerImageCallback
            launchLayerImageCallback = null
            if (resultCode == RESULT_OK) {
                data?.data?.let { uri ->
                    runCatching {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    cb?.invoke(uri)
                }
            }
            return
        }
        if (requestCode == REQ_WAKE) {
            val cb = wakeCallback
            wakeCallback = null
            val ok = resultCode == RESULT_OK && com.mayureshraval.accessnav.service.Wake.startWatching(this)
            cb?.invoke(ok)
            return
        }
        if (requestCode == REQ_RIDE_EXPORT) {
            val request = pendingRideExport
            pendingRideExport = null
            if (request != null) TripMapExport.finishSave(this, request, if (resultCode == RESULT_OK) data?.data else null)
            return
        }
        if (requestCode == REQ_STUDIO_IMAGE) {
            val cb = studioPathCallback
            studioPathCallback = null
            val uri = if (resultCode == RESULT_OK) data?.data else null
            if (uri == null) { cb?.invoke(null); return }
            try {
                val dir = java.io.File(filesDir, "studio_textures").apply { mkdirs() }
                val out = java.io.File(dir, "tex_${System.currentTimeMillis()}.png")
                contentResolver.openInputStream(uri)?.use { input ->
                    out.outputStream().use { input.copyTo(it) }
                }
                cb?.invoke(out.absolutePath)
            } catch (_: Exception) {
                cb?.invoke(null)
                toast("Could not import image")
            }
            return
        }
        if (requestCode == REQ_ICON_PICKER) {
            val cb = studioPathCallback
            studioPathCallback = null
            val path = if (resultCode == RESULT_OK) data?.getStringExtra(IconPickerActivity.EXTRA_ICON_PATH) else null
            cb?.invoke(path)
            return
        }
        if (requestCode == REQ_BACKUP_CREATE || requestCode == REQ_BACKUP_OPEN || requestCode == REQ_PAPER ||
            requestCode == REQ_STYLE_EXPORT || requestCode == REQ_STYLE_IMPORT) {
            val cb = fileCallback
            fileCallback = null
            cb?.invoke(if (resultCode == RESULT_OK) data?.data else null)
            return
        }
        if (requestCode != REQ_AVATAR || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        Thread {
            val ok = Avatars.savePhoto(this, uri)
            runOnUiThread {
                if (ok) {
                    prefs.avatar = Avatars.PHOTO
                    current?.onShow()
                } else {
                    toast("Could not use that picture")
                }
            }
        }.start()
    }

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private var fileCallback: ((android.net.Uri?) -> Unit)? = null
    private var pendingRideExport: TripMapExport.SaveRequest? = null
    private var wakeCallback: ((Boolean) -> Unit)? = null

    /** A Wake On Ignition setup is under way: Android's list is open or about to be. */
    private var wakeBusy = false

    /** Wake On Ignition: Android's one-time prompt to register the bike. */
    fun setUpWake(onDone: (Boolean) -> Unit) {
        // A second tap while Android is still looking used to fail the first
        // setup too, and the app took the dash back while Android's list was
        // open, so the bike never showed up in it.
        if (wakeBusy) {
            toast("Still looking for your bike")
            return
        }
        wakeBusy = true
        // Never stuck, whatever happens to Android's prompt.
        content.postDelayed({ wakeBusy = false }, 2 * 60_000L)
        val service = com.mayureshraval.accessnav.service.DashService
        // While connected the dash stops advertising and Android can't list it.
        service.holdForSetup(true)
        var done = false
        val finish: (Boolean) -> Unit = { ok ->
            if (!done) {
                done = true
                wakeBusy = false
                service.holdForSetup(false)
                onDone(ok)
            }
        }
        wakeCallback = finish
        content.postDelayed({
            com.mayureshraval.accessnav.service.Wake.setUp(this, REQ_WAKE) { ok ->
                if (!ok) {
                    wakeCallback = null
                    finish(false)
                }
            }
        }, 2_500)
    }

    /** Android's folder picker, for where backups go. */
    fun chooseBackupFolder(onPicked: (android.net.Uri?) -> Unit) {
        fileCallback = onPicked
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        }
        @Suppress("DEPRECATION")
        startActivityForResult(i, REQ_BACKUP_CREATE)
    }

    /** Android's save-file picker (Files by Google / local file manager) for saving a complete backup zip. */
    fun saveBackupFile(suggestedName: String, onPicked: (android.net.Uri?) -> Unit) {
        fileCallback = onPicked
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, suggestedName)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_BACKUP_CREATE)
        } catch (_: Exception) {
            fileCallback = null
            onPicked(null)
            toast("No file manager found")
        }
    }

    /** Android's file picker, to choose a backup to restore. */
    fun pickBackupToRestore(onPicked: (android.net.Uri?) -> Unit) {
        fileCallback = onPicked
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }
        @Suppress("DEPRECATION")
        startActivityForResult(i, REQ_BACKUP_OPEN)
    }

    /** Android's save-file picker, with a filename and type for the ride export. */
    internal fun createRideExport(request: TripMapExport.SaveRequest): Boolean {
        if (pendingRideExport != null) return false
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = request.mime
            putExtra(Intent.EXTRA_TITLE, request.filename)
        }
        pendingRideExport = request
        return try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_RIDE_EXPORT)
            true
        } catch (_: android.content.ActivityNotFoundException) {
            pendingRideExport = null
            false
        }
    }

    /** Android's file picker, for a photo or PDF of a paper. */
    fun pickPaperFile(onPicked: (android.net.Uri?) -> Unit) {
        fileCallback = onPicked
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf"))
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_PAPER)
        } catch (_: Exception) {
            fileCallback = null
            toast("No file picker found")
        }
    }

    /** Starts the app afresh, e.g. after a restore, so everything reads the restored data. */
    /**
     * Restore From Backup, from Settings or the setup screen: picks the zip,
     * shows what's in it, restores and restarts.
     */
    fun restoreFromBackup() {
        pickBackupToRestore { uri ->
            if (uri == null) return@pickBackupToRestore
            Thread {
                val info = try {
                    contentResolver.openInputStream(uri)?.use { com.mayureshraval.accessnav.backup.Backup.peek(it) }
                } catch (e: com.mayureshraval.accessnav.backup.Backup.NewerBackup) {
                    runOnUiThread { toast(e.message ?: "Update SuperAccess first") }
                    return@Thread
                } catch (e: Exception) {
                    null
                }
                runOnUiThread {
                    if (info == null) {
                        toast("That isn't a SuperAccess backup")
                        return@runOnUiThread
                    }
                    val made = backupTime(info.createdAt)
                    ThemeDialogBuilder(this, dialogTheme)
                        .setTitle("Restore This Backup?")
                        .setMessage(
                            "From $made (SuperAccess v${info.appVersion})\n" +
                                "${info.trips} trips · ${info.routes} routes · bike, fuel, papers, reminders and settings\n\n" +
                                "This replaces what's in the app now. The app restarts when it's done.",
                        )
                        .setPositiveButton("Restore") { _, _ ->
                            Thread {
                                val ok = try {
                                    contentResolver.openInputStream(uri)?.use { com.mayureshraval.accessnav.backup.Backup.restore(this, it) } != null
                                } catch (e: Exception) {
                                    com.mayureshraval.accessnav.util.AppLog.d("Backup", "Restore failed: $e")
                                    false
                                }
                                runOnUiThread {
                                    if (ok) {
                                        prefs.restoredNote = "Restored from $made · ${info.trips} " + (if (info.trips == 1) "ride" else "rides")
                                        toast("Restored. Restarting…")
                                        window.decorView.postDelayed({ restartApp() }, 800)
                                    } else {
                                        toast("Couldn't restore that file. Nothing was changed.")
                                    }
                                }
                            }.start()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }.start()
        }
    }

    /** "17 Nov, 1:28 AM" */
    private fun backupTime(at: Long): String {
        val d = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
        val pattern = if (android.text.format.DateFormat.is24HourFormat(this)) "d MMM, HH:mm" else "d MMM, h:mm a"
        return d.format(java.time.format.DateTimeFormatter.ofPattern(pattern, java.util.Locale.US))
    }

    fun restartApp() {
        stopService(Intent(this, com.mayureshraval.accessnav.service.DashService::class.java))
        val launch = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        startActivity(launch)
        Runtime.getRuntime().exit(0)
    }

    /** Saves style-only JSON with embedded artwork and fonts to Files or Google Drive. */
    fun exportStylePack() {
        DesignStudio.flushActiveInspector()
        val snapshot = DesignStudio.stylePackSnapshot(this, prefs)
        fileCallback = { uri ->
            if (uri != null) {
                toast("Preparing portable style pack…")
                Thread {
                    val result = runCatching {
                        val json = DesignStudio.exportBundleJson(applicationContext, snapshot)
                        val stream = requireNotNull(contentResolver.openOutputStream(uri, "wt")) { "Cannot open selected file" }
                        stream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                    }
                    runOnUiThread {
                        result.fold(
                            onSuccess = { toast("Style pack saved with artwork") },
                            onFailure = { toast("Save failed: " + (it.message ?: "Could not save style pack")) },
                        )
                    }
                }.start()
            }
        }
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "AccessNav-StylePack-${System.currentTimeMillis() / 1000}.json")
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_STYLE_EXPORT)
        } catch (_: Exception) {
            fileCallback = null
            // Embedded packs may be several MB. Never put them in an Intent extra.
            toast("No document picker found")
        }
    }

    /** Validates an entire style pack before applying settings. Legacy packs may be layout-only. */
    fun importStylePack() {
        DesignStudio.flushActiveInspector()
        fileCallback = { uri ->
            if (uri != null) {
                toast("Checking style pack…")
                Thread {
                    val result = runCatching {
                        val stream = requireNotNull(contentResolver.openInputStream(uri)) { "Cannot read selected file" }
                        val raw = stream.use {
                            StylePackCodec.readBounded(it, StylePackCodec.MAX_DOCUMENT_BYTES).toString(Charsets.UTF_8)
                        }
                        DesignStudio.prepareStylePack(applicationContext, raw)
                    }
                    runOnUiThread {
                        result.fold(onSuccess = { pack ->
                            if (isFinishing || isDestroyed) {
                                pack.discard()
                            } else {
                                val archived = pack.root.optJSONObject("elements")?.let { groups ->
                                    groups.keys().asSequence().sumOf { tab ->
                                        groups.optJSONObject(tab)?.keys()?.asSequence()?.count(StudioNodes::isArchivedKey) ?: 0
                                    }
                                } ?: 0
                                fun importNow() {
                                    ThemeProfiles.importWithRecovery(this, pack::discard) {
                                        try {
                                            DesignStudio.applyPreparedStylePack(this, prefs, pack)
                                            val retained = DesignStudio.archivedStyleCount(this)
                                            val summary = if (pack.missing > 0) "Layout imported; ${pack.missing} artwork references missing"
                                                else if (pack.root.optInt("version", 1) == 1) "Legacy layout imported (no embedded artwork)"
                                                else "Style pack imported with artwork"
                                            toast(summary + if (retained > 0) "; $retained older styles retained for review" else "")
                                            recreate()
                                        } catch (e: Exception) {
                                            toast("Import failed: " + (e.message ?: "Invalid style pack"))
                                        }
                                    }
                                }
                                if (pack.missing > 0 || archived > 0) {
                                    val warning = buildString {
                                        if (pack.missing > 0) append("${pack.missing} image or icon references cannot be restored.\n\n")
                                        if (archived > 0) append("$archived older positional or build-scoped styles will be retained, but not attached to a guessed element. Copy them to the intended item via Layers.\n\n")
                                        append("Import the compatible look and retain older styles for review?")
                                    }
                                    android.app.AlertDialog.Builder(this)
                                        .setTitle("Some style overrides need review")
                                        .setMessage(warning)
                                        .setNegativeButton("Cancel") { _, _ -> pack.discard() }
                                        .setPositiveButton("Import compatible look") { _, _ -> importNow() }
                                        .setOnCancelListener { pack.discard() }
                                        .show()
                                } else importNow()
                            }
                        }, onFailure = { toast("Import failed: " + (it.message ?: "Invalid style pack")) })
                    }
                }.start()
            }
        }
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_STYLE_IMPORT)
        } catch (_: Exception) {
            fileCallback = null
            toast("No file picker found")
        }
    }

    private var studioPathCallback: ((String?) -> Unit)? = null

    /** Picks a local image for background textures, font textures, or replacing an ImageView. */
    fun pickStudioImage(cb: (String?) -> Unit) {
        studioPathCallback = cb
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_STUDIO_IMAGE)
        } catch (_: Exception) {
            studioPathCallback = null
            toast("No image picker found")
        }
    }

    /** Opens the free live Iconify icon search & color-tint subactivity. */
    fun openIconPicker(cb: (String?) -> Unit) {
        studioPathCallback = cb
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(this, IconPickerActivity::class.java), REQ_ICON_PICKER)
    }

    companion object {
        /** Opens the refill form for this refill id (from the "Refuelled?" notification). */
        const val EXTRA_REFILL = "refill"

        /** From the ongoing notification: opens the Ride tab. */
        const val EXTRA_OPEN_RIDE = "open_ride"
        const val EXTRA_MAINTENANCE = "maintenance"
        private const val REQ_NOTIFICATIONS = 9
        private const val REQ_CONTACTS = 10
        const val RIDE_CONNECT_PKG = "suzuki.com.suzuki"
        const val BIKE_FUEL = 0
        const val BIKE_SERVICE = 1
        private const val REQ_LOCATION = 2
        private const val REQ_LOCATION_BG = 3
        private const val STATE_TAB = "tab"
        private const val STATE_APPEARANCE = "appearance_open"
        private const val STATE_APPEARANCE_SCROLL = "appearance_scroll"
        private const val REQ_AVATAR = 4
        private const val REQ_CUSTOM_THEME = 13
        private const val REQ_CUSTOM_FONT = 14
        private const val REQ_LAUNCH_CUSTOM_FONT = 15
        private const val REQ_RIDE_EXPORT = 16
        private const val REQ_LAUNCH_LAYER_IMAGE = 17
        private const val REQ_SCREEN_RECORD = 18
        private const val REQ_STYLE_EXPORT = 19
        private const val REQ_STYLE_IMPORT = 20
        private const val REQ_STUDIO_IMAGE = 21
        private const val REQ_ICON_PICKER = 22
        private const val REQ_BACKUP_CREATE = 5
        private const val REQ_BACKUP_OPEN = 6
        private const val REQ_WAKE = 7
        private const val REQ_PAPER = 8
        private const val REQ_MAP_LOCATION = 11
        private const val REQ_BLE = 12
    }
}

/** One page of the app. */
abstract class Screen(protected val host: MainActivity) {
    protected val ui: Ui get() = host.ui
    protected val prefs: Prefs get() = host.prefs
    abstract val view: View

    /** Called when the page becomes visible (and on every resume). */
    open fun onShow() {}

    /** Called when the page is hidden or the app goes to the background. */
    open fun onHide() {}
}
