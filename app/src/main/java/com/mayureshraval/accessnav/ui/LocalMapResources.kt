package com.mayureshraval.accessnav.ui

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import com.mayureshraval.accessnav.nav.VectorRegions
import org.json.JSONArray
import org.json.JSONObject
import java.util.zip.GZIPInputStream

/** Local resources for the normal MapLibre renderer. Never send a cache miss to a remote host. */
internal class LocalMapResources(private val ctx: Context) {
    @Volatile var regions = emptyList<VectorRegions.Saved>()
    @Volatile var missing = false
    fun intercept(url: String, offline: Boolean): WebResourceResponse? {
        val uri = Uri.parse(url)
        val empty = WebResourceResponse("application/octet-stream",null,byteArrayOf().inputStream())
        if (uri.host!="localhost") return if (offline) empty else null
        val path = uri.path.orEmpty().removePrefix("/")
        if (path == "maplibre-gl.css" || path=="maplibre-gl.js") {
            return WebResourceResponse(if(path.endsWith("js")) "application/javascript" else "text/css",
                "UTF-8",GZIPInputStream(ctx.assets.open("libre/$path.gz")))
        }
        if (path=="coverage.js") return WebResourceResponse("application/javascript","UTF-8",ctx.assets.open("libre/coverage.js"))
        if (!path.startsWith("local/")) return if (offline) empty else null
        val key = path.removePrefix("local/")
        val safe = when {
            key.matches(Regex("""tile/\d+/\d+/\d+""")) -> key
            key.matches(Regex("""font/[^/]+/\d+-\d+""")) -> "font/"+key.substringAfterLast('/')
            key.matches(Regex("""icons(@2x)?\.(png|json)""")) || key=="light.json" || key=="dark.json" -> key
            else -> return empty
        }
        val input = VectorRegions.input(regions,safe) ?: run {
            if (safe.startsWith("tile/")) {
                if (regions.any { safe.removePrefix("tile/") in it.tileKeys }) missing=true
            } else if (!safe.startsWith("font/")) missing=true
            return empty
        }
        if (key=="light.json" || key=="dark.json") {
            val style=JSONObject(input.bufferedReader().use { it.readText() })
            val source=JSONObject().put("type","vector").put("minzoom",0).put("maxzoom",14)
                .put("tiles",JSONArray().put("https://localhost/local/tile/{z}/{x}/{y}"))
            style.put("sources",JSONObject().put("openmaptiles",source))
                .put("glyphs","https://localhost/local/font/{fontstack}/{range}")
                .put("sprite","https://localhost/local/icons")
            val layers = style.getJSONArray("layers")
            for (i in layers.length()-1 downTo 0) {
                val layer=layers.getJSONObject(i)
                if (layer.has("source") && layer.optString("source")!="openmaptiles") layers.remove(i)
                else layer.optJSONObject("layout")?.takeIf { it.has("text-font") }
                    ?.put("text-font",JSONArray().put("Noto Sans Regular"))
            }
            return WebResourceResponse("application/json","UTF-8",style.toString().byteInputStream())
        }
        val type = when {
            safe.endsWith("png") -> "image/png"
            safe.endsWith("json") -> "application/json"
            else -> "application/x-protobuf"
        }
        return WebResourceResponse(type,null,input)
    }
}
