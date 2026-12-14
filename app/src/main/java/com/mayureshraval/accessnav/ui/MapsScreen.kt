package com.mayureshraval.accessnav.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.DateFormat
import android.transition.TransitionManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.mayureshraval.accessnav.media.MusicControl
import com.mayureshraval.accessnav.nav.NavRepository
import com.mayureshraval.accessnav.nav.NavSnapshot
import com.mayureshraval.accessnav.nav.RouteNavigator
import com.mayureshraval.accessnav.nav.VoiceGuidance
import com.mayureshraval.accessnav.protocol.ClusterIcon
import com.mayureshraval.accessnav.protocol.SuzukiFrames
import com.mayureshraval.accessnav.service.DashService
import com.mayureshraval.accessnav.trips.Parking
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * In-app Maps tab inside [MainActivity] with an API-quota guard:
 *
 * 1. Prompts before initializing the Google Maps API so the rider can choose
 *    whether to spend daily quota for the **3D Vector Rider View**, OR stay in
 *    **Minimal HUD** (0 API uses: mirrors live turn icons, distance,
 *    instruction, and ETA directly from Google Maps notifications).
 * 2. When 3D API mode is chosen, renders a hardware-accelerated Google Maps
 *    JavaScript Vector 3D map (`DEMO_MAP_ID`, raised 3D buildings, tilted
 *    camera, dark/light colorScheme, NO "Open the Google Maps app?" web
 *    overlay), fed directly by Android's native [LocationManager] GPS into a
 *    rotating scooter puck, plus Google Routes API v2 two-wheeler routing and
 *    a Swiggy/Zomato-style live ETA/speed HUD.
 */
@SuppressLint("SetJavaScriptEnabled")
class MapsScreen(host: MainActivity) : Screen(host) {

    enum class Mode { MINIMAL, API_3D }

    data class GeoPoint(val latitude: Double, val longitude: Double) {
        fun toNav(): RouteNavigator.LatLngPoint = RouteNavigator.LatLngPoint(latitude, longitude)
    }

    private data class SearchSuggestion(
        val title: String,
        val subtitle: String,
        val placeId: String?,
        val point: GeoPoint?,
    )

    private val apiKey: String get() = prefs.mapsApiKey.trim()
    private val hasApiKey: Boolean get() = apiKey.isNotEmpty()
    private var loadedWithKey: String = ""
    private var mode = Mode.MINIMAL
    private var promptedThisSession = false
    private var quotaDialog: AlertDialog? = null

    private var webView: WebView? = null
    private var mapReady = false

    private var currentPos: GeoPoint? = null
    private var currentBearing = 0f
    private var currentSpeedKmh = 0
    private var destPos: GeoPoint? = null
    private var destLabel: String? = null
    private var routeDistanceM: Int? = null
    private var routeDurationSec: Int? = null
    private var routeStatusNote: String? = null
    private var activeRoutePoints: List<GeoPoint> = emptyList()
    private var routeSteps: List<RouteNavigator.RouteStep> = emptyList()

    private var navActive = false
    private var externalNavSnap: NavSnapshot? = null
    private var pinDropMode = false
    private var hudCollapsed = false
    private var extrasExpanded = false
    private var currentStepIdx = 0
    private var lastGuidance: RouteNavigator.GuidanceState? = null
    private var lastRerouteAtMs = 0L

    private var followScooter = true
    private var is3dTilt = true
    private var trafficOn = false
    private var listening = false
    private var compassListening = false
    private var searchGen = 0
    private var suggestGen = 0
    private var suppressSearchWatch = false
    private var mapAuthError = false
    private var lastCompassPushMs = 0L
    private var lastCompassDeg = -1f
    private val uiHandler = Handler(Looper.getMainLooper())
    private var suggestRunnable: Runnable? = null

    private val voice = VoiceGuidance(host).apply { enabled = prefs.navVoice }
    private val rotMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private val compassListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val ev = event ?: return
            if (mode != Mode.API_3D || !mapReady) return
            // At riding speed (>= 6 km/h) GPS bearing is immune to handlebar magnets.
            if (currentSpeedKmh >= 6) return
            SensorManager.getRotationMatrixFromVector(rotMatrix, ev.values)
            SensorManager.getOrientation(rotMatrix, orientationAngles)
            val rawDeg = ((Math.toDegrees(orientationAngles[0].toDouble()).toFloat()) + 360f) % 360f
            val smoothed = if (lastCompassDeg < 0f) {
                rawDeg
            } else {
                var diff = rawDeg - lastCompassDeg
                while (diff > 180f) diff -= 360f
                while (diff < -180f) diff += 360f
                (lastCompassDeg + diff * 0.35f + 360f) % 360f
            }
            val nowMs = System.currentTimeMillis()
            var delta = abs(smoothed - currentBearing)
            if (delta > 180f) delta = 360f - delta
            if (delta >= 4f && nowMs - lastCompassPushMs >= 120L) {
                lastCompassDeg = smoothed
                lastCompassPushMs = nowMs
                currentBearing = smoothed
                updateScooterOnMap(animate = followScooter)
            } else if (lastCompassDeg < 0f) {
                lastCompassDeg = smoothed
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val locationListener = LocationListener { loc -> onGpsLocation(loc) }
    private val navListener: (NavSnapshot?) -> Unit = { snap ->
        if (!navActive) syncWithExternalNav(snap)
        refreshMinimal()
    }
    private val dashListener: () -> Unit = {
        refreshMinimal()
        refresh3dHud()
    }

    // Containers
    private val rootContainer = FrameLayout(ui.ctx)
    private val minimalPage: View
    private val api3dContainer = FrameLayout(ui.ctx).apply { visibility = View.GONE }

    // Minimal HUD widgets (0 API quota)
    private val minTurnRing = TurnRingView(ui.ctx)
    private val minTurnDistance = TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = 34f
        setTextColor(Palette.TEXT)
    }
    private val minInstruction = ui.text("", 15f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val minStatusPill = ui.text("", 11f, Palette.ACCENT_SOFT, Ui.Weight.BOLD).apply {
        setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
        background = ui.rounded(Palette.ACCENT_BG, 10)
    }
    private val minEtaText = TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = 22f
        setTextColor(Palette.TEXT)
    }
    private val minRemainText = TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = 22f
        setTextColor(Palette.TEXT)
    }
    private val minSpeedText = TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = 22f
        setTextColor(Palette.TEXT)
    }
    private val minQuotaStatus = ui.text("", 12f, Palette.MUTED)
    private val minSwitch3dBtn: TextView

    // 3D API Map HUD widgets
    private val navBannerCard: LinearLayout
    private val navTurnRing = TurnRingView(ui.ctx)
    private val navStatusBadge: TextView
    private val navDistText: TextView
    private val navInstrText: TextView
    private val navThenText: TextView
    private val topStack: LinearLayout
    private val bottomStack: LinearLayout
    private val searchBar: LinearLayout
    private val searchInput: EditText
    private val searchClearBtn: TextView
    private val pinBtn: TextView
    private val goBtn: TextView
    private val suggestionsCard: LinearLayout
    private val pinOverlay: FrameLayout
    private val pinBanner: LinearLayout
    private val permissionBanner: LinearLayout
    private val controlsMoreBtn: TextView
    private val controlsExtrasBox: LinearLayout
    private val minimalToggleBtn: TextView
    private val tiltBtn: TextView
    private val trafficBtn: TextView
    private val followBtn: TextView
    private val voiceBtn: TextView
    private val musicBtn: TextView
    private val musicStrip = MusicControl.Strip(ui, floatingOverlay = true)

    private val badgeText: TextView
    private val collapseCardBtn: TextView
    private val quickChipsRow: LinearLayout
    private val riderHeaderRow: LinearLayout
    private val riderActionsRow: LinearLayout
    private val etaTitle: TextView
    private val metaText: TextView
    private val speedChip: TextView
    private val fixKeyBtn: TextView
    private val clearBtn: TextView
    private val externalMapsBtn: TextView
    private val dashNavBtn: TextView

    override val view: View

    init {
        // ---- Build Minimal HUD page (0 API uses) ----
        val minQuotaChip = ui.text("0 API USED", 10f, Palette.OK, Ui.Weight.BOLD).apply {
            background = ui.rounded(Palette.OK_BG, 8)
            setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3))
        }
        val minTopRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                ui.vstack(
                    2,
                    ui.text("Minimal Ride HUD", 22f, Palette.TEXT, Ui.Weight.BOLD),
                    ui.text("Mirrors turn-by-turn & ETA from Google Maps notifications", 12f, Palette.MUTED),
                ),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(minQuotaChip)
        }

        val turnHeaderRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(minStatusPill)
            addView(View(ui.ctx), LinearLayout.LayoutParams(0, 1, 1f))
            addView(ui.text("Limit", 12f, Palette.ACCENT_SOFT, Ui.Weight.MEDIUM).apply {
                setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4))
                isClickable = true
                isFocusable = true
                setOnClickListener { askDailyLimitDialog() }
            })
        }

        val turnBodyRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(minTurnRing, LinearLayout.LayoutParams(ui.dp(84), ui.dp(84)).apply { marginEnd = ui.dp(14) })
            addView(
                ui.vstack(4, minTurnDistance, minInstruction),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }

        val statEta = minStat("ETA", minEtaText)
        val statRemain = minStat("Left", minRemainText)
        val statSpeed = minStat("Speed", minSpeedText)
        val statsRow = ui.hstack(8, statEta, statRemain, statSpeed, weighted = true)

        val turnCard = ui.card(
            turnHeaderRow,
            turnBodyRow,
            statsRow,
            gapDp = 14,
            padDp = 18,
        )

        val openMapsBtn = ui.button("Open Native Google Maps", Ui.Btn.PRIMARY, 48) {
            host.launchExternalGoogleMaps()
        }
        minSwitch3dBtn = ui.button("Switch to 3D API Map", Ui.Btn.SECONDARY, 48) {
            confirmAndEnter3dMode()
        }
        val quotaCard = ui.card(
            ui.text("Daily API Protection (100/day Demo Key)", 14f, Palette.TEXT, Ui.Weight.BOLD),
            minQuotaStatus,
            ui.hstack(
                8,
                ui.button("Set Daily Limit", Ui.Btn.SECONDARY, 44) { askDailyLimitDialog() },
                minSwitch3dBtn,
                weighted = true,
            ),
            gapDp = 10,
            padDp = 16,
        )

        minimalPage = host.page(
            minTopRow,
            turnCard,
            openMapsBtn,
            quotaCard,
        )

        // ---- Prepare 3D Vector Map HUD widgets (WebView created lazily on API_3D!) ----
        navStatusBadge = ui.text("NAVIGATING · 2-WHEELER", 10f, 0xFFB8F5DB.toInt(), Ui.Weight.BOLD).apply {
            background = ui.rounded(0x33FFFFFF, 8)
            setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
        }
        navDistText = TextView(ui.ctx).apply {
            typeface = DashFonts.numbers
            textSize = 26f
            setTextColor(0xFFFFFFFF.toInt())
        }
        navInstrText = ui.text("", 15f, 0xFFFFFFFF.toInt(), Ui.Weight.BOLD).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        navThenText = ui.text("", 12f, 0xFFD2F5E6.toInt()).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        navBannerCard = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(0xF50B5D42.toInt(), 20, 0xFF34D399.toInt())
            elevation = ui.dp(6).toFloat()
            setPadding(ui.dp(12), ui.dp(12), ui.dp(14), ui.dp(12))
            visibility = View.GONE
            addView(navTurnRing, LinearLayout.LayoutParams(ui.dp(66), ui.dp(66)).apply { marginEnd = ui.dp(12) })
            addView(
                ui.vstack(3, navStatusBadge, navDistText, navInstrText, navThenText),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }

        searchInput = EditText(ui.ctx).apply {
            hint = "Search destination or drop pin"
            setHintTextColor(Palette.MUTED)
            setTextColor(Palette.TEXT)
            textSize = 15f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null
            setPadding(ui.dp(14), ui.dp(11), ui.dp(4), ui.dp(11))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO) {
                    triggerSearch()
                    true
                } else {
                    false
                }
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString().orEmpty()
                    searchClearBtn.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
                    if (suppressSearchWatch) return
                    scheduleSuggestions(q.trim())
                }
            })
        }
        searchClearBtn = ui.text("✕", 14f, Palette.MUTED, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(10), ui.dp(9), ui.dp(10), ui.dp(9))
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener {
                suppressSearchWatch = true
                searchInput.setText("")
                suppressSearchWatch = false
                searchClearBtn.visibility = View.GONE
                hideSuggestions()
            }
        }
        pinBtn = ui.text("📍 Pin", 12f, Palette.TEXT, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
            background = ui.pressable(Palette.INSET, 14, Palette.BORDER)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                it.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).withEndAction {
                    it.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }.start()
                togglePinDropMode()
            }
        }
        goBtn = ui.text("Go", 13f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10))
            background = ui.accentPressable(14)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                it.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).withEndAction {
                    it.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }.start()
                triggerSearch()
            }
        }
        searchBar = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ui.dp(54)
            background = ui.rounded(withAlpha(Palette.SHEET, 0xF3), 22, Palette.BORDER)
            elevation = ui.dp(5).toFloat()
            setPadding(ui.dp(6), ui.dp(5), ui.dp(6), ui.dp(5))
            addView(searchInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(searchClearBtn)
            addView(pinBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(6)
            })
            addView(goBtn)
        }
        pinBanner = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(withAlpha(Palette.SHEET, 0xF5), 16, Palette.ACCENT_MID)
            elevation = ui.dp(4).toFloat()
            setPadding(ui.dp(12), ui.dp(8), ui.dp(10), ui.dp(8))
            visibility = View.GONE
            addView(
                ui.text("Move map under crosshair or tap spot", 12f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) },
            )
            addView(ui.text("Cancel", 12f, Palette.MUTED, Ui.Weight.BOLD).apply {
                setPadding(ui.dp(10), ui.dp(7), ui.dp(10), ui.dp(7))
                isClickable = true
                isFocusable = true
                setOnClickListener { exitPinDropMode() }
            })
            addView(ui.text("Set Pin", 12f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
                setPadding(ui.dp(12), ui.dp(7), ui.dp(12), ui.dp(7))
                background = ui.accentPressable(10)
                isClickable = true
                isFocusable = true
                setOnClickListener { confirmCenterPin() }
            })
        }
        val pinCrosshair = ui.text("📍", 30f, Palette.ACCENT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, ui.dp(24))
        }
        pinOverlay = FrameLayout(ui.ctx).apply {
            visibility = View.GONE
            addView(pinCrosshair, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        suggestionsCard = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.rounded(withAlpha(Palette.SHEET, 0xF6), 16, Palette.BORDER)
            elevation = ui.dp(5).toFloat()
            visibility = View.GONE
        }

        val grantLocBtn = ui.text("Allow Location", 12f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
            background = ui.accentPressable(10)
            isClickable = true
            isFocusable = true
            setOnClickListener { host.requestMapLocation() }
        }
        permissionBanner = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(withAlpha(Palette.SHEET, 0xF5), 14, Palette.WARN)
            setPadding(ui.dp(12), ui.dp(8), ui.dp(10), ui.dp(8))
            visibility = View.GONE
            addView(
                ui.text("Location needed to place your scooter on the 3D map", 12f, Palette.TEXT)
                    .apply { maxLines = 2 },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) },
            )
            addView(grantLocBtn)
        }

        fun pill(label: String, onClick: () -> Unit): TextView = ui.text(label, 12f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
            background = ui.rounded(withAlpha(Palette.SHEET, 0xEE), 16, Palette.BORDER)
            elevation = ui.dp(3).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        fun compactPill(label: String, onClick: () -> Unit): TextView = ui.text(label, 11f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
            background = ui.rounded(Palette.INSET, 12, Palette.BORDER)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        minimalToggleBtn = compactPill("Minimal") { switchToMinimal() }
        tiltBtn = compactPill("3D") { toggle3d() }
        followBtn = compactPill("Follow") { centerOnScooter() }
        voiceBtn = pill("Voice") { toggleVoice() }
        trafficBtn = pill("Traffic") { toggleTraffic() }
        musicBtn = pill("Music") { toggleMusicBar() }
        controlsMoreBtn = pill("⋯") {
            extrasExpanded = !extrasExpanded
            updateControlsCollapse()
        }
        controlsExtrasBox = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(voiceBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
            addView(trafficBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
            addView(musicBtn)
        }

        val controlsCol = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(controlsMoreBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
            addView(controlsExtrasBox)
        }

        badgeText = ui.text("3D RIDER MAP", 10f, Palette.ACCENT_SOFT, Ui.Weight.BOLD).apply {
            background = ui.rounded(Palette.ACCENT_BG, 8)
            setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3))
        }
        collapseCardBtn = ui.text("▾", 14f, Palette.MUTED, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                hudCollapsed = !hudCollapsed
                refresh3dHud()
            }
        }
        speedChip = ui.text("-- km/h", 12f, Palette.TEXT, Ui.Weight.BOLD).apply {
            background = ui.rounded(Palette.INSET, 10, Palette.BORDER)
            setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
        }
        etaTitle = ui.text("Ready on Access 125", 17f, Palette.TEXT, Ui.Weight.BOLD).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        metaText = ui.text("Search a destination or drop a pin on the 3D map", 12f, Palette.MUTED).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        fixKeyBtn = ui.text("Edit Key", 12f, Palette.TEXT, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9))
            background = ui.pressable(Palette.INSET, 12, Palette.BORDER)
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { askApiKeyDialog() }
        }
        clearBtn = ui.text("✕", 14f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            minWidth = ui.dp(38)
            setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
            background = ui.pressable(Palette.INSET, 12, Palette.BORDER)
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { clearRoute() }
        }
        externalMapsBtn = ui.text("📍 Open in Maps", 12f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
            setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9))
            background = ui.pressable(Palette.INSET, 12, Palette.BORDER)
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { openExternalTurnByTurn() }
        }
        dashNavBtn = ui.text("Start Nav", 12f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(14), ui.dp(9), ui.dp(14), ui.dp(9))
            background = ui.accentPressable(12)
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleInAppNavigation() }
        }

        riderHeaderRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(badgeText)
            addView(View(ui.ctx), LinearLayout.LayoutParams(0, 1, 1f))
            addView(speedChip)
            addView(collapseCardBtn)
        }
        quickChipsRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(minimalToggleBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(6)
            })
            addView(tiltBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(6)
            })
            addView(followBtn)
        }
        riderActionsRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(fixKeyBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(8)
            })
            addView(clearBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(8)
            })
            addView(externalMapsBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(8)
            })
            addView(dashNavBtn)
        }

        val riderCard = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.rounded(withAlpha(Palette.SHEET, 0xF5), 20, Palette.BORDER)
            elevation = ui.dp(6).toFloat()
            setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11))
            addView(riderHeaderRow)
            addView(etaTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(6)
            })
            addView(metaText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(2)
            })
            addView(LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(quickChipsRow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = ui.dp(8)
                })
                addView(riderActionsRow)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(10)
            })
        }

        topStack = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(12), ui.dp(12), ui.dp(12), 0)
            addView(navBannerCard)
            addView(searchBar)
            addView(pinBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(6)
            })
            addView(suggestionsCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(6)
            })
            addView(permissionBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(8)
            })
        }
        bottomStack = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(musicStrip.view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(8)
            })
            addView(riderCard)
        }
        api3dContainer.addView(pinOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        api3dContainer.addView(topStack, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        api3dContainer.addView(controlsCol, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = ui.dp(12)
        })
        api3dContainer.addView(bottomStack, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(ui.dp(12), 0, ui.dp(12), ui.dp(12))
        })

        rootContainer.addView(minimalPage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        rootContainer.addView(api3dContainer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view = rootContainer
    }

    private fun minStat(title: String, valueView: TextView): LinearLayout =
        ui.vstack(2, ui.caption(title).apply { gravity = Gravity.CENTER }, valueView.apply { gravity = Gravity.CENTER }).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = ui.rounded(Palette.INSET, 14, Palette.BORDER)
            setPadding(ui.dp(6), ui.dp(10), ui.dp(6), ui.dp(10))
        }

    override fun onShow() {
        NavRepository.addListener(navListener)
        DashService.addStateListener(dashListener)
        MusicControl.startListening(host, musicStrip.listener)
        voice.enabled = prefs.navVoice
        val snap = NavRepository.current
        if (!navActive) syncWithExternalNav(snap, fromShow = true)
        refreshMinimal()
        if (mode == Mode.API_3D) {
            resume3dMap()
        } else if (!promptedThisSession && quotaDialog?.isShowing != true) {
            promptedThisSession = true
            askQuotaDialog()
        }
    }

    override fun onHide() {
        NavRepository.removeListener(navListener)
        DashService.removeStateListener(dashListener)
        MusicControl.stopListening(musicStrip.listener)
        quotaDialog?.dismiss()
        quotaDialog = null
        pause3dMap()
    }

    fun onDestroyMap() {
        suggestRunnable?.let { uiHandler.removeCallbacks(it) }
        voice.shutdown()
        if (navActive) NavRepository.clear()
        navActive = false
        externalNavSnap = null
        stopLocationUpdates()
        stopCompassUpdates()
        quotaDialog?.dismiss()
        webView?.destroy()
        webView = null
        mapReady = false
    }

    fun clearRouteIfOpen(): Boolean {
        if (mode == Mode.API_3D && destPos != null) {
            clearRoute()
            return true
        }
        return false
    }

    // ---- Quota Guard & Mode Switching -------------------------------------

    private fun askQuotaDialog() {
        val used = prefs.mapsApiUsedToday()
        val limit = prefs.mapsDailyLimit
        val over = used >= limit
        val keyHint = if (!hasApiKey) "\n\n(No Google Maps API key set on this device yet — add it in Settings › Dash or tap Set Key.)" else ""
        val msg = buildString {
            append("Loading the Full 3D Rider Map uses your daily Google Maps API limit.\n\n")
            append("Today's count: $used / $limit API uses\n")
            append("• Minimal HUD: 0 API uses (live turn-by-turn icons, instruction & ETA from Maps notification)\n")
            append("• Full 3D API Map: 1 use per load + 1 per route search")
            if (over) append("\n\nDaily limit reached ($used/$limit). Recommend staying in Minimal HUD.")
            append(keyHint)
        }
        val b = AlertDialog.Builder(host, host.dialogTheme)
            .setTitle(if (over) "Daily API Limit Reached ($used/$limit)" else "Maps View · Quota Guard")
            .setMessage(msg)
            .setPositiveButton("Minimal HUD (0 API)") { _, _ -> switchToMinimal() }
            .setNeutralButton(if (hasApiKey) "Set Limit" else "Set API Key") { _, _ ->
                if (hasApiKey) askDailyLimitDialog() else askApiKeyDialog()
            }
        if (hasApiKey) {
            b.setNegativeButton(if (over) "Use 3D Anyway" else "Use 3D API Map") { _, _ -> enter3dMode() }
        }
        quotaDialog = b.show()
    }

    private fun confirmAndEnter3dMode() {
        if (!hasApiKey) {
            AlertDialog.Builder(host, host.dialogTheme)
                .setTitle("Google Maps 3D Setup")
                .setMessage(
                    "Paste your personal Google Maps API / Demo Key on this device to unlock the 3D Map & Routes view.\n\n" +
                        "The key stays strictly inside your phone (never baked into APKs or backups).",
                )
                .setPositiveButton("Set API Key") { _, _ -> askApiKeyDialog() }
                .setNeutralButton("Stay Minimal", null)
                .setNegativeButton("Open Google Maps") { _, _ -> host.launchExternalGoogleMaps() }
                .show()
            return
        }
        askQuotaDialog()
    }

    private fun askApiKeyDialog() {
        val input = EditText(ui.ctx).apply {
            hint = "AIza..."
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
        }
        AlertDialog.Builder(host, host.dialogTheme)
            .setTitle("Set Google Maps API Key")
            .setMessage("Stored only locally on this device (Settings › Dash › Google Maps API Key).")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                prefs.mapsApiKey = input.text.toString().trim()
                resetWebView()
                refreshMinimal()
                if (hasApiKey) {
                    host.toast("API key saved locally")
                    askQuotaDialog()
                } else if (mode == Mode.API_3D) {
                    switchToMinimal()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun resetWebView() {
        webView?.let { wv ->
            api3dContainer.removeView(wv)
            wv.destroy()
        }
        webView = null
        mapReady = false
        mapAuthError = false
        routeStatusNote = null
        loadedWithKey = ""
    }

    private fun askDailyLimitDialog() {
        val input = EditText(ui.ctx).apply {
            setText(prefs.mapsDailyLimit.toString())
            hint = "e.g. 25"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
        }
        AlertDialog.Builder(host, host.dialogTheme)
            .setTitle("Daily Google Maps API Limit")
            .setMessage("Soft daily limit for 3D Map loads + Route searches (today: ${prefs.mapsApiUsedToday()} used; Demo Key caps free at 100/day).")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                input.text.toString().toIntOrNull()?.let { prefs.mapsDailyLimit = it }
                refreshMinimal()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun switchToMinimal() {
        mode = Mode.MINIMAL
        pause3dMap()
        api3dContainer.visibility = View.GONE
        minimalPage.visibility = View.VISIBLE
        refreshMinimal()
    }

    private fun enter3dMode() {
        if (!hasApiKey) return
        val newUsed = prefs.recordMapsApiUse()
        mode = Mode.API_3D
        minimalPage.visibility = View.GONE
        api3dContainer.visibility = View.VISIBLE
        ensureWebMapCreated()
        resume3dMap()
        refresh3dHud()
        host.toast("3D API Map · Today $newUsed/${prefs.mapsDailyLimit} uses")
    }

    // ---- WebView Vector 3D Map (Google Maps JS API + Native GPS Bridge) ----

    private fun ensureWebMapCreated() {
        val currentKey = apiKey
        if (currentKey.isEmpty()) return
        if (webView != null && loadedWithKey == currentKey) return
        if (webView != null) resetWebView()
        loadedWithKey = currentKey
        seedInitialLocation()
        val initLat = currentPos?.latitude ?: 19.0760
        val initLng = currentPos?.longitude ?: 72.8777
        val scheme = if (Palette.isLight) "LIGHT" else "DARK"

        @Suppress("DEPRECATION")
        val wv = WebView(ui.ctx).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            setBackgroundColor(if (Palette.isLight) 0xFFF3F5F8.toInt() else 0xFF121622.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            addJavascriptInterface(MapJsBridge(), "AccessBridge")
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(msg: ConsoleMessage?): Boolean {
                    val text = msg?.message().orEmpty()
                    val isError = msg?.messageLevel() == ConsoleMessage.MessageLevel.ERROR
                    if ((isError && text.contains("Google Maps", ignoreCase = true)) ||
                        text.contains("MapError", ignoreCase = false)
                    ) {
                        val friendly = parseGoogleMapsConsoleError(text)
                        host.runOnUiThread {
                            mapAuthError = true
                            routeStatusNote = friendly
                            refresh3dHud()
                        }
                    }
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val u = request?.url?.toString().orEmpty()
                    if (u.startsWith("https://localhost")) return false
                    return true
                }
            }
        }
        webView = wv
        api3dContainer.addView(wv, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        wv.loadDataWithBaseURL("https://localhost/", buildVectorMapHtml(currentKey, initLat, initLng, scheme), "text/html", "UTF-8", null)
    }

    private inner class MapJsBridge {
        @JavascriptInterface
        fun onMapReady() {
            host.runOnUiThread {
                mapReady = true
                val isNav = navActive || externalNavSnap != null
                updateScooterOnMap(animate = true)
                if (activeRoutePoints.size >= 2 && destPos != null) {
                    pushRouteToJs(activeRoutePoints, destPos!!, destLabel ?: "Destination", fitCamera = !isNav)
                }
                jsEval("setTilt(${if (is3dTilt) (if (isNav) 56 else 48) else 0}); setTraffic($trafficOn); setNavCameraMode($isNav); setPinMode($pinDropMode);")
            }
        }

        @JavascriptInterface
        fun onUserPan() {
            host.runOnUiThread {
                followScooter = false
                updateControlPills()
            }
        }

        @JavascriptInterface
        fun onLongPress(lat: Double, lng: Double) {
            host.runOnUiThread {
                exitPinDropMode()
                setDestination(GeoPoint(lat, lng), "Pinned Destination")
            }
        }

        @JavascriptInterface
        fun onMapError(msg: String) {
            host.runOnUiThread {
                mapAuthError = true
                if (routeStatusNote.isNullOrBlank()) {
                    routeStatusNote = msg
                }
                refresh3dHud()
                host.toast(routeStatusNote ?: msg)
            }
        }
    }

    private fun jsEval(script: String) {
        val wv = webView ?: return
        if (!mapReady) return
        wv.evaluateJavascript(script, null)
    }

    private fun updateScooterOnMap(animate: Boolean) {
        val pos = currentPos ?: return
        val lock = if (animate && followScooter) "true" else "false"
        val isNav = navActive || externalNavSnap != null
        val tiltDeg = when {
            !is3dTilt -> 0
            isNav -> 56
            else -> 48
        }
        val navFlag = if (isNav) "true" else "false"
        jsEval("updateScooter(${pos.latitude}, ${pos.longitude}, $currentBearing, $lock, $tiltDeg, $navFlag);")
    }

    private fun pushRouteToJs(points: List<GeoPoint>, dest: GeoPoint, label: String, fitCamera: Boolean = !navActive) {
        val arr = JSONArray()
        for (p in points) {
            arr.put(JSONObject().put("lat", p.latitude).put("lng", p.longitude))
        }
        val escaped = JSONObject.quote(label)
        val fitFlag = if (fitCamera) "true" else "false"
        jsEval("setRoute(${arr}, ${dest.latitude}, ${dest.longitude}, $escaped, $fitFlag);")
    }

    private fun resume3dMap() {
        webView?.onResume()
        startCompassUpdates()
        val hasLoc = hasLocationPermission()
        permissionBanner.visibility = if (hasLoc) View.GONE else View.VISIBLE
        if (hasLoc) {
            startLocationUpdates()
            seedInitialLocation()
            updateScooterOnMap(animate = true)
        } else if (currentPos == null) {
            Parking.get(host)?.let { p ->
                currentPos = GeoPoint(p.lat, p.lng)
                updateScooterOnMap(animate = true)
            }
        }
        updateControlPills()
        refresh3dHud()
    }

    private fun pause3dMap() {
        stopCompassUpdates()
        if (!navActive) stopLocationUpdates()
        webView?.onPause()
    }

    // ---- Minimal HUD rendering (0 API uses) -------------------------------

    private fun refreshMinimal() {
        val nav = NavRepository.current
        val live = DashService.liveBike
        val art = nav?.let { TurnArt.of(it.icon) }
        minTurnRing.set(art, nav?.metersToTurn)

        if (nav == null) {
            minStatusPill.text = "IDLE · 0 API USED"
            minStatusPill.setTextColor(Palette.MUTED)
            minStatusPill.background = ui.rounded(Palette.INSET, 10)
            minTurnDistance.text = "--"
            minTurnDistance.setTextColor(Palette.MUTED)
            val parked = Parking.get(host)?.place
            minInstruction.text = parked?.let { "Parked near $it · Start Google Maps to see live turns & ETA here" }
                ?: "Start a route in Google Maps — live turn icons & ETA appear here automatically"
            minEtaText.text = "--"
            minRemainText.text = "--"
        } else {
            val rerouting = nav.status == SuzukiFrames.NavStatus.REROUTING
            minStatusPill.text = if (rerouting) "REROUTING" else "ACTIVE NAVIGATION"
            minStatusPill.setTextColor(if (rerouting) Palette.WARN else Palette.OK)
            minStatusPill.background = ui.rounded(if (rerouting) Palette.WARN_BG else Palette.OK_BG, 10)
            minTurnDistance.text = nav.metersToTurn?.let { formatDist(it) } ?: "--"
            minTurnDistance.setTextColor(Palette.TEXT)
            minInstruction.text = nav.instruction?.takeIf { it.isNotBlank() }
                ?: nav.icon?.label
                ?: "Follow the route"
            val is24 = DateFormat.is24HourFormat(host)
            minEtaText.text = nav.eta?.format(
                DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a", Locale.US),
            ) ?: "--"
            minRemainText.text = nav.remainingMeters?.let { formatDist(it) } ?: "--"
        }
        minSpeedText.text = live?.let { "${it.speedKmh} km/h" } ?: "--"

        val used = prefs.mapsApiUsedToday()
        val limit = prefs.mapsDailyLimit
        minQuotaStatus.text = if (hasApiKey) {
            "Today's 3D API usage: $used / $limit uses · Switch anytime for raised 3D buildings & 2-wheeler route."
        } else {
            "Minimal HUD needs 0 API keys. Add your key in Settings › Dash (on-device only) to unlock 3D API Map."
        }
        minSwitch3dBtn.text = if (hasApiKey) "3D API Map ($used/$limit)" else "3D Map Setup"
    }

    private fun formatDist(m: Double): String =
        if (m < 1000) "${(m / 10).toInt() * 10} m" else String.format(Locale.US, "%.1f km", m / 1000.0)

    // ---- Native GPS + Map Controls + Routes API ---------------------------

    private fun hasLocationPermission(): Boolean =
        host.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            host.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun seedInitialLocation() {
        if (!hasLocationPermission()) {
            if (currentPos == null) {
                Parking.get(host)?.let { currentPos = GeoPoint(it.lat, it.lng) }
            }
            return
        }
        val lm = host.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val best = lm.getProviders(true)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (best != null) {
            currentPos = GeoPoint(best.latitude, best.longitude)
            if (best.hasBearing()) currentBearing = best.bearing
        } else if (currentPos == null) {
            Parking.get(host)?.let { currentPos = GeoPoint(it.lat, it.lng) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (listening || !hasLocationPermission()) return
        val lm = host.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        listening = true
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)) {
                runCatching { lm.requestLocationUpdates(provider, 1_500L, 2f, locationListener, Looper.getMainLooper()) }
            }
        }
    }

    private fun stopLocationUpdates() {
        if (!listening) return
        listening = false
        val lm = host.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        runCatching { lm.removeUpdates(locationListener) }
    }

    private fun startCompassUpdates() {
        if (compassListening) return
        val sm = host.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
            ?: return
        compassListening = true
        runCatching { sm.registerListener(compassListener, sensor, SensorManager.SENSOR_DELAY_UI) }
    }

    private fun stopCompassUpdates() {
        if (!compassListening) return
        compassListening = false
        val sm = host.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        runCatching { sm.unregisterListener(compassListener) }
    }

    private fun onGpsLocation(loc: Location) {
        currentPos = GeoPoint(loc.latitude, loc.longitude)
        val spd = if (loc.hasSpeed()) (loc.speed * 3.6f).toInt() else 0
        currentSpeedKmh = spd
        if (loc.hasBearing() && (spd >= 6 || !compassListening)) {
            currentBearing = loc.bearing
        }
        if (navActive) {
            updateInAppGuidance()
        }
        if (mode == Mode.API_3D) {
            updateScooterOnMap(animate = followScooter)
            refresh3dHud()
        }
    }

    private fun togglePinDropMode() {
        if (pinDropMode) {
            exitPinDropMode()
        } else {
            hideSuggestions()
            hideKeyboard()
            pinDropMode = true
            pinOverlay.visibility = View.VISIBLE
            TransitionManager.beginDelayedTransition(topStack)
            pinBanner.visibility = View.VISIBLE
            jsEval("setPinMode(true);")
            updateControlPills()
        }
    }

    private fun exitPinDropMode() {
        if (!pinDropMode) return
        pinDropMode = false
        pinOverlay.visibility = View.GONE
        TransitionManager.beginDelayedTransition(topStack)
        pinBanner.visibility = View.GONE
        jsEval("setPinMode(false);")
        updateControlPills()
    }

    private fun confirmCenterPin() {
        jsEval("confirmCenterPin();")
    }

    private fun toggleVoice() {
        val next = !prefs.navVoice
        prefs.navVoice = next
        voice.enabled = next
        updateControlPills()
        host.toast(if (next) "Voice guidance ON" else "Voice guidance muted")
    }

    private fun toggleMusicBar() {
        val next = !prefs.showMusicBar
        prefs.showMusicBar = next
        TransitionManager.beginDelayedTransition(bottomStack)
        musicStrip.view.visibility = if (next) View.VISIBLE else View.GONE
        updateControlPills()
    }

    private fun updateControlsCollapse() {
        val showExtras = extrasExpanded || (!navActive && externalNavSnap == null)
        controlsMoreBtn.visibility = if (navActive || externalNavSnap != null) View.VISIBLE else View.GONE
        controlsExtrasBox.visibility = if (showExtras) View.VISIBLE else View.GONE
        controlsMoreBtn.text = if (showExtras) "▴" else "⋯"
    }

    private fun toggle3d() {
        is3dTilt = !is3dTilt
        val isNav = navActive || externalNavSnap != null
        jsEval("setTilt(${if (is3dTilt) (if (isNav) 56 else 48) else 0});")
        updateControlPills()
    }

    private fun toggleTraffic() {
        trafficOn = !trafficOn
        jsEval("setTraffic($trafficOn);")
        updateControlPills()
    }

    private fun centerOnScooter() {
        followScooter = true
        if (currentPos == null && !hasLocationPermission()) {
            host.requestMapLocation()
            return
        }
        seedInitialLocation()
        updateScooterOnMap(animate = true)
        updateControlPills()
    }

    private fun updateControlPills() {
        fun styleFloating(btn: TextView, active: Boolean) {
            btn.background = if (active) {
                ui.rounded(withAlpha(Palette.ACCENT, 0xE6), 16, Palette.ACCENT_MID)
            } else {
                ui.rounded(withAlpha(Palette.SHEET, 0xEE), 16, Palette.BORDER)
            }
            btn.setTextColor(if (active) Palette.ON_ACCENT else Palette.TEXT)
        }
        fun styleCompact(btn: TextView, active: Boolean) {
            btn.background = if (active) {
                ui.rounded(withAlpha(Palette.ACCENT, 0xE6), 12, Palette.ACCENT_MID)
            } else {
                ui.rounded(Palette.INSET, 12, Palette.BORDER)
            }
            btn.setTextColor(if (active) Palette.ON_ACCENT else Palette.TEXT)
        }
        tiltBtn.text = if (is3dTilt) "3D" else "2D"
        voiceBtn.text = if (prefs.navVoice) "Voice" else "Muted"
        styleCompact(minimalToggleBtn, false)
        styleCompact(tiltBtn, is3dTilt)
        styleCompact(followBtn, followScooter)
        styleFloating(trafficBtn, trafficOn)
        styleFloating(voiceBtn, prefs.navVoice)
        styleFloating(musicBtn, prefs.showMusicBar)
        styleFloating(controlsMoreBtn, extrasExpanded)
        pinBtn.background = if (pinDropMode) {
            ui.rounded(withAlpha(Palette.ACCENT, 0xE6), 14, Palette.ACCENT_MID)
        } else {
            ui.pressable(Palette.INSET, 14, Palette.BORDER)
        }
        pinBtn.setTextColor(if (pinDropMode) Palette.ON_ACCENT else Palette.TEXT)
        updateControlsCollapse()
    }

    private fun syncWithExternalNav(snap: NavSnapshot?, fromShow: Boolean = false) {
        if (navActive) return
        val external = snap?.takeIf { it.iconSource != "maps-inapp" }
        val wasActive = externalNavSnap != null
        externalNavSnap = external
        if (external != null) {
            if (!wasActive) {
                hudCollapsed = true
                extrasExpanded = false
                followScooter = true
                if (!trafficOn) {
                    trafficOn = true
                    jsEval("setTraffic(true);")
                }
                jsEval("setNavCameraMode(true);")
            }
            if (fromShow && mode == Mode.API_3D) {
                seedInitialLocation()
                startLocationUpdates()
                updateScooterOnMap(animate = true)
            }
            updateControlPills()
            refresh3dHud()
        } else if (wasActive) {
            hudCollapsed = false
            jsEval("setNavCameraMode(false);")
            updateControlPills()
            refresh3dHud()
        }
    }

    // ---- Live Search Recommendations + Geocoding --------------------------

    private fun hideSuggestions() {
        suggestGen++
        suggestRunnable?.let { uiHandler.removeCallbacks(it) }
        suggestionsCard.visibility = View.GONE
        suggestionsCard.removeAllViews()
    }

    private fun scheduleSuggestions(query: String) {
        suggestRunnable?.let { uiHandler.removeCallbacks(it) }
        if (query.length < 3 || navActive) {
            hideSuggestions()
            return
        }
        val r = Runnable { fetchSuggestions(query) }
        suggestRunnable = r
        uiHandler.postDelayed(r, 480L)
    }

    private fun fetchSuggestions(query: String) {
        val gen = ++suggestGen
        val k = apiKey
        val origin = currentPos
        Thread {
            var items = if (k.isNotEmpty()) fetchPlacesAutocomplete(query, origin, k) else emptyList()
            if (items.isEmpty()) {
                items = fetchGeocoderSuggestions(query, origin)
            }
            host.runOnUiThread {
                if (gen != suggestGen || navActive) return@runOnUiThread
                renderSuggestions(items)
            }
        }.start()
    }

    private fun renderSuggestions(items: List<SearchSuggestion>) {
        suggestionsCard.removeAllViews()
        if (items.isEmpty()) {
            suggestionsCard.visibility = View.GONE
            return
        }
        items.take(5).forEachIndexed { idx, item ->
            if (idx > 0) {
                suggestionsCard.addView(View(ui.ctx).apply {
                    setBackgroundColor(Palette.BORDER)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
            }
            val row = LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
                isClickable = true
                isFocusable = true
                background = ui.pressable(0x00000000, 12, 0x00000000)
                addView(ui.text(item.title, 14f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (item.subtitle.isNotBlank()) {
                    addView(ui.text(item.subtitle, 11f, Palette.MUTED).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                setOnClickListener { pickSuggestion(item) }
            }
            suggestionsCard.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        suggestionsCard.visibility = View.VISIBLE
    }

    private fun pickSuggestion(item: SearchSuggestion) {
        suppressSearchWatch = true
        searchInput.setText(item.title)
        searchInput.setSelection(item.title.length)
        suppressSearchWatch = false
        hideSuggestions()
        hideKeyboard()
        val label = if (item.subtitle.isNotBlank()) "${item.title}, ${item.subtitle}" else item.title
        if (item.point != null) {
            setDestination(item.point, item.title)
            return
        }
        val pid = item.placeId ?: return
        val gen = ++searchGen
        routeStatusNote = "Loading \"${item.title}\"…"
        refresh3dHud()
        Thread {
            val resolved = resolvePlaceDetails(pid) ?: geocodeDestination(label)
            host.runOnUiThread {
                if (gen != searchGen) return@runOnUiThread
                if (resolved == null) {
                    routeStatusNote = null
                    refresh3dHud()
                    host.toast("Couldn't resolve \"${item.title}\".")
                } else {
                    setDestination(resolved.first, item.title)
                }
            }
        }.start()
    }

    private fun fetchPlacesAutocomplete(query: String, origin: GeoPoint?, key: String): List<SearchSuggestion> {
        return try {
            val body = JSONObject().apply {
                put("input", query)
                put("languageCode", "en")
                put("regionCode", "IN")
                if (origin != null) {
                    put(
                        "locationBias",
                        JSONObject().put(
                            "circle",
                            JSONObject()
                                .put("center", JSONObject().put("latitude", origin.latitude).put("longitude", origin.longitude))
                                .put("radius", 50_000.0),
                        ),
                    )
                    put("origin", JSONObject().put("latitude", origin.latitude).put("longitude", origin.longitude))
                }
            }
            val url = URL("https://places.googleapis.com/v1/places:autocomplete")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4_500
                readTimeout = 4_500
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("X-Goog-Api-Key", key)
                setRequestProperty(
                    "X-Goog-FieldMask",
                    "suggestions.placePrediction.placeId,suggestions.placePrediction.structuredFormat,suggestions.placePrediction.text,suggestions.placePrediction.distanceMeters",
                )
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return emptyList()
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONObject(text).optJSONArray("suggestions") ?: return emptyList()
            val out = ArrayList<SearchSuggestion>(arr.length())
            for (i in 0 until arr.length()) {
                val pred = arr.optJSONObject(i)?.optJSONObject("placePrediction") ?: continue
                val pid = pred.optString("placeId")
                if (pid.isBlank()) continue
                val fmt = pred.optJSONObject("structuredFormat")
                val main = fmt?.optJSONObject("mainText")?.optString("text").orEmpty()
                    .ifBlank { pred.optJSONObject("text")?.optString("text").orEmpty() }
                if (main.isBlank()) continue
                val sec = fmt?.optJSONObject("secondaryText")?.optString("text").orEmpty()
                val distM = pred.optInt("distanceMeters", -1)
                val distLabel = if (distM > 0) formatDist(distM.toDouble()) else ""
                val sub = listOf(distLabel, sec).filter { it.isNotBlank() }.joinToString(" · ")
                out += SearchSuggestion(main, sub, pid, null)
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun resolvePlaceDetails(placeId: String): Pair<GeoPoint, String>? {
        val k = apiKey
        if (k.isEmpty()) return null
        return try {
            val encodedId = URLEncoder.encode(placeId, "UTF-8")
            val url = URL("https://places.googleapis.com/v1/places/$encodedId?languageCode=en")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 5_000
                setRequestProperty("X-Goog-Api-Key", k)
                setRequestProperty("X-Goog-FieldMask", "location,displayName,formattedAddress")
            }
            if (conn.responseCode !in 200..299) return null
            val obj = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val loc = obj.optJSONObject("location") ?: return null
            val lat = loc.optDouble("latitude", Double.NaN)
            val lng = loc.optDouble("longitude", Double.NaN)
            if (lat.isNaN() || lng.isNaN()) return null
            val name = obj.optJSONObject("displayName")?.optString("text").orEmpty()
                .ifBlank { obj.optString("formattedAddress") }
            GeoPoint(lat, lng) to name
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchGeocoderSuggestions(query: String, origin: GeoPoint?): List<SearchSuggestion> {
        return try {
            val g = Geocoder(host, Locale.ENGLISH)
            @Suppress("DEPRECATION")
            val list = if (origin != null) {
                g.getFromLocationName(query, 5, origin.latitude - 0.8, origin.longitude - 0.8, origin.latitude + 0.8, origin.longitude + 0.8)
                    ?.takeIf { it.isNotEmpty() }
                    ?: g.getFromLocationName(query, 5)
            } else {
                g.getFromLocationName(query, 5)
            } ?: return emptyList()
            list.mapNotNull { addr ->
                val title = listOfNotNull(addr.featureName, addr.thoroughfare)
                    .distinct()
                    .joinToString(", ")
                    .ifBlank { addr.locality ?: query }
                val sub = listOfNotNull(addr.subLocality, addr.locality, addr.adminArea)
                    .distinct()
                    .joinToString(", ")
                SearchSuggestion(title, sub, null, GeoPoint(addr.latitude, addr.longitude))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun triggerSearch() {
        val query = searchInput.text.toString().trim()
        if (query.isEmpty()) {
            host.toast("Enter a destination to route")
            return
        }
        hideSuggestions()
        hideKeyboard()
        val gen = ++searchGen
        routeStatusNote = "Finding \"$query\"…"
        refresh3dHud()
        Thread {
            val resolved = geocodeDestination(query)
            host.runOnUiThread {
                if (gen != searchGen) return@runOnUiThread
                if (resolved == null) {
                    routeStatusNote = null
                    refresh3dHud()
                    host.toast("Couldn't find \"$query\". Try adding city/area or long-press the map.")
                } else {
                    setDestination(resolved.first, resolved.second)
                }
            }
        }.start()
    }

    private fun geocodeDestination(query: String): Pair<GeoPoint, String>? {
        // First try Android built-in Geocoder (0 API quota cost).
        try {
            val g = Geocoder(host, Locale.ENGLISH)
            val cur = currentPos
            @Suppress("DEPRECATION")
            val list = if (cur != null) {
                g.getFromLocationName(query, 1, cur.latitude - 0.5, cur.longitude - 0.5, cur.latitude + 0.5, cur.longitude + 0.5)
                    ?.takeIf { it.isNotEmpty() }
                    ?: g.getFromLocationName(query, 1)
            } else {
                g.getFromLocationName(query, 1)
            }
            val addr = list?.firstOrNull()
            if (addr != null) {
                val name = listOfNotNull(addr.featureName, addr.subLocality ?: addr.locality)
                    .distinct()
                    .joinToString(", ")
                    .ifBlank { query }
                return GeoPoint(addr.latitude, addr.longitude) to name
            }
        } catch (_: Exception) {
        }
        val k = apiKey
        if (k.isEmpty()) return null
        // Fallback: Google Geocoding Web API (supported by Demo Key / Google Cloud key).
        return try {
            val q = URLEncoder.encode(query, "UTF-8")
            val url = URL("https://maps.googleapis.com/maps/api/geocode/json?address=$q&language=en&key=$k")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 6_000
            }
            if (conn.responseCode !in 200..299) return null
            val res = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                .optJSONArray("results")?.optJSONObject(0) ?: return null
            val loc = res.optJSONObject("geometry")?.optJSONObject("location") ?: return null
            val name = res.optString("formatted_address").ifBlank { query }
            GeoPoint(loc.getDouble("lat"), loc.getDouble("lng")) to name
        } catch (_: Exception) {
            null
        }
    }

    private fun setDestination(target: GeoPoint, label: String, keepNavState: Boolean = false) {
        destPos = target
        destLabel = label
        if (!keepNavState) {
            if (navActive) {
                navActive = false
                NavRepository.clear()
            }
            currentStepIdx = 0
            lastGuidance = null
        }
        routeSteps = emptyList()
        routeDistanceM = null
        routeDurationSec = null
        routeStatusNote = if (keepNavState) "Rerouting 2-wheeler path…" else "Calculating 2-wheeler route…"
        val origin = currentPos
        if (origin == null) {
            routeStatusNote = "Waiting for GPS to draw route"
            jsEval("setDestOnly(${target.latitude}, ${target.longitude}, ${JSONObject.quote(label)});")
            refresh3dHud()
            return
        }
        if (!keepNavState) {
            followScooter = false
            updateControlPills()
        }
        refresh3dHud()

        val used = prefs.recordMapsApiUse()
        if (used > prefs.mapsDailyLimit) {
            host.toast("Daily limit reached ($used/${prefs.mapsDailyLimit}) — showing direct estimate")
            val direct = listOf(origin, target)
            activeRoutePoints = direct
            val meters = distanceMeters(origin, target).toInt()
            routeDistanceM = meters
            routeDurationSec = ((meters / 1000.0) / 28.0 * 3600.0).toInt().coerceAtLeast(60)
            routeStatusNote = "Daily limit ($used/${prefs.mapsDailyLimit}) · Direct estimate"
            pushRouteToJs(direct, target, label, fitCamera = !keepNavState)
            if (navActive) updateInAppGuidance()
            refresh3dHud()
            return
        }

        val gen = ++searchGen
        Thread {
            val route = fetchRoutesApi(origin, target)
            host.runOnUiThread {
                if (gen != searchGen || destPos != target) return@runOnUiThread
                if (route != null && route.points.size >= 2) {
                    activeRoutePoints = route.points
                    routeSteps = route.steps
                    currentStepIdx = 0
                    routeDistanceM = route.distanceMeters
                    routeDurationSec = route.durationSeconds
                    routeStatusNote = null
                    pushRouteToJs(route.points, target, label, fitCamera = !keepNavState)
                } else {
                    val direct = listOf(origin, target)
                    activeRoutePoints = direct
                    routeSteps = emptyList()
                    val meters = distanceMeters(origin, target).toInt()
                    routeDistanceM = meters
                    routeDurationSec = ((meters / 1000.0) / 28.0 * 3600.0).toInt().coerceAtLeast(60)
                    routeStatusNote = "Direct estimate (Demo Key limit or offline)"
                    pushRouteToJs(direct, target, label, fitCamera = !keepNavState)
                }
                if (navActive) updateInAppGuidance()
                refresh3dHud()
            }
        }.start()
    }

    private fun toggleInAppNavigation() {
        val dest = destPos
        if (dest == null) {
            openExternalTurnByTurn()
            return
        }
        if (navActive) {
            stopInAppNavigation(clearRouteToo = false)
        } else {
            startInAppNavigation()
        }
    }

    private fun startInAppNavigation() {
        if (destPos == null) return
        if (!hasLocationPermission()) {
            host.requestMapLocation()
            host.toast("Allow Location to start live turn-by-turn navigation")
            return
        }
        hideSuggestions()
        hideKeyboard()
        exitPinDropMode()
        navActive = true
        externalNavSnap = null
        hudCollapsed = true
        extrasExpanded = false
        followScooter = true
        is3dTilt = true
        if (!trafficOn) {
            trafficOn = true
            jsEval("setTraffic(true);")
        }
        voice.initIfNeeded()
        jsEval("setNavCameraMode(true);")
        updateInAppGuidance()
        voice.onNavigationStarted(destLabel ?: "Destination", lastGuidance)
        updateScooterOnMap(animate = true)
        updateControlPills()
        refresh3dHud()
        val bikeNote = if (DashService.liveBike != null) " · Syncing to Access 125 dash" else ""
        host.toast("2-Wheeler Navigation started$bikeNote")
    }

    private fun stopInAppNavigation(clearRouteToo: Boolean) {
        navActive = false
        lastGuidance = null
        hudCollapsed = false
        voice.reset()
        NavRepository.clear()
        jsEval("setNavCameraMode(false);")
        if (clearRouteToo) {
            clearRoute()
            return
        }
        followScooter = true
        updateScooterOnMap(animate = true)
        updateControlPills()
        refresh3dHud()
        host.toast("Navigation ended")
    }

    private fun updateInAppGuidance() {
        if (!navActive) return
        val pos = currentPos ?: return
        val dest = destPos
        val label = destLabel ?: "Destination"
        val guidance = RouteNavigator.evaluate(
            steps = routeSteps,
            currentStepIdx = currentStepIdx,
            pos = pos.toNav(),
            dest = dest?.toNav(),
            destLabel = label,
            leftHandTraffic = prefs.leftHandTraffic,
        )
        currentStepIdx = guidance.stepIndex
        lastGuidance = guidance
        routeDistanceM = guidance.remainingMeters.toInt()
        routeDurationSec = guidance.remainingSeconds
        voice.onGuidanceUpdate(guidance, label)

        val etaTime = LocalTime.now().plusSeconds(guidance.remainingSeconds.toLong())
        NavRepository.update(
            NavSnapshot(
                icon = guidance.icon,
                iconSource = "maps-inapp",
                metersToTurn = guidance.metersToTurn,
                instruction = guidance.instruction,
                remainingMeters = guidance.remainingMeters,
                eta = etaTime,
                status = if (guidance.offRoute) SuzukiFrames.NavStatus.REROUTING else SuzukiFrames.NavStatus.OK,
            ),
        )

        if (guidance.arrived) {
            routeStatusNote = "Arrived at $label"
            host.toast("Arrived at $label")
            navActive = false
            NavRepository.scheduleEnd(6_000L)
            jsEval("setNavCameraMode(false);")
            refresh3dHud()
            return
        }

        if (guidance.offRoute) {
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastRerouteAtMs >= 15_000L && dest != null && prefs.mapsApiUsedToday() < prefs.mapsDailyLimit) {
                lastRerouteAtMs = nowMs
                setDestination(dest, label, keepNavState = true)
            }
        }
    }

    private fun clearRoute() {
        searchGen++
        if (navActive) {
            navActive = false
            voice.reset()
            NavRepository.clear()
            jsEval("setNavCameraMode(false);")
        }
        destPos = null
        destLabel = null
        routeSteps = emptyList()
        currentStepIdx = 0
        lastGuidance = null
        routeDistanceM = null
        routeDurationSec = null
        routeStatusNote = null
        activeRoutePoints = emptyList()
        jsEval("clearRoute();")
        followScooter = true
        updateScooterOnMap(animate = true)
        updateControlPills()
        refresh3dHud()
    }

    private fun refresh3dHud() {
        val liveSpeed = DashService.liveBike?.speedKmh ?: currentSpeedKmh
        speedChip.text = "$liveSpeed km/h"
        val dest = destPos
        val ext = if (!navActive) externalNavSnap else null
        val isNav = (navActive && dest != null) || ext != null
        val note = routeStatusNote

        TransitionManager.beginDelayedTransition(topStack)
        fixKeyBtn.visibility = if (mapAuthError) View.VISIBLE else View.GONE
        clearBtn.visibility = if (dest != null && !navActive) View.VISIBLE else View.GONE
        externalMapsBtn.visibility = if (dest != null && !hudCollapsed) View.VISIBLE else View.GONE
        collapseCardBtn.visibility = if (isNav) View.VISIBLE else View.GONE
        collapseCardBtn.text = if (hudCollapsed) "▴" else "▾"
        riderHeaderRow.visibility = if (isNav && hudCollapsed) View.GONE else View.VISIBLE
        metaText.visibility = if (isNav && hudCollapsed && !mapAuthError) View.GONE else View.VISIBLE
        musicStrip.view.visibility = if (prefs.showMusicBar && !(isNav && hudCollapsed)) View.VISIBLE else View.GONE

        if (isNav) {
            searchBar.visibility = View.GONE
            pinBanner.visibility = View.GONE
            suggestionsCard.visibility = View.GONE
            navBannerCard.visibility = View.VISIBLE
            if (navActive) {
                val g = lastGuidance
                if (g != null) {
                    navTurnRing.set(TurnArt.of(g.icon), g.metersToTurn)
                    navDistText.text = formatDist(g.metersToTurn)
                    navInstrText.text = g.instruction
                    if (g.offRoute) {
                        navStatusBadge.text = "REROUTING · 2-WHEELER"
                        navStatusBadge.setTextColor(0xFFFFE08A.toInt())
                    } else {
                        navStatusBadge.text = if (DashService.liveBike != null) "NAVIGATING · DASH LIVE" else "NAVIGATING · 2-WHEELER"
                        navStatusBadge.setTextColor(0xFFB8F5DB.toInt())
                    }
                    if (!g.nextInstruction.isNullOrBlank()) {
                        navThenText.text = "Then: ${g.nextInstruction}"
                        navThenText.visibility = View.VISIBLE
                    } else {
                        navThenText.visibility = View.GONE
                    }
                }
            } else if (ext != null) {
                navTurnRing.set(TurnArt.of(ext.icon), ext.metersToTurn)
                navDistText.text = ext.metersToTurn?.let { formatDist(it) } ?: "--"
                navInstrText.text = ext.instruction?.takeIf { it.isNotBlank() }
                    ?: ext.icon?.label
                    ?: "Follow Google Maps route"
                val rerouting = ext.status == SuzukiFrames.NavStatus.REROUTING
                navStatusBadge.text = if (rerouting) "REROUTING · GOOGLE MAPS" else "SYNCED · GOOGLE MAPS"
                navStatusBadge.setTextColor(if (rerouting) 0xFFFFE08A.toInt() else 0xFFB8F5DB.toInt())
                navThenText.visibility = View.GONE
            }
        } else {
            navBannerCard.visibility = View.GONE
            searchBar.visibility = View.VISIBLE
        }

        val used = prefs.mapsApiUsedToday()
        val limit = prefs.mapsDailyLimit
        if (ext != null && dest == null) {
            badgeText.text = "GMAPS SYNC"
            val remStr = ext.remainingMeters?.let { formatDist(it) } ?: "--"
            val is24 = DateFormat.is24HourFormat(host)
            val etaClock = ext.eta?.format(DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a", Locale.US)) ?: "--"
            etaTitle.text = "$remStr · ETA $etaClock"
            metaText.text = "Synced live with Google Maps navigation"
            dashNavBtn.text = "📍 Open in Maps"
            dashNavBtn.background = ui.accentPressable(12)
            dashNavBtn.setTextColor(Palette.ON_ACCENT)
            return
        }
        if (dest == null) {
            badgeText.text = if (DashService.liveBike != null) "CONNECTED · 3D ($used/$limit)" else "3D RIDER ($used/$limit)"
            etaTitle.text = if (mapAuthError) "Maps API Key Error" else (note ?: Parking.get(host)?.place?.let { "Near $it" } ?: "Ready to ride")
            metaText.text = if (mapAuthError) {
                note ?: "Google Maps rejected this key — tap Edit Key or Minimal"
            } else {
                currentPos?.let {
                    "GPS ${String.format(Locale.US, "%.4f, %.4f", it.latitude, it.longitude)} · Search or tap 📍 Pin"
                } ?: "Waiting for GPS fix · Search or tap 📍 Pin"
            }
            dashNavBtn.text = "📍 Open in Maps"
            dashNavBtn.background = ui.accentPressable(12)
            dashNavBtn.setTextColor(Palette.ON_ACCENT)
            return
        }
        badgeText.text = when {
            navActive && lastGuidance?.offRoute == true -> "REROUTING · 2W"
            navActive -> "LIVE NAV · 2-WHEELER"
            ext != null -> "SYNCED · GMAPS"
            note == null -> "2-WHEELER ($used/$limit)"
            else -> "ROUTE ($used/$limit)"
        }
        val secs = routeDurationSec
        val dist = routeDistanceM
        if (ext != null && ext.remainingMeters != null) {
            val remStr = formatDist(ext.remainingMeters)
            val is24 = DateFormat.is24HourFormat(host)
            val etaClock = ext.eta?.format(DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a", Locale.US)) ?: "--"
            etaTitle.text = "$remStr · ETA $etaClock"
            metaText.text = listOfNotNull(destLabel, "Synced live with Google Maps").joinToString(" · ")
        } else if (note != null && secs == null) {
            etaTitle.text = destLabel ?: "Routing…"
            metaText.text = note
        } else if (secs != null && dist != null) {
            val durStr = RouteNavigator.formatDuration(secs)
            val etaClock = LocalTime.now().plusSeconds(secs.toLong())
                .format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))
            val distStr = if (dist < 1000) "$dist m" else String.format(Locale.US, "%.1f km", dist / 1000.0)
            etaTitle.text = "$durStr · $distStr · ETA $etaClock"
            metaText.text = listOfNotNull(destLabel, note).joinToString(" · ")
        } else {
            etaTitle.text = destLabel ?: "Destination"
            metaText.text = "Tap Start Nav for turn-by-turn inside app & on dash"
        }
        if (navActive) {
            dashNavBtn.text = "End Nav"
            dashNavBtn.background = ui.pressable(Palette.DANGER_BG, 12, Palette.DANGER)
            dashNavBtn.setTextColor(Palette.DANGER)
        } else {
            dashNavBtn.text = "Start Nav"
            dashNavBtn.background = ui.accentPressable(12)
            dashNavBtn.setTextColor(Palette.ON_ACCENT)
        }
    }

    private fun openExternalTurnByTurn() {
        val dest = destPos
        val uri = if (dest != null) {
            Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${dest.latitude},${dest.longitude}&travelmode=two-wheeler&dir_action=navigate")
        } else {
            Uri.parse("https://www.google.com/maps/dir/?api=1&travelmode=two-wheeler")
        }
        host.launchExternalGoogleMaps(uri)
    }

    private data class ComputedRoute(
        val distanceMeters: Int,
        val durationSeconds: Int,
        val points: List<GeoPoint>,
        val steps: List<RouteNavigator.RouteStep>,
    )

    private fun fetchRoutesApi(origin: GeoPoint, dest: GeoPoint): ComputedRoute? {
        return fetchRoutesWithMode(origin, dest, "TWO_WHEELER")
            ?: fetchRoutesWithMode(origin, dest, "DRIVE")
    }

    private fun fetchRoutesWithMode(origin: GeoPoint, dest: GeoPoint, mode: String): ComputedRoute? {
        val k = apiKey
        if (k.isEmpty()) return null
        return try {
            val body = JSONObject().apply {
                put("origin", latLngJson(origin))
                put("destination", latLngJson(dest))
                put("travelMode", mode)
                if (mode == "DRIVE") put("routingPreference", "TRAFFIC_AWARE")
                put("computeAlternativeRoutes", false)
                put("languageCode", "en")
                put("units", "METRIC")
            }
            val url = URL("https://routes.googleapis.com/directions/v2:computeRoutes")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 8_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("X-Goog-Api-Key", k)
                setRequestProperty(
                    "X-Goog-FieldMask",
                    "routes.duration,routes.distanceMeters,routes.polyline.encodedPolyline," +
                        "routes.legs.steps.distanceMeters,routes.legs.steps.staticDuration," +
                        "routes.legs.steps.navigationInstruction,routes.legs.steps.startLocation," +
                        "routes.legs.steps.endLocation,routes.legs.steps.polyline.encodedPolyline",
                )
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val routes: JSONArray = JSONObject(text).optJSONArray("routes") ?: return null
            if (routes.length() == 0) return null
            val r = routes.getJSONObject(0)
            val dist = r.optInt("distanceMeters", -1).takeIf { it >= 0 } ?: return null
            val durStr = r.optString("duration", "")
            val durSec = durStr.trimEnd('s').toDoubleOrNull()?.toInt() ?: return null
            val enc = r.optJSONObject("polyline")?.optString("encodedPolyline").orEmpty()
            val pts = decodePolyline(enc)
            if (pts.size < 2) return null

            val parsedSteps = ArrayList<RouteNavigator.RouteStep>()
            val legs = r.optJSONArray("legs")
            val stepsJson = legs?.optJSONObject(0)?.optJSONArray("steps")
            if (stepsJson != null) {
                for (i in 0 until stepsJson.length()) {
                    val s = stepsJson.optJSONObject(i) ?: continue
                    val navInst = s.optJSONObject("navigationInstruction")
                    val maneuver = navInst?.optString("maneuver").orEmpty()
                    val instr = navInst?.optString("instructions").orEmpty().replace(Regex("""\s+"""), " ").trim()
                    val sDist = s.optInt("distanceMeters", 0)
                    val sDur = s.optString("staticDuration", "").trimEnd('s').toDoubleOrNull()?.toInt() ?: 0
                    val sLoc = s.optJSONObject("startLocation")?.optJSONObject("latLng")
                    val eLoc = s.optJSONObject("endLocation")?.optJSONObject("latLng")
                    val stepPts = decodePolyline(s.optJSONObject("polyline")?.optString("encodedPolyline").orEmpty())
                        .map { it.toNav() }
                    val startPt = if (sLoc != null) {
                        RouteNavigator.LatLngPoint(sLoc.optDouble("latitude"), sLoc.optDouble("longitude"))
                    } else stepPts.firstOrNull() ?: pts.first().toNav()
                    val endPt = if (eLoc != null) {
                        RouteNavigator.LatLngPoint(eLoc.optDouble("latitude"), eLoc.optDouble("longitude"))
                    } else stepPts.lastOrNull() ?: pts.last().toNav()
                    parsedSteps += RouteNavigator.RouteStep(
                        maneuver = maneuver,
                        instruction = instr,
                        distanceMeters = sDist,
                        durationSeconds = sDur,
                        start = startPt,
                        end = endPt,
                        points = stepPts,
                    )
                }
            }
            ComputedRoute(dist, durSec, pts, parsedSteps)
        } catch (_: Exception) {
            null
        }
    }

    private fun latLngJson(ll: GeoPoint): JSONObject = JSONObject().put(
        "location",
        JSONObject().put(
            "latLng",
            JSONObject().put("latitude", ll.latitude).put("longitude", ll.longitude),
        ),
    )

    private fun hideKeyboard() {
        val imm = host.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha shl 24)

    private fun parseGoogleMapsConsoleError(text: String): String {
        val code = Regex("""([A-Za-z]+MapError)""").find(text)?.groupValues?.getOrNull(1)
        return when (code) {
            "BillingNotEnabledMapError" ->
                "BillingNotEnabledMapError: Google Cloud key needs billing enabled (or get a free Maps Demo Key)."
            "RefererNotAllowedMapError" ->
                "RefererNotAllowedMapError: Key blocked https://localhost/ (remove website/Android app restrictions on this key)."
            "InvalidKeyMapError", "MissingKeyMapError" ->
                "$code: Key invalid or mistyped — tap Edit Key to paste carefully."
            "ExpiredKeyMapError" ->
                "ExpiredKeyMapError: Key expired/revoked — tap Edit Key with a fresh key."
            "ApiNotActivatedMapError" ->
                "ApiNotActivatedMapError: Enable Maps JavaScript API in Google Cloud Console."
            "ApiTargetBlockedMapError", "ApiProjectMapError" ->
                "$code: Maps JS API blocked on this key — don't restrict to Android SDK; use Unrestricted or Maps Demo Key."
            "OverQuotaMapError" ->
                "OverQuotaMapError: Daily Maps quota reached — switch to Minimal HUD (0 API uses)."
            null -> text.take(120)
            else -> "$code: Tap Edit Key or switch to Minimal HUD."
        }
    }

    private fun buildVectorMapHtml(apiKey: String, lat: Double, lng: Double, scheme: String): String {
        val safeKey = JSONObject.quote(apiKey).trim('"')
        return """
            <!doctype html>
            <html>
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
              <style>
                html, body, #map { margin:0; padding:0; width:100%; height:100%; background:#121622; overflow:hidden; }
              </style>
            </head>
            <body>
              <div id="map"></div>
              <script>
                let map, scooterMarker, destMarker, outerLine, innerLine, trafficLayer;
                let pressTimer = null;

                window.gm_authFailure = function() {
                  AccessBridge.onMapError('Google Maps API key rejected or daily limit reached.');
                };

                function scooterSvg(deg) {
                  return 'data:image/svg+xml;charset=UTF-8,' + encodeURIComponent(
                    '<svg xmlns="http://www.w3.org/2000/svg" width="56" height="56" viewBox="0 0 56 56">' +
                    '<circle cx="28" cy="28" r="24" fill="#4f7cff" fill-opacity="0.22"/>' +
                    '<circle cx="28" cy="28" r="16" fill="#4f7cff" stroke="#ffffff" stroke-width="2.5"/>' +
                    '<g transform="rotate(' + deg + ' 28 28)">' +
                    '<polygon points="28,4 22,15 34,15" fill="#93c5fd" fill-opacity="0.85"/>' +
                    '<rect x="19" y="19" width="18" height="3.2" rx="1.6" fill="#ffffff"/>' +
                    '<circle cx="18.5" cy="20.6" r="1.8" fill="#dbeafe"/>' +
                    '<circle cx="37.5" cy="20.6" r="1.8" fill="#dbeafe"/>' +
                    '<rect x="24.5" y="16.5" width="7" height="19" rx="3.5" fill="#ffffff"/>' +
                    '<circle cx="28" cy="24" r="3.4" fill="#1e3a8a"/>' +
                    '</g></svg>'
                  );
                }

                async function initMap() {
                  try {
                    const { Map, RenderingType } = await google.maps.importLibrary('maps');
                    const { ColorScheme } = await google.maps.importLibrary('core');
                    map = new Map(document.getElementById('map'), {
                      center: { lat: $lat, lng: $lng },
                      zoom: 17.2,
                      tilt: 48,
                      heading: 0,
                      mapId: 'DEMO_MAP_ID',
                      renderingType: RenderingType.VECTOR,
                      colorScheme: ColorScheme['$scheme'] || ColorScheme.DARK,
                      disableDefaultUI: true,
                      tiltInteractionEnabled: true,
                      headingInteractionEnabled: true,
                      gestureHandling: 'greedy'
                    });

                    trafficLayer = new google.maps.TrafficLayer();
                    scooterMarker = new google.maps.Marker({
                      position: { lat: $lat, lng: $lng },
                      map: map,
                      title: 'Access 125 ABS',
                      icon: {
                        url: scooterSvg(0),
                        scaledSize: new google.maps.Size(48, 48),
                        anchor: new google.maps.Point(24, 24)
                      },
                      zIndex: 999
                    });

                    let pinModeActive = false;

                    map.addListener('dragstart', () => AccessBridge.onUserPan());
                    map.addListener('contextmenu', (e) => {
                      if (e && e.latLng) AccessBridge.onLongPress(e.latLng.lat(), e.latLng.lng());
                    });
                    map.addListener('click', (e) => {
                      if (pinModeActive && e && e.latLng) {
                        pinModeActive = false;
                        AccessBridge.onLongPress(e.latLng.lat(), e.latLng.lng());
                      }
                    });

                    const mapDiv = document.getElementById('map');
                    let lastLatLng = null;
                    let downX = 0, downY = 0;
                    mapDiv.addEventListener('touchstart', (te) => {
                      if (te.touches && te.touches[0]) {
                        downX = te.touches[0].clientX;
                        downY = te.touches[0].clientY;
                      }
                    }, { passive: true });
                    map.addListener('mousedown', (e) => {
                      lastLatLng = e.latLng;
                      clearTimeout(pressTimer);
                      pressTimer = setTimeout(() => {
                        if (lastLatLng) AccessBridge.onLongPress(lastLatLng.lat(), lastLatLng.lng());
                      }, 550);
                    });
                    mapDiv.addEventListener('touchmove', (te) => {
                      if (te.touches && te.touches[0]) {
                        const dx = te.touches[0].clientX - downX;
                        const dy = te.touches[0].clientY - downY;
                        if (dx * dx + dy * dy > 225) clearTimeout(pressTimer);
                      }
                    }, { passive: true });
                    mapDiv.addEventListener('touchend', () => clearTimeout(pressTimer), { passive: true });
                    mapDiv.addEventListener('touchcancel', () => clearTimeout(pressTimer), { passive: true });

                    window.setPinMode = function(on) {
                      pinModeActive = !!on;
                    };
                    window.confirmCenterPin = function() {
                      if (!map) return;
                      const c = map.getCenter();
                      if (c) AccessBridge.onLongPress(c.lat(), c.lng());
                    };

                    AccessBridge.onMapReady();
                  } catch (e) {
                    AccessBridge.onMapError('3D Map load failed: ' + (e && e.message ? e.message : e));
                  }
                }

                window.setNavCameraMode = function(on) {
                  if (!map) return;
                  map.setOptions({
                    padding: on ? { top: 200, bottom: 190, left: 0, right: 0 } : { top: 70, bottom: 150, left: 0, right: 0 }
                  });
                };

                window.updateScooter = function(lat, lng, heading, recenter, tiltDeg, navMode) {
                  if (!map || !scooterMarker) return;
                  const pos = { lat: lat, lng: lng };
                  scooterMarker.setPosition(pos);
                  const targetHeading = (recenter && (navMode || outerLine)) ? (heading || 0) : (map.getHeading() || 0);
                  const relDeg = ((heading || 0) - targetHeading + 360) % 360;
                  scooterMarker.setIcon({
                    url: scooterSvg(relDeg),
                    scaledSize: new google.maps.Size(48, 48),
                    anchor: new google.maps.Point(24, 24)
                  });
                  if (recenter) {
                    const cam = {
                      center: pos,
                      tilt: tiltDeg,
                      heading: targetHeading
                    };
                    if (navMode) cam.zoom = 18.2;
                    map.moveCamera(cam);
                  }
                };

                window.setTilt = function(deg) {
                  if (map) map.setTilt(deg);
                };

                window.setTraffic = function(on) {
                  if (map && trafficLayer) trafficLayer.setMap(on ? map : null);
                };

                window.setDestOnly = function(lat, lng, label) {
                  if (!map) return;
                  clearRoute();
                  const dest = { lat: lat, lng: lng };
                  destMarker = new google.maps.Marker({ position: dest, map: map, title: label });
                  map.panTo(dest);
                };

                window.setRoute = function(points, dLat, dLng, label, fitCamera) {
                  if (!map) return;
                  clearRoute();
                  const dest = { lat: dLat, lng: dLng };
                  destMarker = new google.maps.Marker({ position: dest, map: map, title: label });
                  outerLine = new google.maps.Polyline({
                    path: points, geodesic: true, strokeColor: '#0D1B3E', strokeOpacity: 0.85, strokeWeight: 10, map: map, zIndex: 10
                  });
                  innerLine = new google.maps.Polyline({
                    path: points, geodesic: true, strokeColor: '#4F7CFF', strokeOpacity: 1.0, strokeWeight: 6, map: map, zIndex: 11
                  });
                  if (fitCamera !== false) {
                    const bounds = new google.maps.LatLngBounds();
                    points.forEach(p => bounds.extend(p));
                    bounds.extend(dest);
                    map.fitBounds(bounds, { top: 90, bottom: 170, left: 40, right: 60 });
                  }
                };

                window.clearRoute = function() {
                  if (destMarker) { destMarker.setMap(null); destMarker = null; }
                  if (outerLine) { outerLine.setMap(null); outerLine = null; }
                  if (innerLine) { innerLine.setMap(null); innerLine = null; }
                };
              </script>
              <script async src="https://maps.googleapis.com/maps/api/js?key=$safeKey&v=weekly&loading=async&language=en&region=IN&libraries=maps,core&callback=initMap"></script>
            </body>
            </html>
        """.trimIndent()
    }

    companion object {
        /** Decodes Google Encoded Polyline Algorithm format into [GeoPoint]s. */
        fun decodePolyline(encoded: String): List<GeoPoint> {
            val poly = ArrayList<GeoPoint>()
            var index = 0
            val len = encoded.length
            var lat = 0
            var lng = 0
            while (index < len) {
                var b: Int
                var shift = 0
                var result = 0
                do {
                    b = encoded[index++].code - 63
                    result = result or ((b and 0x1f) shl shift)
                    shift += 5
                } while (b >= 0x20 && index < len)
                lat += if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
                shift = 0
                result = 0
                while (index < len) {
                    b = encoded[index++].code - 63
                    result = result or ((b and 0x1f) shl shift)
                    shift += 5
                    if (b < 0x20) break
                }
                lng += if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
                poly.add(GeoPoint(lat / 1e5, lng / 1e5))
            }
            return poly
        }

        private fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
            val out = FloatArray(1)
            Location.distanceBetween(a.latitude, a.longitude, b.latitude, b.longitude, out)
            return out[0].toDouble()
        }
    }
}
