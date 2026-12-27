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
import com.mayureshraval.accessnav.nav.OfflineRouteCache
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dedicated Offline Maps manager activity.
 *
 * - Live Online / Offline network checker.
 * - Downloads OSM vector-style raster tiles (Light/Dark) and Esri Satellite tiles
 *   for offline map viewing (5 km, 10 km, and active route corridor).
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

        // MapLibre / OSM & Satellite section
        body.addView(
            ui.card(
                ui.text("MapLibre 3D Offline Tiles", 14.5f, Palette.TEXT, Ui.Weight.BOLD),
                ui.text("Cached OSM and Satellite imagery works offline inside AccessNav MapLibre 3D.", 12f, Palette.MUTED),
                ui.button("Download Current Area (5 km · OSM)", Ui.Btn.PRIMARY, 46) {
                    confirmAndDownloadRegion(5.0, "osm")
                },
                ui.button("Download Current Area (10 km · OSM)", Ui.Btn.SECONDARY, 46) {
                    confirmAndDownloadRegion(10.0, "osm")
                },
                ui.hstack(
                    6,
                    ui.button("200 km", Ui.Btn.SECONDARY, 44) { confirmAndDownloadRegion(200.0, "osm") },
                    ui.button("400 km", Ui.Btn.SECONDARY, 44) { confirmAndDownloadRegion(400.0, "osm") },
                    ui.button("500 km", Ui.Btn.SECONDARY, 44) { confirmAndDownloadRegion(500.0, "osm") },
                    weighted = true,
                ),
                ui.button("Download Satellite Imagery (5 km)", Ui.Btn.SECONDARY, 46) {
                    confirmAndDownloadRegion(5.0, "sat")
                },
                ui.button("Download Saved Route Corridor", Ui.Btn.SECONDARY, 46) {
                    startSavedRouteDownload()
                },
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
                        .setMessage("This deletes all saved OSM and Satellite map tiles from device storage.")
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

    private fun refreshStorageUi() {
        val saved = OfflineMapTiles.listSavedRegions(this)
        val bytes = OfflineMapTiles.totalCacheBytes(this)
        val mb = String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        storageSummary.text = "${saved.size} saved item(s) · $mb cached on device"
        savedList.removeAllViews()
        if (saved.isEmpty()) {
            savedList.addView(ui.text("No offline regions downloaded yet.", 12f, Palette.MUTED))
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

    private fun confirmAndDownloadRegion(radiusKm: Double, source: String) {
        if (!anchorLat.isFinite() || !anchorLng.isFinite()) {
            Toast.makeText(this, "Choose a location in Maps first", Toast.LENGTH_SHORT).show()
            return
        }
        if (downloading) {
            Toast.makeText(this, "A download is already running", Toast.LENGTH_SHORT).show()
            return
        }
        if (!OfflineRouteCache.isNetworkAvailable(this)) {
            Toast.makeText(this, "Offline — connect to internet first", Toast.LENGTH_SHORT).show()
            return
        }
        val zooms = when {
            radiusKm >= 200.0 -> 7..10
            else -> 12..15
        }
        val tiles = OfflineMapTiles.tilesForRegion(anchorLat, anchorLng, radiusKm, zooms = zooms)
        val avgKbPerTile = if (source == "sat") 28.0 else 18.0
        val estMb = String.format(Locale.US, "%.1f MB", (tiles.size * avgKbPerTile) / 1024.0)
        val kindLabel = if (source == "sat") "Satellite" else "OSM"
        val name = String.format(Locale.US, "%s %.0f km · %s", anchorLabel, radiusKm, kindLabel)
        val note = if (radiusKm >= 200.0) {
            "\n\nCovers highways, towns & major labels (zoom ${zooms.first}–${zooms.last}) for up to ${tiles.size} tiles."
        } else {
            "\n\nIncludes streets, shops, hospitals & landmarks (zoom ${zooms.first}–${zooms.last})."
        }
        AlertDialog.Builder(this)
            .setTitle("Download $name?")
            .setMessage("Estimated data: ~$estMb (${tiles.size} tiles).$note\n\nThis saves for AccessNav Offline map mode. For Google Maps offline areas, use the Google Maps button below.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download") { _, _ ->
                runTileDownload(name, "region", tiles, source)
            }
            .show()
    }

    private fun startSavedRouteDownload() {
        if (downloading) {
            Toast.makeText(this, "A download is already running", Toast.LENGTH_SHORT).show()
            return
        }
        if (!OfflineRouteCache.isNetworkAvailable(this)) {
            Toast.makeText(this, "Offline — connect to internet first", Toast.LENGTH_SHORT).show()
            return
        }
        val cached = OfflineRouteCache.loadRoute(this)
        if (cached == null || cached.points.size < 2) {
            Toast.makeText(this, "Plan a route in Maps first", Toast.LENGTH_SHORT).show()
            return
        }
        val tiles = OfflineMapTiles.tilesForRoutes(listOf(cached.points), bufferKm = 0.65)
        runTileDownload("Route: ${cached.destinationName}", "route", tiles, "osm")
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
