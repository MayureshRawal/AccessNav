package com.mayureshraval.accessnav.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.mayureshraval.accessnav.nav.OfflineMapTiles
import com.mayureshraval.accessnav.nav.OfflineStreetMaps
import com.mayureshraval.accessnav.nav.OfflineRouteCache
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dedicated Offline Maps manager activity.
 *
 * - Live Online / Offline network checker.
 * - Downloads OpenStreetMap road geometry or satellite imagery for Offline map mode.
 * - Manages the cached offline route snapshot and provides a shortcut to
 *   Google Maps offline areas.
 */
class OfflineMapsActivity : Activity() {
    companion object {
        const val EXTRA_LAT = "lat"
        const val EXTRA_LNG = "lng"
        const val EXTRA_LABEL = "label"
        const val EXTRA_OPEN_MAP = "show_downloaded_map"
    }

    private lateinit var ui: Ui
    private lateinit var netBadge: TextView
    private lateinit var netSub: TextView
    private lateinit var storageSummary: TextView
    private lateinit var progressWrap: LinearLayout
    private lateinit var progressLabel: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var savedList: LinearLayout

    private var anchorLat = Double.NaN
    private var anchorLng = Double.NaN
    private var anchorLabel = "Current area"
    private var downloading = false

    private var cm: ConnectivityManager? = null
    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            runOnUiThread { updateNetworkStatus(true) }
        }

        override fun onLost(network: Network) {
            runOnUiThread { updateNetworkStatus(OfflineRouteCache.isNetworkAvailable(this@OfflineMapsActivity)) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)

        val parked = com.mayureshraval.accessnav.trips.Parking.get(this)
        anchorLat = intent.getDoubleExtra(EXTRA_LAT, Double.NaN).takeIf { it in -90.0..90.0 } ?: parked?.lat ?: Double.NaN
        anchorLng = intent.getDoubleExtra(EXTRA_LNG, Double.NaN).takeIf { it in -180.0..180.0 } ?: parked?.lng ?: Double.NaN
        anchorLabel = intent.getStringExtra(EXTRA_LABEL)?.takeIf { it.isNotBlank() } ?: parked?.place ?: "Current area"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BG)
            fitsSystemWindows = true
        }

        // Top header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(16), ui.dp(18), ui.dp(16), ui.dp(12))
            addView(
                ui.text("←", 22f, Palette.TEXT, Ui.Weight.BOLD).apply {
                    setPadding(ui.dp(4), ui.dp(4), ui.dp(14), ui.dp(4))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { finish() }
                },
            )
            addView(
                ui.vstack(
                    2,
                    ui.text("Offline Maps", 20f, Palette.TEXT, Ui.Weight.BOLD),
                    ui.text(if (anchorLat.isFinite() && anchorLng.isFinite())
                    String.format(Locale.US, "%s · %.4f, %.4f", anchorLabel, anchorLat, anchorLng)
                    else "Choose a location in Maps to download an area", 11.5f, Palette.MUTED),
                ),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        root.addView(header)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(28))
        }

        // Network status card
        netBadge = ui.text("Checking…", 12f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
        }
        netSub = ui.text("Checking internet connection…", 12.5f, Palette.TEXT_SOFT)
        val netCard = ui.card(
            ui.hstack(
                10,
                ui.vstack(4, ui.text("Internet Status", 14f, Palette.TEXT, Ui.Weight.BOLD), netSub).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
                netBadge,
            ),
            ui.button("Check Connection", Ui.Btn.SECONDARY, 40) {
                val online = OfflineRouteCache.isNetworkAvailable(this)
                updateNetworkStatus(online)
                Toast.makeText(this, if (online) "Online · Ready to download maps" else "Offline · Using saved cache", Toast.LENGTH_SHORT).show()
            },
        )
        body.addView(netCard, marginBottom(12))

        // Storage summary card
        storageSummary = ui.text("Calculating…", 13f, Palette.TEXT_SOFT)
        body.addView(
            ui.card(
                ui.text("Offline Storage", 14f, Palette.TEXT, Ui.Weight.BOLD),
                storageSummary,
            ),
            marginBottom(12),
        )

        // Download progress bar (hidden until downloading)
        progressLabel = ui.text("Downloading…", 12.5f, Palette.TEXT, Ui.Weight.BOLD)
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        progressWrap = ui.card(progressLabel, progressBar).apply { visibility = View.GONE }
        body.addView(progressWrap, marginBottom(12))

        body.addView(
            ui.card(
                ui.text("Download street map", 14.5f, Palette.TEXT, Ui.Weight.BOLD),
                ui.text("Save OpenStreetMap road geometry and street names for AccessNav Offline map.", 12f, Palette.MUTED),
                ui.button("Download a 2 km area", Ui.Btn.PRIMARY, 46) { confirmStreetDownload(2.0) },
                ui.button("Download a 5 km area", Ui.Btn.SECONDARY, 46) { confirmStreetDownload(5.0) },
                ui.button("Download around the saved route", Ui.Btn.SECONDARY, 46) { startSavedRouteDownload() },
                ui.button("Download Satellite Imagery (5 km)", Ui.Btn.SECONDARY, 46) { downloadSatellite() },
            ),
            marginBottom(12),
        )

        // Google Maps offline section
        val cachedRoute = OfflineRouteCache.loadRoute(this)
        val routeDesc = if (cachedRoute != null) {
            "Cached route: ${cachedRoute.destinationName} (${cachedRoute.points.size} points, ${cachedRoute.steps.size} turns)"
        } else {
            "Plan a route first to cache turn-by-turn steps offline."
        }
        body.addView(
            ui.card(
                ui.text("Google Maps Offline", 14.5f, Palette.TEXT, Ui.Weight.BOLD),
                ui.text(routeDesc, 12f, Palette.TEXT_SOFT),
                ui.text("Google Maps manages its own vector offline regions inside the Google Maps app.", 11.5f, Palette.MUTED),
                ui.button("Open Google Maps Offline Areas", Ui.Btn.SECONDARY, 46) {
                    openGoogleMapsOffline()
                },
            ),
            marginBottom(12),
        )

        // Saved regions list
        savedList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(
            ui.card(
                ui.text("Saved Offline Items", 14.5f, Palette.TEXT, Ui.Weight.BOLD),
                ui.button("Show downloaded coverage", Ui.Btn.SECONDARY, 46) {
                startActivity(android.content.Intent(this, MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(EXTRA_OPEN_MAP, true))
                finish()
            },
            savedList,
                ui.button("Clear All Offline Maps", Ui.Btn.SECONDARY, 44) {
                    AlertDialog.Builder(this)
                        .setTitle("Clear Offline Maps?")
                        .setMessage("This deletes saved street maps and satellite tiles from device storage.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Clear") { _, _ ->
                            OfflineMapTiles.clearAll(this)
                            refreshStorageUi()
                            Toast.makeText(this, "Offline map cache cleared", Toast.LENGTH_SHORT).show()
                        }
                        .show()
                },
            ),
        )

        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        registerNetworkCallback()
        updateNetworkStatus(OfflineRouteCache.isNetworkAvailable(this))
        refreshStorageUi()
    }

    override fun onDestroy() {
        runCatching { cm?.unregisterNetworkCallback(netCallback) }
        super.onDestroy()
    }

    private fun registerNetworkCallback() {
        cm = getSystemService(ConnectivityManager::class.java)
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { cm?.registerNetworkCallback(req, netCallback) }
    }

    private fun updateNetworkStatus(online: Boolean) {
        if (online) {
            netBadge.text = "ONLINE"
            netBadge.background = ui.rounded(0xEE065F46.toInt(), 12, 0xFF4ADE80.toInt())
            netBadge.setTextColor(0xFFDCFCE7.toInt())
            netSub.text = "Connected · Map downloads ready"
        } else {
            netBadge.text = "OFFLINE"
            netBadge.background = ui.rounded(0xEE7F1D1D.toInt(), 12, 0xFFF87171.toInt())
            netBadge.setTextColor(0xFFFEE2E2.toInt())
            netSub.text = "No internet · Saved maps & routes stay available"
        }
    }

    private var storageScan = 0

    private fun refreshStorageUi() {
        val scan = ++storageScan
        Thread {
            val app = applicationContext
            val saved = OfflineMapTiles.listSavedRegions(app).filter { "_sat_" in it.id }
            val streets = OfflineStreetMaps.load(app)
            val bytes = OfflineMapTiles.totalCacheBytes(app)
            val legacy = OfflineMapTiles.hasLegacyStreetTiles(app)
            runOnUiThread {
                if (!isDestroyed && scan == storageScan) renderStorageUi(saved, streets, bytes, legacy)
            }
        }.start()
    }

    private fun renderStorageUi(saved: List<OfflineMapTiles.SavedRegion>, streets: List<OfflineStreetMaps.Area>,
        bytes: Long, legacy: Boolean) {
        val mb = String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        storageSummary.text = "${saved.size + streets.size} saved item(s) · $mb cached on device"
        savedList.removeAllViews()
        if (legacy) {
            savedList.addView(ui.text("Older street tiles are excluded. Download a street map again to replace them.", 12f, Palette.MUTED), marginBottom(8))
        }
        for (area in streets) {
            savedList.addView(ui.vstack(2,
                ui.text(area.name, 12.5f, Palette.TEXT, Ui.Weight.BOLD),
                ui.text("${area.roads.size} road segments", 11f, Palette.MUTED),
            ), marginBottom(8))
        }
        if (saved.isEmpty() && streets.isEmpty()) {
            savedList.addView(ui.text("No usable offline coverage saved yet.", 12f, Palette.MUTED))
            return
        }
        val fmt = SimpleDateFormat("dd MMM, h:mm a", Locale.US)
        saved.forEachIndexed { idx, r ->
            val rMb = String.format(Locale.US, "%.1f MB", r.sizeBytes / (1024.0 * 1024.0))
            val tag = if (r.kind == "route") "ROUTE" else "AREA"
            val row = ui.vstack(
                2,
                ui.text("[$tag] ${r.name}", 12.5f, Palette.TEXT, Ui.Weight.BOLD),
                ui.text("${r.tileCount} tiles · $rMb · ${fmt.format(Date(r.savedAtMs))}", 11f, Palette.MUTED),
            ).apply {
                setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
                background = ui.rounded(Palette.INSET, 10, Palette.BORDER)
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            if (idx > 0) lp.topMargin = ui.dp(6)
            savedList.addView(row, lp)
        }
    }

    private fun canDownload(): Boolean {
        if (downloading) {
            Toast.makeText(this, "A download is already running", Toast.LENGTH_SHORT).show()
            return false
        }
        if (!OfflineRouteCache.isNetworkAvailable(this)) {
            Toast.makeText(this, "Connect to the internet to download maps", Toast.LENGTH_SHORT).show()
            return false
        }
        return true
    }

    private fun areaAnchorAvailable(): Boolean {
        if (anchorLat.isFinite() && anchorLng.isFinite()) return true
        Toast.makeText(this, "Choose a location in Maps first", Toast.LENGTH_SHORT).show()
        return false
    }

    private fun confirmStreetDownload(radiusKm: Double) {
        if (!areaAnchorAvailable() || !canDownload()) return
        val bounds = OfflineStreetMaps.around(anchorLat, anchorLng, radiusKm)
        val name = String.format(Locale.US, "%s · %.0f km street map", anchorLabel, radiusKm)
        AlertDialog.Builder(this)
            .setTitle("Download $name?")
            .setMessage("This saves the roads around this location for Offline map mode.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download") { _, _ -> saveStreetArea(name, bounds) }
            .show()
    }

    private fun downloadSatellite() {
        if (!areaAnchorAvailable() || !canDownload()) return
        val tiles = OfflineMapTiles.tilesForRegion(anchorLat, anchorLng, 5.0)
        AlertDialog.Builder(this)
            .setTitle("Download satellite imagery?")
            .setMessage("Save imagery near $anchorLabel for Offline map mode.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download") { _, _ -> runTileDownload("$anchorLabel · Satellite", "region", tiles, "sat") }
            .show()
    }

    private fun startSavedRouteDownload() {
        if (!canDownload()) return
        val cached = OfflineRouteCache.loadRoute(this)
        if (cached == null || cached.points.size < 2) {
            Toast.makeText(this, "Plan a route in Maps first", Toast.LENGTH_SHORT).show()
            return
        }
        val bounds = OfflineStreetMaps.aroundRoute(cached.points)
        if (bounds == null) {
            Toast.makeText(this, "Route is saved. Download smaller street areas along longer routes.", Toast.LENGTH_LONG).show()
            return
        }
        saveStreetArea("Route: " + cached.destinationName, bounds)
    }

    private fun saveStreetArea(name: String, bounds: OfflineStreetMaps.Bounds) {
        downloading = true
        progressWrap.visibility = View.VISIBLE
        progressBar.isIndeterminate = true
        progressLabel.text = "Downloading street geometry…"
        Thread {
            val result = OfflineStreetMaps.download(applicationContext, name, bounds)
            runOnUiThread {
                downloading = false
                if (isDestroyed) return@runOnUiThread
                progressBar.isIndeterminate = false
                progressWrap.visibility = View.GONE
                refreshStorageUi()
                Toast.makeText(this, result.fold(
                    { "Street map saved" },
                    { it.message ?: "Street download failed" },
                ), Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun runTileDownload(name: String, kind: String, tiles: List<OfflineMapTiles.TileCoord>, source: String) {
        downloading = true
        progressWrap.visibility = View.VISIBLE
        progressBar.progress = 0
        progressLabel.text = "Downloading $name (0/${tiles.size})…"
        Thread {
            val result = OfflineMapTiles.downloadTiles(this, name, kind, tiles, source) { done, total ->
                val pct = if (total > 0) (done * 100 / total).coerceIn(0, 100) else 0
                runOnUiThread {
                    progressBar.progress = pct
                    progressLabel.text = "Downloading $name ($done/$total)…"
                }
            }
            runOnUiThread {
                downloading = false
                progressWrap.visibility = View.GONE
                refreshStorageUi()
                if (result.ok) {
                    val mb = String.format(Locale.US, "%.1f MB", result.totalBytes / (1024.0 * 1024.0))
                    Toast.makeText(this, "Saved ${result.downloaded + result.skipped} tiles ($mb)", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, result.error ?: "Download failed", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun openGoogleMapsOffline() {
        val opened = runCatching {
            val target = if (anchorLat.isFinite() && anchorLng.isFinite()) "geo:$anchorLat,$anchorLng?z=13" else "geo:0,0"
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
                setPackage("com.google.android.apps.maps")
            }
            startActivity(intent)
        }.isSuccess
        if (!opened) {
            Toast.makeText(this, "Google Maps app not available", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "In Google Maps: tap Profile → Offline maps", Toast.LENGTH_LONG).show()
        }
    }

    private fun marginBottom(dp: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { bottomMargin = ui.dp(dp) }
}
