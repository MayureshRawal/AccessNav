package com.mayureshraval.accessnav.ui

import android.app.Dialog
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.mayureshraval.accessnav.trips.RideHistoryAnalysis
import com.mayureshraval.accessnav.trips.RoutePoint
import com.mayureshraval.accessnav.util.Prefs
import org.json.JSONArray
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal object ExpandedRideMap {
    fun preview(ui: Ui, canvas: RouteView, open: (satellite: Boolean) -> Unit): FrameLayout =
        FrameLayout(ui.ctx).apply {
            background = ui.rounded(Palette.INSET, 14)
            clipToOutline = true
            canvas.bottomControlsDp = 54
            addView(canvas, FrameLayout.LayoutParams(-1, ui.dp(292)))
            val controls = ui.hstack(8,
                ui.button("Expand", Ui.Btn.SECONDARY, 44) { open(false) },
                ui.button("View in Satellite", Ui.Btn.SECONDARY, 44) { open(true) },
            )
            addView(controls, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = ui.dp(8)
                bottomMargin = ui.dp(8)
            })
        }

    fun show(host: MainActivity, title: String, paths: List<List<RoutePoint>>,
        observations: List<RideHistoryAnalysis.Observation>, startInSatellite: Boolean = false) {
        val ui = host.ui
        val prefs = host.prefs
        var mode = prefs.routeColours
        val recorded = paths.map { path -> path.filter { it.lat in -90.0..90.0 && it.lng in -180.0..180.0 } }
            .filter { it.size >= 2 }
        val canvas = RouteView(ui.ctx, zoomable = true).apply {
            roadObservations = observations
            onObservationTap = { showObservations(host, it) }
        }
        val mapFrame = FrameLayout(ui.ctx).apply { addView(canvas, FrameLayout.LayoutParams(-1, -1)) }
        val dialog = Dialog(host, android.R.style.Theme_Material_NoActionBar)
        var satellite: WebView? = null
        val satelliteMessage = ui.caption("Loading satellite map…").apply { visibility = View.GONE }
        val observationLegend = roadMapLegend(ui)
        val details = ui.caption("")
        fun syncMode() {
            canvas.setPaths(recorded, mode, prefs.engineWarmC, prefs.engineHotC)
            satellite?.evaluateJavascript("if (window.setRideMode) setRideMode($mode);", null)
            observationLegend.visibility = if (mode == Prefs.ROUTE_ROADSENSE && observations.isNotEmpty()) View.VISIBLE else View.GONE
            details.text = when (mode) {
                Prefs.ROUTE_SPEED -> "Blue to red · slower to faster"
                Prefs.ROUTE_ENGINE -> if (canvas.hasEngine()) "Blue to red · cooler to hotter" else "No engine temperature samples recorded"
                Prefs.ROUTE_ROADSENSE -> if (observations.isEmpty()) "No GPS-tagged RoadSense observations"
                    else "Tap a coloured section for details. Grey shows unclassified road."
                else -> "Recorded GPS path"
            }
        }
        fun showSource(source: Int) {
            canvas.visibility = if (source == 0) View.VISIBLE else View.GONE
            satelliteMessage.visibility = View.GONE
            satellite?.visibility = if (source == 0) View.GONE else View.VISIBLE
            if (source == 1 && satellite == null) {
                val key = prefs.mapsApiKey.trim()
                if (key.isEmpty() || recorded.isEmpty()) {
                    satelliteMessage.text = if (recorded.isEmpty()) "No GPS path to put on the satellite map."
                        else "Satellite requires the Google Maps key set in Maps settings."
                    satelliteMessage.visibility = View.VISIBLE
                } else {
                    val web = WebView(ui.ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
                            override fun onPageFinished(view: WebView, url: String) {
                                view.evaluateJavascript("if (window.setRideMode) setRideMode($mode);", null)
                            }
                        }
                    }
                    satellite = web
                    mapFrame.addView(web, FrameLayout.LayoutParams(-1, -1))
                    Thread {
                        val html = buildSatellitePage(host, key, recorded, observations)
                        host.runOnUiThread {
                            if (dialog.isShowing && satellite === web) {
                                web.loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null)
                            }
                        }
                    }.start()
                }
            }
        }
        val initialSource = if (startInSatellite) 1 else 0
        val sourcePicker = ui.segmented(listOf("Canvas", "Satellite"), initialSource, fill = true, onPick = ::showSource)
        val controls = ui.vstack(7,
            ui.hstack(8, ui.text(title, 17f, Palette.TEXT, Ui.Weight.BOLD), ui.button("Close", Ui.Btn.SECONDARY, 42) {
                dialog.dismiss()
            }, weighted = true),
            sourcePicker, ui.segmented(RouteView.COLOUR_MODES, mode, padDp = 3, fill = true) {
                mode = it
                syncMode()
            }, details, observationLegend, satelliteMessage,
        ).apply { setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8)) }
        val content = ui.vstack(0, controls).apply {
            setBackgroundColor(Palette.SHEET)
            addView(mapFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        content.setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val safe = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            } else {
                view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        dialog.setContentView(content)
        dialog.setOnDismissListener {
            satellite?.let { mapFrame.removeView(it); it.destroy() }
            satellite = null
        }
        syncMode()
        dialog.show()
        dialog.window?.setLayout(-1, -1)
        showSource(initialSource)
    }

    fun showObservations(host: MainActivity, observations: List<RideHistoryAnalysis.Observation>) {
        val ui = host.ui
        val format = DateTimeFormatter.ofPattern("h:mm:ss a").withZone(ZoneId.systemDefault())
        val rows = observations.take(20).map { observation ->
            val event = observation.event
            val speed = event.speedKmh.toInt().takeIf { it > 0 }?.let { " · $it km/h" }.orEmpty()
            ui.row(observation.label, format.format(Instant.ofEpochMilli(event.at)) + speed)
        }
        val title = if (observations.size == 1) "RoadSense observation" else "${observations.size} RoadSense observations"
        ui.sheet(ui.title(title), *rows.toTypedArray())
    }

    private fun buildSatellitePage(host: MainActivity, key: String, paths: List<List<RoutePoint>>,
        observations: List<RideHistoryAnalysis.Observation>): String {
        val prefs = host.prefs
        val top = paths.asSequence().flatten().maxOf { it.speedKmh }.coerceAtLeast(30)
        fun color(value: Int) = "#%06x".format(value and 0xffffff)
        val rides = JSONArray()
        for (path in paths) {
            val samples = JSONArray()
            val road = roadSenseSegments(path, emptySet(), observations)
            path.forEachIndexed { i, p ->
                val observation = road[i]
                val event = observation?.event
                samples.put(JSONArray().put(p.lat).put(p.lng).put(p.at).put(p.speedKmh)
                    .put((p.speedKmh.toLong() * 9 / top).toInt().coerceIn(0, 9))
                    .put(color(RouteView.engineColor(p.engineC, prefs.engineWarmC, prefs.engineHotC)))
                    .put(p.engineC ?: JSONObjectNull)
                    .put(event?.let { color(roadConditionColor(it.condition, it.peak)) } ?: "#aab8ca")
                    .put(observation?.label ?: JSONObjectNull).put(event?.at ?: JSONObjectNull))
            }
            rides.put(samples)
        }
        return host.assets.open("ride_satellite.html").bufferedReader().use { it.readText() }
            .replace("__RIDES__", rides.toString()).replace("__API_KEY__", Uri.encode(key))
    }

    private val JSONObjectNull = org.json.JSONObject.NULL
}
