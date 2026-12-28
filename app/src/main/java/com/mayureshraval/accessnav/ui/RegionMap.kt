package com.mayureshraval.accessnav.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.webkit.*
import com.mayureshraval.accessnav.nav.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.zip.GZIPInputStream

/** Only packaged scripts execute here. The preview can request OpenFreeMap data.
 * The saved map intercepts every request and never needs a network connection. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
internal class RegionMap(ctx: Context, private val preview: Boolean) : WebView(ctx) {
    var onReady: () -> Unit = {}
    var onPan: () -> Unit = {}
    var onPosition: (String, Double, Double, Double, Double, Double, Double) -> Unit = { _,_,_,_,_,_,_ -> }
    private var ready = false
    private var closed = false
    private var pending: String? = null
    private var lastLine: List<Pair<Double, Double>>? = null
    private var sentLine: List<Pair<Double, Double>>? = null
    private var position = "null"
    private var following = false
    @Volatile private var regions = emptyList<VectorRegions.Saved>()

    init {
        settings.javaScriptEnabled = true
        settings.allowContentAccess = false
        settings.allowFileAccess = false
        setBackgroundColor(0xff192333.toInt())
        addJavascriptInterface(object {
            @JavascriptInterface fun ready() { post {
                if (!closed) {
                    ready = true
                    pending?.let { evaluateJavascript(it, null) }
                    pending = null
                    sendPosition()
                    onReady()
                }
            } }
            @JavascriptInterface fun pan() { post { if (!closed) onPan() } }
            @JavascriptInterface fun position(mode: String, lat: Double, lng: Double,
                south: Double, west: Double, north: Double, east: Double) {
                post { if (!closed) onPosition(mode, lat, lng, south, west, north, east) }
            }
        }, "Bridge")
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                if (preview && url.scheme == "https" && url.host == "tiles.openfreemap.org" &&
                    (url.path?.startsWith("/planet/") == true || url.path?.startsWith("/fonts/") == true)) return null
                val path = url.path.orEmpty().removePrefix("/")
                val empty = WebResourceResponse("application/octet-stream", null, byteArrayOf().inputStream())
                if (url.host != "offline.local") return empty
                if (path in listOf("region.js","maplibre-gl.js","maplibre-gl.css")) {
                    val data = if (path == "region.js") ctx.assets.open("libre/$path")
                        else GZIPInputStream(ctx.assets.open("libre/$path.gz"))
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

    fun start(lat: Double, lng: Double, light: Boolean, three: Boolean = false,
              fit: Boolean = true, template: String? = null, saved: List<VectorRegions.Saved> = emptyList()) {
        regions = saved
        val config = JSONObject().put("preview", preview).put("light", light).put("three", three)
            .put("fit", fit).put("template", template).put("center", JSONArray().put(lng).put(lat))
            .put("saved", JSONArray().apply { saved.forEach { put(it.info) } })
        val html = context.assets.open("libre/region.html").bufferedReader().use { it.readText() }
            .replace("</body>", "<script>start(${config.toString().replace("<", "\\u003c")})</script></body>")
        loadDataWithBaseURL("https://offline.local/", html, "text/html", "UTF-8", null)
    }

    fun select(region: MapRegion, fit: Boolean) {
        val script = "select(${VectorRegions.metadata(region)},$fit)"
        if (ready) evaluateJavascript(script, null) else pending = script
    }

    fun navigation(points: List<Pair<Double,Double>>, lat: Double?, lng: Double?, follow: Boolean) {
        lastLine = points
        position = if (lat == null || lng == null) "null" else "[$lng,$lat]"
        following = follow
        if (ready) sendPosition()
    }

    private fun sendPosition() {
        val line = lastLine ?: return
        val json = if (line == sentLine) null else JSONArray().apply {
            line.forEach { (lat,lng) -> put(JSONArray().put(lng).put(lat)) }
        }
        sentLine = line
        evaluateJavascript("navigate($json,$position,$following)", null)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (preview) parent?.requestDisallowInterceptTouchEvent(
            event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL)
        return super.onTouchEvent(event)
    }

    override fun destroy() {
        closed = true
        removeJavascriptInterface("Bridge")
        super.destroy()
    }
}
