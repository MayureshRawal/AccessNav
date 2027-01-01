package com.mayureshraval.accessnav.ui

import com.mayureshraval.accessnav.R
import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import com.mayureshraval.accessnav.nav.FlyoverElevation
import com.mayureshraval.accessnav.nav.FlyoverPackStore
import com.mayureshraval.accessnav.nav.RoutePractice
import com.mayureshraval.accessnav.nav.ArrivalCheck
import com.mayureshraval.accessnav.nav.HelpPlace
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.RotateAnimation
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.RenderProcessGoneDetail
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.mayureshraval.accessnav.fuel.E20PriceLookup
import com.mayureshraval.accessnav.fuel.FuelBook
import com.mayureshraval.accessnav.fuel.FuelStationFinder
import com.mayureshraval.accessnav.fuel.FuelStore
import com.mayureshraval.accessnav.fuel.RouteFuelPredictor
import com.mayureshraval.accessnav.media.MusicControl
import com.mayureshraval.accessnav.nav.BikeRestrictions
import com.mayureshraval.accessnav.nav.MapsNavListener
import com.mayureshraval.accessnav.nav.NavRepository
import com.mayureshraval.accessnav.nav.NavSnapshot
import com.mayureshraval.accessnav.nav.ExternalRerouteLogic
import com.mayureshraval.accessnav.nav.NearbySearchLogic
import com.mayureshraval.accessnav.nav.LiveDestinationSearch
import com.mayureshraval.accessnav.nav.OrientationMath
import com.mayureshraval.accessnav.nav.OsrmRouter
import com.mayureshraval.accessnav.nav.RoadLevelOverlay
import com.mayureshraval.accessnav.nav.FlyoverApproach
import com.mayureshraval.accessnav.nav.CachedRouteSnapshot
import com.mayureshraval.accessnav.nav.CachedTurnStep
import com.mayureshraval.accessnav.nav.OfflineImagery
import com.mayureshraval.accessnav.nav.OfflineMapTiles
import com.mayureshraval.accessnav.nav.VectorRegions
import com.mayureshraval.accessnav.nav.MapAvailability
import com.mayureshraval.accessnav.nav.OfflineStreetMaps
import com.mayureshraval.accessnav.util.MapProvider
import com.mayureshraval.accessnav.nav.OfflineNavFallback
import com.mayureshraval.accessnav.nav.OfflineRouteCache
import com.mayureshraval.accessnav.nav.ReliablePosition
import com.mayureshraval.accessnav.nav.RouteNavigator
import com.mayureshraval.accessnav.nav.RouteTrafficLogic
import com.mayureshraval.accessnav.nav.VoiceGuidance
import com.mayureshraval.accessnav.protocol.ClusterIcon
import com.mayureshraval.accessnav.protocol.SuzukiFrames
import com.mayureshraval.accessnav.service.DashService
import com.mayureshraval.accessnav.trips.EntranceType
import com.mayureshraval.accessnav.trips.Parking
import com.mayureshraval.accessnav.trips.ReplayEvent
import com.mayureshraval.accessnav.trips.ReplayEventKind
import com.mayureshraval.accessnav.trips.RideEventLog
import com.mayureshraval.accessnav.trips.RouteRecorder
import com.mayureshraval.accessnav.trips.SavedEntranceStore
import com.mayureshraval.accessnav.trips.SavedEntrances
import com.mayureshraval.accessnav.util.ApiKeyPool
import com.mayureshraval.accessnav.util.AppLog
import com.mayureshraval.accessnav.util.Prefs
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
        val distanceMeters: Int? = null,
        val isYourLocationAction: Boolean = false,
        val photoName: String? = null,
        val photoNames: List<String> = emptyList(),
    )

    private var helpPins: List<SearchSuggestion> = emptyList()
    private var helpPinCategory: HelpPlace? = null
    private var fitHelpPinsWhenReady = false

    private data class InspectedPlace(
        val point: GeoPoint,
        val name: String,
        val info: String,
        val placeId: String? = null,
        val loading: Boolean = false,
    )

    private val apiKey: String get() = prefs.mapsApiKey.trim()
    private val hasApiKey: Boolean get() = apiKey.isNotEmpty()
    private var loadedWithKey: String = ""
    private var mode = Mode.MINIMAL
    private var promptedThisSession = false
    private var quotaDialog: AlertDialog? = null

    private var webView: WebView? = null
    private var mapReady = false
    private var roadLevelGen = 0
    private var roadLevelRoute: List<GeoPoint> = emptyList()
    private var roadLevelPoints: List<RoadLevelOverlay.Point> = emptyList()
    private var roadLevelDistances = DoubleArray(0)
    private var roadLevelSpans: List<RoadLevelOverlay.Span> = emptyList()
    private var warningRoute: List<GeoPoint> = emptyList()
    private val flyoverElevation = FlyoverElevation()
    private var flyoverHeightChange: FlyoverElevation.Change? = null
    private var lastPressure: Pair<Long, Double>? = null
    private val pressureListener = object : SensorEventListener {
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        override fun onSensorChanged(event: SensorEvent) {
            val pressure = event.values.firstOrNull() ?: return
            if (pressure in 250f..1100f) lastPressure = SystemClock.elapsedRealtime() to
                SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, pressure).toDouble()
        }
    }
    private var flyoverAhead: FlyoverApproach.Hit? = null
    private val flyoverNotices = FlyoverApproach.Notices()
    private class PracticeRide(val route: RoutePractice, val voice: VoiceGuidance) {
        var position = route.at(0.0)
        var guidance: RouteNavigator.GuidanceState? = null
        var flyover: FlyoverApproach.Hit? = null
        val notices = FlyoverApproach.Notices()
        var clock = System.currentTimeMillis()
    }
    private var practiceRide: PracticeRide? = null
    private var timelinePlaying = false
    private var timelineSpeedFactor = 2.0
    private var timelineClock: com.mayureshraval.accessnav.trips.ReplayClock? = null
    private var timelineElapsedMs = 0.0
    private var timelineHeader: com.mayureshraval.accessnav.trips.ReplayHeader? = null
    private var timelineConfidence: com.mayureshraval.accessnav.trips.ReplayConfidence? = null
    private var timelineGaps: List<com.mayureshraval.accessnav.trips.ReplayGap> = emptyList()
    private var timelineGapSegments = JSONArray()
    private var timelineSummaryText: TextView? = null
    private var timelinePrepGeneration = 0
    private var timelinePreparing = false
    private var timelinePrepThread: Thread? = null
    private var livePosBeforeReplay: GeoPoint? = null
    private var liveNorthBeforeReplay = false
    private data class ReplayRequest(
        val label: String,
        val points: List<com.mayureshraval.accessnav.trips.RoutePoint>,
        val events: List<ReplayEvent>,
        val jerks: List<com.mayureshraval.accessnav.roadsense.Jerk>,
        val header: com.mayureshraval.accessnav.trips.ReplayHeader?,
        val paths: List<List<com.mayureshraval.accessnav.trips.RoutePoint>>,
    )
    private var timelineNorthUp = false
    private var timelineVoiceOn = true
    private var timelineLastHeading = 0f
    private var timelineCumDist: DoubleArray = DoubleArray(0)
    private var timelinePoints: List<com.mayureshraval.accessnav.trips.RoutePoint> = emptyList()
    private var timelineEvents: List<ReplayEvent> = emptyList()
    private var timelineLastSpokenMs = Long.MIN_VALUE
    private val timelineSeenAnomalies = HashSet<String>()
    private var pendingTimelineReplay: ReplayRequest? = null
    private var timelineSpeedLabel: TextView? = null
    private var timelinePlayBtn: android.widget.Button? = null
    private var timelineCompassBtn: android.widget.Button? = null
    private var timelineVoiceBtn: android.widget.Button? = null
    private var timeline3dBtn: android.widget.Button? = null
    private var timelineRoadSenseBtn: android.widget.Button? = null
    private var timelineRoadSenseOn = false
    private var timelineTrafficBtn: android.widget.Button? = null
    private var timelineTrafficOn = false
    private var timelineCurrentSpeedKmh = 0
    private var lastTrafficLogAtMs = 0L
    private var lastTrafficLogSpeed: String? = null
    private var timelineMinimized = false
    private var timelineHideAll = false
    private var timelineBody: LinearLayout? = null
    private var timelineMinRow: LinearLayout? = null
    private var timelineMinStatus: TextView? = null
    private var timelineMinPlayBtn: android.widget.Button? = null
    private var timelineExitHideAllPill: TextView? = null
    private var timelineJerks: List<com.mayureshraval.accessnav.roadsense.Jerk> = emptyList()
    private var lastPracticeTickAtMs = 0L
    private var lastPracticeHudStep = -1
    private var lastPracticeHudMeters = -1
    private var timelineSeekBar: android.widget.SeekBar? = null
    private var timelineElapsedTxt: TextView? = null
    private var timelineTotalTxt: TextView? = null
    private var timelineSpeedBadge: TextView? = null
    private var timelineShareBtn: TextView? = null
    private var timelineHeaderPlayGlyph: android.widget.ImageView? = null
    private var timelineCollapseGlyph: TextView? = null
    private var timelineUserSeeking = false
    private var timelineBigPlayBtn: android.widget.ImageView? = null
    private var tileVoice: RidePlayerTile? = null
    private var tileRide: RidePlayerTile? = null
    private var tileRs: RidePlayerTile? = null
    private var tileTraffic: RidePlayerTile? = null
    private var tileReset: RidePlayerTile? = null
    private var navRemainingWrap: LinearLayout? = null
    private var navRemainingText: TextView? = null
    private var navProgressBar: NavProgressBarView? = null
    private var navSpeedGauge: SpeedArcGaugeView? = null
    private var recIndicatorPill: TextView? = null
    private var lastRecordedFileShown: java.io.File? = null
    private val recorderListener: (com.mayureshraval.accessnav.service.RideScreenRecorderState.Snapshot) -> Unit = { snap ->
        onRecorderStateChanged(snap)
    }
    private val timelineTicker = object : Runnable {
        override fun run() {
            if (!timelinePlaying || practiceRide == null) return
            advanceTimelineTick()
            if (timelinePlaying) uiHandler.postDelayed(this, 90L)
        }
    }

    // Bike-restricted roads (expressways, sea links, no-motorcycle flyovers) along the route.
    private val bikeSpanCache = HashMap<String, List<BikeRestrictions.Span>>()
    private val bikeFetchInFlight = HashSet<String>()
    private val bikeWarnTracker = BikeRestrictions.Tracker()
    private var bikeWarnRouteKey = ""
    /** Open "Choose Route" sheet so bike-check results can refresh it live. */
    private var routeOptionsDialog: android.app.Dialog? = null
    private val refreshRouteOptionsRunnable = Runnable { refreshRouteOptionsDialog() }
    private var bikeNavPoints: Pair<String, List<BikeRestrictions.Point>>? = null
    private var apiUseCountedForWebView = false

    private var currentPos: GeoPoint? = null
    private var rawGpsPos: GeoPoint? = null
    private var lastGoodGpsAtMs: Long = 0L
    private var currentBearing = 0f
    private var currentGpsBearing: Float? = null
    private var currentSpeedKmh = 0
    private var rerouteGen = 0
    private var rerouteInFlight = false
    private var destPos: GeoPoint? = null
    private var destLabel: String? = null
    private var destPlaceId: String? = null
    private var destQueryText: String? = null
    private var destPhotoNames: List<String> = emptyList()
    private val placePhotosCache = HashMap<String, List<Bitmap>>()
    private var photoFetchGen = 0
    @Volatile private var photoFailNote: String? = null
    private var inspectedPlace: InspectedPlace? = null
    private var inspectReqGen = 0
    private var startNavWhenRouteReady = false
    private var routeDistanceM: Int? = null
    private var routeDurationSec: Int? = null
    private var routeStatusNote: String? = null
    private var activeRoutePoints: List<GeoPoint> = emptyList()
    private var activeTrafficIntervals: List<RouteTrafficLogic.TrafficInterval> = emptyList()
    private var routeSteps: List<RouteNavigator.RouteStep> = emptyList()
    private var routeOptions: List<ComputedRoute> = emptyList()
    private var selectedRouteIndex: Int = 0
    private var previewRouteIndex: Int? = null
    /** Explicitly confirmed route; prevents automatic switching to a preloaded alternative. */
    private var routeSelectionLocked: Boolean = false
    private var dismissedFasterAltKey: String? = null
    private var lastAltCheckAtMs: Long = 0L
    private var trafficRefreshInFlight = false
    private var liveTraffic: LiveTraffic? = null
    private var lastTrafficUpdatedMs: Long? = null
    private var lastReliableFix: ReliablePosition? = OfflineRouteCache.loadReliableFix(host)
    private var lastReplayGpsLogAtMs: Long = 0L

    private data class LiveTraffic(
        val path: List<GeoPoint>,
        val checkedAt: Long,
        val remainingMeters: Int,
        val remainingSeconds: Int,
        val options: List<ComputedRoute>,
    )
    private var activeFuelPlan: RouteFuelPredictor.RouteFuelPlan? = null
    private var activeFuelRiskNote: String? = null
    private var dismissedFuelRisk: String? = null
    private var fuelRiskWarnedKey: String? = null
    private var fuelCheckGen = 0
    private var lastFuelUpdateMs = 0L
    private var e20Price: E20PriceLookup.Price? = null
    private var e20PriceFetchAtMs = 0L
    private var e20PriceLoading = false

    private var navActive = false
    private var externalNavSnap: NavSnapshot? = null
    private var lastAutoSyncedHint: String? = null
    private var lastAutoSyncedWasRoadOnly = false
    @Volatile private var syncedRouteRejectedHint: String? = null
    private var gmapsDestPromptShown = false
    private var chooseGoogleRouteAfterSearch = false
    private var syncedExternalTripSeq = -1L
    private var gmapsDestPromptRunnable: Runnable? = null
    private var gmapsDestPromptDialog: AlertDialog? = null
    /** Last positive remaining-distance value reported by the active external Google Maps trip. */
    private var lastExternalRemainingMeters: Int? = null
    private var externalReroutePending = false
    private var externalOffRouteFixes = 0
    private var lastExternalRerouteAtMs = 0L
    private var externalRerouteGen = 0

    private fun cancelGmapsDestPrompt() {
        gmapsDestPromptRunnable?.let { uiHandler.removeCallbacks(it) }
        gmapsDestPromptRunnable = null
        gmapsDestPromptDialog?.dismiss()
        gmapsDestPromptDialog = null
    }
    private var pinDropMode = false
    private var sheetExpanded = false
    private var satelliteOn = prefs.mapAppearance == "satellite"
    private var flyover3dOn = prefs.elevatedMap
    private var mapLibreOn = false
    private var libreFlyovers = prefs.elevatedMap
    private var showingCoverage = false
    private var automaticFallback = false
    private val localMaps = LocalMapResources(host)
    private var cameraKnown = false
    private var applyTiltChange = false
    private var restoreGoogleCamera = false
    private var legacyAvailable = false
    private var offlineImagery: OfflineImagery.Package? = null
    private var imageryFileVersion = -1L
    private val importedSatellite get() = offlineMode && satelliteOn && offlineImagery != null
    private var savedCamera: DoubleArray? = null
    private var followedBeforeCoverage = false
    @Volatile private var localRenderer = false
    private var fitWhenReady = false
    private val offlineMode get() = mode == Mode.API_3D && (showingCoverage || prefs.mapProvider == MapProvider.OFFLINE || automaticFallback)
    private var googleScheme = ""
    private fun needsFallback() = MapAvailability.automatic(OfflineRouteCache.isNetworkAvailable(host),
        prefs.autoOffline, prefs.mapProvider == MapProvider.OFFLINE) { VectorRegions.hasMaps(host) }
    private fun showFullMap() = MapAvailability.showMap(!prefs.minimalExplicit, prefs.minimalExplicit,
        automaticFallback, showingCoverage, !hasApiKey && prefs.mapProvider == MapProvider.GOOGLE)
    private var mapLibreReady = false
    private var mapLibreWebView: WebView? = null
    private var mapLibreLat = 19.2403
    private var mapLibreLng = 72.9756
    private var mapLibreZoom = 16.5
    private var mapLibreBearing = 0.0
    private var mapLibrePitch = 58.0
    private var mapLibreTheme = if (MapSettingsPanel.appearance(prefs) == "light") "light" else "grey"
    private var wasMapOffline = false
    private val networkChanged = Runnable {
        if (!screenVisible || host.isDestroyed) return@Runnable
        val offline = !OfflineRouteCache.isNetworkAvailable(host)
        val wasOffline = wasMapOffline
        wasMapOffline = offline
        val returnOnline = wasOffline && !offline
        val exitCoverage = returnOnline && showingCoverage
        val exitManual = returnOnline && prefs.mapProvider == MapProvider.OFFLINE
        if (exitManual) prefs.mapProvider = prefs.onlineProvider
        if (exitCoverage) toggleCoverage()
        val fallback = needsFallback()
        if (mode != Mode.API_3D) {
            automaticFallback = fallback
            if (showFullMap()) enter3dMode()
            return@Runnable
        }
        if (fallback != automaticFallback || exitManual) {
            automaticFallback = fallback
            if (!showFullMap()) {
                switchToMinimal()
                return@Runnable
            }
            if (!fallback) restoreGoogleCamera = true
            applyMapProvider(fitOffline = false)
            syncMapPreferences()
            resume3dMap()
            host.toast(if (fallback) "Offline · Using saved maps" else "Online · ${prefs.onlineProvider.label}")
        }
        if (returnOnline && !offlineMode) {
            mapLibreWebView?.evaluateJavascript("if(window.onNetworkRestored) window.onNetworkRestored();", null)
            if (mapReady) jsEval("setSatellite($satelliteOn);") else if (!mapLibreOn && webView?.progress==100) webView?.reload()
        }
        if (wasOffline != offline && viewsReady) {
            if (mode == Mode.API_3D && searchInput.hasFocus() && !navActive && (!isRouteLocked() || searchEditingWhileLocked)) {
                scheduleSuggestions(searchInput.text.toString().trim())
            } else if (mode == Mode.MINIMAL && minSearchInput.hasFocus() && (!isRouteLocked() || searchEditingWhileLocked)) {
                scheduleMinimalSuggestions(minSearchInput.text.toString().trim())
            }
        }
        updateMapStatus()
        if (layerPopupOpen) mapPanel.refresh()
    }
    private val mapNetCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        private fun schedule() {
            uiHandler.removeCallbacks(networkChanged)
            uiHandler.postDelayed(networkChanged, if (wasMapOffline) 2200 else 700)
        }
        override fun onAvailable(network: android.net.Network) = schedule()
        override fun onLost(network: android.net.Network) = schedule()
        override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) = schedule()
    }
    private val mapConnectivityManager by lazy {
        host.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
    }
    private var flyoverZoomAvailable: Boolean? = null
    private val flyover3dVisible get() = flyover3dOn && flyoverZoomAvailable != false
    private var flyover3dLoading = false
    private var flyoverRequestInFlight = false
    private val flyoverRetryAt = mutableMapOf<String, Long>()
    private val flyoverTileCache = LinkedHashMap<String, RoadLevelOverlay.Result>()
    private var flyoverRoadTile: String? = null
    private data class RoadViewport(val south: Double, val west: Double, val north: Double, val east: Double) {
        fun contains(other: RoadViewport) = south <= other.south && west <= other.west &&
            north >= other.north && east >= other.east
    }
    private var trafficRoadViewport: RoadViewport? = null
    private var trafficRoadRequest = false
    private var trafficRoadRetryAt = 0L
    private var browseTrafficInFlight = false
    private var nextBrowseTrafficAt = 0L
    private var bundledPackLoading = false
    private var bundledPackPushedToJs = false
    private var layerPopupOpen = false
    private var northUpLocked = false
    private var mapHeadingDeg = 0f
    private var voicePopupOpen = false
    private var currentStepIdx = 0
    private var lastGuidance: RouteNavigator.GuidanceState? = null
    private var lastRerouteAtMs = 0L
    private val arrivalCheck = ArrivalCheck()
    private var trackedArrivalDestination: GeoPoint? = null
    private var arrivalDialog: AlertDialog? = null
    private var lastNavHeartbeatMs = 0L

    private var followScooter = true
    private var is3dTilt = prefs.mapTilt
    private var trafficOn = prefs.liveTraffic
    private var listening = false
    private var compassListening = false
    private var screenVisible = false
    private var searchGen = 0
    @Volatile private var suggestGen = 0
    @Volatile private var minSuggestGen = 0
    private var suppressSearchWatch = false
    private var suppressMinSearchWatch = false
    private var viewsReady = false
    private var searchEditingWhileLocked = false
    private var showAllRecentSearches = false
    private val recentSearchPrefs by lazy { host.getSharedPreferences("accessnav_recent_searches", Context.MODE_PRIVATE) }
    private var lastProgressSegIdx = -1
    private var lastProgressPoint: GeoPoint? = null
    private var lastSnappedPosition: GeoPoint? = null
    private var lastSnappedAtMs: Long = 0L
    private var lastJsProgressPoint: GeoPoint? = null
    private var mapAuthError = false
    private var lastCompassPushMs = 0L
    private var lastCompassDeg = -1f
    private var lastRawCompassDeg = -1f
    private var compassUprightMode = false
    private var compassPitchDeg = 0f
    private var compassBiasDeg = 0f
    private var compassAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH
    private var lastMagUt: Float? = null
    private var lowMagStartMs = 0L
    private var lowAccuracyPrompted = false
    private var calDialog: AlertDialog? = null
    private var calStatusView: TextView? = null
    private var calFigView: Figure8CalibrationView? = null
    private var calibrationCompletionArmed = false
    private var calibrationFeedbackSent = false
    private var accurateSince = 0L
    // Two workers at most, and only the newest queued query survives fast typing.
    private val suggestionExecutor = java.util.concurrent.ThreadPoolExecutor(
        2, 2, 30L, java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue<Runnable>(1),
        java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }
    private val jsSuggestionRequests = java.util.concurrent.ConcurrentHashMap<Int, java.util.concurrent.CompletableFuture<String>>()
    private val jsSuggestionId = java.util.concurrent.atomic.AtomicInteger()
    private val placesSigningFingerprint by lazy {
        runCatching {
            val info = host.packageManager.getPackageInfo(host.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signer = info.signingInfo?.apkContentsSigners?.firstOrNull() ?: return@runCatching null
            java.security.MessageDigest.getInstance("SHA-1").digest(signer.toByteArray())
                .joinToString("") { "%02X".format(Locale.US, it.toInt() and 0xff) }
        }.getOrNull()
    }
    private val uiHandler = Handler(Looper.getMainLooper())
    private val arrivalPoll = object : Runnable {
        override fun run() {
            if (!navActive || !screenVisible) return
            val dest = destPos
            if (dest != null && practiceRide == null) checkPossibleArrival(dest, destLabel ?: "Destination")
            if (navActive && screenVisible) uiHandler.postDelayed(this, 2_000L)
        }
    }
    private var suggestRunnable: Runnable? = null
    private var minSuggestRunnable: Runnable? = null

    private val voice = VoiceGuidance(host).apply {
        mode = prefs.voiceMode
        speechVolume = prefs.navVoiceVolume
        speechLocale = prefs.navVoiceLocale
        onPromptSpoken = { text ->
            val tripId = RouteRecorder.recordingId
            if (tripId != null) {
                val p = rawGpsPos ?: currentPos
                RideEventLog.append(
                    host,
                    tripId,
                    ReplayEvent(
                        atMs = System.currentTimeMillis(),
                        lat = p?.latitude,
                        lng = p?.longitude,
                        speedKmh = currentSpeedKmh,
                        kind = ReplayEventKind.PROMPT,
                        detail = text,
                    ),
                )
            }
        }
    }

    /** Picks up voice and volume changed in Settings, so they apply to the next prompt without a restart. */
    private fun applyVoiceSettings() {
        voice.speechVolume = prefs.navVoiceVolume
        voice.speechLocale = prefs.navVoiceLocale
    }
    private val rotMatrix = FloatArray(9)
    private val compassListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val ev = event ?: return
            if (ev.sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
                if (ev.accuracy >= SensorManager.SENSOR_STATUS_UNRELIABLE) compassAccuracy = ev.accuracy
                val magUt = OrientationMath.magneticFieldMicroTesla(ev.values[0], ev.values[1], ev.values[2])
                lastMagUt = magUt
                val nowMs = System.currentTimeMillis()
                if (magUt < 16f || magUt > 110f) {
                    if (lowMagStartMs == 0L) lowMagStartMs = nowMs
                    if (nowMs - lowMagStartMs > 2_500L) {
                        uiHandler.post {
                            refreshCompassCalUi()
                            maybePromptCompassCalibration()
                        }
                    }
                } else {
                    lowMagStartMs = 0L
                    if (calDialog?.isShowing == true) uiHandler.post { refreshCompassCalUi() }
                }
                return
            }

            if (mode != Mode.API_3D || !mapReady) return
            SensorManager.getRotationMatrixFromVector(rotMatrix, ev.values)
            val sample = OrientationMath.computeTiltCompensatedHeading(
                r = rotMatrix,
                prevUprightMode = compassUprightMode,
                biasOffsetDeg = compassBiasDeg,
            )
            compassUprightMode = sample.uprightMode
            compassPitchDeg = sample.pitchDeg
            lastRawCompassDeg = sample.rawAzimuthDeg
            if (calDialog?.isShowing == true) uiHandler.post { refreshCompassCalUi() }

            // At riding speed (>= 6 km/h) GPS bearing is authoritative; stationary/slow uses tilt-compensated compass.
            if (currentSpeedKmh >= 6) return
            val corrected = sample.correctedAzimuthDeg
            val smoothed = if (lastCompassDeg < 0f) {
                corrected
            } else {
                val diff = OrientationMath.shortestAngleDiff(lastCompassDeg, corrected)
                OrientationMath.normalizeDeg(lastCompassDeg + diff * 0.35f)
            }
            val nowMs = System.currentTimeMillis()
            val delta = abs(OrientationMath.shortestAngleDiff(currentBearing, smoothed))
            if (delta >= 3.5f && nowMs - lastCompassPushMs >= 100L) {
                lastCompassDeg = smoothed
                lastCompassPushMs = nowMs
                currentBearing = smoothed
                updateScooterOnMap(animate = followScooter)
            } else if (lastCompassDeg < 0f) {
                lastCompassDeg = smoothed
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
            if (sensor?.type != Sensor.TYPE_MAGNETIC_FIELD) return
            compassAccuracy = accuracy
            uiHandler.post {
                refreshCompassCalUi()
                maybePromptCompassCalibration()
            }
        }
    }

    private val locationListener = LocationListener { loc -> onGpsLocation(loc) }
    private val navListener: (NavSnapshot?) -> Unit = { snap ->
        if (snap != null && snap.fromExternalGoogleMaps && navActive && NavRepository.shouldYieldInAppToExternal()) {
            yieldInAppToExternalNav(snap)
        } else if (!navActive) {
            syncWithExternalNav(snap?.takeIf { it.fromExternalGoogleMaps })
        }
        refreshMinimal()
    }
    private val externalNavListener: (NavSnapshot?) -> Unit = { snap ->
        if (snap != null && navActive && NavRepository.shouldYieldInAppToExternal()) {
            yieldInAppToExternalNav(snap)
        } else if (!navActive) {
            syncWithExternalNav(snap)
        }
        refreshMinimal()
    }
    private val dashListener: () -> Unit = {
        if (destPos != null) updateFuelPredictionAndPumpCheck(checkPumps = false)
        refreshMinimal()
        refresh3dHud()
    }
    private val parkingListener: () -> Unit = {
        if (screenVisible) {
            refreshMinimal()
            refresh3dHud()
        }
    }

    // Containers
    private val rootContainer = FrameLayout(ui.ctx)
    private val minimalPage: View
    private val api3dContainer = FrameLayout(ui.ctx).apply { visibility = View.GONE }
    private val offlineView = OfflineMapView(ui.ctx) {
        followScooter = false
        if (viewsReady) updateControlPills()
    }.apply { visibility = View.GONE }
    private val mapStatusChip = ui.text("", 11.5f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
        background = ui.pressable(Palette.SHEET, 14, Palette.BORDER)
        gravity = Gravity.CENTER
        minimumHeight = ui.dp(36)
        setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(4))
        isSingleLine = true
        isFocusable = true
        setOnClickListener { openMapStyle() }
    }
    private fun openMapStyle() {
        searchInput.clearFocus()
        hideSuggestions()
        (host.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
            ?.hideSoftInputFromWindow(searchInput.windowToken, 0)
        if (!layerPopupOpen) satelliteCircleBtn.performClick()
    }
    private val searchLayersButton = ui.text("Layers", 13f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
        gravity = Gravity.CENTER
        background = ui.pressable(Palette.SHEET, 13, Palette.BORDER)
        visibility = View.GONE
        setOnClickListener { openMapStyle() }
    }
    private val layerPopupScroll = android.widget.ScrollView(ui.ctx).apply {
        visibility = View.GONE
        isFillViewport = false
    }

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
    private val minDestText = ui.text("", 12f, Palette.ACCENT_SOFT, Ui.Weight.MEDIUM).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        visibility = View.GONE
    }
    private val minStatusPill = ui.text("", 11f, Palette.ACCENT_SOFT, Ui.Weight.BOLD).apply {
        setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
        background = ui.rounded(Palette.ACCENT_BG, 10)
    }
    private val minEndBtn: TextView
    private val minListenerBanner: LinearLayout
    private val minOriginLabel: TextView
    private val minSearchInput: EditText
    private val minSearchClearBtn: TextView
    private val minGoBtn: TextView
    private val minSearchBar: LinearLayout
    private val minSuggestionsCard: LinearLayout
    private val minTravelModeButtons: List<Pair<Int, TextView>>
    private val minVoiceButtons: List<Pair<Int, TextView>>
    private val minOpenMapsBtn: TextView
    private val minEtaText = TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = 20f
        setTextColor(Palette.TEXT)
    }
    private val minRemainText = TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = 20f
        setTextColor(Palette.TEXT)
    }
    private val minSpeedText = TextView(ui.ctx).apply {
        typeface = DashFonts.numbers
        textSize = 20f
        setTextColor(Palette.TEXT)
    }
    private val minQuotaStatus = ui.text("", 12f, Palette.MUTED)
    private val minSwitch3dBtn: TextView
    private val minFuelRiskBanner: LinearLayout
    private val minFuelRiskText: TextView
    private val minFuelCard: LinearLayout
    private val minFuelSummaryText: TextView
    private val minFuelBarsRow: RouteFuelGaugeView

    // 3D API Map HUD widgets
    private val navTopWrap: LinearLayout
    private val practiceControls: LinearLayout
    private val practiceDistance: TextView
    private val navBannerCard: LinearLayout
    private val navThenPill: LinearLayout
    private val fasterAltBanner: LinearLayout
    private val fasterAltText: TextView
    private val fasterAltSwitchBtn: TextView
    private val fuelRiskBanner: LinearLayout
    private val bikeBanner: LinearLayout
    private val bikeBannerText: TextView
    private val fuelRiskText: TextView
    private val fuelSummaryBox: LinearLayout
    private val fuelPlanText: TextView
    private val fuelEstimateToggleBtn: TextView
    private var fuelEstimateVisible: Boolean = true
    private val fuelGaugeView: RouteFuelGaugeView
    private val navTurnRing = TurnRingView(ui.ctx)
    private val navStatusBadge: TextView
    private val navFlyoverPill: TextView
    private val navDistText: TextView
    private val navInstrText: TextView
    private val navThenText: TextView
    private val topStack: LinearLayout
    private val bottomStack: LinearLayout
    private val searchBar: LinearLayout
    private val inspectTopCard: LinearLayout
    private val inspectTopTitle: TextView
    private val inspectTopInfo: TextView
    private val inspectTopNavArrow: TextView
    private val searchInput: EditText
    private val searchClearBtn: TextView
    private val pinBtn: TextView
    private val goBtn: TextView
    private val suggestionsCard: LinearLayout
    private val pinOverlay: FrameLayout
    private val pinBanner: LinearLayout
    private val permissionBanner: LinearLayout
    private val rightControlsCol: LinearLayout
    private val compassBtn: CompassButtonView
    private val voiceCircleBtn: TextView
    private val voicePopupStrip: LinearLayout
    private val voicePopupButtons: List<Pair<Int, TextView>>
    private val satelliteCircleBtn: LayersButtonView
    private val flyover3dBtn: TextView
    private val flyover3dLoader: LinearLayout
    private val flyover3dLoaderText: TextView
    private val flyover3dProgressBar: android.widget.ProgressBar
    private val layerPopupCard: LinearLayout
    private lateinit var mapPanel: MapSettingsPanel
    private val musicCircleBtn: FrameLayout
    private val locateMeBtn: LocateMeButtonView
    private val navSpeedNum: TextView
    private val navSpeedBubble: LinearLayout
    private val recenterPill: TextView
    private val ridingViewPill: TextView
    private val trafficFreshnessPill: TextView
    private val saveEntrancePill: TextView
    private val markParkedPill: TextView
    private val compassCalPill: TextView
    private val externalMapsBtn: TextView
    private val modeTabBar: TravelModeTabBar
    private val routeForkBtn: RouteForkButtonView
    private val destThumbView: ImageView
    private val destPhotoGalleryWrap: LinearLayout
    private val destPhotoCountText: TextView
    private val destPhotoGalleryRow: LinearLayout
    private val listenerBanner: LinearLayout
    private val minMusicStrip = MusicControl.Strip(ui, floatingOverlay = false)
    private val musicStrip = MusicControl.Strip(ui, floatingOverlay = false)

    private val bottomSheet: SheetContainerLayout
    private val sheetHandleBar: View
    private val sheetDrawerContent: LinearLayout
    private val etaTitle: TextView
    private val peekSubText: TextView
    private val trafficSummaryPill: TextView
    private val metaText: TextView
    private val speedChip: TextView
    private val fixKeyBtn: TextView
    private val navCloseLeftBtn: TextView
    private val clearBtn: TextView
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

        val minAllowListenerBtn = ui.text("Allow", 12f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6))
            background = ui.accentPressable(10)
            isClickable = true
            isFocusable = true
            setOnClickListener { host.openListenerSettings() }
        }
        minListenerBanner = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(Palette.WARN_BG, 14, Palette.WARN)
            setPadding(ui.dp(12), ui.dp(10), ui.dp(10), ui.dp(10))
            visibility = View.GONE
            addView(
                ui.text("Enable Notification Access so Minimal & 3D Maps sync live with Google Maps.", 12f, Palette.TEXT)
                    .apply { maxLines = 2 },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) },
            )
            addView(minAllowListenerBtn)
        }

        minEndBtn = ui.text("Stop", 11f, Palette.DANGER, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
            background = ui.pressable(Palette.DANGER_BG, 10, Palette.DANGER)
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { clearSearchAndRoute() }
        }

        val turnHeaderRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(minStatusPill)
            addView(View(ui.ctx), LinearLayout.LayoutParams(0, 1, 1f))
            addView(minEndBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(6)
            })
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
                ui.vstack(4, minTurnDistance, minInstruction, minDestText),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }

        val statEta = minStat("ETA", minEtaText)
        val statRemain = minStat("Left", minRemainText)
        val statSpeed = minStat("Speed", minSpeedText)
        val statsRow = ui.hstack(8, statEta, statRemain, statSpeed, weighted = true)

        val travelModes = listOf(
            Prefs.TRAVEL_BIKE to "🏍 Bike",
            Prefs.TRAVEL_CAR to "🚗 Car",
            Prefs.TRAVEL_WALK to "🚶 Walk",
        )
        minTravelModeButtons = travelModes.map { (mVal, label) ->
            val btn = ui.text(label, 12f, Palette.MUTED, Ui.Weight.BOLD).apply {
                gravity = Gravity.CENTER
                isSingleLine = true
                maxLines = 1
                setPadding(ui.dp(6), ui.dp(7), ui.dp(6), ui.dp(7))
                isClickable = true
                isFocusable = true
                setOnClickListener { selectTravelMode(mVal) }
            }
            mVal to btn
        }
        val minModeBox = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(Palette.INSET, 12, Palette.BORDER)
            setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
            minTravelModeButtons.forEach { (_, btn) ->
                addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }

        val voiceModes = listOf(
            Prefs.VOICE_MUTE to "🔇 Mute",
            Prefs.VOICE_ALERTS to "🔔 Alerts",
            Prefs.VOICE_CONCISE to "✂ Concise",
            Prefs.VOICE_ALL to "🔊 All",
        )
        minVoiceButtons = voiceModes.map { (vVal, label) ->
            val btn = ui.text(label, 12f, Palette.MUTED, Ui.Weight.BOLD).apply {
                gravity = Gravity.CENTER
                isSingleLine = true
                maxLines = 1
                setPadding(ui.dp(6), ui.dp(7), ui.dp(6), ui.dp(7))
                isClickable = true
                isFocusable = true
                setOnClickListener { selectVoiceMode(vVal, closePopup = false) }
            }
            vVal to btn
        }
        val minVoiceBox = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(Palette.INSET, 12, Palette.BORDER)
            setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
            minVoiceButtons.forEach { (_, btn) ->
                addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }

        minFuelRiskText = ui.text("", 12f, Palette.DANGER, Ui.Weight.BOLD)
        minFuelRiskBanner = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(Palette.DANGER_BG, 12, Palette.DANGER_BORDER)
            setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
            visibility = View.GONE
            addView(minFuelRiskText)
        }
        minFuelSummaryText = ui.text("", 12f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM)
        minFuelBarsRow = RouteFuelGaugeView(ui.ctx, ui::dp)
        minFuelCard = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.rounded(Palette.INSET, 12, Palette.BORDER)
            setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
            visibility = View.GONE
            addView(minFuelSummaryText)
            addView(minFuelBarsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(24)).apply {
                topMargin = ui.dp(8)
            })
            addView(ui.text("Set / edit petrol rate", 11f, Palette.ACCENT_SOFT, Ui.Weight.BOLD).apply {
                setPadding(0, ui.dp(7), 0, 0)
                isClickable = true
                isFocusable = true
                setOnClickListener { showManualE20RateDialog() }
            })
        }

        val turnCard = ui.card(
            turnHeaderRow,
            turnBodyRow,
            statsRow,
            minFuelRiskBanner,
            minFuelCard,
            minModeBox,
            minVoiceBox,
            gapDp = 12,
            padDp = 18,
        )

        minOriginLabel = ui.text("🔵 Your location · Tap to update GPS", 12f, Palette.ACCENT_SOFT, Ui.Weight.MEDIUM).apply {
            isSingleLine = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(4))
            isClickable = true
            isFocusable = true
            setOnClickListener { refreshOriginGps(showToast = true) }
        }
        minSearchInput = EditText(ui.ctx).apply {
            hint = if (hasApiKey) "Search destination (Places + ETA)" else "Search place (0 API · Geocoder)"
            setHintTextColor(Palette.MUTED)
            setTextColor(Palette.TEXT)
            ui.applyTypography(this, 14f)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null
            setPadding(ui.dp(12), ui.dp(10), ui.dp(4), ui.dp(10))
            setOnFocusChangeListener { _, hasFocus ->
                val editable = !isRouteLocked() || searchEditingWhileLocked
                if (hasFocus && isEnabled && editable) scheduleMinimalSuggestions(text.toString().trim())
            }
            setOnClickListener {
                if (isRouteLocked() && !searchEditingWhileLocked) {
                    beginEditingLockedSearch(this)
                    return@setOnClickListener
                }
                val editable = !isRouteLocked() || searchEditingWhileLocked
                if (isEnabled && editable) scheduleMinimalSuggestions(text.toString().trim())
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO) {
                    if (!isRouteLocked() || searchEditingWhileLocked) triggerMinimalSearch()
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
                    val editable = !isRouteLocked() || searchEditingWhileLocked
                    minSearchClearBtn.visibility = if (editable && q.isNotEmpty()) View.VISIBLE else View.GONE
                    if (suppressMinSearchWatch || !editable) return
                    scheduleMinimalSuggestions(q.trim())
                }
            })
        }
        minSearchClearBtn = ui.text("✕", 14f, Palette.MUTED, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8))
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener {
                suppressMinSearchWatch = true
                minSearchInput.setText("")
                suppressMinSearchWatch = false
                minSearchClearBtn.visibility = View.GONE
                minSearchInput.requestFocus()
                scheduleMinimalSuggestions("")
            }
        }
        minGoBtn = ui.text("Go", 13f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            isSingleLine = true
            maxLines = 1
            setPadding(ui.dp(14), ui.dp(9), ui.dp(14), ui.dp(9))
            background = ui.accentPressable(12)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (isRouteLocked() && !searchEditingWhileLocked) clearSearchAndRoute() else triggerMinimalSearch()
            }
        }
        minSearchBar = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.rounded(Palette.SURFACE, 16, Palette.BORDER)
            setPadding(ui.dp(6), ui.dp(4), ui.dp(6), ui.dp(6))
            addView(minOriginLabel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(View(ui.ctx).apply { setBackgroundColor(Palette.BORDER) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
            addView(LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = ui.dp(46)
                setPadding(0, ui.dp(2), 0, 0)
                addView(minSearchInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(minSearchClearBtn)
                addView(minGoBtn)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        minSuggestionsCard = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.rounded(Palette.SURFACE, 16, Palette.BORDER)
            visibility = View.GONE
        }

        minOpenMapsBtn = ui.button("Open Native Google Maps", Ui.Btn.PRIMARY, 48) {
            openExternalTurnByTurn()
        }
        minSwitch3dBtn = ui.button("Map provider", Ui.Btn.SECONDARY, 48) {
            showMapProviderPicker()
        }
        val quotaCard = ui.card(
            ui.text("Sync & Daily API Protection", 14f, Palette.TEXT, Ui.Weight.BOLD),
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
            minListenerBanner,
            minSearchBar,
            minSuggestionsCard,
            turnCard,
            minOpenMapsBtn,
            minMusicStrip.view,
            quotaCard,
        )

        // ---- Prepare 3D Vector Map HUD widgets (WebView created lazily on API_3D!) ----
        navStatusBadge = ui.text("REROUTING", 10f, 0xFFFFE08A.toInt(), Ui.Weight.BOLD).apply {
            background = ui.rounded(0x33FFFFFF, 8)
            setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
            visibility = View.GONE
        }
        navDistText = TextView(ui.ctx).apply {
            typeface = DashFonts.numbers
            textSize = 28f
            setTextColor(0xFFFFFFFF.toInt())
        }
        navInstrText = ui.text("", 15.5f, 0xFFFFFFFF.toInt(), Ui.Weight.BOLD).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        navThenText = ui.text("", 12.5f, 0xFFE6F4EA.toInt(), Ui.Weight.BOLD).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        navThenPill = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(0xF5094C21.toInt(), 12, 0xFF1E8E49.toInt())
            elevation = ui.dp(4).toFloat()
            setPadding(ui.dp(12), ui.dp(6), ui.dp(14), ui.dp(6))
            visibility = View.GONE
            addView(navThenText)
        }
        val remainingTxt = ui.text("", 12.5f, 0xFFE2E8F0.toInt(), Ui.Weight.BOLD).apply {
            isSingleLine = true
            maxLines = 1
        }
        navRemainingText = remainingTxt
        val remainingWrap = ui.vstack(
            1,
            ui.text("Remaining", 10f, 0xFF94A3B8.toInt(), Ui.Weight.MEDIUM),
            remainingTxt,
        ).apply {
            gravity = Gravity.END
            setPadding(ui.dp(10), 0, 0, 0)
            visibility = View.GONE
        }
        navRemainingWrap = remainingWrap
        val topProgBar = NavProgressBarView(ui.ctx, ui::dp).apply {
            visibility = View.GONE
        }
        navProgressBar = topProgBar
        val replaySummary = ui.text("", 11.5f, 0xFFB2F5CC.toInt(), Ui.Weight.BOLD).apply {
            setPadding(ui.dp(9), ui.dp(5), ui.dp(9), ui.dp(5))
            background = ui.rounded(0x3322C55E, 10)
            visibility = View.GONE
        }
        timelineSummaryText = replaySummary
        val navTopRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(navTurnRing, LinearLayout.LayoutParams(ui.dp(58), ui.dp(58)).apply { marginEnd = ui.dp(12) })
            addView(
                ui.vstack(2, navStatusBadge, navDistText, navInstrText),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(remainingWrap)
        }
        navBannerCard = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.rounded(0xF70D652D.toInt(), 18, 0xFF229954.toInt())
            elevation = ui.dp(6).toFloat()
            setPadding(ui.dp(12), ui.dp(10), ui.dp(14), ui.dp(9))
            addView(replaySummary, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ui.dp(6) })
            addView(navTopRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(topProgBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(12)).apply {
                topMargin = ui.dp(5)
            })
        }
        navFlyoverPill = ui.text("", 13f, 0xFFFFE7AA.toInt(), Ui.Weight.BOLD).apply {
            background = ui.rounded(0xF561400C.toInt(), 12, 0xFFF1B94A.toInt())
            setPadding(ui.dp(12), ui.dp(7), ui.dp(12), ui.dp(7))
            visibility = View.GONE
        }
        practiceDistance = ui.text("", 11f, Palette.MUTED, Ui.Weight.BOLD).apply {
            visibility = View.GONE
        }

        // ---- Ride Player (video-player-style panel matching reference image) ----
        val headerChevron = ui.text("⌄", 16f, 0xFFCBD5E1.toInt(), Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            background = ui.pressable(0xFF1A2436.toInt(), 15, 0xFF2C3A52.toInt())
            isClickable = true
            isFocusable = true
            contentDescription = "Collapse or expand Ride Player"
            setOnClickListener {
                timelineMinimized = !timelineMinimized
                syncReplayBarVisibility()
            }
        }
        timelineCollapseGlyph = headerChevron
        val headerPlayGlyph = android.widget.ImageView(ui.ctx).apply {
            setImageResource(R.drawable.ic_rp_play)
            setColorFilter(0xFFE2E8F0.toInt())
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }
        timelineHeaderPlayGlyph = headerPlayGlyph
        val shareRideIcon = android.widget.ImageView(ui.ctx).apply {
            setImageResource(R.drawable.ic_rp_video)
            setColorFilter(0xFFE2E8F0.toInt())
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }
        val shareRideBtn = ui.text("Share Ride", 11.5f, 0xFFE2E8F0.toInt(), Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            setPadding(ui.dp(4), ui.dp(6), ui.dp(10), ui.dp(6))
            setOnClickListener { toggleShareRideRecording() }
        }
        val shareRideWrap = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.pressable(0xFF172233.toInt(), 16, 0xFF334155.toInt())
            isClickable = true
            isFocusable = true
            setPadding(ui.dp(10), 0, 0, 0)
            addView(shareRideIcon, LinearLayout.LayoutParams(ui.dp(15), ui.dp(15)))
            addView(shareRideBtn)
            setOnClickListener { toggleShareRideRecording() }
        }
        timelineShareBtn = shareRideBtn
        val fullscreenBtn = android.widget.ImageView(ui.ctx).apply {
            setImageResource(R.drawable.ic_rp_fullscreen)
            setColorFilter(0xFFE2E8F0.toInt())
            setPadding(ui.dp(7), ui.dp(7), ui.dp(7), ui.dp(7))
            background = ui.pressable(0xFF1A2436.toInt(), 15, 0xFF2C3A52.toInt())
            isClickable = true
            isFocusable = true
            contentDescription = "Immersive fullscreen mode"
            setOnClickListener {
                timelineHideAll = !timelineHideAll
                syncReplayBarVisibility()
            }
        }
        val closeRideBtn = ui.text("✕", 12f, 0xFFCBD5E1.toInt(), Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            background = ui.pressable(0xFF1A2436.toInt(), 15, 0xFF2C3A52.toInt())
            isClickable = true
            isFocusable = true
            contentDescription = "Exit Test Ride"
            setOnClickListener { stopPractice(resumeNavigation = true) }
        }
        val playerHeader = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(headerChevron, LinearLayout.LayoutParams(ui.dp(30), ui.dp(30)).apply { marginEnd = ui.dp(8) })
            addView(headerPlayGlyph, LinearLayout.LayoutParams(ui.dp(16), ui.dp(16)).apply { marginEnd = ui.dp(6) })
            addView(
                ui.text("Ride Player", 14.5f, 0xFFFFFFFF.toInt(), Ui.Weight.BOLD).apply { isSingleLine = true },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(shareRideWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(30)).apply { marginEnd = ui.dp(6) })
            addView(fullscreenBtn, LinearLayout.LayoutParams(ui.dp(30), ui.dp(30)).apply { marginEnd = ui.dp(5) })
            addView(closeRideBtn, LinearLayout.LayoutParams(ui.dp(30), ui.dp(30)))
        }

        // Time bar (seekable timeline)
        val elapsedTxt = ui.text("00:00", 11.5f, 0xFFE2E8F0.toInt(), Ui.Weight.BOLD).apply {
            typeface = DashFonts.numbers
        }
        timelineElapsedTxt = elapsedTxt
        val totalTxt = ui.text("00:00", 11.5f, 0xFF94A3B8.toInt(), Ui.Weight.BOLD).apply {
            typeface = DashFonts.numbers
        }
        timelineTotalTxt = totalTxt
        val timeSeek = android.widget.SeekBar(ui.ctx).apply {
            ui.styleSlider(this)
            max = 1000
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(0xFF38BDF8.toInt())
            thumbTintList = android.content.res.ColorStateList.valueOf(0xFF93C5FD.toInt())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFF334155.toInt())
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val practice = practiceRide ?: return
                    val clock = timelineClock
                    if (clock != null) seekTimelineToMs(clock.durationMs * (p / 1000.0))
                    else seekPracticeToMeters(RidePlayerMath.metersForSeek(p, 1000, practice.route.length), animate = false)
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {
                    timelineUserSeeking = true
                }
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {
                    timelineUserSeeking = false
                    lastPracticeTickAtMs = SystemClock.elapsedRealtime()
                    focusReplayCamera()
                }
            })
        }
        timelineSeekBar = timeSeek
        val timeRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(elapsedTxt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(6) })
            addView(timeSeek, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(totalTxt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(6) })
        }

        // Speed range bar
        val speedLbl = ui.text("Speed: 2.00×", 11f, 0xFFCBD5E1.toInt(), Ui.Weight.BOLD)
        timelineSpeedLabel = speedLbl
        val speedBadge = ui.text("2.00×", 11f, 0xFFFFFFFF.toInt(), Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            typeface = DashFonts.numbers
            setPadding(ui.dp(10), ui.dp(3), ui.dp(10), ui.dp(3))
            background = ui.rounded(0xFF141E2E.toInt(), 12, 0xFF334155.toInt())
        }
        timelineSpeedBadge = speedBadge
        val speedSeek = android.widget.SeekBar(ui.ctx).apply {
            ui.styleSlider(this)
            val speeds = com.mayureshraval.accessnav.trips.ReplayClock.speeds
            max = speeds.lastIndex
            progress = speeds.indexOfFirst { it == timelineSpeedFactor }.coerceAtLeast(0)
            contentDescription = "Playback speed, up to 200 times"
            progressTintList = android.content.res.ColorStateList.valueOf(0xFF38BDF8.toInt())
            thumbTintList = android.content.res.ColorStateList.valueOf(0xFF93C5FD.toInt())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFF334155.toInt())
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                    timelineSpeedFactor = speeds[p.coerceIn(0, speeds.lastIndex)]
                    val txt = if (timelineSpeedFactor >= 1 && timelineSpeedFactor % 1.0 == 0.0)
                        "${timelineSpeedFactor.toInt()}×" else "${timelineSpeedFactor}×"
                    speedLbl.text = "Speed: $txt"
                    speedBadge.text = txt
                    // Speed up TTS proportionally so prompts don't collide at high playback speed.
                    updateReplayVoiceRate()
                    if (practiceRide != null) syncReplayBarVisibility()
                    lastPracticeTickAtMs = SystemClock.elapsedRealtime()
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) = Unit
            })
        }
        val speedRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(speedSeek, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(speedBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(6) })
        }

        // Transport controls (vector icons: Rewind 10s · Restart · Big Blue Play/Pause · Skip to end · Forward 10s)
        fun transportTextBtn(glyph: String, desc: String, onClick: () -> Unit): TextView =
            ui.text(glyph, 12.5f, 0xFFE2E8F0.toInt(), Ui.Weight.BOLD).apply {
                gravity = Gravity.CENTER
                contentDescription = desc
                background = ui.pressable(0xFF131B2A.toInt(), 18, 0xFF28344B.toInt())
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
        fun transportIconBtn(res: Int, desc: String, onClick: () -> Unit): android.widget.ImageView =
            android.widget.ImageView(ui.ctx).apply {
                setImageResource(res)
                setColorFilter(0xFFE2E8F0.toInt())
                setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10))
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                contentDescription = desc
                background = ui.pressable(0x00000000, 20, null)
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
        val bigPlay = android.widget.ImageView(ui.ctx).apply {
            setImageResource(R.drawable.ic_rp_play)
            setColorFilter(0xFF0A1628.toInt())
            setPadding(ui.dp(13), ui.dp(13), ui.dp(13), ui.dp(13))
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            contentDescription = "Play or pause ride"
            background = ui.pressable(0xFF60A5FA.toInt(), 25, 0xFF93C5FD.toInt())
            elevation = ui.dp(4).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleTimelinePlay() }
        }
        timelineBigPlayBtn = bigPlay
        val transportRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, ui.dp(2), 0, ui.dp(2))
            addView(transportTextBtn("-10s", "Rewind 10 seconds") { seekPracticeBySeconds(-10.0) }, LinearLayout.LayoutParams(ui.dp(46), ui.dp(34)).apply { marginEnd = ui.dp(10) })
            addView(transportIconBtn(R.drawable.ic_rp_prev, "Restart ride") { restartPractice() }, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)).apply { marginEnd = ui.dp(12) })
            addView(bigPlay, LinearLayout.LayoutParams(ui.dp(50), ui.dp(50)))
            addView(transportIconBtn(R.drawable.ic_rp_next, "Skip to end") { skipPracticeToEnd() }, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)).apply { marginStart = ui.dp(12) })
            addView(transportTextBtn("+10s", "Forward 10 seconds") { seekPracticeBySeconds(10.0) }, LinearLayout.LayoutParams(ui.dp(46), ui.dp(34)).apply { marginStart = ui.dp(10) })
        }

        // Bottom 5 feature tiles with crisp vector icons (Voice · Ride · RS · Traffic · Reset)
        val tVoice = RidePlayerTile(ui.ctx, ui, R.drawable.ic_rp_voice, "Voice") {
            timelineVoiceOn = !timelineVoiceOn
            updateReplayVoiceRate()
            if (timelineVoiceOn && timelineSpeedFactor > 10.0) host.toast("Voice pauses above 10× playback")
            syncReplayBarVisibility()
        }
        tileVoice = tVoice
        val tRide = RidePlayerTile(ui.ctx, ui, R.drawable.ic_rp_fullscreen, "Ride") {
            timelineHideAll = !timelineHideAll
            syncReplayBarVisibility()
        }
        tileRide = tRide
        val tRs = RidePlayerTile(ui.ctx, ui, R.drawable.ic_rp_roadsense, "RS") {
            toggleReplayRoadSenseOverlay()
        }
        tileRs = tRs
        val tTraffic = RidePlayerTile(ui.ctx, ui, R.drawable.ic_rp_traffic, "Traffic") {
            toggleReplayTrafficOverlay()
        }
        tileTraffic = tTraffic
        val tReset = RidePlayerTile(ui.ctx, ui, R.drawable.ic_rp_reset, "Reset") {
            restartPractice()
        }
        tileReset = tReset
        val tilesRow = ui.hstack(6, tVoice, tRide, tRs, tTraffic, tReset, weighted = true)

        timelinePlayBtn = null
        timelineMinPlayBtn = null
        timelineCompassBtn = null
        timeline3dBtn = null
        timelineVoiceBtn = null
        timelineRoadSenseBtn = null
        timelineTrafficBtn = null

        val minStatus = ui.text("", 12f, 0xFF94A3B8.toInt(), Ui.Weight.BOLD).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        timelineMinStatus = minStatus
        timelineMinRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ui.dp(2), 0, 0)
            addView(minStatus, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            visibility = View.GONE
        }

        val body = ui.vstack(
            6,
            timeRow,
            speedLbl,
            speedRow,
            transportRow,
            tilesRow,
        ).apply {
            background = ui.rounded(0xFF0C121E.toInt(), 14, 0xFF1F2A3E.toInt())
            setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
        }
        timelineBody = body

        val exitHideAll = ui.text("⤓ Restore", 12f, 0xFFFFFFFF.toInt(), Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8))
            background = ui.pressable(0xD90F1B2E.toInt(), 20, 0xFF38BDF8.toInt())
            elevation = ui.dp(10).toFloat()
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener {
                timelineHideAll = false
                syncReplayBarVisibility()
            }
        }
        timelineExitHideAllPill = exitHideAll

        val recPill = ui.text("● REC 00:00", 11.5f, 0xFFFFFFFF.toInt(), Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6))
            background = ui.pressable(0xE6B91C1C.toInt(), 16, 0xFFFCA5A5.toInt())
            elevation = ui.dp(12).toFloat()
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { toggleShareRideRecording() }
        }
        recIndicatorPill = recPill

        practiceControls = ui.vstack(8, playerHeader, timelineMinRow!!, body).apply {
            background = ui.floatingPanel(0xF50B111E.toInt(), 20, 0xFF28354C.toInt())
            elevation = ui.dp(14).toFloat()
            setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
            visibility = View.GONE
        }
        navTopWrap = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(navBannerCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(navFlyoverPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(4)
            })
            addView(navThenPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(4)
            })
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (visibility == View.VISIBLE && (navActive || externalNavSnap != null)) {
                    rightControlsCol.post {
                        if (navActive || externalNavSnap != null) updateRightControlsTopMargin(true)
                    }
                }
            }
        }

        fasterAltText = ui.text("", 12.5f, Color.WHITE, Ui.Weight.BOLD).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        fasterAltSwitchBtn = ui.text("Switch", 11.5f, 0xFF064E3B.toInt(), Ui.Weight.BOLD).apply {
            background = ui.rounded(0xFFA7F3D0.toInt(), 10)
            setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5))
            isClickable = true
            isFocusable = true
        }
        val fasterAltCloseBtn = ui.text("✕", 12.5f, 0xFFD1FAE5.toInt(), Ui.Weight.BOLD).apply {
            setPadding(ui.dp(8), ui.dp(5), ui.dp(6), ui.dp(5))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val faster = currentFasterAlternative()
                if (faster != null) {
                    dismissedFasterAltKey = "${faster.index}:${faster.summary.durationSeconds}"
                }
                fasterAltBanner.visibility = View.GONE
                updateRightControlsTopMargin(navActive || externalNavSnap != null)
            }
        }
        fasterAltBanner = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(0xEE065F46.toInt(), 14, 0xFF34D399.toInt())
            elevation = ui.dp(5).toFloat()
            setPadding(ui.dp(12), ui.dp(7), ui.dp(8), ui.dp(7))
            visibility = View.GONE
            addView(ui.text("⚡", 14f, 0xFFFDE047.toInt(), Ui.Weight.BOLD).apply {
                setPadding(0, 0, ui.dp(8), 0)
            })
            addView(fasterAltText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = ui.dp(8)
            })
            addView(fasterAltSwitchBtn)
            addView(fasterAltCloseBtn)
        }
        fuelRiskText = ui.text("", 12f, Color.WHITE, Ui.Weight.BOLD)
        fuelRiskBanner = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(0xF0991B1B.toInt(), 14, 0xFFFCA5A5.toInt())
            elevation = ui.dp(5).toFloat()
            setPadding(ui.dp(12), ui.dp(8), ui.dp(10), ui.dp(8))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            setOnClickListener { showNearbyHelp(HelpPlace.PETROL) }
            addView(fuelRiskText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(ui.text("✕", 12.5f, 0xFFFEE2E2.toInt(), Ui.Weight.BOLD).apply {
                setPadding(ui.dp(8), ui.dp(4), ui.dp(4), ui.dp(4))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dismissedFuelRisk = fuelRiskMessage()
                    fuelRiskBanner.visibility = View.GONE
                    updateRightControlsTopMargin(navActive || externalNavSnap != null)
                }
            })
        }

        bikeBannerText = ui.text("", 12.5f, Color.WHITE, Ui.Weight.BOLD)
        bikeBanner = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(0xF0B91C1C.toInt(), 14, 0xFFFECACA.toInt())
            elevation = ui.dp(6).toFloat()
            setPadding(ui.dp(12), ui.dp(8), ui.dp(10), ui.dp(8))
            visibility = View.GONE
            addView(ui.text("\uD83D\uDEAB\uD83C\uDFCD", 20f, Color.WHITE, Ui.Weight.BOLD).apply {
                setPadding(0, 0, ui.dp(10), 0)
            })
            addView(bikeBannerText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(ui.text("✕", 12.5f, 0xFFFEE2E2.toInt(), Ui.Weight.BOLD).apply {
                setPadding(ui.dp(8), ui.dp(4), ui.dp(4), ui.dp(4))
                isClickable = true
                isFocusable = true
                setOnClickListener { hideBikeBanner() }
            })
        }

        inspectTopTitle = ui.text("", 15f, Palette.TEXT, Ui.Weight.BOLD).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        inspectTopInfo = ui.text("", 12f, Palette.MUTED).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val inspectTopClose = ui.text("✕", 13f, Palette.MUTED, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = ui.pressable(Palette.INSET, 15, Palette.BORDER)
            setOnClickListener { clearInspectedPlace() }
        }
        inspectTopNavArrow = ui.text("↗", 18f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            contentDescription = "Navigate to selected place"
            isClickable = true
            isFocusable = true
            background = ui.accentPressable(14)
            setOnClickListener { navigateToInspectedPlace(autoStartNav = false) }
        }
        inspectTopCard = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.floatingPanel(withAlpha(Palette.SHEET, 0xF8), 18, Palette.ACCENT_MID)
            elevation = ui.dp(6).toFloat()
            setPadding(ui.dp(13), ui.dp(9), ui.dp(10), ui.dp(9))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            setOnClickListener { setSheetExpanded(!sheetExpanded) }
            addView(
                ui.vstack(2, inspectTopTitle, inspectTopInfo),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = ui.dp(8)
                },
            )
            addView(inspectTopClose, LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)).apply {
                marginEnd = ui.dp(6)
            })
            addView(inspectTopNavArrow, LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)))
        }

        searchInput = EditText(ui.ctx).apply {
            hint = "Search destination or drop pin"
            setHintTextColor(Palette.MUTED)
            setTextColor(Palette.TEXT)
            ui.applyTypography(this, 15f)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null
            setPadding(ui.dp(14), ui.dp(11), ui.dp(4), ui.dp(11))
            setOnFocusChangeListener { _, hasFocus ->
                val editable = !isRouteLocked() || searchEditingWhileLocked
                if (hasFocus && isEnabled && editable && !navActive) scheduleSuggestions(text.toString().trim())
                syncBottomChrome()
            }
            setOnClickListener {
                if (isRouteLocked() && !searchEditingWhileLocked) {
                    beginEditingLockedSearch(this)
                    return@setOnClickListener
                }
                val editable = !isRouteLocked() || searchEditingWhileLocked
                if (isEnabled && editable && !navActive) scheduleSuggestions(text.toString().trim())
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO) {
                    if (!isRouteLocked() || searchEditingWhileLocked) triggerSearch()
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
                    val editable = !isRouteLocked() || searchEditingWhileLocked
                    searchClearBtn.visibility = if (editable && q.isNotEmpty()) View.VISIBLE else View.GONE
                    if (suppressSearchWatch || !editable) return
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
                searchInput.requestFocus()
                scheduleSuggestions("")
            }
        }
        pinBtn = ui.text("📍 Pin", 12f, Palette.TEXT, Ui.Weight.BOLD).apply {
            isSingleLine = true
            maxLines = 1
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
            isSingleLine = true
            maxLines = 1
            setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10))
            background = ui.accentPressable(14)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                it.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).withEndAction {
                    it.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }.start()
                if (isRouteLocked() && !searchEditingWhileLocked) clearSearchAndRoute() else triggerSearch()
            }
        }
        searchBar = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ui.dp(54)
            background = ui.themedSurface(withAlpha(Palette.SHEET, 0xF3), 22, PanelRole.INPUT, Palette.BORDER)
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
            background = ui.floatingPanel(withAlpha(Palette.SHEET, 0xF5), 16, Palette.ACCENT_MID)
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
            background = ui.floatingPanel(withAlpha(Palette.SHEET, 0xF6), 16, Palette.BORDER)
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
            background = ui.floatingPanel(withAlpha(Palette.SHEET, 0xF5), 14, Palette.WARN)
            setPadding(ui.dp(12), ui.dp(8), ui.dp(10), ui.dp(8))
            visibility = View.GONE
            addView(
                ui.text("Location needed to place your scooter on the 3D map", 12f, Palette.TEXT)
                    .apply { maxLines = 2 },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) },
            )
            addView(grantLocBtn)
        }

        val grantListenerBtn = ui.text("Enable Sync", 12f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
            background = ui.accentPressable(10)
            isClickable = true
            isFocusable = true
            setOnClickListener { host.openListenerSettings() }
        }
        listenerBanner = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.floatingPanel(withAlpha(Palette.SHEET, 0xF5), 14, Palette.WARN)
            setPadding(ui.dp(12), ui.dp(8), ui.dp(10), ui.dp(8))
            visibility = View.GONE
            addView(
                ui.text("Notification Access is off — Google Maps won't sync", 12f, Palette.TEXT)
                    .apply { maxLines = 2 },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) },
            )
            addView(grantListenerBtn)
        }

        fun compactPill(label: String, onClick: () -> Unit): TextView = ui.text(label, 12f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minimumHeight = ui.dp(38)
            setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8))
            background = ui.rounded(Palette.INSET, 12, Palette.BORDER)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        fun circleTextBtn(glyph: String, desc: String, onClick: () -> Unit): TextView = ui.text(glyph, 17f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            contentDescription = desc
            background = ui.floatingPanel(withAlpha(Palette.SHEET, 0xF2), 22, Palette.BORDER)
            elevation = ui.dp(4).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

        // Right-edge circular floating controls (never wrap vertically)
        compassBtn = CompassButtonView(ui.ctx, ui::dp).apply {
            elevation = ui.dp(4).toFloat()
            contentDescription = "Compass: toggle North-up or follow bearing (hold to calibrate)"
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleCompassMode() }
            setOnLongClickListener {
                showCompassCalibrationDialog()
                true
            }
        }

        voicePopupButtons = voiceModes.map { (modeVal, label) ->
            val btn = ui.text(label, 12f, Palette.TEXT, Ui.Weight.BOLD).apply {
                gravity = Gravity.CENTER
                isSingleLine = true
                maxLines = 1
                setPadding(ui.dp(10), ui.dp(7), ui.dp(10), ui.dp(7))
                isClickable = true
                isFocusable = true
                setOnClickListener { selectVoiceMode(modeVal, closePopup = true) }
            }
            modeVal to btn
        }
        voicePopupStrip = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.floatingPanel(withAlpha(Palette.SHEET, 0xF5), 22, Palette.BORDER)
            elevation = ui.dp(5).toFloat()
            setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
            visibility = View.GONE
            voicePopupButtons.forEachIndexed { idx, (_, btn) ->
                addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) marginStart = ui.dp(4)
                })
            }
        }
        voiceCircleBtn = circleTextBtn("🔊", "Voice guidance mode") {
            voicePopupOpen = !voicePopupOpen
            updateControlPills()
        }
        val voiceFloatingRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(voicePopupStrip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(8)
            })
            addView(voiceCircleBtn, LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)))
        }

        satelliteCircleBtn = LayersButtonView(ui.ctx, ui::dp).apply {
            elevation = ui.dp(4).toFloat()
            contentDescription = "Map layers and view mode"
            isClickable = true
            isFocusable = true
            setOnClickListener {
                layerPopupOpen = !layerPopupOpen
                if (layerPopupOpen) {
                    voicePopupOpen = false
                    mapPanel.refresh()
                    layerPopupScroll.scrollTo(0, 0)
                }
                updateControlPills()
            }
        }
        flyover3dBtn = TextView(ui.ctx).apply {
            text = "3D"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = ui.floatingPanel(withAlpha(Palette.SHEET, 0xF2), 20, Palette.BORDER)
            setTextColor(Palette.TEXT)
            elevation = ui.dp(4).toFloat()
            contentDescription = "Toggle 3D flyover viaducts"
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleFlyover3d() }
        }
        flyover3dLoaderText = ui.text("Downloading 3D…", 11f, Color.WHITE, Ui.Weight.BOLD).apply {
            isSingleLine = true
        }
        flyover3dProgressBar = android.widget.ProgressBar(ui.ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = false
            progressTintList = android.content.res.ColorStateList.valueOf(0xFF4ADE80.toInt())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x44FFFFFF)
        }
        flyover3dLoader = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(0xEE0F172A.toInt(), 14, 0xFF34D399.toInt())
            elevation = ui.dp(5).toFloat()
            setPadding(ui.dp(10), ui.dp(7), ui.dp(10), ui.dp(7))
            minimumWidth = ui.dp(170)
            visibility = View.GONE
            addView(flyover3dLoaderText)
            addView(flyover3dProgressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(6)).apply {
                topMargin = ui.dp(5)
            })
        }
        val ytIcon = MusicControl.YtMusicIconView(ui.ctx, ui::dp, 24)
        musicCircleBtn = FrameLayout(ui.ctx).apply {
            background = ui.floatingPanel(withAlpha(Palette.SHEET, 0xF2), 20, Palette.BORDER)
            elevation = ui.dp(4).toFloat()
            contentDescription = "YouTube Music controls (hold to open YT Music)"
            isClickable = true
            isFocusable = true
            addView(ytIcon, FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER))
            setOnClickListener { onMusicCircleClick() }
            setOnLongClickListener {
                MusicControl.openYtMusicApp(host)
                true
            }
        }
        locateMeBtn = LocateMeButtonView(ui.ctx, ui::dp).apply {
            elevation = ui.dp(4).toFloat()
            contentDescription = "Your location · Relocate me"
            isClickable = true
            isFocusable = true
            setOnClickListener { relocateToMyLocation() }
        }

        mapPanel = MapSettingsPanel(ui, prefs, changed = { key ->
            when (key) {
                "provider" -> {
                    val provider = prefs.mapProvider
                    if (showingCoverage) toggleCoverage()
                    selectMapProvider(provider)
                }
                "coverage" -> {
                    prefs.coverageRequested = false
                    layerPopupOpen = false
                    toggleCoverage()
                }
                "tilt" -> toggle3d()
                "3d", "auto", "style" -> {
                    automaticFallback = needsFallback()
                    readMapPreferences()
                    applyMapProvider(fitOffline = showingCoverage)
                    syncMapPreferences()
                }
                "vehicles" -> jsEval("window.setMapVehicles(${prefs.showMapVehicles});")
                "traffic" -> {
                    trafficOn = prefs.liveTraffic
                    jsEval("setTraffic($trafficOn);")
                    if (mapLibreOn) syncMapLibreOverlays()
                }
            }
            updateControlPills()
        }, manage = { openMapManager(false) }, minimal = {
            layerPopupOpen = false
            updateControlPills()
            confirmMinimalModeWarning()
        }, close = {
            layerPopupOpen = false
            updateControlPills()
        }, coverageVisible = { showingCoverage })
        layerPopupCard = ui.vstack(8, mapPanel.view,
            ui.button("Test ride", Ui.Btn.SECONDARY, 46) { startPractice() }
        ).apply {
            background = ui.floatingPanel(withAlpha(Palette.SHEET, 0xFC), 18, Palette.BORDER)
            setPadding(ui.dp(16),ui.dp(10),ui.dp(16),ui.dp(16))
        }

        rightControlsCol = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(Emergency.button(host) { showNearbyHelp() }.apply {
                val red = 0xffe45258.toInt()
                background = ui.pressable(Palette.INSET, 24, red)
                setTextColor(red)
                contentDescription = "Nearby emergency services"
            }, LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)).apply { bottomMargin = ui.dp(8) })
            addView(compassBtn, LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)).apply { bottomMargin = ui.dp(8) })
            addView(voiceFloatingRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
            addView(satelliteCircleBtn, LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)).apply { bottomMargin = ui.dp(8) })
            addView(musicCircleBtn, LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)).apply { bottomMargin = ui.dp(8) })
            addView(LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                addView(flyover3dLoader, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = ui.dp(8)
                })
                addView(flyover3dBtn, LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
            addView(locateMeBtn, LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)))
        }

        // Bottom-left speedometer circle (visible during active nav & Test Ride) + Re-centre pill
        val speedGauge = SpeedArcGaugeView(ui.ctx, ui::dp)
        navSpeedGauge = speedGauge
        navSpeedNum = TextView(ui.ctx).apply {
            typeface = DashFonts.numbers
            textSize = 17f
            setTextColor(Palette.TEXT)
            gravity = Gravity.CENTER
            text = "--"
            visibility = View.GONE
        }
        navSpeedBubble = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            elevation = ui.dp(6).toFloat()
            visibility = View.GONE
            addView(speedGauge, LinearLayout.LayoutParams(ui.dp(62), ui.dp(62)))
            addView(navSpeedNum)
        }
        recenterPill = ui.text("⌖ Re-centre", 14f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            minimumHeight = ui.dp(48)
            setPadding(ui.dp(16), 0, ui.dp(16), 0)
            contentDescription = "Re-centre map on scooter"
            background = ui.pressable(withAlpha(Palette.SHEET, 0xAE), 20, Palette.BORDER)
            elevation = ui.dp(5).toFloat()
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { centerOnScooter() }
        }
        ridingViewPill = ui.text(if (prefs.ridingView) "Exit Ride" else "Ride", 12f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            minimumHeight = ui.dp(40)
            setPadding(ui.dp(13), 0, ui.dp(13), 0)
            contentDescription = "Toggle simplified Riding view"
            background = ui.pressable(withAlpha(Palette.SHEET, 0xD8), 20, Palette.BORDER)
            elevation = ui.dp(4).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (prefs.ridingView) {
                    prefs.ridingView = false
                    host.toast("Full map view restored")
                    refresh3dHud()
                    syncBottomChrome()
                } else if (prefs.ridingRememberChoice) {
                    prefs.ridingView = true
                    host.toast("Riding view on · long-press Exit Ride to customize")
                    refresh3dHud()
                    syncBottomChrome()
                } else {
                    showRidingViewOptionsDialog()
                }
            }
            setOnLongClickListener {
                showRidingViewOptionsDialog()
                true
            }
        }
        trafficFreshnessPill = ui.text("", 11f, Palette.MUTED, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
            background = ui.rounded(withAlpha(Palette.SHEET, 0xCC), 16, Palette.BORDER)
            visibility = View.GONE
        }
        saveEntrancePill = ui.text("⊕ Entrance", 11.5f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            setPadding(ui.dp(11), ui.dp(7), ui.dp(11), ui.dp(7))
            background = ui.pressable(withAlpha(Palette.SHEET, 0xDC), 18, Palette.BORDER)
            isClickable = true
            isFocusable = true
            setOnClickListener { showSaveEntranceDialog() }
        }
        markParkedPill = ui.text("🅿 Parked", 11.5f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            setPadding(ui.dp(11), ui.dp(7), ui.dp(11), ui.dp(7))
            background = ui.pressable(withAlpha(Palette.SHEET, 0xDC), 18, Palette.BORDER)
            isClickable = true
            isFocusable = true
            setOnClickListener { showMarkParkedDialog() }
        }
        compassCalPill = ui.text("⚠ Compass ∞", 11.5f, Palette.WARN, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            setPadding(ui.dp(11), ui.dp(7), ui.dp(11), ui.dp(7))
            background = ui.pressable(withAlpha(Palette.SHEET, 0xF5), 20, Palette.WARN_BORDER)
            elevation = ui.dp(5).toFloat()
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { showCompassCalibrationDialog() }
        }
        val recenterRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(navSpeedBubble, LinearLayout.LayoutParams(ui.dp(64), ui.dp(64)).apply { marginEnd = ui.dp(8) })
            addView(recenterPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(8) })
            addView(ridingViewPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(6) })
            addView(trafficFreshnessPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(6) })
            addView(saveEntrancePill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(6) })
            addView(markParkedPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(6) })
            addView(compassCalPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        externalMapsBtn = compactPill("📍 Open Maps ↗") { openExternalTurnByTurn() }
        modeTabBar = TravelModeTabBar(ui) { mVal -> selectTravelMode(mVal) }
        routeForkBtn = RouteForkButtonView(ui.ctx, ui::dp).apply {
            contentDescription = "Choose alternate route"
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { showRouteOptionsDialog() }
        }
        destThumbView = ImageView(ui.ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            contentDescription = "Destination preview"
            isClickable = true
            isFocusable = true
            clipRoundedView(this, ui.dp(12).toFloat())
            setOnClickListener { setSheetExpanded(!sheetExpanded) }
        }
        destPhotoCountText = ui.text("", 11f, Palette.MUTED, Ui.Weight.BOLD)
        destPhotoGalleryRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val destPhotoGalleryScroll = HorizontalScrollView(ui.ctx).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(destPhotoGalleryRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        destPhotoGalleryWrap = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(destPhotoCountText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(5)
            })
            addView(destPhotoGalleryScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        speedChip = ui.text("0 km/h", 12f, Palette.TEXT, Ui.Weight.BOLD).apply {
            isSingleLine = true
            maxLines = 1
            background = ui.rounded(Palette.INSET, 10, Palette.BORDER)
            setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5))
        }
        etaTitle = ui.text("Ready on Access 125", 16f, Palette.TEXT, Ui.Weight.BOLD).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        peekSubText = ui.text("Search destination or drop 📍 Pin", 12f, Palette.MUTED).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        trafficSummaryPill = ui.text("", 10.5f, Palette.TEXT, Ui.Weight.BOLD).apply {
            isSingleLine = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(ui.dp(7), ui.dp(2), ui.dp(7), ui.dp(2))
            visibility = View.GONE
        }
        metaText = ui.text("Search a destination or drop a pin on the 3D map", 12f, Palette.MUTED).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        fixKeyBtn = ui.text("Edit Key", 12f, Palette.TEXT, Ui.Weight.BOLD).apply {
            isSingleLine = true
            maxLines = 1
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
            background = ui.pressable(Palette.INSET, 10, Palette.BORDER)
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { askApiKeyDialog() }
        }
        navCloseLeftBtn = ui.text("✕", 16f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            contentDescription = "Exit navigation"
            background = ui.pressable(Palette.INSET, 21, Palette.BORDER)
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { onClearOrStopTapped() }
        }
        clearBtn = ui.text("✕", 14f, Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            contentDescription = "Stop or clear navigation"
            background = ui.pressable(Palette.INSET, 18, Palette.BORDER)
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { onClearOrStopTapped() }
        }
        dashNavBtn = ui.text("Open Maps", 12f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            minimumHeight = ui.dp(38)
            setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8))
            background = ui.accentPressable(14)
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleInAppNavigation() }
        }

        // Bottom sheet handle + sleek peek bar + Google-Maps-style Mode tabs + blinking E20 fuel bar
        sheetHandleBar = View(ui.ctx).apply {
            background = ui.rounded(withAlpha(Palette.MUTED, 0x66), 2)
        }
        val sheetHandleWrap = FrameLayout(ui.ctx).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Expand or collapse map details"
            setPadding(0, ui.dp(5), 0, ui.dp(4))
            addView(sheetHandleBar, FrameLayout.LayoutParams(ui.dp(36), ui.dp(4), Gravity.CENTER))
            setOnClickListener { setSheetExpanded(!sheetExpanded) }
        }

        val peekSummaryBox = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            addView(etaTitle)
            addView(peekSubText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(2)
            })
            addView(trafficSummaryPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(4)
            })
            setOnClickListener { setSheetExpanded(!sheetExpanded) }
        }
        val sheetPeekRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ui.dp(46)
            addView(navCloseLeftBtn, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)).apply {
                marginEnd = ui.dp(10)
            })
            addView(destThumbView, LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)).apply {
                marginEnd = ui.dp(10)
            })
            addView(peekSummaryBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = ui.dp(8)
            })
            addView(routeForkBtn, LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)).apply {
                marginEnd = ui.dp(6)
            })
            addView(clearBtn, LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)).apply {
                marginEnd = ui.dp(6)
            })
            addView(dashNavBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.dp(38)))
        }

        fuelPlanText = ui.text("", 11.5f, Palette.TEXT_SOFT, Ui.Weight.BOLD)
        fuelEstimateToggleBtn = ui.text("Fuel estimate: ON", 10.5f, Palette.ACCENT_SOFT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            setPadding(ui.dp(9), ui.dp(5), ui.dp(9), ui.dp(5))
            background = ui.rounded(Palette.SURFACE, 10, Palette.BORDER)
            isClickable = true
            isFocusable = true
            contentDescription = "Show or hide fuel estimate markers on map"
            setOnClickListener {
                fuelEstimateVisible = !fuelEstimateVisible
                text = if (fuelEstimateVisible) "Fuel estimate: ON" else "Fuel estimate: OFF"
                pushFuelMarkersToJs()
            }
        }
        fuelGaugeView = RouteFuelGaugeView(ui.ctx, ui::dp)
        fuelSummaryBox = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.rounded(Palette.INSET, 12, Palette.BORDER)
            setPadding(ui.dp(10), ui.dp(7), ui.dp(10), ui.dp(7))
            visibility = View.GONE
            addView(LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(fuelPlanText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(fuelEstimateToggleBtn)
            })
            addView(fuelGaugeView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(24)).apply {
                topMargin = ui.dp(8)
            })
            addView(ui.text("Set / edit petrol rate", 11f, Palette.ACCENT_SOFT, Ui.Weight.BOLD).apply {
                setPadding(0, ui.dp(7), 0, 0)
                isClickable = true
                isFocusable = true
                setOnClickListener { showManualE20RateDialog() }
            })
        }

        val drawerDivider = View(ui.ctx).apply {
            setBackgroundColor(Palette.BORDER)
        }
        val drawerBottomActions = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(speedChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(8)
            })
            addView(fixKeyBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(8)
            })
            addView(externalMapsBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        sheetDrawerContent = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (sheetExpanded) View.VISIBLE else View.GONE
            addView(drawerDivider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(1)).apply {
                topMargin = ui.dp(8)
                bottomMargin = ui.dp(8)
            })
            addView(destPhotoGalleryWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(8)
            })
            addView(metaText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(drawerBottomActions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(8)
            })
        }

        bottomSheet = SheetContainerLayout(
            ui.ctx,
            isExpanded = { sheetExpanded },
            onSetExpanded = { expanded -> setSheetExpanded(expanded) },
        ).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.floatingPanel(withAlpha(Palette.SHEET, 0xF7), 20, Palette.BORDER)
            elevation = ui.dp(8).toFloat()
            setPadding(ui.dp(14), ui.dp(2), ui.dp(14), ui.dp(10))
            addView(sheetHandleWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(sheetPeekRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(modeTabBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(4)
            })
            addView(fuelSummaryBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(6)
            })
            addView(sheetDrawerContent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        topStack = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(12), ui.dp(12), ui.dp(12), 0)
            addView(navTopWrap)
            addView(fasterAltBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(6)
            })
            addView(fuelRiskBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(6)
            })
            addView(bikeBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(6)
            })
            addView(searchBar)
            addView(inspectTopCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(6)
            })
            addView(pinBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(6)
            })
            addView(suggestionsCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(6)
            })
            addView(permissionBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(8)
            })
            addView(listenerBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(8)
            })
        }
        bottomStack = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(mapStatusChip, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.END
                bottomMargin = ui.dp(6)
            })
            addView(recenterRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(8)
            })
            addView(musicStrip.view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(8)
            })
            addView(bottomSheet, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        api3dContainer.addView(offlineView, FrameLayout.LayoutParams(-1, -1))
        topStack.addView(searchLayersButton, LinearLayout.LayoutParams(ui.dp(68), ui.dp(40)).apply {
            gravity = Gravity.END
        })
        api3dContainer.addView(pinOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        topStack.elevation = ui.dp(24).toFloat()
        topStack.bringToFront()
        api3dContainer.addView(topStack, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        rightControlsCol.elevation = ui.dp(4).toFloat()
        api3dContainer.addView(rightControlsCol, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.TOP).apply {
            topMargin = ui.dp(84)
            marginEnd = ui.dp(12)
        })
        layerPopupScroll.addView(layerPopupCard)
        layerPopupScroll.elevation = ui.dp(32).toFloat()
        layerPopupScroll.isVerticalScrollBarEnabled = true
        api3dContainer.addView(layerPopupScroll, FrameLayout.LayoutParams(
            minOf(ui.dp(400), host.resources.displayMetrics.widthPixels - ui.dp(20)),
            ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        ).apply {
            topMargin = ui.dp(8)
            bottomMargin = ui.dp(8)
        })
        api3dContainer.addView(bottomStack, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(ui.dp(8), 0, ui.dp(8), ui.dp(8))
        })
        api3dContainer.addView(practiceControls, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(ui.dp(10), 0, ui.dp(10), ui.dp(10))
        })
        timelineExitHideAllPill?.let { pill ->
            api3dContainer.addView(pill, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = ui.dp(14)
            })
        }
        recIndicatorPill?.let { pill ->
            api3dContainer.addView(pill, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = ui.dp(10)
            })
        }

        rootContainer.addView(minimalPage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        rootContainer.addView(api3dContainer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        viewsReady = true
        runCatching { mapConnectivityManager?.registerDefaultNetworkCallback(mapNetCallback) }
        restoreSavedNavSession()
        if (showFullMap()) {
            mode = Mode.API_3D
            minimalPage.visibility = View.GONE
            api3dContainer.visibility = View.VISIBLE
            promptedThisSession = true
        }
        rootContainer.isFocusableInTouchMode = true
        rootContainer.requestFocus()
        view = rootContainer
    }

    private fun minStat(title: String, valueView: TextView): LinearLayout =
        ui.vstack(2, ui.caption(title).apply { gravity = Gravity.CENTER }, valueView.apply { gravity = Gravity.CENTER }).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = ui.rounded(Palette.INSET, 14, Palette.BORDER)
            setPadding(ui.dp(6), ui.dp(10), ui.dp(6), ui.dp(10))
        }

    override fun onShow() {
        screenVisible = true
        if (prefs.coverageRequested) {
            rememberCoverageCamera()
            showingCoverage = true
            prefs.coverageRequested = false
        }
        val offline = !OfflineRouteCache.isNetworkAvailable(host)
        if (wasMapOffline && !offline && !showingCoverage && prefs.mapProvider == MapProvider.OFFLINE) {
            prefs.mapProvider = prefs.onlineProvider
        }
        wasMapOffline = offline
        automaticFallback = needsFallback()
        readMapPreferences()
        if (!showFullMap() && mode == Mode.API_3D) switchToMinimal()
        NavRepository.setAppForeground(true)
        NavRepository.addListener(navListener)
        NavRepository.addExternalListener(externalNavListener)
        DashService.addStateListener(dashListener)
        FuelStore.addListener(dashListener)
        Parking.addListener(parkingListener)
        Parking.retryName(host)
        MusicControl.startListening(host, musicStrip.listener)
        MusicControl.startListening(host, minMusicStrip.listener)
        MapsNavListener.refreshActive(host)
        voice.mode = prefs.voiceMode
        if (showFullMap() && mode != Mode.API_3D) {
            mode = Mode.API_3D
            minimalPage.visibility = View.GONE
            api3dContainer.visibility = View.VISIBLE
        }
        if (navActive && NavRepository.shouldYieldInAppToExternal()) {
            yieldInAppToExternalNav(NavRepository.latestExternal ?: NavRepository.current)
        } else if (!navActive) {
            val ext = NavRepository.latestExternal ?: NavRepository.current?.takeIf { it.fromExternalGoogleMaps }
            syncWithExternalNav(ext, fromShow = true)
        }
        refreshMinimal()
        startArrivalPoll()
        if (mode == Mode.API_3D) {
            if (!hasApiKey && !showingCoverage && !automaticFallback && prefs.mapProvider == MapProvider.GOOGLE) {
                mode = Mode.MINIMAL
                api3dContainer.visibility = View.GONE
                minimalPage.visibility = View.VISIBLE
                return
            }
            applyMapProvider(fitOffline = showingCoverage)
            syncMapPreferences()
            resume3dMap()
            if (navActive) {
                NavRepository.beginInAppSession(destLabel)
                updateInAppGuidance()
            }
        } else if (!promptedThisSession && quotaDialog?.isShowing != true) {
            promptedThisSession = true
            askQuotaDialog()
        }
    }

    override fun onHide() {
        ThemeDecor.setRiding(false)
        screenVisible = false
        hideSuggestions()
        hideMinimalSuggestions()
        stopPractice()
        stopArrivalPoll()
        calDialog?.dismiss()
        NavRepository.setAppForeground(false)
        NavRepository.removeListener(navListener)
        NavRepository.removeExternalListener(externalNavListener)
        DashService.removeStateListener(dashListener)
        FuelStore.removeListener(dashListener)
        Parking.removeListener(parkingListener)
        MusicControl.stopListening(musicStrip.listener)
        MusicControl.stopListening(minMusicStrip.listener)
        cancelGmapsDestPrompt()
        quotaDialog?.dismiss()
        quotaDialog = null
        saveActiveNavState()
        pause3dMap()
    }

    fun onDestroyMap() {
        stopPractice()
        stopArrivalPoll()
        cancelGmapsDestPrompt()
        suggestGen++
        minSuggestGen++
        suggestRunnable?.let { uiHandler.removeCallbacks(it) }
        minSuggestRunnable?.let { uiHandler.removeCallbacks(it) }
        suggestionExecutor.shutdownNow()
        jsSuggestionRequests.values.forEach { it.complete("[]") }
        jsSuggestionRequests.clear()
        saveActiveNavState()
        voice.shutdown()
        if (!navActive || !prefs.mapsView3d) {
            NavRepository.clearInApp()
            navActive = false
        }
        externalNavSnap = null
        stopLocationUpdates()
        stopCompassUpdates()
        uiHandler.removeCallbacks(networkChanged)
        runCatching { mapConnectivityManager?.unregisterNetworkCallback(mapNetCallback) }
        quotaDialog?.dismiss()
        webView?.destroy()
        webView = null
        mapReady = false
        mapLibreWebView?.destroy()
        mapLibreWebView = null
        mapLibreReady = false
        mapLibreOn = false
    }

    fun clearRouteIfOpen(): Boolean {
        if (practiceRide != null || timelinePreparing || pendingTimelineReplay != null) {
            stopPractice(resumeNavigation = true)
            return true
        }
        if (layerPopupOpen || voicePopupOpen) {
            layerPopupOpen = false
            voicePopupOpen = false
            updateControlPills()
            return true
        }
        if (mode == Mode.API_3D && (searchEditingWhileLocked || suggestionsCard.visibility == View.VISIBLE || searchInput.hasFocus())) {
            searchEditingWhileLocked = false
            searchInput.clearFocus()
            hideSuggestions()
            hideKeyboard()
            updateSearchBarsState()
            refresh3dHud()
            return true
        }
        if (mode == Mode.API_3D && navActive) {
            host.navigateBackTabOrHome()
            host.toast("3D Navigation active · Tap Maps tab to return")
            return true
        }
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
        val over = prefs.isMapsManualLimitReached() || prefs.allMapsKeysExhaustedToday()
        val hasExhausted = prefs.exhaustedKeysToday().isNotEmpty()
        val totalKeys = prefs.mapsApiKeys.size
        val activeIdx = (prefs.mapsApiKeys.indexOf(apiKey).takeIf { it >= 0 } ?: 0) + 1
        val quotaLine = if (limit <= 0) "Today's local count: $used uses · Failover ONLY on server HTTP 429" else "Today's count: $used / ${limit * totalKeys.coerceAtLeast(1)} ($totalKeys key(s))"
        val keyHint = if (!hasApiKey) "\n\n(No Google Maps API key set on this device yet — add key(s) in Settings › Dash or tap Add Key.)" else "\nActive key: #$activeIdx/$totalKeys (${ApiKeyPool.maskKey(apiKey)})"
        val msg = buildString {
            append("Loading the Full 3D Rider Map uses Google Maps API.\n\n")
            append("$quotaLine\n")
            append("• Free Demo Key quota: 100 free requests/day per supported API (resets daily, zero billing)\n")
            append("• Minimal HUD: Direct 0-API OSRM directions or Maps notification sync\n")
            append("• Full 3D API Map: Switches keys ONLY when Google returns server HTTP 429")
            if (over) append("\n\nHTTP 429 / manual cap reached. Tap \"Reset 429 Status\" if you want to re-test keys, or stay in Minimal HUD.")
            append(keyHint)
        }
        val b = ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle(if (over) "429 Limit Reached (${prefs.mapsQuotaBadge()})" else "Maps View · Multi-Key Guard")
            .setMessage(msg)
            .setPositiveButton("Minimal HUD (0 API)") { _, _ -> switchToMinimal() }
            .setNeutralButton(if (hasExhausted) "Reset 429 Status" else if (hasApiKey) "Add Key / Limit" else "Add API Key") { _, _ ->
                if (hasExhausted) {
                    prefs.resetExhaustedKeysToday()
                    resetWebView()
                    refreshMinimal()
                    refresh3dHud()
                    host.toast("Cleared 429 key flags — keys ready")
                    askQuotaDialog()
                } else {
                    askApiKeyDialog()
                }
            }
        if (hasApiKey) {
            b.setNegativeButton(if (over) "Use 3D Anyway" else "Use 3D API Map") { _, _ -> enter3dMode() }
        }
        quotaDialog = b.show()
    }

    private fun confirmAndEnter3dMode() {
        if (!hasApiKey) {
            ThemeDialogBuilder(host, host.dialogTheme)
                .setTitle("Google Maps 3D Setup")
                .setMessage(
                    "Paste one or more personal Google Maps API keys on this device to unlock 3D Map & auto-switch on 429 limits.\n\n" +
                        "Keys stay strictly inside your phone (never baked into APKs or backups).",
                )
                .setPositiveButton("Add API Key(s)") { _, _ -> askApiKeyDialog() }
                .setNeutralButton("Stay Minimal", null)
                .setNegativeButton("Open Google Maps") { _, _ -> host.launchExternalGoogleMaps() }
                .show()
            return
        }
        askQuotaDialog()
    }

    private fun askApiKeyDialog() {
        val totalKeys = prefs.mapsApiKeys.size
        val input = EditText(ui.ctx).apply {
            hint = "Add AIza... key(s), one per line"
            setSingleLine(false)
            maxLines = 3
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
        }
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Google Maps API Pool ($totalKeys key(s))")
            .setMessage("Add another key for automatic 429/quota failover, or manage full list in Settings › Dash.")
            .setView(input)
            .setPositiveButton("Add Key(s)") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isNotEmpty()) {
                    val added = prefs.addMapsApiKeys(raw)
                    resetWebView()
                    refreshMinimal()
                    refresh3dHud()
                    host.toast(if (added > 0) "Added $added key(s) · Pool: ${prefs.mapsApiKeys.size}" else "Key already saved")
                    if (hasApiKey) askQuotaDialog()
                }
            }
            .setNeutralButton("Daily Limit (${if (prefs.mapsDailyLimit == 0) "429 Auto" else prefs.mapsDailyLimit})") { _, _ ->
                askDailyLimitDialog()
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
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Manual Daily Limit (Optional)")
            .setMessage("Per-key soft limit/day. Set 0 to disable manual cap and auto-switch keys only on server 429 / quota errors (today: ${prefs.mapsQuotaBadge()}).")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                input.text.toString().toIntOrNull()?.let { prefs.mapsDailyLimit = it }
                refreshMinimal()
                refresh3dHud()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun recordMapsApiUseWithRotation(): Int {
        val used = prefs.recordMapsApiUse()
        val perKeyLimit = prefs.mapsDailyLimit
        if (perKeyLimit > 0 && prefs.mapsApiKeys.size > 1 && used % perKeyLimit == 0) {
            val active = apiKey
            if (active.isNotEmpty()) {
                rotateKeyAndNotify(active, "Daily cap ($perKeyLimit)")
            }
        }
        return used
    }

    private fun rotateKeyAndNotify(failedKey: String, reason: String): String? {
        val res = prefs.rotateMapsKeyOnExhaustion(failedKey)
        host.runOnUiThread {
            if (!res.allExhausted && res.nextKey != null) {
                host.toast("$reason · Switched to API Key #${res.nextIndex + 1}/${prefs.mapsApiKeys.size} (${ApiKeyPool.maskKey(res.nextKey)})")
                if (mode == Mode.API_3D && loadedWithKey == failedKey) {
                    loadedWithKey = ""
                    mapAuthError = false
                    routeStatusNote = null
                    resetWebView()
                    ensureWebMapCreated()
                }
                refreshMinimal()
                refresh3dHud()
            } else {
                host.toast("$reason · All ${prefs.mapsApiKeys.size} API key(s) exhausted for today")
            }
        }
        return if (!res.allExhausted) res.nextKey else null
    }

    private fun switchToMinimal() {
        stopPractice()
        prefs.mapsView3d = false
        mode = Mode.MINIMAL
        pause3dMap()
        api3dContainer.visibility = View.GONE
        minimalPage.visibility = View.VISIBLE
        refreshMinimal()
    }

    private fun enter3dMode() {
        if (!hasApiKey && !showingCoverage && !automaticFallback && prefs.mapProvider == MapProvider.GOOGLE) return
        prefs.mapsView3d = true
        prefs.minimalExplicit=false
        promptedThisSession = true
        mode = Mode.API_3D
        minimalPage.visibility = View.GONE
        api3dContainer.visibility = View.VISIBLE
        val createdFresh = webView == null && prefs.mapProvider == MapProvider.GOOGLE
        applyMapProvider(fitOffline = showingCoverage)
        resume3dMap()
        refresh3dHud()
        if (createdFresh) {
            host.toast("3D API Map · Quota ${prefs.mapsQuotaBadge()}")
        }
    }

    // ---- WebView Vector 3D Map (Google Maps JS API + Native GPS Bridge) ----

    private fun ensureWebMapCreated() {
        if (offlineMode) return
        val currentKey = apiKey
        if (currentKey.isEmpty()) return
        val scheme = if (mapLibreTheme == "light") "LIGHT" else "DARK"
        if (webView != null && loadedWithKey == currentKey && scheme == googleScheme) return
        googleScheme = scheme
        if (webView != null) {
            apiUseCountedForWebView = false
            resetWebView()
        }
        if (!apiUseCountedForWebView) {
            apiUseCountedForWebView = true
            recordMapsApiUseWithRotation()
        }
        loadedWithKey = currentKey
        seedInitialLocation()
        val initLat = currentPos?.latitude ?: 19.0760
        val initLng = currentPos?.longitude ?: 72.8777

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
                        val isReal429 = text.contains("429") ||
                            text.contains("OverQuotaMapError", ignoreCase = true) ||
                            text.contains("RESOURCE_EXHAUSTED", ignoreCase = true)
                        if (isReal429) {
                            val nextKey = rotateKeyAndNotify(loadedWithKey.ifEmpty { apiKey }, "Server HTTP 429 (Maps JS OverQuota)")
                            if (nextKey != null) return true
                        }
                        val legacyPlacesFailure = text.contains("LegacyApiNotActivatedMapError")
                        val authFailure = legacyPlacesFailure || listOf("BillingNotEnabledMapError", "RefererNotAllowedMapError", "InvalidKeyMapError", "MissingKeyMapError", "ExpiredKeyMapError", "ApiNotActivatedMapError", "ApiTargetBlockedMapError", "ApiProjectMapError").any { text.contains(it) }
                        if (authFailure) {
                            val friendly = parseGoogleMapsConsoleError(text)
                            host.runOnUiThread {
                                mapAuthError = !legacyPlacesFailure
                                routeStatusNote = if (legacyPlacesFailure) "Places search warning" else "3D map setup issue"
                                showMapIssueDialog(friendly, critical = !legacyPlacesFailure)
                                refresh3dHud()
                            }
                        } else {
                            AppLog.d("Maps", "Non-auth Google Maps console message: ${text.take(180)}")
                        }
                    }
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                    val u = request?.url?.toString().orEmpty()
                    if (FlyoverPackStore.isVirtualPackUrl(u)) {
                        val file = FlyoverPackStore.packFile(host)
                        return if (file.exists() && file.length() > 1024L) {
                            AppLog.d("Flyover3D", "WebView intercept OK: serving ${file.length()} B from ${file.absolutePath}")
                            android.webkit.WebResourceResponse(
                                "application/json",
                                "UTF-8",
                                200,
                                "OK",
                                mapOf("Cache-Control" to "no-store"),
                                java.io.FileInputStream(file),
                            )
                        } else {
                            AppLog.d("Flyover3D", "WebView intercept 404: pack file missing (${file.absolutePath})")
                            android.webkit.WebResourceResponse(
                                "application/json",
                                "UTF-8",
                                404,
                                "Not Found",
                                mapOf("Cache-Control" to "no-store"),
                                java.io.ByteArrayInputStream("{\"decks\":[]}".toByteArray(Charsets.UTF_8)),
                            )
                        }
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val u = request?.url?.toString().orEmpty()
                    if (u.startsWith("https://localhost")) return false
                    return true
                }

                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    AppLog.d("Maps", "3D map renderer exited; crashed=${detail?.didCrash()}")
                    host.runOnUiThread {
                        if (webView === view) {
                            api3dContainer.removeView(view)
                            runCatching { view?.destroy() }
                            webView = null
                            mapReady = false
                            if (screenVisible && mode == Mode.API_3D && hasApiKey) {
                                routeStatusNote = "3D map restarting…"
                                refresh3dHud()
                                uiHandler.postDelayed({
                                    if (screenVisible && mode == Mode.API_3D && webView == null) {
                                        ensureWebMapCreated()
                                        resume3dMap()
                                    }
                                }, 700L)
                            } else {
                                routeStatusNote = "3D map paused after renderer restart"
                                refresh3dHud()
                            }
                        }
                    }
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
        fun onJsSearchSuggestions(requestId: Int, payload: String) {
            if (payload.length <= 65_536) jsSuggestionRequests.remove(requestId)?.complete(payload)
        }

        @JavascriptInterface
        fun onMapReady() {
            host.runOnUiThread {
                mapReady = true
                restoreCamera()
                val isNav = navActive || externalNavSnap != null
                updateScooterOnMap(animate = true)
                if (activeRoutePoints.size >= 2 && destPos != null) {
                    pushRouteToJs(activeRoutePoints, destPos!!, destLabel ?: "Destination", fitCamera = !isNav)
                }
                destPos?.let { dest ->
                    refreshDestPhotos(dest, destPlaceId, destPhotoNames, destLabel)
                }
                jsEval("setTilt(${if (is3dTilt) (if (isNav) 56 else 48) else 0}); setTraffic($trafficOn); setSatellite($satelliteOn); setTravelMode(${prefs.travelMode}); setNavCameraMode($isNav); setPinMode($pinDropMode);")
                if (practiceRide != null) {
                    jsEval("setPracticeMode(true, false);")
                    updateScooterOnMap(animate = false)
                }
                pendingTimelineReplay?.let { request ->
                    pendingTimelineReplay = null
                    startTimelineReplay(request.label, request.points, request.events, request.jerks, request.header, request.paths)
                }
                drawHelpPins(fit = fitHelpPinsWhenReady && practiceRide == null)
                fitHelpPinsWhenReady = false
                bundledPackPushedToJs = false
                val packStatus = FlyoverPackStore.localStatus(host)
                AppLog.d("Flyover3D", "onMapReady: localPack ready=${packStatus.ready} count=${packStatus.count} bytes=${packStatus.sizeBytes} region=${packStatus.region}")
                if (packStatus.ready) {
                    bundledPackPushedToJs = true
                    jsEval("if (window.loadFlyoverPack) window.loadFlyoverPack();")
                }
                pushLiveFlyovers()
                trafficRoadViewport = null
                jsEval("window.setTrafficMapVisible(${screenVisible && !mapLibreOn}); window.setFlyover3dEnabled($flyover3dOn); window.requestFlyoverViewport();")
            }
        }

        @JavascriptInterface
        fun onPracticeTap(lat: Double, lng: Double) {
            if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) return
            host.runOnUiThread {
                practiceRide?.route?.nearest(RouteNavigator.LatLngPoint(lat, lng))?.let { seekPracticeToMeters(it.metres) }
            }
        }

        @JavascriptInterface
        fun onPracticeTick(metres: Double) {
            if (!metres.isFinite()) return
            host.runOnUiThread { practiceRide?.route?.at(metres)?.let { seekPracticeToMeters(it.metres) } }
        }

        @JavascriptInterface
        fun onHelpPin(index: Int) {
            host.runOnUiThread {
                val item = helpPins.getOrNull(index) ?: return@runOnUiThread
                ThemeDialogBuilder(host, host.dialogTheme)
                    .setTitle(item.title)
                    .setMessage(item.subtitle)
                    .setNegativeButton("Close", null)
                    .setPositiveButton("Directions") { _, _ -> routeToHelp(item) }
                    .show()
            }
        }

        @JavascriptInterface
        fun onSelectAltRoute(idx: Int) {
            host.runOnUiThread {
                if (practiceRide == null && idx in routeOptions.indices && idx != selectedRouteIndex) {
                    previewRouteOption(idx)
                }
            }
        }

        @JavascriptInterface
        fun onDeckStatus(message: String) {
            AppLog.d("Flyover3D", message.take(160))
        }

        @JavascriptInterface
        fun onFlyoverZoomAvailability(available: Boolean) {
            host.runOnUiThread {
                val previous = flyoverZoomAvailable
                if (previous == available) return@runOnUiThread
                flyoverZoomAvailable = available
                updateControlPills()
                if (flyover3dOn && previous != null) {
                    host.toast(if (available) "3D flyovers back on" else "3D flyovers paused. Zoom in to resume.")
                }
            }
        }

        @JavascriptInterface
        fun onFlyoverViewport(lat: Double, lng: Double, zoom: Double) {
            host.runOnUiThread {
                handleFlyoverViewport(lat, lng, zoom)
            }
        }

        @JavascriptInterface
        fun onTrafficViewport(south: Double, west: Double, north: Double, east: Double) {
            host.runOnUiThread { loadTrafficRoads(RoadViewport(south, west, north, east)) }
        }

        @JavascriptInterface
        fun onBrowseTrafficProbes(payload: String) {
            if (payload.length <= 2500) host.runOnUiThread { fetchBrowseTraffic(payload) }
        }

        @JavascriptInterface
        fun onCamera(lat: Double,lng: Double,z: Double,bearing: Double,pitch: Double) {
            host.runOnUiThread {
                if (!mapLibreOn && !offlineMode && !restoreGoogleCamera) {
                    cameraKnown=true
                    mapLibreLat=lat
                    mapLibreLng=lng
                    mapLibreZoom=z-1
                    mapLibrePitch=pitch
                    mapLibreBearing=bearing
                }
            }
        }

        @JavascriptInterface
        fun onCameraHeading(deg: Float) {
            val normalized = normalizeHeadingDeg(deg)
            host.runOnUiThread {
                mapHeadingDeg = normalized
                compassBtn.setHeading(normalized, northUpLocked)
            }
        }

        @JavascriptInterface
        fun onUserPan() {
            host.runOnUiThread {
                if (followScooter) {
                    followScooter = false
                    updateControlPills()
                }
            }
        }

        @JavascriptInterface
        fun onLongPress(lat: Double, lng: Double) {
            host.runOnUiThread {
                if (practiceRide != null) return@runOnUiThread
                exitPinDropMode()
                clearInspectedPlace(keepRouteClear = true)
                setDestination(GeoPoint(lat, lng), "Pinned Destination")
            }
        }

        @JavascriptInterface
        fun onMapInspect(lat: Double, lng: Double, placeIdRaw: String?) {
            val pid = placeIdRaw?.trim()?.takeIf { it.isNotEmpty() }
            host.runOnUiThread {
                if (navActive || externalNavSnap != null) return@runOnUiThread
                // When user already has a planned route and taps empty map (no POI), only dismiss focus/popups.
                if (destPos != null && pid == null) return@runOnUiThread
                if (destPos != null && pid != null) {
                    clearRoute()
                }
                startInspectingMapPoint(GeoPoint(lat, lng), pid)
            }
        }

        @JavascriptInterface
        fun onNavigateInspectedPlace() {
            host.runOnUiThread {
                navigateToInspectedPlace(autoStartNav = true)
            }
        }

        @JavascriptInterface
        fun onJsPlaceDetails(jsonStr: String) {
            handleJsPlaceDetails(jsonStr)
        }

        @JavascriptInterface
        fun onMapTap() {
            host.runOnUiThread {
                val wasEditing = searchEditingWhileLocked || searchInput.hasFocus() || suggestionsCard.visibility == View.VISIBLE
                if (suggestionsCard.visibility == View.VISIBLE) {
                    hideSuggestions()
                }
                if (wasEditing) {
                    searchEditingWhileLocked = false
                    searchInput.clearFocus()
                    hideKeyboard()
                    updateSearchBarsState()
                    refresh3dHud()
                }
                if (voicePopupOpen || layerPopupOpen) {
                    voicePopupOpen = false
                    layerPopupOpen = false
                    updateControlPills()
                }
            }
        }

        @JavascriptInterface
        fun onMapError(msg: String) {
            val isReal429 = msg.contains("429") ||
                msg.contains("OverQuotaMapError", ignoreCase = true) ||
                msg.contains("RESOURCE_EXHAUSTED", ignoreCase = true)
            if (isReal429) {
                val nextKey = rotateKeyAndNotify(loadedWithKey.ifEmpty { apiKey }, "Server HTTP 429 (Maps JS)")
                if (nextKey != null) return
            }
            val authFailure = listOf("BillingNotEnabledMapError", "RefererNotAllowedMapError", "InvalidKeyMapError", "MissingKeyMapError", "ExpiredKeyMapError", "ApiNotActivatedMapError", "ApiTargetBlockedMapError", "ApiProjectMapError").any { msg.contains(it) }
            host.runOnUiThread {
                if (authFailure) {
                    mapAuthError = true
                    routeStatusNote = "3D map setup issue"
                    showMapIssueDialog(parseGoogleMapsConsoleError(msg), critical = true)
                    refresh3dHud()
                } else {
                    AppLog.d("Maps", "Map warning (not an API-key rejection): ${msg.take(180)}")
                }
            }
        }
    }

    private fun jsEval(script: String) {
        if (offlineMode) return
        val wv = webView ?: return
        if (!mapReady) return
        wv.evaluateJavascript(script, null)
    }

    private fun updateScooterOnMap(animate: Boolean) {
        if (viewsReady) updateMapStatus()
        if (offlineMode && !mapLibreOn) {
            syncOfflineMap()
            return
        }
        practiceRide?.position?.let { point ->
            val recenter = if (followScooter) "true" else "false"
            val tiltDeg = if (!is3dTilt) 0 else 56
            val northFlag = if (timelineNorthUp) "true" else "false"
            val durMs = if (animate) 95 else 0
            if (mapLibreOn && mapLibreReady) {
                mapLibreWebView?.evaluateJavascript(
                    "if (window.setRider) window.setRider(${point.point.latitude}, ${point.point.longitude}, ${point.bearing}, $recenter, $tiltDeg, $northFlag, $durMs);",
                    null,
                )
            } else {
                jsEval("stepPracticeScooter(${point.point.latitude}, ${point.point.longitude}, ${point.bearing}, $recenter, $tiltDeg, $northFlag, $durMs, ${point.segment}, ${point.point.latitude}, ${point.point.longitude});")
            }
            return
        }
        val pos = currentPos ?: return
        val lock = if (animate && followScooter) "true" else "false"
        val isNav = navActive || externalNavSnap != null
        val tiltDeg = when {
            !is3dTilt -> 0
            isNav -> 56
            else -> 48
        }
        val navFlag = if (isNav) "true" else "false"
        val northFlag = if (northUpLocked) "true" else "false"
        val offsetFraction = if (isNav && followScooter) riderCameraOffset() else 0f
        if (mapLibreOn && mapLibreReady) {
            mapLibreWebView?.evaluateJavascript(
                "if (window.setRider) window.setRider(${pos.latitude}, ${pos.longitude}, $currentBearing, $lock, $tiltDeg, $northFlag, ${if (animate) 240 else 0});",
                null,
            )
        } else {
            jsEval("updateScooter(${pos.latitude}, ${pos.longitude}, $currentBearing, $lock, $tiltDeg, $navFlag, $northFlag, $offsetFraction);")
            pushRouteProgressToJs(force = false)
        }
    }

    private fun startPractice() {
        if (!mapReady || destPos == null || activeRoutePoints.size < 2 || routeSteps.isEmpty() || rerouteInFlight) {
            host.toast("Plan a route with turn directions before starting a test ride")
            return
        }
        if (externalNavSnap != null) {
            host.toast("End Google Maps navigation before starting a test ride")
            return
        }
        layerPopupOpen = false
        voicePopupOpen = false
        hideSuggestions()
        searchInput.clearFocus()
        hideKeyboard()
        exitPinDropMode()
        arrivalDialog?.dismiss()
        voice.pauseAudio()
        val route = RoutePractice(activeRoutePoints.map { it.toNav() }, routeSteps)
        val startPos = route.at(0.0)
        timelinePoints = emptyList()
        timelineEvents = emptyList()
        timelineCumDist = DoubleArray(0)
        timelineCurrentSpeedKmh = 0
        timelineMinimized = false
        timelineHideAll = false
        timelineLastHeading = startPos.bearing.toFloat()
        livePosBeforeReplay = rawGpsPos ?: currentPos
        liveNorthBeforeReplay = northUpLocked
        followScooter = true
        northUpLocked = timelineNorthUp
        lastPracticeTickAtMs = 0L
        lastPracticeHudStep = -1
        lastPracticeHudMeters = -1
        val testVoice = VoiceGuidance(host).apply {
            mode = if (timelineVoiceOn) prefs.voiceMode else Prefs.VOICE_MUTE
            speechVolume = prefs.navVoiceVolume
            speechLocale = prefs.navVoiceLocale
        }
        practiceRide = PracticeRide(route, testVoice)
        updateReplayVoiceRate()
        updateControlPills()
        jsEval("setPracticeMode(true, false);")
        movePractice(startPos, reset = true, animate = false, forceHud = true)
        focusReplayCamera()
    }

    private fun movePractice(
        position: RoutePractice.Position,
        reset: Boolean = false,
        animate: Boolean = false,
        forceHud: Boolean = true,
    ) {
        val practice = practiceRide ?: return
        val dest = destPos ?: return
        val label = destLabel ?: "Destination"
        if (reset || position.metres + 1.0 < practice.position.metres) {
            practice.voice.reset()
            practice.notices.reset()
            lastPracticeHudStep = -1
            lastPracticeHudMeters = -1
        }
        val elapsed = (abs(position.metres - practice.position.metres) * 120).toLong()
        practice.clock += elapsed
        practice.position = position
        timelineLastHeading = position.bearing.toFloat()
        // Replay never modifies the handset's live or snapped GPS position.
        val guidance = practice.route.guidance(position, dest.toNav(), label, prefs.leftHandTraffic)
        practice.guidance = guidance
        val hit = if (timelineConfidence == com.mayureshraval.accessnav.trips.ReplayConfidence.UNKNOWN ||
            timelineConfidence == com.mayureshraval.accessnav.trips.ReplayConfidence.BREAK) null else flyoverFor(guidance, position)
        practice.flyover = hit
        val notice = hit?.let { practice.notices.take(it, guidance.remainingMeters) }
        if (timelineSpeedFactor <= 10.0 && timelineConfidence == null) {
            practice.voice.onGuidanceUpdate(guidance, label, notice,
                flyoverIsNextTurn = hit?.key == "step:${guidance.stepIndex + 1}", nowMs = practice.clock, practice = true)
        }
        practiceDistance.text = "Test ride · ${formatDist(position.metres)} / ${formatDist(practice.route.length)} · Tap the line"
        updateScooterOnMap(animate = animate)
        val metersBucket = (guidance.metersToTurn / 10.0).toInt()
        if (forceHud || guidance.stepIndex != lastPracticeHudStep || metersBucket != lastPracticeHudMeters) {
            lastPracticeHudStep = guidance.stepIndex
            lastPracticeHudMeters = metersBucket
            refresh3dHud()
        }
    }

    private fun stopPractice(resumeNavigation: Boolean = false) {
        val wasReplay = timelineClock != null
        val wasPreparing = timelinePreparing || pendingTimelineReplay != null
        ++timelinePrepGeneration
        timelinePrepThread?.interrupt()
        timelinePrepThread = null
        timelinePreparing = false
        timelinePlaying = false
        timelineUserSeeking = false
        lastPracticeTickAtMs = 0L
        timelineMinimized = false
        timelineHideAll = false
        timelineRoadSenseOn = false
        timelineTrafficOn = false
        timelineCurrentSpeedKmh = 0
        uiHandler.removeCallbacks(timelineTicker)
        timelinePlayBtn?.text = "Play"
        timelineMinPlayBtn?.text = "Play"
        timelineRoadSenseBtn?.text = "RS"
        timelineTrafficBtn?.text = "Traffic"
        timelineExitHideAllPill?.visibility = View.GONE
        host.setBottomBarHidden(false)
        com.mayureshraval.accessnav.service.RideScreenRecorderState.removeListener(recorderListener)
        navRemainingWrap?.visibility = View.GONE
        navProgressBar?.visibility = View.GONE
        navBannerCard.background = ui.rounded(0xF70D652D.toInt(), 18, 0xFF229954.toInt())
        pendingTimelineReplay = null
        val practice = practiceRide
        practiceRide = null
        if (practice == null) {
            if (wasPreparing && resumeNavigation) host.toast("Replay cancelled")
            return
        }
        practice.voice.shutdown()
        timelineClock = null
        timelineHeader = null
        timelineConfidence = null
        timelineGaps = emptyList()
        timelineGapSegments = JSONArray()
        timelinePoints = emptyList()
        timelineEvents = emptyList()
        timelineJerks = emptyList()
        timelineCumDist = DoubleArray(0)
        timelineElapsedMs = 0.0
        timelineSummaryText?.visibility = View.GONE
        currentPos = rawGpsPos ?: livePosBeforeReplay ?: lastReliableFix?.let { GeoPoint(it.lat, it.lng) }
        livePosBeforeReplay = null
        northUpLocked = liveNorthBeforeReplay
        jsEval("setPracticeMode(false, false);")
        if (wasReplay) {
            // This route belongs to playback, not to live navigation.
            clearRoute(skipPractice = true)
            if (resumeNavigation) recenterAfterReplay()
            return
        }
        if (lastProgressSegIdx < 0 || lastProgressPoint == null) jsEval("setRouteProgress(-1, null, null);")
        else pushRouteProgressToJs(force = true)
        practiceControls.visibility = View.GONE
        if (resumeNavigation) {
            updateScooterOnMap(animate = followScooter)
            if (navActive) updateInAppGuidance()
            updateControlPills()
            refresh3dHud()
        }
    }

    private fun syncReplayBarVisibility() {
        val active = practiceRide != null
        if (!active) {
            practiceControls.visibility = View.GONE
            timelineExitHideAllPill?.visibility = View.GONE
            host.setBottomBarHidden(false)
            return
        }
        com.mayureshraval.accessnav.service.RideScreenRecorderState.addListener(recorderListener)
        // Immersive Ride mode: hide bottom nav bar, collapse Ride Player, keep top nav card + speedometer + Restore pill!
        host.setBottomBarHidden(timelineHideAll)
        navTopWrap.visibility = View.VISIBLE
        if (timelineHideAll) {
            practiceControls.visibility = View.GONE
            timelineExitHideAllPill?.visibility = View.VISIBLE
        } else {
            timelineExitHideAllPill?.visibility = View.GONE
            practiceControls.visibility = View.VISIBLE
            timelineMinRow?.visibility = if (timelineMinimized) View.VISIBLE else View.GONE
            timelineBody?.visibility = if (timelineMinimized) View.GONE else View.VISIBLE
            timelineCollapseGlyph?.text = if (timelineMinimized) "⌃" else "⌄"
        }
        val playIcon = if (timelinePlaying) R.drawable.ic_rp_pause else R.drawable.ic_rp_play
        timelineBigPlayBtn?.setImageResource(playIcon)
        timelineHeaderPlayGlyph?.setImageResource(playIcon)
        tileVoice?.setState(
            active = timelineVoiceOn && timelineSpeedFactor <= 10.0,
            iconRes = if (timelineVoiceOn && timelineSpeedFactor <= 10.0) R.drawable.ic_rp_voice else R.drawable.ic_rp_muted,
            label = if (timelineSpeedFactor > 10.0) "Fast" else if (timelineVoiceOn) "Voice" else "Muted",
            accentColor = 0xFF34D399.toInt(),
        )
        tileRide?.setState(active = timelineHideAll, accentColor = 0xFF38BDF8.toInt())
        tileRs?.setState(active = timelineRoadSenseOn, accentColor = 0xFF4ADE80.toInt())
        tileTraffic?.setState(active = timelineTrafficOn, accentColor = 0xFFFBBF24.toInt())
        tileReset?.setState(active = false)
        practiceRide?.let { updateRidePlayerProgress(it.position.metres, it.route.length) }
        syncBottomChrome()
        practiceControls.post { syncBottomChrome() }
    }

    private fun estimatePracticeDurationSec(totalMeters: Double): Int {
        timelineClock?.let { return (it.durationMs / 1000).toInt().coerceAtLeast(1) }
        val routeDur = routeDurationSec ?: 0
        if (routeDur > 0) return routeDur
        return (totalMeters / 8.33).toInt().coerceAtLeast(1)
    }

    private fun updateRidePlayerProgress(currentMeters: Double, totalMeters: Double) {
        val totalSec = estimatePracticeDurationSec(totalMeters)
        val clock = timelineClock
        val frac = if (clock != null) (timelineElapsedMs / clock.durationMs).toFloat().coerceIn(0f, 1f)
            else RidePlayerMath.progressFraction(currentMeters, totalMeters)
        val elapsedSec = if (clock != null) (timelineElapsedMs / 1000).toInt().coerceIn(0, totalSec) else (totalSec * frac).toInt()
        timelineElapsedTxt?.text = RidePlayerMath.formatDuration(elapsedSec)
        timelineTotalTxt?.text = RidePlayerMath.formatDuration(totalSec)
        if (!timelineUserSeeking) {
            timelineSeekBar?.progress = if (clock != null) (frac * 1000).toInt()
                else RidePlayerMath.seekForMeters(currentMeters, totalMeters, 1000)
        }
        navProgressBar?.setProgress(frac)
        val remMeters = clock?.remainingMetres(currentMeters) ?: (totalMeters - currentMeters).coerceAtLeast(0.0)
        val remSec = (totalSec * (1f - frac)).toInt()
        val remMin = ((remSec + 59) / 60).coerceAtLeast(if (remMeters > 20.0) 1 else 0)
        navRemainingText?.text = "${formatDist(remMeters)}  |  $remMin min"
        val statusTxt = "${RidePlayerMath.formatDuration(elapsedSec)} / ${RidePlayerMath.formatDuration(totalSec)} · ${formatDist(remMeters)} left"
        timelineHeader?.let { header ->
            val indication = timelineConfidence?.label ?: if (timelineGaps.any { it.confidence == com.mayureshraval.accessnav.trips.ReplayConfidence.ESTIMATED }) "Purple · estimated roads" else null
            val summary = header.text + (indication?.let { "\n$it" } ?: "")
            if (timelineSummaryText?.text?.toString() != summary) timelineSummaryText?.text = summary
        }
        practiceDistance.text = statusTxt
        timelineMinStatus?.text = statusTxt
    }

    private fun seekPracticeToMeters(targetMeters: Double, animate: Boolean = false) {
        timelineClock?.let { clock ->
            seekTimelineToMs(clock.elapsedAt(targetMeters))
            return
        }
        val practice = practiceRide ?: return
        val clamped = targetMeters.coerceIn(0.0, practice.route.length)
        var recordedKmh = 0
        if (timelineCumDist.size >= 2 && timelinePoints.size == timelineCumDist.size) {
            var segIdx = 0
            while (segIdx < timelineCumDist.lastIndex && timelineCumDist[segIdx + 1] < clamped) segIdx++
            recordedKmh = timelinePoints[segIdx].speedKmh.coerceAtLeast(0)
        }
        timelineCurrentSpeedKmh = recordedKmh
        navSpeedGauge?.setSpeed(recordedKmh)
        navSpeedNum.text = if (recordedKmh > 0) recordedKmh.toString() else "--"
        movePractice(practice.route.at(clamped), reset = clamped < practice.position.metres, animate = animate, forceHud = true)
        updateRidePlayerProgress(clamped, practice.route.length)
    }

    private fun seekPracticeBySeconds(deltaSec: Double) {
        if (timelineClock != null) {
            seekTimelineToMs(timelineElapsedMs + deltaSec * 1000)
            focusReplayCamera()
            return
        }
        val practice = practiceRide ?: return
        val totalM = practice.route.length
        val totalSec = estimatePracticeDurationSec(totalM).toDouble().coerceAtLeast(1.0)
        val metersPerSec = totalM / totalSec
        val target = practice.position.metres + (deltaSec * metersPerSec)
        seekPracticeToMeters(target, animate = false)
        focusReplayCamera()
    }

    private fun restartPractice() {
        timelinePlaying = false
        uiHandler.removeCallbacks(timelineTicker)
        lastPracticeTickAtMs = 0L
        timelineSeenAnomalies.clear()
        timelineLastSpokenMs = timelinePoints.firstOrNull()?.at?.minus(1L) ?: Long.MIN_VALUE
        seekPracticeToMeters(0.0, animate = false)
        focusReplayCamera()
        syncReplayBarVisibility()
    }

    private fun skipPracticeToEnd() {
        val practice = practiceRide ?: return
        timelinePlaying = false
        uiHandler.removeCallbacks(timelineTicker)
        lastPracticeTickAtMs = 0L
        if (timelineClock != null) seekTimelineToMs(timelineClock!!.durationMs.toDouble())
        else seekPracticeToMeters(practice.route.length, animate = false)
        focusReplayCamera()
        syncReplayBarVisibility()
    }

    private fun toggleShareRideRecording() {
        val snap = com.mayureshraval.accessnav.service.RideScreenRecorderState.current
        if (snap.recording) {
            com.mayureshraval.accessnav.service.RideScreenRecorderService.stop(host)
            host.toast("Finishing MP4 recording…")
            return
        }
        lastRecordedFileShown = null
        host.requestScreenRecord { resultCode, data ->
            if (resultCode == android.app.Activity.RESULT_OK && data != null) {
                com.mayureshraval.accessnav.service.RideScreenRecorderService.start(host, resultCode, data)
                host.toast("Recording started · ride normally, tap ● Stop when done")
            } else {
                host.toast("Screen recording cancelled")
            }
        }
    }

    private fun onRecorderStateChanged(snap: com.mayureshraval.accessnav.service.RideScreenRecorderState.Snapshot) {
        val timeTxt = RidePlayerMath.formatDuration(snap.elapsedSec)
        if (snap.recording) {
            timelineShareBtn?.text = "Stop $timeTxt"
            (timelineShareBtn?.parent as? View)?.background = ui.pressable(0xFFB91C1C.toInt(), 16, 0xFFFCA5A5.toInt())
            timelineShareBtn?.setTextColor(0xFFFFFFFF.toInt())
            recIndicatorPill?.text = "● REC $timeTxt"
            recIndicatorPill?.visibility = View.VISIBLE
        } else {
            timelineShareBtn?.text = "Share Ride"
            (timelineShareBtn?.parent as? View)?.background = ui.pressable(0xFF172233.toInt(), 16, 0xFF334155.toInt())
            timelineShareBtn?.setTextColor(0xFFE2E8F0.toInt())
            recIndicatorPill?.visibility = View.GONE
            if (snap.error != null) {
                host.toast(snap.error)
            } else if (snap.lastFile != null && snap.lastFile != lastRecordedFileShown && practiceRide != null) {
                lastRecordedFileShown = snap.lastFile
                showRecordingReadyDialog(snap.lastFile)
            }
        }
    }

    private fun showRecordingReadyDialog(mp4File: java.io.File) {
        val uri = android.net.Uri.parse("content://${ShareFileProvider.authority(host)}/${mp4File.name}")
        val sizeMb = String.format(Locale.US, "%.1f MB", mp4File.length() / (1024.0 * 1024.0))
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Ride video ready ($sizeMb)")
            .setMessage("Saved ${mp4File.name}\nChoose Preview, Save to Gallery, or Share.")
            .setPositiveButton("Share") { _, _ ->
                val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("video/mp4")
                    .putExtra(android.content.Intent.EXTRA_SUBJECT, "AccessNav Test Ride")
                    .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                host.startActivity(
                    android.content.Intent.createChooser(send, "Share Ride MP4")
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION),
                )
            }
            .setNeutralButton("Save") { _, _ ->
                Thread {
                    val saved = com.mayureshraval.accessnav.service.RideScreenRecorderService.saveToGallery(host, mp4File)
                    uiHandler.post {
                        if (saved != null) host.toast("Saved to Movies/AccessNav")
                        else host.toast("Could not save video to gallery")
                    }
                }.start()
            }
            .setNegativeButton("Preview") { _, _ ->
                runCatching {
                    val viewIntent = android.content.Intent(android.content.Intent.ACTION_VIEW)
                        .setDataAndType(uri, "video/mp4")
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    host.startActivity(viewIntent)
                }.onFailure { host.toast("No video player app found") }
            }
            .show()
    }

    private fun toggleReplayRoadSenseOverlay() {
        val dest = destPos ?: return
        val pts = activeRoutePoints
        if (pts.size < 2) return
        timelineRoadSenseOn = !timelineRoadSenseOn
        if (timelineRoadSenseOn) timelineTrafficOn = false
        syncReplayBarVisibility()
        if (timelineRoadSenseOn) {
            val intervals = buildRoadSenseIntervals(pts, timelineJerks)
            activeTrafficIntervals = intervals
            pushRouteToJs(
                pts, dest, destLabel ?: "Replay",
                fitCamera = false,
                trafficIntervals = intervals,
                showRouteVehicles = false,
                includeNormalSpans = true,
            )
            if (timelineJerks.isEmpty()) {
                host.toast("RoadSense on · green = smooth (no bumps logged)")
            } else {
                host.toast("RoadSense surface on · green smooth · amber rough · red pothole/bump")
            }
        } else {
            activeTrafficIntervals = emptyList()
            pushRouteToJs(
                pts, dest, destLabel ?: "Replay",
                fitCamera = false,
                trafficIntervals = emptyList(),
                showRouteVehicles = false,
            )
        }
    }

    private fun toggleReplayTrafficOverlay() {
        val dest = destPos ?: return
        val pts = activeRoutePoints
        if (pts.size < 2) return
        timelineTrafficOn = !timelineTrafficOn
        if (timelineTrafficOn) timelineRoadSenseOn = false
        syncReplayBarVisibility()
        if (timelineTrafficOn) {
            val (intervals, fromRecorded) = buildReplayTrafficIntervals(pts, timelineEvents, timelinePoints)
            activeTrafficIntervals = intervals
            pushRouteToJs(
                pts, dest, destLabel ?: "Replay",
                fitCamera = false,
                trafficIntervals = intervals,
                showRouteVehicles = true,
            )
            if (fromRecorded) {
                host.toast("Recorded trip traffic on · green light · amber slow · red jam")
            } else {
                host.toast("No live traffic logged for this ride · showing speed-derived traffic")
            }
        } else {
            activeTrafficIntervals = emptyList()
            pushRouteToJs(
                pts, dest, destLabel ?: "Replay",
                fitCamera = false,
                trafficIntervals = emptyList(),
                showRouteVehicles = false,
            )
        }
    }

    private fun buildReplayTrafficIntervals(
        routePts: List<GeoPoint>,
        events: List<ReplayEvent>,
        points: List<com.mayureshraval.accessnav.trips.RoutePoint>,
    ): Pair<List<RouteTrafficLogic.TrafficInterval>, Boolean> {
        if (routePts.size < 2) return emptyList<RouteTrafficLogic.TrafficInterval>() to false
        val n = routePts.size - 1
        val sev = IntArray(n) // 0 = normal/green, 1 = slow/amber, 2 = jam/red
        val trafficEvents = events.filter { it.kind == ReplayEventKind.TRAFFIC }
        val fromRecorded = trafficEvents.isNotEmpty()
        if (fromRecorded) {
            for (ev in trafficEvents) {
                val code = when {
                    ev.detail.contains("JAM", ignoreCase = true) || ev.detail.contains("HEAVY", ignoreCase = true) -> 2
                    ev.detail.contains("SLOW", ignoreCase = true) -> 1
                    else -> 0
                }
                if (code == 0) continue
                val lat = ev.lat ?: continue
                val lng = ev.lng ?: continue
                val evPt = GeoPoint(lat, lng)
                var bestIdx = -1
                var bestDist = 120.0
                for (i in 0 until routePts.size) {
                    val d = distanceMeters(routePts[i], evPt)
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = i
                    }
                }
                if (bestIdx >= 0) {
                    val lo = (bestIdx - 3).coerceAtLeast(0)
                    val hi = (bestIdx + 3).coerceAtMost(n - 1)
                    for (k in lo..hi) {
                        if (code > sev[k]) sev[k] = code
                    }
                }
            }
        } else if (points.size == routePts.size) {
            for (i in 0 until n) {
                val kmh = points[i].speedKmh
                sev[i] = when {
                    kmh in 1..11 -> 2
                    kmh in 12..23 -> 1
                    else -> 0
                }
            }
        }
        val out = ArrayList<RouteTrafficLogic.TrafficInterval>()
        var i = 0
        while (i < n) {
            val cur = sev[i]
            val start = i
            while (i + 1 < n && sev[i + 1] == cur) i++
            val speed = when (cur) {
                2 -> RouteTrafficLogic.TrafficSpeed.TRAFFIC_JAM
                1 -> RouteTrafficLogic.TrafficSpeed.SLOW
                else -> RouteTrafficLogic.TrafficSpeed.NORMAL
            }
            out += RouteTrafficLogic.TrafficInterval(start, i + 1, speed)
            i++
        }
        return out to fromRecorded
    }

    private fun buildRoadSenseIntervals(
        routePts: List<GeoPoint>,
        jerks: List<com.mayureshraval.accessnav.roadsense.Jerk>,
    ): List<RouteTrafficLogic.TrafficInterval> {
        if (routePts.size < 2) return emptyList()
        val n = routePts.size - 1
        val sev = IntArray(n) // 0 = smooth/green, 1 = rough/brake/amber, 2 = pothole/bump/severe/red
        for (j in jerks) {
            val code = when {
                j.condition == com.mayureshraval.accessnav.roadsense.RoadCondition.POTHOLE ||
                    j.condition == com.mayureshraval.accessnav.roadsense.RoadCondition.SPEED_BUMP ||
                    j.peak >= 9.0 -> 2
                j.condition == com.mayureshraval.accessnav.roadsense.RoadCondition.SMOOTH -> 0
                else -> 1
            }
            if (code == 0) continue
            val jPt = GeoPoint(j.lat, j.lng)
            var bestIdx = -1
            var bestDist = 45.0
            for (i in 0 until routePts.size) {
                val d = distanceMeters(routePts[i], jPt)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            if (bestIdx >= 0) {
                val lo = (bestIdx - 2).coerceAtLeast(0)
                val hi = (bestIdx + 2).coerceAtMost(n - 1)
                for (k in lo..hi) {
                    if (code > sev[k]) sev[k] = code
                }
            }
        }
        val out = ArrayList<RouteTrafficLogic.TrafficInterval>()
        var i = 0
        while (i < n) {
            val cur = sev[i]
            val start = i
            while (i + 1 < n && sev[i + 1] == cur) i++
            val speed = when (cur) {
                2 -> RouteTrafficLogic.TrafficSpeed.TRAFFIC_JAM
                1 -> RouteTrafficLogic.TrafficSpeed.SLOW
                else -> RouteTrafficLogic.TrafficSpeed.NORMAL
            }
            out += RouteTrafficLogic.TrafficInterval(start, i + 1, speed)
            i++
        }
        return out
    }

    /**
     * Replays a recorded ride or an entire day's timeline directly on Google Maps
     * with smooth bike motion, real recorded speed × slider factor, live turn-by-turn
     * instructions, and spoken voice prompts.
     */
    fun startTimelineReplay(
        label: String,
        points: List<com.mayureshraval.accessnav.trips.RoutePoint>,
        events: List<ReplayEvent> = emptyList(),
        jerks: List<com.mayureshraval.accessnav.roadsense.Jerk> = emptyList(),
        header: com.mayureshraval.accessnav.trips.ReplayHeader? = null,
        paths: List<List<com.mayureshraval.accessnav.trips.RoutePoint>> = listOf(points),
    ) {
        if (points.size < 2) {
            host.toast("Not enough GPS points to replay on Google Maps")
            return
        }
        if (navActive || externalNavSnap != null) {
            host.toast("End live navigation before playing a recorded ride")
            return
        }
        stopPractice()
        val request = ReplayRequest(label, points, events, jerks, header, paths)
        if (!mapReady) {
            pendingTimelineReplay = request
            host.toast("Loading Google Maps for timeline replay…")
            return
        }
        val gen = ++timelinePrepGeneration
        timelinePreparing = true
        val roadRequests = com.mayureshraval.accessnav.trips.ReplayRoads.requests(paths, events)
        val useLibre = mapLibreOn
        val keys = LinkedHashMap<com.mayureshraval.accessnav.trips.ReplayRoads.Gap, String>()
        if (!offlineMode && OfflineRouteCache.isNetworkAvailable(host)) {
            for (gap in roadRequests) {
                if (useLibre) keys[gap] = ""
                else if (apiKey.isNotBlank() && !prefs.isMapsManualLimitReached()) {
                    keys[gap] = apiKey
                    recordMapsApiUseWithRotation()
                }
            }
        }
        if (keys.isNotEmpty()) host.toast("Matching missing GPS sections to nearby roads…")
        // At most six requests, three at a time, with a shared deadline. A slow
        // or unavailable service must not keep the player waiting indefinitely.
        timelinePrepThread = Thread {
            val executor = java.util.concurrent.Executors.newFixedThreadPool(3)
            try {
                val futures = keys.mapValues { (gap, key) ->
                    executor.submit(java.util.concurrent.Callable<List<List<Pair<Double, Double>>>> {
                        val from = GeoPoint(gap.start.lat, gap.start.lng)
                        val to = GeoPoint(gap.end.lat, gap.end.lng)
                        if (useLibre) {
                            OsrmRouter.fetchRoutes(from.latitude, from.longitude, to.latitude, to.longitude, Prefs.TRAVEL_BIKE)
                                .map { it.points.map { p -> p.latitude to p.longitude } }
                        } else {
                            executeComputeRoutes(key, from, to, "TWO_WHEELER",
                                requestTraffic = false, requestAlternatives = true, trafficProbe = true)
                                .map { it.points.map { p -> p.latitude to p.longitude } }
                        }
                    })
                }
                val deadline = SystemClock.elapsedRealtime() + 18_000
                val matched = futures.mapValues { (_, future) ->
                    if (Thread.currentThread().isInterrupted) emptyList()
                    else runCatching {
                        future.get((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1L),
                            java.util.concurrent.TimeUnit.MILLISECONDS)
                    }.getOrDefault(emptyList())
                }
                if (!Thread.currentThread().isInterrupted) {
                    val prepared = com.mayureshraval.accessnav.trips.ReplayRoads.prepare(paths, events) {
                        matched[it].orEmpty()
                    }
                    host.runOnUiThread {
                        if (gen != timelinePrepGeneration || !screenVisible || host.isDestroyed) return@runOnUiThread
                        timelinePreparing = false
                        timelinePrepThread = null
                        if (navActive || externalNavSnap != null) return@runOnUiThread
                        if (prepared.points.size < 2) {
                            host.toast("Not enough valid GPS points to replay")
                            return@runOnUiThread
                        }
                        beginRecordedReplay(request, prepared)
                    }
                }
            } finally {
                executor.shutdownNow()
            }
        }.apply { start() }
    }

    private fun beginRecordedReplay(
        request: ReplayRequest,
        prepared: com.mayureshraval.accessnav.trips.ReplayPrepared,
    ) {
        val points = prepared.points
        val label = request.label
        livePosBeforeReplay = rawGpsPos ?: currentPos
        liveNorthBeforeReplay = northUpLocked
        searchGen++
        rerouteGen++
        rerouteInFlight = false
        lastProgressSegIdx = -1
        lastProgressPoint = null
        lastJsProgressPoint = null
        lastSnappedPosition = null
        lastSnappedAtMs = 0L
        val steps = com.mayureshraval.accessnav.trips.RideReplay.buildTurnSteps(points)
        val geoPts = points.map { GeoPoint(it.lat, it.lng) }
        val cum = DoubleArray(points.size)
        for (i in 1 until points.size) {
            cum[i] = cum[i - 1] + RouteNavigator.haversineMeters(geoPts[i - 1].toNav(), geoPts[i].toNav())
        }
        timelinePoints = points
        timelineEvents = request.events
        timelineJerks = request.jerks
        timelineCumDist = cum
        timelineGaps = prepared.gaps
        timelineGapSegments = JSONArray()
        var gapIndex = 0
        for (i in 0 until points.lastIndex) {
            while (gapIndex < timelineGaps.size && timelineGaps[gapIndex].end <= points[i].at) gapIndex++
            val gap = timelineGaps.getOrNull(gapIndex)
            if (gap != null && points[i].at >= gap.start && points[i + 1].at <= gap.end) {
                timelineGapSegments.put(JSONObject().put("i", i).put("kind", gap.confidence.name))
            }
        }
        timelineClock = com.mayureshraval.accessnav.trips.ReplayClock(points, prepared.gaps, cum)
        timelineElapsedMs = 0.0
        timelineConfidence = null
        timelineHeader = request.header ?: com.mayureshraval.accessnav.trips.ReplayHeader.fromPoints(request.points)
        timelineSeenAnomalies.clear()
        timelineMinimized = false
        timelineHideAll = false
        lastPracticeTickAtMs = 0L
        timelineLastSpokenMs = points.first().at - 1L
        timelineLastHeading = com.mayureshraval.accessnav.trips.RideReplay.bearingDeg(points[0], points[1])
        northUpLocked = timelineNorthUp

        destPos = geoPts.last()
        destLabel = label
        destPlaceId = null
        destPhotoNames = emptyList()
        activeRoutePoints = geoPts
        routeSteps = steps
        activeTrafficIntervals = emptyList()
        routeOptions = emptyList()
        selectedRouteIndex = 0
        routeDistanceM = cum.last().toInt()
        routeDurationSec = (timelineClock!!.durationMs / 1000).toInt().coerceAtLeast(1)
        followScooter = true

        layerPopupOpen = false
        voicePopupOpen = false
        hideSuggestions()
        searchInput.clearFocus()
        hideKeyboard()
        exitPinDropMode()
        arrivalDialog?.dismiss()
        voice.pauseAudio()

        val route = RoutePractice(geoPts.map { it.toNav() }, steps)
        val testVoice = VoiceGuidance(host).apply {
            speechVolume = prefs.navVoiceVolume
            speechLocale = prefs.navVoiceLocale
        }
        practiceRide = PracticeRide(route, testVoice)
        updateReplayVoiceRate()
        pushRouteToJs(geoPts, geoPts.last(), label, fitCamera = false, showRouteVehicles = false)
        updateControlPills()
        jsEval("setPracticeMode(true, false);")
        seekTimelineToMs(0.0)
        timelinePlaying = true
        syncReplayBarVisibility()
        focusReplayCamera()
        uiHandler.removeCallbacks(timelineTicker)
        uiHandler.postDelayed(timelineTicker, 120L)
        val estimates = prepared.gaps.count { it.confidence == com.mayureshraval.accessnav.trips.ReplayConfidence.ESTIMATED }
        val unknown = prepared.gaps.count { it.confidence == com.mayureshraval.accessnav.trips.ReplayConfidence.UNKNOWN }
        if (estimates + unknown > 0) host.toast("$estimates GPS gaps estimated · $unknown unverified")
    }

    private fun updateReplayVoiceRate() {
        practiceRide?.voice?.apply {
            mode = if (timelineVoiceOn && timelineSpeedFactor <= 10.0) prefs.voiceMode else Prefs.VOICE_MUTE
            speechRate = (1.0 + (timelineSpeedFactor - 1.0) * .22).toFloat().coerceIn(.85f, 2.25f)
            if (mode == Prefs.VOICE_MUTE) pauseAudio()
        }
    }

    private fun seekTimelineToMs(elapsed: Double, animate: Boolean = false) {
        val clock = timelineClock ?: return
        val practice = practiceRide ?: return
        val previous = timelineConfidence
        val frame = clock.frame(elapsed)
        timelineElapsedMs = elapsed.coerceIn(0.0, clock.durationMs.toDouble())
        timelineConfidence = frame.confidence
        timelineCurrentSpeedKmh = frame.speedKmh
        navSpeedGauge?.setSpeed(frame.speedKmh)
        navSpeedNum.text = if (frame.confidence != null) "--" else frame.speedKmh.toString()
        val canAnimate = animate && timelineSpeedFactor <= 10.0 &&
            (previous == null || previous == com.mayureshraval.accessnav.trips.ReplayConfidence.ESTIMATED) &&
            (frame.confidence == null || frame.confidence == com.mayureshraval.accessnav.trips.ReplayConfidence.ESTIMATED)
        movePractice(practice.route.at(frame.metres), reset = frame.metres + 1 < practice.position.metres,
            animate = canAnimate, forceHud = !animate || previous != timelineConfidence)
        updateRidePlayerProgress(frame.metres, practice.route.length)
        if (timelineSpeedFactor <= 10 && frame.confidence == null) checkReplayAnomalies(frame.segment)
    }

    private fun recenterAfterReplay() {
        if (rawGpsPos == null) seedInitialLocation()
        val pos = rawGpsPos ?: currentPos ?: return
        currentPos = pos
        followScooter = true
        val tilt = if (is3dTilt) 48 else 0
        jsEval("focusMyLocation(${pos.latitude}, ${pos.longitude}, $currentBearing, $tilt, 17.5, $northUpLocked);")
        if (mapLibreOn && mapLibreReady) {
            val bearing = if (northUpLocked) 0f else currentBearing
            mapLibreWebView?.evaluateJavascript(
                "if(window.setRider) window.setRider(${pos.latitude},${pos.longitude},$currentBearing,false,$tilt,$northUpLocked,0); if(window.setCamera) window.setCamera(${pos.latitude},${pos.longitude},17.5,$tilt,$bearing);", null)
        }
    }

    private fun toggleTimelinePlay() {
        val practice = practiceRide ?: return
        timelinePlaying = !timelinePlaying
        uiHandler.removeCallbacks(timelineTicker)
        if (timelinePlaying) {
            val clock = timelineClock
            if (clock != null && timelineElapsedMs >= clock.durationMs) {
                timelineSeenAnomalies.clear()
                seekTimelineToMs(0.0)
            } else if (clock == null && practice.position.metres >= practice.route.length - 1.0) {
                timelineSeenAnomalies.clear()
                timelineLastSpokenMs = timelinePoints.firstOrNull()?.at?.minus(1L) ?: Long.MIN_VALUE
                movePractice(practice.route.at(0.0), reset = true, animate = false, forceHud = true)
            }
            lastPracticeTickAtMs = SystemClock.elapsedRealtime()
            uiHandler.postDelayed(timelineTicker, 90L)
        } else {
            lastPracticeTickAtMs = 0L
        }
        syncReplayBarVisibility()
    }

    private fun advanceTimelineTick() {
        val practice = practiceRide ?: return
        if (timelineUserSeeking) {
            lastPracticeTickAtMs = SystemClock.elapsedRealtime()
            return
        }
        val clock = timelineClock
        if (clock != null) {
            val now = SystemClock.elapsedRealtime()
            val dt = if (lastPracticeTickAtMs > 0L) (now - lastPracticeTickAtMs).coerceIn(0L, 1000L).toDouble() else 90.0
            lastPracticeTickAtMs = now
            val next = com.mayureshraval.accessnav.trips.ReplayClock.advance(timelineElapsedMs, dt, timelineSpeedFactor, clock.durationMs)
            seekTimelineToMs(next, animate = true)
            if (next >= clock.durationMs) {
                timelinePlaying = false
                lastPracticeTickAtMs = 0L
                syncReplayBarVisibility()
            }
            return
        }
        val curM = practice.position.metres
        val totalM = practice.route.length
        if (curM >= totalM) {
            timelinePlaying = false
            lastPracticeTickAtMs = 0L
            syncReplayBarVisibility()
            return
        }
        val nowElapsed = SystemClock.elapsedRealtime()
        val dtSec = if (lastPracticeTickAtMs > 0L) {
            ((nowElapsed - lastPracticeTickAtMs) / 1000.0).coerceIn(0.02, 0.25)
        } else 0.066
        lastPracticeTickAtMs = nowElapsed
        // Match the actual recorded speed at this distance along the timeline (fallback 30 km/h).
        var speedMps = 8.33
        var segIdx = 0
        var recordedKmh = 0
        if (timelineCumDist.size >= 2 && timelinePoints.size == timelineCumDist.size) {
            while (segIdx < timelineCumDist.lastIndex && timelineCumDist[segIdx + 1] < curM) segIdx++
            recordedKmh = timelinePoints[segIdx].speedKmh.coerceAtLeast(0)
            if (recordedKmh > 3) speedMps = recordedKmh / 3.6
        }
        timelineCurrentSpeedKmh = recordedKmh
        navSpeedGauge?.setSpeed(recordedKmh)
        navSpeedNum.text = if (recordedKmh > 0) recordedKmh.toString() else "--"
        val stepM = (speedMps * dtSec * timelineSpeedFactor).coerceAtLeast(0.35)
        val nextM = (curM + stepM).coerceAtMost(totalM)
        movePractice(practice.route.at(nextM), animate = true, forceHud = false)
        checkReplayAnomalies(segIdx)
        updateRidePlayerProgress(nextM, totalM)
        if (nextM >= totalM) {
            timelinePlaying = false
            lastPracticeTickAtMs = 0L
            syncReplayBarVisibility()
        }
    }

    private fun focusReplayCamera() {
        val pos = practiceRide?.position?.point?.let { GeoPoint(it.latitude, it.longitude) } ?: currentPos ?: return
        val heading = if (timelineNorthUp) 0f else timelineLastHeading
        val tilt = if (!is3dTilt) 0 else 56
        compassBtn.setHeading(heading, timelineNorthUp)
        if (mapLibreOn && mapLibreReady) {
            mapLibreWebView?.evaluateJavascript(
                "if (window.setRider) window.setRider(${pos.latitude}, ${pos.longitude}, $heading, false, $tilt, $timelineNorthUp, 0); if (window.setCamera) window.setCamera(${pos.latitude}, ${pos.longitude}, 18.2, $tilt, $heading);",
                null,
            )
        } else {
            jsEval("focusMyLocation(${pos.latitude}, ${pos.longitude}, $heading, $tilt, 18.2, ${if (timelineNorthUp) "true" else "false"});")
        }
    }

    private fun checkReplayAnomalies(segIdx: Int) {
        if (timelinePoints.isEmpty()) return
        val curr = timelinePoints[segIdx.coerceIn(0, timelinePoints.lastIndex)]
        // 1. Detect GPS lost / large time gap between consecutive recorded fixes.
        if (segIdx > 0) {
            val prev = timelinePoints[segIdx - 1]
            val gapSec = ((curr.at - prev.at) / 1000L)
            val key = "gap:${prev.at}"
            if (gapSec >= 15L && timelineSeenAnomalies.add(key)) {
                host.toast("Confidence low · GPS lost / gap (${gapSec}s)")
                return
            }
        }
        // 2. Detect logged poor GPS accuracy or phone network down near this timestamp.
        val nearby = timelineEvents.firstOrNull { ev ->
            abs(ev.atMs - curr.at) <= 6_000L && (
                ev.kind == ReplayEventKind.LOW_ACCURACY ||
                    (ev.accuracyM != null && ev.accuracyM >= 25f) ||
                    ev.detail.contains("offline", ignoreCase = true) ||
                    ev.detail.contains("network", ignoreCase = true)
                )
        } ?: return
        val evKey = "ev:${nearby.atMs}:${nearby.kind.name}"
        if (!timelineSeenAnomalies.add(evKey)) return
        val msg = when {
            nearby.detail.contains("offline", ignoreCase = true) || nearby.detail.contains("network", ignoreCase = true) ->
                "Confidence low · Phone network down"
            nearby.accuracyM != null ->
                "Confidence low · Poor GPS accuracy (±${nearby.accuracyM.toInt()} m)"
            else ->
                "Confidence low · ${nearby.detail.ifBlank { "Signal anomaly" }}"
        }
        host.toast(msg)
    }

    private fun riderCameraOffset(): Float {
        val mapView = webView ?: return 0f
        val height = mapView.height.takeIf { it > 0 } ?: return 0f
        val mapAt = IntArray(2)
        val chromeAt = IntArray(2)
        mapView.getLocationInWindow(mapAt)
        val clearance = ui.dp(38)
        val highest = if (topStack.isShown) {
            topStack.getLocationInWindow(chromeAt)
            chromeAt[1] + topStack.height - mapAt[1] + clearance
        } else clearance
        val lowest = if (bottomStack.isShown) {
            bottomStack.getLocationInWindow(chromeAt)
            chromeAt[1] - mapAt[1] - clearance
        } else height - clearance
        if (highest >= lowest) return 0f
        val target = (height * 0.63f).coerceIn(highest.toFloat(), lowest.toFloat())
        return target / height - 0.5f
    }

    private fun pushRouteProgressToJs(force: Boolean) {
        val seg = lastProgressSegIdx
        val pt = lastProgressPoint
        if (seg < 0 || pt == null || activeRoutePoints.size < 2) return
        val prev = lastJsProgressPoint
        if (!force && prev != null && distanceMeters(prev, pt) < 8.0) return
        lastJsProgressPoint = pt
        jsEval("setRouteProgress($seg, ${pt.latitude}, ${pt.longitude});")
    }

    /**
     * Finds where this route first becomes geographically distinct from every
     * alternative. Requiring a short sustained separation avoids pinning at
     * harmless polyline jitter while keeping the pin close to the real fork.
     */
    private fun firstRouteDivergencePoint(
        route: List<GeoPoint>,
        otherRoutes: List<List<GeoPoint>>,
    ): GeoPoint {
        if (route.size < 2 || otherRoutes.isEmpty()) {
            return route.getOrElse((route.size * 0.2).toInt().coerceIn(0, route.lastIndex)) { route.first() }
        }
        val sampledOthers = otherRoutes.filter { it.size >= 2 }.map { other ->
            val stride = (other.size / 180).coerceAtLeast(1)
            other.filterIndexed { index, _ -> index % stride == 0 || index == other.lastIndex }
        }
        if (sampledOthers.isEmpty()) return route[(route.size * 0.2).toInt().coerceIn(0, route.lastIndex)]

        var separatedRun = 0
        var runStart = 0
        for (i in 0 until route.lastIndex) {
            val point = route[i]
            val distinctFromEveryAlternative = sampledOthers.all { other ->
                other.minOf { candidate -> distanceMeters(point, candidate) } >= 75.0
            }
            if (distinctFromEveryAlternative) {
                if (separatedRun == 0) runStart = i
                separatedRun++
                if (separatedRun >= 3) return route[runStart]
            } else {
                separatedRun = 0
            }
        }
        // Identical or nearly identical routes have no genuine fork; keep the
        // marker away from the shared origin rather than stacking all pins there.
        return route[(route.size * 0.2).toInt().coerceIn(0, route.lastIndex)]
    }

    private fun pushRouteToJs(
        points: List<GeoPoint>,
        dest: GeoPoint,
        label: String,
        fitCamera: Boolean = !navActive,
        trafficIntervals: List<RouteTrafficLogic.TrafficInterval> = activeTrafficIntervals,
        alts: List<ComputedRoute> = routeOptions,
        chosenIndex: Int = selectedRouteIndex,
        showRouteVehicles: Boolean = routeSteps.isNotEmpty(),
        includeNormalSpans: Boolean = false,
    ) {
        val arr = JSONArray()
        for (p in points) {
            arr.put(JSONObject().put("lat", p.latitude).put("lng", p.longitude))
        }
        val spans = RouteTrafficLogic.buildColoredSpans(points.size, trafficIntervals)
        val spansArr = JSONArray()
        for (sp in spans) {
            val code = when (sp.speed) {
                RouteTrafficLogic.TrafficSpeed.SLOW -> 1
                RouteTrafficLogic.TrafficSpeed.TRAFFIC_JAM -> 2
                else -> if (includeNormalSpans) 3 else 0
            }
            if (code != 0) {
                spansArr.put(
                    JSONObject()
                        .put("s", sp.startIdx)
                        .put("e", sp.endIdx)
                        .put("c", code),
                )
            }
        }
        val activeDistM = routeDistanceM ?: points.sumDistanceMetersApprox()
        val activeDurS = routeDurationSec ?: 0
        fun formatRouteBubble(dM: Int): Pair<String, String> {
            // Keep map labels useful for comparing geometry without exposing ETA or fuel-cost estimates.
            return "Route" to formatDist(dM.toDouble())
        }
        val tiers = computeRouteTiers()
        val activeTier = tiers.getOrElse(chosenIndex) { RouteTrafficLogic.RouteTier.GREEN }
        val activeLabelObj = JSONObject()
        if (points.size >= 2 && activeDurS > 0) {
            val otherRoutePoints = alts.filterIndexed { idx, _ -> idx != chosenIndex }.map { it.points }
            val midPt = firstRouteDivergencePoint(points, otherRoutePoints)
            val (l1, l2) = formatRouteBubble(activeDistM)
            activeLabelObj
                .put("number", chosenIndex + 1)
                .put("lat", midPt.latitude)
                .put("lng", midPt.longitude)
                .put("l1", l1)
                .put("l2", l2)
                .put("tier", activeTier.code)
        }
        val altsArr = JSONArray()
        alts.forEachIndexed { idx, r ->
            if (idx != chosenIndex && r.points.size >= 2) {
                val rPts = JSONArray()
                for (p in r.points) {
                    rPts.put(JSONObject().put("lat", p.latitude).put("lng", p.longitude))
                }
                val rSpansArr = JSONArray()
                for (sp in RouteTrafficLogic.buildColoredSpans(r.points.size, r.trafficIntervals)) {
                    val code = when (sp.speed) {
                        RouteTrafficLogic.TrafficSpeed.SLOW -> 1
                        RouteTrafficLogic.TrafficSpeed.TRAFFIC_JAM -> 2
                        else -> 0
                    }
                    if (code != 0) {
                        rSpansArr.put(
                            JSONObject()
                                .put("s", sp.startIdx)
                                .put("e", sp.endIdx)
                                .put("c", code),
                        )
                    }
                }
                val otherRoutePoints = alts.filterIndexed { otherIdx, _ -> otherIdx != idx }.map { it.points }
                val altMid = firstRouteDivergencePoint(r.points, otherRoutePoints)
                val (a1, a2) = formatRouteBubble(r.distanceMeters)
                val altTier = tiers.getOrElse(idx) { RouteTrafficLogic.RouteTier.YELLOW }
                altsArr.put(
                    JSONObject()
                        .put("idx", idx)
                        .put("number", idx + 1)
                        .put("pts", rPts)
                        .put("spans", rSpansArr)
                        .put("midLat", altMid.latitude)
                        .put("midLng", altMid.longitude)
                        .put("l1", a1)
                        .put("l2", a2)
                        .put("tier", altTier.code),
                )
            }
        }
        val escaped = JSONObject.quote(label)
        val fitFlag = if (fitCamera) "true" else "false"
        val trafficKnown = trafficIntervals.isNotEmpty() || routeOptions.getOrNull(chosenIndex)?.trafficAware == true
        val fuelsArr = buildFuelMarkersJsonArray()
        val replaySegments = if (timelineClock != null) timelineGapSegments else JSONArray()
        jsEval("setRoute(${arr}, ${spansArr}, ${altsArr}, ${fuelsArr}, ${dest.latitude}, ${dest.longitude}, $escaped, $fitFlag, $lastProgressSegIdx, ${lastProgressPoint?.latitude ?: "null"}, ${lastProgressPoint?.longitude ?: "null"}, ${activeLabelObj}, $showRouteVehicles, $trafficKnown, $replaySegments);")
        if (mapLibreOn && mapLibreReady && routeOptions.getOrNull(chosenIndex)?.osm != false) {
            val mlPayload = JSONObject()
                .put("pts", arr)
                .put("spans", spansArr)
                .put("alts", altsArr)
                .put("dest", JSONObject().put("lat", dest.latitude).put("lng", dest.longitude))
                .put("fit", fitCamera)
                .put("replayGaps", replaySegments)
            mapLibreWebView?.evaluateJavascript("if (window.setRoutePayload) window.setRoutePayload($mlPayload);", null)
        }
        if (timelineClock == null) {
            pushBikeRestrictions(points, alts)
            fetchRoadLevels(points)
        }
    }

    private fun fetchRoadLevels(points: List<GeoPoint>) {
        if (roadLevelRoute == points) {
            pushRoadLevels()
            return
        }
        roadLevelRoute = points
        flyoverElevation.reset()
        flyoverHeightChange = null
        roadLevelSpans = emptyList()
        roadLevelPoints = points.map { RoadLevelOverlay.Point(it.latitude, it.longitude) }
        roadLevelDistances = FlyoverApproach.cumulativeDistances(roadLevelPoints)
        pushRoadLevels()
        val levelGeneration = ++roadLevelGen
        val levelPoints = roadLevelPoints
        if (levelPoints.size < 2) return
        Thread {
            val result = RoadLevelOverlay.fetchWithBridges(levelPoints)
            host.runOnUiThread {
                if (levelGeneration == roadLevelGen && roadLevelRoute == activeRoutePoints) {
                    roadLevelSpans = result.spans
                    AppLog.d("Flyover3D", "Overpass: ${result.status}")
                    pushRoadLevels()
                }
            }
        }.start()
    }

    private fun pushRoadLevels() {
        val json = JSONArray()
        for (span in roadLevelSpans) json.put(JSONObject()
            .put("s", span.start).put("e", span.end).put("k", span.kind).put("l", span.layer).put("w", JSONArray(span.wayIds)))
        jsEval("setRoadLevels($json);")
    }

    private fun setFlyoverLoader(show: Boolean, label: String = "Downloading 3D flyovers…", progressPct: Int? = null) {
        flyover3dLoading = show
        flyover3dLoaderText.text = label
        if (progressPct != null) {
            flyover3dProgressBar.isIndeterminate = false
            flyover3dProgressBar.progress = progressPct.coerceIn(0, 100)
        } else {
            flyover3dProgressBar.isIndeterminate = true
        }
        flyover3dLoader.visibility = if (show) View.VISIBLE else View.GONE
    }

    private var packUpdateChecking = false

    private fun startFlyoverPackDownload(isUpdate: Boolean, expectedSha: String? = null) {
        if (bundledPackLoading) {
            AppLog.d("Flyover3D", "pack download already in progress")
            return
        }
        bundledPackLoading = true
        val prefix = if (isUpdate) "Updating 3D flyovers… " else "Downloading 3D flyovers… "
        setFlyoverLoader(true, "${prefix}0%", 0)
        Thread {
            val result = FlyoverPackStore.downloadPack(host, expectedSha) { downloaded, total, pct, phase ->
                host.runOnUiThread {
                    val dlKb = downloaded / 1024L
                    val totKb = (total / 1024L).coerceAtLeast(1L)
                    val label = if (pct in 1..99) {
                        "$phase ${dlKb}/${totKb} KB ($pct%)"
                    } else {
                        phase
                    }
                    if (flyover3dOn) setFlyoverLoader(true, label, pct)
                }
            }
            host.runOnUiThread {
                bundledPackLoading = false
                if (result.ok) {
                    bundledPackPushedToJs = true
                    setFlyoverLoader(false)
                    AppLog.d("Flyover3D", "pack ready! streaming ${result.count} flyovers to WebView")
                    jsEval("if (window.loadFlyoverPack) window.loadFlyoverPack();")
                    if (mapLibreReady) {
                        mapLibreWebView?.evaluateJavascript("if (window.loadFlyoverPack) window.loadFlyoverPack(true);", null)
                    }
                    if (flyover3dOn || mapLibreOn) {
                        val verb = if (isUpdate) "updated" else "saved"
                        host.toast("3D flyover pack $verb: ${result.count} flyovers (Mumbai & Thane)")
                    }
                } else {
                    setFlyoverLoader(false)
                    AppLog.d("Flyover3D", "pack download FAILED: ${result.error}")
                    if ((flyover3dOn || mapLibreOn) && !isUpdate) host.toast("Offline flyover download failed. Live search is still enabled.")
                }
            }
        }.start()
    }

    private fun loadBundledFlyoverPackAsync() {
        if (offlineMode) return
        val status = FlyoverPackStore.localStatus(host)
        if (status.ready) {
            AppLog.d("Flyover3D", "pack already saved in app data: count=${status.count} size=${status.sizeBytes}B region=${status.region}")
            if (!bundledPackPushedToJs && mapReady) {
                bundledPackPushedToJs = true
                jsEval("if (window.loadFlyoverPack) window.loadFlyoverPack();")
            }
            if (mapLibreReady) {
                mapLibreWebView?.evaluateJavascript("if (window.loadFlyoverPack) window.loadFlyoverPack();", null)
            }
            if (!bundledPackLoading && !packUpdateChecking) {
                packUpdateChecking = true
                Thread {
                    val newSha = runCatching { FlyoverPackStore.checkRemoteUpdate(host) }.getOrNull()
                    host.runOnUiThread {
                        packUpdateChecking = false
                        if (newSha != null && !bundledPackLoading) {
                            startFlyoverPackDownload(isUpdate = true, expectedSha = newSha)
                        }
                    }
                }.start()
            }
            return
        }
        startFlyoverPackDownload(isUpdate = false)
    }

    private fun syncMapLibreOverlays() {
        val wv = mapLibreWebView ?: return
        if (!mapLibreReady) return
        wv.evaluateJavascript("if (window.setTraffic) window.setTraffic($trafficOn);", null)
        val allowed = routeOptions.getOrNull(selectedRouteIndex)?.osm != false
        val pts = if (allowed) activeRoutePoints else emptyList()
        val d = destPos.takeIf { allowed }
        if (pts.size >= 2) {
            val arr = JSONArray()
            for (p in pts) arr.put(JSONObject().put("lat", p.latitude).put("lng", p.longitude))
            val spansArr = JSONArray()
            for (sp in RouteTrafficLogic.buildColoredSpans(pts.size, activeTrafficIntervals)) {
                val code = when (sp.speed) {
                    RouteTrafficLogic.TrafficSpeed.SLOW -> 1
                    RouteTrafficLogic.TrafficSpeed.TRAFFIC_JAM -> 2
                    else -> 3
                }
                spansArr.put(JSONObject().put("s", sp.startIdx).put("e", sp.endIdx).put("c", code))
            }
            val altsArr = JSONArray()
            routeOptions.forEachIndexed { idx, r ->
                if (idx != selectedRouteIndex && r.points.size >= 2) {
                    val rPts = JSONArray()
                    for (p in r.points) rPts.put(JSONObject().put("lat", p.latitude).put("lng", p.longitude))
                    val otherRoutePoints = routeOptions.filterIndexed { otherIdx, _ -> otherIdx != idx }.map { it.points }
                    val altMid = firstRouteDivergencePoint(r.points, otherRoutePoints)
                    altsArr.put(
                        JSONObject()
                            .put("idx", idx)
                            .put("pts", rPts)
                            .put("midLat", altMid.latitude)
                            .put("midLng", altMid.longitude)
                            .put("l2", formatDist(r.distanceMeters.toDouble())),
                    )
                }
            }
            val payload = JSONObject()
                .put("pts", arr)
                .put("spans", spansArr)
                .put("alts", altsArr)
                .put("fit", false)
                .put("replayGaps", if (timelineClock != null) timelineGapSegments else JSONArray())
            if (d != null) payload.put("dest", JSONObject().put("lat", d.latitude).put("lng", d.longitude))
            wv.evaluateJavascript("if (window.setRoutePayload) window.setRoutePayload($payload);", null)
        } else {
            wv.evaluateJavascript("if (window.setRoute) window.setRoute(null);", null)
        }
        currentPos?.let { p ->
            wv.evaluateJavascript(
                "if (window.setRider) window.setRider(${p.latitude}, ${p.longitude}, $currentBearing, false, $mapLibrePitch, $northUpLocked, 0);",
                null,
            )
        }
        if (d != null) {
            wv.evaluateJavascript("if (window.setDest) window.setDest(${d.latitude}, ${d.longitude});", null)
        } else {
            wv.evaluateJavascript("if (window.setDest) window.setDest(NaN, NaN);", null)
        }
        drawHelpPins(fit = false)
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun ensureMapLibreWebView(initLat: Double, initLng: Double, initZoom: Double, initPitch: Double, initBearing: Double) {
        val existing = mapLibreWebView
        if (existing != null) {
            existing.visibility = View.VISIBLE
            val effTheme = if (satelliteOn) "satellite" else mapLibreTheme
            existing.evaluateJavascript(
                "if (window.setMapTheme) window.setMapTheme('$effTheme'); if (window.setCamera) window.setCamera($initLat, $initLng, $initZoom, $initPitch, $initBearing);",
                null,
            )
            syncMapLibreOverlays()
            return
        }
        val wv = WebView(host).apply {
            setBackgroundColor(0xFF1E2430.toInt())
            if (localRenderer) alpha = 0f
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            addJavascriptInterface(object {
                @JavascriptInterface
                fun onReady() {
                    host.runOnUiThread {
                        if (mapLibreWebView !== this@apply) return@runOnUiThread
                        mapLibreReady = true
                        this@apply.alpha = 1f
                        if (localRenderer && !importedSatellite) offlineView.visibility = View.GONE
                        updateMapStatus()
                        syncMapLibreOverlays()
                        updateCoverage(fitWhenReady)
                        fitWhenReady=false
                        mapLibreWebView?.evaluateJavascript("if (window.setFlyoversVisible) window.setFlyoversVisible($libreFlyovers);", null)
                        if (FlyoverPackStore.localStatus(host).ready) {
                            mapLibreWebView?.evaluateJavascript("if (window.loadFlyoverPack) window.loadFlyoverPack();", null)
                        }
                    }
                }

                @JavascriptInterface
                fun onRegion(index: Int) {
                    host.runOnUiThread {
                        val r=localMaps.regions.getOrNull(index) ?: return@runOnUiThread
                        ThemeDialogBuilder(host,host.dialogTheme).setTitle(r.name)
                            .setMessage("MapLibre · ${r.info.optInt("count")} resources · zoom 0–14, scalable to 20")
                            .setPositiveButton("Manage") { _,_ -> openMapManager(false) }
                            .setNegativeButton("Close",null).show()
                    }
                }

                @JavascriptInterface
                fun onPin(lat:Double,lng:Double) {
                    host.runOnUiThread {
                        if (offlineMode && !navActive && !showingCoverage && lat in -85.0..85.0 && lng in -180.0..180.0) {
                            mapLibreWebView?.evaluateJavascript("window.setDest($lat,$lng)",null)
                            host.toast("Pin · %.5f, %.5f · New routes need internet".format(lat,lng))
                        }
                    }
                }

                @JavascriptInterface
                fun onPackLoaded(count: Int) {
                    AppLog.d("Flyover3D", "MapLibre 3D loaded $count OSM flyovers")
                }

                @JavascriptInterface
                fun onCamera(lat: Double, lng: Double, zoom: Double, bearing: Double, pitch: Double) {
                    if (!mapLibreOn) return
                    cameraKnown = true
                    mapLibreLat = lat
                    mapLibreLng = lng
                    mapLibreZoom = zoom
                    mapLibreBearing = bearing
                    mapLibrePitch = pitch
                    host.runOnUiThread {
                        mapHeadingDeg = (((bearing % 360.0) + 360.0) % 360.0).toFloat()
                        compassBtn.setHeading(mapHeadingDeg, northUpLocked)
                    }
                }

                @JavascriptInterface
                fun onUserPan() {
                    host.runOnUiThread {
                        if (followScooter) {
                            followScooter = false
                            updateControlPills()
                        }
                    }
                }

                @JavascriptInterface
                fun onSelectAltRoute(idx: Int) {
                    host.runOnUiThread {
                        if (practiceRide == null && idx in routeOptions.indices && idx != selectedRouteIndex) {
                            previewRouteOption(idx)
                        }
                    }
                }

                @JavascriptInterface
                fun onHelpPinClick(index: Int) {
                    host.runOnUiThread {
                        val item = helpPins.getOrNull(index) ?: return@runOnUiThread
                        ThemeDialogBuilder(host, host.dialogTheme)
                            .setTitle(item.title)
                            .setMessage(item.subtitle)
                            .setNegativeButton("Close", null)
                            .setPositiveButton("Directions") { _, _ -> routeToHelp(item) }
                            .show()
                    }
                }

                @JavascriptInterface
                fun onThemeChanged(theme: String) {
                    host.runOnUiThread {
                        if (theme == "satellite") {
                            satelliteOn = true
                        } else {
                            satelliteOn = false
                            mapLibreTheme = if (theme == "light") "light" else "grey"
                        }
                        jsEval("setSatellite($satelliteOn);")
                        updateControlPills()
                    }
                }

                @JavascriptInterface
                fun onError(msg: String) {
                    AppLog.d("Flyover3D", "MapLibre error: $msg")
                    host.runOnUiThread {
                        if (mapLibreWebView === this@apply && !localRenderer) host.toast(msg)
                    }
                }

                @JavascriptInterface
                fun onLog(msg: String) {
                    AppLog.d("Flyover3D", msg)
                }
            }, "MapLibreBridge")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                    val u = request?.url?.toString().orEmpty()
                    if (FlyoverPackStore.isVirtualPackUrl(u)) {
                        val file = FlyoverPackStore.packFile(host)
                        if (localRenderer && !FlyoverPackStore.localStatus(host).ready) {
                            return android.webkit.WebResourceResponse("application/json", "UTF-8",
                                host.assets.open("mumbai_thane_150km_v5.json"))
                        }
                        return if (file.exists() && file.length() > 1024L) {
                            android.webkit.WebResourceResponse(
                                "application/json",
                                "UTF-8",
                                200,
                                "OK",
                                mapOf("Cache-Control" to "no-store"),
                                java.io.FileInputStream(file),
                            )
                        } else {
                            android.webkit.WebResourceResponse(
                                "application/json",
                                "UTF-8",
                                404,
                                "Not Found",
                                mapOf("Cache-Control" to "no-store"),
                                java.io.ByteArrayInputStream("{\"decks\":[]}".toByteArray(Charsets.UTF_8)),
                            )
                        }
                    }
                    localMaps.intercept(u, localRenderer)?.let { return it }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    AppLog.d("Flyover3D", "MapLibre renderer exited; crashed=${detail?.didCrash()}")
                    host.runOnUiThread {
                        if (mapLibreWebView === view) {
                            api3dContainer.removeView(view)
                            runCatching { view?.destroy() }
                            mapLibreWebView = null
                            mapLibreReady = false
                            if (mapLibreOn) {
                                updateControlPills()
                                if (localRenderer) {
                                    offlineView.visibility = View.VISIBLE
                                    syncOfflineMap()
                                } else host.toast("MapLibre stopped. Choose MapLibre again to reload it.")
                            }
                        }
                    }
                    return true
                }
            }
        }
        mapLibreWebView = wv
        val html = runCatching {
            host.assets.open("maplibre_3d.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrElse {
            AppLog.d("Flyover3D", "Missing maplibre_3d.html: ${it.message}")
            host.toast("MapLibre 3D asset missing")
            mapLibreWebView = null
            return
        }
        val config = JSONObject().put("local", localRenderer).put("lat", initLat).put("lng", initLng)
            .put("zoom", initZoom).put("pitch", initPitch).put("bearing", initBearing)
            .put("theme", mapLibreTheme).put("satellite", satelliteOn && !localRenderer)
            .put("traffic", trafficOn && !localRenderer).put("flyovers", libreFlyovers)
        if (localRenderer) {
            config.put("lightStyle", localMaps.offlineStyle("light"))
            config.put("darkStyle", localMaps.offlineStyle("grey"))
        }
        val initScript = "<script>window.__INIT__=${config.toString().replace("<", "\\u003c")};</script>"
        val injected = html.replace("</head>", "$initScript</head>")
        val mapInsertIdx = if (webView != null) 1 else 0
        api3dContainer.addView(wv, mapInsertIdx, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        wv.loadDataWithBaseURL("https://localhost/", injected, "text/html", "UTF-8", null)
    }

    private fun readMapPreferences() {
        applyTiltChange = is3dTilt != prefs.mapTilt
        is3dTilt = prefs.mapTilt
        val style = MapSettingsPanel.appearance(prefs)
        satelliteOn = style == "satellite"
        mapLibreTheme = if (satelliteOn) prefs.lastVectorAppearance else style
        flyover3dOn = prefs.elevatedMap
        libreFlyovers = prefs.elevatedMap
        trafficOn = prefs.liveTraffic
    }

    private fun syncMapPreferences() {
        if (offlineMode) {
            if (applyTiltChange && localRenderer && mapLibreReady)
                mapLibreWebView?.evaluateJavascript("window.setMapPitch(${if (is3dTilt) 48 else 0})",null)
            return
        }
        jsEval("setTraffic($trafficOn);setSatellite($satelliteOn);window.setMapVehicles(${prefs.showMapVehicles});window.setFlyover3dEnabled($flyover3dOn);")
        if (mapLibreOn && mapLibreReady) {
            val theme = if (satelliteOn) "satellite" else mapLibreTheme
            mapLibreWebView?.evaluateJavascript("window.setMapTheme('$theme');window.setFlyoversVisible($libreFlyovers);", null)
        }
        if (applyTiltChange) {
            val pitch = if(is3dTilt) 48 else 0
            jsEval("setTilt($pitch);")
            if (mapLibreOn && mapLibreReady) mapLibreWebView?.evaluateJavascript("window.setMapPitch($pitch)",null)
        }
        if (prefs.elevatedMap) loadBundledFlyoverPackAsync()
    }

    private fun showMapProviderPicker() {
        val providers = listOf(MapProvider.GOOGLE,MapProvider.MAPLIBRE)
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Map provider")
            .setSingleChoiceItems(providers.map { it.label }.toTypedArray(), prefs.onlineProvider.ordinal) { dialog, index ->
                dialog.dismiss()
                selectMapProvider(providers[index])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun selectMapProvider(provider: MapProvider) {
        layerPopupOpen = false
        if (prefs.mapProvider != provider) stopPractice()
        prefs.mapProvider = provider
        automaticFallback = needsFallback()
        readMapPreferences()
        if (provider == MapProvider.GOOGLE && !hasApiKey) {
            switchToMinimal()
            confirmAndEnter3dMode()
        } else {
            enter3dMode()
        }
        updateControlPills()
    }

    private fun applyMapProvider(fitOffline: Boolean) {
        val provider = prefs.mapProvider
        val version = if (offlineMode && satelliteOn) OfflineImagery.file(host).lastModified() else -1L
        if (version != imageryFileVersion) {
            imageryFileVersion = version
            offlineImagery = if (version > 0) OfflineImagery.load(host) else null
        }
        offlineView.setImagery(offlineImagery.takeIf { importedSatellite })
        offlineView.setLightStreets(mapLibreTheme == "light")
        if (offlineMode && !showingCoverage && currentPos == null && !cameraKnown) {
            lastReliableFix?.let { mapLibreLat=it.lat; mapLibreLng=it.lng; cameraKnown=true }
        }
        val previous = localMaps.regions.map { it.dir }
        val oldRegions = localMaps.regions.associateBy { it.dir }
        localMaps.regions = if (offlineMode) VectorRegions.list(host).map { fresh ->
            oldRegions[fresh.dir]?.takeIf { it.name == fresh.name } ?: fresh
        } else emptyList()
        legacyAvailable = offlineMode && localMaps.regions.isEmpty() && VectorRegions.hasMaps(host)
        val useLocal = offlineMode && localMaps.regions.isNotEmpty()
        offlineView.setAerial(importedSatellite || (offlineMode && satelliteOn && !useLocal))
        if (localRenderer != useLocal || (useLocal && previous != localMaps.regions.map { it.dir })) {
            if (localRenderer && !showingCoverage) restoreGoogleCamera = true
            mapLibreWebView?.let { api3dContainer.removeView(it); it.destroy() }
            mapLibreWebView=null
            mapLibreReady=false
            localRenderer=useLocal
            localMaps.missing=false
        }
        mapLibreOn = useLocal || (!offlineMode && provider == MapProvider.MAPLIBRE)
        offlineView.visibility = if (offlineMode && (!useLocal || !mapLibreReady || importedSatellite)) View.VISIBLE else View.GONE
        if (fitOffline) followScooter=false
        if (useLocal && (previous != localMaps.regions.map { it.dir })) {
            val saved=localMaps.regions
            kotlin.concurrent.thread {
                saved.forEach { it.checkResources() }
                host.runOnUiThread {
                    if (screenVisible && !host.isDestroyed) {
                        updateMapStatus()
                        if (showingCoverage) updateCoverage(false)
                    }
                }
            }
        }
        if (offlineMode) {
            webView?.evaluateJavascript("if(window.setTrafficMapVisible)window.setTrafficMapVisible(false);",null)
            webView?.visibility=View.GONE
            webView?.onPause()
            if (!useLocal) {
                mapLibreWebView?.visibility=View.GONE
                mapLibreWebView?.onPause()
                val imagery = offlineImagery
                offlineView.showVectorRegions(emptyList(), imagery?.latitude ?: mapLibreLat,
                    imagery?.longitude ?: mapLibreLng, if (imagery == null) mapLibreZoom else minOf(16.0, imagery.maxZoom.toDouble()))
                offlineView.highlight=showingCoverage
                offlineView.reload(fitOffline || currentPos == null, satelliteOn)
                syncOfflineMap()
                return
            }
        } else {
            if (hasApiKey && !mapLibreOn) ensureWebMapCreated()
            if(mapLibreOn) webView?.onPause() else webView?.onResume()
            webView?.visibility = if (mapLibreOn) View.INVISIBLE else View.VISIBLE
        }
        if (mapLibreOn) {
            if (mapLibreWebView==null) {
                val b=localMaps.regions.firstOrNull()?.info?.optJSONArray("bounds")
                val savedCenter=if (b!=null) GeoPoint((b.getDouble(1)+b.getDouble(3))/2,
                    (b.getDouble(0)+b.getDouble(2))/2) else null
                val camera=GeoPoint(mapLibreLat,mapLibreLng)
                val requested = if (cameraKnown) camera else currentPos ?: destPos ?: camera
                val anchor = if (useLocal && savedCenter != null &&
                    localMaps.regions.none { it.contains(requested.latitude, requested.longitude) }) savedCenter else requested
                if (useLocal) {
                    offlineView.highlight = showingCoverage
                    offlineView.showVectorRegions(localMaps.regions, anchor.latitude, anchor.longitude, mapLibreZoom)
                    val pos = currentPos
                    offlineView.showNavigation(activeRoutePoints.map { it.latitude to it.longitude },
                        pos?.latitude, pos?.longitude, follow = false)
                    if (fitOffline) offlineView.fitCoverage()
                }
                fitWhenReady=fitOffline
                ensureMapLibreWebView(anchor.latitude,anchor.longitude,mapLibreZoom,
                    if(is3dTilt) mapLibrePitch else 0.0,mapLibreBearing)
            } else if (!mapLibreReady && useLocal) {
                offlineView.highlight = showingCoverage
                if (fitOffline) offlineView.fitCoverage()
                fitWhenReady = fitOffline
            } else if (mapLibreReady) {
                val theme=if(satelliteOn && !offlineMode) "satellite" else mapLibreTheme
                mapLibreWebView?.evaluateJavascript("window.setMapTheme('$theme');window.setFlyoversVisible($libreFlyovers);",null)
                syncMapLibreOverlays()
                updateCoverage(fitOffline)
            }
            mapLibreWebView?.visibility=View.VISIBLE
            mapLibreWebView?.onResume()
        } else {
            mapLibreWebView?.visibility=View.GONE
            mapLibreWebView?.onPause()
            restoreCamera()
            val dest=destPos
            if (mapReady && dest!=null && activeRoutePoints.size>=2) {
                pushRouteToJs(activeRoutePoints,dest,destLabel ?: "Destination",fitCamera=false)
            }
        }
        updateMapStatus()
    }

    private fun restoreCamera() {
        if (!mapReady || !restoreGoogleCamera || mapLibreOn || offlineMode) return
        restoreGoogleCamera=false
        if (cameraKnown) jsEval("if(window.restoreCamera)window.restoreCamera($mapLibreLat,$mapLibreLng,${mapLibreZoom+1},$mapLibreBearing,$mapLibrePitch);")
    }

    private fun rememberCoverageCamera() {
        if (showingCoverage) return
        followedBeforeCoverage=followScooter
        if (cameraKnown) savedCamera=doubleArrayOf(mapLibreLat,mapLibreLng,mapLibreZoom,mapLibreBearing,mapLibrePitch)
    }

    private fun toggleCoverage() {
        if (!showingCoverage) rememberCoverageCamera()
        showingCoverage=!showingCoverage
        if (showingCoverage) {
            followScooter=false
            applyMapProvider(true)
        } else {
            followScooter=followedBeforeCoverage
            val camera=savedCamera
            savedCamera=null
            if(camera!=null) {
                mapLibreLat=camera[0]; mapLibreLng=camera[1]; mapLibreZoom=camera[2]
                mapLibreBearing=camera[3]; mapLibrePitch=camera[4]
            }
            automaticFallback=needsFallback()
            applyMapProvider(false)
            if(camera!=null && localRenderer) {
                mapLibreWebView?.evaluateJavascript("window.setCamera($mapLibreLat,$mapLibreLng,$mapLibreZoom,$mapLibrePitch,$mapLibreBearing)",null)
            }
            resume3dMap()
        }
        updateControlPills()
    }

    private fun updateCoverage(fit:Boolean) {
        if (!mapLibreReady || !localRenderer) return
        val areas=JSONArray().apply { localMaps.regions.forEach { put(it.info.put("partial",it.incomplete)) } }
        mapLibreWebView?.evaluateJavascript("window.setCoverage($areas,$showingCoverage,$fit)",null)
    }

    private fun updateMapStatus() {
        val pos = currentPos
        val area = pos?.let { rider ->
            localMaps.regions.firstOrNull { it.contains(rider.latitude, rider.longitude) }
        }
        val state = when {
            showingCoverage -> "Downloaded coverage"
            !offlineMode -> if (wasMapOffline) "No internet" else prefs.onlineProvider.label
            localRenderer && (localMaps.missing || area?.incomplete == true) -> "Offline · Partial coverage"
            importedSatellite -> "Offline · Satellite"
            localRenderer && pos != null && area == null -> "Offline · Outside coverage"
            localRenderer -> if (mapLibreReady) "Offline · MapLibre" else "Offline · Street map"
            legacyAvailable -> "Offline · Downloaded map"
            else -> "Offline · No saved map"
        }
        mapStatusChip.text = state
        mapStatusChip.contentDescription = "$state. Open map layers"
    }

    private fun syncOfflineMap() {
        if (!offlineMode) return
        updateMapStatus()
        if (mapLibreOn && mapLibreReady && !importedSatellite) return
        val pos = practiceRide?.position?.point?.let { GeoPoint(it.latitude, it.longitude) } ?: currentPos
        val riderCovered = !localRenderer || (pos != null &&
            localMaps.regions.any { it.contains(pos.latitude, pos.longitude) })
        offlineView.showNavigation(activeRoutePoints.map { it.latitude to it.longitude },
            pos?.latitude,pos?.longitude,followScooter && riderCovered)
    }

    private fun toggleFlyover3d() {
        if (offlineMode && !mapLibreOn) return
        if (mapLibreOn) {
            libreFlyovers = !libreFlyovers
            prefs.elevatedMap = libreFlyovers
            mapLibreWebView?.evaluateJavascript("if (window.setFlyoversVisible) window.setFlyoversVisible($libreFlyovers);", null)
            if (libreFlyovers) loadBundledFlyoverPackAsync()
        } else {
            if (!mapReady) {
                host.toast("Google map is still loading")
                return
            }
            flyover3dOn = !flyover3dOn
            prefs.elevatedMap = flyover3dOn
            jsEval("window.setFlyover3dEnabled($flyover3dOn);")
            if (flyover3dOn) {
                jsEval("window.requestFlyoverViewport();")
                if (flyoverZoomAvailable == false) host.toast("Zoom in to show 3D flyovers.")
                loadBundledFlyoverPackAsync()
            } else setFlyoverLoader(false)
        }
        updateControlPills()
    }

    private fun openMapManager(routeMode: Boolean) {
        layerPopupOpen = false
        updateControlPills()
        if (routeMode && routeOptions.getOrNull(selectedRouteIndex)?.osm != true) {
            host.toast("Plan the ride with MapLibre first. Google routes cannot be downloaded.")
            return
        }
        if (activeRoutePoints.size >= 2) cacheActiveRouteForOffline()
        val anchor = inspectedPlace?.point ?: currentPos ?: destPos
        host.startActivity(android.content.Intent(host, OfflineMapsActivity::class.java)
            .putExtra(OfflineMapsActivity.EXTRA_LAT, anchor?.latitude ?: Double.NaN)
            .putExtra(OfflineMapsActivity.EXTRA_LNG, anchor?.longitude ?: Double.NaN)
            .putExtra(OfflineMapsActivity.EXTRA_LABEL, "Map area")
            .putExtra(OfflineMapsActivity.EXTRA_ROUTE, routeMode))
    }

    private fun pushLiveFlyovers() {
        val decks = JSONArray()
        for (deck in flyoverTileCache.values.flatMap { it.bridges }.distinctBy { it.wayId }) {
            val points = JSONArray()
            for (p in deck.points) points.put(JSONObject().put("lat", p.lat).put("lng", p.lng))
            decks.put(JSONObject().put("id", deck.wayId).put("nd", JSONArray(deck.nodes))
                .put("pts", points).put("layer", deck.layer).put("name", deck.name)
                .put("oneWay", deck.oneWay).put("lanes", deck.lanes))
        }
        val roads = JSONArray()
        var pointBudget = 8_000
        for (road in flyoverRoadTile?.let { flyoverTileCache[it]?.groundRoads }.orEmpty()) {
            if (road.points.size > pointBudget) continue
            pointBudget -= road.points.size
            val flat = JSONArray()
            for (point in road.points) flat.put(point.lat).put(point.lng)
            roads.put(JSONArray().put(road.id).put(if (road.oneWay) 1 else 0).put(flat).put(road.priority).put(road.twoWayConfirmed))
        }
        jsEval("window.setNearbyFlyovers($decks,$roads);")
    }

    private fun loadTrafficRoads(view: RoadViewport) {
        if (offlineMode) return
        if (!screenVisible || mode != Mode.API_3D || !mapReady || !prefs.showMapVehicles ||
            trafficRoadRequest || SystemClock.elapsedRealtime() < trafficRoadRetryAt ||
            view.south !in -90.0..90.0 || view.north !in -90.0..90.0 ||
            view.west !in -180.0..180.0 || view.east !in -180.0..180.0 ||
            view.north - view.south !in 0.00001..0.04 || view.east - view.west !in 0.00001..0.04 ||
            trafficRoadViewport?.contains(view) == true
        ) return
        val pad = 0.003
        val bounds = RoadViewport(
            (view.south - pad).coerceAtLeast(-90.0), (view.west - pad).coerceAtLeast(-180.0),
            (view.north + pad).coerceAtMost(90.0), (view.east + pad).coerceAtMost(180.0),
        )
        trafficRoadRequest = true
        Thread {
            val roads = RoadLevelOverlay.fetchTrafficRoads(bounds.south, bounds.west, bounds.north, bounds.east)
            val payload = JSONArray()
            var pointBudget = 6500
            if (roads != null) {
                val centerLat = (view.north + view.south) / 2
                val centerLng = (view.east + view.west) / 2
                for (road in roads.sortedBy { road ->
                    road.points.minOf { point -> abs(point.lat - centerLat) + abs(point.lng - centerLng) }
                }) {
                    if (payload.length() >= 420) break
                    if (road.points.size > pointBudget) continue
                    pointBudget -= road.points.size
                    val flat = JSONArray()
                    for (point in road.points) flat.put(point.lat).put(point.lng)
                    payload.put(JSONArray().put(road.id).put(if (road.oneWay) 1 else 0).put(flat).put(road.priority).put(road.twoWayConfirmed))
                }
            }
            host.runOnUiThread {
                trafficRoadRequest = false
                if (roads == null) {
                    trafficRoadRetryAt = SystemClock.elapsedRealtime() + 30_000L
                } else if (mapReady && !host.isDestroyed) {
                    trafficRoadViewport = bounds
                    jsEval("window.setTrafficRoads($payload); window.requestTrafficViewport();")
                }
            }
        }.start()
    }

    private data class TrafficProbe(val id: Long, val direction: Int, val points: List<GeoPoint>)

    private fun fetchBrowseTraffic(payload: String) {
        if (offlineMode) return
        if (!screenVisible || !mapReady || !trafficOn || navActive || externalNavSnap != null ||
            !prefs.showMapVehicles || browseTrafficInFlight || !hasApiKey ||
            SystemClock.elapsedRealtime() < nextBrowseTrafficAt || prefs.isMapsManualLimitReached()
        ) return
        val requested = runCatching { JSONArray(payload) }.getOrNull() ?: return
        val probes = (0 until minOf(requested.length(), 2)).mapNotNull { index ->
            val row = requested.optJSONArray(index) ?: return@mapNotNull null
            val id = row.optLong(0)
            val direction = row.optInt(1)
            if (id <= 0 || direction !in listOf(-1, 1) || row.length() != 8) return@mapNotNull null
            val points = (2..6 step 2).map { i ->
                val lat = row.optDouble(i, Double.NaN)
                val lng = row.optDouble(i + 1, Double.NaN)
                if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return@mapNotNull null
                GeoPoint(lat, lng)
            }
            if (points.zipWithNext().any { (a, b) -> distanceMeters(a, b) !in 20.0..650.0 }) return@mapNotNull null
            TrafficProbe(id, direction, points)
        }
        if (probes.isEmpty()) return
        browseTrafficInFlight = true
        nextBrowseTrafficAt = SystemClock.elapsedRealtime() + 60_000L
        Thread {
            val results = JSONArray()
            try {
                for (probe in probes) {
                    if (prefs.isMapsManualLimitReached()) break
                    val key = apiKey
                    if (key.isEmpty()) break
                    prefs.recordMapsApiUse()
                    val route = executeComputeRoutes(key, probe.points.first(), probe.points.last(), "DRIVE",
                        requestTraffic = true, requestAlternatives = false,
                        via = listOf(probe.points[1]), trafficProbe = true).firstOrNull() ?: continue
                    if (!route.trafficAware) continue
                    val points = JSONArray()
                    for (p in route.points) points.put(JSONObject().put("lat", p.latitude).put("lng", p.longitude))
                    val spans = JSONArray()
                    for (interval in route.trafficIntervals) {
                        val code = when (interval.speed) {
                            RouteTrafficLogic.TrafficSpeed.SLOW -> 1
                            RouteTrafficLogic.TrafficSpeed.TRAFFIC_JAM -> 2
                            else -> 0
                        }
                        spans.put(JSONObject().put("s", interval.startIdx).put("e", interval.endIdx).put("c", code))
                    }
                    results.put(JSONArray().put(probe.id).put(probe.direction).put(points).put(spans))
                }
            } finally {
                host.runOnUiThread {
                    browseTrafficInFlight = false
                    if (mapReady && !host.isDestroyed) jsEval("window.setBrowseTraffic($results);")
                }
            }
        }.start()
    }

    private fun handleFlyoverViewport(lat: Double, lng: Double, zoom: Double) {
        if (!flyover3dOn || !mapReady || zoom < 14.2 || flyoverRequestInFlight ||
            lat !in -90.0..90.0 || lng !in -180.0..180.0
        ) return
        // Stable tiles with padding keep nearby joins loaded across camera changes.
        val tile = 0.02
        val row = kotlin.math.floor(lat / tile).toInt()
        val column = kotlin.math.floor(lng / tile).toInt()
        val key = "$row:$column"
        if (key in flyoverTileCache) {
            if (flyoverRoadTile != key) {
                flyoverRoadTile = key
                pushLiveFlyovers()
            }
            return
        }
        if ((flyoverRetryAt[key] ?: 0L) > SystemClock.elapsedRealtime()) return
        val south = (row * tile - tile).coerceAtLeast(-90.0)
        val west = (column * tile - tile).coerceAtLeast(-180.0)
        val north = ((row + 2) * tile).coerceAtMost(90.0)
        val east = ((column + 2) * tile).coerceAtMost(180.0)
        flyoverRequestInFlight = true
        Thread {
            val result = RoadLevelOverlay.fetchInBounds(south, west, north, east)
            host.runOnUiThread {
                flyoverRequestInFlight = false
                flyoverRetryAt.entries.removeAll { it.value <= SystemClock.elapsedRealtime() }
                if (result.status.startsWith("ok ")) {
                    flyoverTileCache[key] = result
                    flyoverRoadTile = key
                    if (flyoverTileCache.size > 24) flyoverTileCache.remove(flyoverTileCache.keys.first())
                    if (mapReady) pushLiveFlyovers()
                } else {
                    flyoverRetryAt[key] = SystemClock.elapsedRealtime() + 60_000L
                    AppLog.d("Flyover3D", "Live bridge data unavailable: ${result.status}")
                }
                if (flyover3dOn && mapReady) jsEval("window.requestFlyoverViewport();")
            }
        }.start()
    }

    private fun flyoverFor(guidance: RouteNavigator.GuidanceState, simulated: RoutePractice.Position? = null): FlyoverApproach.Hit? {
        if (guidance.offRoute || guidance.arrived || prefs.travelMode == Prefs.TRAVEL_WALK) return null
        val named = FlyoverApproach.namedAhead(routeSteps, guidance)
        val position = simulated?.point?.let { GeoPoint(it.latitude, it.longitude) } ?: lastProgressPoint
        val segment = simulated?.segment ?: lastProgressSegIdx
        val freshSnap = simulated != null || System.currentTimeMillis() - lastSnappedAtMs in 0L..4_000L
        val mapped = if (position != null && freshSnap && segment >= 0 && roadLevelRoute == activeRoutePoints) {
            FlyoverApproach.mappedAhead(roadLevelSpans, roadLevelPoints, roadLevelDistances,
                segment, RoadLevelOverlay.Point(position.latitude, position.longitude))
        } else null
        if (named != null && mapped != null && kotlin.math.abs(named.metres - mapped.metres) < 110) return named
        val mappedWithSide = if (mapped != null && abs(mapped.metres - guidance.metersToTurn) <= 55) {
            mapped.copy(side = VoiceGuidance.laneAdvice(guidance.voiceInstruction, guidance.voiceManeuver)?.side)
        } else mapped
        return listOfNotNull(named, mappedWithSide).minByOrNull { it.metres }
    }

    private fun updateFlyoverElevation(loc: Location, snapped: RouteNavigator.SnappedRoutePoint?) {
        if (!navActive || practiceRide != null || snapped == null || roadLevelRoute != activeRoutePoints) {
            flyoverHeightChange = null
            return
        }
        val start = roadLevelDistances.getOrNull(snapped.segmentIndex) ?: return
        val a = roadLevelPoints.getOrNull(snapped.segmentIndex) ?: return
        val at = start + RouteNavigator.haversineMeters(RouteNavigator.LatLngPoint(a.lat, a.lng), snapped.point)
        val bridge = roadLevelSpans.asSequence().filter { span ->
            span.kind == "bridge" && at >= roadLevelDistances[span.start] - 105 && at <= roadLevelDistances[span.end + 1] + 85
        }.minByOrNull { span -> maxOf(roadLevelDistances[span.start] - at, at - roadLevelDistances[span.end + 1], 0.0) }
        if (bridge == null) {
            flyoverElevation.reset()
            flyoverHeightChange = null
            return
        }
        val pressure = lastPressure?.takeIf { SystemClock.elapsedRealtime() - it.first in 0L..3_000L }
        val sample = if (pressure != null) FlyoverElevation.Sample(pressure.second, "Barometer")
            else loc.altitude.takeIf { loc.hasAltitude() && loc.hasVerticalAccuracy() &&
                loc.verticalAccuracyMeters <= 8f && loc.hasAccuracy() && loc.accuracy <= 25f }
                ?.let { FlyoverElevation.Sample(it, "GPS estimate") }
        flyoverHeightChange = flyoverElevation.observe(bridge.start, at < roadLevelDistances[bridge.start],
            at > roadLevelDistances[bridge.end + 1], sample)
    }

    private fun renderFlyoverCue(hit: FlyoverApproach.Hit?, showHeight: Boolean) {
        val elevation = flyoverHeightChange.takeIf { showHeight }
        val hint = when (elevation?.phase) {
            FlyoverElevation.Phase.CLIMBING -> "Flyover · Climbing ~${elevation.metres} m · ${elevation.source}"
            FlyoverElevation.Phase.DESCENDING -> "Flyover · Descending ~${elevation.metres} m · ${elevation.source}"
            FlyoverElevation.Phase.ELEVATED -> elevation.metres?.let { "Flyover · ~+$it m · ${elevation.source}" }
                ?: "Mapped elevated route"
            null -> null
        }
        val instruction = hit?.side?.let { "$it to take the ${hit.name.lowercase(Locale.ROOT)}" } ?: hit?.name
        navFlyoverPill.visibility = if (hit != null || hint != null) View.VISIBLE else View.GONE
        if (hit != null) navFlyoverPill.text = "$instruction · ${formatDist(hit.metres)}"
        else if (hint != null) navFlyoverPill.text = hint
        val point = when {
            hit?.key?.startsWith("step:") == true -> hit.key.substringAfter(':').toIntOrNull()?.let { routeSteps.getOrNull(it)?.start }
            hit?.key?.startsWith("bridge:") == true -> hit.key.substringAfter(':').toIntOrNull()
                ?.let { roadLevelPoints.getOrNull(it) }?.let { RouteNavigator.LatLngPoint(it.lat, it.lng) }
            else -> null
        }
        if (point == null || hit == null) jsEval("setFlyoverCue(null);")
        else {
            val side = when (hit.side) {
                "Keep left" -> "left"
                "Keep right" -> "right"
                else -> "ahead"
            }
            val cue = JSONObject().put("lat", point.latitude).put("lng", point.longitude)
                .put("side", side).put("label", instruction)
            jsEval("setFlyoverCue($cue);")
        }
    }

    // ---- Bike-restricted roads: preview badge, map marker, and live warning ----

    private fun bikeMode() = prefs.travelMode == Prefs.TRAVEL_BIKE

    private fun bikeRouteKey(points: List<GeoPoint>): String {
        if (points.isEmpty()) return ""
        val a = points.first()
        val b = points.last()
        return String.format(Locale.US, "%d:%.5f,%.5f:%.5f,%.5f", points.size, a.latitude, a.longitude, b.latitude, b.longitude)
    }

    private fun bikeSpansFor(points: List<GeoPoint>): List<BikeRestrictions.Span>? =
        bikeSpanCache[bikeRouteKey(points)]

    private fun bikeSpansJson(spans: List<BikeRestrictions.Span>): JSONArray {
        val arr = JSONArray()
        spans.forEach { sp ->
            arr.put(
                JSONObject()
                    .put("s", sp.start)
                    .put("e", sp.end)
                    .put("k", sp.kind)
                    .put("c", sp.confirmed)
                    .put("n", sp.name),
            )
        }
        return arr
    }

    /** Draws the cached restrictions for the active route and fetches any that are still missing. */
    private fun pushBikeRestrictions(points: List<GeoPoint>, alts: List<ComputedRoute>) {
        if (!bikeMode()) return
        bikeSpansFor(points)?.let { jsEval("setBikeRestrictions(${bikeSpansJson(it)});") }
        ensureBikeRestrictions(listOf(points) + alts.map { it.points })
    }

    /** Looks up restrictions for each route once, off the UI thread, in parallel (active first). */
    private fun ensureBikeRestrictions(routes: List<List<GeoPoint>>) {
        if (!bikeMode()) return
        val todo = routes
            .filter { it.size >= 2 }
            .map { bikeRouteKey(it) to it }
            .distinctBy { it.first }
            .filter { (key, _) -> key !in bikeSpanCache && key !in bikeFetchInFlight }
        if (todo.isEmpty()) return
        // Prefer the currently selected / active route so its card updates first.
        val ordered = todo.sortedBy { (key, _) ->
            when {
                key == bikeRouteKey(activeRoutePoints) -> 0
                else -> 1
            }
        }
        ordered.forEach { bikeFetchInFlight += it.first }
        // Parallel Overpass lookups with a small stagger so public mirrors are less likely
        // to rate-limit all three at once. Always finish the card (empty list on failure).
        ordered.forEachIndexed { index, pair ->
            val key = pair.first
            val pts = pair.second
            Thread {
                if (index > 0) {
                    try { Thread.sleep(350L * index) } catch (_: InterruptedException) {}
                }
                val spans = BikeRestrictions.fetch(pts.map { BikeRestrictions.Point(it.latitude, it.longitude) })
                    ?: emptyList()
                host.runOnUiThread {
                    bikeFetchInFlight.remove(key)
                    if (bikeSpanCache.size >= 12) bikeSpanCache.clear()
                    bikeSpanCache[key] = spans
                    onBikeSpansReady(key, spans)
                }
            }.start()
        }
    }

    private fun onBikeSpansReady(key: String, spans: List<BikeRestrictions.Span>) {
        // Refresh the open Choose Route sheet so every card leaves "Checking…" as soon as its result lands.
        if (routeOptionsDialog?.isShowing == true) {
            // Coalesce rapid parallel completions into one rebuild on the next UI tick.
            routeOptionsDialog?.window?.decorView?.removeCallbacks(refreshRouteOptionsRunnable)
            routeOptionsDialog?.window?.decorView?.post(refreshRouteOptionsRunnable)
        }
        if (key != bikeRouteKey(activeRoutePoints)) return
        jsEval("setBikeRestrictions(${bikeSpansJson(spans)});")
        if (spans.isEmpty() || navActive || externalNavSnap != null) return
        // On Google TWO_WHEELER routes, prefer confirmed OSM tags; inferred expressways are noisy.
        val forBanner = if (bikeMode()) spans.filter { it.confirmed }.ifEmpty { spans } else spans
        val label = BikeRestrictions.routeLabel(forBanner) ?: return
        val cleanAlt = routeOptions.withIndex().any { (i, r) ->
            i != selectedRouteIndex && bikeSpansFor(r.points)?.let { s ->
                s.none { it.confirmed } || s.isEmpty()
            } == true
        }
        val tail = if (cleanAlt) " Another route avoids it." else if (routeOptions.size > 1) " Check the other routes." else ""
        showBikeBanner("$label.$tail", autoHideMs = 0L)
    }

    private fun showBikeBanner(text: String, autoHideMs: Long) {
        bikeBannerText.text = text
        bikeBanner.visibility = View.VISIBLE
        updateRightControlsTopMargin(navActive || externalNavSnap != null)
        bikeBanner.removeCallbacks(bikeBannerHide)
        if (autoHideMs > 0L) bikeBanner.postDelayed(bikeBannerHide, autoHideMs)
    }

    private val bikeBannerHide = Runnable { hideBikeBanner() }

    private fun hideBikeBanner() {
        bikeBanner.removeCallbacks(bikeBannerHide)
        if (bikeBanner.visibility != View.GONE) {
            bikeBanner.visibility = View.GONE
            updateRightControlsTopMargin(navActive || externalNavSnap != null)
        }
    }

    /** Warns once per restricted stretch when it is within [BikeRestrictions.WARN_DISTANCE_M] ahead. */
    private fun checkBikeRestrictionAhead() {
        if (!(navActive || externalNavSnap != null) || !bikeMode()) return
        val pts = activeRoutePoints
        val seg = lastProgressSegIdx
        val here = lastProgressPoint ?: return
        if (pts.size < 2 || seg < 0) return
        val key = bikeRouteKey(pts)
        if (key != bikeWarnRouteKey) {
            bikeWarnRouteKey = key
            bikeWarnTracker.reset()
        }
        val spans = bikeSpanCache[key]
        if (spans == null) {
            ensureBikeRestrictions(listOf(pts))
            return
        }
        if (spans.isEmpty()) return
        val navPts = bikeNavPoints?.takeIf { it.first == key }?.second
            ?: pts.map { BikeRestrictions.Point(it.latitude, it.longitude) }.also { bikeNavPoints = key to it }
        val hit = BikeRestrictions.nextAhead(
            spans, navPts, seg, BikeRestrictions.Point(here.latitude, here.longitude),
        ) ?: return
        if (!bikeWarnTracker.shouldWarn(hit)) return
        val text = BikeRestrictions.warningText(hit)
        showBikeBanner(text, autoHideMs = 20_000L)
        applyVoiceSettings()
        voice.announce(text)
    }

    private fun List<GeoPoint>.sumDistanceMetersApprox(): Int {
        if (size < 2) return 0
        var total = 0.0
        for (i in 0 until lastIndex) {
            total += distanceMeters(this[i], this[i + 1])
        }
        return total.toInt()
    }

    private fun buildFuelMarkersJsonArray(): JSONArray {
        val fuelsArr = JSONArray()
        val cps = activeFuelPlan?.checkpoints ?: return fuelsArr
        for (cp in cps) {
            fuelsArr.put(
                JSONObject()
                    .put("lat", cp.point.latitude)
                    .put("lng", cp.point.longitude)
                    .put("bars", cp.barsRemaining)
                    .put("km", String.format(Locale.US, "%.0fkm", cp.atKmFromOrigin))
                    .put("color", cp.colorHex),
            )
        }
        return fuelsArr
    }

    private fun pushFuelMarkersToJs() {
        val markers = if (fuelEstimateVisible) buildFuelMarkersJsonArray() else JSONArray()
        jsEval("setFuelMarkers($markers);")
    }

    private fun resume3dMap() {
        if (!offlineMode && !mapLibreOn) webView?.onResume()
        if (mapReady) jsEval("window.setTrafficMapVisible(${!mapLibreOn && !offlineMode});")
        startCompassUpdates()
        val hasLoc = hasLocationPermission()
        permissionBanner.visibility = if (hasLoc) View.GONE else View.VISIBLE
        listenerBanner.visibility = if (host.hasListenerAccess()) View.GONE else View.VISIBLE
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
        if (mapReady) jsEval("window.setTrafficMapVisible(false);")
        webView?.onPause()
        mapLibreWebView?.onPause()
    }

    // ---- Minimal HUD rendering (0 API uses) -------------------------------

    private fun refreshMinimal() {
        val nav = NavRepository.current
        val live = DashService.liveBike
        val art = nav?.let { TurnArt.of(it.icon) }
        minTurnRing.set(art, nav?.metersToTurn)
        val tMode = prefs.travelMode
        val modeBadge = "${travelModeIcon(tMode)} ${travelModeBadge(tMode)}"
        minListenerBanner.visibility = if (host.hasListenerAccess()) View.GONE else View.VISIBLE
        val parkedInfo = Parking.get(host)
        val parkedOrigin = parkedInfo?.place
        val resolvingParkedName = parkedInfo != null && parkedOrigin.isNullOrBlank()
        minOriginLabel.clearAnimation()
        minOriginLabel.text = when {
            !hasLocationPermission() -> "🔵 Your location · Tap to allow GPS"
            currentPos != null && !parkedOrigin.isNullOrBlank() -> "🔵 Your location · Near $parkedOrigin"
            resolvingParkedName -> "↻ Finding parked building name…"
            currentPos != null -> "🔵 Your location · ${String.format(Locale.US, "%.4f, %.4f", currentPos!!.latitude, currentPos!!.longitude)}"
            else -> "🔵 Your location · Tap to locate GPS"
        }
        if (resolvingParkedName) {
            minOriginLabel.startAnimation(RotateAnimation(0f, 360f, android.view.animation.Animation.RELATIVE_TO_SELF, 0.5f, android.view.animation.Animation.RELATIVE_TO_SELF, 0.5f).apply {
                duration = 1100L
                repeatCount = android.view.animation.Animation.INFINITE
                interpolator = LinearInterpolator()
            })
        }
        minSearchInput.hint = if (hasApiKey) "Search destination (Places + ETA)" else "Search place (0 API · Geocoder)"

        val is24 = DateFormat.is24HourFormat(host)
        val clockFmt = DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a", Locale.US)

        if (nav != null) {
            val rerouting = nav.status == SuzukiFrames.NavStatus.REROUTING
            minStatusPill.text = when {
                rerouting -> "REROUTING · $modeBadge"
                nav.isInApp -> if (mode == Mode.API_3D) "IN-APP 3D · $modeBadge" else "IN-APP HUD · $modeBadge"
                else -> "SYNCED · GOOGLE MAPS"
            }
            minStatusPill.setTextColor(if (rerouting) Palette.WARN else Palette.OK)
            minStatusPill.background = ui.rounded(if (rerouting) Palette.WARN_BG else Palette.OK_BG, 10)
            minTurnDistance.text = nav.metersToTurn?.let { formatDist(it) } ?: "--"
            minTurnDistance.setTextColor(Palette.TEXT)
            minInstruction.text = nav.instruction?.takeIf { it.isNotBlank() }
                ?: nav.icon?.label
                ?: "Follow the route"
            val destOrRoad = nav.destinationHint?.let { "To: $it" }
                ?: destLabel?.takeIf { nav.isInApp }?.let { "To: $it" }
                ?: nav.roadHint?.let { "Towards $it" }
            if (!destOrRoad.isNullOrBlank()) {
                minDestText.text = destOrRoad
                minDestText.visibility = View.VISIBLE
            } else {
                minDestText.visibility = View.GONE
            }
            minEtaText.text = nav.eta?.format(clockFmt) ?: "--"
            val durStr = nav.remainingSeconds?.takeIf { it > 0 }?.let { RouteNavigator.formatDuration(it) }
            val distStr = nav.remainingMeters?.let { formatDist(it) }
            minRemainText.text = listOfNotNull(durStr, distStr).joinToString(" · ").ifEmpty { "--" }
        } else if (destPos != null) {
            minStatusPill.text = "PLANNED · $modeBadge"
            minStatusPill.setTextColor(Palette.ACCENT_SOFT)
            minStatusPill.background = ui.rounded(Palette.ACCENT_BG, 10)
            minTurnDistance.text = routeDistanceM?.let { formatDist(it.toDouble()) } ?: "--"
            minTurnDistance.setTextColor(Palette.TEXT)
            minInstruction.text = destLabel?.let { "Route ready to $it" } ?: "Route ready"
            minDestText.text = routeStatusNote ?: "Tap Open Google Maps or Start Nav in 3D Map"
            minDestText.visibility = View.VISIBLE
            val secs = routeDurationSec
            minEtaText.text = if (secs != null) LocalTime.now().plusSeconds(secs.toLong()).format(clockFmt) else "--"
            val durStr = secs?.takeIf { it > 0 }?.let { RouteNavigator.formatDuration(it) }
            val distStr = routeDistanceM?.let { formatDist(it.toDouble()) }
            minRemainText.text = listOfNotNull(durStr, distStr).joinToString(" · ").ifEmpty { "--" }
        } else {
            minStatusPill.text = "IDLE · $modeBadge"
            minStatusPill.setTextColor(Palette.MUTED)
            minStatusPill.background = ui.rounded(Palette.INSET, 10)
            minTurnDistance.text = "--"
            minTurnDistance.setTextColor(Palette.MUTED)
            val parked = Parking.get(host)?.place
            minInstruction.text = parked?.let { "Parked near $it · Start Google Maps or set a route in 3D Map" }
                ?: "Start Google Maps or pick a route in 3D Map — live turns & ETA sync here"
            minDestText.visibility = View.GONE
            minEtaText.text = "--"
            minRemainText.text = "--"
        }
        minEndBtn.visibility = if (nav != null || destPos != null) View.VISIBLE else View.GONE
        minSpeedText.text = live?.let { "${it.speedKmh} km/h" } ?: "--"

        val currentVoiceMode = if (!navActive && externalNavSnap?.externalVoiceMode != null) {
            externalNavSnap!!.externalVoiceMode!!
        } else {
            prefs.voiceMode
        }
        minTravelModeButtons.forEach { (mVal, btn) ->
            val selected = mVal == tMode
            btn.background = if (selected) ui.accentGradient(9) else null
            btn.setTextColor(if (selected) Palette.ON_ACCENT else Palette.MUTED)
        }
        minVoiceButtons.forEach { (vVal, btn) ->
            val selected = vVal == currentVoiceMode
            btn.background = if (selected) ui.accentGradient(9) else null
            btn.setTextColor(if (selected) Palette.ON_ACCENT else Palette.MUTED)
        }
        minOpenMapsBtn.text = if (destPos != null) {
            "Navigate in Google Maps (${travelModeIcon(tMode)} ${travelModeShortLabel(tMode)})"
        } else {
            "Open Google Maps (${travelModeIcon(tMode)} ${travelModeShortLabel(tMode)})"
        }

        val badge = prefs.mapsQuotaBadge()
        minQuotaStatus.text = if (hasApiKey) {
            "Minimal HUD routes via 0-API OSRM or Google Maps notifications. 3D Map uses Routes API ($badge · Key ${prefs.mapsApiKeys.indexOf(apiKey).let { if (it >= 0) it + 1 else 1 }}/${prefs.mapsApiKeys.size} · auto-rotates on 429)."
        } else {
            "Minimal HUD needs 0 API keys. Add key(s) in Settings › Dash (on-device only) to unlock 3D API Map."
        }
        minSwitch3dBtn.text = "Map provider"
        minMusicStrip.view.visibility = if (prefs.showMusicBar) View.VISIBLE else View.GONE
        refreshFuelUi()
        updateSearchBarsState()
    }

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
            val pt = GeoPoint(best.latitude, best.longitude)
            rawGpsPos = pt
            currentPos = pt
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
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            if (runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)) {
                runCatching { lm.requestLocationUpdates(LocationManager.FUSED_PROVIDER, 350L, 0f, locationListener, Looper.getMainLooper()) }
            }
        }
        if (runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
            runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 350L, 0f, locationListener, Looper.getMainLooper()) }
        }
        if (runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) {
            runCatching { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2_000L, 5f, locationListener, Looper.getMainLooper()) }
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
        val rotSensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
            ?: return
        val magSensor = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        sm.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let { sensor ->
            runCatching { sm.registerListener(pressureListener, sensor, SensorManager.SENSOR_DELAY_NORMAL) }
        }
        compassListening = true
        runCatching { sm.registerListener(compassListener, rotSensor, SensorManager.SENSOR_DELAY_UI) }
        magSensor?.let { runCatching { sm.registerListener(compassListener, it, SensorManager.SENSOR_DELAY_UI) } }
    }

    private fun stopCompassUpdates() {
        if (!compassListening) return
        compassListening = false
        val sm = host.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        runCatching { sm.unregisterListener(compassListener) }
        runCatching { sm.unregisterListener(pressureListener) }
        lastPressure = null
    }

    private fun rideInProgress(): Boolean =
        navActive || externalNavSnap != null || currentSpeedKmh >= 4 ||
            DashService.liveBike != null || com.mayureshraval.accessnav.trips.TripLog.isRiding(host)

    private fun maybePromptCompassCalibration() {
        if (!viewsReady || !screenVisible || mode != Mode.API_3D || lowAccuracyPrompted ||
            calDialog?.isShowing == true || rideInProgress() || searchInput.hasFocus()) return
        if (!OrientationMath.needsFigure8Calibration(compassAccuracy, lastMagUt)) return
        lowAccuracyPrompted = true
        showCompassCalibrationDialog()
    }

    private fun refreshCompassCalUi() {
        if (!viewsReady) return
        val low = OrientationMath.needsFigure8Calibration(compassAccuracy, lastMagUt)
        val riding = rideInProgress()
        compassCalPill.visibility = if (low && !riding) View.VISIBLE else View.GONE
        val stView = calStatusView ?: return
        if (riding) {
            calDialog?.dismiss()
            return
        }
        val accText = when (compassAccuracy) {
            SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "High ✓"
            SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "Medium"
            SensorManager.SENSOR_STATUS_ACCURACY_LOW -> "Low (Calibrate ∞)"
            else -> "Unreliable (Calibrate ∞)"
        }
        val mountMode = if (compassUprightMode) "Upright / Handlebar (${compassPitchDeg.toInt()}°)" else "Flat / Angled (${compassPitchDeg.toInt()}°)"
        val magStr = lastMagUt?.let { "${it.toInt()} µT" } ?: "-- µT"
        stView.text = "Accuracy: $accText\nOrientation: $mountMode\nField: $magStr · Offset: ${compassBiasDeg.toInt()}°"
        stView.setTextColor(if (compassAccuracy >= SensorManager.SENSOR_STATUS_ACCURACY_HIGH) 0xFF4ADE80.toInt() else Palette.WARN)
        val usable = compassAccuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM && !low && lastMagUt != null
        val now = android.os.SystemClock.elapsedRealtime()
        if (!usable) accurateSince = 0L
        else if (accurateSince == 0L) accurateSince = now
        val calibrated = usable && now - accurateSince >= 650L
        calFigView?.setCalibrated(calibrated)
        if (calibrationCompletionArmed && !calibrationFeedbackSent && calibrated && calDialog?.isShowing == true) {
            calibrationFeedbackSent = true
            calibrationCompletionArmed = false
            vibrateCalibrationComplete()
        }
        if (calibrated) {
            stView.text = "Compass ready ✓\nOrientation: $mountMode\nField: $magStr · Offset: ${compassBiasDeg.toInt()}°"
            stView.setTextColor(0xFF4ADE80.toInt())
        }
    }

    private fun vibrateCalibrationComplete() {
        runCatching {
            val vibrator = host.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(120L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(120L)
            }
        }.onFailure { AppLog.d("Maps", "Calibration haptic unavailable: ${it.message}") }
    }

    private fun showCompassCalibrationDialog() {
        if (calDialog?.isShowing == true) return
        if (rideInProgress()) {
            host.toast("Park and end the ride before calibrating the compass")
            return
        }
        accurateSince = 0L
        val figView = Figure8CalibrationView(ui.ctx, ui::dp)
        calibrationCompletionArmed = OrientationMath.needsFigure8Calibration(compassAccuracy, lastMagUt)
        calibrationFeedbackSent = false
        val statusText = ui.text("", 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM).apply {
            gravity = Gravity.CENTER
        }
        calFigView = figView
        calStatusView = statusText
        val box = ui.vstack(
            10,
            ui.text(
                "Tilt and move your phone in a Figure-8 (∞) pattern twice to recalibrate the compass for handlebar or hand tilt.",
                13f,
                Palette.MUTED,
            ).apply { gravity = Gravity.CENTER },
            figView,
            statusText,
        ).apply {
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(4))
        }
        calDialog = ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Calibrate Compass (Figure 8)")
            .setView(box)
            .setPositiveButton("Done") { d, _ ->
                d.dismiss()
            }
            .setNeutralButton("Reset Bias") { _, _ ->
                compassBiasDeg = 0f
                lastCompassDeg = -1f
                refreshCompassCalUi()
                host.toast("Compass mounting bias reset")
            }
            .setOnDismissListener {
                calDialog = null
                calStatusView = null
                calFigView = null
                calibrationCompletionArmed = false
            }
            .show()
        refreshCompassCalUi()
    }

    private fun onGpsLocation(loc: Location) {
        val nowMs = System.currentTimeMillis()
        val isGps = loc.provider == LocationManager.GPS_PROVIDER ||
            (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S && loc.provider == LocationManager.FUSED_PROVIDER)
        val acc = if (loc.hasAccuracy()) loc.accuracy else 999f
        val rawPt = GeoPoint(loc.latitude, loc.longitude)
        if (navActive) destPos?.let { dest ->
            trackArrivalDestination(dest)
            val at = loc.elapsedRealtimeNanos / 1_000_000L
            if (SystemClock.elapsedRealtime() - at in 0L..8_000L) {
                val speed = if (isGps && acc <= 35f && loc.hasSpeed() &&
                    (!loc.hasSpeedAccuracy() || loc.speedAccuracyMetersPerSecond <= 2f)
                ) (loc.speed * 3.6).takeIf { it.isFinite() && it >= 0.0 } else null
                arrivalCheck.observe(ArrivalCheck.Fix(
                    at, rawPt.toNav(), distanceMeters(rawPt, dest), acc, speed,
                    loc.altitude.takeIf { isGps && loc.hasAltitude() && it.isFinite() },
                    loc.verticalAccuracyMeters.takeIf { isGps && loc.hasVerticalAccuracy() },
                ))
            }
        }
        // Reject choppy cell/Wi-Fi triangulation jumps whenever we have a recent GPS lock or poor accuracy.
        if (!isGps && (nowMs - lastGoodGpsAtMs < 10_000L || acc > 45f)) return
        if (acc > 65f && rawGpsPos != null) return
        if (isGps && acc <= 35f) lastGoodGpsAtMs = nowMs
        if (OfflineNavFallback.shouldAcceptReliablePosition(acc)) {
            val fix = ReliablePosition(
                lat = loc.latitude,
                lng = loc.longitude,
                accuracyM = acc,
                bearingDeg = loc.bearing.takeIf { loc.hasBearing() },
                speedMps = loc.speed.takeIf { loc.hasSpeed() },
                atMs = nowMs,
            )
            lastReliableFix = fix
            if (nowMs - lastReplayGpsLogAtMs >= 10_000L) {
                OfflineRouteCache.saveReliableFix(host, fix)
            }
        }
        RouteRecorder.recordingId?.let { tripId ->
            if (acc >= 25f || nowMs - lastReplayGpsLogAtMs >= 10_000L) {
                lastReplayGpsLogAtMs = nowMs
                RideEventLog.append(
                    host,
                    tripId,
                    ReplayEvent(
                        atMs = nowMs,
                        lat = loc.latitude,
                        lng = loc.longitude,
                        speedKmh = if (loc.hasSpeed()) (loc.speed * 3.6f).toInt() else currentSpeedKmh,
                        accuracyM = acc,
                        kind = if (acc >= 25f) ReplayEventKind.LOW_ACCURACY else ReplayEventKind.GPS_FIX,
                        detail = if (acc >= 25f) "Poor GPS accuracy (±${acc.toInt()} m)" else "GPS fix",
                    ),
                )
            }
        }

        rawGpsPos = rawPt
        val spd = if (loc.hasSpeed()) (loc.speed * 3.6f).toInt() else 0
        currentSpeedKmh = spd

        val gpsCourse = loc.bearing.takeIf { loc.hasBearing() && spd >= 8 }
        if (practiceRide != null) {
            // Keep the real position current, but never snap a live fix to a historical route.
            currentPos = rawPt
            currentGpsBearing = gpsCourse
            if (gpsCourse != null) currentBearing = gpsCourse
            return
        }
        val routeNavPoints = activeRoutePoints.map { it.toNav() }
        val snapped = if (routeNavPoints.size >= 2 && acc <= 25f) {
            // Keep matching near the last segment instead of globally jumping to
            // a crossing/parallel leg elsewhere on the route.
            RouteNavigator.snapToRoute(
                pos = rawPt.toNav(),
                points = routeNavPoints,
                maxSnapMeters = (acc.toDouble() * 1.1).coerceIn(16.0, 26.0),
                previousSegmentIndex = lastProgressSegIdx.takeIf { it >= 0 },
                travelBearingDeg = gpsCourse,
            )
        } else {
            null
        }
        updateFlyoverElevation(loc, snapped)
        currentPos = if (snapped != null) {
            val sp = GeoPoint(snapped.point.latitude, snapped.point.longitude)
            lastProgressSegIdx = snapped.segmentIndex
            lastProgressPoint = sp
            lastSnappedPosition = sp
            lastSnappedAtMs = nowMs
            sp
        } else {
            // A moderately inaccurate fix can briefly fall outside the strict
            // 12m snap gate. Hold the last road-locked marker only while the fix
            // remains plausible and the previous snap is no more than 4s old.
            val held = lastSnappedPosition?.takeIf { previous ->
                lastProgressSegIdx >= 0 && routeNavPoints.size >= 2 &&
                    RouteNavigator.shouldRetainLastSnappedPosition(
                        rawPosition = rawPt.toNav(),
                        lastSnappedPosition = previous.toNav(),
                        snapAgeMs = nowMs - lastSnappedAtMs,
                        accuracyMeters = acc,
                        speedMetersPerSecond = if (loc.hasSpeed()) loc.speed else 0f,
                    )
            }
            // Accurate off-route fixes and implausible jumps remain visible as raw GPS.
            held ?: rawPt
        }
        currentGpsBearing = when {
            snapped != null && spd >= 4 -> snapped.bearingDeg
            loc.hasBearing() && spd >= 4 -> loc.bearing
            else -> null
        }
        if (snapped != null && spd >= 4) {
            currentBearing = snapped.bearingDeg
        } else if (loc.hasBearing() && (spd >= 4 || !compassListening)) {
            currentBearing = loc.bearing
        }
        val authBearing = snapped?.bearingDeg ?: if (loc.hasBearing()) loc.bearing else null
        if (spd >= 8 && authBearing != null && lastRawCompassDeg >= 0f) {
            compassBiasDeg = OrientationMath.updateBiasOffset(compassBiasDeg, authBearing, lastRawCompassDeg, spd)
        }

        if (navActive) {
            if (nowMs - lastNavHeartbeatMs >= 20_000L) {
                lastNavHeartbeatMs = nowMs
                prefs.navAliveAtMs = nowMs
            }
            // A bad fix (e.g. in a basement car park) must never take the app down.
            try {
                updateInAppGuidance()
            } catch (e: Exception) {
                AppLog.d("Maps", "Guidance update failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        if (practiceRide == null) checkBikeRestrictionAhead()
        if (mode == Mode.API_3D) {
            updateScooterOnMap(animate = followScooter)
            refresh3dHud()
        }
        if (externalNavSnap != null && !navActive && isGps && acc <= 18f && activeRoutePoints.size >= 2) {
            val routeSnap = RouteNavigator.snapToRoute(rawPt.toNav(), activeRoutePoints.map { it.toNav() }, maxSnapMeters = 22.0)
            val lateralMeters = routeSnap?.let {
                distanceMeters(rawPt, GeoPoint(it.point.latitude, it.point.longitude))
            } ?: Double.POSITIVE_INFINITY
            val headingMismatch = routeSnap != null && loc.hasBearing() && spd >= 8 &&
                abs(((loc.bearing - routeSnap.bearingDeg + 540f) % 360f) - 180f) > 55f
            // Two consecutive accurate GPS fixes off the route, too far laterally from its centreline,
            // or travelling against the route's direction trigger a fresh route preview.
            val offRouteFix = routeSnap == null || lateralMeters > 12.0 || headingMismatch
            externalOffRouteFixes = if (offRouteFix) externalOffRouteFixes + 1 else 0
            if (externalOffRouteFixes >= 2) externalReroutePending = true
            val target = destPos
            if (!offRouteFix && target != null && hasApiKey && routeSteps.isNotEmpty() &&
                !trafficRefreshInFlight && nowMs - lastAltCheckAtMs >= 60_000L &&
                prefs.travelMode != Prefs.TRAVEL_WALK && !prefs.isMapsManualLimitReached()
            ) {
                lastAltCheckAtMs = nowMs
                refreshTrafficDuringNav(rawPt, target, externalNavSnap?.remainingMeters?.toInt() ?: 0)
            }
        }
        if (externalReroutePending && externalNavSnap != null && isGps && acc <= 25f) {
            maybeAutoRerouteSyncedRoute(externalNavSnap!!, distanceIncreased = false, freshGpsFix = true)
        }
        if ((navActive || externalNavSnap != null) && nowMs - lastFuelUpdateMs >= 15_000L) {
            updateFuelPredictionAndPumpCheck(checkPumps = false)
        } else if (destPos != null || activeFuelPlan != null) refreshE20PriceIfNeeded()
    }

    private fun togglePinDropMode() {
        if (pinDropMode) {
            exitPinDropMode()
        } else {
            hideSuggestions()
            hideKeyboard()
            pinDropMode = true
            pinOverlay.visibility = View.VISIBLE
            pinBanner.visibility = View.VISIBLE
            topStack.elevation = ui.dp(24).toFloat()
            topStack.bringToFront()
            jsEval("setPinMode(true);")
            updateControlPills()
        }
    }

    private fun exitPinDropMode() {
        if (!pinDropMode) return
        pinDropMode = false
        pinOverlay.visibility = View.GONE
        pinBanner.visibility = View.GONE
        jsEval("setPinMode(false);")
        updateControlPills()
    }

    private fun confirmCenterPin() {
        jsEval("confirmCenterPin();")
    }

    private fun setSheetExpanded(expanded: Boolean) {
        if (sheetExpanded == expanded && bottomSheet.translationY == 0f) return
        sheetExpanded = expanded
        bottomSheet.animate().cancel()
        bottomSheet.animate()
            .translationY(0f)
            .setDuration(190L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        if (expanded) {
            sheetDrawerContent.alpha = 0f
            sheetDrawerContent.visibility = View.VISIBLE
            sheetDrawerContent.animate()
                .alpha(1f)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else {
            sheetDrawerContent.animate().cancel()
            sheetDrawerContent.alpha = 1f
            sheetDrawerContent.visibility = View.GONE
        }
        updateControlPills()
        refresh3dHud()
    }

    private fun toggleCompassMode() {
        if (practiceRide != null) {
            timelineNorthUp = !timelineNorthUp
            northUpLocked = timelineNorthUp
            focusReplayCamera()
            host.toast(if (timelineNorthUp) "Compass: North-up" else "Compass: Following bearing")
            return
        }
        northUpLocked = !northUpLocked
        if (northUpLocked) {
            jsEval("setCameraHeading(0);")
            if (mapLibreOn && mapLibreReady) {
                mapLibreWebView?.evaluateJavascript("if (window.setHeading) window.setHeading(0);", null)
            }
            mapHeadingDeg = 0f
            compassBtn.setHeading(0f, true)
            host.toast("Compass: North-up (tap again to follow)")
        } else {
            followScooter = true
            seedInitialLocation()
            updateScooterOnMap(animate = true)
            compassBtn.setHeading(mapHeadingDeg, false)
            host.toast("Compass: Following bearing")
        }
        updateControlPills()
    }

    private fun selectTravelMode(modeVal: Int) {
        val clamped = modeVal.coerceIn(Prefs.TRAVEL_BIKE, Prefs.TRAVEL_WALK)
        if (prefs.travelMode == clamped) return
        prefs.travelMode = clamped
        jsEval("setTravelMode($clamped);")
        updateControlPills()
        val dest = destPos
        if (dest != null && externalNavSnap == null) {
            if (mode == Mode.MINIMAL) {
                previewMinimalDestination(
                    target = dest,
                    label = destLabel ?: "Destination",
                    placeId = destPlaceId,
                    queryText = destQueryText,
                    launchExternal = false,
                )
            } else {
                setDestination(
                    dest,
                    destLabel ?: "Destination",
                    keepNavState = navActive,
                    placeId = destPlaceId,
                    queryText = destQueryText,
                    photoNames = destPhotoNames,
                )
            }
        } else {
            refresh3dHud()
            refreshMinimal()
        }
        val extra = if (externalNavSnap != null) " · Tap Open Maps to switch mode in Google Maps" else ""
        host.toast("Route mode: ${travelModeIcon(clamped)} ${travelModeShortLabel(clamped)}$extra")
    }

    private fun selectVoiceMode(modeVal: Int, closePopup: Boolean) {
        val clamped = modeVal.coerceIn(Prefs.VOICE_MUTE, Prefs.VOICE_CONCISE)
        prefs.voiceMode = clamped
        val ext = if (!navActive) externalNavSnap else null
        if (ext != null) {
            voice.reset()
            if (clamped == Prefs.VOICE_CONCISE) {
                if (closePopup) voicePopupOpen = false
                updateControlPills()
                refreshMinimal()
                host.toast("Concise voice is available in in-app navigation; Google Maps voice is unchanged")
                return
            }
            val sent = NavRepository.sendExternalVoiceAction(clamped)
            if (closePopup) voicePopupOpen = false
            updateControlPills()
            refreshMinimal()
            host.toast(if (sent) "Synced Google Maps voice: ${VoiceGuidance.modeLabel(clamped)}" else "Google Maps voice locked (change in Maps app)")
            return
        }
        voice.mode = clamped
        if (closePopup) voicePopupOpen = false
        updateControlPills()
        refreshMinimal()
        host.toast("Voice: ${VoiceGuidance.modeLabel(clamped)}")
    }

    private fun confirmMinimalModeWarning() {
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Switch to Minimal HUD?")
            .setMessage(
                "Minimal HUD hides the 3D Google Map view and uses a separate 0-API engine (free OSRM routing & Google Maps notifications).\n\n" +
                    "3D map tiles and Google Maps API quota are paused while Minimal HUD is open.",
            )
            .setPositiveButton("Switch to Minimal") { _, _ -> prefs.minimalExplicit=true; switchToMinimal() }
            .setNegativeButton("Keep 3D Map", null)
            .show()
    }

    private fun onMusicCircleClick() {
        val show = !prefs.showMusicBar
        prefs.showMusicBar = show
        musicStrip.view.animate().cancel()
        if (show) {
            musicStrip.view.alpha = 0f
            musicStrip.view.visibility = View.VISIBLE
            musicStrip.view.animate().alpha(1f).setDuration(120L).start()
        } else {
            musicStrip.view.visibility = View.GONE
            musicStrip.view.alpha = 1f
        }
        updateControlPills()
    }

    private fun isRouteLocked(): Boolean = destPos != null || externalNavSnap != null || navActive

    private fun clearSearchInputsOnly() {
        suppressMinSearchWatch = true
        minSearchInput.setText("")
        suppressMinSearchWatch = false
        suppressSearchWatch = true
        searchInput.setText("")
        suppressSearchWatch = false
        minSearchClearBtn.visibility = View.GONE
        searchClearBtn.visibility = View.GONE
    }

    private fun clearSearchAndRoute() {
        searchEditingWhileLocked = false
        hideSuggestions()
        hideMinimalSuggestions()
        hideKeyboard()
        clearSearchInputsOnly()
        destPlaceId = null
        destQueryText = null
        destPhotoNames = emptyList()
        inspectedPlace = null
        inspectReqGen++
        photoFetchGen++
        applyDestPhotos(emptyList())
        jsEval("clearInspectPin();")
        if (isRouteLocked()) {
            onClearOrStopTapped()
        } else {
            updateSearchBarsState()
            refresh3dHud()
        }
    }

    private fun beginEditingLockedSearch(inp: EditText, clearFirst: Boolean = false) {
        if (!isRouteLocked()) return
        searchEditingWhileLocked = true
        if (clearFirst) {
            if (inp === searchInput) {
                suppressSearchWatch = true
                inp.setText("")
                suppressSearchWatch = false
                searchClearBtn.visibility = View.GONE
            } else {
                suppressMinSearchWatch = true
                inp.setText("")
                suppressMinSearchWatch = false
                minSearchClearBtn.visibility = View.GONE
            }
        }
        updateSearchBarsState()
        refresh3dHud()
        if (mode == Mode.API_3D) searchBar.visibility = View.VISIBLE
        syncBottomChrome()
        inp.post {
            inp.requestFocus()
            if (!clearFirst) inp.selectAll()
            if (inp === searchInput) {
                suggestionsCard.removeAllViews()
                if (renderRecentSearchesInto(suggestionsCard, minimal = false)) {
                    suggestionsCard.visibility = View.VISIBLE
                    syncBottomChrome()
                } else {
                    renderSuggestions(quickLocationSuggestions())
                }
            } else {
                minSuggestionsCard.removeAllViews()
                if (renderRecentSearchesInto(minSuggestionsCard, minimal = true)) {
                    minSuggestionsCard.visibility = View.VISIBLE
                } else {
                    renderMinimalSuggestions(quickLocationSuggestions())
                }
            }
            syncBottomChrome()
            val imm = host.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(inp, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun updateSearchBarsState() {
        val locked = isRouteLocked()
        val showLockedLook = locked && !searchEditingWhileLocked
        val allowEdit = !locked || searchEditingWhileLocked
        val lockedText = when {
            !locked -> null
            !destLabel.isNullOrBlank() -> destLabel
            !externalNavSnap?.destinationHint.isNullOrBlank() -> externalNavSnap?.destinationHint
            !externalNavSnap?.roadHint.isNullOrBlank() -> "Toward ${externalNavSnap?.roadHint}"
            else -> null
        }

        if (showLockedLook) {
            hideMinimalSuggestions()
            hideSuggestions()
            if (minSearchInput.hasFocus()) minSearchInput.clearFocus()
            if (searchInput.hasFocus()) searchInput.clearFocus()
            if (!lockedText.isNullOrBlank()) {
                if (minSearchInput.text?.toString() != lockedText) {
                    suppressMinSearchWatch = true
                    minSearchInput.setText(lockedText)
                    suppressMinSearchWatch = false
                }
                if (searchInput.text?.toString() != lockedText) {
                    suppressSearchWatch = true
                    searchInput.setText(lockedText)
                    suppressSearchWatch = false
                }
            }
        }

        val inputAlpha = if (showLockedLook) 0.9f else 1f
        for (inp in listOf(minSearchInput, searchInput)) {
            inp.isEnabled = true
            inp.isClickable = true
            inp.isFocusable = allowEdit
            inp.isFocusableInTouchMode = allowEdit
            inp.isCursorVisible = allowEdit
            inp.alpha = inputAlpha
            inp.setTextColor(Palette.TEXT)
        }

        minSearchClearBtn.visibility = if (allowEdit && minSearchInput.text?.isNotEmpty() == true) View.VISIBLE else View.GONE
        searchClearBtn.visibility = if (allowEdit && searchInput.text?.isNotEmpty() == true) View.VISIBLE else View.GONE
        pinBtn.visibility = if (showLockedLook) View.GONE else View.VISIBLE

        if (showLockedLook) {
            minGoBtn.text = "✕"
            minGoBtn.background = ui.pressable(Palette.DANGER_BG, 12, Palette.DANGER)
            minGoBtn.setTextColor(Palette.DANGER)
            minGoBtn.contentDescription = "Clear destination and stop route"

            goBtn.text = "✕"
            goBtn.background = ui.pressable(Palette.DANGER_BG, 14, Palette.DANGER)
            goBtn.setTextColor(Palette.DANGER)
            goBtn.contentDescription = "Clear destination and stop route"
        } else {
            minGoBtn.text = "Go"
            minGoBtn.background = ui.accentPressable(12)
            minGoBtn.setTextColor(Palette.ON_ACCENT)
            minGoBtn.contentDescription = "Search and navigate"

            goBtn.text = "Go"
            goBtn.background = ui.accentPressable(14)
            goBtn.setTextColor(Palette.ON_ACCENT)
            goBtn.contentDescription = "Search destination"
        }
    }

    private fun onClearOrStopTapped() {
        when {
            navActive -> stopInAppNavigation(clearRouteToo = true)
            externalNavSnap != null -> {
                NavRepository.sendExternalExitAction()
                dismissExternalNav(clearDrawnRoute = true)
            }
            destPos != null -> clearRoute()
            inspectedPlace != null -> clearInspectedPlace()
        }
    }

    private fun dismissExternalNav(clearDrawnRoute: Boolean = false) {
        cancelGmapsDestPrompt()
        gmapsDestPromptShown = false
        chooseGoogleRouteAfterSearch = false
        externalNavSnap = null
        lastAutoSyncedHint = null
        lastAutoSyncedWasRoadOnly = false
        NavRepository.clear()
        sheetExpanded = false
        jsEval("setNavCameraMode(false);")
        if (clearDrawnRoute && destPos != null) {
            clearRoute()
            return
        }
        destPlaceId = null
        destQueryText = null
        clearSearchInputsOnly()
        updateControlPills()
        refresh3dHud()
        refreshMinimal()
    }

    private fun toggle3d() {
        is3dTilt = !is3dTilt
        prefs.mapTilt = is3dTilt
        val isNav = navActive || externalNavSnap != null
        val pitch = if (is3dTilt) (if (isNav) 56 else 48) else 0
        jsEval("setTilt($pitch);")
        if (mapLibreOn) mapLibreWebView?.evaluateJavascript("if (window.setMapPitch) window.setMapPitch($pitch);", null)
        updateControlPills()
    }

    private fun centerOnScooter() {
        relocateToMyLocation()
    }

    @SuppressLint("MissingPermission")
    private fun relocateToMyLocation() {
        if (practiceRide != null) {
            followScooter = true
            focusReplayCamera()
            return
        }
        if (!hasLocationPermission()) {
            host.requestMapLocation()
            return
        }
        if (pinDropMode) exitPinDropMode()
        followScooter = true
        seedInitialLocation()
        startLocationUpdates()
        val lm = host.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val prov = when {
                runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false) -> LocationManager.FUSED_PROVIDER
                runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) -> LocationManager.GPS_PROVIDER
                else -> LocationManager.NETWORK_PROVIDER
            }
            runCatching {
                lm.getCurrentLocation(prov, null, host.mainExecutor) { loc ->
                    if (loc != null) onGpsLocation(loc)
                }
            }
        }
        val pos = rawGpsPos ?: currentPos
        if (pos != null) {
            if (offlineMode && !mapLibreOn) {
                syncOfflineMap()
                updateControlPills()
                return
            }
            val isNav = navActive || externalNavSnap != null
            val tilt = if (!is3dTilt) 0 else if (isNav) 56 else 46
            val zoom = if (isNav) 18.2 else 17.5
            jsEval("focusMyLocation(${pos.latitude}, ${pos.longitude}, $currentBearing, $tilt, $zoom, ${if (northUpLocked) "true" else "false"});")
            if (mapLibreOn && mapLibreReady) {
                val targetBearing = if (northUpLocked) 0f else currentBearing
                mapLibreWebView?.evaluateJavascript(
                    "if (window.setRider) window.setRider(${pos.latitude}, ${pos.longitude}, $currentBearing, false, $tilt, $northUpLocked, 0); if (window.setCamera) window.setCamera(${pos.latitude}, ${pos.longitude}, $zoom, $tilt, $targetBearing);",
                    null,
                )
            }
            host.toast("Your location · ${String.format(Locale.US, "%.4f, %.4f", pos.latitude, pos.longitude)}")
        } else {
            host.toast("Acquiring GPS location…")
        }
        updateControlPills()
    }

    private fun updateControlPills() {
        fun styleCircleText(btn: TextView, active: Boolean) {
            btn.background = if (active) {
                ui.rounded(withAlpha(Palette.ACCENT, 0xEC), 22, Palette.ACCENT_MID)
            } else {
                ui.floatingPanel(withAlpha(Palette.SHEET, 0xF2), 22, Palette.BORDER)
            }
            btn.setTextColor(if (active) Palette.ON_ACCENT else Palette.TEXT)
        }

        val currentVoiceMode = if (!navActive && externalNavSnap?.externalVoiceMode != null) {
            externalNavSnap!!.externalVoiceMode!!
        } else {
            prefs.voiceMode
        }
        voiceCircleBtn.text = voiceModeShortIcon(currentVoiceMode)

        layerPopupScroll.visibility = if (layerPopupOpen) View.VISIBLE else View.GONE

        styleCircleText(voiceCircleBtn, voicePopupOpen || currentVoiceMode != Prefs.VOICE_MUTE)
        musicCircleBtn.background = if (prefs.showMusicBar) {
            ui.rounded(withAlpha(Palette.ACCENT, 0xEC), 22, Palette.ACCENT_MID)
        } else {
            ui.floatingPanel(withAlpha(Palette.SHEET, 0xF2), 22, Palette.BORDER)
        }
        satelliteCircleBtn.setActive(satelliteOn || layerPopupOpen)
        flyover3dBtn.visibility = if (offlineMode && !mapLibreOn) View.GONE else View.VISIBLE
        flyover3dBtn.text = "3D"
        flyover3dBtn.background = when {
            mapLibreOn && libreFlyovers -> ui.rounded(0xEE0E7490.toInt(), 20, 0xFF67E8F9.toInt())
            flyover3dVisible -> ui.rounded(0xEE065F46.toInt(), 20, 0xFF4ADE80.toInt())
            else -> ui.floatingPanel(withAlpha(Palette.SHEET, 0xF2), 20, Palette.BORDER)
        }
        flyover3dBtn.setTextColor(
            when {
                mapLibreOn && libreFlyovers -> 0xFFCFFAFE.toInt()
                flyover3dVisible -> 0xFFDCFCE7.toInt()
                else -> Palette.TEXT
            }
        )
        flyover3dBtn.contentDescription = when {
            mapLibreOn && libreFlyovers -> "MapLibre 3D flyovers on"
            flyover3dVisible -> "Google 3D flyovers on"
            flyover3dOn -> "3D flyovers paused. Zoom in to resume."
            else -> "3D flyovers off"
        }
        locateMeBtn.setActive(followScooter && hasLocationPermission())
        compassBtn.setHeading(mapHeadingDeg, northUpLocked)

        voicePopupStrip.visibility = if (voicePopupOpen) View.VISIBLE else View.GONE
        voicePopupButtons.forEach { (modeVal, btn) ->
            val selected = modeVal == currentVoiceMode
            btn.background = if (selected) ui.accentGradient(16) else null
            btn.setTextColor(if (selected) Palette.ON_ACCENT else Palette.TEXT)
        }

        modeTabBar.update(
            prefs.travelMode,
            routeDistanceM ?: externalNavSnap?.remainingMeters?.toInt(),
            routeDurationSec ?: externalNavSnap?.remainingSeconds,
        )

        pinBtn.background = if (pinDropMode) {
            ui.rounded(withAlpha(Palette.ACCENT, 0xE6), 14, Palette.ACCENT_MID)
        } else {
            ui.pressable(Palette.INSET, 14, Palette.BORDER)
        }
        pinBtn.setTextColor(if (pinDropMode) Palette.ON_ACCENT else Palette.TEXT)

        val showRecenter = !followScooter && !pinDropMode
        recenterPill.visibility = if (showRecenter) View.VISIBLE else View.GONE
    }

    private fun yieldInAppToExternalNav(snap: NavSnapshot?) {
        stopPractice()
        if (!navActive && snap == null) return
        resetArrivalCheck()
        navActive = false
        lastGuidance = null
        voice.reset()
        NavRepository.clearInApp()
        if (!screenVisible) stopLocationUpdates()
        syncWithExternalNav(snap, fromShow = true)
    }

    private fun syncWithExternalNav(snap: NavSnapshot?, fromShow: Boolean = false) {
        if (navActive) {
            if (snap != null && snap.fromExternalGoogleMaps && NavRepository.shouldYieldInAppToExternal()) {
                yieldInAppToExternalNav(snap)
            }
            return
        }
        val external = snap?.takeIf { it.fromExternalGoogleMaps }
        val curTripSeq = NavRepository.externalTripSeq
        if (curTripSeq != syncedExternalTripSeq) {
            syncedExternalTripSeq = curTripSeq
            lastExternalRemainingMeters = null
            externalReroutePending = false
            lastExternalRerouteAtMs = 0L
            externalRerouteGen++
            cancelGmapsDestPrompt()
            gmapsDestPromptShown = false
            chooseGoogleRouteAfterSearch = false
            lastAutoSyncedHint = null
            lastAutoSyncedWasRoadOnly = false
            syncedRouteRejectedHint = null
        }
        val wasActive = externalNavSnap != null
        externalNavSnap = external
        if (external != null) {
            voice.reset()
            if (!wasActive) {
                sheetExpanded = false
                voicePopupOpen = false
                followScooter = true
                if (!trafficOn && prefs.trafficAllowed) {
                    trafficOn = prefs.trafficAllowed
                    jsEval("setTraffic(true);")
                }
                jsEval("setNavCameraMode(true);")
            }
            if (fromShow && mode == Mode.API_3D) {
                seedInitialLocation()
                startLocationUpdates()
                updateScooterOnMap(animate = true)
                if (activeRoutePoints.size >= 2 && destPos != null) {
                    pushRouteToJs(activeRoutePoints, destPos!!, destLabel ?: "Destination", fitCamera = false)
                }
            }
            val extRemM = external.remainingMeters?.toInt()
            val extRemS = external.remainingSeconds
            val externalDistanceIncreased = ExternalRerouteLogic.isSignificantIncrease(
                previousMeters = lastExternalRemainingMeters,
                currentMeters = extRemM,
            )
            if (extRemM != null && extRemM > 0) lastExternalRemainingMeters = extRemM
            val prevDistM = routeDistanceM
            val routeChangedInGmaps = !wasActive || (extRemM != null && (prevDistM == null || abs(extRemM - prevDistM) > 1500))
            if (extRemM != null && extRemM > 0) routeDistanceM = extRemM
            if (extRemS != null && extRemS > 0) routeDurationSec = extRemS
            dropMismatchedSyncedRoute(external)
            if (!prefs.askDestinationOnGmapsNav) maybeAutoDrawSyncedRoute(external)
            maybeAutoRerouteSyncedRoute(external, externalDistanceIncreased)
            maybePromptForGmapsDestination()
            if (routeChangedInGmaps) {
                updateFuelPredictionAndPumpCheck(checkPumps = true)
            } else if (activeFuelPlan == null && extRemM != null && extRemM > 0) {
                updateFuelPredictionAndPumpCheck(checkPumps = false)
            }
            updateControlPills()
            refresh3dHud()
        } else if (wasActive) {
            lastExternalRemainingMeters = null
            externalReroutePending = false
            lastExternalRerouteAtMs = 0L
            externalRerouteGen++
            cancelGmapsDestPrompt()
            gmapsDestPromptShown = false
            chooseGoogleRouteAfterSearch = false
            lastAutoSyncedHint = null
            lastAutoSyncedWasRoadOnly = false
            sheetExpanded = false
            jsEval("setNavCameraMode(false);")
            updateControlPills()
            refresh3dHud()
        }
    }

    /**
     * Google Maps never shares its route, only a notification (next turn, distance left, ETA).
     * So the route is rebuilt: only from a real destination NAME in that notification (the road of the
     * next turn is NOT a destination), and only accepted when it agrees with Google's own distance left.
     */
    private fun maybeAutoDrawSyncedRoute(ext: NavSnapshot) {
        val hint = ext.destinationHint?.trim()?.takeIf { it.length >= 3 } ?: return
        val remM = ext.remainingMeters?.takeIf { it > 0 }
        val alreadyHasRoute = destPos != null && activeRoutePoints.size >= 2
        if (alreadyHasRoute && hint.equals(lastAutoSyncedHint, ignoreCase = true)) return
        if (hint.equals(lastAutoSyncedHint, ignoreCase = true) && syncedRouteRejectedHint == hint) return
        if (currentPos == null) seedInitialLocation()
        val origin = currentPos ?: Parking.get(host)?.let { GeoPoint(it.lat, it.lng) } ?: return
        lastAutoSyncedHint = hint
        lastAutoSyncedWasRoadOnly = false
        syncedRouteRejectedHint = null
        val gen = ++searchGen
        Thread {
            val resolved = geocodeAndroidOnly(hint)
                ?: if (!prefs.isMapsManualLimitReached()) geocodeDestination(hint) else null
            if (resolved == null) return@Thread
            // A straight line can never be longer than the road, so a place farther away than Google's
            // distance left is the wrong place.
            if (remM != null && distanceMeters(origin, resolved.first) > remM * 1.3 + 500) {
                AppLog.d("Maps", "Synced destination rejected: ${distanceMeters(origin, resolved.first).toInt()} m away, Google says $remM m left")
                syncedRouteRejectedHint = hint
                return@Thread
            }
            val routes = if (!prefs.isMapsManualLimitReached()) {
                recordMapsApiUseWithRotation()
                fetchRoutesApi(origin, resolved.first)
            } else {
                emptyList()
            }
            // Of the alternatives, take the one closest to what Google says is left.
            val route = if (remM != null) routes.minByOrNull { abs(it.distanceMeters - remM) } else routes.firstOrNull()
            if (route == null || route.points.size < 2 ||
                (remM != null && abs(route.distanceMeters - remM) > maxOf(600.0, remM * 0.3))
            ) {
                AppLog.d("Maps", "Synced route unavailable: no route matches Google's distance left ($remM m)")
                syncedRouteRejectedHint = hint
                return@Thread
            }
            host.runOnUiThread {
                if (gen != searchGen || navActive || externalNavSnap == null) return@runOnUiThread
                destPos = resolved.first
                destLabel = hint
                routeOptions = listOf(route)
                selectedRouteIndex = 0
                activeRoutePoints = route.points
                activeTrafficIntervals = route.trafficIntervals
                routeSteps = route.steps
                updateFuelPredictionAndPumpCheck(checkPumps = true)
                pushRouteToJs(route.points, resolved.first, hint, fitCamera = false)
                refresh3dHud()
                refreshMinimal()
            }
        }.start()
    }

    /**
     * A sudden increase in Google's remaining distance usually means Maps has recalculated after a
     * deviation. Refresh only the visual route preview from a fresh GPS fix to the same destination.
     *
     * Important: Android exposes only notification guidance, not Google Maps' private route polyline.
     * This preview is requested from Google Routes API and is never fed into NavRepository; external
     * turn-by-turn instructions, arrows, distance and ETA continue to come exclusively from Maps.
     */
    private fun maybeAutoRerouteSyncedRoute(
        ext: NavSnapshot,
        distanceIncreased: Boolean,
        freshGpsFix: Boolean = false,
    ) {
        if (distanceIncreased) externalReroutePending = true
        if (!externalReroutePending || !ext.fromExternalGoogleMaps) return

        val target = destPos ?: return // Destination is unknown until the rider selects/resolves it.
        if (!screenVisible) return
        val now = System.currentTimeMillis()
        if (!freshGpsFix && (lastGoodGpsAtMs == 0L || now - lastGoodGpsAtMs > 15_000L)) {
            startLocationUpdates()
            return
        }
        val origin = rawGpsPos ?: currentPos ?: return
        if (now - lastExternalRerouteAtMs < 5_000L) {
            externalReroutePending = false
            return
        }
        if (!hasApiKey || prefs.isMapsManualLimitReached()) {
            externalReroutePending = false
            routeStatusNote = "Google route preview unavailable · Follow Google Maps"
            refresh3dHud()
            refreshMinimal()
            return
        }

        externalReroutePending = false
        lastExternalRerouteAtMs = now
        val tripSeq = NavRepository.externalTripSeq
        val generation = ++externalRerouteGen
        val destinationLabel = destLabel ?: ext.destinationHint ?: "Destination"
        val googleRemaining = ext.remainingMeters?.toInt()?.takeIf { it > 0 }
        routeStatusNote = "Rerouting from your current GPS position…"
        refresh3dHud()
        refreshMinimal()

        Thread {
            recordMapsApiUseWithRotation()
            val routes = fetchRoutesApi(origin, target)
            val bestIndex = ExternalRerouteLogic.fastestCompatibleRouteIndex(
                routes.map { ExternalRerouteLogic.RouteMetric(it.distanceMeters, it.durationSeconds) },
                googleRemaining,
            )
            val chosen = bestIndex?.let { routes.getOrNull(it) }
            val compatible = if (googleRemaining == null || googleRemaining <= 0) {
                routes
            } else {
                routes.filter { route ->
                    abs(route.distanceMeters - googleRemaining) <= maxOf(600.0, googleRemaining * 0.30)
                }
            }
            // Prefer the fastest traffic-aware Google Routes alternative, but only if its distance
            // is reasonably consistent with the distance Google Maps itself reports.
            host.runOnUiThread {
                if (generation != externalRerouteGen ||
                    tripSeq != NavRepository.externalTripSeq ||
                    externalNavSnap == null || navActive || destPos != target
                ) return@runOnUiThread

                if (chosen == null || chosen.points.size < 2) {
                    // The old line may now be wrong. Remove it rather than display a route that could
                    // contradict Google's live turn-by-turn guidance; keep the destination marker.
                    lastProgressSegIdx = -1
                    lastProgressPoint = null
                    lastJsProgressPoint = null
                    routeOptions = emptyList()
                    selectedRouteIndex = 0
                    activeRoutePoints = emptyList()
                    activeTrafficIntervals = emptyList()
                    routeSteps = emptyList()
                    routeDistanceM = googleRemaining
                    routeDurationSec = ext.remainingSeconds
                    routeStatusNote = "Route preview unavailable · Follow Google Maps"
                    jsEval("clearRoutePreview();")
                    AppLog.d("Maps", "External reroute preview skipped: no Google route matched remaining distance $googleRemaining")
                } else {
                    lastProgressSegIdx = -1
                    lastProgressPoint = null
                    lastJsProgressPoint = null
                    routeOptions = compatible
                    selectedRouteIndex = compatible.indexOf(chosen).coerceAtLeast(0)
                    activeRoutePoints = chosen.points
                    activeTrafficIntervals = chosen.trafficIntervals
                    routeSteps = chosen.steps
                    currentStepIdx = 0
                    // Keep the notification's live remaining distance/ETA as the displayed guidance
                    // metrics. The Routes API response is used for geometry and alternative ranking only.
                    routeDistanceM = googleRemaining ?: chosen.distanceMeters
                    routeDurationSec = ext.remainingSeconds ?: chosen.durationSeconds
                    routeStatusNote = "Route preview refreshed · Follow Google Maps for turns"
                    pushRouteToJs(
                        points = chosen.points,
                        dest = target,
                        label = destinationLabel,
                        fitCamera = false,
                        trafficIntervals = chosen.trafficIntervals,
                        alts = compatible,
                        chosenIndex = selectedRouteIndex,
                    )
                    updateFuelPredictionAndPumpCheck(checkPumps = true)
                    AppLog.d(
                        "Maps",
                        "External reroute preview refreshed from GPS; fastest compatible route " +
                            "${chosen.distanceMeters} m / ${chosen.durationSeconds}s; Google reports $googleRemaining m",
                    )
                }
                refresh3dHud()
                refreshMinimal()
            }
        }.start()
    }

    /** Offer to select a preview route once per Google Maps trip. */
    private fun maybePromptForGmapsDestination() {
        if (!screenVisible || gmapsDestPromptShown || !prefs.askDestinationOnGmapsNav) return
        if (gmapsDestPromptDialog?.isShowing == true || gmapsDestPromptRunnable != null) return
        if (navActive) return
        val tripSeq = NavRepository.externalTripSeq
        val r = Runnable {
            gmapsDestPromptRunnable = null
            if (!screenVisible || host.isFinishing || host.isDestroyed) return@Runnable
            if (gmapsDestPromptShown || !prefs.askDestinationOnGmapsNav) return@Runnable
            if (externalNavSnap == null || navActive) return@Runnable
            if (NavRepository.externalTripSeq != tripSeq) return@Runnable
            gmapsDestPromptShown = true
            val left = externalNavSnap?.remainingMeters?.takeIf { it > 0 }
                ?.let { " (Google says ${formatDist(it)} left)" }.orEmpty()
            val canChooseRoute = routeOptions.size >= 2 && destPos != null
            gmapsDestPromptDialog = ThemeDialogBuilder(host, host.dialogTheme)
                .setTitle("Google Maps navigation detected")
                .setMessage("Choose the matching route for the AccessNav map preview" + left + ". Google Maps continues to provide turn guidance.")
                .setPositiveButton(if (canChooseRoute) "Choose route" else "Choose destination") { _, _ ->
                    gmapsDestPromptDialog = null
                    if (canChooseRoute) {
                        showRouteOptionsDialog()
                        return@setPositiveButton
                    }
                    chooseGoogleRouteAfterSearch = true
                    val targetInput = if (mode == Mode.API_3D) searchInput else minSearchInput
                    beginEditingLockedSearch(targetInput, clearFirst = true)
                    externalNavSnap?.destinationHint?.takeIf { it.isNotBlank() }?.let {
                        targetInput.setText(it)
                        targetInput.setSelection(targetInput.text.length)
                    }
                }
                .setNegativeButton("Not now") { _, _ -> gmapsDestPromptDialog = null }
                .setNeutralButton("Don't ask again") { _, _ ->
                    gmapsDestPromptDialog = null
                    prefs.askDestinationOnGmapsNav = false
                    host.toast("You can turn this back on in Settings")
                }
                .setOnDismissListener { gmapsDestPromptDialog = null }
                .show()
        }
        gmapsDestPromptRunnable = r
        uiHandler.postDelayed(r, 1500L)
    }

    /** Remove a drawn route that cannot be Google's: its end is farther away than Google's distance left. */
    private fun dropMismatchedSyncedRoute(ext: NavSnapshot) {
        val dest = destPos ?: return
        val remM = ext.remainingMeters?.takeIf { it > 0 } ?: return
        if (lastAutoSyncedHint == null || activeRoutePoints.size < 2) return
        val pos = currentPos ?: return
        if (distanceMeters(pos, dest) <= remM * 1.3 + 500) return
        AppLog.d("Maps", "Dropping mismatched synced route: ${distanceMeters(pos, dest).toInt()} m away vs Google $remM m left")
        searchGen++
        syncedRouteRejectedHint = lastAutoSyncedHint
        destPos = null
        destLabel = null
        destPlaceId = null
        destQueryText = null
        routeOptions = emptyList()
        selectedRouteIndex = 0
        activeRoutePoints = emptyList()
        activeTrafficIntervals = emptyList()
        routeSteps = emptyList()
        lastAutoSyncedHint = null
        hideBikeBanner()
        jsEval("clearRoute();")
    }

    // ---- Unified Search Recommendations (Places API + 0-API Geocoder + ETA) ---

    private fun refreshOriginGps(showToast: Boolean) {
        if (!hasLocationPermission()) {
            host.requestMapLocation()
            return
        }
        seedInitialLocation()
        startLocationUpdates()
        refreshMinimal()
        if (mode == Mode.API_3D) {
            centerOnScooter()
        }
        if (showToast) {
            val pos = currentPos
            host.toast(
                if (pos != null) {
                    "Your location: ${String.format(Locale.US, "%.4f, %.4f", pos.latitude, pos.longitude)}"
                } else {
                    "Waiting for GPS fix…"
                },
            )
        }
    }

    private fun storedSearches(key: String): List<Pair<JSONObject, SearchSuggestion>> {
        return try {
            val arr = JSONArray(recentSearchPrefs.getString(key, "[]"))
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val lat = obj.optDouble("lat", Double.NaN)
                val lng = obj.optDouble("lng", Double.NaN)
                if (lat.isNaN() || lng.isNaN()) return@mapNotNull null
                obj to SearchSuggestion(obj.optString("title"), obj.optString("subtitle"),
                    obj.optString("placeId").takeIf { it.isNotBlank() }, GeoPoint(lat, lng))
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun recentSearchSuggestions(): List<SearchSuggestion> =
        storedSearches("items").sortedByDescending { it.first.optLong("updated", 0L) }
            .take(20).map { it.second }

    private fun favoriteSearchSuggestions(): List<SearchSuggestion> =
        storedSearches("favorites").map { it.second }

    private fun frequentSearchSuggestions(): List<SearchSuggestion> =
        storedSearches("items").filter { it.first.optInt("count", 1) > 1 }
            .sortedWith(compareByDescending<Pair<JSONObject, SearchSuggestion>> { it.first.optInt("count", 1) }
                .thenByDescending { it.first.optLong("updated", 0L) })
            .take(3).map { it.second }

    private fun isFavoriteSearch(item: SearchSuggestion): Boolean =
        favoriteSearchSuggestions().any { it.title.equals(item.title, ignoreCase = true) }

    private fun toggleFavoriteSearch(item: SearchSuggestion) {
        val current = storedSearches("favorites").map { it.second }.toMutableList()
        val exists = current.any { it.title.equals(item.title, ignoreCase = true) }
        val next = if (exists) current.filterNot { it.title.equals(item.title, ignoreCase = true) } else current + item
        val arr = JSONArray()
        next.forEach { saved ->
            arr.put(JSONObject().put("title", saved.title).put("subtitle", saved.subtitle)
                .put("lat", saved.point?.latitude ?: return@forEach)
                .put("lng", saved.point?.longitude ?: return@forEach).put("placeId", saved.placeId ?: ""))
        }
        recentSearchPrefs.edit().putString("favorites", arr.toString()).apply()
    }

    private fun recordRecentSearch(title: String, subtitle: String, point: GeoPoint, placeId: String?) {
        if (title.isBlank() || title.startsWith("Pinned", ignoreCase = true)) return
        try {
            val arr = JSONArray(recentSearchPrefs.getString("items", "[]") ?: "[]")
            val normalized = title.trim().lowercase(Locale.US)
            var found: JSONObject? = null
            val kept = JSONArray()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("title").trim().lowercase(Locale.US) == normalized) found = item else kept.put(item)
            }
            val count = (found?.optInt("count", 0) ?: 0) + 1
            kept.put(JSONObject().put("title", title).put("subtitle", subtitle).put("lat", point.latitude)
                .put("lng", point.longitude).put("placeId", placeId ?: "").put("count", count)
                .put("updated", System.currentTimeMillis()))
            while (kept.length() > 20) kept.remove(0)
            recentSearchPrefs.edit().putString("items", kept.toString()).apply()
        } catch (_: Exception) { AppLog.d("Maps", "Could not save recent search") }
    }

    private fun renderRecentSearchesInto(card: LinearLayout, minimal: Boolean): Boolean {
        val favorites = favoriteSearchSuggestions()
        val frequent = frequentSearchSuggestions()
        val recent = recentSearchSuggestions()
        if (favorites.isEmpty() && frequent.isEmpty() && recent.isEmpty()) return false
        val scroller = android.widget.ScrollView(ui.ctx).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS }
        val content = LinearLayout(ui.ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8)) }
        fun section(title: String, items: List<SearchSuggestion>, limit: Int) {
            if (items.isEmpty()) return
            content.addView(ui.text(title, 11f, Palette.MUTED, Ui.Weight.BOLD).apply { setPadding(ui.dp(4), ui.dp(8), 0, ui.dp(3)) })
            items.take(limit).forEach { item ->
                val wrap = LinearLayout(ui.ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                wrap.addView(buildSuggestionRow(item = item, onTap = {
                    if (minimal) pickMinimalSuggestion(item, launchExternal = false) else pickSuggestion(item)
                }), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val star = ui.text(if (isFavoriteSearch(item)) "★" else "☆", 22f, Palette.ACCENT, Ui.Weight.BOLD).apply {
                    gravity = Gravity.CENTER
                    setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
                    setOnClickListener {
                        toggleFavoriteSearch(item)
                        card.removeAllViews()
                        renderRecentSearchesInto(card, minimal)
                    }
                }
                wrap.addView(star)
                content.addView(wrap)
            }
        }
        section("★ Favourites", favorites, 20)
        section("Frequently searched", frequent, 3)
        section("Recent searches", recent, 3)
        scroller.addView(content)
        card.addView(scroller, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(260)))
        return true
    }

    private fun quickLocationSuggestions(): List<SearchSuggestion> {
        val out = ArrayList<SearchSuggestion>(2)
        if (currentPos == null) seedInitialLocation()
        val cur = currentPos
        val parked = Parking.get(host)
        val curSub = when {
            !hasLocationPermission() -> "Tap to grant Location permission"
            cur != null && !parked?.place.isNullOrBlank() -> "Current GPS · Near ${parked?.place}"
            cur != null -> "Current GPS (${String.format(Locale.US, "%.4f, %.4f", cur.latitude, cur.longitude)})"
            else -> "Refresh current GPS position"
        }
        out += SearchSuggestion(
            title = "🔵 Your location",
            subtitle = curSub,
            placeId = null,
            point = cur,
            distanceMeters = null,
            isYourLocationAction = true,
        )
        if (parked != null) {
            val parkedPt = GeoPoint(parked.lat, parked.lng)
            val distM = cur?.let { distanceMeters(it, parkedPt).toInt() }
            out += SearchSuggestion(
                title = "🅿️ ${parked.place ?: "Parked Access 125"}",
                subtitle = if (parked.place.isNullOrBlank()) "↻ Resolving nearby building name…" else "Last parked location",
                placeId = null,
                point = parkedPt,
                distanceMeters = distM,
            )
        }
        return out
    }

    private fun offlinePlaces(query:String,origin:GeoPoint?,category:HelpPlace?=null):List<SearchSuggestion> =
        com.mayureshraval.accessnav.nav.RegionPlaces.search(localMaps.regions.map { it.dir },query,category)
            .map { place ->
                val point=GeoPoint(place.lat,place.lng)
                SearchSuggestion(place.name,"Offline · "+place.kind.replace('_',' '),null,point,
                    origin?.let { distanceMeters(it,point).toInt() })
            }.sortedBy { it.distanceMeters }.take(24)

    private fun querySuggestions(
        query: String,
        origin: GeoPoint?,
    ): List<SearchSuggestion> {
        if (offlineMode) return (quickLocationSuggestions()+favoriteSearchSuggestions()).filter { it.title.contains(query,true) } + offlinePlaces(query,origin)
        val effOrigin = origin ?: run {
            seedInitialLocation()
            rawGpsPos ?: currentPos
        }
        val qLower = query.lowercase(Locale.US)
        val isLocationQuery = qLower.startsWith("my") || qLower.startsWith("your") || qLower.contains("loc") || qLower.contains("park")
        val prefix = if (isLocationQuery) quickLocationSuggestions() else emptyList()
        // OSM's named dam feature at Chowk, Raigad. Keep the exact destination usable
        // when nearby providers return only roads or the smaller Chota Morbe dam.
        val localLandmark = if (NearbySearchLogic.isExactName(query, "Morbe Dam")) {
            val point = GeoPoint(18.9108577, 73.2621651)
            listOf(SearchSuggestion("Morbe Dam", "Chowk, Raigad · OpenStreetMap", null, point,
                effOrigin?.let { distanceMeters(it, point).toInt() }))
        } else emptyList()
        val toRanked: (SearchSuggestion) -> NearbySearchLogic.RankedItem<SearchSuggestion> = { s ->
            NearbySearchLogic.RankedItem(s.title, s.subtitle, s.point?.latitude, s.point?.longitude, s.distanceMeters, s)
        }

        // Explicit search: Google Places and 0-API Overpass can complete in parallel.
        val k = if (prefs.isMapsManualLimitReached() || prefs.allMapsKeysExhaustedToday()) "" else apiKey
        val places = java.util.concurrent.atomic.AtomicReference<List<SearchSuggestion>>(emptyList())
        val osm = java.util.concurrent.atomic.AtomicReference<List<SearchSuggestion>>(emptyList())
        val placesThread = if (k.isNotEmpty()) {
            Thread {
                val textMatches = if (effOrigin != null) fetchPlacesTextSearch(query, effOrigin, k,
                    radiusMeters = 50_000.0, preferRelevance = true) else emptyList()
                places.set(textMatches)
                if (textMatches.none { NearbySearchLogic.isExactName(query, it.title) }) {
                    places.set(textMatches + fetchPlacesAutocomplete(query, effOrigin, k))
                }
            }.also { it.start() }
        } else {
            null
        }
        val osmThread = if (effOrigin != null && query.length >= 2) {
            Thread { osm.set(fetchOverpassNearbyPois(query, effOrigin)) }.also { it.start() }
        } else {
            null
        }

        // Explicit searches wait for the bounded HTTP operations instead of silently
        // losing a Google response which was slower than the old 2.2 second join.
        placesThread?.let { runCatching { it.join() } }
        val initialPlaces = places.get()
        osmThread?.let { runCatching { it.join(if (initialPlaces.isNotEmpty()) 700L else 3_500L) } }

        var merged = NearbySearchLogic.mergeAndSortClosestFirst(
            (localLandmark + places.get()).map(toRanked),
            osm.get().map(toRanked),
            query = query,
        ).map { it.payload }

        if (merged.isEmpty() && k.isNotBlank()) {
            merged = fetchJsSearchSuggestions(query, effOrigin) { true }
        }
        if (merged.none { NearbySearchLogic.isExactName(query, it.title) }) {
            // Named destinations can sit outside the nearby providers' search area.
            val nomItems = fetchNominatimSuggestions(query, effOrigin, radiusKm = 50.0, bounded = false)
            merged = NearbySearchLogic.mergeAndSortClosestFirst(
                merged.map(toRanked),
                nomItems.map(toRanked),
                query = query,
            ).map { it.payload }
        }
        if (merged.none { NearbySearchLogic.isExactName(query, it.title) }) {
            val geocoded = fetchGeocoderSuggestions(query, effOrigin)
            merged = NearbySearchLogic.mergeAndSortClosestFirst(
                merged.map(toRanked), geocoded.map(toRanked), query,
            ).map { it.payload }
        }
        return (prefix + localLandmark + merged.filterNot { it in localLandmark }).take(6)
    }

    /** Live type-ahead is a separate, autocomplete-first flow; do not wait for text
     * search/Overpass before asking Google for predictions, nor discard late results. */
    private fun queryLiveSuggestions(query: String, origin: GeoPoint?, offline: Boolean, current: () -> Boolean): List<SearchSuggestion> {
        val saved = (quickLocationSuggestions() + favoriteSearchSuggestions() + recentSearchSuggestions())
            .filter { it.title.contains(query, true) || (!it.isYourLocationAction && it.subtitle.contains(query, true)) }
        if (offline) return (saved + offlinePlaces(query, origin)).distinctBy { it.placeId ?: "${it.title}|${it.subtitle}|${it.point}" }.take(6)
        val k = if (prefs.isMapsManualLimitReached() || prefs.allMapsKeysExhaustedToday()) "" else apiKey
        // Keep the existing explicit named landmark fallback for live search.
        if (NearbySearchLogic.isExactName(query, "Morbe Dam")) {
            val point = GeoPoint(18.9108577, 73.2621651)
            return listOf(SearchSuggestion("Morbe Dam", "Chowk, Raigad · OpenStreetMap", null, point,
                origin?.let { distanceMeters(it, point).toInt() })) + saved
        }
        val results = LiveDestinationSearch.firstAvailable(current,
            { if (k.isBlank()) emptyList() else fetchPlacesAutocomplete(query, origin, k) },
            { if (k.isBlank()) emptyList() else fetchJsSearchSuggestions(query, origin, current) },
            { if (k.isBlank() || origin == null) emptyList() else fetchPlacesTextSearch(query, origin, k, radiusMeters = 50_000.0, preferRelevance = true) },
            { fetchGeocoderSuggestions(query, origin) },
            { if (origin == null || query.length < 3) emptyList() else fetchOverpassNearbyPois(query, origin) },
        )
        if (!current()) return emptyList()
        // Google's prediction order is relevance-ranked, and distinct same-name
        // branches must not be collapsed merely because they don't have coordinates yet.
        return (results + saved).distinctBy { it.placeId ?: "${it.title}|${it.subtitle}|${it.point}" }.take(6)
    }

    private fun showSuggestionStatus(card: LinearLayout, message: String, minimal: Boolean) {
        card.removeAllViews()
        card.addView(ui.text(message, 12f, Palette.MUTED).apply {
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
        })
        card.visibility = View.VISIBLE
        if (!minimal) syncBottomChrome()
    }

    /** The on-screen Google Maps JavaScript key may permit Places (New) while REST
     * is restricted. Use its supported Places text-search method as a fallback,
     * returning coordinates so selecting a result doesn't require REST details. */
    private fun fetchJsSearchSuggestions(query: String, origin: GeoPoint?, current: () -> Boolean): List<SearchSuggestion> {
        if (!current() || host.isDestroyed) return emptyList()
        val id = jsSuggestionId.incrementAndGet()
        val answer = java.util.concurrent.CompletableFuture<String>()
        jsSuggestionRequests[id] = answer
        host.runOnUiThread {
            if (!current() || host.isDestroyed || !screenVisible || offlineMode || mapLibreOn || !mapReady || webView == null) {
                jsSuggestionRequests.remove(id)?.complete("[]")
            } else {
                val loc = origin?.let { "{lat:${it.latitude},lng:${it.longitude}}" } ?: "null"
                jsEval("if(window.fetchJsSearchSuggestions) window.fetchJsSearchSuggestions($id,${JSONObject.quote(query)},$loc); else AccessBridge.onJsSearchSuggestions($id,'[]');")
            }
        }
        return try {
            val arr = JSONArray(answer.get(5L, java.util.concurrent.TimeUnit.SECONDS))
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val title = obj.optString("title").trim()
                val lat = obj.optDouble("lat", Double.NaN)
                val lng = obj.optDouble("lng", Double.NaN)
                if (title.isBlank() || lat !in -90.0..90.0 || lng !in -180.0..180.0) return@mapNotNull null
                val point = GeoPoint(lat, lng)
                SearchSuggestion(title, obj.optString("subtitle"), obj.optString("id").takeIf { it.isNotBlank() },
                    point, origin?.let { distanceMeters(it, point).toInt() })
            }
        } catch (_: Exception) {
            emptyList()
        } finally {
            jsSuggestionRequests.remove(id)
        }
    }

    private fun routeToHelp(item: SearchSuggestion, onUse: () -> Unit = {}) {
        if (navActive || externalNavSnap != null) {
            ThemeDialogBuilder(host, host.dialogTheme)
                .setTitle("Route to ${item.title}?")
                .setMessage("This will change your current destination.")
                .setNegativeButton("Keep current route", null)
                .setPositiveButton("Change destination") { _, _ ->
                    onUse()
                    pickSuggestion(item)
                }.show()
        } else {
            onUse()
            pickSuggestion(item)
        }
    }

    private fun drawHelpPins(fit: Boolean) {
        val category = helpPinCategory
        val pins = JSONArray()
        if (category != null) helpPins.forEachIndexed { index, item ->
            val point = item.point ?: return@forEachIndexed
            if (point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0) return@forEachIndexed
            pins.put(JSONObject().put("i", index).put("lat", point.latitude).put("lng", point.longitude).put("name", item.title))
        }
        val icon = JSONObject.quote(category?.pinPath.orEmpty())
        val color = JSONObject.quote(category?.pinColor.orEmpty())
        jsEval("setHelpPins($pins, $icon, $color, $fit);")
        if (mapLibreOn && mapLibreReady) {
            mapLibreWebView?.evaluateJavascript("if (window.setHelpPins) window.setHelpPins($pins, $icon, $color, $fit);", null)
        }
    }

    private fun showNearbyHelp(initial: HelpPlace? = null) {
        val categories = HelpPlace.entries
        val status = ui.text("Choose a service to search within 5 km.", 13f, Palette.TEXT_SOFT)
        val radii = (5..30 step 5).map { km ->
            ui.text("$km km", 11f, Palette.MUTED, Ui.Weight.BOLD).apply {
                gravity = Gravity.CENTER
                minHeight = ui.dp(28)
            }
        }
        fun showRadius(km: Int) {
            radii.forEachIndexed { index, chip ->
                chip.background = if ((index + 1) * 5 == km) ui.rounded(Palette.INSET, 12) else null
                chip.setTextColor(if ((index + 1) * 5 == km) Palette.TEXT else Palette.MUTED)
            }
        }
        showRadius(5)
        val tiles = mutableListOf<TextView>()
        val generation = java.util.concurrent.atomic.AtomicInteger()
        var sheet: android.app.Dialog? = null
        val rows = categories.chunked(3).map { places ->
            ui.hstack(6, *places.map { category ->
                ui.text("${category.icon}\n${category.title}", 12f, Palette.TEXT, Ui.Weight.BOLD).apply {
                    gravity = Gravity.CENTER
                    minHeight = ui.dp(64)
                    background = ui.pressable(Palette.INSET, 12, Palette.BORDER)
                    tiles += this
                    setOnClickListener {
                        val origin = rawGpsPos ?: currentPos
                        if (origin == null) {
                            status.text = "Waiting for your location. Try again once the map locates you."
                            return@setOnClickListener
                        }
                        tiles.forEach { tile ->
                            tile.isSelected = tile === this
                            tile.background = ui.pressable(Palette.INSET, 12,
                                if (tile.isSelected) 0xffe45258.toInt() else Palette.BORDER)
                        }
                        val request = generation.incrementAndGet()
                        showRadius(5)
                        status.text = "Searching within 5 km…"
                        val key = if (prefs.isMapsManualLimitReached() || prefs.allMapsKeysExhaustedToday()) "" else apiKey
                        Thread {
                            var google: List<SearchSuggestion>? = null
                            var unavailable = false
                            var backup: List<SearchSuggestion>? = null
                            val offlineHits=if (offlineMode) offlinePlaces("",origin,category) else null
                            val (km, matches) = category.find { radiusKm ->
                                if (generation.get() != request) return@find emptyList()
                                host.runOnUiThread {
                                    if (generation.get() == request) {
                                        showRadius(radiusKm)
                                        status.text = "Searching within $radiusKm km…"
                                    }
                                }
                                val radius = radiusKm * 1000
                                if (offlineHits!=null) return@find offlineHits.filter { (it.distanceMeters ?: Int.MAX_VALUE)<=radius }
                                val query = "[out:json][timeout:5];nwr${category.filter}" +
                                    "(around:$radius,${origin.latitude},${origin.longitude});out center;"
                                val osm = if (unavailable) emptyList() else runCatching {
                                    overpassResults(query, origin, category.title)
                                }.getOrElse {
                                    unavailable = true
                                    emptyList()
                                }
                                val local = osm.filter { (it.distanceMeters ?: Int.MAX_VALUE) <= radius }
                                if (local.isNotEmpty()) local else {
                                    val fallback = google ?: fetchPlacesTextSearch(category.searchQuery,
                                        origin, key, slow = true, radiusMeters = 30_000.0).also { google = it }
                                    val outsideOverpass = if (unavailable && fallback.isEmpty()) {
                                        backup ?: fetchNominatimSuggestions(category.searchQuery, origin,
                                            radiusKm = 30.0).also { backup = it }
                                    } else fallback
                                    outsideOverpass.filter { (it.distanceMeters ?: Int.MAX_VALUE) <= radius }
                                }
                            }
                            host.runOnUiThread {
                                if (generation.get() != request || sheet?.isShowing != true) return@runOnUiThread
                                val mapMatches = matches.filter { item ->
                                    item.point?.let { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 } == true
                                }.take(12)
                                if (mapMatches.isEmpty()) {
                                    status.text = if (offlineHits!=null) "No matches in downloaded coverage. Try emergency numbers." else if (unavailable) "Couldn’t load nearby results. Tap the service to retry."
                                        else "No ${category.title.lowercase(Locale.ROOT)} mapped within 30 km."
                                    return@runOnUiThread
                                }
                                showRadius(km)
                                helpPins = mapMatches
                                helpPinCategory = category
                                followScooter = false
                                updateControlPills()
                                sheet?.dismiss()
                                fitHelpPinsWhenReady = !mapReady
                                drawHelpPins(fit = true)
                                host.toast("${mapMatches.size} ${category.title.lowercase(Locale.ROOT)} within $km km")
                            }
                        }.start()
                    }
                }
            }.toTypedArray(), weighted = true)
        }
        sheet = ui.sheet(
            ui.text("Nearby assistance", 20f, Palette.TEXT, Ui.Weight.BOLD),
            *rows.toTypedArray(),
            ui.hstack(3, *radii.toTypedArray(), weighted = true), status,
            ui.button("Emergency numbers", Ui.Btn.SECONDARY, 44) { Emergency.show(host) },
            ui.button("Clear assistance pins", Ui.Btn.SECONDARY, 44) {
                helpPins = emptyList()
                helpPinCategory = null
                fitHelpPinsWhenReady = false
                drawHelpPins(fit = false)
                sheet?.dismiss()
            }.apply { visibility = if (helpPins.isEmpty()) View.GONE else View.VISIBLE },
        )
        sheet?.setOnDismissListener { generation.incrementAndGet() }
        initial?.let { tiles.getOrNull(categories.indexOf(it))?.performClick() }
    }

    /** Zero-API nearby POI finder via OpenStreetMap Overpass around [origin] (25 km radius, closest-first). */
    private fun fetchOverpassNearbyPois(query: String, origin: GeoPoint): List<SearchSuggestion> {
        val pattern = NearbySearchLogic.buildOsmNameRegex(query)
        if (pattern.isEmpty()) return emptyList()
        val ql = String.format(
            Locale.US,
            "[out:json][timeout:2];(node[\"name\"~\"%s\",i](around:25000,%.5f,%.5f);way[\"name\"~\"%s\",i](around:25000,%.5f,%.5f);node[\"brand\"~\"%s\",i](around:25000,%.5f,%.5f);way[\"brand\"~\"%s\",i](around:25000,%.5f,%.5f););out center 10;",
            pattern, origin.latitude, origin.longitude,
            pattern, origin.latitude, origin.longitude,
            pattern, origin.latitude, origin.longitude,
            pattern, origin.latitude, origin.longitude,
        )
        return overpassResults(ql, origin)
    }

    private fun overpassResults(ql: String, origin: GeoPoint, fallback: String? = null): List<SearchSuggestion> {
        val primary = "https://overpass-api.de/api/interpreter"
        val kumi = "https://overpass.kumi.systems/api/interpreter"
        val endpoints = if (fallback == null) listOf(primary, kumi)
            else listOf(kumi, primary, "https://overpass.private.coffee/api/interpreter")
        for (ep in endpoints) {
            try {
                val body = "data=" + URLEncoder.encode(ql, "UTF-8")
                val nearby = fallback != null
                val conn = (URL(if (nearby) "$ep?$body" else ep).openConnection() as HttpURLConnection).apply {
                    requestMethod = if (nearby) "GET" else "POST"
                    connectTimeout = if (nearby) 3_500 else 1_600
                    readTimeout = if (fallback == null) 1_800 else 8_000
                    doOutput = !nearby
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    setRequestProperty("User-Agent", "MayureshAccessNav/1.0")
                }
                if (!nearby) conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) continue
                val response = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                if (response.has("remark")) continue
                val els = response.optJSONArray("elements") ?: continue
                val out = ArrayList<SearchSuggestion>(els.length())
                for (i in 0 until els.length()) {
                    val el = els.optJSONObject(i) ?: continue
                    val center = el.optJSONObject("center")
                    val lat = if (el.has("lat")) el.optDouble("lat", Double.NaN) else center?.optDouble("lat", Double.NaN) ?: Double.NaN
                    val lon = if (el.has("lon")) el.optDouble("lon", Double.NaN) else center?.optDouble("lon", Double.NaN) ?: Double.NaN
                    if (lat.isNaN() || lon.isNaN()) continue
                    val tags = el.optJSONObject("tags") ?: continue
                    val title = tags.optString("name").trim().ifBlank { tags.optString("brand").trim() }.ifBlank { fallback.orEmpty() }
                    if (title.isBlank()) continue
                    val sub = listOfNotNull(
                        tags.optString("addr:street").trim().takeIf { it.isNotEmpty() },
                        tags.optString("addr:suburb").trim().takeIf { it.isNotEmpty() } ?: tags.optString("addr:city").trim().takeIf { it.isNotEmpty() },
                        tags.optString("shop").trim().takeIf { it.isNotEmpty() } ?: tags.optString("amenity").trim().takeIf { it.isNotEmpty() },
                    ).distinct().joinToString(", ")
                    val pt = GeoPoint(lat, lon)
                    val distM = distanceMeters(origin, pt).toInt()
                    out += SearchSuggestion(title, sub, null, pt, distM)
                }
                return out.sortedBy { it.distanceMeters ?: Int.MAX_VALUE }
            } catch (_: Exception) {
            }
        }
        if (fallback != null) error("Overpass unavailable")
        return emptyList()
    }

    /** Zero-API nearby POI search via OpenStreetMap Nominatim strictly biased within ~25 km around [origin], sorted closest-first. */
    private fun fetchNominatimSuggestions(query: String, origin: GeoPoint?, radiusKm: Double? = null, bounded: Boolean = true): List<SearchSuggestion> {
        return try {
            val q = URLEncoder.encode(query, "UTF-8")
            val biasParam = if (origin != null) {
                val latPad = radiusKm?.div(110.5) ?: 0.23
                val longitudeScale = kotlin.math.cos(Math.toRadians(origin.latitude)).coerceAtLeast(0.01)
                val lonPad = radiusKm?.div(111.3 * longitudeScale) ?: 0.25
                String.format(
                    Locale.US,
                    "&viewbox=%.4f,%.4f,%.4f,%.4f&bounded=%d",
                    origin.longitude - lonPad,
                    origin.latitude + latPad,
                    origin.longitude + lonPad,
                    origin.latitude - latPad,
                    if (bounded) 1 else 0,
                )
            } else {
                ""
            }
            val url = URL("https://nominatim.openstreetmap.org/search?format=json&addressdetails=1&countrycodes=in&limit=8&q=$q$biasParam")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 2_400
                readTimeout = 2_400
                setRequestProperty("User-Agent", "MayureshAccessNav/1.0")
            }
            if (conn.responseCode !in 200..299) return emptyList()
            val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
            val out = ArrayList<SearchSuggestion>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val lat = obj.optString("lat").toDoubleOrNull() ?: continue
                val lon = obj.optString("lon").toDoubleOrNull() ?: continue
                val pt = GeoPoint(lat, lon)
                val distM = origin?.let { distanceMeters(it, pt).toInt() }
                val addr = obj.optJSONObject("address")
                val rawDisplay = obj.optString("display_name").trim()
                val title = obj.optString("name").trim().ifBlank {
                    rawDisplay.substringBefore(',').trim().ifBlank { query }
                }
                val sub = listOfNotNull(
                    addr?.optString("suburb")?.takeIf { it.isNotBlank() } ?: addr?.optString("neighbourhood")?.takeIf { it.isNotBlank() },
                    addr?.optString("city")?.takeIf { it.isNotBlank() } ?: addr?.optString("town")?.takeIf { it.isNotBlank() } ?: addr?.optString("state_district")?.takeIf { it.isNotBlank() },
                    addr?.optString("state")?.takeIf { it.isNotBlank() },
                ).distinct().joinToString(", ").ifBlank { rawDisplay.substringAfter(',', "").trim() }
                out += SearchSuggestion(title, sub, null, pt, distM)
            }
            out.sortedBy { it.distanceMeters ?: Int.MAX_VALUE }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun buildSuggestionRow(
        item: SearchSuggestion,
        onTap: () -> Unit,
        onLaunchMaps: (() -> Unit)? = null,
    ): LinearLayout {
        val is24 = DateFormat.is24HourFormat(host)
        val etaLine = if (!item.isYourLocationAction) {
            formatRecommendationEta(item.distanceMeters, prefs.travelMode, is24)
        } else {
            null
        }
        return LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(14), ui.dp(10), ui.dp(12), ui.dp(10))
            isClickable = true
            isFocusable = true
            background = ui.pressable(0x00000000, 12, 0x00000000)
            val col = LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(ui.text(item.title, 14f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (item.subtitle.isNotBlank()) {
                    addView(ui.text(item.subtitle, 11.5f, Palette.MUTED).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                if (!etaLine.isNullOrBlank()) {
                    addView(ui.text(etaLine, 11.5f, Palette.ACCENT_SOFT, Ui.Weight.MEDIUM).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
            }
            addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = if (onLaunchMaps != null) ui.dp(8) else 0
            })
            if (onLaunchMaps != null) {
                addView(ui.text("${travelModeIcon(prefs.travelMode)} Maps ↗", 11f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
                    setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
                    background = ui.accentPressable(10)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onLaunchMaps() }
                })
            }
            setOnClickListener { onTap() }
        }
    }

    private fun hideMinimalSuggestions() {
        minSuggestGen++
        minSuggestRunnable?.let { uiHandler.removeCallbacks(it) }
        minSuggestionsCard.visibility = View.GONE
        minSuggestionsCard.removeAllViews()
    }

    private fun scheduleMinimalSuggestions(query: String) {
        minSuggestRunnable?.let { uiHandler.removeCallbacks(it) }
        val gen = ++minSuggestGen
        if (query.length < 2) {
            if (minSearchInput.hasFocus()) renderMinimalSuggestions(quickLocationSuggestions())
            else hideMinimalSuggestions()
            return
        }
        if (currentPos == null) seedInitialLocation()
        val origin = rawGpsPos ?: currentPos
        val offline = !OfflineRouteCache.isNetworkAvailable(host)
        showSuggestionStatus(minSuggestionsCard, "Searching places…", minimal = true)
        val current = { gen == minSuggestGen }
        minSuggestRunnable = Runnable {
            suggestionExecutor.execute {
                if (!current()) return@execute
                val items = queryLiveSuggestions(query, origin, offline, current)
                host.runOnUiThread {
                    if (!LiveDestinationSearch.accepts(gen, minSuggestGen, query, minSearchInput.text.toString(),
                            screenVisible && mode == Mode.MINIMAL && !host.isDestroyed,
                            !isRouteLocked() || searchEditingWhileLocked)) return@runOnUiThread
                    if (items.isEmpty()) showSuggestionStatus(minSuggestionsCard,
                        if (offline) "No saved places found." else "No suggestions. Tap Go to search the full name.", minimal = true)
                    else renderMinimalSuggestions(items)
                }
            }
        }.also { uiHandler.postDelayed(it, LiveDestinationSearch.DEBOUNCE_MS) }
    }

    private fun renderMinimalSuggestions(items: List<SearchSuggestion>) {
        minSuggestionsCard.removeAllViews()
        if (minSearchInput.text.isNullOrBlank() && renderRecentSearchesInto(minSuggestionsCard, minimal = true)) {
            minSuggestionsCard.visibility = View.VISIBLE
            return
        }
        if (items.isEmpty()) {
            minSuggestionsCard.visibility = View.GONE
            return
        }
        items.take(5).forEachIndexed { idx, item ->
            if (idx > 0) {
                minSuggestionsCard.addView(View(ui.ctx).apply {
                    setBackgroundColor(Palette.BORDER)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
            }
            val row = buildSuggestionRow(
                item = item,
                onTap = { pickMinimalSuggestion(item, launchExternal = false) },
                onLaunchMaps = if (item.isYourLocationAction) null else {
                    { pickMinimalSuggestion(item, launchExternal = true) }
                },
            )
            minSuggestionsCard.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        minSuggestionsCard.visibility = View.VISIBLE
    }

    private fun pickMinimalSuggestion(item: SearchSuggestion, launchExternal: Boolean) {
        hideMinimalSuggestions()
        val imm = host.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(minSearchInput.windowToken, 0)
        if (item.isYourLocationAction) {
            refreshOriginGps(showToast = true)
            return
        }
        suppressMinSearchWatch = true
        minSearchInput.setText(item.title)
        minSearchInput.setSelection(item.title.length)
        suppressMinSearchWatch = false
        val isParkedItem = item.title.startsWith("🅿️")
        val label = if (item.subtitle.isNotBlank() && !isParkedItem) "${item.title}, ${item.subtitle}" else item.title
        if (item.point != null) {
            previewMinimalDestination(
                item.point,
                item.title,
                placeId = item.placeId,
                queryText = if (isParkedItem) null else label,
                launchExternal = launchExternal,
            )
            return
        }
        val pid = item.placeId ?: return
        val gen = ++searchGen
        routeStatusNote = "Loading ETA for \"${item.title}\"…"
        refreshMinimal()
        Thread {
            val resolved = resolvePlaceDetails(pid) ?: resolveGeocoderPlace(label)
            host.runOnUiThread {
                if (gen != searchGen) return@runOnUiThread
                if (resolved == null) {
                    routeStatusNote = null
                    refreshMinimal()
                    host.toast("Couldn't resolve \"${item.title}\".")
                } else {
                    previewMinimalDestination(
                        resolved.point,
                        item.title,
                        placeId = resolved.placeId ?: pid,
                        queryText = resolved.queryText.ifBlank { label },
                        launchExternal = launchExternal,
                    )
                }
            }
        }.start()
    }

    private fun triggerMinimalSearch() {
        val query = minSearchInput.text.toString().trim()
        if (query.isEmpty()) {
            host.toast("Type a place or open Google Maps")
            return
        }
        searchEditingWhileLocked = false
        hideMinimalSuggestions()
        val imm = host.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(minSearchInput.windowToken, 0)
        if (currentPos == null) seedInitialLocation()
        val gen = ++searchGen
        routeStatusNote = "Finding \"$query\" & ETA…"
        refreshMinimal()
        Thread {
            val resolved = resolveSearchQuery(query, currentPos)
            host.runOnUiThread {
                if (gen != searchGen) return@runOnUiThread
                if (resolved != null) {
                    previewMinimalDestination(
                        resolved.point,
                        resolved.title,
                        placeId = resolved.placeId,
                        queryText = resolved.queryText,
                        launchExternal = false,
                    )
                } else {
                    routeStatusNote = null
                    refreshMinimal()
                    host.toast("Place not found locally — opening Google Maps")
                    NavRepository.markExternalHandoff(query)
                    val url = buildExternalMapsUrl(null, query, null, query, prefs.travelMode)
                    host.launchExternalGoogleMaps(Uri.parse(url))
                }
            }
        }.start()
    }

    private fun previewMinimalDestination(
        target: GeoPoint,
        label: String,
        placeId: String? = null,
        queryText: String? = null,
        launchExternal: Boolean,
    ) {
        searchEditingWhileLocked = false
        lastProgressSegIdx = -1
        lastProgressPoint = null
        lastJsProgressPoint = null
        destPos = target
        recordRecentSearch(label, queryText.orEmpty(), target, placeId)
        showAllRecentSearches = false
        destLabel = label
        destPlaceId = placeId
        destQueryText = queryText
        lastAutoSyncedHint = label
        lastAutoSyncedWasRoadOnly = false
        routeOptions = emptyList()
        selectedRouteIndex = 0
        dismissedFasterAltKey = null
        activeTrafficIntervals = emptyList()
        routeSteps = emptyList()
        currentStepIdx = 0
        if (currentPos == null) seedInitialLocation()
        val origin = currentPos
        if (origin != null) {
            val direct = listOf(origin, target)
            activeRoutePoints = direct
            val meters = distanceMeters(origin, target).toInt()
            routeDistanceM = meters
            routeDurationSec = ((meters / 1000.0) / travelModeSpeedKmh(prefs.travelMode) * 3600.0).toInt().coerceAtLeast(60)
            routeStatusNote = if (launchExternal) "Opening Google Maps…" else "Calculating road directions (0 API)…"
            if (!launchExternal) {
                startMinimalInAppNavigation(announce = false)
            }
            updateFuelPredictionAndPumpCheck(checkPumps = false)
            pushRouteToJs(direct, target, label, fitCamera = !launchExternal)
            refreshMinimal()
            refresh3dHud()

            val gen = ++searchGen
            val travelMode = prefs.travelMode
            Thread {
                val osrmRoutes = OsrmRouter.fetchRoutes(
                    origLat = origin.latitude,
                    origLng = origin.longitude,
                    destLat = target.latitude,
                    destLng = target.longitude,
                    travelMode = travelMode,
                ).map { r ->
                    ComputedRoute(
                        distanceMeters = r.distanceMeters,
                        durationSeconds = r.durationSeconds,
                        description = r.description,
                        points = r.points.map { GeoPoint(it.latitude, it.longitude) },
                        trafficIntervals = emptyList(),
                        steps = r.steps, osm = true,
                    )
                }
                val routes = if (osrmRoutes.isNotEmpty()) {
                    osrmRoutes
                } else if (hasApiKey && !prefs.isMapsManualLimitReached()) {
                    recordMapsApiUseWithRotation()
                    fetchRoutesApi(origin, target)
                } else {
                    emptyList()
                }
                val route = routes.firstOrNull()
                host.runOnUiThread {
                    if (gen != searchGen || destPos != target || route == null || route.points.size < 2) return@runOnUiThread
                    routeOptions = routes
                    selectedRouteIndex = 0
                    activeRoutePoints = route.points
                    activeTrafficIntervals = route.trafficIntervals
                    routeSteps = route.steps
                    currentStepIdx = 0
                    routeDistanceM = route.distanceMeters
                    routeDurationSec = route.durationSeconds
                    routeStatusNote = route.description.takeIf { it.isNotBlank() }?.let { "Via $it" }
                    if (!launchExternal && externalNavSnap == null) {
                        startMinimalInAppNavigation(announce = true)
                    }
                    updateFuelPredictionAndPumpCheck(checkPumps = true)
                    pushRouteToJs(route.points, target, label, fitCamera = !navActive)
                    saveActiveNavState()
                    refreshMinimal()
                    refresh3dHud()
                }
            }.start()
        } else {
            if (!launchExternal) {
                routeStatusNote = "Tap Your location for GPS or Open Google Maps"
                startMinimalInAppNavigation(announce = false)
            }
            refreshMinimal()
            refresh3dHud()
        }
        if (launchExternal) {
            openExternalTurnByTurn()
        }
    }

    private fun startMinimalInAppNavigation(announce: Boolean) {
        if (destPos == null) return
        if (!hasLocationPermission()) {
            host.requestMapLocation()
        } else {
            startLocationUpdates()
        }
        resetArrivalCheck()
        navActive = true
        externalNavSnap = null
        followScooter = true
        NavRepository.beginInAppSession(destLabel)
        voice.mode = prefs.voiceMode
        voice.initIfNeeded()
        flyoverNotices.reset()
        startArrivalPoll()
        updateInAppGuidance(announceStart = announce)
        saveActiveNavState()
    }

    // ---- Live Search Recommendations + Geocoding --------------------------

    private fun syncBottomChrome() {
        if (!viewsReady) return
        val inPractice = practiceRide != null
        val hideForEditing = searchEditingWhileLocked || searchInput.hasFocus() || suggestionsCard.visibility == View.VISIBLE
        val hideAllPractice = inPractice && timelineHideAll
        val isRiding = prefs.ridingView && !hideForEditing && !inPractice && (navActive || externalNavSnap != null)
        if (screenVisible) ThemeDecor.setRiding(isRiding)
        ridingViewPill.text = if (prefs.ridingView) "✕ Exit Ride" else "Ride"
        ridingViewPill.setTextColor(if (prefs.ridingView) 0xFFFFFFFF.toInt() else Palette.TEXT)
        ridingViewPill.background = if (prefs.ridingView) {
            ui.pressable(Palette.ACCENT, 20, Palette.ACCENT)
        } else {
            ui.pressable(withAlpha(Palette.SHEET, 0xD8), 20, Palette.BORDER)
        }
        ridingViewPill.visibility = if (!hideForEditing && !inPractice && (navActive || externalNavSnap != null)) View.VISIBLE else View.GONE
        saveEntrancePill.visibility = if (hideForEditing || inPractice || isRiding) View.GONE else View.VISIBLE
        markParkedPill.visibility = if (hideForEditing || inPractice || isRiding) View.GONE else View.VISIBLE
        if (isRiding) {
            recenterPill.minimumHeight = ui.dp(58)
            recenterPill.textSize = 16f
            recenterPill.setPadding(ui.dp(24), 0, ui.dp(24), 0)
            recenterPill.text = "⌖ RE-CENTRE"
        } else {
            recenterPill.minimumHeight = ui.dp(48)
            recenterPill.textSize = 14f
            recenterPill.setPadding(ui.dp(16), 0, ui.dp(16), 0)
            recenterPill.text = "⌖ Re-centre"
        }
        // Keep rightControlsCol (Compass, Layers/Traffic, 3D, Locate) in their original positions during Test Ride / Replay, hidden in immersive Ride mode.
        searchLayersButton.visibility = if (hideForEditing) View.VISIBLE else View.GONE
        rightControlsCol.visibility = if (hideForEditing || hideAllPractice || (isRiding && prefs.ridingHideSideControls)) View.GONE else View.VISIBLE
        // Keep bottomStack visible (carrying circular speedometer + Re-centre pill) floating cleanly above Ride Player.
        bottomStack.visibility = if (hideForEditing) View.GONE else View.VISIBLE
        recenterPill.visibility = if (hideAllPractice) View.GONE else View.VISIBLE
        (bottomStack.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            val targetBottom = when {
                hideAllPractice -> ui.dp(56)
                inPractice -> {
                    val dockH = practiceControls.height.takeIf { it > 0 } ?: ui.dp(if (timelineMinimized) 58 else 248)
                    dockH + ui.dp(14)
                }
                else -> ui.dp(8)
            }
            if (lp.bottomMargin != targetBottom) {
                lp.bottomMargin = targetBottom
                bottomStack.layoutParams = lp
            }
        }
        bottomSheet.visibility = if (hideForEditing || inPractice || (isRiding && prefs.ridingHideSheet)) View.GONE else View.VISIBLE
        if (hideForEditing || hideAllPractice) {
            musicStrip.view.visibility = View.GONE
            layerPopupOpen = false
            layerPopupScroll.visibility = View.GONE
            fasterAltBanner.visibility = View.GONE
            fuelRiskBanner.visibility = View.GONE
            bikeBanner.visibility = View.GONE
            permissionBanner.visibility = View.GONE
            listenerBanner.visibility = View.GONE
        } else if (inPractice) {
            musicStrip.view.visibility = View.GONE
            fasterAltBanner.visibility = View.GONE
            fuelRiskBanner.visibility = View.GONE
            bikeBanner.visibility = View.GONE
            permissionBanner.visibility = View.GONE
            listenerBanner.visibility = View.GONE
        } else {
            val hideBanners = isRiding && prefs.ridingHideBanners
            if (isRiding && prefs.ridingHideSideControls) {
                layerPopupOpen = false
                layerPopupScroll.visibility = View.GONE
            }
            musicStrip.view.visibility = if (prefs.showMusicBar && !(isRiding && prefs.ridingHideMusic)) View.VISIBLE else View.GONE
            sheetDrawerContent.visibility = if (sheetExpanded && !isRiding) View.VISIBLE else View.GONE
            permissionBanner.visibility = if (hideBanners || hasLocationPermission()) View.GONE else View.VISIBLE
            listenerBanner.visibility = if (hideBanners || host.hasListenerAccess()) View.GONE else View.VISIBLE
            fuelRiskBanner.visibility = if (hideBanners || visibleFuelRisk() == null) View.GONE else View.VISIBLE
            if (hideBanners) {
                fasterAltBanner.visibility = View.GONE
                bikeBanner.visibility = View.GONE
            }
        }
        updateTrafficFreshnessPill()
    }

    private fun hideSuggestions() {
        suggestGen++
        suggestRunnable?.let { uiHandler.removeCallbacks(it) }
        suggestionsCard.visibility = View.GONE
        suggestionsCard.removeAllViews()
        syncBottomChrome()
    }

    private fun scheduleSuggestions(query: String) {
        suggestRunnable?.let { uiHandler.removeCallbacks(it) }
        val gen = ++suggestGen
        if (navActive) {
            hideSuggestions()
            return
        }
        if (query.length < 2) {
            if (searchInput.hasFocus()) renderSuggestions(quickLocationSuggestions())
            else hideSuggestions()
            return
        }
        if (currentPos == null) seedInitialLocation()
        val origin = rawGpsPos ?: currentPos
        val offline = offlineMode || !OfflineRouteCache.isNetworkAvailable(host)
        showSuggestionStatus(suggestionsCard, if (offline) "Searching saved places…" else "Searching places…", minimal = false)
        val current = { gen == suggestGen }
        suggestRunnable = Runnable {
            suggestionExecutor.execute {
                if (!current()) return@execute
                val items = queryLiveSuggestions(query, origin, offline, current)
                host.runOnUiThread {
                    if (!LiveDestinationSearch.accepts(gen, suggestGen, query, searchInput.text.toString(),
                            screenVisible && mode == Mode.API_3D && !host.isDestroyed && !navActive,
                            !isRouteLocked() || searchEditingWhileLocked)) return@runOnUiThread
                    if (items.isEmpty()) showSuggestionStatus(suggestionsCard,
                        if (offline) "No saved places found. Download an offline region." else "No suggestions. Try a fuller name or tap Search.", minimal = false)
                    else renderSuggestions(items)
                }
            }
        }.also { uiHandler.postDelayed(it, LiveDestinationSearch.DEBOUNCE_MS) }
    }

    private fun renderSuggestions(items: List<SearchSuggestion>) {
        suggestionsCard.removeAllViews()
        if (searchInput.text.isNullOrBlank() && renderRecentSearchesInto(suggestionsCard, minimal = false)) {
            suggestionsCard.visibility = View.VISIBLE
            syncBottomChrome()
            return
        }
        if (items.isEmpty()) {
            suggestionsCard.visibility = View.GONE
            syncBottomChrome()
            return
        }
        items.take(5).forEachIndexed { idx, item ->
            if (idx > 0) {
                suggestionsCard.addView(View(ui.ctx).apply {
                    setBackgroundColor(Palette.BORDER)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
            }
            val row = buildSuggestionRow(item = item, onTap = { pickSuggestion(item) })
            suggestionsCard.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        suggestionsCard.visibility = View.VISIBLE
        syncBottomChrome()
    }

    private fun pickSuggestion(item: SearchSuggestion) {
        hideSuggestions()
        hideKeyboard()
        if (item.isYourLocationAction) {
            refreshOriginGps(showToast = true)
            return
        }
        suppressSearchWatch = true
        searchInput.setText(item.title)
        searchInput.setSelection(item.title.length)
        suppressSearchWatch = false
        val isParkedItem = item.title.startsWith("🅿️")
        val label = if (item.subtitle.isNotBlank() && !isParkedItem) "${item.title}, ${item.subtitle}" else item.title
        if (item.point != null) {
            setDestination(
                item.point,
                item.title,
                placeId = item.placeId,
                queryText = if (isParkedItem) null else label,
                photoNames = item.photoNames,
            )
            return
        }
        val pid = item.placeId ?: return
        val gen = ++searchGen
        routeStatusNote = "Loading \"${item.title}\"…"
        refresh3dHud()
        Thread {
            val resolved = resolvePlaceDetails(pid) ?: resolveGeocoderPlace(label)
            host.runOnUiThread {
                if (gen != searchGen) return@runOnUiThread
                if (resolved == null) {
                    routeStatusNote = null
                    refresh3dHud()
                    host.toast("Couldn't resolve \"${item.title}\".")
                } else {
                    setDestination(
                        resolved.point,
                        item.title,
                        placeId = resolved.placeId ?: pid,
                        queryText = resolved.queryText.ifBlank { label },
                        photoNames = resolved.photoNames.ifEmpty { item.photoNames },
                    )
                }
            }
        }.start()
    }

    /** Identify the installed package and actual signing certificate for Android-restricted Places keys. */
    private fun HttpURLConnection.identifyPlacesClient() {
        setRequestProperty("X-Android-Package", host.packageName)
        placesSigningFingerprint?.let { setRequestProperty("X-Android-Cert", it) }
    }

    /** Google Places text search supports name relevance for destinations and distance for nearby services. */
    private fun fetchPlacesTextSearch(query: String, origin: GeoPoint, key: String, slow: Boolean = false, radiusMeters: Double = 15_000.0, preferRelevance: Boolean = false): List<SearchSuggestion> {
        var curKey = key.trim()
        val maxAttempts = prefs.mapsApiKeys.size.coerceAtLeast(1)
        for (attempt in 0 until maxAttempts) {
            if (curKey.isEmpty()) return emptyList()
            try {
                val body = JSONObject().apply {
                    put("textQuery", query)
                    put("rankPreference", if (preferRelevance) "RELEVANCE" else "DISTANCE")
                    put("maxResultCount", 6)
                    put("languageCode", "en")
                    put("regionCode", "IN")
                    put(
                        "locationBias",
                        JSONObject().put(
                            "circle",
                            JSONObject()
                                .put("center", JSONObject().put("latitude", origin.latitude).put("longitude", origin.longitude))
                                .put("radius", radiusMeters),
                        ),
                    )
                }
                val url = URL("https://places.googleapis.com/v1/places:searchText")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = if (slow) 6_000 else 2_000
                    readTimeout = if (slow) 8_000 else 2_200
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("X-Goog-Api-Key", curKey)
                    identifyPlacesClient()
                    setRequestProperty("X-Goog-FieldMask", "places.id,places.displayName,places.formattedAddress,places.location,places.photos")
                }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() }
                    AppLog.d("Maps", "Places Text HTTP $code: ${err?.take(120)}")
                    if (code == 429) {
                        curKey = rotateKeyAndNotify(curKey, "HTTP 429 (Places Text)") ?: return emptyList()
                        continue
                    }
                    return emptyList()
                }
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONObject(text).optJSONArray("places") ?: return emptyList()
                val out = ArrayList<SearchSuggestion>(arr.length())
                for (i in 0 until arr.length()) {
                    val pl = arr.optJSONObject(i) ?: continue
                    val pid = pl.optString("id").takeIf { it.isNotBlank() }
                    val title = pl.optJSONObject("displayName")?.optString("text").orEmpty().trim()
                    if (title.isBlank()) continue
                    val formatted = pl.optString("formattedAddress").orEmpty().trim()
                    val loc = pl.optJSONObject("location") ?: continue
                    val lat = loc.optDouble("latitude", Double.NaN)
                    val lng = loc.optDouble("longitude", Double.NaN)
                    if (lat.isNaN() || lng.isNaN()) continue
                    val pt = GeoPoint(lat, lng)
                    val distM = distanceMeters(origin, pt).toInt()
                    val photosArr = pl.optJSONArray("photos")
                    val photoNamesList = ArrayList<String>()
                    if (photosArr != null) {
                        for (pIdx in 0 until minOf(photosArr.length(), 8)) {
                            photosArr.optJSONObject(pIdx)?.optString("name")?.takeIf { it.isNotBlank() }?.let { photoNamesList += it }
                        }
                    }
                    out += SearchSuggestion(
                        title = title,
                        subtitle = formatted,
                        placeId = pid,
                        point = pt,
                        distanceMeters = distM,
                        photoName = photoNamesList.firstOrNull(),
                        photoNames = photoNamesList,
                    )
                }
                return out.sortedBy { it.distanceMeters ?: Int.MAX_VALUE }
            } catch (e: Exception) {
                AppLog.d("Maps", "Places Text error: ${e.javaClass.simpleName}: ${e.message}")
                return emptyList()
            }
        }
        return emptyList()
    }

    private fun fetchPlacesAutocomplete(query: String, origin: GeoPoint?, key: String): List<SearchSuggestion> {
        var curKey = key.trim()
        val maxAttempts = prefs.mapsApiKeys.size.coerceAtLeast(1)
        for (attempt in 0 until maxAttempts) {
            if (curKey.isEmpty()) return emptyList()
            try {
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
                                    .put("radius", 15_000.0),
                            ),
                        )
                        put("origin", JSONObject().put("latitude", origin.latitude).put("longitude", origin.longitude))
                    }
                }
                val url = URL("https://places.googleapis.com/v1/places:autocomplete")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 3_500
                    readTimeout = 5_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("X-Goog-Api-Key", curKey)
                    identifyPlacesClient()
                    setRequestProperty(
                        "X-Goog-FieldMask",
                        "suggestions.placePrediction.placeId,suggestions.placePrediction.structuredFormat,suggestions.placePrediction.text,suggestions.placePrediction.distanceMeters",
                    )
                }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() }
                    AppLog.d("Maps", "Places Autocomplete HTTP $code: ${err?.take(120)}")
                    if (code == 429) {
                        curKey = rotateKeyAndNotify(curKey, "HTTP 429 (Places Autocomplete)") ?: return emptyList()
                        continue
                    }
                    return emptyList()
                }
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
                    val distM = pred.optInt("distanceMeters", -1).takeIf { it > 0 }
                    out += SearchSuggestion(main, sec, pid, null, distM)
                }
                // Preserve Google relevance; distance is shown separately on each row.
                return out
            } catch (e: Exception) {
                AppLog.d("Maps", "Places Autocomplete error: ${e.javaClass.simpleName}")
                return emptyList()
            }
        }
        return emptyList()
    }

    private data class ResolvedPlace(
        val point: GeoPoint,
        val title: String,
        val queryText: String,
        val placeId: String?,
        val photoName: String? = null,
        val photoNames: List<String> = emptyList(),
    )

    private fun resolvePlaceDetails(placeId: String): ResolvedPlace? {
        var curKey = apiKey
        val maxAttempts = prefs.mapsApiKeys.size.coerceAtLeast(1)
        for (attempt in 0 until maxAttempts) {
            if (curKey.isEmpty()) return null
            try {
                val encodedId = URLEncoder.encode(placeId, "UTF-8")
                val url = URL("https://places.googleapis.com/v1/places/$encodedId?languageCode=en")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    setRequestProperty("X-Goog-Api-Key", curKey)
                    identifyPlacesClient()
                    setRequestProperty("X-Goog-FieldMask", "location,displayName,formattedAddress,photos")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() }
                    AppLog.d("Maps", "Place Details HTTP $code: ${err?.take(120)}")
                    if (code == 429) {
                        curKey = rotateKeyAndNotify(curKey, "HTTP 429 (Place Details)") ?: return null
                        continue
                    }
                    return null
                }
                val obj = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val loc = obj.optJSONObject("location") ?: return null
                val lat = loc.optDouble("latitude", Double.NaN)
                val lng = loc.optDouble("longitude", Double.NaN)
                if (lat.isNaN() || lng.isNaN()) return null
                val display = obj.optJSONObject("displayName")?.optString("text").orEmpty()
                val formatted = obj.optString("formattedAddress").orEmpty()
                val title = display.ifBlank { formatted }
                val queryText = when {
                    display.isNotBlank() && formatted.isNotBlank() && !formatted.startsWith(display, ignoreCase = true) ->
                        "$display, $formatted"
                    formatted.isNotBlank() -> formatted
                    else -> display
                }
                val photosArr = obj.optJSONArray("photos")
                val photoNamesList = ArrayList<String>()
                if (photosArr != null) {
                    for (pIdx in 0 until minOf(photosArr.length(), 8)) {
                        photosArr.optJSONObject(pIdx)?.optString("name")?.takeIf { it.isNotBlank() }?.let { photoNamesList += it }
                    }
                }
                if (photoNamesList.isEmpty()) AppLog.d("Maps", "Place details has no photos for $placeId: ${obj.toString().take(300)}")
                return ResolvedPlace(GeoPoint(lat, lng), title, queryText, placeId, photoNamesList.firstOrNull(), photoNamesList)
            } catch (_: Exception) {
                return null
            }
        }
        return null
    }

    private fun resolveSearchQuery(query: String, origin: GeoPoint?): ResolvedPlace? {
        val effOrigin = origin ?: run {
            seedInitialLocation()
            rawGpsPos ?: currentPos
        }
        // Use the same name-first ranking as the suggestion list.
        val closest = querySuggestions(query, effOrigin).firstOrNull { !it.isYourLocationAction }
        if (closest != null) {
            if (closest.point != null) {
                val qText = if (closest.subtitle.isNotBlank()) "${closest.title}, ${closest.subtitle}" else closest.title
                return ResolvedPlace(closest.point, closest.title, qText, closest.placeId, closest.photoName, closest.photoNames)
            }
            if (!closest.placeId.isNullOrBlank()) {
                resolvePlaceDetails(closest.placeId)?.let { details ->
                    val cleanTitle = closest.title.ifBlank { details.title.ifBlank { query } }
                    return details.copy(
                        title = cleanTitle,
                        queryText = details.queryText.ifBlank { cleanTitle },
                    )
                }
            }
        }
        return resolveGeocoderPlace(query)
    }

    private fun resolveGeocoderPlace(query: String): ResolvedPlace? {
        val ptPair = geocodeDestinationPlace(query) ?: return null
        val (pt, title, placeId) = ptPair
        val preservedQuery = if (title.contains(query, ignoreCase = true)) {
            title
        } else if (title.isNotBlank() && !title.equals(query, ignoreCase = true)) {
            "$query, $title"
        } else {
            query
        }
        return ResolvedPlace(pt, query, preservedQuery, placeId)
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
                val pt = GeoPoint(addr.latitude, addr.longitude)
                val distM = origin?.let { distanceMeters(it, pt).toInt() }
                SearchSuggestion(title, sub, null, pt, distM)
            }.sortedBy { it.distanceMeters ?: Int.MAX_VALUE }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun triggerSearch() {
        if (offlineMode) {
            scheduleSuggestions(searchInput.text.toString().trim())
            return
        }
        val query = searchInput.text.toString().trim()
        if (query.isEmpty()) {
            host.toast("Enter a destination to route")
            return
        }
        searchEditingWhileLocked = false
        hideSuggestions()
        hideKeyboard()
        val gen = ++searchGen
        routeStatusNote = "Finding \"$query\"…"
        refresh3dHud()
        Thread {
            val resolved = resolveSearchQuery(query, currentPos)
            host.runOnUiThread {
                if (gen != searchGen) return@runOnUiThread
                if (resolved == null) {
                    routeStatusNote = null
                    refresh3dHud()
                    host.toast("Couldn't find \"$query\". Try adding city/area or long-press the map.")
                } else {
                    setDestination(
                        resolved.point,
                        resolved.title,
                        placeId = resolved.placeId,
                        queryText = resolved.queryText,
                        photoNames = resolved.photoNames,
                    )
                }
            }
        }.start()
    }

    private fun geocodeAndroidOnly(query: String): Pair<GeoPoint, String>? {
        return try {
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
            val addr = list?.firstOrNull() ?: return null
            val name = listOfNotNull(addr.featureName, addr.subLocality ?: addr.locality)
                .distinct()
                .joinToString(", ")
                .ifBlank { query }
            GeoPoint(addr.latitude, addr.longitude) to name
        } catch (_: Exception) {
            null
        }
    }

    private fun geocodeDestination(query: String): Pair<GeoPoint, String>? =
        geocodeDestinationPlace(query)?.let { it.first to it.second }

    private fun geocodeDestinationPlace(query: String): Triple<GeoPoint, String, String?>? {
        geocodeAndroidOnly(query)?.let { return Triple(it.first, it.second, null) }
        var curKey = apiKey
        val maxAttempts = prefs.mapsApiKeys.size.coerceAtLeast(1)
        val q = URLEncoder.encode(query, "UTF-8")
        for (attempt in 0 until maxAttempts) {
            if (curKey.isEmpty()) return null
            try {
                val url = URL("https://maps.googleapis.com/maps/api/geocode/json?address=$q&language=en&key=$curKey")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6_000
                    readTimeout = 6_000
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() }
                    AppLog.d("Maps", "Geocode HTTP $code: ${err?.take(120)}")
                    if (code == 429) {
                        curKey = rotateKeyAndNotify(curKey, "HTTP 429 (Geocode)") ?: return null
                        continue
                    }
                    return null
                }
                val bodyText = conn.inputStream.bufferedReader().use { it.readText() }
                val root = JSONObject(bodyText)
                val res = root.optJSONArray("results")?.optJSONObject(0) ?: return null
                val loc = res.optJSONObject("geometry")?.optJSONObject("location") ?: return null
                val name = res.optString("formatted_address").ifBlank { query }
                val placeId = res.optString("place_id").takeIf { it.isNotBlank() }
                return Triple(GeoPoint(loc.getDouble("lat"), loc.getDouble("lng")), name, placeId)
            } catch (_: Exception) {
                return null
            }
        }
        return null
    }

    private fun setDestination(
        target: GeoPoint,
        label: String,
        keepNavState: Boolean = false,
        placeId: String? = null,
        queryText: String? = null,
        photoName: String? = null,
        photoNames: List<String> = emptyList(),
        startNavOnReady: Boolean = false,
    ) {
        if (offlineMode) {
            if (!navActive) {
                followScooter=false
                mapLibreWebView?.evaluateJavascript("window.setDest(${target.latitude},${target.longitude}); window.setCamera(${target.latitude},${target.longitude},16,0,0)",null)
            }
            host.toast("New routes require internet. Saved guidance stays available.")
            return
        }
        stopPractice()
        val samePlace = (placeId != null && placeId == destPlaceId) ||
            (destPos != null && abs(destPos!!.latitude - target.latitude) < 1e-4 && abs(destPos!!.longitude - target.longitude) < 1e-4 && label == destLabel)
        val mergedPhotoNames = when {
            photoNames.isNotEmpty() -> photoNames
            !photoName.isNullOrBlank() -> listOf(photoName)
            samePlace -> destPhotoNames
            else -> emptyList()
        }
        searchEditingWhileLocked = false
        startNavWhenRouteReady = startNavOnReady
        if (inspectedPlace != null) {
            inspectedPlace = null
            inspectReqGen++
            jsEval("clearInspectPin();")
        }
        lastProgressSegIdx = -1
        lastProgressPoint = null
        lastJsProgressPoint = null
        destPos = target
        if (!samePlace) recordRecentSearch(label, queryText.orEmpty(), target, placeId)
        destLabel = label
        destPlaceId = placeId
        destQueryText = queryText
        destPhotoNames = mergedPhotoNames
        refreshDestPhotos(target, placeId, destPhotoNames, label)
        if (!keepNavState && externalNavSnap == null) {
            lastAutoSyncedHint = null
        }
        if (!keepNavState) {
            if (navActive) {
                resetArrivalCheck()
                navActive = false
                NavRepository.clearInApp()
            }
            currentStepIdx = 0
            lastGuidance = null
            sheetExpanded = false
        }
        val modeName = travelModeShortLabel(prefs.travelMode).lowercase()
        routeOptions = emptyList()
        selectedRouteIndex = 0
        dismissedFasterAltKey = null
        activeTrafficIntervals = emptyList()
        routeSteps = emptyList()
        routeDistanceM = null
        routeDurationSec = null
        routeStatusNote = if (keepNavState) "Rerouting $modeName path…" else "Calculating $modeName route…"
        val origin = currentPos
        if (origin == null) {
            routeStatusNote = "Waiting for GPS to draw route"
            jsEval("setDestOnly(${target.latitude}, ${target.longitude}, ${JSONObject.quote(label)});")
            saveActiveNavState()
            refresh3dHud()
            return
        }
        if (!keepNavState) {
            followScooter = false
            updateControlPills()
        }
        refresh3dHud()

        val overLimit = !mapLibreOn && prefs.isMapsManualLimitReached()
        if (!mapLibreOn) recordMapsApiUseWithRotation()
        val estKmh = travelModeSpeedKmh(prefs.travelMode)
        if (overLimit) {
            val badge = prefs.mapsQuotaBadge()
            host.toast("Daily limit reached ($badge) — showing direct estimate")
            val direct = listOf(origin, target)
            activeRoutePoints = direct
            val meters = distanceMeters(origin, target).toInt()
            routeDistanceM = meters
            routeDurationSec = ((meters / 1000.0) / estKmh * 3600.0).toInt().coerceAtLeast(60)
            routeStatusNote = "Daily limit ($badge) · Direct estimate"
            pushRouteToJs(direct, target, label, fitCamera = !keepNavState)
            if (navActive) updateInAppGuidance()
            saveActiveNavState()
            refresh3dHud()
            return
        }

        val gen = ++searchGen
        Thread {
            val routes = fetchRoutesApi(origin, target)
            val extRem = externalNavSnap?.remainingMeters?.takeIf { it > 0 }
            val route = if (extRem != null && routes.size > 1) routes.minByOrNull { abs(it.distanceMeters - extRem) } else routes.firstOrNull()
            host.runOnUiThread {
                if (gen != searchGen || destPos != target) return@runOnUiThread
                if (route != null && route.points.size >= 2) {
                    routeOptions = routes
                    selectedRouteIndex = routes.indexOf(route).coerceAtLeast(0)
                    activeRoutePoints = route.points
                    activeTrafficIntervals = route.trafficIntervals
                    if (route.trafficIntervals.isNotEmpty()) lastTrafficUpdatedMs = System.currentTimeMillis()
                    routeSteps = route.steps
                    currentStepIdx = 0
                    routeDistanceM = route.distanceMeters
                    routeDurationSec = route.durationSeconds
                    routeStatusNote = null
                    lastAltCheckAtMs = System.currentTimeMillis()
                    liveTraffic = null
                    cacheActiveRouteForOffline()
                    if (route.trafficIntervals.isNotEmpty() && !trafficOn && prefs.trafficAllowed) {
                        trafficOn = prefs.trafficAllowed
                        jsEval("setTraffic(true);")
                        updateControlPills()
                    }
                    updateFuelPredictionAndPumpCheck(checkPumps = true)
                    pushRouteToJs(route.points, target, label, fitCamera = !keepNavState)
                    if (screenVisible && externalNavSnap != null && chooseGoogleRouteAfterSearch) {
                        chooseGoogleRouteAfterSearch = false
                        if (routes.size > 1) showRouteOptionsDialog()
                    }
                    maybePromptSavedEntrance(target, label)
                } else {
                    val direct = listOf(origin, target)
                    activeRoutePoints = direct
                    routeSteps = emptyList()
                    val meters = distanceMeters(origin, target).toInt()
                    routeDistanceM = meters
                    routeDurationSec = ((meters / 1000.0) / estKmh * 3600.0).toInt().coerceAtLeast(60)
                    routeStatusNote = "Direct estimate (Demo Key limit or offline)"
                    updateFuelPredictionAndPumpCheck(checkPumps = true)
                    pushRouteToJs(direct, target, label, fitCamera = !keepNavState)
                }
                if (navActive) updateInAppGuidance()
                saveActiveNavState()
                refresh3dHud()
                refreshMinimal()
                if (startNavWhenRouteReady) {
                    startNavWhenRouteReady = false
                    if (!navActive && destPos == target) {
                        startInAppNavigation()
                    }
                }
            }
        }.start()
    }

    private fun toggleInAppNavigation() {
        if (externalNavSnap != null && !navActive) {
            openExternalTurnByTurn()
            return
        }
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
        // Starting navigation commits the route currently being previewed and
        // removes the alternatives from the live navigation map.
        previewRouteIndex = null
        routeSelectionLocked = true
        if (activeRoutePoints.size >= 2) {
            pushRouteToJs(
                points = activeRoutePoints,
                dest = destPos!!,
                label = destLabel ?: "Destination",
                fitCamera = false,
                trafficIntervals = activeTrafficIntervals,
                alts = emptyList(),
                chosenIndex = selectedRouteIndex,
            )
        }
        hideSuggestions()
        hideKeyboard()
        exitPinDropMode()
        resetArrivalCheck()
        navActive = true
        externalNavSnap = null
        sheetExpanded = false
        voicePopupOpen = false
        followScooter = true
        is3dTilt = true
        if (!trafficOn && prefs.trafficAllowed) {
            trafficOn = prefs.trafficAllowed
            jsEval("setTraffic(true);")
        }
        startLocationUpdates()
        NavRepository.beginInAppSession(destLabel)
        lastAltCheckAtMs = System.currentTimeMillis()
        liveTraffic = null
        voice.mode = prefs.voiceMode
        voice.initIfNeeded()
        jsEval("setNavCameraMode(true);")
        flyoverNotices.reset()
        startArrivalPoll()
        updateInAppGuidance(announceStart = true)
        saveActiveNavState()
        updateScooterOnMap(animate = true)
        updateControlPills()
        refresh3dHud()
        val bikeNote = if (DashService.liveBike != null) " · Syncing to Access 125 dash" else ""
        host.toast("2-Wheeler Navigation started$bikeNote")
    }

    private fun stopInAppNavigation(clearRouteToo: Boolean) {
        stopPractice()
        rerouteGen++
        rerouteInFlight = false
        resetArrivalCheck()
        navActive = false
        lastGuidance = null
        sheetExpanded = false
        voice.reset()
        NavRepository.clearInApp()
        jsEval("setNavCameraMode(false);")
        if (clearRouteToo) {
            clearRoute()
            return
        }
        saveActiveNavState()
        followScooter = true
        updateScooterOnMap(animate = true)
        updateControlPills()
        refresh3dHud()
        host.toast("Navigation ended")
    }

    private fun startArrivalPoll() {
        uiHandler.removeCallbacks(arrivalPoll)
        if (navActive && screenVisible) uiHandler.postDelayed(arrivalPoll, 2_000L)
    }

    private fun stopArrivalPoll() {
        uiHandler.removeCallbacks(arrivalPoll)
        arrivalDialog?.dismiss()
        arrivalDialog = null
    }

    private fun resetArrivalCheck() {
        stopArrivalPoll()
        trackedArrivalDestination = null
        arrivalCheck.reset()
    }

    private fun trackArrivalDestination(dest: GeoPoint) {
        if (trackedArrivalDestination == dest) return
        arrivalDialog?.dismiss()
        trackedArrivalDestination = dest
        arrivalCheck.reset()
    }

    /** Returns true while the rider is confirming arrival or the app is waiting briefly for GPS. */
    private fun checkPossibleArrival(dest: GeoPoint, label: String): Boolean {
        trackArrivalDestination(dest)
        val now = SystemClock.elapsedRealtime()
        val dashSpeed = DashService.liveBike?.speedKmh?.takeIf {
            System.currentTimeMillis() - prefs.lastBikeAt in 0L..9_000L
        }
        val hint = arrivalCheck.evaluate(now, dashSpeed)
        if (hint != ArrivalCheck.Hint.ASK) {
            arrivalDialog?.dismiss()
            return hint == ArrivalCheck.Hint.HOLD_GUIDANCE
        }
        if (screenVisible && !host.isFinishing && !host.isDestroyed && arrivalDialog?.isShowing != true) {
            val dialog = ThemeDialogBuilder(host, host.dialogTheme)
                .setTitle("Have you arrived?")
                .setMessage("You were near $label. Confirm if you’ve parked or reached your destination.")
                .setPositiveButton("Yes, end navigation") { _, _ ->
                    if (navActive && destPos == dest) finishInAppArrival(dest, label)
                }
                .setNegativeButton("Keep navigating") { _, _ ->
                    arrivalCheck.keepNavigating(SystemClock.elapsedRealtime())
                    uiHandler.post { if (navActive && destPos == dest) updateInAppGuidance() }
                }
                .setOnCancelListener { arrivalCheck.keepNavigating(SystemClock.elapsedRealtime()) }
                .create()
            arrivalDialog = dialog
            dialog.setOnDismissListener { if (arrivalDialog === dialog) arrivalDialog = null }
            dialog.show()
        }
        return true
    }

    private fun finishInAppArrival(dest: GeoPoint, label: String) {
        resetArrivalCheck()
        rerouteGen++
        rerouteInFlight = false
        navActive = false
        sheetExpanded = false
        routeDistanceM = 0
        routeDurationSec = 0
        routeStatusNote = "Arrived at $label"
        prefs.activeNavJson = ""
        Parking.recordArrival(host, dest.latitude, dest.longitude, label)
        applyVoiceSettings()
        val arrived = RouteNavigator.GuidanceState(
            stepIndex = currentStepIdx, icon = ClusterIcon.DESTINATION, metersToTurn = 0.0,
            instruction = "Arrived at $label", nextInstruction = null, nextIcon = null,
            remainingMeters = 0.0, remainingSeconds = 0, offRoute = false, arrived = true,
        )
        lastGuidance = arrived
        voice.onGuidanceUpdate(arrived, label)
        NavRepository.update(NavSnapshot(
            icon = ClusterIcon.DESTINATION, iconSource = NavSnapshot.SOURCE_INAPP,
            metersToTurn = 0.0, instruction = arrived.instruction, remainingMeters = 0.0,
            eta = LocalTime.now(), destinationHint = label, remainingSeconds = 0,
        ))
        NavRepository.scheduleInAppEnd(6_000L)
        host.toast("Arrived at $label")
        jsEval("setNavCameraMode(false);")
        refreshMinimal()
        refresh3dHud()
    }

    private fun updateInAppGuidance(announceStart: Boolean = false) {
        if (!navActive || practiceRide != null) return
        if (NavRepository.shouldYieldInAppToExternal()) {
            yieldInAppToExternalNav(NavRepository.latestExternal ?: NavRepository.current)
            return
        }
        // Prefer the route-snapped fix when the GPS accuracy gate allowed one.
        // This keeps countdown/progression aligned with the displayed scooter puck.
        val navPos = currentPos ?: rawGpsPos ?: return
        // Keep rerouting and alternate-route checks anchored to the raw GPS fix when available.
        val rawPos = rawGpsPos ?: navPos
        val dest = destPos
        val label = destLabel ?: "Destination"
        val guidance = RouteNavigator.evaluate(
            steps = routeSteps,
            currentStepIdx = currentStepIdx,
            pos = navPos.toNav(),
            dest = dest?.toNav(),
            destLabel = label,
            leftHandTraffic = prefs.leftHandTraffic,
            bearingDeg = currentGpsBearing,
            speedKmh = currentSpeedKmh,
        )
        if (dest != null) {
            trackArrivalDestination(dest)
            if (guidance.arrived && arrivalDialog?.isShowing != true &&
                arrivalCheck.hasFreshDestinationFix(SystemClock.elapsedRealtime())
            ) {
                finishInAppArrival(dest, label)
                return
            }
            if (checkPossibleArrival(dest, label) || guidance.arrived) return
        }
        currentStepIdx = guidance.stepIndex
        lastGuidance = guidance
        routeDistanceM = guidance.remainingMeters.toInt()
        RouteRecorder.recordingId?.let { tripId ->
            if (activeTrafficIntervals.isNotEmpty() && activeRoutePoints.size >= 2) {
                val nowMs = System.currentTimeMillis()
                val segIdx = lastProgressSegIdx.coerceIn(0, (activeRoutePoints.size - 2).coerceAtLeast(0))
                val speedEnum = activeTrafficIntervals
                    .firstOrNull { segIdx >= it.startIdx && segIdx < it.endIdx }
                    ?.speed ?: RouteTrafficLogic.TrafficSpeed.NORMAL
                val stateName = speedEnum.name
                if (stateName != lastTrafficLogSpeed || nowMs - lastTrafficLogAtMs >= 12_000L) {
                    lastTrafficLogSpeed = stateName
                    lastTrafficLogAtMs = nowMs
                    RideEventLog.append(
                        host,
                        tripId,
                        ReplayEvent(
                            atMs = nowMs,
                            lat = navPos.latitude,
                            lng = navPos.longitude,
                            speedKmh = currentSpeedKmh,
                            kind = ReplayEventKind.TRAFFIC,
                            detail = stateName,
                        ),
                    )
                }
            }
        }
        val traffic = currentLiveTraffic()
        val remainingSeconds = if (traffic != null && !guidance.offRoute) {
            val fraction = (guidance.remainingMeters / traffic.remainingMeters.coerceAtLeast(1)).coerceAtLeast(0.0)
            (traffic.remainingSeconds * fraction).toInt()
        } else guidance.remainingSeconds
        routeDurationSec = remainingSeconds
        if (warningRoute !== activeRoutePoints) {
            if (warningRoute != activeRoutePoints) {
                flyoverNotices.reset()
                voice.reset()
            }
            warningRoute = activeRoutePoints
        }
        flyoverAhead = flyoverFor(guidance)
        applyVoiceSettings()
        val flyoverNotice = flyoverAhead?.let { flyoverNotices.take(it, guidance.remainingMeters) }
        val flyoverIsNext = flyoverAhead?.key == "step:${guidance.stepIndex + 1}"
        if (announceStart) voice.onNavigationStarted(label, guidance, flyoverNotice, flyoverIsNext)
        else voice.onGuidanceUpdate(guidance, label, flyoverNotice, flyoverIsNext)

        val etaTime = LocalTime.now().plusSeconds(remainingSeconds.toLong())
        NavRepository.update(
            NavSnapshot(
                icon = guidance.icon,
                iconSource = NavSnapshot.SOURCE_INAPP,
                metersToTurn = guidance.metersToTurn,
                instruction = guidance.instruction,
                remainingMeters = guidance.remainingMeters,
                eta = etaTime,
                status = if (guidance.offRoute) SuzukiFrames.NavStatus.REROUTING else SuzukiFrames.NavStatus.OK,
                fromExternalGoogleMaps = false,
                destinationHint = label,
                remainingSeconds = remainingSeconds,
            ),
        )

        val nowMs = System.currentTimeMillis()
        if (guidance.offRoute && dest != null) {
            // Instant 0-ms switch if the rider actually turned onto one of our already-loaded alternate routes!
            val rawNavPt = rawPos.toNav()
            var switchedAlt = false
            if (!routeSelectionLocked && routeOptions.size >= 2) {
                for ((idx, opt) in routeOptions.withIndex()) {
                    if (idx == selectedRouteIndex || opt.points.size < 2) continue
                    val altSnap = RouteNavigator.snapToRoute(rawNavPt, opt.points.map { it.toNav() }, maxSnapMeters = 26.0)
                    if (altSnap != null) {
                        selectRouteOption(idx)
                        host.toast("Following alternate route${opt.description.takeIf { it.isNotBlank() }?.let { " via $it" } ?: ""}")
                        switchedAlt = true
                        break
                    }
                }
            }
            if (!switchedAlt && nowMs - lastRerouteAtMs >= 15_000L) {
                lastRerouteAtMs = nowMs
                rerouteFromCurrentPosition(rawPos, dest, label)
            }
        } else if (!guidance.offRoute && !rerouteInFlight && !trafficRefreshInFlight &&
            nowMs - lastAltCheckAtMs >= 60_000L && dest != null && hasApiKey &&
            prefs.travelMode != Prefs.TRAVEL_WALK && !prefs.isMapsManualLimitReached()
        ) {
            lastAltCheckAtMs = nowMs
            refreshTrafficDuringNav(rawPos, dest, guidance.remainingMeters.toInt())
        }
    }

    /** Seamlessly fetches a fresh route from current off-route position without clearing the active HUD. */
    private fun rerouteFromCurrentPosition(origin: GeoPoint, target: GeoPoint, label: String) {
        if (offlineMode) return
        // GPS can report several consecutive off-route fixes while one network request is
        // running. Keep exactly one reroute in flight; otherwise each fix invalidates the
        // previous generation and the HUD can remain in REROUTING forever.
        if (rerouteInFlight) return
        rerouteInFlight = true
        val rGen = ++rerouteGen
        val travelMode = prefs.travelMode
        val preferApi3d = mode == Mode.API_3D && hasApiKey && !prefs.isMapsManualLimitReached()
        routeStatusNote = "Recalculating route…"
        refresh3dHud()
        refreshMinimal()
        Thread {
            val routes = runCatching {
                if (preferApi3d) {
                    recordMapsApiUseWithRotation()
                    fetchRoutesApi(origin, target).ifEmpty {
                        OsrmRouter.fetchRoutes(origin.latitude, origin.longitude, target.latitude, target.longitude, travelMode).map { r ->
                            ComputedRoute(r.distanceMeters, r.durationSeconds, r.description, r.points.map { GeoPoint(it.latitude, it.longitude) }, emptyList(), r.steps, osm=true)
                        }
                    }
                } else {
                    OsrmRouter.fetchRoutes(origin.latitude, origin.longitude, target.latitude, target.longitude, travelMode).map { r ->
                        ComputedRoute(r.distanceMeters, r.durationSeconds, r.description, r.points.map { GeoPoint(it.latitude, it.longitude) }, emptyList(), r.steps, osm=true)
                    }.ifEmpty {
                        if (hasApiKey && !prefs.isMapsManualLimitReached()) {
                            recordMapsApiUseWithRotation()
                            fetchRoutesApi(origin, target)
                        } else {
                            emptyList()
                        }
                    }
                }
            }.getOrElse {
                AppLog.d("Maps", "Reroute request failed: ${it.message}")
                emptyList()
            }
            val chosen = routes.firstOrNull { it.points.size >= 2 && it.steps.isNotEmpty() }
                ?: routes.firstOrNull { it.points.size >= 2 }
            host.runOnUiThread {
                if (rGen != rerouteGen) return@runOnUiThread
                rerouteInFlight = false
                if (!navActive || destPos != target) return@runOnUiThread
                if (chosen == null) {
                    routeStatusNote = "Route refresh failed · keeping current route"
                    refresh3dHud()
                    refreshMinimal()
                    AppLog.d("Maps", "Reroute returned no usable route; retaining current route")
                    return@runOnUiThread
                }
                lastProgressSegIdx = -1
                lastProgressPoint = null
                lastSnappedPosition = null
                lastJsProgressPoint = null
                routeOptions = routes
                selectedRouteIndex = routes.indexOf(chosen).coerceAtLeast(0)
                dismissedFasterAltKey = null
                activeRoutePoints = chosen.points
                activeTrafficIntervals = chosen.trafficIntervals
                if (chosen.trafficIntervals.isNotEmpty()) lastTrafficUpdatedMs = System.currentTimeMillis()
                routeSteps = chosen.steps
                currentStepIdx = 0
                routeDistanceM = chosen.distanceMeters
                routeDurationSec = chosen.durationSeconds
                routeStatusNote = chosen.description.takeIf { it.isNotBlank() }?.let { "Rerouted via $it" }
                RouteRecorder.recordingId?.let { tripId ->
                    RideEventLog.append(
                        host,
                        tripId,
                        ReplayEvent(
                            atMs = System.currentTimeMillis(),
                            lat = origin.latitude,
                            lng = origin.longitude,
                            speedKmh = currentSpeedKmh,
                            kind = ReplayEventKind.REROUTE,
                            detail = routeStatusNote ?: "Route recalculated",
                        ),
                    )
                }
                cacheActiveRouteForOffline()
                updateFuelPredictionAndPumpCheck(checkPumps = true)
                pushRouteToJs(chosen.points, target, label, fitCamera = false)
                updateInAppGuidance()
                saveActiveNavState()
                refresh3dHud()
                refreshMinimal()
            }
        }.start()
    }

    private fun selectRouteOption(idx: Int) {
        val chosen = routeOptions.getOrNull(idx) ?: return
        val dest = destPos ?: return
        lastProgressSegIdx = -1
        lastProgressPoint = null
        lastJsProgressPoint = null
        liveTraffic = null
        lastSnappedPosition = null
        lastSnappedAtMs = 0L
        if (navActive) currentPos = rawGpsPos ?: currentPos
        selectedRouteIndex = idx
        dismissedFasterAltKey = null
        activeRoutePoints = chosen.points
        activeTrafficIntervals = chosen.trafficIntervals
        routeSteps = chosen.steps
        currentStepIdx = 0
        routeDistanceM = chosen.distanceMeters
        routeDurationSec = chosen.durationSeconds
        routeStatusNote = chosen.description.takeIf { it.isNotBlank() }?.let { "Via $it" }
        updateFuelPredictionAndPumpCheck(checkPumps = true)
        pushRouteToJs(
            points = chosen.points,
            dest = dest,
            label = destLabel ?: "Destination",
            fitCamera = !navActive,
            trafficIntervals = chosen.trafficIntervals,
            alts = routeOptions,
            chosenIndex = idx,
        )
        if (navActive) {
            updateInAppGuidance()
            host.toast("Switched route${chosen.description.takeIf { it.isNotBlank() }?.let { " via $it" } ?: ""}")
        }
        saveActiveNavState()
        refresh3dHud()
    }

    private fun restoreActiveRoutePreview() {
        previewRouteIndex = null
        val dest = destPos ?: return
        if (activeRoutePoints.size >= 2) {
            pushRouteToJs(activeRoutePoints, dest, destLabel ?: "Destination", fitCamera = false,
                trafficIntervals = activeTrafficIntervals, alts = routeOptions, chosenIndex = selectedRouteIndex)
        }
    }

    private fun previewRouteOption(idx: Int) {
        if (idx !in routeOptions.indices) return
        if (idx == selectedRouteIndex) return
        // A map tap is a preview action: switch the highlighted/active candidate
        // immediately and zoom to its complete bounds. The rider can still choose
        // another route until Start Nav is pressed.
        previewRouteIndex = idx
        selectRouteOption(idx)
        previewRouteIndex = idx
    }

    private fun currentE20Rate(): Double? =
        prefs.manualE20Price.takeIf { it > 0f }?.toDouble() ?: e20Price?.rupeesPerLitre

    private fun computeRouteTiers(): List<RouteTrafficLogic.RouteTier> {
        if (routeOptions.isEmpty()) return emptyList()
        val rate = currentE20Rate()
        val costs = if (rate == null) {
            routeOptions.map { 0.0 }
        } else {
            routeOptions.map { r ->
                RouteFuelPredictor.estimateE20Cost(
                    r.distanceMeters, r.durationSeconds, r.trafficIntervals, r.points.size,
                    rate,
                ).expectedCostInr
            }
        }
        val durs = routeOptions.map { it.durationSeconds }
        val dists = routeOptions.map { it.distanceMeters }
        return RouteTrafficLogic.assignRouteTiers(costs, durs, dists)
    }

    private fun showRouteOptionsDialog() {
        if (routeOptions.size < 2) {
            host.toast("Only one route available")
            return
        }
        ensureBikeRestrictions(routeOptions.map { it.points })
        routeOptionsDialog?.dismiss()
        routeOptionsDialog = buildRouteOptionsDialog()
        routeOptionsDialog?.show()
    }

    /** Rebuilds the open sheet when a bike-restriction lookup finishes. */
    private fun refreshRouteOptionsDialog() {
        val open = routeOptionsDialog
        if (open == null || !open.isShowing) return
        val rebuilt = buildRouteOptionsDialog()
        open.dismiss()
        routeOptionsDialog = rebuilt
        rebuilt.show()
    }

    private fun buildRouteOptionsDialog(): android.app.Dialog {
        val tiers = computeRouteTiers()
        val fuel = FuelStore.state(host)
        val fuelSpec = FuelStore.spec(host)
        val mileage = FuelBook.mileage(fuel.refills)
        val bike = DashService.liveBike
        val rate = currentE20Rate() ?: RouteFuelPredictor.E20_PETROL_RATE_INR
        val cards = ArrayList<View>(routeOptions.size + 1)
        cards += ui.vstack(
            2,
            ui.text("Choose Route (${routeOptions.size})", 18f, Palette.TEXT, Ui.Weight.BOLD),
            ui.text("Tap a route, then confirm to lock it for this trip.", 12f, Palette.MUTED),
        )
        var dlg: android.app.Dialog? = null
        routeOptions.forEachIndexed { idx, r ->
            val tier = tiers.getOrElse(idx) { RouteTrafficLogic.RouteTier.YELLOW }
            val selected = idx == selectedRouteIndex
            val (accentCol, softBg, borderCol) = when (tier) {
                RouteTrafficLogic.RouteTier.GREEN -> Triple(0xFF4ADE80.toInt(), 0x2416A34A, 0xFF22C55E.toInt())
                RouteTrafficLogic.RouteTier.YELLOW -> Triple(0xFFFACC15.toInt(), 0x24CA8A04, 0xFFEAB308.toInt())
                RouteTrafficLogic.RouteTier.RED -> Triple(0xFFF87171.toInt(), 0x24DC2626, 0xFFEF4444.toInt())
            }
            val road = r.description.ifBlank { "Route ${idx + 1}" }
            val tierPill = ui.text(tier.badge, 10f, accentCol, Ui.Weight.BOLD).apply {
                background = ui.rounded(softBg, 8, withAlpha(borderCol, 0x88))
                setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3))
            }
            val selectedPill = if (selected) {
                ui.text("✓ SELECTED", 10f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
                    background = ui.accentGradient(8)
                    setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3))
                }
            } else null
            val badgeRow = LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(tierPill)
                if (selectedPill != null) {
                    addView(selectedPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(6) })
                }
            }
            val time = com.mayureshraval.accessnav.trips.TripFormat.duration(r.durationSeconds.toLong())
            val mainLine = ui.text("${formatDist(r.distanceMeters.toDouble())} · $time", 16f, if (selected) accentCol else Palette.TEXT, Ui.Weight.BOLD)
            val fuelLine = if (fuelSpec != null && prefs.travelMode != Prefs.TRAVEL_WALK) {
                val plan = RouteFuelPredictor.predict(r.points.map { it.toNav() }, r.distanceMeters,
                    r.durationSeconds, r.trafficIntervals, fuel, fuelSpec, mileage,
                    bike?.odoKm ?: fuel.lastOdoKm ?: 0, FuelStore.maxBars(host), bike?.fuelBars)
                val litres = String.format(Locale.US, "%.2f L", plan.expectedLitresUsed)
                val cost = RouteFuelPredictor.formatCostRupees(plan.expectedLitresUsed * rate)
                val bars = plan.projectedEndBars?.let { if (it == 0) " · Refuel before reserve" else " · $it/5 bars at arrival" }.orEmpty()
                ui.text("Est. $litres · $cost$bars", 12.5f, Palette.TEXT_SOFT)
            } else null
            val roadLine = ui.text("via $road", 12.5f, Palette.MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val trafficKnown = r.trafficIntervals.isNotEmpty() || r.trafficAware
            val congestion = if (prefs.travelMode != Prefs.TRAVEL_WALK && r.points.size >= 2) {
                RouteTrafficLogic.summarizeCongestion(
                    points = r.points.map { it.toNav() },
                    intervals = r.trafficIntervals,
                    trafficKnown = trafficKnown,
                    viaDriveFallback = r.trafficFromDriveFallback,
                )
            } else null
            val trafficPill: TextView? = congestion?.let { summary ->
                val (bg, stroke, fg) = when (summary.level) {
                    RouteTrafficLogic.CongestionLevel.CLEAR -> Triple(0x2616A34A, 0x8022C55E.toInt(), 0xFF86EFAC.toInt())
                    RouteTrafficLogic.CongestionLevel.SLOW -> Triple(0x26D97706, 0x80FBBF24.toInt(), 0xFFFDE68A.toInt())
                    RouteTrafficLogic.CongestionLevel.HEAVY -> Triple(0x26DC2626, 0x80EF4444.toInt(), 0xFFFCA5A5.toInt())
                    RouteTrafficLogic.CongestionLevel.UNKNOWN -> Triple(0x22475569, 0x6664748B, Palette.MUTED)
                }
                ui.text(summary.label, 11f, fg, Ui.Weight.BOLD).apply {
                    background = ui.rounded(bg, 8, stroke)
                    setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                }
            }
            val bikeSpans = if (bikeMode()) bikeSpansFor(r.points) else null
            // For TWO_WHEELER routes Google already avoids most bans; only strong (confirmed) OSM tags get the red warning.
            val bikeLine: TextView? = when {
                !bikeMode() -> null
                bikeSpans == null -> ui.text("Checking bike rules…", 11.5f, Palette.MUTED)
                bikeSpans.isEmpty() -> ui.text("✓ No bike restrictions in map data", 11.5f, 0xFF4ADE80.toInt(), Ui.Weight.BOLD)
                else -> {
                    val confirmed = bikeSpans.filter { it.confirmed }
                    if (confirmed.isNotEmpty()) {
                        ui.text(
                            "\uD83D\uDEAB\uD83C\uDFCD ${BikeRestrictions.routeLabel(confirmed)}",
                            11.5f, 0xFFF87171.toInt(), Ui.Weight.BOLD,
                        )
                    } else {
                        // Inferred only (expressway-class without explicit motorcycle=no) — soft hint.
                        ui.text(
                            "⚠ ${BikeRestrictions.routeLabel(bikeSpans)}",
                            11.5f, 0xFFFBBF24.toInt(), Ui.Weight.BOLD,
                        )
                    }
                }
            }
            val bar = View(ui.ctx).apply { background = ui.rounded(borderCol, 3) }
            val barHeight = when {
                bikeLine != null && trafficPill != null -> 88
                bikeLine != null || trafficPill != null -> 70
                else -> 52
            }
            val rowCard = LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ui.pressable(if (selected) softBg else Palette.INSET, 16, if (selected) borderCol else withAlpha(borderCol, 0x77))
                setPadding(ui.dp(10), ui.dp(12), ui.dp(12), ui.dp(12))
                isClickable = true
                isFocusable = true
                addView(bar, LinearLayout.LayoutParams(ui.dp(4), ui.dp(barHeight)).apply { marginEnd = ui.dp(12) })
                addView(ui.vstack(4, *listOfNotNull(badgeRow, mainLine, trafficPill, fuelLine, roadLine, bikeLine).toTypedArray()), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                setOnClickListener {
                    dlg?.dismiss()
                    routeOptionsDialog = null
                    previewRouteOption(idx)
                }
            }
            cards += rowCard
        }
        cards += ui.button("Save route guidance and offline map", Ui.Btn.SECONDARY, 46) {
            dlg?.dismiss()
            routeOptionsDialog = null
            openMapManager(true)
        }
        dlg = ui.sheet(*cards.toTypedArray())
        return dlg!!
    }

    private fun coordPhotoKey(target: GeoPoint?, label: String?): String? {
        if (target == null) return null
        val lbl = label?.trim().orEmpty().takeUnless { it.equals("Pinned Destination", ignoreCase = true) || it.startsWith("🅿️") }.orEmpty()
        return if (lbl.isNotBlank()) {
            String.format(Locale.US, "%.4f,%.4f:%s", target.latitude, target.longitude, lbl)
        } else {
            String.format(Locale.US, "%.4f,%.4f", target.latitude, target.longitude)
        }
    }

    private fun startInspectingMapPoint(pt: GeoPoint, placeId: String?) {
        val reqGen = ++inspectReqGen
        val distStr = currentPos?.let { formatDist(distanceMeters(it, pt)) }
        val initName = if (placeId != null) "Loading place info…" else "Map Location"
        val initInfo = listOfNotNull(
            distStr?.let { "$it away" },
            String.format(Locale.US, "%.4f, %.4f", pt.latitude, pt.longitude),
        ).joinToString(" · ")
        inspectedPlace = InspectedPlace(pt, initName, initInfo, placeId, loading = true)
        photoFailNote = null
        applyDestPhotos(emptyList())
        jsEval("setInspectPin(${pt.latitude}, ${pt.longitude});")
        refresh3dHud()

        val photoGen = ++photoFetchGen
        val cached = placeId?.let { placePhotosCache[it] } ?: coordPhotoKey(pt, null)?.let { placePhotosCache[it] }
        if (cached != null) {
            applyDestPhotos(cached)
        }
        val queryArg = ""
        val pidArg = JSONObject.quote(placeId.orEmpty())
        jsEval("fetchJsPlaceDetailsAndPhotos($photoGen, $reqGen, $pidArg, ${JSONObject.quote(queryArg)}, ${pt.latitude}, ${pt.longitude}, true);")

        // Fallback/parallel Kotlin resolution (Android Geocoder + Places v1 REST if available)
        Thread {
            val restPlace = if (!placeId.isNullOrBlank() && hasApiKey && !prefs.allMapsKeysExhaustedToday()) {
                resolvePlaceDetails(placeId)
            } else {
                null
            }
            val geoName = if (restPlace == null) reverseGeocodeLabel(pt) else null
            val canPhotos = hasApiKey && !prefs.allMapsKeysExhaustedToday() && !prefs.isMapsManualLimitReached()
            val photoNamesToFetch = if (!canPhotos) emptyList() else
                restPlace?.photoNames.orEmpty().ifEmpty { findPhotoNames(if (restPlace != null) null else placeId, restPlace?.title ?: geoName?.substringBefore(',')?.trim(), restPlace?.point ?: pt) }
            val restBitmaps = photoNamesToFetch.take(4).mapNotNull { fetchPlacePhotoBitmap(it) }
            host.runOnUiThread {
                val cur = inspectedPlace
                if (reqGen != inspectReqGen || cur == null || destPos != null) return@runOnUiThread
                if (restPlace != null) {
                    val info = listOfNotNull(
                        distStr?.let { "$it away" },
                        restPlace.queryText.removePrefix(restPlace.title).trimStart(',', ' ').takeIf { it.isNotBlank() },
                    ).joinToString(" · ").ifBlank { cur.info }
                    inspectedPlace = cur.copy(
                        point = restPlace.point,
                        name = restPlace.title.ifBlank { cur.name },
                        info = info,
                        placeId = restPlace.placeId ?: cur.placeId,
                        loading = false,
                    )
                } else if (cur.loading && !geoName.isNullOrBlank()) {
                    inspectedPlace = cur.copy(
                        name = geoName.substringBefore(',').trim().ifBlank { geoName },
                        info = listOfNotNull(distStr?.let { "$it away" }, geoName).distinct().joinToString(" · "),
                        loading = false,
                    )
                }
                if (restBitmaps.isNotEmpty() && photoGen == photoFetchGen) {
                    cacheDestPhotos(restPlace?.point ?: pt, restPlace?.placeId ?: placeId, restPlace?.photoNames ?: emptyList(), inspectedPlace?.name, restBitmaps)
                    applyDestPhotos(restBitmaps)
                }
                refresh3dHud()
            }
            if (restBitmaps.isEmpty()) {
                showNoPhotos(
                    photoGen,
                    photoFailNote ?: when {
                        !hasApiKey -> "no API key"
                        !canPhotos -> "Google photo limit reached today"
                        photoNamesToFetch.isEmpty() -> "no photos returned"
                        else -> null
                    },
                )
            }
        }.start()
    }

    private fun reverseGeocodeLabel(pt: GeoPoint): String? {
        return try {
            val g = Geocoder(host, Locale.ENGLISH)
            @Suppress("DEPRECATION")
            val list = g.getFromLocation(pt.latitude, pt.longitude, 2)
            val a = list?.firstOrNull() ?: return null
            listOfNotNull(
                a.featureName?.takeIf { it.isNotBlank() && !it.all { ch -> ch.isDigit() || ch == '+' || ch == '-' } },
                a.subLocality ?: a.thoroughfare,
                a.locality,
            ).distinct().joinToString(", ").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private fun clearInspectedPlace(keepRouteClear: Boolean = false) {
        if (inspectedPlace == null && !keepRouteClear) return
        inspectedPlace = null
        inspectReqGen++
        jsEval("clearInspectPin();")
        if (!keepRouteClear && destPos == null) {
            photoFetchGen++
            applyDestPhotos(emptyList())
            refresh3dHud()
        }
    }

    private fun navigateToInspectedPlace(autoStartNav: Boolean) {
        val p = inspectedPlace ?: return
        if (practiceRide != null) stopPractice(resumeNavigation = false)
        val label = p.name.takeUnless { it == "Loading place info…" } ?: "Selected Place"
        val query = if (p.info.isNotBlank()) "$label, ${p.info}" else label
        setDestination(
            target = p.point,
            label = label,
            placeId = p.placeId,
            queryText = query,
            startNavOnReady = autoStartNav,
        )
    }

    private fun cacheDestPhotos(
        target: GeoPoint,
        placeId: String?,
        photoNames: List<String>,
        label: String?,
        bitmaps: List<Bitmap>,
    ) {
        if (bitmaps.isEmpty()) return
        val coordKey = coordPhotoKey(target, label)
        synchronized(placePhotosCache) {
            if (placePhotosCache.size > 16) placePhotosCache.clear()
            photoNames.firstOrNull()?.let { placePhotosCache[it] = bitmaps }
            if (!placeId.isNullOrBlank()) placePhotosCache[placeId] = bitmaps
            if (!coordKey.isNullOrBlank()) placePhotosCache[coordKey] = bitmaps
        }
    }

    private fun refreshDestPhotos(target: GeoPoint, placeId: String?, explicitPhotoNames: List<String>, label: String?) {
        val gen = ++photoFetchGen
        val coordKey = coordPhotoKey(target, label)
        val cached = explicitPhotoNames.firstNotNullOfOrNull { placePhotosCache[it] }
            ?: placeId?.let { placePhotosCache[it] }
            ?: coordKey?.let { placePhotosCache[it] }
        if (cached != null && cached.isNotEmpty()) {
            applyDestPhotos(cached)
            return
        }
        photoFailNote = null
        applyDestPhotos(emptyList())
        val hasNamedFallback = !label.isNullOrBlank() &&
            !label.equals("Pinned Destination", ignoreCase = true) &&
            !label.startsWith("🅿️")
        val canUseGoogleRest = hasApiKey && !prefs.isMapsManualLimitReached() && !prefs.allMapsKeysExhaustedToday()

        // Query Google Maps JS PlacesService inside the WebView (works with Maps JS / Demo Keys and pulls up to 10 Google Maps photos!)
        if (!offlineMode && mode == Mode.API_3D && mapReady && (hasNamedFallback || !placeId.isNullOrBlank())) {
            val pidArg = JSONObject.quote(placeId.orEmpty())
            val qArg = JSONObject.quote(label.orEmpty())
            jsEval("fetchJsPlaceDetailsAndPhotos($gen, -1, $pidArg, $qArg, ${target.latitude}, ${target.longitude}, false);")
        }

        if (!canUseGoogleRest) {
            showNoPhotos(
                gen,
                when {
                    !hasApiKey -> "no API key"
                    else -> "Google photo limit reached today"
                },
            )
            return
        }
        Thread {
            photoFailNote = null
            val resolvedNames = if (explicitPhotoNames.isNotEmpty()) explicitPhotoNames else findPhotoNames(placeId, label, target)
            val bitmaps = ArrayList<Bitmap>(4)
            for (name in resolvedNames.take(4)) {
                val bmp = fetchPlacePhotoBitmap(name) ?: continue
                bitmaps += bmp
                val snapshot = bitmaps.toList()
                host.runOnUiThread {
                    if (gen != photoFetchGen || (destPos == null && inspectedPlace == null)) return@runOnUiThread
                    destPhotoNames = resolvedNames
                    cacheDestPhotos(target, placeId, resolvedNames, label, snapshot)
                    applyDestPhotos(snapshot)
                }
            }
            if (bitmaps.isEmpty()) showNoPhotos(gen, photoFailNote ?: if (resolvedNames.isEmpty()) "no photos returned" else null)
        }.start()
    }

    /** Google had no photo for this place: say so on the card instead of leaving it blank. */
    private fun showNoPhotos(gen: Int, reason: String?) {
        host.runOnUiThread {
            if (gen != photoFetchGen || (destPos == null && inspectedPlace == null)) return@runOnUiThread
            if (destPhotoGalleryWrap.visibility == View.VISIBLE && destPhotoGalleryRow.childCount > 0) return@runOnUiThread
            destThumbView.visibility = View.GONE
            destPhotoGalleryRow.removeAllViews()
            destPhotoCountText.text = "No photos available for this location" + reason?.let { " ($it)" }.orEmpty()
            destPhotoGalleryWrap.visibility = View.VISIBLE
        }
    }

    /** Photo names for a place: by ID first, then by name and location when the ID gives none. */
    private fun findPhotoNames(placeId: String?, label: String?, target: GeoPoint): List<String> {
        if (!placeId.isNullOrBlank()) {
            val byId = resolvePlaceDetails(placeId)?.photoNames.orEmpty()
            if (byId.isNotEmpty()) return byId
        }
        val named = !label.isNullOrBlank() && !label.equals("Pinned Destination", ignoreCase = true) && !label.startsWith("🅿️") &&
            !label.equals("Loading place info…") && !label.equals("Map Location") && !label.equals("Selected Place")
        if (named) {
            val bySearch = fetchPlacesTextSearch(label!!, target, apiKey, slow = true).firstOrNull { it.photoNames.isNotEmpty() }?.photoNames.orEmpty()
            if (bySearch.isNotEmpty()) return bySearch
        }
        return emptyList()
    }

    private fun handleJsPlaceDetails(jsonStr: String) {
        val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return
        val reqId = obj.optInt("reqId", -1)
        val inspectId = obj.optInt("inspectId", -1)
        val isInspect = obj.optBoolean("isInspect", false)
        val name = obj.optString("name").trim()
        val address = obj.optString("address").trim()
        val vicinity = obj.optString("vicinity").trim()
        val category = formatPlaceTypeLabel(obj.optJSONArray("types"))
        val rating = obj.optDouble("rating", Double.NaN)
        val ratingCount = obj.optInt("ratingCount", 0)
        val resolvedPid = obj.optString("placeId").trim().takeIf { it.isNotEmpty() }
        val rLat = obj.optDouble("lat", Double.NaN)
        val rLng = obj.optDouble("lng", Double.NaN)
        val urlArr = obj.optJSONArray("photoUrls")
        val photoUrls = ArrayList<String>()
        if (urlArr != null) {
            for (i in 0 until minOf(urlArr.length(), 10)) {
                urlArr.optString(i).trim().takeIf { it.startsWith("http") }?.let { photoUrls += it }
            }
        }

        host.runOnUiThread {
            if (isInspect && inspectId == inspectReqGen && inspectedPlace != null && destPos == null) {
                val cur = inspectedPlace!!
                val newPt = if (!rLat.isNaN() && !rLng.isNaN()) GeoPoint(rLat, rLng) else cur.point
                val distStr = currentPos?.let { formatDist(distanceMeters(it, newPt)) }
                val ratingStr = if (!rating.isNaN() && rating > 0) {
                    val cntStr = if (ratingCount > 0) " ($ratingCount)" else ""
                    "★ ${String.format(Locale.US, "%.1f", rating)}$cntStr"
                } else null
                val areaStr = address.ifBlank { vicinity }
                val infoLine = listOfNotNull(category, ratingStr, distStr, areaStr)
                    .distinct()
                    .joinToString(" · ")
                    .ifBlank { cur.info }
                inspectedPlace = cur.copy(
                    point = newPt,
                    name = name.ifBlank { if (cur.name == "Loading place info…") "Selected Area" else cur.name },
                    info = infoLine,
                    placeId = resolvedPid ?: cur.placeId,
                    loading = false,
                )
                refresh3dHud()
            }
        }

        if (photoUrls.isEmpty()) return
        Thread {
            val loaded = ArrayList<Bitmap>(photoUrls.size)
            for (u in photoUrls) {
                val bmp = fetchGooglePhotoUrlBitmap(u) ?: continue
                loaded += bmp
                val snapshot = loaded.toList()
                host.runOnUiThread {
                    if (reqId != photoFetchGen || (destPos == null && inspectedPlace == null)) return@runOnUiThread
                    val targetPt = destPos ?: inspectedPlace?.point ?: return@runOnUiThread
                    val label = destLabel ?: inspectedPlace?.name
                    cacheDestPhotos(targetPt, resolvedPid ?: destPlaceId ?: inspectedPlace?.placeId, destPhotoNames, label, snapshot)
                    applyDestPhotos(snapshot)
                }
            }
        }.start()
    }

    private fun formatPlaceTypeLabel(types: JSONArray?): String? {
        if (types == null) return null
        val skip = setOf("point_of_interest", "establishment", "political", "geocode", "premise", "subpremise", "route", "street_address")
        for (i in 0 until types.length()) {
            val raw = types.optString(i).trim()
            if (raw.isEmpty() || raw in skip) continue
            return raw.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }
        }
        return null
    }

    private fun fetchGooglePhotoUrlBitmap(urlStr: String): Bitmap? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 5_000
                readTimeout = 6_000
                setRequestProperty("Referer", "https://localhost/")
                setRequestProperty("Origin", "https://localhost")
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36")
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { BitmapFactory.decodeStream(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun applyDestPhotos(photos: List<Bitmap>) {
        val ext = if (!navActive) externalNavSnap else null
        val isNav = (navActive && destPos != null) || ext != null
        val activeTarget = destPos != null || inspectedPlace != null
        if (photos.isEmpty() || !activeTarget || ext != null) {
            destThumbView.visibility = View.GONE
            destPhotoGalleryRow.removeAllViews()
            destPhotoGalleryWrap.visibility = View.GONE
            return
        }
        destThumbView.setImageBitmap(photos.first())
        destThumbView.visibility = if (!isNav) View.VISIBLE else View.GONE

        destPhotoGalleryRow.removeAllViews()
        val multi = photos.size > 1
        destPhotoCountText.text = if (multi) {
            "Google Maps Photos (${photos.size}) · Swipe to browse · Tap to zoom →"
        } else {
            "Google Maps Photo · Tap to view"
        }
        val cardW = if (multi) ui.dp(176) else ui.dp(296)
        val cardH = if (multi) ui.dp(116) else ui.dp(136)
        photos.forEachIndexed { idx, bmp ->
            val iv = ImageView(ui.ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(bmp)
                isClickable = true
                isFocusable = true
                clipRoundedView(this, ui.dp(13).toFloat())
                setOnClickListener { showPhotoGalleryDialog(photos, idx) }
            }
            destPhotoGalleryRow.addView(
                iv,
                LinearLayout.LayoutParams(cardW, cardH).apply {
                    if (idx > 0) marginStart = ui.dp(8)
                },
            )
        }
        destPhotoGalleryWrap.visibility = View.VISIBLE
    }

    private fun showPhotoGalleryDialog(photos: List<Bitmap>, startIndex: Int) {
        if (photos.isEmpty()) return
        val placeTitle = destLabel ?: inspectedPlace?.name ?: "Place Photos"
        val counter = ui.text("${startIndex + 1} / ${photos.size}", 12.5f, Palette.MUTED, Ui.Weight.BOLD)
        val strip = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val itemW = (ui.ctx.resources.displayMetrics.widthPixels - ui.dp(68)).coerceAtLeast(ui.dp(250))
        val itemH = ui.dp(270)
        photos.forEachIndexed { idx, bmp ->
            val iv = ImageView(ui.ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(bmp)
                clipRoundedView(this, ui.dp(16).toFloat())
            }
            strip.addView(
                iv,
                LinearLayout.LayoutParams(itemW, itemH).apply {
                    if (idx > 0) marginStart = ui.dp(10)
                },
            )
        }
        val scroll = HorizontalScrollView(ui.ctx).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_ALWAYS
            addView(strip)
            post {
                val targetX = startIndex * (itemW + ui.dp(10))
                scrollTo(targetX, 0)
            }
            setOnScrollChangeListener { _, scrollX, _, _, _ ->
                val cur = ((scrollX + itemW / 2) / (itemW + ui.dp(10))).coerceIn(0, photos.lastIndex)
                counter.text = "${cur + 1} / ${photos.size}"
            }
        }
        val content = ui.vstack(
            8,
            ui.hstack(8, ui.text(placeTitle, 16f, Palette.TEXT, Ui.Weight.BOLD).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }, counter),
            scroll,
        ).apply {
            setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
        }
        ThemeDialogBuilder(host, host.dialogTheme)
            .setView(content)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun fetchPlacePhotoBitmap(photoName: String): Bitmap? {
        var curKey = apiKey
        val maxAttempts = prefs.mapsApiKeys.size.coerceAtLeast(1)
        for (attempt in 0 until maxAttempts) {
            if (curKey.isEmpty()) return null
            try {
                // skipHttpRedirect=true returns clean JSON { "photoUri": "https://lh3.googleusercontent.com/..." }
                val metaUrl = URL("https://places.googleapis.com/v1/$photoName/media?maxWidthPx=480&skipHttpRedirect=true&key=$curKey")
                val conn = (metaUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    setRequestProperty("X-Goog-Api-Key", curKey)
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() }
                    AppLog.d("Maps", "Place photo meta HTTP $code: ${err?.take(300)}")
                    photoFailNote = "photo HTTP $code" + (runCatching { JSONObject(err.orEmpty()).optJSONObject("error")?.optString("status") }.getOrNull()?.takeIf { it.isNotBlank() }?.let { " $it" } ?: "")
                    if (code == 429) {
                        curKey = rotateKeyAndNotify(curKey, "HTTP 429 (Place Photo)") ?: return null
                        continue
                    }
                    return null
                }
                val ct = conn.contentType.orEmpty().lowercase(Locale.US)
                if (ct.startsWith("image/")) {
                    return conn.inputStream.use { BitmapFactory.decodeStream(it) }
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val photoUri = JSONObject(body).optString("photoUri").trim()
                if (photoUri.isBlank()) return null
                val imgConn = (URL(photoUri).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    connectTimeout = 6_000
                    readTimeout = 6_000
                }
                if (imgConn.responseCode !in 200..299) return null
                return imgConn.inputStream.use { BitmapFactory.decodeStream(it) }
            } catch (e: Exception) {
                AppLog.d("Maps", "Place photo fetch error: ${e.message}")
                photoFailNote = "photo error ${e.javaClass.simpleName}"
                return null
            }
        }
        return null
    }

    private fun refreshTrafficDuringNav(origin: GeoPoint, dest: GeoPoint, remainingMeters: Int) {
        if (offlineMode || mapLibreOn || !prefs.trafficAllowed) return
        val path = activeRoutePoints
        val externalTrip = if (!navActive && externalNavSnap != null) NavRepository.externalTripSeq else null
        val oldTraffic = activeTrafficIntervals
        val current = routeOptions.getOrNull(selectedRouteIndex)
        val steps = routeSteps
        val gen = searchGen
        val reroute = rerouteGen
        val requestedAt = System.currentTimeMillis()
        val mode = prefs.travelMode
        val previousSegment = lastProgressSegIdx.takeIf { it >= 0 }
        val bearing = currentGpsBearing
        trafficRefreshInFlight = true
        recordMapsApiUseWithRotation()
        Thread {
            try {
                val selected = path.map { it.toNav() }
                val snap = RouteNavigator.snapToRoute(origin.toNav(), selected, maxSnapMeters = 65.0,
                    previousSegmentIndex = previousSegment, travelBearingDeg = bearing)
                    ?: return@Thread
                val remaining = listOf(snap.point) + selected.drop(snap.segmentIndex + 1)
                val fresh = fetchRoutesApi(origin, dest)
                val candidates = fresh.map { it to it.points.map { point -> point.toNav() } }
                val comparable = candidates.partition { (_, geometry) -> RouteTrafficLogic.sameCorridor(remaining, geometry) }
                val match = comparable.first.firstOrNull { (route, _) -> route.trafficIntervals.isNotEmpty() }
                    ?: fetchTrafficAlongSelectedPath(origin, dest, mode, remaining)
                    ?: comparable.first.firstOrNull { (route, _) -> route.trafficAware }
                    ?: return@Thread
                val (baseline, geometry) = match
                val intervals = RouteTrafficLogic.refreshIntervals(selected, snap.segmentIndex, oldTraffic,
                    geometry, baseline.trafficIntervals)
                val choices = listOf(ComputedRoute(
                    baseline.distanceMeters, baseline.durationSeconds, current?.description.orEmpty(),
                    path, intervals, steps,
                )) + comparable.second.map { it.first }.filter { it.trafficAware }
                host.runOnUiThread {
                    if (host.isDestroyed || gen != searchGen || reroute != rerouteGen || destPos != dest ||
                        path !== activeRoutePoints || prefs.travelMode != mode || rerouteInFlight ||
                        (if (externalTrip == null) !navActive || lastGuidance?.offRoute != false
                         else navActive || externalNavSnap == null || NavRepository.externalTripSeq != externalTrip)
                    ) return@runOnUiThread
                    activeTrafficIntervals = intervals
                    lastTrafficUpdatedMs = requestedAt
                    if (externalTrip != null) {
                        routeOptions = routeOptions.mapIndexed { index, route ->
                            if (index == selectedRouteIndex) route.copy(trafficIntervals = intervals) else route
                        }
                        pushRouteToJs(path, dest, destLabel ?: "Destination", fitCamera = false)
                        updateFuelPredictionAndPumpCheck(checkPumps = false)
                        refresh3dHud()
                        return@runOnUiThread
                    }
                    liveTraffic = LiveTraffic(path, requestedAt, remainingMeters, baseline.durationSeconds, choices)
                    cacheActiveRouteForOffline()
                    routeOptions = choices
                    selectedRouteIndex = 0
                    previewRouteIndex = null
                    pushRouteToJs(path, dest, destLabel ?: "Destination", fitCamera = false)
                    updateInAppGuidance()
                    updateFuelPredictionAndPumpCheck(checkPumps = false)
                    refreshRouteOptionsDialog()
                    refresh3dHud()
                }
            } finally {
                host.runOnUiThread { trafficRefreshInFlight = false }
            }
        }.start()
    }

    private fun fetchTrafficAlongSelectedPath(
        origin: GeoPoint,
        dest: GeoPoint,
        travelMode: Int,
        remaining: List<RouteNavigator.LatLngPoint>,
    ): Pair<ComputedRoute, List<RouteNavigator.LatLngPoint>>? {
        // Google can leave the selected path out of an alternative search. Shape a
        // traffic-only request along it, then verify Google honoured that corridor.
        val via = RouteTrafficLogic.trafficWaypoints(remaining).map { GeoPoint(it.latitude, it.longitude) }
        if (via.isEmpty() || prefs.isMapsManualLimitReached() || prefs.allMapsKeysExhaustedToday()) return null
        recordMapsApiUseWithRotation()
        val mode = if (travelMode == Prefs.TRAVEL_CAR) "DRIVE" else "TWO_WHEELER"
        val route = executeComputeRoutes(apiKey, origin, dest, mode, requestTraffic = true,
            requestAlternatives = false, via = via).firstOrNull() ?: return null
        val geometry = route.points.map { it.toNav() }
        return if (route.trafficIntervals.isNotEmpty() && RouteTrafficLogic.sameCorridor(remaining, geometry))
            route to geometry else null
    }

    private fun currentLiveTraffic(): LiveTraffic? = liveTraffic?.takeIf {
        it.path === activeRoutePoints && System.currentTimeMillis() - it.checkedAt in 0L..120_000L
    }

    private fun currentFasterAlternative(): RouteTrafficLogic.AltEvaluation? {
        val latest = currentLiveTraffic() ?: return null
        if (latest.options !== routeOptions) return null
        val summaries = latest.options.mapIndexed { idx, route ->
            RouteTrafficLogic.RouteSummary(idx, route.distanceMeters, route.durationSeconds, route.description)
        }
        return RouteTrafficLogic.fastestFasterAlternative(selectedRouteIndex, summaries)
    }

    private fun clearRoute(skipPractice: Boolean = false) {
        if (!skipPractice) {
            if (timelineClock != null) {
                stopPractice(resumeNavigation = true)
                return
            }
            stopPractice()
        }
        resetArrivalCheck()
        hideBikeBanner()
        searchGen++
        rerouteGen++
        rerouteInFlight = false
        searchEditingWhileLocked = false
        lastProgressSegIdx = -1
        lastProgressPoint = null
        lastJsProgressPoint = null
        if (navActive) {
            navActive = false
            voice.reset()
            NavRepository.clearInApp()
            jsEval("setNavCameraMode(false);")
        }
        destPos = null
        destLabel = null
        destPlaceId = null
        destQueryText = null
        destPhotoNames = emptyList()
        routeSelectionLocked = false
        startNavWhenRouteReady = false
        inspectedPlace = null
        inspectReqGen++
        photoFetchGen++
        applyDestPhotos(emptyList())
        jsEval("clearInspectPin();")
        layerPopupOpen = false
        clearSearchInputsOnly()
        lastAutoSyncedHint = null
        lastAutoSyncedWasRoadOnly = false
        routeOptions = emptyList()
        selectedRouteIndex = 0
        dismissedFasterAltKey = null
        activeTrafficIntervals = emptyList()
        routeSteps = emptyList()
        currentStepIdx = 0
        lastGuidance = null
        routeDistanceM = null
        routeDurationSec = null
        routeStatusNote = null
        activeRoutePoints = emptyList()
        activeFuelPlan = null
        activeFuelRiskNote = null
        fuelRiskWarnedKey = null
        fuelCheckGen++
        sheetExpanded = false
        prefs.activeNavJson = ""
        jsEval("clearRoute();")
        mapLibreWebView?.evaluateJavascript("if(window.setRoute) window.setRoute(null); if(window.setDest) window.setDest(null,null);", null)
        followScooter = true
        updateScooterOnMap(animate = true)
        updateControlPills()
        refresh3dHud()
        refreshMinimal()
    }

    private fun updateRightControlsTopMargin(isNav: Boolean) {
        val lp = rightControlsCol.layoutParams as? FrameLayout.LayoutParams ?: return
        val extraAlt = if (fasterAltBanner.visibility == View.VISIBLE) {
            (fasterAltBanner.height.takeIf { it > 0 } ?: ui.dp(46)) + ui.dp(6)
        } else {
            0
        }
        val extraFuel = if (fuelRiskBanner.visibility == View.VISIBLE) {
            (fuelRiskBanner.height.takeIf { it > 0 } ?: ui.dp(44)) + ui.dp(6)
        } else {
            0
        }
        val extraBike = if (bikeBanner.visibility == View.VISIBLE) {
            (bikeBanner.height.takeIf { it > 0 } ?: ui.dp(48)) + ui.dp(6)
        } else {
            0
        }
        val extraInspect = if (inspectTopCard.visibility == View.VISIBLE) {
            (inspectTopCard.height.takeIf { it > 0 } ?: ui.dp(58)) + ui.dp(6)
        } else {
            0
        }
        val targetMargin = if (isNav) {
            val bannerBottom = if (navTopWrap.visibility == View.VISIBLE && navTopWrap.height > 0) {
                topStack.paddingTop + navTopWrap.height + extraAlt + extraFuel + extraBike + ui.dp(10)
            } else {
                ui.dp(172) + extraAlt + extraFuel + extraBike
            }
            maxOf(ui.dp(172) + extraAlt + extraFuel + extraBike, bannerBottom)
        } else {
            ui.dp(84) + extraFuel + extraBike + extraInspect
        }
        if (lp.topMargin != targetMargin) {
            lp.topMargin = targetMargin
            rightControlsCol.layoutParams = lp
        }
    }

    private var lastMapIssueDialogKey: String? = null

    private fun showMapIssueDialog(details: String, critical: Boolean) {
        val key = "${critical}:$details"
        if (lastMapIssueDialogKey == key) return
        lastMapIssueDialogKey = key
        val message = if (critical) {
            "CRITICAL FOR 3D MAP\n$details\n\nThis stops the in-app 3D map from loading. Your saved routes, Minimal HUD and opening Google Maps can still work. Fix the Google Maps JavaScript API key/billing/API enablement to restore 3D."
        } else {
            "WARNING · CAN USUALLY BE IGNORED\n$details\n\nIf the map and route are working normally, you can ignore this message."
        }
        val builder = ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle(if (critical) "Map needs attention" else "Map warning")
            .setMessage(message)
            .setNegativeButton("Ignore for now", null)
        if (critical) {
            builder.setPositiveButton("Edit API key") { _, _ -> askApiKeyDialog() }
                .setNeutralButton("Use Minimal HUD") { _, _ -> switchToMinimal() }
        }
        builder.show()
    }

    private fun refresh3dHud() {
        if (offlineMode) syncOfflineMap() else updateMapStatus()
        practiceRide?.let { ride ->
            val guidance = ride.guidance ?: return
            searchBar.visibility = View.GONE
            pinBanner.visibility = View.GONE
            inspectTopCard.visibility = if (inspectedPlace != null) View.VISIBLE else View.GONE
            inspectedPlace?.let { p ->
                inspectTopTitle.text = p.name
                inspectTopInfo.text = p.info
            }
            navTopWrap.visibility = View.VISIBLE
            navBannerCard.background = ui.rounded(0xEE0B251F.toInt(), 20, 0xFF22C55E.toInt())
            navRemainingWrap?.visibility = View.VISIBLE
            navProgressBar?.visibility = View.VISIBLE
            navStatusBadge.text = "TEST RIDE"
            navStatusBadge.setTextColor(0xFF86EFAC.toInt())
            navStatusBadge.background = ui.rounded(0x3322C55E, 8)
            navStatusBadge.visibility = if (timelineHeader == null) View.VISIBLE else View.GONE
            timelineSummaryText?.visibility = if (timelineHeader != null) View.VISIBLE else View.GONE
            navTurnRing.set(TurnArt.of(guidance.icon), guidance.metersToTurn)
            val waitingForFix = timelineConfidence == com.mayureshraval.accessnav.trips.ReplayConfidence.UNKNOWN ||
                timelineConfidence == com.mayureshraval.accessnav.trips.ReplayConfidence.BREAK
            navDistText.text = if (waitingForFix) "—" else formatDist(guidance.metersToTurn)
            navInstrText.text = if (waitingForFix) "Waiting for next recorded point" else guidance.instruction
            navThenText.text = guidance.nextInstruction?.let { "Then · $it" }
            navThenPill.visibility = if (!waitingForFix && !timelineHideAll && !guidance.nextInstruction.isNullOrBlank()) View.VISIBLE else View.GONE
            renderFlyoverCue(if (timelineHideAll) null else ride.flyover, showHeight = false)
            syncReplayBarVisibility()
            hideBikeBanner()
            fasterAltBanner.visibility = View.GONE
            navSpeedBubble.visibility = View.VISIBLE
            navSpeedGauge?.setSpeed(timelineCurrentSpeedKmh)
            navSpeedNum.text = if (timelineConfidence == null && timelineHeader != null) timelineCurrentSpeedKmh.toString()
                else if (timelineConfidence == null && timelineCurrentSpeedKmh > 0) timelineCurrentSpeedKmh.toString() else "--"
            syncBottomChrome()
            return
        }
        timelineSummaryText?.visibility = View.GONE
        val liveSpeed = DashService.liveBike?.speedKmh ?: currentSpeedKmh
        speedChip.text = "$liveSpeed km/h"
        val dest = destPos
        val ext = if (!navActive) externalNavSnap else null
        val isNav = (navActive && dest != null) || ext != null
        val note = routeStatusNote
        val is24 = DateFormat.is24HourFormat(host)
        val clockFmt = DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a", Locale.US)

        fixKeyBtn.visibility = if (mapAuthError) View.VISIBLE else View.GONE
        navCloseLeftBtn.visibility = if (isNav) View.VISIBLE else View.GONE
        clearBtn.visibility = if (!isNav && (dest != null || inspectedPlace != null)) View.VISIBLE else View.GONE
        modeTabBar.visibility = if (isNav) View.GONE else View.VISIBLE
        inspectTopCard.visibility = if (!isNav && dest == null && inspectedPlace != null) View.VISIBLE else View.GONE
        inspectedPlace?.let { p ->
            if (inspectTopCard.visibility == View.VISIBLE) {
                inspectTopTitle.text = p.name
                inspectTopInfo.text = p.info
            }
        }
        navSpeedBubble.visibility = if (isNav) View.VISIBLE else View.GONE
        navSpeedGauge?.setSpeed(liveSpeed)
        navSpeedNum.text = if (liveSpeed > 0) liveSpeed.toString() else "--"
        externalMapsBtn.visibility = if (ext != null) View.GONE else View.VISIBLE
        listenerBanner.visibility = if (host.hasListenerAccess()) View.GONE else View.VISIBLE
        updateSearchBarsState()
        val tMode = prefs.travelMode

        val flyover = flyoverAhead?.takeIf { navActive && lastGuidance?.offRoute == false && lastGuidance?.arrived == false }
        renderFlyoverCue(flyover, showHeight = navActive && lastGuidance?.offRoute == false)
        if (isNav) {
            val showSearchWhileNav = searchEditingWhileLocked && ext != null
            searchBar.visibility = if (showSearchWhileNav) View.VISIBLE else View.GONE
            pinBanner.visibility = View.GONE
            if (!showSearchWhileNav) suggestionsCard.visibility = View.GONE
            navTopWrap.visibility = View.VISIBLE
            if (navActive) {
                val g = lastGuidance
                if (g != null) {
                    navTurnRing.set(TurnArt.of(g.icon), g.metersToTurn)
                    navDistText.text = formatDist(g.metersToTurn)
                    navInstrText.text = g.instruction
                    if (g.offRoute) {
                        navStatusBadge.text = "REROUTING"
                        navStatusBadge.setTextColor(0xFFFFE08A.toInt())
                        navStatusBadge.visibility = View.VISIBLE
                    } else {
                        navStatusBadge.visibility = View.GONE
                    }
                    if (!g.nextInstruction.isNullOrBlank()) {
                        navThenText.text = "Then · ${g.nextInstruction}"
                        navThenPill.visibility = View.VISIBLE
                    } else {
                        navThenPill.visibility = View.GONE
                    }
                }
            } else if (ext != null) {
                navTurnRing.set(TurnArt.of(ext.icon), ext.metersToTurn)
                navDistText.text = ext.metersToTurn?.let { formatDist(it) } ?: "--"
                navInstrText.text = ext.instruction?.takeIf { it.isNotBlank() }
                    ?: ext.icon?.label
                    ?: ext.destinationHint
                    ?: "Follow Google Maps route"
                val rerouting = ext.status == SuzukiFrames.NavStatus.REROUTING
                navStatusBadge.text = if (rerouting) "REROUTING · GOOGLE MAPS" else "GOOGLE MAPS"
                navStatusBadge.setTextColor(if (rerouting) 0xFFFFE08A.toInt() else 0xFFB8F5DB.toInt())
                navStatusBadge.visibility = View.VISIBLE
                val hint = ext.destinationHint
                val subTarget = when {
                    !hint.isNullOrBlank() -> "To · $hint"
                    !ext.roadHint.isNullOrBlank() -> "Then · ${ext.roadHint}"
                    else -> null
                }
                if (subTarget != null && navInstrText.text?.toString()?.contains(hint ?: ext.roadHint ?: "", ignoreCase = true) != true) {
                    navThenText.text = subTarget
                    navThenPill.visibility = View.VISIBLE
                } else {
                    navThenPill.visibility = View.GONE
                }
            }
        } else {
            navTopWrap.visibility = View.GONE
            navThenPill.visibility = View.GONE
            fasterAltBanner.visibility = View.GONE
            searchBar.visibility = View.VISIBLE
        }
        refreshRouteAlternativesUi(isNav)
        refreshFuelUi()
        syncBottomChrome()
        updateRightControlsTopMargin(isNav)

        modeTabBar.update(
            tMode,
            routeDistanceM ?: ext?.remainingMeters?.toInt(),
            routeDurationSec ?: ext?.remainingSeconds,
        )

        if (ext != null) {
            applyDestPhotos(emptyList())
            val etaClock = ext.eta?.format(clockFmt)
            val hint = ext.destinationHint ?: destLabel ?: ext.roadHint
            val remaining = ext.remainingSeconds?.let(::formatNavigationDuration)
            etaTitle.text = remaining ?: hint ?: "Google Maps Active"
            etaTitle.setTextColor(0xFF4ADE80.toInt())
            etaTitle.textSize = 19f
            val distClock = listOfNotNull(
                ext.remainingMeters?.let { formatDist(it) },
                etaClock,
                hint,
            ).joinToString(" · ")
            peekSubText.text = distClock.ifBlank { "Google Maps · Tap to expand" }
            trafficSummaryPill.visibility = View.GONE
            metaText.text = listOfNotNull(hint, "Synced live with Google Maps navigation").joinToString(" · ")
            dashNavBtn.visibility = View.VISIBLE
            dashNavBtn.text = "Maps ↗"
            dashNavBtn.background = ui.pressable(Palette.INSET, 14, Palette.BORDER)
            dashNavBtn.setTextColor(Palette.TEXT)
            return
        }
        if (dest == null) {
            trafficSummaryPill.visibility = View.GONE
            val insp = inspectedPlace
            if (insp != null) {
                val iCoordKey = coordPhotoKey(insp.point, insp.name)
                val inspPhotos = (insp.placeId?.let { placePhotosCache[it] })
                    ?: (iCoordKey?.let { placePhotosCache[it] })
                    ?: emptyList()
                applyDestPhotos(inspPhotos)
                etaTitle.setTextColor(Palette.TEXT)
                etaTitle.textSize = 16f
                etaTitle.text = insp.name
                peekSubText.text = insp.info
                metaText.text = listOfNotNull(insp.name, insp.info, "Tap ↗ on top or Route below to ride here").distinct().joinToString(" · ")
                dashNavBtn.visibility = View.VISIBLE
                dashNavBtn.text = "Route"
                dashNavBtn.background = ui.accentPressable(14)
                dashNavBtn.setTextColor(Palette.ON_ACCENT)
                dashNavBtn.setOnClickListener { navigateToInspectedPlace(autoStartNav = false) }
                return
            }
            applyDestPhotos(emptyList())
            etaTitle.setTextColor(Palette.TEXT)
            etaTitle.textSize = 16f
            etaTitle.text = if (mapAuthError) "3D map needs attention" else (note ?: Parking.get(host)?.place?.let { "Near $it" } ?: "Ready (${travelModeShortLabel(tMode)})")
            peekSubText.text = if (mapAuthError) {
                "See the map alert for details. Minimal HUD is still available."
            } else if (sheetExpanded) {
                "Search destination, tap map, or drop 📍 Pin"
            } else {
                "Tap any place on map or search"
            }
            metaText.text = if (mapAuthError) {
                "3D map issue · Tap Edit Key or switch to Minimal HUD. Other navigation options may still work."
            } else {
                currentPos?.let {
                    "GPS ${String.format(Locale.US, "%.4f, %.4f", it.latitude, it.longitude)} · Search or tap map"
                } ?: "Waiting for GPS fix · Search or tap map"
            }
            dashNavBtn.visibility = View.VISIBLE
            dashNavBtn.text = "Open Maps"
            dashNavBtn.background = ui.accentPressable(14)
            dashNavBtn.setTextColor(Palette.ON_ACCENT)
            dashNavBtn.setOnClickListener { toggleInAppNavigation() }
            return
        }
        val coordKey = coordPhotoKey(dest, destLabel)
        val cachedPhotos = destPhotoNames.firstNotNullOfOrNull { placePhotosCache[it] }
            ?: (destPlaceId?.let { placePhotosCache[it] })
            ?: (coordKey?.let { placePhotosCache[it] })
            ?: emptyList()
        applyDestPhotos(cachedPhotos)
        dashNavBtn.setOnClickListener { toggleInAppNavigation() }
        val secs = routeDurationSec
        val dist = routeDistanceM
        if (navActive && secs != null && dist != null) {
            val etaClock = LocalTime.now().plusSeconds(secs.toLong()).format(clockFmt)
            val rate = currentE20Rate()
            val costTag = if (tMode == Prefs.TRAVEL_WALK || rate == null) null else {
                val est = RouteFuelPredictor.estimateE20Cost(
                    dist, secs, activeTrafficIntervals, activeRoutePoints.size,
                    rate,
                )
                "Fuel ~" + RouteFuelPredictor.formatCostRupees(est.expectedCostInr)
            }
            etaTitle.text = formatNavigationDuration(secs)
            etaTitle.setTextColor(0xFF4ADE80.toInt())
            etaTitle.textSize = 19f
            peekSubText.text = listOfNotNull(formatDist(dist.toDouble()), etaClock, costTag).joinToString(" · ")
            renderTrafficSummaryPill(tMode)
            metaText.text = listOfNotNull(destLabel, note ?: "Turn-by-turn synced to Access 125 dash").joinToString(" · ")
            dashNavBtn.visibility = View.GONE
            return
        }
        etaTitle.setTextColor(Palette.TEXT)
        etaTitle.textSize = 16f
        dashNavBtn.visibility = View.VISIBLE
        if (note != null && secs == null) {
            etaTitle.text = destLabel ?: "Routing…"
            peekSubText.text = note
            trafficSummaryPill.visibility = View.GONE
            metaText.text = note
        } else if (secs != null && dist != null) {
            val etaClock = LocalTime.now().plusSeconds(secs.toLong()).format(clockFmt)
            etaTitle.text = formatCompactEtaLine(secs, dist.toDouble(), etaClock) ?: (destLabel ?: "Route")
            peekSubText.text = listOfNotNull(destLabel, note ?: "Tap Start Nav").joinToString(" · ")
            renderTrafficSummaryPill(tMode)
            metaText.text = listOfNotNull(destLabel, note ?: "Turn-by-turn synced to Access 125 dash").joinToString(" · ")
        } else {
            etaTitle.text = destLabel ?: "Destination"
            peekSubText.text = "Tap Start Nav to ride"
            trafficSummaryPill.visibility = View.GONE
            metaText.text = "Tap Start Nav for turn-by-turn inside app & on dash"
        }
        dashNavBtn.text = "Start Nav"
        dashNavBtn.background = ui.accentPressable(14)
        dashNavBtn.setTextColor(Palette.ON_ACCENT)
    }

    private fun renderTrafficSummaryPill(travelMode: Int) {
        if (travelMode == Prefs.TRAVEL_WALK || activeRoutePoints.size < 2) {
            trafficSummaryPill.visibility = View.GONE
            return
        }
        val active = routeOptions.getOrNull(selectedRouteIndex)
        val known = activeTrafficIntervals.isNotEmpty() || active?.trafficAware == true
        val viaDrive = active?.trafficFromDriveFallback == true
        val summary = RouteTrafficLogic.summarizeCongestion(
            points = activeRoutePoints.map { it.toNav() },
            intervals = activeTrafficIntervals,
            trafficKnown = known,
            viaDriveFallback = viaDrive,
        )
        val (bg, stroke, fg) = when (summary.level) {
            RouteTrafficLogic.CongestionLevel.CLEAR -> Triple(0x2616A34A, 0x8022C55E.toInt(), 0xFF86EFAC.toInt())
            RouteTrafficLogic.CongestionLevel.SLOW -> Triple(0x26D97706, 0x80FBBF24.toInt(), 0xFFFDE68A.toInt())
            RouteTrafficLogic.CongestionLevel.HEAVY -> Triple(0x26DC2626, 0x80EF4444.toInt(), 0xFFFCA5A5.toInt())
            RouteTrafficLogic.CongestionLevel.UNKNOWN -> Triple(0x22475569, 0x6664748B, Palette.MUTED)
        }
        trafficSummaryPill.text = summary.label
        trafficSummaryPill.setTextColor(fg)
        trafficSummaryPill.background = ui.rounded(bg, 8, stroke)
        trafficSummaryPill.visibility = View.VISIBLE
    }

    private fun openExternalTurnByTurn() {
        val dest = destPos
        val cleanLabel = destLabel?.trim()?.takeIf {
            it.isNotEmpty() &&
                !it.equals("Pinned Destination", ignoreCase = true) &&
                !it.startsWith("Toward ", ignoreCase = true) &&
                !it.startsWith("🅿️")
        }
        NavRepository.markExternalHandoff(cleanLabel)
        val url = buildExternalMapsUrl(dest, destLabel, destPlaceId, destQueryText, prefs.travelMode)
        host.launchExternalGoogleMaps(Uri.parse(url))
    }

    private fun refreshRouteAlternativesUi(isNav: Boolean) {
        val dest = destPos
        if (dest == null || routeOptions.size < 2) {
            fasterAltBanner.visibility = View.GONE
            routeForkBtn.visibility = View.GONE
            return
        }

        routeForkBtn.setCount(routeOptions.size)
        routeForkBtn.visibility = View.VISIBLE

        val faster = if (navActive && isNav && lastGuidance?.offRoute == false) currentFasterAlternative() else null
        val fasterKey = faster?.let { "${it.index}:${it.summary.durationSeconds}" }
        if (faster != null && fasterKey != dismissedFasterAltKey) {
            val via = faster.summary.description.takeIf { it.isNotBlank() }?.let { " via $it" } ?: ""
            fasterAltText.text = "${faster.label}$via"
            fasterAltSwitchBtn.setOnClickListener {
                val latest = currentFasterAlternative()
                val rider = rawGpsPos ?: currentPos
                val candidate = latest?.let { routeOptions.getOrNull(it.index) }
                val stillReachable = rider != null && candidate != null &&
                    RouteNavigator.snapToRoute(rider.toNav(), candidate.points.map { it.toNav() },
                        maxSnapMeters = 60.0, travelBearingDeg = currentGpsBearing) != null
                if (latest != null && latest == faster && stillReachable && lastGuidance?.offRoute == false) {
                    routeSelectionLocked = true
                    previewRouteIndex = null
                    selectRouteOption(latest.index)
                } else {
                    if (latest != null) dismissedFasterAltKey = "${latest.index}:${latest.summary.durationSeconds}"
                    refreshRouteAlternativesUi(isNav)
                    host.toast("That alternative is no longer available from your position")
                }
            }
            fasterAltBanner.visibility = View.VISIBLE
        } else {
            fasterAltBanner.visibility = View.GONE
        }
    }

    private fun saveActiveNavState() {
        // Google directions, advisories and instructions stay in the active in-memory session.
        if (routeOptions.isEmpty() || routeOptions.any { !it.osm }) {
            if (prefs.activeNavJson.isNotEmpty()) prefs.activeNavJson=""
            return
        }
        val dest = destPos
        if (dest == null) {
            if (prefs.activeNavJson.isNotEmpty()) prefs.activeNavJson = ""
            return
        }
        try {
            val routesJson = JSONArray()
            val listToSave = if (routeOptions.isNotEmpty()) {
                routeOptions
            } else if (activeRoutePoints.size >= 2) {
                listOf(
                    ComputedRoute(
                        distanceMeters = routeDistanceM ?: 0,
                        durationSeconds = routeDurationSec ?: 0,
                        description = "",
                        points = activeRoutePoints,
                        trafficIntervals = activeTrafficIntervals,
                        steps = routeSteps,
                    ),
                )
            } else {
                emptyList()
            }
            for (r in listToSave) {
                val ptsArr = JSONArray()
                for (p in r.points) {
                    ptsArr.put(p.latitude).put(p.longitude)
                }
                val stepsArr = JSONArray()
                for (s in r.steps) {
                    val sPts = JSONArray()
                    for (sp in s.points) sPts.put(sp.latitude).put(sp.longitude)
                    stepsArr.put(
                        JSONObject()
                            .put("m", s.maneuver)
                            .put("i", s.instruction)
                            .put("d", s.distanceMeters)
                            .put("t", s.durationSeconds)
                            .put("slat", s.start.latitude)
                            .put("slng", s.start.longitude)
                            .put("elat", s.end.latitude)
                            .put("elng", s.end.longitude)
                            .put("pts", sPts),
                    )
                }
                routesJson.put(
                    JSONObject()
                        .put("dist", r.distanceMeters)
                        .put("dur", r.durationSeconds)
                        .put("desc", r.description)
                        .put("pts", ptsArr)
                        .put("trf", RouteTrafficLogic.serializeIntervals(r.trafficIntervals))
                        .put("steps", stepsArr),
                )
            }
            val root = JSONObject()
                .put("source","osm")
                .put("step",currentStepIdx)
                .put("dLat", dest.latitude)
                .put("dLng", dest.longitude)
                .put("label", destLabel ?: "Destination")
                .put("pid", destPlaceId ?: "")
                .put("q", destQueryText ?: "")
                .put("nav", navActive)
                .put("mode", prefs.travelMode)
                .put("dist", routeDistanceM ?: 0)
                .put("dur", routeDurationSec ?: 0)
                .put("sel", selectedRouteIndex)
                .put("locked", routeSelectionLocked)
                .put("routes", routesJson)
            prefs.activeNavJson = root.toString()
            if (navActive) prefs.navAliveAtMs = System.currentTimeMillis()
        } catch (_: Exception) {
        }
    }

    private fun restoreSavedNavSession() {
        val raw = prefs.activeNavJson
        if (raw.isBlank()) return
        try {
            val root = JSONObject(raw)
            if (root.optString("source")!="osm") {
                prefs.activeNavJson=""
                return
            }
            // A navigation session the app was not running for a while (crash, phone restart,
            // trip over) is not resumed: otherwise the old destination and turn-by-turn come
            // back long after the ride ended.
            if (root.optBoolean("nav", false) &&
                System.currentTimeMillis() - prefs.navAliveAtMs > NAV_RESUME_WINDOW_MS
            ) {
                AppLog.d("Maps", "Dropping stale saved navigation session")
                prefs.activeNavJson = ""
                return
            }
            val dLat = root.optDouble("dLat", Double.NaN)
            val dLng = root.optDouble("dLng", Double.NaN)
            if (dLat.isNaN() || dLng.isNaN()) return
            destPos = GeoPoint(dLat, dLng)
            destLabel = root.optString("label").takeIf { it.isNotBlank() } ?: "Destination"
            destPlaceId = root.optString("pid").takeIf { it.isNotBlank() }
            destQueryText = root.optString("q").takeIf { it.isNotBlank() }
            routeDistanceM = root.optInt("dist", 0).takeIf { it > 0 }
            routeDurationSec = root.optInt("dur", 0).takeIf { it > 0 }

            val routesArr = root.optJSONArray("routes")
            val parsedRoutes = ArrayList<ComputedRoute>()
            if (routesArr != null) {
                for (i in 0 until routesArr.length()) {
                    val r = routesArr.optJSONObject(i) ?: continue
                    val ptsArr = r.optJSONArray("pts") ?: continue
                    val pts = ArrayList<GeoPoint>(ptsArr.length() / 2)
                    var k = 0
                    while (k + 1 < ptsArr.length()) {
                        pts += GeoPoint(ptsArr.getDouble(k), ptsArr.getDouble(k + 1))
                        k += 2
                    }
                    if (pts.size < 2) continue
                    val stepsArr = r.optJSONArray("steps")
                    val parsedSteps = ArrayList<RouteNavigator.RouteStep>()
                    if (stepsArr != null) {
                        for (j in 0 until stepsArr.length()) {
                            val st = stepsArr.optJSONObject(j) ?: continue
                            val sPtsArr = st.optJSONArray("pts")
                            val sPts = ArrayList<RouteNavigator.LatLngPoint>()
                            if (sPtsArr != null) {
                                var p = 0
                                while (p + 1 < sPtsArr.length()) {
                                    sPts += RouteNavigator.LatLngPoint(sPtsArr.getDouble(p), sPtsArr.getDouble(p + 1))
                                    p += 2
                                }
                            }
                            parsedSteps += RouteNavigator.RouteStep(
                                maneuver = st.optString("m"),
                                instruction = st.optString("i"),
                                distanceMeters = st.optInt("d"),
                                durationSeconds = st.optInt("t"),
                                start = RouteNavigator.LatLngPoint(st.optDouble("slat"), st.optDouble("slng")),
                                end = RouteNavigator.LatLngPoint(st.optDouble("elat"), st.optDouble("elng")),
                                points = sPts,
                            )
                        }
                    }
                    parsedRoutes += ComputedRoute(
                        distanceMeters = r.optInt("dist"),
                        durationSeconds = r.optInt("dur"),
                        description = r.optString("desc"),
                        points = pts,
                        trafficIntervals = RouteTrafficLogic.deserializeIntervals(r.optString("trf")),
                        steps = parsedSteps, osm=true,
                    )
                }
            }
            if (parsedRoutes.isNotEmpty()) {
                val sel = root.optInt("sel", 0).coerceIn(0, parsedRoutes.lastIndex)
                routeOptions = parsedRoutes
                selectedRouteIndex = sel
                routeSelectionLocked = root.optBoolean("locked", false)
                val chosen = parsedRoutes[sel]
                activeRoutePoints = chosen.points
                activeTrafficIntervals = chosen.trafficIntervals
                routeSteps = chosen.steps
                currentStepIdx=root.optInt("step").coerceIn(0,routeSteps.lastIndex.coerceAtLeast(0))
                if (chosen.trafficIntervals.isNotEmpty()) trafficOn = prefs.trafficAllowed
            }
            val wasNavigating = root.optBoolean("nav", false)
            if (wasNavigating && activeRoutePoints.size >= 2) {
                navActive = true
                sheetExpanded = false
                followScooter = true
                is3dTilt = true
                trafficOn = prefs.trafficAllowed
            }
            updateFuelPredictionAndPumpCheck(checkPumps = true)
        } catch (_: Exception) {
            prefs.activeNavJson = ""
        }
    }

    private fun updateFuelPredictionAndPumpCheck(checkPumps: Boolean) {
        if (prefs.travelMode == Prefs.TRAVEL_WALK) {
            activeFuelPlan = null
            activeFuelRiskNote = null
            refreshFuelUi()
            pushFuelMarkersToJs()
            return
        }
        refreshE20PriceIfNeeded()
        val fuelState = FuelStore.state(host)
        val spec = FuelStore.spec(host) ?: com.mayureshraval.accessnav.fuel.FuelSpec(5.3, 1.0, 50.0)
        val mileage = FuelStore.mileage(host)
        val liveBike = DashService.liveBike
        val odoKm = liveBike?.odoKm ?: fuelState.lastOdoKm ?: 0
        val currentBars = com.mayureshraval.accessnav.fuel.FuelBook.planningBars(fuelState, liveBike?.fuelBars)
        val distM = routeDistanceM ?: 0
        val durS = routeDurationSec ?: 0

        if (destPos == null && distM <= 0) {
            activeFuelPlan = null
            if (currentBars == null || currentBars > 2) {
                activeFuelRiskNote = null
                refreshFuelUi()
                pushFuelMarkersToJs()
                return
            }
            val pos = currentPos ?: Parking.get(host)?.let { GeoPoint(it.lat, it.lng) }
            if (pos != null && checkPumps) {
                val gen = ++fuelCheckGen
                Thread {
                    val res = FuelStationFinder.checkPumpsWithin40Km(pos.latitude, pos.longitude)
                    host.runOnUiThread {
                        if (gen != fuelCheckGen) return@runOnUiThread
                        activeFuelRiskNote = if (res.checkSucceeded && res.pumpsFound == 0) {
                            "Low fuel · No pumps found in the map data. Tap to search nearby"
                        } else {
                            null
                        }
                        refreshFuelUi()
                    }
                }.start()
            }
            refreshFuelUi()
            pushFuelMarkersToJs()
            return
        }

        lastFuelUpdateMs = System.currentTimeMillis()
        // Remaining distance starts at the snapped position, even when the
        // original route stays on the map for the travelled portion.
        val here = lastProgressPoint
        val seg = lastProgressSegIdx
        val trim = (navActive || externalNavSnap != null) && here != null &&
            seg >= 0 && seg < activeRoutePoints.lastIndex
        val ahead = if (trim && here != null) listOf(here) + activeRoutePoints.drop(seg + 1) else activeRoutePoints
        val traffic = if (!trim) activeTrafficIntervals else activeTrafficIntervals
            .filter { it.endIdx > seg }
            .map { it.copy(startIdx = (it.startIdx - seg).coerceAtLeast(0), endIdx = it.endIdx - seg) }
        val plan = RouteFuelPredictor.predict(
            points = ahead.map { it.toNav() },
            distanceMeters = distM,
            durationSeconds = durS,
            trafficIntervals = traffic,
            fuelState = fuelState,
            spec = spec,
            mileage = mileage,
            odoKm = odoKm,
            maxBars = FuelStore.maxBars(host),
            currentBarsOverride = liveBike?.fuelBars,
        )
        if (activeFuelPlan?.startBars != plan.startBars || plan.dropToTwoPoint == null) {
            fuelCheckGen++
            activeFuelRiskNote = null
        }
        activeFuelPlan = plan
        if ((plan.startBars ?: 0) > 2) dismissedFuelRisk = null
        refreshFuelUi()
        pushFuelMarkersToJs()

        val barsNow = plan.startBars
        val checkPt = when {
            barsNow != null && barsNow <= 2 -> (rawGpsPos ?: currentPos)?.toNav() ?: plan.dropToTwoPoint ?: activeRoutePoints.firstOrNull()?.toNav()
            plan.dropToTwoPoint != null -> plan.dropToTwoPoint
            else -> null
        }
        if (checkPt == null) {
            activeFuelRiskNote = null
            refreshFuelUi()
            return
        }
        if (checkPumps) {
            val gen = ++fuelCheckGen
            val dropKm = plan.dropToTwoKm
            Thread {
                val res = FuelStationFinder.checkPumpsWithin40Km(checkPt.latitude, checkPt.longitude)
                host.runOnUiThread {
                    if (gen != fuelCheckGen) return@runOnUiThread
                    val nearest = res.nearestKm
                    val available = plan.rangeKm
                    if (res.checkSucceeded && nearest != null && available != null &&
                        nearest > available && barsNow != null && barsNow <= 2) {
                        val distance = formatDist(nearest * 1000)
                        activeFuelRiskNote = "Low fuel · Nearest mapped pump $distance away in a straight line. Tap for pumps"
                    } else if (res.checkSucceeded && res.pumpsFound == 0) {
                        val msg = if (barsNow != null && barsNow <= 2) {
                            "Low fuel · No pumps found in the map data. Tap to search nearby"
                        } else {
                            val kmStr = dropKm?.let { String.format(Locale.US, "%.0f", it) } ?: "?"
                            "Fuel may drop to 2 bars at $kmStr km. Tap to search for nearby pumps"
                        }
                        activeFuelRiskNote = msg
                        val warnKey = "${destLabel.orEmpty()}:$msg"
                        if (warnKey != fuelRiskWarnedKey) {
                            fuelRiskWarnedKey = warnKey
                            host.toast(msg)
                        }
                    } else {
                        activeFuelRiskNote = if (barsNow == 1) "Low fuel · Tap for nearby petrol pumps" else null
                    }
                    refreshFuelUi()
                    updateRightControlsTopMargin(navActive || externalNavSnap != null)
                }
            }.start()
        } else {
            refreshFuelUi()
        }
    }

    private fun showManualE20RateDialog() {
        val priceInput = android.widget.EditText(host).apply {
            hint = "e.g. 111.38"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true)
            setText(currentE20Rate()?.let { String.format(Locale.US, "%.2f", it) } ?: "")
            setSelectAllOnFocus(true)
        }
        val cityInput = android.widget.EditText(host).apply {
            hint = "City / locality"
            setSingleLine(true)
            setText(prefs.manualE20City.ifBlank { e20Price?.city.orEmpty() })
        }
        val form = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(22), ui.dp(8), ui.dp(22), 0)
            addView(ui.text("Enter the regular petrol pump price shown at your local E20 pump.", 13f, Palette.TEXT_SOFT))
            addView(priceInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(52)).apply { topMargin = ui.dp(8) })
            addView(cityInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(52)).apply { topMargin = ui.dp(6) })
        }
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Petrol price · Manual")
            .setView(form)
            .setPositiveButton("Save rate") { _, _ ->
                val value = priceInput.text.toString().trim().toFloatOrNull()
                if (value == null || value !in 50f..250f) {
                    host.toast("Enter a valid pump rate between ₹50 and ₹250 per litre")
                    return@setPositiveButton
                }
                prefs.manualE20Price = value
                prefs.manualE20City = cityInput.text.toString().trim().ifBlank { "Local pump" }
                prefs.manualE20UpdatedAt = System.currentTimeMillis()
                refreshFuelUi()
                if (mode == Mode.API_3D) refresh3dHud()
                host.toast("Manual petrol rate saved")
            }
            .setNeutralButton("Use automatic rate") { _, _ ->
                prefs.manualE20Price = 0f
                prefs.manualE20City = ""
                prefs.manualE20UpdatedAt = 0L
                refreshFuelUi()
                refreshE20PriceIfNeeded()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshE20PriceIfNeeded() {
        val point = currentPos ?: Parking.get(host)?.let { GeoPoint(it.lat, it.lng) } ?: return
        val now = System.currentTimeMillis()
        val retryDelay = if (e20Price == null) 60_000L else 30 * 60 * 1000L
        if (e20PriceLoading || now - e20PriceFetchAtMs < retryDelay) return
        e20PriceLoading = true
        e20PriceFetchAtMs = now
        Thread {
            val result = E20PriceLookup.fetch(host, point.latitude, point.longitude)
            host.runOnUiThread {
                e20Price = result
                e20PriceLoading = false
                refreshFuelUi()
                if (mode == Mode.API_3D) refresh3dHud()
                if (result == null && screenVisible) {
                    uiHandler.postDelayed({ refreshE20PriceIfNeeded() }, 60_000L)
                }
            }
        }.start()
    }

    private fun fuelRiskMessage(): String? = activeFuelRiskNote
        ?: "Low fuel · Tap for nearby petrol pumps".takeIf { activeFuelPlan?.startBars == 1 }

    private fun visibleFuelRisk(): String? = fuelRiskMessage()?.takeUnless { it == dismissedFuelRisk }

    private fun refreshFuelUi() {
        fuelEstimateToggleBtn.text = if (fuelEstimateVisible) "Fuel markers" else "Markers off"
        val risk = visibleFuelRisk()
        if (!risk.isNullOrBlank()) {
            fuelRiskText.text = risk
            fuelRiskBanner.visibility = View.VISIBLE
            minFuelRiskText.text = risk
            minFuelRiskBanner.visibility = View.VISIBLE
        } else {
            fuelRiskBanner.visibility = View.GONE
            minFuelRiskBanner.visibility = View.GONE
        }

        val plan = activeFuelPlan
        if (plan == null || prefs.travelMode == Prefs.TRAVEL_WALK || (destPos == null && (routeDistanceM ?: 0) <= 0)) {
            fuelSummaryBox.visibility = View.GONE
            fuelGaugeView.setLevels(null, null)
            fuelGaugeView.visibility = View.GONE
            minFuelCard.visibility = View.GONE
            minFuelBarsRow.setLevels(null, null)
            minFuelBarsRow.visibility = View.GONE
            return
        }

        val currentBars = plan.startBars
        val rate = currentE20Rate()
        val rangeText = plan.rangeKm?.let { "~$it km to reserve" } ?: "Range unavailable"
        val fuelText = currentBars?.let { "Fuel ${it}/5" } ?: "Fuel level unavailable"
        val costText = if (rate != null) {
            "Trip ≈ ${RouteFuelPredictor.formatCostRupees(plan.expectedLitresUsed * rate)}"
        } else {
            "Trip cost unavailable"
        }
        val rateText = when {
            prefs.manualE20Price > 0f ->
                "Petrol ₹${RouteFuelPredictor.formatCostRupees(prefs.manualE20Price.toDouble())}/L · ${prefs.manualE20City.ifBlank { "Manual" }} · Manual"
            e20Price != null ->
                "Petrol ₹${RouteFuelPredictor.formatCostRupees(e20Price!!.rupeesPerLitre)}/L · ${e20Price!!.city} · ${e20Price!!.source}" +
                    (e20Price!!.sourceDate?.let { date -> " · $date" } ?: "")
            e20PriceLoading -> "Petrol rate loading…"
            else -> "Petrol rate not found · Add manually"
        }
        val advice = when {
            currentBars == null -> ""
            currentBars <= 1 || plan.projectedEndBars == 0 -> " · Refuel now"
            plan.projectedEndBars == 1 -> " · Plan a fuel stop"
            else -> ""
        }
        val simpleSummary = "$fuelText · $rangeText$advice\n$costText · $rateText"
        fuelPlanText.text = simpleSummary
        fuelPlanText.maxLines = 3
        if (currentBars != null) {
            fuelGaugeView.visibility = View.VISIBLE
            fuelGaugeView.setLevels(currentBars, plan.projectedEndBars)
        } else {
            fuelGaugeView.setLevels(null, null)
            fuelGaugeView.visibility = View.GONE
        }
        minFuelSummaryText.text = simpleSummary
        minFuelSummaryText.maxLines = 3
        minFuelBarsRow.setLevels(currentBars, plan.projectedEndBars)
        minFuelBarsRow.visibility = if (currentBars != null) View.VISIBLE else View.GONE
        val isNavNow = (navActive && destPos != null) || (!navActive && externalNavSnap != null)
        fuelSummaryBox.visibility = if (!isNavNow || sheetExpanded) View.VISIBLE else View.GONE
        minFuelCard.visibility = View.VISIBLE

    }

    private data class ComputedRoute(
        val distanceMeters: Int,
        val durationSeconds: Int,
        val description: String,
        val points: List<GeoPoint>,
        val trafficIntervals: List<RouteTrafficLogic.TrafficInterval>,
        val steps: List<RouteNavigator.RouteStep>,
        val trafficAware: Boolean = false,
        val trafficFromDriveFallback: Boolean = false,
        val osm: Boolean = false,
    )

    private fun fetchRoutesApi(origin: GeoPoint, dest: GeoPoint): List<ComputedRoute> {
        if (offlineMode) return emptyList()
        if (mapLibreOn) return OsrmRouter.fetchRoutes(origin.latitude,origin.longitude,dest.latitude,dest.longitude,prefs.travelMode).map { r ->
            ComputedRoute(r.distanceMeters,r.durationSeconds,r.description,
                r.points.map { GeoPoint(it.latitude,it.longitude) },emptyList(),r.steps,osm=true)
        }
        return when (prefs.travelMode) {
            Prefs.TRAVEL_CAR -> fetchRoutesWithMode(origin, dest, "DRIVE")
            Prefs.TRAVEL_WALK -> fetchRoutesWithMode(origin, dest, "WALK")
            else -> {
                val bikeRoutes = fetchRoutesWithMode(origin, dest, "TWO_WHEELER")
                if (bikeRoutes.isEmpty()) return fetchRoutesWithMode(origin, dest, "DRIVE")
                if (bikeRoutes.any { !it.trafficAware }) {
                    val driveRoutes = fetchRoutesWithMode(origin, dest, "DRIVE")
                    if (driveRoutes.any { it.trafficAware }) {
                        return applyDriveTrafficFallback(bikeRoutes, driveRoutes)
                    }
                }
                bikeRoutes
            }
        }
    }

    private fun applyDriveTrafficFallback(
        bikeRoutes: List<ComputedRoute>,
        driveRoutes: List<ComputedRoute>,
    ): List<ComputedRoute> {
        val trafficDrive = driveRoutes.filter { it.trafficAware }
        if (trafficDrive.isEmpty()) return bikeRoutes
        return bikeRoutes.map { bike ->
            if (bike.trafficAware || bike.points.size < 2) return@map bike
            val bNav = bike.points.map { it.toNav() }
            val matched = trafficDrive.firstOrNull { d ->
                RouteTrafficLogic.sameCorridor(bNav, d.points.map { it.toNav() })
            } ?: return@map bike
            val projected = if (matched.trafficIntervals.isNotEmpty()) {
                RouteTrafficLogic.refreshIntervals(
                    selected = bNav,
                    fromSegment = 0,
                    previous = emptyList(),
                    fresh = matched.points.map { it.toNav() },
                    freshIntervals = matched.trafficIntervals,
                )
            } else emptyList()
            bike.copy(
                trafficIntervals = projected,
                trafficAware = true,
                trafficFromDriveFallback = true,
            )
        }
    }

    private fun fetchRoutesWithMode(origin: GeoPoint, dest: GeoPoint, mode: String): List<ComputedRoute> {
        val k = apiKey
        if (k.isEmpty()) return emptyList()
        val withTraffic = mode != "WALK"
        val primary = executeComputeRoutes(k, origin, dest, mode, requestTraffic = withTraffic, requestAlternatives = true)
        if (primary.isNotEmpty()) return primary
        if (withTraffic) {
            val noExtraTraffic = executeComputeRoutes(k, origin, dest, mode, requestTraffic = false, requestAlternatives = true)
            if (noExtraTraffic.isNotEmpty()) return noExtraTraffic
        }
        return executeComputeRoutes(k, origin, dest, mode, requestTraffic = false, requestAlternatives = false)
    }

    private fun executeComputeRoutes(
        key: String,
        origin: GeoPoint,
        dest: GeoPoint,
        mode: String,
        requestTraffic: Boolean,
        requestAlternatives: Boolean,
        via: List<GeoPoint> = emptyList(),
        trafficProbe: Boolean = false,
    ): List<ComputedRoute> {
        var curKey = key.trim().ifEmpty { apiKey }
        val maxAttempts = if (trafficProbe) 1 else prefs.mapsApiKeys.size.coerceAtLeast(1)
        for (attempt in 0 until maxAttempts) {
            if (curKey.isEmpty()) return emptyList()
            try {
                val body = JSONObject().apply {
                    val first = latLngJson(origin)
                    val last = latLngJson(dest)
                    if (trafficProbe && via.isNotEmpty()) {
                        first.getJSONObject("location").put("heading", RouteNavigator.bearingDegrees(origin.toNav(), via.first().toNav()).toInt())
                        last.getJSONObject("location").put("heading", RouteNavigator.bearingDegrees(via.last().toNav(), dest.toNav()).toInt())
                    }
                    put("origin", first)
                    put("destination", last)
                    put("travelMode", mode)
                    if (mode == "DRIVE" || (mode == "TWO_WHEELER" && requestTraffic)) {
                        put("routingPreference", "TRAFFIC_AWARE")
                    }
                    put("computeAlternativeRoutes", requestAlternatives)
                    if (trafficProbe) put("polylineQuality", "HIGH_QUALITY")
                    if (via.isNotEmpty()) put("intermediates", JSONArray().apply {
                        for (point in via) put(latLngJson(point).put("via", true))
                    })
                    if (requestTraffic) {
                        put("extraComputations", JSONArray().put("TRAFFIC_ON_POLYLINE"))
                    }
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
                    setRequestProperty("X-Goog-Api-Key", curKey)
                    setRequestProperty(
                        "X-Goog-FieldMask",
                        if (trafficProbe) "routes.duration,routes.distanceMeters,routes.polyline.encodedPolyline,routes.travelAdvisory.speedReadingIntervals"
                        else "routes.duration,routes.distanceMeters,routes.description,routes.polyline.encodedPolyline," +
                            "routes.travelAdvisory.speedReadingIntervals," +
                            "routes.legs.steps.distanceMeters,routes.legs.steps.staticDuration," +
                            "routes.legs.steps.navigationInstruction,routes.legs.steps.startLocation," +
                            "routes.legs.steps.endLocation,routes.legs.steps.polyline.encodedPolyline",
                    )
                }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() }
                    AppLog.d("Maps", "Routes HTTP $code: ${err?.take(120)}")
                    if (code == 429 && !trafficProbe) {
                        curKey = rotateKeyAndNotify(curKey, "HTTP 429 (Routes)") ?: return emptyList()
                        continue
                    }
                    return emptyList()
                }
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                val routes: JSONArray = JSONObject(text).optJSONArray("routes") ?: return emptyList()
                val out = ArrayList<ComputedRoute>(routes.length())
                for (rIdx in 0 until minOf(routes.length(), 3)) {
                    val r = routes.getJSONObject(rIdx)
                    val dist = r.optInt("distanceMeters", -1).takeIf { it >= 0 } ?: continue
                    val durStr = r.optString("duration", "")
                    val durSec = durStr.trimEnd('s').toDoubleOrNull()?.toInt() ?: continue
                    val desc = r.optString("description", "").trim()
                    val enc = r.optJSONObject("polyline")?.optString("encodedPolyline").orEmpty()
                    val pts = decodePolyline(enc)
                    if (pts.size < 2) continue

                    val intervals = ArrayList<RouteTrafficLogic.TrafficInterval>()
                    val advisoryArr = r.optJSONObject("travelAdvisory")?.optJSONArray("speedReadingIntervals")
                    if (advisoryArr != null) {
                        for (ivIdx in 0 until advisoryArr.length()) {
                            val iv = advisoryArr.optJSONObject(ivIdx) ?: continue
                            val startI = iv.optInt("startPolylinePointIndex", 0)
                            val endI = iv.optInt("endPolylinePointIndex", -1)
                            val rawSpeed = iv.optString("speed")
                            if (trafficProbe && rawSpeed !in listOf("NORMAL", "SLOW", "TRAFFIC_JAM")) continue
                            val spd = RouteTrafficLogic.parseTrafficSpeed(rawSpeed)
                            if (startI >= 0 && endI > startI && (trafficProbe || spd != RouteTrafficLogic.TrafficSpeed.NORMAL)) {
                                intervals += RouteTrafficLogic.TrafficInterval(startI, endI, spd)
                            }
                        }
                    }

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
                    val hasLiveTraffic = advisoryArr != null && advisoryArr.length() > 0
                    if (!trafficProbe && !hasLiveTraffic) {
                        AppLog.d("Maps", "Routes API returned no speedReadingIntervals for $mode")
                    }
                    out += ComputedRoute(dist, durSec, desc, pts, intervals, parsedSteps,
                        trafficAware = hasLiveTraffic)
                }
                return out.sortedBy { NearbySearchLogic.routeDirectnessScore(it.durationSeconds, it.distanceMeters) }
            } catch (_: Exception) {
                return emptyList()
            }
        }
        return emptyList()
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
            "LegacyApiNotActivatedMapError" ->
                "LegacyApiNotActivatedMapError: this is the retired PlacesService endpoint, not a base-map failure. The app now uses Places API (New) for place details and photos. If place details still fail, enable Places API (New) for this key; the map itself can continue working."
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
        val viaductScript = runCatching { host.assets.open("flyover_viaduct.js").bufferedReader().use { it.readText() } }.getOrDefault("")
        return """
            <!doctype html>
            <html>
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
              <style>
                html, body, #map { margin:0; padding:0; width:100%; height:100%; background:#121622; overflow:hidden; }
                .practice-tick-label { text-shadow: 0 1px 3px #000, 0 0 4px #000; }
              </style>
            </head>
            <body>
              <div id="map"></div>
              <script>
                $viaductScript
                // flyover_deck.js (google.maps.WebGLOverlayView) is intentionally not attached:
                // attaching it broke 3D and test-ride map rotation on device (bisected at v1.0.86).
                // flyover_viaduct.js uses a plain 2D <canvas> OverlayView with zero WebGL conflict.
                let flyoverDeck = null;
                let baseTrafficOn = false;
                let vehiclesOn = ${prefs.showMapVehicles};
                window.setMapVehicles = function(on) {
                  vehiclesOn = !!on;
                  if (flyoverDeck) flyoverDeck.refreshRider();
                  if (vehiclesOn) window.requestTrafficViewport();
                };
                let trafficMapVisible = false;
                window.setTrafficMapVisible = function(visible) {
                  trafficMapVisible = !!visible;
                  if (flyoverDeck) flyoverDeck.setMapVisible(trafficMapVisible);
                  if (trafficMapVisible) window.requestTrafficViewport();
                };
                window.setBrowseTraffic = function(samples) {
                  if (flyoverDeck) flyoverDeck.setBrowseTraffic(samples);
                };
                window.setTrafficRoads = function(roads) {
                  if (flyoverDeck) flyoverDeck.setTrafficRoads(roads);
                };
                window.requestTrafficViewport = function() {
                  if (!map || !flyoverDeck || !trafficMapVisible || !vehiclesOn ||
                      map.getZoom() < flyoverDeck.trafficMinZoom) return;
                  const bounds = map.getBounds();
                  if (!bounds) return;
                  const sw = bounds.getSouthWest(), ne = bounds.getNorthEast();
                  AccessBridge.onTrafficViewport(sw.lat(), sw.lng(), ne.lat(), ne.lng());
                };
                let foregroundRoute = false;

                function newMapPin(options) {
                  const marker = new google.maps.Marker(options);
                  return flyoverDeck ? flyoverDeck.trackPin(marker) : marker;
                }

                function syncNativeRoute() {
                  const displayMap = foregroundRoute ? null : map;
                  [outerLine, innerLine, completedCasing, completedCore, ...trafficLines].forEach(line => {
                    if (line && line.getMap() !== displayMap) line.setMap(displayMap);
                  });
                }
                let map, scooterMarker, destMarker, inspectMarker, outerLine, innerLine, completedCasing, completedCore, trafficLayer;
                let PlaceApi = null;
                let trafficLines = [];
                let replayGapKinds = null;
                let altLines = [];
                let fuelMarkers = new Map();
                let lastFuelsData = [];
                let routeLabelMarkers = [];
                let bikeMarkers = [];
                let bikeLines = [];
                let roadLevelLines = [];
                let lastBikeSpans = [];
                let lastRoadLevels = [];
                let pressTimer = null;
                let currentTravelMode = ${prefs.travelMode};
                let lastRelDeg = 0;
                let lastRoute = null;
                let lastSpans = [];
                let lastRouteVehicles = false, lastRouteTrafficKnown = false;
                let lastAlts = [];
                let lastActiveLabel = null;
                let progressSegIdx = -1;
                let progressPt = null;
                let isNavCameraOn = false;

                window.gm_authFailure = function() {
                  AccessBridge.onMapError('Google Maps API key authentication failed (gm_authFailure).');
                };

                function riderSvg(deg, mode) {
                  let auraGlow = '#38BDF8';
                  let auraAccent = '#1D4ED8';
                  let artwork = '';
                  if (mode === 1) {
                    // 3D Pearl-White Tesla Model 3/Y top-down fastback
                    auraGlow = '#E2E8F0';
                    auraAccent = '#64748B';
                    artwork =
                      '<polygon points="23,3 29,3 27.5,14 21,14" fill="#E0F2FE" fill-opacity="0.30"/>' +
                      '<polygon points="35,3 41,3 43,14 36.5,14" fill="#E0F2FE" fill-opacity="0.30"/>' +
                      '<rect x="20" y="13.5" width="28" height="44" rx="10.5" fill="#020617" fill-opacity="0.46"/>' +
                      '<rect x="17.5" y="16.5" width="3" height="7" rx="1.2" fill="#0F172A"/>' +
                      '<rect x="43.5" y="16.5" width="3" height="7" rx="1.2" fill="#0F172A"/>' +
                      '<rect x="17.5" y="40.5" width="3" height="7" rx="1.2" fill="#0F172A"/>' +
                      '<rect x="43.5" y="40.5" width="3" height="7" rx="1.2" fill="#0F172A"/>' +
                      '<path d="M21 15 Q32 9.5 43 15 L45 23 L45 48 Q44.5 53.5 39 54.5 L25 54.5 Q19.5 53.5 19 48 L19 23 Z" fill="url(#teslaBody)" stroke="#F8FAFC" stroke-width="0.9"/>' +
                      '<path d="M19 22.5 L15 24 L15.5 26.2 L19.2 25.5 Z" fill="#F1F5F9" stroke="#64748B" stroke-width="0.6"/>' +
                      '<path d="M45 22.5 L49 24 L48.5 26.2 L44.8 25.5 Z" fill="#F1F5F9" stroke="#64748B" stroke-width="0.6"/>' +
                      '<path d="M24 14.5 L26.5 20.5 M40 14.5 L37.5 20.5" stroke="#CBD5E1" stroke-width="0.9" stroke-linecap="round"/>' +
                      '<path d="M30.4 13.8 L33.6 13.8 M32 13.8 L32 16.4" stroke="#DC2626" stroke-width="1.1" stroke-linecap="round"/>' +
                      '<path d="M20.2 14.5 Q22.5 12.2 26 13.2" fill="none" stroke="#E0F2FE" stroke-width="2" stroke-linecap="round"/>' +
                      '<path d="M43.8 14.5 Q41.5 12.2 38 13.2" fill="none" stroke="#E0F2FE" stroke-width="2" stroke-linecap="round"/>' +
                      '<path d="M22.2 21.5 Q32 18.8 41.8 21.5 L42.4 29 L41.5 45.5 Q32 48.2 22.5 45.5 L21.6 29 Z" fill="url(#teslaGlass)" stroke="#334155" stroke-width="0.7"/>' +
                      '<path d="M23.5 22.5 Q32 20.5 40.5 22.5 L39 27.5 Q32 26.2 25 27.5 Z" fill="#1E293B" fill-opacity="0.78"/>' +
                      '<path d="M24.2 30.5 L36.5 23 L38.5 24 L25 32.5 Z" fill="#FFFFFF" fill-opacity="0.22"/>' +
                      '<line x1="22.8" y1="38.2" x2="41.2" y2="38.2" stroke="#475569" stroke-width="0.7" stroke-opacity="0.7"/>' +
                      '<path d="M21.5 52 Q32 53.8 42.5 52" fill="none" stroke="#EF4444" stroke-width="2.4" stroke-linecap="round"/>' +
                      '<path d="M25.5 52.3 Q32 53.5 38.5 52.3" fill="none" stroke="#FCA5A5" stroke-width="1" stroke-linecap="round"/>';
                  } else if (mode === 2) {
                    // 3D Overhead Walker
                    auraGlow = '#34D399';
                    auraAccent = '#059669';
                    artwork =
                      '<ellipse cx="33" cy="34" rx="10" ry="12" fill="#020617" fill-opacity="0.40"/>' +
                      '<path d="M22 30 Q32 24 42 30 L40 38 Q32 40 24 38 Z" fill="#10B981" stroke="#A7F3D0" stroke-width="0.9"/>' +
                      '<circle cx="32" cy="31" r="6" fill="url(#helmetGrad)" stroke="#CBD5E1" stroke-width="0.8"/>' +
                      '<path d="M27.5 28.5 Q32 25.5 36.5 28.5 Q32 27.5 27.5 28.5 Z" fill="#0F172A"/>';
                  } else {
                    // 3D Bike / Scooter + Helmeted Rider
                    artwork =
                      '<polygon points="32,2 24,15 40,15" fill="#93C5FD" fill-opacity="0.34"/>' +
                      '<ellipse cx="33.5" cy="35.5" rx="9.5" ry="18.5" fill="#020617" fill-opacity="0.45"/>' +
                      '<rect x="29.5" y="9" width="5" height="9" rx="2.5" fill="#0F172A" stroke="#64748B" stroke-width="0.9"/>' +
                      '<rect x="28" y="13.5" width="8" height="3" rx="1.4" fill="#CBD5E1"/>' +
                      '<path d="M24 19 Q32 13 40 19 L38.5 29 L25.5 29 Z" fill="url(#bikeBody)" stroke="#93C5FD" stroke-width="0.6"/>' +
                      '<ellipse cx="32" cy="15.2" rx="3" ry="1.8" fill="#FEF08A"/>' +
                      '<path d="M26 20 Q32 16 38 20 L36.8 25.5 Q32 23.5 27.2 25.5 Z" fill="#0F172A" fill-opacity="0.90" stroke="#93C5FD" stroke-width="0.7"/>' +
                      '<path d="M18.5 23.5 Q32 20.5 45.5 23.5" fill="none" stroke="#E2E8F0" stroke-width="3" stroke-linecap="round"/>' +
                      '<rect x="16.5" y="22.2" width="4.5" height="2.8" rx="1.3" fill="#0F172A"/>' +
                      '<rect x="43" y="22.2" width="4.5" height="2.8" rx="1.3" fill="#0F172A"/>' +
                      '<ellipse cx="18.2" cy="20.2" rx="2.6" ry="1.4" transform="rotate(-18 18.2 20.2)" fill="#334155" stroke="#CBD5E1" stroke-width="0.8"/>' +
                      '<ellipse cx="45.8" cy="20.2" rx="2.6" ry="1.4" transform="rotate(18 45.8 20.2)" fill="#334155" stroke="#CBD5E1" stroke-width="0.8"/>' +
                      '<path d="M26.2 33 L37.8 33 L36.2 50 Q32 53.5 27.8 50 Z" fill="#334155" stroke="#94A3B8" stroke-width="0.8"/>' +
                      '<rect x="37.2" y="38.5" width="3.2" height="11" rx="1.4" fill="#CBD5E1" stroke="#475569" stroke-width="0.6"/>' +
                      '<rect x="28" y="49.5" width="8" height="2.4" rx="1.2" fill="#EF4444"/>' +
                      '<rect x="29.5" y="50" width="5" height="1.2" rx="0.6" fill="#FECACA"/>' +
                      '<path d="M21 24 L25.5 31 L38.5 31 L43 24 L40 23 L36.5 27.5 L27.5 27.5 L24 23 Z" fill="#1E40AF"/>' +
                      '<path d="M24 31 C24 27 40 27 40 31 L38.5 41.5 C38.5 44.5 25.5 44.5 25.5 41.5 Z" fill="#1E3A8A" stroke="#60A5FA" stroke-width="0.8"/>' +
                      '<circle cx="32" cy="31" r="7.2" fill="url(#helmetGrad)" stroke="#CBD5E1" stroke-width="0.9"/>' +
                      '<path d="M26.2 28.2 Q32 24.4 37.8 28.2 Q32 26.8 26.2 28.2 Z" fill="#0F172A"/>' +
                      '<rect x="31.2" y="29.5" width="1.6" height="5.5" rx="0.8" fill="#64748B" fill-opacity="0.55"/>';
                  }
                  return 'data:image/svg+xml;charset=UTF-8,' + encodeURIComponent(
                    '<svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">' +
                    '<defs>' +
                    '<radialGradient id="g" cx="50%" cy="50%" r="50%">' +
                    '<stop offset="0%" stop-color="' + auraGlow + '" stop-opacity="0.38"/>' +
                    '<stop offset="68%" stop-color="' + auraAccent + '" stop-opacity="0.16"/>' +
                    '<stop offset="100%" stop-color="' + auraAccent + '" stop-opacity="0"/>' +
                    '</radialGradient>' +
                    '<linearGradient id="bikeBody" x1="0" y1="0" x2="1" y2="1">' +
                    '<stop offset="0%" stop-color="#60A5FA"/><stop offset="55%" stop-color="#2563EB"/><stop offset="100%" stop-color="#1E3A8A"/>' +
                    '</linearGradient>' +
                    '<radialGradient id="helmetGrad" cx="38%" cy="32%" r="68%">' +
                    '<stop offset="0%" stop-color="#FFFFFF"/><stop offset="60%" stop-color="#CBD5E1"/><stop offset="100%" stop-color="#64748B"/>' +
                    '</radialGradient>' +
                    '<linearGradient id="teslaBody" x1="0" y1="0" x2="1" y2="1">' +
                    '<stop offset="0%" stop-color="#FFFFFF"/><stop offset="52%" stop-color="#E2E8F0"/><stop offset="100%" stop-color="#94A3B8"/>' +
                    '</linearGradient>' +
                    '<linearGradient id="teslaGlass" x1="0" y1="0" x2="1" y2="1">' +
                    '<stop offset="0%" stop-color="#1E293B"/><stop offset="55%" stop-color="#0F172A"/><stop offset="100%" stop-color="#020617"/>' +
                    '</linearGradient>' +
                    '</defs>' +
                    '<circle cx="32" cy="32" r="29" fill="url(#g)"/>' +
                    '<g transform="rotate(' + deg + ' 32 32)">' +
                    artwork +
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

                    try {
                      const placesLib = await google.maps.importLibrary('places');
                      if (placesLib && placesLib.Place) PlaceApi = placesLib.Place;
                    } catch (_) {}

                    trafficLayer = new google.maps.TrafficLayer();
                    scooterMarker = new google.maps.Marker({
                      position: { lat: $lat, lng: $lng },
                      map: map,
                      title: 'Current Position',
                      icon: {
                        url: riderSvg(0, currentTravelMode),
                        scaledSize: new google.maps.Size(58, 58),
                        anchor: new google.maps.Point(29, 29)
                      },
                      zIndex: 999
                    });

                    let pinModeActive = false;

                    map.addListener('dragstart', () => {
                      AccessBridge.onUserPan();
                      AccessBridge.onMapTap();
                    });
                    map.addListener('heading_changed', () => {
                      AccessBridge.onCameraHeading(map.getHeading() || 0);
                    });
                    // Google Maps markers remain attached while the camera zooms/pans.
                    // Recreating them on every camera/tiles event caused visible blinking.
                    // Ignore the browser's early context-menu gesture; pin placement requires a deliberate 5-second hold.
                    if (typeof installFlyoverViaduct === 'function') {
                      try {
                        flyoverDeck = installFlyoverViaduct(map);
                        if (flyoverDeck) flyoverDeck.setTrafficProbeListener(probes => {
                          AccessBridge.onBrowseTrafficProbes(JSON.stringify(probes));
                        });
                        if (flyoverDeck) flyoverDeck.setZoomListener(available => {
                          AccessBridge.onFlyoverZoomAvailability(available);
                          if (available) window.requestFlyoverViewport();
                          if (lastRoute && flyoverDeck.isEnabled()) {
                            drawRouteLines(lastRoute, lastSpans, lastAlts, lastActiveLabel);
                          }
                        });
                        if (flyoverDeck) flyoverDeck.setRouteVisibility(active => {
                          foregroundRoute = active;
                          syncNativeRoute();
                        });
                        if (flyoverDeck && typeof flyoverDeck.setRiderProvider === 'function') {
                          let cachedRiderKey = '';
                          let cachedRiderSvg = '';
                          flyoverDeck.setRiderProvider(function() {
                            if (!scooterMarker) return null;
                            const pos = scooterMarker.getPosition();
                            if (!pos) return null;
                            const degKey = Math.round(lastRelDeg || 0);
                            const modeKey = currentTravelMode || 0;
                            const key = degKey + ':' + modeKey;
                            if (key !== cachedRiderKey) {
                              cachedRiderKey = key;
                              cachedRiderSvg = riderSvg(degKey, modeKey);
                            }
                            return {
                              marker: scooterMarker,
                              lat: pos.lat(),
                              lng: pos.lng(),
                              heading: (typeof curMarkerHead === 'number' ? curMarkerHead : undefined),
                              svgUrl: cachedRiderSvg
                            };
                          });
                        }
                        if (flyoverDeck && typeof flyoverDeck.setRouteProvider === 'function') {
                          flyoverDeck.setRouteProvider(function() {
                            const st = routeStyle(currentTravelMode);
                            return {
                              navMode: !!(isNavCameraOn || practiceEnabled),
                              route: lastRoute || null,
                              spans: lastSpans || [],
                              routeVehicles: lastRouteVehicles,
                              routeTrafficKnown: lastRouteTrafficKnown,
                              baseTraffic: baseTrafficOn,
                              vehiclesOn,
                              leftHandTraffic: ${prefs.leftHandTraffic},
                              dotted: st.dotted,
                              levels: lastRoadLevels,
                              progressSegIdx: progressSegIdx,
                              progressPt: progressPt,
                              activeColor: st.innerColor,
                              casingColor: st.outerColor
                            };
                          });
                        }
                      } catch (err) {
                        try { AccessBridge.onDeckStatus('viaduct init error: ' + err); } catch (_) {}
                      }
                    } else {
                      try { AccessBridge.onDeckStatus('viaduct missing'); } catch (_) {}
                    }
                    let lastPracticeIdleFetchMs = 0;
                    window.restoreCamera = (lat,lng,zoom,heading,tilt)=>map.moveCamera({center:{lat,lng},zoom,heading,tilt});
                    map.addListener('idle', () => {
                      const center=map.getCenter();
                      if(center) AccessBridge.onCamera(center.lat(),center.lng(),map.getZoom()||16,map.getHeading()||0,map.getTilt()||0);
                      if (practiceEnabled) {
                        const now = Date.now();
                        if (scooterAnim !== null && now - lastPracticeIdleFetchMs < 2500) return;
                        lastPracticeIdleFetchMs = now;
                        if (scooterAnim === null) drawPracticeTicks();
                      } else {
                        drawPracticeTicks();
                      }
                      window.requestFlyoverViewport();
                      window.requestTrafficViewport();
                    });
                    map.addListener('click', (e) => {
                      if (practiceEnabled) return;
                      if (pinModeActive && e && e.latLng) {
                        pinModeActive = false;
                        AccessBridge.onLongPress(e.latLng.lat(), e.latLng.lng());
                      } else if (e && e.latLng) {
                        if (e.placeId && e.stop) e.stop();
                        AccessBridge.onMapTap();
                        AccessBridge.onMapInspect(e.latLng.lat(), e.latLng.lng(), e.placeId || '');
                      } else {
                        AccessBridge.onMapTap();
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
                      }, 5000);
                    });
                    map.addListener('mouseup', () => clearTimeout(pressTimer));
                    mapDiv.addEventListener('touchmove', (te) => {
                      if (te.touches && te.touches[0]) {
                        const dx = te.touches[0].clientX - downX;
                        const dy = te.touches[0].clientY - downY;
                        if (dx * dx + dy * dy > 225) clearTimeout(pressTimer);
                      }
                    }, { passive: true });
                    mapDiv.addEventListener('touchend', () => clearTimeout(pressTimer), { passive: true });
                    mapDiv.addEventListener('mouseup', () => clearTimeout(pressTimer), { passive: true });
                    mapDiv.addEventListener('touchcancel', () => clearTimeout(pressTimer), { passive: true });

                    window.setPinMode = function(on) {
                      pinModeActive = !!on;
                    };
                    window.confirmCenterPin = function() {
                      if (!map) return;
                      const c = map.getCenter();
                      if (c) AccessBridge.onLongPress(c.lat(), c.lng());
                    };

                    window.setInspectPin = function(lat, lng) {
                      if (!map) return;
                      if (inspectMarker) { inspectMarker.setMap(null); inspectMarker = null; }
                      inspectMarker = newMapPin({
                        position: { lat: lat, lng: lng },
                        map: map,
                        zIndex: 900
                      });
                    };
                    window.clearInspectPin = function() {
                      if (inspectMarker) { inspectMarker.setMap(null); inspectMarker = null; }
                    };

                    function emitJsPlaceResult(reqId, inspectId, isInspect, place, fallbackLat, fallbackLng) {
                      if (!place) return;
                      const urls = [];
                      if (place.photos && place.photos.length) {
                        for (let i = 0; i < Math.min(place.photos.length, 10); i++) {
                          try {
                            const u = place.photos[i].getURI({ maxWidth: 640 });
                            if (u) urls.push(u);
                          } catch (_) {}
                        }
                      }
                      const loc = place.location;
                      AccessBridge.onJsPlaceDetails(JSON.stringify({
                        reqId: reqId,
                        inspectId: inspectId,
                        isInspect: !!isInspect,
                        placeId: place.id || '',
                        name: place.displayName ? place.displayName.text : '',
                        address: place.formattedAddress || '',
                        vicinity: place.shortFormattedAddress || '',
                        types: place.types || [],
                        rating: typeof place.rating === 'number' ? place.rating : null,
                        ratingCount: typeof place.userRatingCount === 'number' ? place.userRatingCount : 0,
                        lat: loc ? loc.lat() : fallbackLat,
                        lng: loc ? loc.lng() : fallbackLng,
                        photoUrls: urls
                      }));
                    }

                    async function fetchNewPlaceDetails(placeId, reqId, inspectId, isInspect, fallbackLat, fallbackLng) {
                      if (!PlaceApi || !placeId) return null;
                      try {
                        const place = new PlaceApi({ id: placeId });
                        await place.fetchFields({ fields: ['id', 'displayName', 'formattedAddress', 'shortFormattedAddress', 'types', 'rating', 'userRatingCount', 'location', 'photos'] });
                        emitJsPlaceResult(reqId, inspectId, isInspect, place, fallbackLat, fallbackLng);
                        return place;
                      } catch (error) {
                        console.warn('Places API (New) details unavailable: ' + (error && error.message ? error.message : error));
                        return null;
                      }
                    }

                    window.fetchJsPlaceDetailsAndPhotos = async function(reqId, inspectId, placeId, queryText, lat, lng, isInspect) {
                      if (!PlaceApi) return;
                      try {
                        if (placeId) {
                          const detailed = await fetchNewPlaceDetails(placeId, reqId, inspectId, isInspect, lat, lng);
                          if (detailed || !queryText) return;
                        }
                        if (queryText) {
                          const result = await PlaceApi.searchByText({
                            textQuery: queryText,
                            fields: ['id', 'displayName', 'formattedAddress', 'shortFormattedAddress', 'types', 'rating', 'userRatingCount', 'location', 'photos'],
                            locationBias: { lat: lat, lng: lng },
                            region: 'IN',
                            maxResultCount: 5
                          });
                          const first = result && result.places && result.places[0];
                          if (first) emitJsPlaceResult(reqId, inspectId, isInspect, first, lat, lng);
                          return;
                        }
                        if (isInspect) {
                          const result = await PlaceApi.searchNearby({
                            fields: ['id', 'displayName', 'formattedAddress', 'shortFormattedAddress', 'types', 'rating', 'userRatingCount', 'location', 'photos'],
                            locationRestriction: { circle: { center: { lat: lat, lng: lng }, radius: 130 } },
                            maxResultCount: 10
                          });
                          const places = result && result.places ? result.places : [];
                          const pick = places.find(p => p && p.id && p.displayName && !(p.types || []).includes('locality')) || places[0];
                          if (pick) emitJsPlaceResult(reqId, inspectId, true, pick, lat, lng);
                        }
                      } catch (error) {
                        console.warn('Places API (New) search unavailable: ' + (error && error.message ? error.message : error));
                      }
                    };

                    window.fetchJsSearchSuggestions = async function(requestId, query, origin) {
                      let rows = [];
                      try {
                        if (PlaceApi) {
                          const request = { textQuery: query, fields: ['id', 'displayName', 'formattedAddress', 'location'],
                            region: 'IN', maxResultCount: 5 };
                          if (origin) request.locationBias = origin;
                          const result = await PlaceApi.searchByText(request);
                          rows = (result && result.places || []).filter(p => p.location && p.displayName).map(p => ({
                            id: p.id || '', title: p.displayName, subtitle: p.formattedAddress || '',
                            lat: p.location.lat(), lng: p.location.lng()
                          }));
                        }
                      } catch (error) {
                        console.warn('Places (New) suggestions unavailable: ' + (error && error.message ? error.message : error));
                      }
                      AccessBridge.onJsSearchSuggestions(requestId, JSON.stringify(rows));
                    };

                    AccessBridge.onMapReady();
                  } catch (e) {
                    AccessBridge.onMapError('3D Map load failed: ' + (e && e.message ? e.message : e));
                  }
                }

                window.setNavCameraMode = function(on) {
                  isNavCameraOn = !!on;
                  if (flyoverDeck && typeof flyoverDeck.refreshRider === 'function') flyoverDeck.refreshRider();
                  if (!map) return;
                  map.setOptions({
                    padding: on ? { top: 200, bottom: 130, left: 0, right: 0 } : { top: 75, bottom: 190, left: 0, right: 0 }
                  });
                };

                function routeStyle(mode) {
                  if (mode === 1) {
                    return { outerColor: '#701A45', innerColor: '#EC4899', dotted: false };
                  }
                  if (mode === 2) {
                    return { outerColor: '#0F172A', innerColor: '#38BDF8', dotted: true };
                  }
                  return { outerColor: '#0D47A1', innerColor: '#1A73E8', dotted: false };
                }

                function fuelPinSvg(bars, kmText, colorHex) {
                  // Larger, clearer petrol markers so remaining bars are readable along the route.
                  const barLabel = (bars <= 0 ? 'Reserve' : (bars + '/5'));
                  const textStr = barLabel + ' · ' + kmText;
                  let segs = '';
                  for (let i = 0; i < 5; i++) {
                    const lit = bars > i;
                    const sx = 34 + i * 8;
                    segs += '<rect x="' + sx + '" y="26" width="6.5" height="5" rx="1.5" fill="' + (lit ? colorHex : '#334155') + '"/>';
                  }
                  const svg =
                    '<svg xmlns="http://www.w3.org/2000/svg" width="132" height="44" viewBox="0 0 132 44">' +
                    '<rect x="1.5" y="1.5" width="129" height="33" rx="16" fill="#0F172A" fill-opacity="0.96" stroke="' + colorHex + '" stroke-width="2.4"/>' +
                    '<path d="M12 24V10C12 8.9 12.9 8 14 8H21C22.1 8 23 8.9 23 10V24H12ZM15 11V16H20V11H15ZM23 13H24.8C25.6 13 26.2 13.6 26.2 14.4V20C26.2 20.8 26.8 21.4 27.6 21.4C28.4 21.4 29 20.8 29 20V13.4L26.4 10.8L27.4 9.8L30.4 12.8V20C30.4 21.5 29.1 22.8 27.6 22.8C26.1 22.8 24.8 21.5 24.8 20V15H23V13Z" fill="' + colorHex + '"/>' +
                    '<text x="80" y="20" text-anchor="middle" font-family="sans-serif" font-size="13.5" font-weight="700" fill="#F8FAFC">' + escXml(textStr) + '</text>' +
                    segs +
                    '<polygon points="60,35 72,35 66,42" fill="' + colorHex + '"/>' +
                    '</svg>';
                  return 'data:image/svg+xml;charset=UTF-8,' + encodeURIComponent(svg);
                }

                function fuelOverlapsRouteLabels(lat, lng) {
                  if (!map) return false;
                  const proj = map.getProjection && map.getProjection();
                  const zoom = map.getZoom ? (map.getZoom() || 12) : 12;
                  // At overview zoom (whole route), never cull — pins must stay visible on long rides.
                  if (zoom < 11) return false;
                  const scale = Math.pow(2, zoom);
                  const blocked = [];
                  // Only hide when stacked on the destination or the rider, not on route distance labels.
                  if (destMarker && destMarker.getPosition()) blocked.push({ p: destMarker.getPosition(), hw: 36, hh: 36 });
                  if (scooterMarker && scooterMarker.getPosition()) blocked.push({ p: scooterMarker.getPosition(), hw: 40, hh: 40 });
                  if (proj) {
                    const fp = proj.fromLatLngToPoint(new google.maps.LatLng(lat, lng));
                    if (fp) {
                      const fx = fp.x * scale, fy = fp.y * scale;
                      for (let i = 0; i < blocked.length; i++) {
                        const bp = proj.fromLatLngToPoint(blocked[i].p);
                        if (!bp) continue;
                        if (Math.abs(fx - bp.x * scale) < (40 + blocked[i].hw) && Math.abs(fy - bp.y * scale) < (20 + blocked[i].hh)) {
                          return true;
                        }
                      }
                    }
                  }
                  return false;
                }

                function renderNonOverlappingFuelMarkers() {
                  if (!map) return;
                  const wanted = new Set();
                  (lastFuelsData || []).forEach(f => {
                    // A route checkpoint is unique by remaining bars and route km.
                    // Keep its Marker instance alive; update it in place instead of
                    // clearing/recreating every pin on each sensor or camera update.
                    const key = String(f.bars); // one checkpoint per fuel-bar transition
                    wanted.add(key);
                    const position = { lat: Number(f.lat), lng: Number(f.lng) };
                    const iconUrl = fuelPinSvg(f.bars, f.km, f.color || '#16A34A');
                    let marker = fuelMarkers.get(key);
                    if (!marker) {
                      marker = newMapPin({
                        position: position,
                        map: map,
                        title: (f.bars <= 0 ? 'Reserve starts' : ('Fuel ' + f.bars + '/5 bars')) + ' · ' + f.km,
                        zIndex: 55,
                        clickable: false,
                        optimized: false,
                        icon: {
                          url: iconUrl,
                          scaledSize: new google.maps.Size(132, 44),
                          anchor: new google.maps.Point(66, 42)
                        }
                      });
                      fuelMarkers.set(key, marker);
                    } else {
                      marker.setPosition(position);
                      marker.setTitle((f.bars <= 0 ? 'Reserve starts' : ('Fuel ' + f.bars + '/5 bars')) + ' · ' + f.km);
                      marker.setIcon({
                        url: iconUrl,
                        scaledSize: new google.maps.Size(132, 44),
                        anchor: new google.maps.Point(66, 42)
                      });
                      if (marker.getMap() !== map) marker.setMap(map);
                    }
                  });
                  // Remove only checkpoints that no longer belong to the active route.
                  for (const [key, marker] of fuelMarkers.entries()) {
                    if (!wanted.has(key)) {
                      marker.setMap(null);
                      fuelMarkers.delete(key);
                    }
                  }
                }

                window.setFuelMarkers = function(fuels) {
                  lastFuelsData = Array.isArray(fuels) ? fuels : [];
                  renderNonOverlappingFuelMarkers();
                };

                function clearActiveLinesOnly() {
                  if (completedCasing) { completedCasing.setMap(null); completedCasing = null; }
                  if (completedCore) { completedCore.setMap(null); completedCore = null; }
                  if (outerLine) { outerLine.setMap(null); outerLine = null; }
                  if (innerLine) { innerLine.setMap(null); innerLine = null; }
                  trafficLines.forEach(l => l.setMap(null));
                  trafficLines = [];
                }

                // Explicit OSM bridge/tunnel tags distinguish elevated and lower road
                // sections without guessing from a crossing or road curvature.
                function drawRoadLevelOverlays(points, levels) {
                  if (!map || !Array.isArray(points) || points.length < 2 || !Array.isArray(levels)) return;
                  levels.forEach(sp => {
                    const start = Math.max(0, Number(sp.s) || 0);
                    const end = Math.min(points.length - 2, Number(sp.e) || 0);
                    if (end < start) return;
                    const path = points.slice(start, end + 2);
                    if (path.length < 2) return;
                    const bridge = sp.k === 'bridge';
                    if (bridge && flyoverDeck?.isActive()) return;
                    const casing = bridge ? '#334155' : '#475569';
                    const core = bridge ? '#94A3B8' : '#CBD5E1';
                    const z = bridge ? 7 : 6.5;
                    roadLevelLines.push(new google.maps.Polyline({
                      path: path, geodesic: true, strokeColor: casing,
                      strokeOpacity: bridge ? 0.55 : 0.45, strokeWeight: 13.5, map: map, zIndex: z
                    }));
                    roadLevelLines.push(new google.maps.Polyline({
                      path: path, geodesic: true, strokeColor: core,
                      strokeOpacity: bridge ? 0.42 : 0.35, strokeWeight: 11.5, map: map, zIndex: z + 0.1
                    }));
                  });
                }

                window.setRoadLevels = function(levels) {
                  lastRoadLevels = Array.isArray(levels) ? levels : [];
                  if (map && lastRoute && lastRoute.length >= 2) {
                    drawRouteLines(lastRoute, lastSpans, lastAlts, lastActiveLabel);
                  }
                  if (flyoverDeck) flyoverDeck.refreshRider();
                };

                window.loadFlyoverPack = function() {
                  if (flyoverDeck && typeof flyoverDeck.loadPackFromUrl === 'function') {
                    return flyoverDeck.loadPackFromUrl('https://localhost/__accessnav__/flyovers.json');
                  }
                  try { AccessBridge.onDeckStatus('viaduct loadPackFromUrl missing'); } catch (_) {}
                  return Promise.resolve(0);
                };

                window.setNearbyFlyovers = function(decks, roads) {
                  if (flyoverDeck && typeof flyoverDeck.setBridges === 'function') {
                    flyoverDeck.setBridges(Array.isArray(decks) ? decks : [], roads);
                  }
                };

                window.setFlyover3dEnabled = function(on) {
                  if (flyoverDeck && typeof flyoverDeck.setEnabled === 'function') {
                    flyoverDeck.setEnabled(!!on);
                  }
                  if (map && lastRoute && lastRoute.length >= 2) {
                    drawRouteLines(lastRoute, lastSpans, lastAlts, lastActiveLabel);
                  }
                };

                window.requestFlyoverViewport = function() {
                  if (!map || !flyoverDeck || !flyoverDeck.isActive()) return;
                  const center = map.getCenter();
                  if (center && AccessBridge && AccessBridge.onFlyoverViewport) {
                    AccessBridge.onFlyoverViewport(center.lat(), center.lng(), map.getZoom() || 0);
                  }
                };

                // Stretches where bikes are not allowed (expressways, sea links, no-motorcycle
                // flyovers): a red dashed overlay on the route plus a "bike not allowed" sign
                // where each stretch begins.
                function clearBikeRestrictions() {
                  bikeMarkers.forEach(m => m.setMap(null));
                  bikeMarkers = [];
                  bikeLines.forEach(l => l.setMap(null));
                  bikeLines = [];
                }

                function drawBikeRestrictions(points, spans) {
                  clearBikeRestrictions();
                  if (!map || !Array.isArray(points) || points.length < 2 || !Array.isArray(spans)) return;
                  const svg =
                    '<svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">' +
                    '<circle cx="32" cy="32" r="29" fill="#FFFFFF" stroke="#D32F2F" stroke-width="6"/>' +
                    '<g fill="none" stroke="#111827" stroke-width="3.2" stroke-linecap="round" stroke-linejoin="round">' +
                    '<circle cx="21" cy="39" r="6"/><circle cx="43" cy="39" r="6"/>' +
                    '<path d="M21 39 L28 29 H36 L43 39 M30 29 L33 39 H21 M36 29 L40 23 H45"/></g>' +
                    '<line x1="15" y1="49" x2="49" y2="15" stroke="#D32F2F" stroke-width="6" stroke-linecap="round"/>' +
                    '</svg>';
                  const iconUrl = 'data:image/svg+xml;charset=UTF-8,' + encodeURIComponent(svg);
                  spans.forEach((sp, idx) => {
                    const start = Math.max(0, Number(sp.s) || 0);
                    const end = Math.min(points.length - 2, Number(sp.e) || 0);
                    if (end < start) return;
                    const path = points.slice(start, end + 2);
                    if (path.length < 2) return;
                    bikeLines.push(new google.maps.Polyline({
                      path: path, geodesic: true, strokeColor: '#D32F2F', strokeOpacity: 0.38,
                      strokeWeight: 12, map: map, zIndex: 17, clickable: false
                    }));
                    bikeLines.push(new google.maps.Polyline({
                      path: path, geodesic: true, strokeOpacity: 0, map: map, zIndex: 17.5, clickable: false,
                      icons: [{
                        icon: { path: 'M 0,-1 0,1', strokeOpacity: 1, strokeColor: '#B71C1C', strokeWeight: 4, scale: 3 },
                        offset: '0', repeat: '14px'
                      }]
                    }));
                    const what = sp.k === 'bridge' ? 'Flyover/bridge' : (sp.k === 'expressway' ? 'Expressway/highway' : 'Road');
                    bikeMarkers.push(newMapPin({
                      position: points[start],
                      map: map,
                      clickable: false,
                      zIndex: 40 + idx,
                      title: (sp.c ? 'Bikes not allowed: ' : 'Bikes may not be allowed: ') + what + (sp.n ? (' (' + sp.n + ')') : ''),
                      icon: {
                        url: iconUrl,
                        scaledSize: new google.maps.Size(40, 40),
                        anchor: new google.maps.Point(20, 20)
                      }
                    }));
                  });
                }

                window.setBikeRestrictions = function(spans) {
                  lastBikeSpans = Array.isArray(spans) ? spans : [];
                  if (map && lastRoute && lastRoute.length >= 2) {
                    drawBikeRestrictions(lastRoute, lastBikeSpans);
                  }
                };

                function clearRouteLinesOnly() {
                  clearActiveLinesOnly();
                  altLines.forEach(l => l.setMap(null));
                  altLines = [];
                  fuelMarkers.forEach(m => m.setMap(null));
                  fuelMarkers.clear();
                  lastFuelsData = [];
                  routeLabelMarkers.forEach(m => m.setMap(null));
                  routeLabelMarkers = [];
                  clearBikeRestrictions();
                  roadLevelLines.forEach(l => l.setMap(null));
                  roadLevelLines = [];
                }

                function escXml(s) {
                  return String(s || '')
                    .replace(/&/g, '&amp;')
                    .replace(/</g, '&lt;')
                    .replace(/>/g, '&gt;')
                    .replace(/"/g, '&quot;');
                }

                function routeNumberPinSvg(number, selected, tier) {
                  const fill = selected ? '#2563EB' : (tier === 2 ? '#DC2626' : (tier === 1 ? '#D97706' : '#16A34A'));
                  const stroke = selected ? '#DBEAFE' : '#FFFFFF';
                  const svg =
                    '<svg xmlns="http://www.w3.org/2000/svg" width="38" height="46" viewBox="0 0 38 46">' +
                    '<path d="M19 2C9.6 2 2 9.4 2 18.5C2 30 19 44 19 44S36 30 36 18.5C36 9.4 28.4 2 19 2Z" fill="' + fill + '" stroke="' + stroke + '" stroke-width="2.2"/>' +
                    '<circle cx="19" cy="18" r="11.5" fill="#FFFFFF" fill-opacity="0.16"/>' +
                    '<text x="19" y="23" text-anchor="middle" font-family="sans-serif" font-size="15" font-weight="800" fill="#FFFFFF">' + escXml(number) + '</text>' +
                    '</svg>';
                  return 'data:image/svg+xml;charset=UTF-8,' + encodeURIComponent(svg);
                }

                function routeLabelPosition(preferred, routePoints) {
                  if (!map || !preferred || !Array.isArray(routePoints) || routePoints.length < 2) return preferred;
                  const proj = map.getProjection && map.getProjection();
                  if (!proj) return preferred;
                  const zoom = map.getZoom ? (map.getZoom() || 12) : 12;
                  const scale = Math.pow(2, zoom);
                  const pixel = p => {
                    const q = proj.fromLatLngToPoint(new google.maps.LatLng(p.lat, p.lng));
                    return q ? { x: q.x * scale, y: q.y * scale } : null;
                  };
                  const obstacles = [];
                  fuelMarkers.forEach(m => {
                    const p = m.getPosition();
                    if (p) obstacles.push({ p: pixel({ lat: p.lat(), lng: p.lng() }), hw: 72, hh: 30 });
                  });
                  routeLabelMarkers.forEach(m => {
                    const p = m.getPosition();
                    if (p) obstacles.push({ p: pixel({ lat: p.lat(), lng: p.lng() }), hw: 28, hh: 34 });
                  });
                  const origin = pixel(preferred);
                  if (!origin) return preferred;
                  let base = 0, bestBase = Infinity;
                  routePoints.forEach((p, i) => {
                    const q = pixel(p);
                    if (!q) return;
                    const d = Math.hypot(q.x - origin.x, q.y - origin.y);
                    if (d < bestBase) { bestBase = d; base = i; }
                  });
                  const candidates = [];
                  for (let radius = 0; radius <= 8; radius++) {
                    for (const sign of (radius === 0 ? [0] : [-1, 1])) {
                      const i = Math.max(0, Math.min(routePoints.length - 1, base + radius * sign));
                      if (!candidates.includes(i)) candidates.push(i);
                    }
                  }
                  let best = preferred, bestScore = -Infinity;
                  candidates.forEach(i => {
                    const p = routePoints[i], q = pixel(p);
                    if (!q) return;
                    let score = 1000 - Math.hypot(q.x - origin.x, q.y - origin.y) * 0.35;
                    obstacles.forEach(o => {
                      if (!o.p) return;
                      const dx = Math.abs(q.x - o.p.x), dy = Math.abs(q.y - o.p.y);
                      if (dx < 86 && dy < 48) score -= (86 - dx) * (48 - dy) / 3;
                    });
                    if (score > bestScore) { bestScore = score; best = p; }
                  });
                  return best;
                }

                function addRouteBubble(lat, lng, number, isSelected, altIdx, tier, routePoints) {
                  if (!map || lat == null || lng == null) return;
                  const preferred = { lat: lat, lng: lng };
                  const position = routeLabelPosition(preferred, routePoints);
                  const m = newMapPin({
                    position: position,
                    map: map,
                    zIndex: 40 + routeLabelMarkers.length,
                    clickable: altIdx >= 0,
                    icon: {
                      url: routeNumberPinSvg(number || (altIdx + 1), isSelected, tier),
                      scaledSize: new google.maps.Size(38, 46),
                      anchor: new google.maps.Point(19, 44)
                    }
                  });
                  if (altIdx >= 0) m.addListener('click', () => AccessBridge.onSelectAltRoute(altIdx));
                  routeLabelMarkers.push(m);
                }

                // Draw reconstructed sections separately; never connect two
                // fixes with a fabricated straight route where no road was found.
                function drawReplaySections(points, spans) {
                  const split = (progressSegIdx >= 0 && progressPt) ? Math.min(progressSegIdx, points.length - 2) : -1;
                  const style = routeStyle(currentTravelMode);
                  let run = [], prevColor = null;
                  function flush() {
                    if (run.length >= 2) {
                      trafficLines.push(new google.maps.Polyline({path: run, map, geodesic: true,
                        strokeColor: '#26344B', strokeOpacity: .8, strokeWeight: 9, zIndex: 10}));
                      trafficLines.push(new google.maps.Polyline({path: run, map, geodesic: true,
                        strokeColor: prevColor, strokeOpacity: 1, strokeWeight: 5.8, zIndex: 11}));
                    }
                    run = []; prevColor = null;
                  }
                  const colors = new Array(points.length - 1);
                  for (const sp of (spans || [])) {
                    const color = sp.c === 2 ? '#EF4444' : (sp.c === 3 ? '#22C55E' : '#FBBF24');
                    for (let i = Math.max(0,sp.s); i < Math.min(points.length-1,sp.e); i++) colors[i] = color;
                  }
                  function segment(a,b,color) {
                    if (prevColor !== color) flush();
                    if (!run.length) run.push(a);
                    run.push(b); prevColor = color;
                  }
                  for (let i = 0; i < points.length-1; i++) {
                    const kind = replayGapKinds.get(i);
                    if (kind === 'UNKNOWN' || kind === 'BREAK') { flush(); continue; }
                    const ahead = kind === 'ESTIMATED' ? '#C084FC' : (colors[i] || style.innerColor);
                    if (i < split) segment(points[i], points[i+1], kind === 'ESTIMATED' ? '#A78BFA' : '#64748B');
                    else if (i === split) {
                      segment(points[i], progressPt, kind === 'ESTIMATED' ? '#A78BFA' : '#64748B');
                      segment(progressPt, points[i+1], ahead);
                    } else segment(points[i], points[i+1], ahead);
                  }
                  flush();
                }
                function drawActiveLinesOnly(points, spans) {
                  if (!map || !points || points.length < 2) return;
                  if (replayGapKinds && replayGapKinds.size) { drawReplaySections(points, spans); return; }
                  const split = (progressSegIdx >= 0 && progressPt) ? Math.min(progressSegIdx, points.length - 2) : -1;
                  let aheadPts = points;
                  if (split >= 0) {
                    const donePts = points.slice(0, split + 1).concat([progressPt]);
                    if (donePts.length >= 2) {
                      completedCasing = new google.maps.Polyline({
                        path: donePts, geodesic: true, strokeColor: '#1E293B', strokeOpacity: 0.72, strokeWeight: 9.5, map: map, zIndex: 8
                      });
                      completedCore = new google.maps.Polyline({
                        path: donePts, geodesic: true, strokeColor: '#64748B', strokeOpacity: 0.85, strokeWeight: 5.5, map: map, zIndex: 9
                      });
                    }
                    aheadPts = [progressPt].concat(points.slice(split + 1));
                  }

                  const st = routeStyle(currentTravelMode);
                  if (st.dotted) {
                    innerLine = new google.maps.Polyline({
                      path: aheadPts,
                      geodesic: true,
                      strokeOpacity: 0,
                      icons: [{
                        icon: {
                          path: google.maps.SymbolPath.CIRCLE,
                          fillOpacity: 1,
                          fillColor: st.innerColor,
                          strokeColor: st.outerColor,
                          strokeWeight: 1.5,
                          scale: 4.5
                        },
                        offset: '0',
                        repeat: '13px'
                      }],
                      map: map,
                      zIndex: 11
                    });
                  } else {
                    outerLine = new google.maps.Polyline({
                      path: aheadPts, geodesic: true, strokeColor: st.outerColor, strokeOpacity: 0.88, strokeWeight: 10, map: map, zIndex: 10
                    });
                    innerLine = new google.maps.Polyline({
                      path: aheadPts, geodesic: true, strokeColor: st.innerColor, strokeOpacity: 1.0, strokeWeight: 6, map: map, zIndex: 11
                    });
                    if (spans && spans.length > 0) {
                      spans.forEach(sp => {
                        if (sp.e <= split) return;
                        const segPts = (split >= 0 && sp.s <= split)
                          ? [progressPt].concat(points.slice(split + 1, sp.e + 1))
                          : points.slice(sp.s, sp.e + 1);
                        if (segPts.length < 2) return;
                        const color = sp.c === 2 ? '#EF4444' : (sp.c === 3 ? '#22C55E' : '#FBBF24');
                        const casingColor = sp.c === 2 ? '#7F1D1D' : (sp.c === 3 ? '#14532D' : '#78350F');
                        const z = sp.c === 2 ? 13 : (sp.c === 3 ? 11.5 : 12);
                        const tCasing = new google.maps.Polyline({
                          path: segPts, geodesic: true, strokeColor: casingColor, strokeOpacity: 0.9, strokeWeight: 9.5, map: map, zIndex: z
                        });
                        const tCore = new google.maps.Polyline({
                          path: segPts, geodesic: true, strokeColor: color, strokeOpacity: 1.0, strokeWeight: 6.2, map: map, zIndex: z + 0.5
                        });
                        trafficLines.push(tCasing, tCore);
                      });
                    }
                  }
                  syncNativeRoute();
                }

                function routePointDistanceMeters(a, b) {
                  const lat = (a.lat + b.lat) * 0.5 * Math.PI / 180;
                  const dx = (a.lng - b.lng) * 111320 * Math.cos(lat);
                  const dy = (a.lat - b.lat) * 110540;
                  return Math.hypot(dx, dy);
                }

                function nearestDistanceToRoute(point, route) {
                  if (!route || route.length < 2) return Infinity;
                  const latScale = 110540;
                  const lngScale = 111320 * Math.cos(point.lat * Math.PI / 180);
                  const px = point.lng * lngScale, py = point.lat * latScale;
                  let best = Infinity;
                  for (let i = 0; i < route.length - 1; i++) {
                    const ax = route[i].lng * lngScale, ay = route[i].lat * latScale;
                    const bx = route[i + 1].lng * lngScale, by = route[i + 1].lat * latScale;
                    const dx = bx - ax, dy = by - ay;
                    const len2 = dx * dx + dy * dy;
                    const t = len2 > 0 ? Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / len2)) : 0;
                    const d = Math.hypot(px - (ax + t * dx), py - (ay + t * dy));
                    if (d < best) best = d;
                  }
                  return best;
                }

                // Return the beginning of the first sustained fork, never a point
                // that is still sitting on top of another candidate route.
                function firstClearDivergence(routePoints, otherRoutes) {
                  if (!routePoints || routePoints.length < 2 || !otherRoutes.length) return null;
                  const thresholdM = 60;
                  const sustainedM = 160;
                  let firstIndex = -1, sustained = 0;
                  for (let i = 0; i < routePoints.length; i++) {
                    const p = routePoints[i];
                    const clear = otherRoutes.every(other => nearestDistanceToRoute(p, other) > thresholdM);
                    if (!clear) {
                      firstIndex = -1;
                      sustained = 0;
                      continue;
                    }
                    if (firstIndex < 0) firstIndex = i;
                    if (i > firstIndex) sustained += routePointDistanceMeters(routePoints[i - 1], p);
                    if (sustained >= sustainedM) return routePoints[firstIndex];
                  }
                  return null;
                }

                function addRouteTapTarget(routePoints, routeIdx) {
                  if (!map || !routePoints || routePoints.length < 2) return;
                  const hitTarget = new google.maps.Polyline({
                    path: routePoints, geodesic: true, strokeColor: '#FFFFFF',
                    strokeOpacity: 0.01, strokeWeight: 26, map: map,
                    zIndex: 32, clickable: true
                  });
                  hitTarget.addListener('click', () => AccessBridge.onSelectAltRoute(routeIdx));
                  altLines.push(hitTarget);
                }

                function drawRouteLines(points, spans, alts, activeLabel) {
                  clearRouteLinesOnly();
                  if (practiceEnabled) alts = [];
                  if (!map || !points || points.length < 2) return;
                  const activeIndex = activeLabel && activeLabel.number ? activeLabel.number - 1 : 0;
                  const all = [{ idx: activeIndex, pts: points }]
                    .concat((alts || []).filter(a => a && a.pts && a.pts.length >= 2)
                      .map(a => ({ idx: a.idx, pts: a.pts })));

                  // Keep the normal neutral route styling. Add a wide, transparent
                  // hit target so the complete route—not just its fork marker—is tappable.
                  all.forEach(route => addRouteTapTarget(route.pts, route.idx));

                  if (alts && alts.length > 0) {
                    alts.forEach(alt => {
                      if (!alt || !alt.pts || alt.pts.length < 2) return;
                      const altCasing = new google.maps.Polyline({
                        path: alt.pts, geodesic: true, strokeColor: '#1E293B', strokeOpacity: 0.58, strokeWeight: 9, map: map, zIndex: 5, clickable: true
                      });
                      const altCore = new google.maps.Polyline({
                        path: alt.pts, geodesic: true, strokeColor: '#94A3B8', strokeOpacity: 0.82, strokeWeight: 5.5, map: map, zIndex: 6, clickable: true
                      });
                      const handler = () => AccessBridge.onSelectAltRoute(alt.idx);
                      altCasing.addListener('click', handler);
                      altCore.addListener('click', handler);
                      altLines.push(altCasing, altCore);
                      if (alt.spans && alt.spans.length > 0) {
                        alt.spans.forEach(sp => {
                          const segPts = alt.pts.slice(sp.s, sp.e + 1);
                          if (segPts.length < 2) return;
                          const color = sp.c === 2 ? '#EF4444' : '#F59E0B';
                          const aTraffic = new google.maps.Polyline({
                            path: segPts, geodesic: true, strokeColor: color, strokeOpacity: 0.88, strokeWeight: 5.5, map: map, zIndex: 6.5, clickable: true
                          });
                          aTraffic.addListener('click', handler);
                          altLines.push(aTraffic);
                        });
                      }
                    });
                  }
                  drawActiveLinesOnly(points, spans);

                  // One numbered marker per route, at its first sustained and
                  // geographically clear divergence from every other candidate.
                  all.forEach(route => {
                    const others = all.filter(other => other.idx !== route.idx).map(other => other.pts);
                    const fork = firstClearDivergence(route.pts, others);
                    if (fork) addRouteBubble(fork.lat, fork.lng, route.idx + 1,
                      route.idx === activeIndex, route.idx, Math.min(2, Math.max(0, route.idx)), route.pts);
                  });

                  if (!(replayGapKinds && replayGapKinds.size)) {
                    drawRoadLevelOverlays(points, lastRoadLevels);
                    drawBikeRestrictions(points, lastBikeSpans);
                  }
                }

                window.setRouteProgress = function(segIdx, pLat, pLng) {
                  progressSegIdx = (typeof segIdx === 'number') ? segIdx : -1;
                  progressPt = (pLat != null && pLng != null) ? { lat: pLat, lng: pLng } : null;
                  if (map && lastRoute && lastRoute.length >= 2) {
                    clearActiveLinesOnly();
                    drawActiveLinesOnly(lastRoute, lastSpans);
                  }
                  if (flyoverDeck && typeof flyoverDeck.refreshRider === 'function') flyoverDeck.refreshRider();
                };

                window.setTravelMode = function(modeVal) {
                  currentTravelMode = modeVal || 0;
                  if (scooterMarker) {
                    scooterMarker.setIcon({
                      url: riderSvg(lastRelDeg, currentTravelMode),
                      scaledSize: new google.maps.Size(58, 58),
                      anchor: new google.maps.Point(29, 29)
                    });
                  }
                  if (lastRoute && lastRoute.length >= 2) {
                    drawRouteLines(lastRoute, lastSpans, lastAlts, lastActiveLabel);
                  }
                };

                let scooterAnim = null;
                let curMarkerLat = null, curMarkerLng = null, curMarkerHead = 0, curCamHead = 0;

                function lerpAngle(a, b, t) {
                  let d = ((b - a + 540) % 360) - 180;
                  return ((a + d * t) + 360) % 360;
                }

                window.updateScooter = function(lat, lng, heading, recenter, tiltDeg, navMode, northUp, offsetFraction) {
                  if (!map || !scooterMarker) return;
                  const targetHeading = recenter
                    ? (northUp ? 0 : ((navMode || outerLine) ? (heading || 0) : (map.getHeading() || 0)))
                    : (map.getHeading() || 0);
                  const targetHdg = heading || 0;
                  if (curMarkerLat === null || curMarkerLng === null) {
                    curMarkerLat = lat; curMarkerLng = lng;
                    curMarkerHead = targetHdg; curCamHead = targetHeading;
                  }
                  const startLat = curMarkerLat, startLng = curMarkerLng;
                  const startHead = curMarkerHead, startCam = curCamHead;
                  const startMs = performance.now();
                  const durMs = 360;
                  if (scooterAnim) cancelAnimationFrame(scooterAnim);

                  let lastUpdTilt = -1;
                  let lastUpdZoom = -1;
                  let lastUpdRefreshMs = 0;
                  function tick(now) {
                    const p = Math.min(1, (now - startMs) / durMs);
                    const e = 1 - Math.pow(1 - p, 2); // smooth ease-out
                    curMarkerLat = startLat + (lat - startLat) * e;
                    curMarkerLng = startLng + (lng - startLng) * e;
                    curMarkerHead = lerpAngle(startHead, targetHdg, e);
                    curCamHead = lerpAngle(startCam, targetHeading, e);

                    const pos = { lat: curMarkerLat, lng: curMarkerLng };
                    scooterMarker.setPosition(pos);
                    const relDeg = (curMarkerHead - curCamHead + 360) % 360;
                    if (Math.abs(relDeg - lastRelDeg) >= 2.0 || p === 1) {
                      lastRelDeg = relDeg;
                      scooterMarker.setIcon({
                        url: riderSvg(relDeg, currentTravelMode),
                        scaledSize: new google.maps.Size(58, 58),
                        anchor: new google.maps.Point(29, 29)
                      });
                    }
                    if (recenter) {
                      const cam = { center: pos };
                      if (Math.abs(((curCamHead - (map.getHeading() || 0) + 540) % 360) - 180) >= 0.25 || p === 1) {
                        cam.heading = curCamHead;
                      }
                      if (tiltDeg !== lastUpdTilt) {
                        cam.tilt = tiltDeg;
                        lastUpdTilt = tiltDeg;
                      }
                      if (navMode) {
                        const targetZoom = 18.2;
                        if (Math.abs(targetZoom - lastUpdZoom) >= 0.05) {
                          cam.zoom = targetZoom;
                          lastUpdZoom = targetZoom;
                        }
                        const projection = map.getProjection();
                        if (projection && offsetFraction) {
                          const center = projection.fromLatLngToPoint(new google.maps.LatLng(pos));
                          if (center) {
                            const rad = Math.PI / 180;
                            const effZoom = map.getZoom() || targetZoom;
                            const offset = map.getDiv().clientHeight * offsetFraction /
                              (Math.pow(2, effZoom) * Math.max(0.5, Math.cos(tiltDeg * rad)));
                            cam.center = projection.fromPointToLatLng(new google.maps.Point(
                              center.x + offset * Math.sin(curCamHead * rad),
                              center.y - offset * Math.cos(curCamHead * rad)
                            ));
                          }
                        }
                      }
                      map.moveCamera(cam);
                      if (p === 1) AccessBridge.onCameraHeading(targetHeading);
                    }
                    if ((p === 1 || now - lastUpdRefreshMs >= 120) && flyoverDeck && typeof flyoverDeck.refreshRider === 'function') {
                      lastUpdRefreshMs = now;
                      flyoverDeck.refreshRider();
                    }
                    if (p < 1) scooterAnim = requestAnimationFrame(tick);
                    else scooterAnim = null;
                  }
                  scooterAnim = requestAnimationFrame(tick);
                };

                window.setCameraHeading = function(deg) {
                  if (!map) return;
                  map.moveCamera({ heading: deg });
                  AccessBridge.onCameraHeading(deg);
                };

                window.focusMyLocation = function(lat, lng, bearing, tiltDeg, zoom, northUp) {
                  if (!map) return;
                  if (scooterAnim) { cancelAnimationFrame(scooterAnim); scooterAnim = null; }
                  pracRafRunning = false;
                  const pos = { lat: lat, lng: lng };
                  curMarkerLat = lat;
                  curMarkerLng = lng;
                  curMarkerHead = bearing || 0;
                  if (scooterMarker) {
                    scooterMarker.setPosition(pos);
                  }
                  const camHeading = northUp ? 0 : (bearing || 0);
                  curCamHead = camHeading;
                  map.moveCamera({ center: pos, zoom: zoom || 17.5, tilt: tiltDeg || 45, heading: camHeading });
                  AccessBridge.onCameraHeading(camHeading);
                };

                let lastPracticeHeadingNotifyMs = 0;
                let lastPracticeProgressSeg = -99;
                let lastPracticeProgressAtMs = 0;
                let lastPracZoom = -1;
                let lastPracTilt = -1;
                let lastPracIconMs = 0;
                let lastPracTickAtMs = 0;
                let pracStartLat = 0, pracStartLng = 0, pracStartHead = 0, pracStartCam = 0;
                let pracTargetLat = 0, pracTargetLng = 0, pracTargetHead = 0, pracTargetCam = 0;
                let pracAnimStartMs = 0, pracAnimDurMs = 95;
                let pracRecenter = false, pracEffTilt = 0;
                let pracRafRunning = false;
                let lastCamMoveLat = -999, lastCamMoveLng = -999, lastCamMoveHead = -999;

                function pracTick(now) {
                  const p = pracAnimDurMs > 0 ? Math.min(1, (now - pracAnimStartMs) / pracAnimDurMs) : 1;
                  curMarkerLat = pracStartLat + (pracTargetLat - pracStartLat) * p;
                  curMarkerLng = pracStartLng + (pracTargetLng - pracStartLng) * p;
                  curMarkerHead = lerpAngle(pracStartHead, pracTargetHead, p);
                  curCamHead = lerpAngle(pracStartCam, pracTargetCam, p);
                  const pos = { lat: curMarkerLat, lng: curMarkerLng };
                  scooterMarker.setPosition(pos);

                  const relDeg = (curMarkerHead - curCamHead + 360) % 360;
                  const iconStep = (pracEffTilt > 0) ? 7.0 : 4.0;
                  if ((Math.abs(((relDeg - lastRelDeg + 540) % 360) - 180) >= iconStep && now - lastPracIconMs >= 90) || (p === 1 && Math.abs(((relDeg - lastRelDeg + 540) % 360) - 180) >= 2.0)) {
                    lastRelDeg = relDeg;
                    lastPracIconMs = now;
                    scooterMarker.setIcon({
                      url: riderSvg(relDeg, currentTravelMode),
                      scaledSize: new google.maps.Size(58, 58),
                      anchor: new google.maps.Point(29, 29)
                    });
                  }

                  if (pracRecenter) {
                    const dLat = Math.abs(curMarkerLat - lastCamMoveLat);
                    const dLng = Math.abs(curMarkerLng - lastCamMoveLng);
                    const dHead = Math.abs(((curCamHead - lastCamMoveHead + 540) % 360) - 180);
                    const tiltChanged = pracEffTilt !== lastPracTilt;
                    const zoomChanged = Math.abs(18.2 - lastPracZoom) >= 0.05;
                    if (dLat > 0.000001 || dLng > 0.000001 || dHead >= 0.35 || tiltChanged || zoomChanged || p === 1) {
                      const cam = { center: pos };
                      if (dHead >= 0.35 || p === 1) {
                        cam.heading = curCamHead;
                        lastCamMoveHead = curCamHead;
                      }
                      if (tiltChanged) {
                        cam.tilt = pracEffTilt;
                        lastPracTilt = pracEffTilt;
                      }
                      if (zoomChanged) {
                        cam.zoom = 18.2;
                        lastPracZoom = 18.2;
                      }
                      lastCamMoveLat = curMarkerLat;
                      lastCamMoveLng = curMarkerLng;
                      map.moveCamera(cam);
                    }
                  }

                  if (now - lastPracticeHeadingNotifyMs >= 300 || p === 1) {
                    lastPracticeHeadingNotifyMs = now;
                    if (pracRecenter) {
                      AccessBridge.onCameraHeading(curCamHead);
                    } else if (flyoverDeck && typeof flyoverDeck.refreshRider === 'function') {
                      flyoverDeck.refreshRider();
                    }
                  }

                  if (p < 1) {
                    scooterAnim = requestAnimationFrame(pracTick);
                  } else {
                    scooterAnim = null;
                    pracRafRunning = false;
                  }
                }

                window.stepPracticeScooter = function(lat, lng, heading, recenter, tiltDeg, northUp, durMs, seg, pLat, pLng) {
                  if (!map || !scooterMarker) return;
                  const targetHdg = heading || 0;
                  const targetCamHead = recenter ? (northUp ? 0 : targetHdg) : (map.getHeading() || 0);
                  const effTilt = tiltDeg || 0;
                  const now = performance.now();

                  if (curMarkerLat === null || curMarkerLng === null || !durMs || durMs <= 0) {
                    if (scooterAnim) { cancelAnimationFrame(scooterAnim); scooterAnim = null; }
                    pracRafRunning = false;
                    lastPracTickAtMs = now;
                    curMarkerLat = lat; curMarkerLng = lng;
                    curMarkerHead = targetHdg; curCamHead = targetCamHead;
                    const pos = { lat: lat, lng: lng };
                    scooterMarker.setPosition(pos);
                    const relDeg = (curMarkerHead - curCamHead + 360) % 360;
                    if (Math.abs(((relDeg - lastRelDeg + 540) % 360) - 180) >= 1.5) {
                      lastRelDeg = relDeg;
                      lastPracIconMs = now;
                      scooterMarker.setIcon({
                        url: riderSvg(relDeg, currentTravelMode),
                        scaledSize: new google.maps.Size(58, 58),
                        anchor: new google.maps.Point(29, 29)
                      });
                    }
                    if (recenter) {
                      lastPracZoom = 18.2;
                      lastPracTilt = effTilt;
                      lastCamMoveLat = lat;
                      lastCamMoveLng = lng;
                      lastCamMoveHead = curCamHead;
                      map.moveCamera({ center: pos, zoom: 18.2, tilt: effTilt, heading: curCamHead });
                    }
                    if (seg < lastPracticeProgressSeg || now - lastPracticeProgressAtMs >= 300 || lastPracticeProgressSeg < 0) {
                      lastPracticeProgressSeg = seg;
                      lastPracticeProgressAtMs = now;
                      window.setRouteProgress(seg, pLat, pLng);
                    }
                    if (flyoverDeck && typeof flyoverDeck.refreshRider === 'function') flyoverDeck.refreshRider();
                    return;
                  }

                  if (seg !== lastPracticeProgressSeg && (seg < lastPracticeProgressSeg || now - lastPracticeProgressAtMs >= 300)) {
                    lastPracticeProgressSeg = seg;
                    lastPracticeProgressAtMs = now;
                    window.setRouteProgress(seg, pLat, pLng);
                  }

                  const dt = lastPracTickAtMs > 0 ? (now - lastPracTickAtMs) : (durMs || 95);
                  lastPracTickAtMs = now;
                  pracStartLat = curMarkerLat;
                  pracStartLng = curMarkerLng;
                  pracStartHead = curMarkerHead;
                  pracStartCam = curCamHead;
                  pracTargetLat = lat;
                  pracTargetLng = lng;
                  pracTargetHead = targetHdg;
                  pracTargetCam = targetCamHead;
                  pracRecenter = !!recenter;
                  pracEffTilt = effTilt;
                  pracAnimStartMs = now;
                  // Adapt tween duration to real incoming tick cadence so speed stays uniform.
                  pracAnimDurMs = Math.max(70, Math.min(240, dt > 25 ? dt : (durMs || 95)));

                  if (!pracRafRunning) {
                    pracRafRunning = true;
                    scooterAnim = requestAnimationFrame(pracTick);
                  }
                };

                let helpMarkers = [];
                let helpLabels = null;

                function layoutHelpLabels(places, width, height) {
                  const intersects = (a, b) => a.x < b.x + b.w && a.x + a.w > b.x &&
                    a.y < b.y + b.h && a.y + a.h > b.y;
                  const reserved = places.map(p => ({x: p.x - 23, y: p.y - 53, w: 46, h: 56}));
                  return places.map(p => {
                    if (p.x < 0 || p.x > width || p.y < 0 || p.y > height + 45) return null;
                    const cy = p.y - 30 - p.h / 2;
                    const candidates = [
                      {x: p.x + 25, y: cy}, {x: p.x - 25 - p.w, y: cy},
                      {x: p.x - p.w / 2, y: p.y - 58 - p.h}, {x: p.x - p.w / 2, y: p.y + 7}
                    ];
                    for (const candidate of candidates) {
                      const box = {...candidate, w: p.w, h: p.h};
                      if (box.x < 5 || box.y < 8 || box.x + box.w > width - 5 || box.y + box.h > height - 8) continue;
                      if (reserved.some(other => intersects(box, other))) continue;
                      reserved.push({x: box.x - 3, y: box.y - 3, w: box.w + 6, h: box.h + 6});
                      return box;
                    }
                    return null;
                  });
                }

                function makeHelpLabels(places) {
                  const overlay = new google.maps.OverlayView();
                  const entries = [];
                  overlay.onAdd = function() {
                    const pane = this.getPanes().overlayMouseTarget;
                    places.forEach(place => {
                      const label = document.createElement('button');
                      label.type = 'button';
                      label.textContent = place.name;
                      label.title = place.name;
                      label.style.cssText = 'position:absolute;visibility:hidden;max-width:156px;' +
                        'overflow:hidden;white-space:nowrap;text-overflow:ellipsis;box-sizing:border-box;' +
                        'padding:4px 8px;border-radius:7px;border:1px solid #738396;background:#172334;' +
                        'color:white;font:600 12px system-ui;line-height:16px;cursor:pointer;';
                      google.maps.OverlayView.preventMapHitsFrom(label);
                      label.addEventListener('click', () => AccessBridge.onHelpPin(place.i));
                      pane.appendChild(label);
                      entries.push({position: new google.maps.LatLng(place.lat, place.lng), label});
                    });
                  };
                  overlay.draw = function() {
                    const projection = this.getProjection();
                    if (!projection) return;
                    const frame = map.getDiv();
                    const positions = entries.map(({position, label}) => {
                      const screen = projection.fromLatLngToContainerPixel(position);
                      const pane = projection.fromLatLngToDivPixel(position);
                      return {x: screen ? screen.x : Infinity, y: screen ? screen.y : Infinity,
                        w: label.offsetWidth, h: label.offsetHeight, pane, label};
                    });
                    layoutHelpLabels(positions, frame.clientWidth, frame.clientHeight).forEach((box, i) => {
                      const entry = positions[i];
                      entry.label.style.visibility = box && entry.pane ? 'visible' : 'hidden';
                      if (!box || !entry.pane) return;
                      entry.label.style.left = (entry.pane.x + box.x - entry.x) + 'px';
                      entry.label.style.top = (entry.pane.y + box.y - entry.y) + 'px';
                    });
                  };
                  overlay.onRemove = function() {
                    entries.forEach(entry => entry.label.remove());
                    entries.length = 0;
                  };
                  overlay.setMap(map);
                  return overlay;
                }

                window.setHelpPins = function(places, iconPath, color, fit) {
                  if (!map) return;
                  helpMarkers.forEach(marker => marker.setMap(null));
                  helpMarkers = [];
                  if (helpLabels) { helpLabels.setMap(null); helpLabels = null; }
                  if (places.length === 0) return;
                  const svg = '<svg xmlns="http://www.w3.org/2000/svg" width="40" height="52" viewBox="0 0 40 52">' +
                    '<path d="M20 50C16 42 2 29 2 20a18 18 0 1 1 36 0c0 9-14 22-18 30Z" fill="' + color +
                    '" stroke="#fff" stroke-width="2"/><circle cx="20" cy="20" r="12" fill="#fff"/>' +
                    '<path transform="translate(11 11) scale(0.75)" d="' + iconPath + '" fill="none" stroke="' + color +
                    '" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round"/></svg>';
                  const icon = {url: 'data:image/svg+xml;charset=UTF-8,' + encodeURIComponent(svg),
                    scaledSize: new google.maps.Size(40, 52), anchor: new google.maps.Point(20, 50)};
                  const bounds = new google.maps.LatLngBounds();
                  places.forEach(place => {
                    const position = {lat: place.lat, lng: place.lng};
                    const pin = newMapPin({map, position, icon, title: place.name, zIndex: 110});
                    pin.addListener('click', () => AccessBridge.onHelpPin(place.i));
                    helpMarkers.push(pin);
                    bounds.extend(position);
                  });
                  helpLabels = makeHelpLabels(places);
                  if (fit && places.length > 1) map.fitBounds(bounds, 64);
                  if (fit && places.length === 1) {
                    map.panTo({lat: places[0].lat, lng: places[0].lng});
                    map.setZoom(17);
                  }
                };

                let flyoverCue = null, flyoverPulse = null, flyoverCueKey = '';
                window.setFlyoverCue = function(cue) {
                  if (!map) return;
                  const key = cue ? [cue.lat, cue.lng, cue.side, cue.label].join('|') : '';
                  if (key === flyoverCueKey) return;
                  flyoverCueKey = key;
                  if (flyoverPulse !== null) { clearInterval(flyoverPulse); flyoverPulse = null; }
                  if (flyoverCue) { flyoverCue.setMap(null); flyoverCue = null; }
                  if (!cue) return;
                  const arrow = cue.side === 'left' ? 'M29 28H13m0 0 7-7m-7 7 7 7' :
                    cue.side === 'right' ? 'M13 28h16m0 0-7-7m7 7-7 7' : 'M21 36V21m0 0-6 6m6-6 6 6';
                  const svg = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 42 48">' +
                    '<path d="M21 46C15 38 2 28 2 21a19 19 0 1 1 38 0c0 7-13 17-19 25Z" fill="#065F58" stroke="#99F6E4" stroke-width="2"/>' +
                    '<path d="M9 17q12-14 24 0 M9 17h24 M12 17v5m18-5v5 '+arrow+'" stroke="white" stroke-width="2.4" fill="none" stroke-linecap="round" stroke-linejoin="round"/></svg>';
                  flyoverCue = newMapPin({map, position:{lat:cue.lat,lng:cue.lng},
                    title:cue.label, zIndex:185, clickable:false, optimized:false,
                    icon:{url:'data:image/svg+xml;charset=UTF-8,'+encodeURIComponent(svg),
                      scaledSize:new google.maps.Size(42,48),anchor:new google.maps.Point(21,46)}});
                  if (!window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
                    let bright = true;
                    flyoverPulse = setInterval(() => {
                      bright = !bright;
                      if (flyoverCue) flyoverCue.setOpacity(bright ? 1 : 0.55);
                    }, 850);
                  }
                };

                window.setSatellite = function(on) {
                  if (map) map.setMapTypeId(on ? 'hybrid' : 'roadmap');
                };

                window.setTilt = function(deg) {
                  if (map) map.setTilt(deg);
                };

                window.setTraffic = function(on) {
                  baseTrafficOn = !!on;
                  if (map && trafficLayer) trafficLayer.setMap(on ? map : null);
                  if (map && lastRoute) {
                    clearActiveLinesOnly();
                    drawActiveLinesOnly(lastRoute, lastSpans);
                  }
                  if (flyoverDeck) flyoverDeck.refreshRider();
                };

                window.setDestOnly = function(lat, lng, label) {
                  if (!map) return;
                  clearRoute();
                  const dest = { lat: lat, lng: lng };
                  destMarker = newMapPin({ position: dest, map: map, title: label });
                  map.panTo(dest);
                };

                let practiceEnabled = false, practiceLine = null, practiceTicks = [], practiceMarkers = [];

                function routeRuler(points) {
                  if (points.length < 2) return [];
                  const ticks = [{position: points[0], metres: 0, bearing: 0}];
                  let total = 0, next = 50;
                  for (let i = 1; i < points.length; i++) {
                    const a = points[i - 1], b = points[i];
                    const radians = Math.PI / 180;
                    const q = Math.sin((b.lat - a.lat) * radians / 2) ** 2 +
                      Math.cos(a.lat * radians) * Math.cos(b.lat * radians) *
                      Math.sin((b.lng - a.lng) * radians / 2) ** 2;
                    const length = 6371000 * 2 * Math.asin(Math.sqrt(Math.min(1, q)));
                    const bearing = Math.atan2((b.lng - a.lng) * Math.cos(a.lat * Math.PI / 180), b.lat - a.lat) * 180 / Math.PI;
                    if (i === 1) ticks[0].bearing = bearing;
                    if (length > 0) while (next <= total + length) {
                      const t = (next - total) / length;
                      ticks.push({position: {lat: a.lat + (b.lat - a.lat) * t, lng: a.lng + (b.lng - a.lng) * t},
                        metres: next, bearing});
                      next += 50;
                    }
                    total += length;
                    if (i === points.length - 1 && total - ticks[ticks.length - 1].metres > 1) {
                      ticks.push({position: b, metres: total, bearing, finish: true});
                    }
                  }
                  return ticks;
                }

                let lastPracticeTicksKey = '';
                function drawPracticeTicks() {
                  if (!practiceEnabled || !map) return;
                  const bounds = map.getBounds(), zoom = map.getZoom() || 0;
                  if (!bounds) return;
                  const interval = zoom >= 15 ? 500 : 1000;
                  const visible = practiceTicks.filter(tick => bounds.contains(tick.position) &&
                    (tick.finish || tick.metres % interval === 0));
                  const stride = Math.max(1, Math.ceil(visible.length / 24));
                  const shown = [];
                  visible.forEach((tick, i) => {
                    if (i % stride === 0 || tick.finish) shown.push(tick);
                  });
                  const key = interval + '|' + shown.map(t => t.metres).join(',');
                  if (key === lastPracticeTicksKey && practiceMarkers.length === shown.length) return;
                  lastPracticeTicksKey = key;
                  practiceMarkers.forEach(marker => marker.setMap(null));
                  practiceMarkers = [];
                  shown.forEach((tick) => {
                    const text = tick.metres >= 1000
                      ? (Math.round(tick.metres / 100) / 10) + ' km'
                      : Math.round(tick.metres) + ' m';
                    const marker = newMapPin({map, position: tick.position, title: text,
                      zIndex: 190, optimized: true,
                      label: {text, color: '#FFFFFF', fontSize: '11px', fontWeight: '700',
                        className: 'practice-tick-label'},
                      icon: {path: 'M -6,0 L 6,0',
                        rotation: tick.bearing, strokeWeight: 2.5,
                        strokeColor: '#D4FBEF', strokeOpacity: 0.9, labelOrigin: new google.maps.Point(0, -13)}});
                    marker.addListener('click', () => AccessBridge.onPracticeTick(tick.metres));
                    practiceMarkers.push(marker);
                  });
                }

                window.setPracticeMode = function(enabled, fit) {
                  const changed = practiceEnabled !== enabled;
                  practiceEnabled = enabled;
                  if (changed && lastRoute && lastRoute.length >= 2) {
                    drawRouteLines(lastRoute, lastSpans, lastAlts, lastActiveLabel);
                  }
                  if (flyoverDeck && typeof flyoverDeck.refreshRider === 'function') flyoverDeck.refreshRider();
                  if (practiceLine) { practiceLine.setMap(null); practiceLine = null; }
                  practiceMarkers.forEach(marker => marker.setMap(null));
                  practiceMarkers = [];
                  lastPracticeTicksKey = '';
                  practiceTicks = [];
                  if (!enabled || !map || !lastRoute || lastRoute.length < 2) return;
                  const route = lastRoute;
                  practiceTicks = routeRuler(route);
                  practiceLine = new google.maps.Polyline({path: route, map, clickable: true, geodesic: true,
                    strokeColor: '#FFFFFF', strokeOpacity: 0.01, strokeWeight: 32, zIndex: 160});
                  practiceLine.addListener('click', e => {
                    if (e.latLng) AccessBridge.onPracticeTap(e.latLng.lat(), e.latLng.lng());
                  });
                  if (fit) {
                    const bounds = new google.maps.LatLngBounds();
                    route.forEach(p => bounds.extend(p));
                    map.fitBounds(bounds, {top: 210, bottom: 50, left: 42, right: 42});
                  }
                  drawPracticeTicks();
                };

                window.setRoute = function(points, spans, alts, fuels, dLat, dLng, label, fitCamera, progSeg, progLat, progLng, activeLabel, routeVehicles, routeTrafficKnown, replayGaps) {
                  if (!map) return;
                  clearRoute();
                  replayGapKinds = new Map((Array.isArray(replayGaps) ? replayGaps : []).map(g => [g.i,g.kind]));
                  progressSegIdx = (typeof progSeg === 'number') ? progSeg : -1;
                  progressPt = (progLat != null && progLng != null) ? { lat: progLat, lng: progLng } : null;
                  const dest = { lat: dLat, lng: dLng };
                  destMarker = newMapPin({ position: dest, map: map, title: label });
                  lastRoute = points;
                  lastSpans = spans || [];
                  lastRouteVehicles = !!routeVehicles;
                  lastRouteTrafficKnown = !!routeTrafficKnown;
                  lastAlts = alts || [];
                  lastActiveLabel = activeLabel || null;
                  lastBikeSpans = [];
                  drawRouteLines(points, lastSpans, lastAlts, lastActiveLabel);
                  window.setFuelMarkers(fuels || []);
                  if (practiceEnabled) window.setPracticeMode(true, false);
                  if (fitCamera !== false) {
                    const bounds = new google.maps.LatLngBounds();
                    points.forEach(p => bounds.extend(p));
                    bounds.extend(dest);
                    map.fitBounds(bounds, { top: 90, bottom: 170, left: 40, right: 60 });
                    // Markers are already retained and repositioned by setFuelMarkers.
                  }
                };

                window.clearRoutePreview = function() {
                  replayGapKinds = null;
                  lastRoute = null;
                  lastSpans = [];
                  lastAlts = [];
                  lastActiveLabel = null;
                  lastBikeSpans = [];
                  lastRoadLevels = [];
                  if (flyoverDeck) flyoverDeck.refreshRider();
                  window.setFlyoverCue(null);
                  progressSegIdx = -1;
                  progressPt = null;
                  clearRouteLinesOnly();
                };

                window.clearRoute = function() {
                  replayGapKinds = null;
                  lastRoute = null;
                  lastSpans = [];
                  lastAlts = [];
                  lastActiveLabel = null;
                  lastBikeSpans = [];
                  lastRoadLevels = [];
                  if (flyoverDeck) flyoverDeck.refreshRider();
                  window.setFlyoverCue(null);
                  progressSegIdx = -1;
                  progressPt = null;
                  if (destMarker) { destMarker.setMap(null); destMarker = null; }
                  clearRouteLinesOnly();
                };
              </script>
              <script async src="https://maps.googleapis.com/maps/api/js?key=$safeKey&v=weekly&loading=async&language=en&region=IN&libraries=maps,core,places&callback=initMap"></script>
            </body>
            </html>
        """.trimIndent()
    }

    /** Circular Google-Maps-style compass button with rotating red North needle + N label. */
    private inner class CompassButtonView(
        context: Context,
        private val dpFn: (Int) -> Int,
    ) : View(context) {
        private var headingDeg = 0f
        private var northUp = false
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val northPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFEF4444.toInt()
            style = Paint.Style.FILL
        }
        private val southPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF94A3B8.toInt()
            style = Paint.Style.FILL
        }
        private val nTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFEF4444.toInt()
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        private val needlePath = Path()

        fun setHeading(deg: Float, isNorthUp: Boolean) {
            val norm = normalizeHeadingDeg(deg)
            if (abs(norm - headingDeg) < 0.5f && northUp == isNorthUp) return
            headingDeg = norm
            northUp = isNorthUp
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val radius = (minOf(width, height) * 0.5f) - dpFn(1).toFloat()
            bgPaint.color = withAlpha(Palette.SHEET, 0xF2)
            strokePaint.color = if (northUp) Palette.ACCENT_MID else Palette.BORDER
            strokePaint.strokeWidth = dpFn(1).toFloat()
            canvas.drawCircle(cx, cy, radius, bgPaint)
            canvas.drawCircle(cx, cy, radius, strokePaint)

            canvas.save()
            canvas.rotate(-headingDeg, cx, cy)

            val outerTip = dpFn(16).toFloat()
            val innerBase = dpFn(5).toFloat()
            val halfW = dpFn(4).toFloat()

            // Red North needle pointing up toward rim
            needlePath.reset()
            needlePath.moveTo(cx, cy - outerTip)
            needlePath.lineTo(cx - halfW, cy - innerBase)
            needlePath.lineTo(cx + halfW, cy - innerBase)
            needlePath.close()
            canvas.drawPath(needlePath, northPaint)

            // Muted South needle pointing down
            needlePath.reset()
            needlePath.moveTo(cx, cy + outerTip - dpFn(1))
            needlePath.lineTo(cx - halfW, cy + innerBase)
            needlePath.lineTo(cx + halfW, cy + innerBase)
            needlePath.close()
            canvas.drawPath(needlePath, southPaint)

            // Crisp centered N label
            nTextPaint.textSize = dpFn(10).toFloat()
            val fm = nTextPaint.fontMetrics
            val textY = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText("N", cx, textY, nTextPaint)

            canvas.restore()
        }
    }

    /** Circular Google-Maps-style stacked diamond layers button for toggling Satellite view. */
    private inner class LayersButtonView(
        context: Context,
        private val dpFn: (Int) -> Int,
    ) : View(context) {
        private var active = false
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        fun setActive(on: Boolean) {
            if (active == on) return
            active = on
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val radius = (minOf(width, height) * 0.5f) - dpFn(1).toFloat()
            bgPaint.color = if (active) withAlpha(Palette.ACCENT, 0xEC) else withAlpha(Palette.SHEET, 0xF2)
            strokePaint.color = if (active) Palette.ACCENT_MID else Palette.BORDER
            strokePaint.strokeWidth = dpFn(1).toFloat()
            canvas.drawCircle(cx, cy, radius, bgPaint)
            canvas.drawCircle(cx, cy, radius, strokePaint)

            iconPaint.color = if (active) Palette.ON_ACCENT else Palette.TEXT
            iconPaint.strokeWidth = dpFn(2).toFloat()
            val w = dpFn(9).toFloat()
            val h = dpFn(5).toFloat()
            val topCy = cy - dpFn(3).toFloat()

            // Top diamond
            path.reset()
            path.moveTo(cx, topCy - h)
            path.lineTo(cx + w, topCy)
            path.lineTo(cx, topCy + h)
            path.lineTo(cx - w, topCy)
            path.close()
            canvas.drawPath(path, iconPaint)

            // Bottom stacked chevron
            val botOff = dpFn(5).toFloat()
            path.reset()
            path.moveTo(cx - w, topCy + botOff)
            path.lineTo(cx, topCy + h + botOff)
            path.lineTo(cx + w, topCy + botOff)
            canvas.drawPath(path, iconPaint)
        }
    }

    /** Circular Google-Maps-style My Location (GPS crosshair target) button. */
    private inner class LocateMeButtonView(
        context: Context,
        private val dpFn: (Int) -> Int,
    ) : View(context) {
        private var active = true
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        fun setActive(on: Boolean) {
            if (active == on) return
            active = on
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val radius = (minOf(width, height) * 0.5f) - dpFn(1).toFloat()
            bgPaint.color = withAlpha(Palette.SHEET, 0xF2)
            strokePaint.color = if (active) Palette.ACCENT_MID else Palette.BORDER
            strokePaint.strokeWidth = dpFn(1).toFloat()
            canvas.drawCircle(cx, cy, radius, bgPaint)
            canvas.drawCircle(cx, cy, radius, strokePaint)

            val fg = if (active) Palette.ACCENT_SOFT else Palette.TEXT
            ringPaint.color = fg
            ringPaint.strokeWidth = dpFn(2).toFloat()
            val targetR = dpFn(6).toFloat()
            canvas.drawCircle(cx, cy, targetR, ringPaint)
            val tickInner = dpFn(6).toFloat()
            val tickOuter = dpFn(10).toFloat()
            canvas.drawLine(cx, cy - tickOuter, cx, cy - tickInner, ringPaint)
            canvas.drawLine(cx, cy + tickInner, cx, cy + tickOuter, ringPaint)
            canvas.drawLine(cx - tickOuter, cy, cx - tickInner, cy, ringPaint)
            canvas.drawLine(cx + tickInner, cy, cx + tickOuter, cy, ringPaint)

            dotPaint.color = fg
            canvas.drawCircle(cx, cy, dpFn(2).toFloat() + dpFn(1) * 0.4f, dotPaint)
        }
    }

    /** Smooth finger-tracking bottom sheet matching YT Music sheet physics. */
    private class SheetContainerLayout(
        context: Context,
        private val isExpanded: () -> Boolean,
        private val onSetExpanded: (Boolean) -> Unit,
    ) : LinearLayout(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var downRawX = 0f
        private var downRawY = 0f
        private var lastRawY = 0f
        private var dragOffsetY = 0f
        private var dragging = false
        private var tracker: VelocityTracker? = null

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    animate().cancel()
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    lastRawY = ev.rawY
                    dragOffsetY = 0f
                    dragging = false
                    tracker?.recycle()
                    tracker = VelocityTracker.obtain().apply { addMovement(ev) }
                }
                MotionEvent.ACTION_MOVE -> {
                    tracker?.addMovement(ev)
                    val dx = abs(ev.rawX - downRawX)
                    val dy = ev.rawY - downRawY
                    if (abs(dy) > touchSlop && abs(dy) > dx * 1.15f) {
                        val validDir = (isExpanded() && dy > 0f) || (!isExpanded() && dy < 0f)
                        if (validDir) {
                            dragging = true
                            lastRawY = ev.rawY
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    tracker?.recycle()
                    tracker = null
                }
            }
            return false
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (tracker == null) tracker = VelocityTracker.obtain()
            tracker?.addMovement(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    animate().cancel()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawY = event.rawY
                    dragOffsetY = translationY
                    dragging = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val stepY = event.rawY - lastRawY
                    lastRawY = event.rawY
                    if (!dragging && abs(event.rawY - downRawY) > touchSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        if (isExpanded()) {
                            val maxDown = maxOf(height.toFloat() * 0.45f, 160f)
                            dragOffsetY = (dragOffsetY + stepY).coerceIn(0f, maxDown)
                            translationY = dragOffsetY
                        } else {
                            dragOffsetY = (dragOffsetY + stepY).coerceIn(-160f, 0f)
                            translationY = dragOffsetY
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val v = tracker?.let {
                        it.computeCurrentVelocity(1000)
                        it.yVelocity
                    } ?: 0f
                    tracker?.recycle()
                    tracker = null
                    val wasDragging = dragging
                    dragging = false
                    if (wasDragging) {
                        if (isExpanded()) {
                            val threshold = maxOf(68f, height * 0.16f)
                            if (dragOffsetY > threshold || v > 700f) {
                                onSetExpanded(false)
                            } else {
                                animate().translationY(0f).setDuration(170L).setInterpolator(DecelerateInterpolator()).start()
                            }
                        } else {
                            if (dragOffsetY < -48f || v < -700f) {
                                onSetExpanded(true)
                            } else {
                                animate().translationY(0f).setDuration(170L).setInterpolator(DecelerateInterpolator()).start()
                            }
                        }
                    } else {
                        animate().translationY(0f).setDuration(150L).setInterpolator(DecelerateInterpolator()).start()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    private fun showRidingViewOptionsDialog() {
        val items = arrayOf(
            "Bottom sheet & trip details",
            "Side map controls (Layers / 3D / Voice)",
            "Music bar",
            "Traffic & route alerts / banners",
            "Remember my choice for quicker next time",
        )
        val checked = booleanArrayOf(
            prefs.ridingHideSheet,
            prefs.ridingHideSideControls,
            prefs.ridingHideMusic,
            prefs.ridingHideBanners,
            prefs.ridingRememberChoice,
        )
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Riding View · What to hide?")
            .setMultiChoiceItems(items, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("Start Ride Mode") { _, _ ->
                prefs.ridingHideSheet = checked[0]
                prefs.ridingHideSideControls = checked[1]
                prefs.ridingHideMusic = checked[2]
                prefs.ridingHideBanners = checked[3]
                prefs.ridingRememberChoice = checked[4]
                prefs.ridingView = true
                host.toast(if (checked[4]) "Riding view on · choices remembered" else "Riding view on")
                refresh3dHud()
                syncBottomChrome()
            }
            .setNeutralButton("Reset Choices") { _, _ ->
                prefs.ridingHideSheet = true
                prefs.ridingHideSideControls = true
                prefs.ridingHideMusic = true
                prefs.ridingHideBanners = true
                prefs.ridingRememberChoice = false
                host.toast("Riding view choices reset")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateTrafficFreshnessPill() {
        val show = (navActive || externalNavSnap != null) && practiceRide == null
        if (!show) {
            trafficFreshnessPill.visibility = View.GONE
            return
        }
        val nowMs = System.currentTimeMillis()
        val netOk = !offlineMode && OfflineRouteCache.isNetworkAvailable(host)
        val fix = lastReliableFix
        val gpsAgeMs = if (fix != null) (nowMs - fix.atMs).coerceAtLeast(0L) else Long.MAX_VALUE
        val signal = OfflineNavFallback.evaluateSignal(netOk, gpsAgeMs, fix?.accuracyM)
        val freshness = OfflineNavFallback.computeTrafficFreshness(lastTrafficUpdatedMs, nowMs)
        val fixAgeSec = fix?.let { ((nowMs - it.atMs).coerceAtLeast(0L) / 1000L) }
        trafficFreshnessPill.text = OfflineNavFallback.buildStatusText(signal, freshness, fixAgeSec)
        trafficFreshnessPill.setTextColor(
            when (signal) {
                com.mayureshraval.accessnav.nav.SignalQuality.OFFLINE -> Palette.WARN
                com.mayureshraval.accessnav.nav.SignalQuality.WEAK -> 0xFFFFE08A.toInt()
                com.mayureshraval.accessnav.nav.SignalQuality.ONLINE -> if (freshness.stale) Palette.MUTED else Palette.OK
            },
        )
        trafficFreshnessPill.visibility = View.VISIBLE
    }

    private fun cacheActiveRouteForOffline() {
        if (routeOptions.getOrNull(selectedRouteIndex)?.osm != true) return
        val dest = destPos ?: return
        val pts = activeRoutePoints
        if (pts.size < 2) return
        val snapshot = CachedRouteSnapshot(
            destinationName = destLabel ?: "Destination",
            destLat = dest.latitude,
            destLng = dest.longitude,
            points = pts.map { it.latitude to it.longitude },
            steps = routeSteps.map { s ->
                CachedTurnStep(
                    instruction = s.instruction,
                    maneuver = s.maneuver,
                    lat = s.start.latitude,
                    lng = s.start.longitude,
                    distanceMeters = s.distanceMeters,
                )
            },
            savedAtMs = System.currentTimeMillis(),
            trafficUpdatedAtMs = lastTrafficUpdatedMs,
        )
        OfflineRouteCache.saveRoute(host, snapshot)
    }

    private fun showSaveEntranceDialog() {
        val pt = rawGpsPos ?: currentPos ?: destPos ?: lastReliableFix?.let { GeoPoint(it.lat, it.lng) }
        if (pt == null) {
            host.toast("No position available yet to save an entrance")
            return
        }
        val types = EntranceType.entries
        val labels = types.map { it.label }.toTypedArray()
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Save entrance here")
            .setItems(labels) { _, idx ->
                val type = types[idx]
                val box = android.widget.EditText(host).apply {
                    hint = "Destination name (e.g. Office, Mall)"
                    setText(destLabel.orEmpty())
                }
                ThemeDialogBuilder(host, host.dialogTheme)
                    .setTitle("Save ${type.label}")
                    .setView(box)
                    .setPositiveButton("Save") { _, _ ->
                        val destName = box.text?.toString()?.trim().takeIf { !it.isNullOrBlank() }
                            ?: destLabel
                            ?: "Saved place"
                        val entry = SavedEntrances.newEntry(
                            destinationName = destName,
                            entranceLabel = type.label,
                            type = type,
                            lat = pt.latitude,
                            lng = pt.longitude,
                        )
                        SavedEntranceStore.save(host, entry)
                        host.toast("Saved ${entry.displayTitle} for $destName")
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showMarkParkedDialog() {
        val box = android.widget.EditText(host).apply {
            hint = "Spot note (e.g. Basement B2, Gate 3)"
            setText(destLabel.orEmpty())
        }
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Mark parked here")
            .setMessage("Saves your last reliable location even if GPS drops out in a basement.")
            .setView(box)
            .setPositiveButton("Mark Parked") { _, _ ->
                val fallback = rawGpsPos ?: currentPos ?: lastReliableFix?.let { GeoPoint(it.lat, it.lng) }
                val note = box.text?.toString()?.trim().takeIf { !it.isNullOrBlank() }
                val saved = Parking.markParkedNow(host, note, fallback?.latitude, fallback?.longitude)
                if (saved != null) {
                    host.toast("Parked saved${saved.place?.let { " · $it" }.orEmpty()}")
                } else {
                    host.toast("Could not save parked location yet")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun maybePromptSavedEntrance(target: GeoPoint, label: String) {
        if (navActive) return
        val matches = SavedEntranceStore.findMatches(host, label, target.latitude, target.longitude)
            .filter { distanceMeters(target, GeoPoint(it.lat, it.lng)) > 15.0 }
        val first = matches.firstOrNull() ?: return
        ThemeDialogBuilder(host, host.dialogTheme)
            .setTitle("Saved entrance found")
            .setMessage("Route straight to ${first.displayTitle} for $label?")
            .setPositiveButton("Use Entrance") { _, _ ->
                setDestination(
                    GeoPoint(first.lat, first.lng),
                    "$label · ${first.displayTitle}",
                    keepNavState = false,
                    startNavOnReady = false,
                )
            }
            .setNegativeButton("Keep Destination", null)
            .show()
    }

    companion object {
        /** A saved navigation session older than this (since the app last ran it) is dropped, not resumed. */
        private const val NAV_RESUME_WINDOW_MS = 15 * 60_000L

        internal fun formatDist(m: Double): String =
            if (m < 1000) "${(m / 10).toInt() * 10} m" else String.format(Locale.US, "%.1f km", m / 1000.0)

        internal fun formatNavigationDuration(seconds: Int): String =
            com.mayureshraval.accessnav.trips.TripFormat.duration(seconds.toLong().coerceAtLeast(60))

        internal fun formatCompactEtaLine(
            durationSeconds: Int?,
            distanceMeters: Double?,
            etaClock: String?,
        ): String? {
            val parts = ArrayList<String>(3)
            if (durationSeconds != null && durationSeconds > 0) {
                parts += RouteNavigator.formatDuration(durationSeconds)
            }
            if (distanceMeters != null && distanceMeters >= 0.0) {
                parts += formatDist(distanceMeters)
            }
            if (!etaClock.isNullOrBlank()) {
                parts += "ETA $etaClock"
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
        }

        internal fun normalizeHeadingDeg(deg: Float): Float {
            if (deg.isNaN() || deg.isInfinite()) return 0f
            return ((deg % 360f) + 360f) % 360f
        }

        internal fun voiceModeShortIcon(mode: Int): String = when (mode) {
            Prefs.VOICE_MUTE -> "🔇"
            Prefs.VOICE_ALERTS -> "🔔"
            Prefs.VOICE_CONCISE -> "✂"
            else -> "🔊"
        }

        internal fun travelModeIcon(mode: Int): String = when (mode) {
            Prefs.TRAVEL_CAR -> "🚗"
            Prefs.TRAVEL_WALK -> "🚶"
            else -> "🏍"
        }

        internal fun travelModeShortLabel(mode: Int): String = when (mode) {
            Prefs.TRAVEL_CAR -> "Car"
            Prefs.TRAVEL_WALK -> "Walk"
            else -> "2-Wheeler"
        }

        internal fun travelModeBadge(mode: Int): String = when (mode) {
            Prefs.TRAVEL_CAR -> "CAR"
            Prefs.TRAVEL_WALK -> "WALK"
            else -> "2W"
        }

        internal fun travelModeGmapsQueryParam(mode: Int): String = when (mode) {
            Prefs.TRAVEL_CAR -> "driving"
            Prefs.TRAVEL_WALK -> "walking"
            else -> "two-wheeler"
        }

        internal fun buildExternalMapsUrl(
            dest: GeoPoint?,
            label: String?,
            placeId: String?,
            queryText: String?,
            travelMode: Int,
        ): String {
            val modeParam = travelModeGmapsQueryParam(travelMode)
            val pid = placeId?.trim()?.takeIf { it.isNotEmpty() }
            val nameQuery = queryText?.trim()?.takeIf { it.isNotEmpty() }
                ?: label?.trim()?.takeIf {
                    it.isNotEmpty() &&
                        !it.equals("Pinned Destination", ignoreCase = true) &&
                        !it.startsWith("Toward ", ignoreCase = true) &&
                        !it.startsWith("🅿️")
                }
            return when {
                dest != null && pid != null -> {
                    val destParam = URLEncoder.encode(nameQuery ?: "${dest.latitude},${dest.longitude}", "UTF-8")
                    val pidParam = URLEncoder.encode(pid, "UTF-8")
                    "https://www.google.com/maps/dir/?api=1&destination=$destParam&destination_place_id=$pidParam&travelmode=$modeParam&dir_action=navigate"
                }
                nameQuery != null -> {
                    val destParam = URLEncoder.encode(nameQuery, "UTF-8")
                    "https://www.google.com/maps/dir/?api=1&destination=$destParam&travelmode=$modeParam&dir_action=navigate"
                }
                dest != null -> {
                    "https://www.google.com/maps/dir/?api=1&destination=${dest.latitude},${dest.longitude}&travelmode=$modeParam&dir_action=navigate"
                }
                else -> {
                    "https://www.google.com/maps/dir/?api=1&travelmode=$modeParam"
                }
            }
        }

        internal fun travelModeSpeedKmh(mode: Int): Double = when (mode) {
            Prefs.TRAVEL_CAR -> 34.0
            Prefs.TRAVEL_WALK -> 5.0
            else -> 28.0
        }

        internal fun formatRecommendationEta(
            distanceMeters: Int?,
            travelMode: Int,
            is24Hour: Boolean,
            now: LocalTime = LocalTime.now(),
        ): String? {
            if (distanceMeters == null || distanceMeters <= 0) return null
            val kmh = travelModeSpeedKmh(travelMode)
            val estSecs = ((distanceMeters / 1000.0) / kmh * 3600.0).toInt().coerceAtLeast(60)
            val clockFmt = DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm a", Locale.US)
            val etaClock = now.plusSeconds(estSecs.toLong()).format(clockFmt)
            return "~${RouteNavigator.formatDuration(estSecs)} · ${formatDist(distanceMeters.toDouble())} · ETA $etaClock"
        }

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
