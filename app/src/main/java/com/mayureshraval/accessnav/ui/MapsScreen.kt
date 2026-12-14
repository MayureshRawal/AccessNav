package com.mayureshraval.accessnav.ui

import android.Manifest
import android.annotation.SuppressLint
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
import com.mayureshraval.accessnav.service.DashService
import com.mayureshraval.accessnav.trips.Parking
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Native 3D Google Maps SDK tab hosted directly inside [MainActivity]:
 * raised 3D buildings, live GPS scooter puck, search/long-press destination,
 * Google Routes API two-wheeler route polyline, and Swiggy/Zomato style
 * live ETA & speed HUD, plus 1-tap handoff to Google Maps Dash Nav.
 */
class MapsScreen(host: MainActivity) : Screen(host) {

    private val hasApiKey = BuildConfig.MAPS_API_KEY.isNotBlank()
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

    // HUD views
    private val searchInput: EditText
    private val goBtn: TextView
    private val permissionBanner: LinearLayout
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
        tiltBtn = pill("3D") { toggle3d() }
        trafficBtn = pill("Traffic") { toggleTraffic() }
        followBtn = pill("Follow") { centerOnScooter() }

        val controlsCol = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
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

        if (!hasApiKey) {
            view = buildMissingKeyView()
        } else {
            val mv = try {
                MapsInitializer.initialize(host.applicationContext)
                MapView(host).apply {
                    onCreate(null)
                    mapStarted = true
                }
            } catch (e: Exception) {
                null
            }
            if (mv == null) {
                view = buildMissingKeyView()
            } else {
                mapView = mv
                mv.getMapAsync { map -> setupMap(map) }
                val root = FrameLayout(ui.ctx)
                root.addView(mv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                val topStack = LinearLayout(ui.ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(ui.dp(12), ui.dp(12), ui.dp(12), 0)
                    addView(searchBar)
                    addView(permissionBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = ui.dp(8)
                    })
                }
                root.addView(topStack, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
                root.addView(controlsCol, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    marginEnd = ui.dp(12)
                })
                root.addView(riderCard, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
                    setMargins(ui.dp(12), 0, ui.dp(12), ui.dp(12))
                })
                view = root
            }
        }
    }

    private fun buildMissingKeyView(): View {
        val card = ui.card(
            ui.text("Google Maps 3D Setup Required", 18f, Palette.TEXT, Ui.Weight.BOLD),
            ui.text(
                "This APK was built without a MAPS_API_KEY secret.\n\n" +
                    "Add your Google Cloud Maps API key (Maps SDK for Android + Routes API enabled) as the MAPS_API_KEY repository secret in GitHub Settings → Secrets → Actions, then build a new release.",
                13f,
                Palette.TEXT_SOFT,
            ),
            ui.button("Open Native Google Maps", Ui.Btn.PRIMARY, 48) { host.launchExternalGoogleMaps() },
            gapDp = 12,
            padDp = 18,
        )
        return host.page(ui.text("Google Maps", 24f, Palette.TEXT, Ui.Weight.BOLD), card)
    }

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

    override fun onShow() {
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
        refreshHud()
    }

    override fun onHide() {
        stopLocationUpdates()
        val mv = mapView ?: return
        if (mapStarted) {
            mv.onPause()
            mv.onStop()
        }
    }

    fun onDestroyMap() {
        stopLocationUpdates()
        mapView?.onDestroy()
        mapView = null
        mapStarted = false
        googleMap = null
    }

    fun clearRouteIfOpen(): Boolean {
        if (destPos != null) {
            clearRoute()
            return true
        }
        return false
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
        updateScooterMarker(animate = followScooter)
        refreshHud()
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
        refreshHud()
        Thread {
            val resolved = geocodeDestination(query)
            host.runOnUiThread {
                if (gen != searchGen) return@runOnUiThread
                if (resolved == null) {
                    routeStatusNote = null
                    refreshHud()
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
            refreshHud()
            return
        }
        followScooter = false
        updateControlPills()
        refreshHud()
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
                    // Fallback straight line + estimate if Routes API isn't enabled yet or offline.
                    val direct = listOf(origin, target)
                    val meters = distanceMeters(origin, target).toInt()
                    routeDistanceM = meters
                    routeDurationSec = ((meters / 1000.0) / 28.0 * 3600.0).toInt().coerceAtLeast(60)
                    routeStatusNote = "Direct estimate (enable Routes API for turn path)"
                    drawRoute(direct)
                    fitRoute(origin, target, direct)
                }
                refreshHud()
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
        refreshHud()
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

    private fun refreshHud() {
        val liveSpeed = DashService.liveBike?.speedKmh ?: currentSpeedKmh
        speedChip.text = "$liveSpeed km/h"
        val dest = destPos
        val note = routeStatusNote
        clearBtn.visibility = if (dest != null) View.VISIBLE else View.GONE
        if (dest == null) {
            badgeText.text = if (DashService.liveBike != null) "CONNECTED · LIVE 3D" else "ACCESS 125 · LIVE 3D"
            etaTitle.text = note ?: Parking.get(host)?.place?.let { "Near $it" } ?: "Ready to ride"
            metaText.text = currentPos?.let {
                "GPS ${String.format(Locale.US, "%.4f, %.4f", it.latitude, it.longitude)} · Long-press map or search destination"
            } ?: "Waiting for GPS fix · Long-press map or search destination"
            dashNavBtn.text = "Dash Nav"
            return
        }
        badgeText.text = if (note == null) "2-WHEELER ROUTE" else "ROUTE"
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
