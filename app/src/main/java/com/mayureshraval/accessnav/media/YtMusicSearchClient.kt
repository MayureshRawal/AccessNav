package com.mayureshraval.accessnav.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.mayureshraval.accessnav.util.AppLog
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Fetches live YouTube Music autocomplete suggestions, instant top song/artist
 * matches, and filtered Song search results directly from YouTube Music's public
 * web interface at runtime (zero static keys stored in app source or APKs).
 */
object YtMusicSearchClient {

    private const val WEB_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    private const val SONGS_SEARCH_PARAMS = "EgWKAQIIAWoKEAkQBRAKEAMQBA"

    private val configLock = Any()

    @Volatile
    private var runtimeKey: String? = null

    @Volatile
    private var runtimeVersion: String = "1.20261201.01.00"

    @Volatile
    private var lastConfigAttemptMs = 0L

    data class SearchItem(
        val id: String,
        val title: String,
        val subtitle: String,
        val thumbUrl: String?,
        val videoId: String?,
        val browseId: String?,
        val isArtist: Boolean,
    )

    data class SuggestionBundle(
        val items: List<SearchItem>,
        val textQueries: List<String>,
    )

    fun fetchSuggestions(query: String): SuggestionBundle {
        val clean = query.trim()
        if (clean.length < 2) return SuggestionBundle(emptyList(), emptyList())

        val cfg = ensureWebConfig()
        if (cfg != null) {
            val (key, ver) = cfg
            val body = JSONObject().apply {
                put("context", webRemixContext(ver))
                put("input", clean)
            }
            val json = postJson(
                "https://music.youtube.com/youtubei/v1/music/get_search_suggestions?key=${URLEncoder.encode(key, "UTF-8")}&prettyPrint=false",
                body,
            )
            if (json != null) {
                val parsed = parseSuggestionsJson(json)
                if (parsed.items.isNotEmpty() || parsed.textQueries.isNotEmpty()) {
                    return parsed
                }
            }
        }
        return SuggestionBundle(emptyList(), fetchFallbackQueries(clean))
    }

    fun searchSongs(query: String): List<SearchItem> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        val cfg = ensureWebConfig() ?: return emptyList()
        val (key, ver) = cfg
        val url = "https://music.youtube.com/youtubei/v1/search?key=${URLEncoder.encode(key, "UTF-8")}&prettyPrint=false"

        val songsBody = JSONObject().apply {
            put("context", webRemixContext(ver))
            put("query", clean)
            put("params", SONGS_SEARCH_PARAMS)
        }
        val filtered = postJson(url, songsBody)?.let { parseSearchResultsJson(it) }.orEmpty()
        if (filtered.isNotEmpty()) return filtered

        // Unfiltered fallback (helps for artist-only or niche queries)
        val broadBody = JSONObject().apply {
            put("context", webRemixContext(ver))
            put("query", clean)
        }
        return postJson(url, broadBody)?.let { parseSearchResultsJson(it) }.orEmpty()
    }

    fun playSearchItem(context: Context, item: SearchItem) {
        val vid = item.videoId?.trim()?.takeIf { it.isNotEmpty() }
        if (vid != null) {
            val artistHint = extractArtistFromSubtitle(item.subtitle)
            YtMusicBrowser.recordPlayedTrack(
                context = context,
                title = item.title,
                artist = artistHint.ifBlank { "YouTube Music" },
                pkg = MusicControl.YT_MUSIC_PKG,
                artUri = item.thumbUrl,
                inlineBitmap = null,
            )
            openYtUri(context, YtMusicBrowseLogic.buildYtMusicWatchUrl(vid))
            return
        }
        val bid = item.browseId?.trim()?.takeIf { it.isNotEmpty() }
        if (bid != null) {
            openYtUri(context, YtMusicBrowseLogic.buildYtMusicChannelUrl(bid))
            return
        }
        openYtUri(context, YtMusicBrowseLogic.buildYtMusicSearchUrl(item.title))
    }

    fun openYtUri(context: Context, url: String) {
        val parsed = Uri.parse(url)
        val targeted = Intent(Intent.ACTION_VIEW, parsed).apply {
            setPackage(MusicControl.YT_MUSIC_PKG)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (runCatching { context.startActivity(targeted); true }.getOrDefault(false)) return
        val generic = Intent(Intent.ACTION_VIEW, parsed).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (!runCatching { context.startActivity(generic); true }.getOrDefault(false)) {
            Toast.makeText(context, "Could not open YouTube Music", Toast.LENGTH_SHORT).show()
        }
    }

    private fun extractArtistFromSubtitle(subtitle: String): String {
        val parts = subtitle.split('•', '·').map { it.trim() }.filter { it.isNotEmpty() }
        return when {
            parts.size >= 2 && (parts[0].equals("Song", true) || parts[0].equals("Video", true)) -> parts[1]
            parts.isNotEmpty() && !parts[0].contains("plays", true) && !parts[0].contains("audience", true) -> parts[0]
            else -> ""
        }
    }

    private fun ensureWebConfig(): Pair<String, String>? {
        val existingKey = runtimeKey
        if (!existingKey.isNullOrBlank()) return existingKey to runtimeVersion
        synchronized(configLock) {
            val recheck = runtimeKey
            if (!recheck.isNullOrBlank()) return recheck to runtimeVersion
            val now = System.currentTimeMillis()
            if (now - lastConfigAttemptMs < 15_000L) return null
            lastConfigAttemptMs = now
            return try {
                val conn = (URL("https://music.youtube.com/").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6_000
                    readTimeout = 6_000
                    setRequestProperty("User-Agent", WEB_UA)
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                }
                if (conn.responseCode !in 200..299) return null
                val html = conn.inputStream.bufferedReader().use { it.readText() }
                val key = Regex("\"INNERTUBE_API_KEY\":\"([^\"]+)\"").find(html)?.groupValues?.getOrNull(1)
                val ver = Regex("\"INNERTUBE_CLIENT_VERSION\":\"([^\"]+)\"").find(html)?.groupValues?.getOrNull(1)
                if (key.isNullOrBlank()) return null
                runtimeKey = key
                if (!ver.isNullOrBlank()) runtimeVersion = ver
                key to runtimeVersion
            } catch (e: Exception) {
                AppLog.d("Music", "YT Music web config fetch failed: ${e.message}")
                null
            }
        }
    }

    private fun webRemixContext(version: String): JSONObject = JSONObject().apply {
        put(
            "client",
            JSONObject().apply {
                put("clientName", "WEB_REMIX")
                put("clientVersion", version)
                put("hl", "en")
                put("gl", "IN")
            },
        )
        put("user", JSONObject())
    }

    private fun postJson(urlStr: String, body: JSONObject): JSONObject? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 6_000
                readTimeout = 6_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Origin", "https://music.youtube.com")
                setRequestProperty("Referer", "https://music.youtube.com/")
                setRequestProperty("User-Agent", WEB_UA)
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) {
                if (conn.responseCode == 400 || conn.responseCode == 403) {
                    runtimeKey = null
                }
                return null
            }
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } catch (_: Exception) {
            null
        }
    }

    private fun parseSuggestionsJson(root: JSONObject): SuggestionBundle {
        val rich = ArrayList<SearchItem>()
        val queries = ArrayList<String>()
        val seenQ = HashSet<String>()
        val contents = root.optJSONArray("contents") ?: return SuggestionBundle(rich, queries)
        for (i in 0 until contents.length()) {
            val sec = contents.optJSONObject(i)?.optJSONObject("searchSuggestionsSectionRenderer") ?: continue
            val secItems = sec.optJSONArray("contents") ?: continue
            for (j in 0 until secItems.length()) {
                val entry = secItems.optJSONObject(j) ?: continue
                entry.optJSONObject("searchSuggestionRenderer")?.let { sr ->
                    val q = sr.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("searchEndpoint")
                        ?.optString("query")
                        ?.trim()
                        .orEmpty()
                        .ifBlank { readRuns(sr.optJSONObject("suggestion")).trim() }
                    if (q.isNotEmpty() && seenQ.add(q.lowercase())) {
                        queries += q
                    }
                }
                entry.optJSONObject("musicResponsiveListItemRenderer")?.let { mr ->
                    parseResponsiveItem(mr, idx = j)?.let { rich += it }
                }
            }
        }
        return SuggestionBundle(rich.take(6), queries.take(8))
    }

    private fun parseSearchResultsJson(root: JSONObject): List<SearchItem> {
        val out = ArrayList<SearchItem>()
        val seenVid = HashSet<String>()
        val tabs = root.optJSONObject("contents")
            ?.optJSONObject("tabbedSearchResultsRenderer")
            ?.optJSONArray("tabs") ?: return out

        for (t in 0 until tabs.length()) {
            val tabObj = tabs.optJSONObject(t)?.optJSONObject("tabRenderer") ?: continue
            val secs = tabObj.optJSONObject("content")
                ?.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents") ?: continue
            for (s in 0 until secs.length()) {
                val secObj = secs.optJSONObject(s) ?: continue
                val shelfItems = secObj.optJSONObject("musicShelfRenderer")?.optJSONArray("contents") ?: continue
                for (i in 0 until shelfItems.length()) {
                    val mr = shelfItems.optJSONObject(i)?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                    val parsed = parseResponsiveItem(mr, idx = i) ?: continue
                    val vid = parsed.videoId ?: continue
                    if (seenVid.add(vid)) {
                        out += parsed
                        if (out.size >= 20) return out
                    }
                }
            }
        }
        return out
    }

    private fun parseResponsiveItem(mr: JSONObject, idx: Int): SearchItem? {
        val flex = mr.optJSONArray("flexColumns") ?: return null
        val title = readRuns(
            flex.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"),
        ).trim()
        if (title.isBlank()) return null
        val sub = readRuns(
            flex.optJSONObject(1)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"),
        ).trim()

        val nav = mr.optJSONObject("navigationEndpoint")
        val overlayVid = mr.optJSONObject("overlay")
            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("musicPlayButtonRenderer")
            ?.optJSONObject("playNavigationEndpoint")
            ?.optJSONObject("watchEndpoint")
            ?.optString("videoId")
            ?.takeIf { it.isNotBlank() }
        val directVid = nav?.optJSONObject("watchEndpoint")?.optString("videoId")?.takeIf { it.isNotBlank() }
        val videoId = directVid ?: overlayVid
        val browseId = nav?.optJSONObject("browseEndpoint")?.optString("browseId")?.takeIf { it.isNotBlank() }
        val isArtist = videoId == null && browseId != null && browseId.startsWith("UC")

        val thumbs = mr.optJSONObject("thumbnail")
            ?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")
        val thumbUrl = pickBestThumb(thumbs)

        val itemKey = "ytm_${videoId ?: browseId ?: "${title}_$idx"}"
        return SearchItem(
            id = itemKey,
            title = title,
            subtitle = sub,
            thumbUrl = thumbUrl,
            videoId = videoId,
            browseId = browseId,
            isArtist = isArtist,
        )
    }

    private fun pickBestThumb(arr: JSONArray?): String? {
        if (arr == null || arr.length() == 0) return null
        var best: String? = null
        var bestW = -1
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val u = o.optString("url")
            val w = o.optInt("width", i * 60)
            if (u.isNotBlank() && w >= bestW) {
                bestW = w
                best = u
            }
        }
        return best
    }

    private fun readRuns(obj: JSONObject?): String {
        val runs = obj?.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return sb.toString()
    }

    private fun fetchFallbackQueries(query: String): List<String> {
        return try {
            val q = URLEncoder.encode(query, "UTF-8")
            val url = URL("https://suggestqueries-clients6.youtube.com/complete/search?client=youtube&ds=yt&q=$q")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 4_000
                setRequestProperty("User-Agent", WEB_UA)
            }
            if (conn.responseCode !in 200..299) return emptyList()
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val start = text.indexOf('[')
            val end = text.lastIndexOf(']')
            if (start < 0 || end <= start) return emptyList()
            val arr = JSONArray(text.substring(start, end + 1)).optJSONArray(1) ?: return emptyList()
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val cand = arr.optJSONArray(i)?.optString(0)?.trim().orEmpty()
                if (cand.isNotEmpty()) out += cand
                if (out.size >= 8) break
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }
}
