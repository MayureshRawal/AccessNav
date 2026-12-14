package com.mayureshraval.accessnav.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.MapsInitializer
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.Polyline
import com.google.android.gms.maps.model.PolylineOptions
import com.mayureshraval.accessnav.BuildConfig
import com.mayureshraval.accessnav.nav.NavRepository
import com.mayureshraval.accessnav.nav.NavSnapshot
import com.mayureshraval.accessnav.protocol.SuzukiFrames
import com.mayureshraval.accessnav.service.DashService
import com.mayureshraval.accessnav.trips.Parking
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import android.text.format.DateFormat
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * In-app Maps tab inside [MainActivity] with an API-quota guard:
 *
 * 1. Prompts before initializing the Google Maps SDK / Routes API so the rider
 *    can choose whether to spend daily quota for the full 3D raised-buildings
 *    rider view, OR stay in **Minimal HUD** (0 API quota, mirrors live turn
 *    icons, distance, instruction, and ETA directly from Google Maps
 *    notifications).
 * 2. When 3D API mode is chosen, lazily boots Google Maps SDK (`MapView`) with
 *    raised 3D buildings, tilted camera, live scooter puck, destination search
 *    / long-press routing (`TWO_WHEELER`), and Swiggy/Zomato-style ETA card.
 */
class MapsScreen(host: MainActivity) : Screen(host) {

    enum class Mode { MINIMAL, API_3D }

    private val hasApiKey = BuildConfig.MAPS_API_KEY.isNotBlank()
    private var mode = Mode.MINIMAL
    private var promptedThisSession = false
    private var quotaDialog: AlertDialog? = null

    // Lazy 3D MapView (never created unless user picks API_3D, so minimal mode uses 0 map loads!)
    private var mapView: MapView? = null
    private var mapStarted = false
    private var googleMap: GoogleMap? = null

    private var scooterMarker: Marker? = null
    private var destMarker: Marker? = null
    private var routeOuterLine: Polyline? = null
    private var routeInnerLine: Polyline? = null

    private var currentPos: LatLng? = null
    private var currentBearing = 0f
    private var currentSpeedKmh = 0
    private var destPos: LatLng? = null
    private var destLabel: String? = null
    private var routeDistanceM: Int? = null
    private var routeDurationSec: Int? = null
    private var routeStatusNote: String? = null

    private var followScooter = true
    private var is3dTilt = true
    private var trafficOn = false
    private var listening = false
    private var searchGen = 0

    private val locationListener = LocationListener { loc -> onGpsLocation(loc) }
    private val navListener: (NavSnapshot?) -> Unit = { refreshMinimal() }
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
    private val searchInput: EditText
    private val goBtn: TextView
    private val permissionBanner: LinearLayout
    private val minimalToggleBtn: TextView
    private val tiltBtn: TextView
    private val trafficBtn: TextView
    private val followBtn: TextView

    private val badgeText: TextView
    private val etaTitle: TextView
    private val metaText: TextView
    private val speedChip: TextView
    private val clearBtn: TextView
    private val dashNavBtn: TextView

    override val view: View

    init {
        // ---- Build Minimal HUD page (0 API calls) ----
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
            ui.text("Daily API Protection", 14f, Palette.TEXT, Ui.Weight.BOLD),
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

        // ---- Prepare 3D API Map HUD widgets (MapView instantiated lazily!) ----
        searchInput = EditText(ui.ctx).apply {
            hint = "Search destination or long-press map"
            setHintTextColor(Palette.MUTED)
            setTextColor(Palette.TEXT)
            textSize = 14f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null
            setPadding(ui.dp(12), ui.dp(8), ui.dp(6), ui.dp(8))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO) {
                    triggerSearch()
                    true
                } else {
                    false
                }
            }
        }
        goBtn = ui.text("Go", 12f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8))
            background = ui.accentPressable(12)
            isClickable = true
            isFocusable = true
            setOnClickListener { triggerSearch() }
        }
        val searchBar = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(withAlpha(Palette.SURFACE, 0xEC), 18, Palette.BORDER)
            elevation = ui.dp(4).toFloat()
            setPadding(ui.dp(4), ui.dp(4), ui.dp(6), ui.dp(4))
            addView(searchInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(goBtn)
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
            background = ui.rounded(withAlpha(Palette.WARN_BG, 0xF2), 14, Palette.WARN)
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
            background = ui.rounded(withAlpha(Palette.SURFACE, 0xEA), 16, Palette.BORDER)
            elevation = ui.dp(3).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        minimalToggleBtn = pill("Minimal") { switchToMinimal() }
        tiltBtn = pill("3D") { toggle3d() }
        trafficBtn = pill("Traffic") { toggleTraffic() }
        followBtn = pill("Follow") { centerOnScooter() }

        val controlsCol = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(minimalToggleBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
            addView(tiltBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
            addView(trafficBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
            addView(followBtn)
        }

        badgeText = ui.text("LIVE 3D RIDER MAP", 10f, Palette.ACCENT_SOFT, Ui.Weight.BOLD).apply {
            background = ui.rounded(Palette.ACCENT_BG, 8)
            setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3))
        }
        speedChip = ui.text("-- km/h", 12f, Palette.TEXT, Ui.Weight.BOLD).apply {
            background = ui.rounded(Palette.INSET, 10, Palette.BORDER)
            setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
        }
        etaTitle = ui.text("Ready on Access 125", 17f, Palette.TEXT, Ui.Weight.BOLD).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        metaText = ui.text("Search a destination or long-press anywhere on the 3D map", 12f, Palette.MUTED).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        clearBtn = ui.text("Clear", 12f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
            setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9))
            background = ui.pressable(Palette.INSET, 12, Palette.BORDER)
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { clearRoute() }
        }
        dashNavBtn = ui.text("Dash Nav", 12f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(14), ui.dp(9), ui.dp(14), ui.dp(9))
            background = ui.accentPressable(12)
            isClickable = true
            isFocusable = true
            setOnClickListener { openExternalTurnByTurn() }
        }

        val riderCard = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.rounded(withAlpha(Palette.SURFACE, 0xF4), 20, Palette.BORDER)
            elevation = ui.dp(6).toFloat()
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            addView(LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(badgeText)
                addView(View(ui.ctx), LinearLayout.LayoutParams(0, 1, 1f))
                addView(speedChip)
            })
            addView(etaTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(6)
            })
            addView(metaText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(2)
            })
            addView(LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                addView(clearBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = ui.dp(8)
                })
                addView(dashNavBtn)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(10)
            })
        }

        val topStack = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(12), ui.dp(12), ui.dp(12), 0)
            addView(searchBar)
            addView(permissionBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(8)
            })
        }
        api3dContainer.addView(topStack, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        api3dContainer.addView(controlsCol, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = ui.dp(12)
        })
        api3dContainer.addView(riderCard, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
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
        quotaDialog?.dismiss()
        quotaDialog = null
        pause3dMap()
    }

    fun onDestroyMap() {
        stopLocationUpdates()
        quotaDialog?.dismiss()
        mapView?.onDestroy()
        mapView = null
        mapStarted = false
        googleMap = null
    }

    fun clearRouteIfOpen(): Boolean {
        if (mode == Mode.API_3D && destPos != null) {
            clearRoute()
            return true
        }
        return false
    }

    // ---- Mode switching & daily API limit guard ---------------------------

    private fun askQuotaDialog() {
        val used = prefs.mapsApiUsedToday()
        val limit = prefs.mapsDailyLimit
        val over = used >= limit
        val keyHint = if (!hasApiKey) "\n\n(Note: MAPS_API_KEY secret is not configured in this build yet.)" else ""
        val msg = buildString {
            append("Loading the Full 3D Rider Map uses your daily Google Maps API limit.\n\n")
            append("Today's count: $used / $limit API uses\n")
            append("• Minimal HUD: 0 API uses (live turn-by-turn icons, instruction & ETA from Maps notification)\n")
            append("• Full 3D API Map: 1 use per load + 1 per route search")
            if (over) append("\n\nDaily limit reached ($used/$limit). Minimal HUD keeps your free tier safe.")
            append(keyHint)
        }
        val b = AlertDialog.Builder(host, host.dialogTheme)
            .setTitle(if (over) "Daily API Limit Reached ($used/$limit)" else "Maps View · Quota Guard")
            .setMessage(msg)
            .setPositiveButton("Minimal HUD (0 API)") { _, _ -> switchToMinimal() }
            .setNeutralButton("Set Limit") { _, _ -> askDailyLimitDialog() }
        if (hasApiKey) {
            b.setNegativeButton(if (over) "Use 3D Anyway" else "Use 3D API Map") { _, _ -> enter3dMode() }
        }
        quotaDialog = b.show()
    }

    private fun confirmAndEnter3dMode() {
        if (!hasApiKey) {
            AlertDialog.Builder(host, host.dialogTheme)
                .setTitle("Google Maps 3D Setup Required")
                .setMessage(
                    "This APK was built without a MAPS_API_KEY secret.\n\n" +
                        "Add your Google Cloud Maps API key (Maps SDK for Android + Routes API) as the MAPS_API_KEY secret in GitHub Settings → Secrets → Actions, then rebuild.",
                )
                .setPositiveButton("Stay in Minimal HUD", null)
                .setNegativeButton("Open Native Google Maps") { _, _ -> host.launchExternalGoogleMaps() }
                .show()
            return
        }
        askQuotaDialog()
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
            .setMessage("Soft daily limit for 3D Map loads + Route searches (today: ${prefs.mapsApiUsedToday()} used).")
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
        ensureMapViewCreated()
        resume3dMap()
        refresh3dHud()
        host.toast("3D API Map · Today $newUsed/${prefs.mapsDailyLimit} uses")
    }

    private fun ensureMapViewCreated() {
        if (mapView != null) return
        try {
            MapsInitializer.initialize(host.applicationContext)
            val mv = MapView(host).apply {
                onCreate(null)
                mapStarted = true
            }
            mapView = mv
            api3dContainer.addView(mv, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            mv.getMapAsync { map -> setupMap(map) }
        } catch (e: Exception) {
            host.toast("Couldn't start 3D Google Map: ${e.message ?: "check API key"}")
            switchToMinimal()
        }
    }

    private fun resume3dMap() {
        val mv = mapView ?: return
        if (mapStarted) {
            mv.onStart()
            mv.onResume()
        }
        val hasLoc = hasLocationPermission()
        permissionBanner.visibility = if (hasLoc) View.GONE else View.VISIBLE
        if (hasLoc) {
            startLocationUpdates()
            seedInitialLocation()
            updateScooterMarker(animate = true)
        } else if (currentPos == null) {
            Parking.get(host)?.let { p ->
                currentPos = LatLng(p.lat, p.lng)
                updateScooterMarker(animate = true)
            }
        }
        refresh3dHud()
    }

    private fun pause3dMap() {
        stopLocationUpdates()
        val mv = mapView ?: return
        if (mapStarted) {
            mv.onPause()
            mv.onStop()
        }
    }

    // ---- Minimal HUD rendering (0 API quota) ------------------------------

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
            "Today's 3D API usage: $used / $limit uses · Switch anytime to see 3D buildings & in-app route map."
        } else {
            "Minimal HUD needs 0 API keys. Add MAPS_API_KEY in GitHub Secrets to unlock Full 3D API Map."
        }
        minSwitch3dBtn.text = if (hasApiKey) "3D API Map ($used/$limit)" else "3D Map Setup"
    }

    private fun formatDist(m: Double): String =
        if (m < 1000) "${(m / 10).toInt() * 10} m" else String.format(Locale.US, "%.1f km", m / 1000.0)

    // ---- Full 3D Google Maps SDK implementation ---------------------------

    private fun setupMap(map: GoogleMap) {
        googleMap = map
        map.isBuildingsEnabled = true
        map.isTrafficEnabled = trafficOn
        map.uiSettings.apply {
            isCompassEnabled = true
            isMapToolbarEnabled = false
            isMyLocationButtonEnabled = false
            isRotateGesturesEnabled = true
            isTiltGesturesEnabled = true
            isZoomControlsEnabled = false
        }
        if (!Palette.isLight) {
            runCatching { map.setMapStyle(MapStyleOptions(DARK_MAP_STYLE)) }
        }
        map.setOnCameraMoveStartedListener { reason ->
            if (reason == GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE) {
                followScooter = false
                updateControlPills()
            }
        }
        map.setOnMapLongClickListener { latLng ->
            setDestination(latLng, "Pinned Destination")
        }
        seedInitialLocation()
        updateScooterMarker(animate = true)
        updateControlPills()
    }

    private fun hasLocationPermission(): Boolean =
        host.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            host.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun seedInitialLocation() {
        if (!hasLocationPermission()) {
            if (currentPos == null) {
                Parking.get(host)?.let { currentPos = LatLng(it.lat, it.lng) }
            }
            return
        }
        val lm = host.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val best = lm.getProviders(true)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (best != null) {
            currentPos = LatLng(best.latitude, best.longitude)
            if (best.hasBearing()) currentBearing = best.bearing
        } else if (currentPos == null) {
            Parking.get(host)?.let { currentPos = LatLng(it.lat, it.lng) }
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

    private fun onGpsLocation(loc: Location) {
        currentPos = LatLng(loc.latitude, loc.longitude)
        if (loc.hasBearing() && loc.bearing != 0f) currentBearing = loc.bearing
        currentSpeedKmh = if (loc.hasSpeed()) (loc.speed * 3.6f).toInt() else 0
        if (mode == Mode.API_3D) {
            updateScooterMarker(animate = followScooter)
            refresh3dHud()
        }
    }

    private fun updateScooterMarker(animate: Boolean) {
        val map = googleMap ?: return
        val pos = currentPos ?: return
        if (scooterMarker == null) {
            scooterMarker = map.addMarker(
                MarkerOptions()
                    .position(pos)
                    .anchor(0.5f, 0.5f)
                    .flat(true)
                    .rotation(currentBearing)
                    .icon(scooterDescriptor())
                    .title("Access 125 ABS"),
            )
        } else {
            scooterMarker?.position = pos
            scooterMarker?.rotation = currentBearing
        }
        if (animate) {
            val cam = CameraPosition.Builder()
                .target(pos)
                .zoom(if (destPos != null) 16.5f else 17.2f)
                .tilt(if (is3dTilt) 48f else 0f)
                .bearing(if (followScooter && destPos != null) currentBearing else map.cameraPosition.bearing)
                .build()
            map.animateCamera(CameraUpdateFactory.newCameraPosition(cam), 500, null)
        }
    }

    private fun toggle3d() {
        is3dTilt = !is3dTilt
        val map = googleMap
        val pos = currentPos ?: map?.cameraPosition?.target
        if (map != null && pos != null) {
            val cam = CameraPosition.Builder(map.cameraPosition)
                .tilt(if (is3dTilt) 48f else 0f)
                .build()
            map.animateCamera(CameraUpdateFactory.newCameraPosition(cam), 400, null)
        }
        updateControlPills()
    }

    private fun toggleTraffic() {
        trafficOn = !trafficOn
        googleMap?.isTrafficEnabled = trafficOn
        updateControlPills()
    }

    private fun centerOnScooter() {
        followScooter = true
        if (currentPos == null && !hasLocationPermission()) {
            host.requestMapLocation()
            return
        }
        seedInitialLocation()
        updateScooterMarker(animate = true)
        updateControlPills()
    }

    private fun updateControlPills() {
        fun style(btn: TextView, active: Boolean) {
            btn.background = if (active) {
                ui.rounded(withAlpha(Palette.ACCENT, 0xE6), 16, Palette.ACCENT_MID)
            } else {
                ui.rounded(withAlpha(Palette.SURFACE, 0xEA), 16, Palette.BORDER)
            }
            btn.setTextColor(if (active) Palette.ON_ACCENT else Palette.TEXT)
        }
        tiltBtn.text = if (is3dTilt) "3D" else "2D"
        style(tiltBtn, is3dTilt)
        style(trafficBtn, trafficOn)
        style(followBtn, followScooter)
    }

    private fun triggerSearch() {
        val query = searchInput.text.toString().trim()
        if (query.isEmpty()) {
            host.toast("Enter a destination to route")
            return
        }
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

    private fun geocodeDestination(query: String): Pair<LatLng, String>? {
        return try {
            val g = Geocoder(host, Locale.getDefault())
            val cur = currentPos
            @Suppress("DEPRECATION")
            val list = if (cur != null) {
                g.getFromLocationName(query, 1, cur.latitude - 0.5, cur.longitude - 0.5, cur.latitude + 0.5, cur.longitude + 0.5)
                    ?.takeIf { it.isNotEmpty() }
                    ?: g.getFromLocationName(query, 1)
            } else {
                g.getFromLocationName(query, 1)
            }
            val addr = list?.firstOrNull() ?: return null
            val name = listOfNotNull(addr.featureName, addr.subLocality ?: addr.locality)
                .distinct()
                .joinToString(", ")
                .ifBlank { query }
            LatLng(addr.latitude, addr.longitude) to name
        } catch (_: Exception) {
            null
        }
    }

    private fun setDestination(target: LatLng, label: String) {
        destPos = target
        destLabel = label
        routeDistanceM = null
        routeDurationSec = null
        routeStatusNote = "Calculating 2-wheeler route…"
        destMarker?.remove()
        destMarker = googleMap?.addMarker(
            MarkerOptions()
                .position(target)
                .title(label)
                .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE)),
        )
        clearPolyline()
        val origin = currentPos
        if (origin == null) {
            routeStatusNote = "Waiting for GPS to draw route"
            googleMap?.animateCamera(CameraUpdateFactory.newLatLngZoom(target, 16f))
            refresh3dHud()
            return
        }
        followScooter = false
        updateControlPills()
        refresh3dHud()

        val used = prefs.recordMapsApiUse()
        if (used > prefs.mapsDailyLimit) {
            host.toast("Daily API limit reached ($used/${prefs.mapsDailyLimit}) — showing direct estimate")
            val direct = listOf(origin, target)
            val meters = distanceMeters(origin, target).toInt()
            routeDistanceM = meters
            routeDurationSec = ((meters / 1000.0) / 28.0 * 3600.0).toInt().coerceAtLeast(60)
            routeStatusNote = "Daily limit ($used/${prefs.mapsDailyLimit}) · Direct estimate"
            drawRoute(direct)
            fitRoute(origin, target, direct)
            refresh3dHud()
            return
        }

        val gen = ++searchGen
        Thread {
            val route = fetchRoutesApi(origin, target)
            host.runOnUiThread {
                if (gen != searchGen || destPos != target) return@runOnUiThread
                if (route != null && route.points.size >= 2) {
                    routeDistanceM = route.distanceMeters
                    routeDurationSec = route.durationSeconds
                    routeStatusNote = null
                    drawRoute(route.points)
                    fitRoute(origin, target, route.points)
                } else {
                    val direct = listOf(origin, target)
                    val meters = distanceMeters(origin, target).toInt()
                    routeDistanceM = meters
                    routeDurationSec = ((meters / 1000.0) / 28.0 * 3600.0).toInt().coerceAtLeast(60)
                    routeStatusNote = "Direct estimate (enable Routes API for turn path)"
                    drawRoute(direct)
                    fitRoute(origin, target, direct)
                }
                refresh3dHud()
            }
        }.start()
    }

    private fun clearRoute() {
        searchGen++
        destPos = null
        destLabel = null
        routeDistanceM = null
        routeDurationSec = null
        routeStatusNote = null
        destMarker?.remove()
        destMarker = null
        clearPolyline()
        followScooter = true
        updateScooterMarker(animate = true)
        updateControlPills()
        refresh3dHud()
    }

    private fun clearPolyline() {
        routeOuterLine?.remove()
        routeOuterLine = null
        routeInnerLine?.remove()
        routeInnerLine = null
    }

    private fun drawRoute(points: List<LatLng>) {
        clearPolyline()
        val map = googleMap ?: return
        routeOuterLine = map.addPolyline(
            PolylineOptions()
                .addAll(points)
                .width(ui.dp(10).toFloat())
                .color(0xCC0D1B3E.toInt())
                .geodesic(true)
                .zIndex(1f),
        )
        routeInnerLine = map.addPolyline(
            PolylineOptions()
                .addAll(points)
                .width(ui.dp(6).toFloat())
                .color(Palette.ACCENT)
                .geodesic(true)
                .zIndex(2f),
        )
    }

    private fun fitRoute(origin: LatLng, dest: LatLng, points: List<LatLng>) {
        val map = googleMap ?: return
        val b = LatLngBounds.Builder().include(origin).include(dest)
        points.forEach { b.include(it) }
        runCatching {
            map.animateCamera(CameraUpdateFactory.newLatLngBounds(b.build(), ui.dp(72)), 650, null)
        }
    }

    private fun refresh3dHud() {
        val liveSpeed = DashService.liveBike?.speedKmh ?: currentSpeedKmh
        speedChip.text = "$liveSpeed km/h"
        val dest = destPos
        val note = routeStatusNote
        clearBtn.visibility = if (dest != null) View.VISIBLE else View.GONE
        val used = prefs.mapsApiUsedToday()
        val limit = prefs.mapsDailyLimit
        if (dest == null) {
            badgeText.text = if (DashService.liveBike != null) "CONNECTED · 3D ($used/$limit)" else "3D RIDER ($used/$limit)"
            etaTitle.text = note ?: Parking.get(host)?.place?.let { "Near $it" } ?: "Ready to ride"
            metaText.text = currentPos?.let {
                "GPS ${String.format(Locale.US, "%.4f, %.4f", it.latitude, it.longitude)} · Long-press map or search destination"
            } ?: "Waiting for GPS fix · Long-press map or search destination"
            dashNavBtn.text = "Dash Nav"
            return
        }
        badgeText.text = if (note == null) "2-WHEELER ($used/$limit)" else "ROUTE ($used/$limit)"
        val secs = routeDurationSec
        val dist = routeDistanceM
        if (note != null && secs == null) {
            etaTitle.text = destLabel ?: "Routing…"
            metaText.text = note
        } else if (secs != null && dist != null) {
            val mins = ((secs + 59) / 60).coerceAtLeast(1)
            val etaClock = LocalTime.now().plusSeconds(secs.toLong())
                .format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))
            val distStr = if (dist < 1000) "$dist m" else String.format(Locale.US, "%.1f km", dist / 1000.0)
            etaTitle.text = "$mins min · $distStr · ETA $etaClock"
            metaText.text = listOfNotNull(destLabel, note).joinToString(" · ")
        } else {
            etaTitle.text = destLabel ?: "Destination"
            metaText.text = "Tap Dash Nav to push turn-by-turn arrows to console"
        }
        dashNavBtn.text = "Start Dash Nav"
    }

    private fun openExternalTurnByTurn() {
        val dest = destPos
        val uri = if (dest != null) {
            Uri.parse("google.navigation:q=${dest.latitude},${dest.longitude}&mode=l")
        } else null
        host.launchExternalGoogleMaps(uri)
    }

    private data class ComputedRoute(val distanceMeters: Int, val durationSeconds: Int, val points: List<LatLng>)

    private fun fetchRoutesApi(origin: LatLng, dest: LatLng): ComputedRoute? {
        return fetchRoutesWithMode(origin, dest, "TWO_WHEELER")
            ?: fetchRoutesWithMode(origin, dest, "DRIVE")
    }

    private fun fetchRoutesWithMode(origin: LatLng, dest: LatLng, mode: String): ComputedRoute? {
        return try {
            val body = JSONObject().apply {
                put("origin", latLngJson(origin))
                put("destination", latLngJson(dest))
                put("travelMode", mode)
                if (mode == "DRIVE") put("routingPreference", "TRAFFIC_AWARE")
                put("computeAlternativeRoutes", false)
            }
            val url = URL("https://routes.googleapis.com/directions/v2:computeRoutes")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 8_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("X-Goog-Api-Key", BuildConfig.MAPS_API_KEY)
                setRequestProperty("X-Goog-FieldMask", "routes.duration,routes.distanceMeters,routes.polyline.encodedPolyline")
                setRequestProperty("X-Android-Package", host.packageName)
                signingSha1Hex()?.let { setRequestProperty("X-Android-Cert", it) }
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
            if (pts.size < 2) null else ComputedRoute(dist, durSec, pts)
        } catch (_: Exception) {
            null
        }
    }

    private fun latLngJson(ll: LatLng): JSONObject = JSONObject().put(
        "location",
        JSONObject().put(
            "latLng",
            JSONObject().put("latitude", ll.latitude).put("longitude", ll.longitude),
        ),
    )

    private fun signingSha1Hex(): String? {
        return try {
            val info = if (Build.VERSION.SDK_INT >= 28) {
                host.packageManager.getPackageInfo(host.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners?.firstOrNull()
            } else {
                @Suppress("DEPRECATION")
                host.packageManager.getPackageInfo(host.packageName, PackageManager.GET_SIGNATURES)
                    .signatures?.firstOrNull()
            } ?: return null
            val digest = MessageDigest.getInstance("SHA-1").digest(info.toByteArray())
            digest.joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    /** Creates the custom glowing scooter puck with forward heading cone. */
    private fun scooterDescriptor(): BitmapDescriptor {
        val sz = ui.dp(42)
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = sz / 2f
        val cy = sz / 2f
        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(Palette.ACCENT, 0x44) }
        val puck = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.ACCENT }
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = ui.dp(3).toFloat()
            color = Color.WHITE
        }
        val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        c.drawCircle(cx, cy, sz * 0.45f, halo)
        c.drawCircle(cx, cy, sz * 0.28f, puck)
        c.drawCircle(cx, cy, sz * 0.28f, rim)
        val tip = sz * 0.14f
        val p = Path().apply {
            moveTo(cx, cy - tip * 1.15f)
            lineTo(cx + tip * 0.85f, cy + tip * 0.85f)
            lineTo(cx, cy + tip * 0.40f)
            lineTo(cx - tip * 0.85f, cy + tip * 0.85f)
            close()
        }
        c.drawPath(p, arrow)
        return BitmapDescriptorFactory.fromBitmap(bmp)
    }

    private fun hideKeyboard() {
        val imm = host.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha shl 24)

    companion object {
        /** Decodes Google Encoded Polyline Algorithm format into LatLng points. */
        fun decodePolyline(encoded: String): List<LatLng> {
            val poly = ArrayList<LatLng>()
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
                poly.add(LatLng(lat / 1e5, lng / 1e5))
            }
            return poly
        }

        private fun distanceMeters(a: LatLng, b: LatLng): Double {
            val out = FloatArray(1)
            Location.distanceBetween(a.latitude, a.longitude, b.latitude, b.longitude, out)
            return out[0].toDouble()
        }

        private const val DARK_MAP_STYLE = """
            [
              {"elementType":"geometry","stylers":[{"color":"#121622"}]},
              {"elementType":"labels.text.fill","stylers":[{"color":"#8a94a6"}]},
              {"elementType":"labels.text.stroke","stylers":[{"color":"#121622"}]},
              {"featureType":"administrative","elementType":"geometry","stylers":[{"color":"#2b3245"}]},
              {"featureType":"poi","elementType":"geometry","stylers":[{"color":"#181d2b"}]},
              {"featureType":"poi.park","elementType":"geometry","stylers":[{"color":"#142220"}]},
              {"featureType":"road","elementType":"geometry","stylers":[{"color":"#242c3f"}]},
              {"featureType":"road.arterial","elementType":"geometry","stylers":[{"color":"#2d374e"}]},
              {"featureType":"road.highway","elementType":"geometry","stylers":[{"color":"#394867"}]},
              {"featureType":"water","elementType":"geometry","stylers":[{"color":"#0b111d"}]}
            ]
        """
    }
}
