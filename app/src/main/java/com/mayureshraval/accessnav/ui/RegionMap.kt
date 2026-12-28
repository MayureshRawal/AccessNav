package com.mayureshraval.accessnav.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.webkit.*
import com.mayureshraval.accessnav.nav.*
import org.json.JSONArray
import org.json.JSONObject

/** Only packaged scripts execute here. The preview can request OpenFreeMap data.
 * The saved map intercepts every request and never needs a network connection. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
internal class RegionMap(ctx: Context) : WebView(ctx) {
    var onPosition: (String, Double, Double, Double, Double, Double, Double) -> Unit = { _,_,_,_,_,_,_ -> }
    private var ready = false
    private var closed = false
    private var pending: String? = null
    private var generation = 0
    @Volatile private var regions = emptyList<VectorRegions.Saved>()

    init {
        settings.javaScriptEnabled = true
        settings.allowContentAccess = false
        settings.allowFileAccess = false
        setBackgroundColor(0xff192333.toInt())
        addJavascriptInterface(object {
            @JavascriptInterface fun ready(page: Int) { post {
                if (!closed && generation == page) {
                    ready = true
                    pending?.let { evaluateJavascript(it, null) }
                    pending = null
                }
            } }
            @JavascriptInterface fun position(page: Int, mode: String, lat: Double, lng: Double,
                south: Double, west: Double, north: Double, east: Double) {
                post { if (!closed && generation == page) onPosition(mode, lat, lng, south, west, north, east) }
            }
        }, "Bridge")
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                if (url.scheme == "https" && url.host == "tiles.openfreemap.org" &&
                    (url.path == "/planet" || url.path?.startsWith("/planet/") == true || url.path?.startsWith("/fonts/") == true)) return null
                val path = url.path.orEmpty().removePrefix("/")
                val empty = WebResourceResponse("application/octet-stream", null, byteArrayOf().inputStream())
                if (url.host != "offline.local") return empty
                if (path in listOf("region.js","maplibre-gl.js","maplibre-gl.css")) {
                    val data = ctx.assets.open("libre/$path")
                    return WebResourceResponse(if (path.endsWith("css")) "text/css" else "application/javascript", "UTF-8", data)
                }
                val key = when {
                    path.matches(Regex("""tile/\d+/\d+/\d+""")) -> path
                    path.matches(Regex("""font/[^/]+/\d+-\d+""")) -> "font/" + path.substringAfterLast('/')
                    else -> return empty
                }
                val stream = VectorRegions.input(regions, key) ?: return empty
                return WebResourceResponse("application/x-protobuf", null, stream)
            }
        }
    }

    fun start(lat: Double, lng: Double, online: Boolean, saved: List<VectorRegions.Saved>) {
        regions = saved
        ready = false
        val config = JSONObject().put("light",Palette.isLight)
            .put("online", online).put("page", ++generation).put("saved", saved.isNotEmpty()).put("center", JSONArray().put(lng).put(lat))
        val html = context.assets.open("libre/region.html").bufferedReader().use { it.readText() }
            .replace("</body>", "<script>start(${config.toString().replace("<", "\\u003c")})</script></body>")
        loadDataWithBaseURL("https://offline.local/", html, "text/html", "UTF-8", null)
    }

    fun select(region: MapRegion, fit: Boolean) {
        val script = "select(${VectorRegions.metadata(region)},$fit)"
        if (ready) evaluateJavascript(script, null) else pending = script
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(
            event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL)
        return super.onTouchEvent(event)
    }

    override fun destroy() {
        closed = true
        removeJavascriptInterface("Bridge")
        super.destroy()
    }
}
