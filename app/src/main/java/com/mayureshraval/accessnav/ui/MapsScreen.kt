package com.mayureshraval.accessnav.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import com.mayureshraval.accessnav.trips.Parking

/**
 * In-app Google Maps tab hosted inside [MainActivity] so tapping Maps in
 * the bottom bar opens an interactive map in the same activity without
 * leaving Access Nav. Includes a button to hand off turn-by-turn directions
 * to the native Google Maps app when mirroring arrows to the scooter LCD.
 */
@SuppressLint("SetJavaScriptEnabled")
class MapsScreen(host: MainActivity) : Screen(host) {

    private var loaded = false
    private val loadBar = ProgressBar(ui.ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
        isIndeterminate = false
        max = 100
        visibility = View.GONE
    }
    private val webView = WebView(ui.ctx).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.setGeolocationEnabled(true)
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                loadBar.progress = newProgress
                loadBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?,
            ) {
                val ok = host.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    host.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                callback?.invoke(origin, ok, false)
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: return false
                if (scheme == "http" || scheme == "https") return false
                if (scheme == "intent") {
                    return try {
                        val intent = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                        if (intent.resolveActivity(host.packageManager) != null) {
                            host.startActivity(intent)
                        } else {
                            intent.getStringExtra("browser_fallback_url")?.let { view?.loadUrl(it) }
                        }
                        true
                    } catch (_: Exception) {
                        true
                    }
                }
                if (scheme == "google.navigation" || scheme == "geo") {
                    host.launchExternalGoogleMaps(uri)
                    return true
                }
                return false
            }
        }
    }

    override val view: View

    init {
        val centerBtn = ui.text("Center", 12f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
            background = ui.pressable(Palette.SURFACE, 12, Palette.BORDER)
            isClickable = true
            isFocusable = true
            contentDescription = "Center map on current or parked location"
            setOnClickListener { loadHomeMap() }
        }
        val dashNavBtn = ui.text("Dash Nav", 12f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6))
            background = ui.accentPressable(12)
            isClickable = true
            isFocusable = true
            contentDescription = "Open native Google Maps for scooter dash turn-by-turn"
            setOnClickListener { host.launchExternalGoogleMaps() }
        }
        val topBar = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Palette.SURFACE)
            setPadding(ui.dp(16), ui.dp(10), ui.dp(14), ui.dp(10))
            addView(
                ui.vstack(
                    1,
                    ui.text("Google Maps", 16f, Palette.TEXT, Ui.Weight.BOLD),
                    ui.text("In-app map · tap Dash Nav for turn-by-turn", 11f, Palette.MUTED),
                ),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(centerBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(8)
            })
            addView(dashNavBtn)
        }
        val mapContainer = FrameLayout(ui.ctx).apply {
            addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(loadBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(3), Gravity.TOP))
        }
        view = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(View(ui.ctx).apply { setBackgroundColor(Palette.BORDER) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(1)))
            addView(mapContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }

    override fun onShow() {
        webView.onResume()
        if (!loaded) {
            loaded = true
            loadHomeMap()
        }
    }

    override fun onHide() {
        webView.onPause()
    }

    fun goBackInMap(): Boolean {
        if (webView.canGoBack()) {
            webView.goBack()
            return true
        }
        return false
    }

    private fun loadHomeMap() {
        val coords = bestCoordinates()
        val url = if (coords != null) {
            "https://www.google.com/maps/@${coords.first},${coords.second},16z"
        } else {
            "https://www.google.com/maps"
        }
        webView.loadUrl(url)
    }

    @SuppressLint("MissingPermission")
    private fun bestCoordinates(): Pair<Double, Double>? {
        val fine = host.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = host.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fine || coarse) {
            try {
                val lm = host.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                val best = lm?.getProviders(true)
                    ?.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                    ?.maxByOrNull { it.time }
                if (best != null) return best.latitude to best.longitude
            } catch (_: Exception) {
            }
        }
        return Parking.get(host)?.let { it.lat to it.lng }
    }
}
