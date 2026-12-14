package com.mayureshraval.accessnav.media

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSession
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import com.mayureshraval.accessnav.media.YtMusicBrowseLogic.MediaSource
import com.mayureshraval.accessnav.media.YtMusicBrowseLogic.TrackEntry
import com.mayureshraval.accessnav.util.AppLog
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * Handles album cover loading/caching, on-device YT Music playback history,
 * live MediaSession queue extraction, and optional Android [MediaBrowser]
 * browsing for YouTube Music / active players.
 */
object YtMusicBrowser {

    private const val HISTORY_FILE = "yt_music_recent.txt"
    private const val ART_DIR = "yt_music_art"
    private const val MAX_ART_PX = 320
    private const val MAX_SAVE_ART_PX = 240
    private const val MAX_SAVED_FILES = 36

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(3)
    private val artCache = LruCache<String, Bitmap>(48)
    private val inFlightKeys = HashSet<String>()
    private val artListeners = HashMap<String, MutableList<(Bitmap?) -> Unit>>()
    private val notifArtByKey = HashMap<String, Bitmap>()

    private var historyLoaded = false
    private var historyList: List<TrackEntry> = emptyList()

    private var activeBrowser: MediaBrowser? = null
    private var activeBrowserPkg: String? = null
    private var browserItems: List<TrackEntry> = emptyList()
    private var browserFolders: List<TrackEntry> = emptyList()
    private var browserCurrentParent: String? = null
    private val browserParentStack = ArrayList<Pair<String, String>>() // (parentId, label)

    @Volatile
    var browserConnected: Boolean = false
        private set

    @Volatile
    var browserRejected: Boolean = false
        private set

    @Volatile
    var browserStatusNote: String? = null
        private set

    data class CatalogSnapshot(
        val items: List<TrackEntry>,
        val folders: List<TrackEntry>,
        val currentFolderTitle: String?,
        val canGoBack: Boolean,
        val browserConnected: Boolean,
        val browserRejected: Boolean,
        val queueCount: Int,
        val historyCount: Int,
        val statusNote: String?,
    )

    fun extractMetadataArt(meta: MediaMetadata?): Bitmap? {
        if (meta == null) return null
        return meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: meta.description?.iconBitmap
    }

    fun extractMetadataArtUri(meta: MediaMetadata?): String? {
        if (meta == null) return null
        return meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)?.takeIf { it.isNotBlank() }
            ?: meta.getString(MediaMetadata.METADATA_KEY_ART_URI)?.takeIf { it.isNotBlank() }
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)?.takeIf { it.isNotBlank() }
            ?: meta.description?.iconUri?.toString()?.takeIf { it.isNotBlank() }
    }

    fun cacheNotificationArt(key: String, bmp: Bitmap?) {
        if (bmp == null || bmp.isRecycled) return
        val scaled = scaleSquareOrFit(bmp, MAX_ART_PX)
        synchronized(artCache) {
            notifArtByKey[key] = scaled
            artCache.put(key, scaled)
        }
    }

    fun lookupCachedArt(key: String?): Bitmap? {
        if (key.isNullOrBlank()) return null
        synchronized(artCache) {
            artCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }
            notifArtByKey[key]?.takeIf { !it.isRecycled }?.let { return it }
        }
        return null
    }

    fun loadArtAsync(
        context: Context,
        artKey: String,
        inlineBitmap: Bitmap?,
        artUri: String?,
        artFileKey: String?,
        onLoaded: (Bitmap?) -> Unit,
    ) {
        val appCtx = context.applicationContext
        if (inlineBitmap != null && !inlineBitmap.isRecycled) {
            val scaled = scaleSquareOrFit(inlineBitmap, MAX_ART_PX)
            synchronized(artCache) { artCache.put(artKey, scaled) }
            if (!artFileKey.isNullOrBlank()) {
                io.execute { saveArtFileIfMissing(appCtx, artFileKey, scaled) }
            }
            onLoaded(scaled)
            return
        }

        lookupCachedArt(artKey)?.let {
            onLoaded(it)
            return
        }
        if (!artFileKey.isNullOrBlank()) {
            lookupCachedArt(artFileKey)?.let {
                synchronized(artCache) { artCache.put(artKey, it) }
                onLoaded(it)
                return
            }
        }

        val needFetch = synchronized(artListeners) {
            artListeners.getOrPut(artKey) { ArrayList() }.add(onLoaded)
            inFlightKeys.add(artKey)
        }
        if (!needFetch) return

        io.execute {
            var decoded: Bitmap? = null
            if (!artFileKey.isNullOrBlank()) {
                decoded = loadArtFile(appCtx, artFileKey)
            }
            if (decoded == null && !artUri.isNullOrBlank()) {
                decoded = decodeUriBitmap(appCtx, artUri)
                if (decoded != null && !artFileKey.isNullOrBlank()) {
                    saveArtFileIfMissing(appCtx, artFileKey, decoded)
                }
            }
            if (decoded != null) {
                synchronized(artCache) {
                    artCache.put(artKey, decoded)
                    if (!artFileKey.isNullOrBlank()) artCache.put(artFileKey, decoded)
                }
            }
            val callbacks = synchronized(artListeners) {
                inFlightKeys.remove(artKey)
                artListeners.remove(artKey).orEmpty()
            }
            main.post {
                callbacks.forEach { it(decoded) }
            }
        }
    }

    fun recordPlayedTrack(
        context: Context,
        title: String,
        artist: String,
        pkg: String?,
        artUri: String?,
        inlineBitmap: Bitmap?,
    ) {
        if (!YtMusicBrowseLogic.isRecordableTrack(title, artist, pkg)) return
        val appCtx = context.applicationContext
        ensureHistoryLoaded(appCtx)
        val fileKey = YtMusicBrowseLogic.safeArtFileKey(title, artist)
        val entry = TrackEntry(
            id = YtMusicBrowseLogic.normalizeKey(title, artist),
            title = title.trim(),
            artist = artist.trim(),
            artUri = artUri,
            source = MediaSource.RECENT_HISTORY,
            pkg = pkg,
            artFileKey = fileKey,
            updatedAtMs = System.currentTimeMillis(),
        )
        historyList = YtMusicBrowseLogic.upsertRecent(historyList, entry, maxSize = 24)
        val snapshot = historyList
        io.execute {
            saveHistoryFile(appCtx, snapshot)
            if (inlineBitmap != null && !inlineBitmap.isRecycled) {
                saveArtFileIfMissing(appCtx, fileKey, inlineBitmap)
            } else if (!artUri.isNullOrBlank() && !File(File(appCtx.filesDir, ART_DIR), fileKey).exists()) {
                decodeUriBitmap(appCtx, artUri)?.let { bmp ->
                    synchronized(artCache) {
                        artCache.put(fileKey, bmp)
                        artCache.put(artUri, bmp)
                    }
                    saveArtFileIfMissing(appCtx, fileKey, bmp)
                }
            }
        }
    }

    fun readQueueTracks(ctrl: MediaController?): List<TrackEntry> {
        if (ctrl == null) return emptyList()
        val queue: List<MediaSession.QueueItem> = runCatching { ctrl.queue }.getOrNull().orEmpty()
        if (queue.isEmpty()) return emptyList()
        val out = ArrayList<TrackEntry>(queue.size)
        for (item in queue) {
            val desc = item.description ?: continue
            val title = desc.title?.toString()?.trim().orEmpty()
            if (title.isBlank()) continue
            val artist = desc.subtitle?.toString()?.trim().orEmpty()
                .ifBlank { desc.description?.toString()?.trim().orEmpty() }
            val artUri = desc.iconUri?.toString()?.takeIf { it.isNotBlank() }
            val inline = desc.iconBitmap
            val fileKey = YtMusicBrowseLogic.safeArtFileKey(title, artist)
            val key = "q:${item.queueId}:${YtMusicBrowseLogic.normalizeKey(title, artist)}"
            if (inline != null && !inline.isRecycled) {
                synchronized(artCache) { artCache.put(key, scaleSquareOrFit(inline, MAX_ART_PX)) }
            }
            out += TrackEntry(
                id = key,
                title = title,
                artist = artist,
                artUri = artUri,
                queueId = item.queueId,
                source = MediaSource.SESSION_QUEUE,
                pkg = ctrl.packageName,
                artFileKey = fileKey,
            )
        }
        return out
    }

    fun snapshotCatalog(context: Context, activeCtrl: MediaController?): CatalogSnapshot {
        ensureHistoryLoaded(context.applicationContext)
        val queue = readQueueTracks(activeCtrl)
        val merged = YtMusicBrowseLogic.mergeBrowseCatalog(
            browserItems = browserItems,
            queueItems = queue,
            historyItems = historyList,
            maxItems = 36,
        )
        return CatalogSnapshot(
            items = merged,
            folders = browserFolders,
            currentFolderTitle = browserParentStack.lastOrNull()?.second,
            canGoBack = browserParentStack.isNotEmpty(),
            browserConnected = browserConnected,
            browserRejected = browserRejected,
            queueCount = queue.size,
            historyCount = historyList.size,
            statusNote = browserStatusNote,
        )
    }

    fun connectAndRefreshBrowser(
        context: Context,
        preferredPkg: String?,
        onUpdated: () -> Unit,
    ) {
        val appCtx = context.applicationContext
        val svc = findMediaBrowserService(appCtx, preferredPkg)
        if (svc == null) {
            browserConnected = false
            browserRejected = false
            browserStatusNote = null
            main.post { onUpdated() }
            return
        }

        val current = activeBrowser
        if (current != null && current.isConnected && activeBrowserPkg == svc.packageName) {
            val parent = browserCurrentParent ?: runCatching { current.root }.getOrNull()
            if (!parent.isNullOrBlank()) {
                subscribeFolder(appCtx, current, parent, onUpdated)
                return
            }
        }

        disconnectBrowser()
        activeBrowserPkg = svc.packageName
        browserRejected = false
        browserConnected = false
        browserStatusNote = "Connecting to YouTube Music…"

        val hints = Bundle().apply {
            putBoolean("android.service.media.extra.OFFLINE", false)
            putInt("android.media.browse.CONTENT_STYLE_SUPPORTED", 1)
        }
        var timeoutFired = false
        val timeout = Runnable {
            timeoutFired = true
            if (!browserConnected) {
                browserRejected = true
                browserStatusNote = null
                onUpdated()
            }
        }
        main.postDelayed(timeout, 1_500L)

        var browserRef: MediaBrowser? = null
        val cb = object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                main.removeCallbacks(timeout)
                if (timeoutFired) return
                val b = browserRef ?: return
                val root = runCatching { b.root }.getOrNull()
                if (root.isNullOrBlank()) {
                    browserConnected = false
                    browserRejected = true
                    browserStatusNote = null
                    onUpdated()
                    return
                }
                browserConnected = true
                browserRejected = false
                browserStatusNote = null
                browserParentStack.clear()
                browserCurrentParent = root
                subscribeFolder(appCtx, b, root, onUpdated)
            }

            override fun onConnectionFailed() {
                main.removeCallbacks(timeout)
                browserConnected = false
                browserRejected = true
                browserItems = emptyList()
                browserFolders = emptyList()
                browserStatusNote = null
                AppLog.d("Music", "MediaBrowser rejected by ${svc.packageName} (package signature ACL)")
                onUpdated()
            }

            override fun onConnectionSuspended() {
                main.removeCallbacks(timeout)
                browserConnected = false
                browserStatusNote = null
                onUpdated()
            }
        }
        try {
            val mb = MediaBrowser(appCtx, svc, cb, hints)
            browserRef = mb
            activeBrowser = mb
            mb.connect()
        } catch (e: Exception) {
            main.removeCallbacks(timeout)
            browserConnected = false
            browserRejected = true
            browserStatusNote = null
            AppLog.d("Music", "MediaBrowser connect failed: ${e.message}")
            onUpdated()
        }
    }

    fun openBrowserFolder(context: Context, folderId: String, title: String, onUpdated: () -> Unit) {
        val b = activeBrowser
        if (b == null || !b.isConnected) {
            connectAndRefreshBrowser(context, activeBrowserPkg, onUpdated)
            return
        }
        browserParentStack += folderId to title
        browserCurrentParent = folderId
        subscribeFolder(context.applicationContext, b, folderId, onUpdated)
    }

    fun goBackBrowserFolder(context: Context, onUpdated: () -> Unit) {
        val b = activeBrowser
        if (b == null || !b.isConnected || browserParentStack.isEmpty()) return
        browserParentStack.removeAt(browserParentStack.lastIndex)
        val target = browserParentStack.lastOrNull()?.first ?: runCatching { b.root }.getOrNull() ?: return
        browserCurrentParent = target
        subscribeFolder(context.applicationContext, b, target, onUpdated)
    }

    fun disconnectBrowser() {
        runCatching { activeBrowser?.disconnect() }
        activeBrowser = null
        browserConnected = false
    }

    fun playEntry(
        context: Context,
        entry: TrackEntry,
        activeCtrl: MediaController?,
        onFolderNavigated: (() -> Unit)? = null,
    ) {
        if (entry.browsable && !entry.mediaId.isNullOrBlank()) {
            openBrowserFolder(context, entry.mediaId, entry.title) {
                onFolderNavigated?.invoke()
            }
            return
        }
        val mid = entry.mediaId
        if (entry.source == MediaSource.MEDIA_BROWSER && !mid.isNullOrBlank()) {
            val b = activeBrowser
            val token = if (b != null && b.isConnected) runCatching { b.sessionToken }.getOrNull() else null
            if (token != null) {
                val ctrl = MediaController(context.applicationContext, token)
                ctrl.transportControls.playFromMediaId(mid, null)
                return
            }
            if (activeCtrl != null) {
                activeCtrl.transportControls.playFromMediaId(mid, null)
                return
            }
        }
        val qid = entry.queueId
        if (qid != null && activeCtrl != null) {
            activeCtrl.transportControls.skipToQueueItem(qid)
            return
        }

        val query = listOf(entry.title, entry.artist)
            .filter { it.isNotBlank() && !it.startsWith("com.") }
            .joinToString(" ")
            .trim()
        if (query.isEmpty()) {
            MusicControl.openYtMusicApp(context)
            return
        }
        playQueryInYtMusic(context, query, entry.title, entry.artist, activeCtrl)
    }

    fun playQueryInYtMusic(
        context: Context,
        query: String,
        titleHint: String? = null,
        artistHint: String? = null,
        activeCtrl: MediaController? = null,
    ) {
        val clean = query.trim()
        if (clean.isEmpty()) return

        // Try MediaController transport playFromSearch when YT Music owns the active session.
        if (activeCtrl != null && activeCtrl.packageName == MusicControl.YT_MUSIC_PKG) {
            val extras = Bundle().apply {
                putString(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio")
                if (!titleHint.isNullOrBlank()) putString(MediaStore.EXTRA_MEDIA_TITLE, titleHint)
                if (!artistHint.isNullOrBlank()) putString(MediaStore.EXTRA_MEDIA_ARTIST, artistHint)
            }
            val started = runCatching {
                activeCtrl.transportControls.playFromSearch(clean, extras)
                true
            }.getOrDefault(false)
            if (started) return
        }

        // Launch Android's standard media search action straight into YouTube Music.
        val searchIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            setPackage(MusicControl.YT_MUSIC_PKG)
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio")
            putExtra("query", clean)
            if (!titleHint.isNullOrBlank()) putExtra(MediaStore.EXTRA_MEDIA_TITLE, titleHint)
            if (!artistHint.isNullOrBlank()) putExtra(MediaStore.EXTRA_MEDIA_ARTIST, artistHint)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (runCatching { context.startActivity(searchIntent); true }.getOrDefault(false)) return

        val encoded = URLEncoder.encode(clean, "UTF-8")
        val deep = Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/search?q=$encoded")).apply {
            setPackage(MusicControl.YT_MUSIC_PKG)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(deep); true }.getOrDefault(false)) return

        MusicControl.openYtMusicApp(context)
    }

    private fun subscribeFolder(
        appCtx: Context,
        browser: MediaBrowser,
        parentId: String,
        onUpdated: () -> Unit,
    ) {
        runCatching { browser.unsubscribe(parentId) }
        browser.subscribe(parentId, object : MediaBrowser.SubscriptionCallback() {
            override fun onChildrenLoaded(parent: String, children: List<MediaBrowser.MediaItem>) {
                val folders = ArrayList<TrackEntry>()
                val playable = ArrayList<TrackEntry>()
                for (item in children) {
                    val desc = item.description ?: continue
                    val title = desc.title?.toString()?.trim().orEmpty()
                    if (title.isBlank()) continue
                    val artist = desc.subtitle?.toString()?.trim().orEmpty()
                        .ifBlank { desc.description?.toString()?.trim().orEmpty() }
                    val mid = item.mediaId ?: desc.mediaId
                    val uri = desc.iconUri?.toString()?.takeIf { it.isNotBlank() }
                    val inline = desc.iconBitmap
                    val key = "mb:${mid ?: title}:$artist"
                    if (inline != null && !inline.isRecycled) {
                        synchronized(artCache) { artCache.put(key, scaleSquareOrFit(inline, MAX_ART_PX)) }
                    }
                    val entry = TrackEntry(
                        id = key,
                        title = title,
                        artist = artist,
                        artUri = uri,
                        mediaId = mid,
                        browsable = item.isBrowsable && !item.isPlayable,
                        source = MediaSource.MEDIA_BROWSER,
                        pkg = activeBrowserPkg,
                        artFileKey = YtMusicBrowseLogic.safeArtFileKey(title, artist),
                    )
                    if (item.isPlayable) {
                        playable += entry
                    } else if (item.isBrowsable) {
                        folders += entry
                    }
                }

                browserFolders = folders
                browserItems = playable
                // At root, if YT Music only returns top-level folder tabs ("Speed dial", "Library", etc.),
                // automatically expand the first 2 tabs so the 3-column grid opens populated!
                if (playable.isEmpty() && folders.isNotEmpty() && browserParentStack.isEmpty()) {
                    expandRootTabs(appCtx, browser, folders.take(2), onUpdated)
                } else {
                    if (playable.isEmpty() && folders.isNotEmpty()) {
                        browserItems = folders
                    }
                    onUpdated()
                }
            }

            override fun onError(parent: String) {
                onUpdated()
            }
        })
    }

    private fun expandRootTabs(
        appCtx: Context,
        browser: MediaBrowser,
        tabs: List<TrackEntry>,
        onUpdated: () -> Unit,
    ) {
        val collected = ArrayList<TrackEntry>()
        var remaining = tabs.size
        for (tab in tabs) {
            val fid = tab.mediaId
            if (fid.isNullOrBlank()) {
                remaining--
                if (remaining <= 0) {
                    browserItems = if (collected.isNotEmpty()) collected else browserFolders
                    onUpdated()
                }
                continue
            }
            browser.subscribe(fid, object : MediaBrowser.SubscriptionCallback() {
                override fun onChildrenLoaded(parent: String, children: List<MediaBrowser.MediaItem>) {
                    for (child in children.take(18)) {
                        val desc = child.description ?: continue
                        val title = desc.title?.toString()?.trim().orEmpty()
                        if (title.isBlank()) continue
                        val artist = desc.subtitle?.toString()?.trim().orEmpty()
                        val mid = child.mediaId ?: desc.mediaId
                        val uri = desc.iconUri?.toString()?.takeIf { it.isNotBlank() }
                        val inline = desc.iconBitmap
                        val key = "mb:${mid ?: title}:$artist"
                        if (inline != null && !inline.isRecycled) {
                            synchronized(artCache) { artCache.put(key, scaleSquareOrFit(inline, MAX_ART_PX)) }
                        }
                        collected += TrackEntry(
                            id = key,
                            title = title,
                            artist = artist,
                            artUri = uri,
                            mediaId = mid,
                            browsable = child.isBrowsable && !child.isPlayable,
                            source = MediaSource.MEDIA_BROWSER,
                            pkg = activeBrowserPkg,
                            artFileKey = YtMusicBrowseLogic.safeArtFileKey(title, artist),
                        )
                    }
                    remaining--
                    if (remaining <= 0) {
                        browserItems = if (collected.isNotEmpty()) collected else browserFolders
                        onUpdated()
                    }
                }

                override fun onError(parent: String) {
                    remaining--
                    if (remaining <= 0) {
                        browserItems = if (collected.isNotEmpty()) collected else browserFolders
                        onUpdated()
                    }
                }
            })
        }
    }

    private fun findMediaBrowserService(ctx: Context, preferredPkg: String?): ComponentName? {
        val pm = ctx.packageManager
        val intent = Intent("android.media.browse.MediaBrowserService")
        val services = runCatching { pm.queryIntentServices(intent, 0) }.getOrNull().orEmpty()
        if (services.isEmpty()) return null
        val ytMatch = services.firstOrNull { it.serviceInfo?.packageName == MusicControl.YT_MUSIC_PKG }
        val activeMatch = preferredPkg?.let { pkg -> services.firstOrNull { it.serviceInfo?.packageName == pkg } }
        val target = ytMatch ?: activeMatch ?: return null
        val info = target.serviceInfo ?: return null
        return ComponentName(info.packageName, info.name)
    }

    private fun ensureHistoryLoaded(appCtx: Context) {
        if (historyLoaded) return
        historyLoaded = true
        val file = File(appCtx.filesDir, HISTORY_FILE)
        if (!file.exists()) return
        historyList = runCatching {
            YtMusicBrowseLogic.deserializeHistory(file.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
    }

    private fun saveHistoryFile(appCtx: Context, items: List<TrackEntry>) {
        runCatching {
            File(appCtx.filesDir, HISTORY_FILE).writeText(
                YtMusicBrowseLogic.serializeHistory(items),
                Charsets.UTF_8,
            )
        }
    }

    private fun loadArtFile(appCtx: Context, artFileKey: String): Bitmap? {
        val f = File(File(appCtx.filesDir, ART_DIR), artFileKey)
        if (!f.exists()) return null
        return runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull()
    }

    private fun saveArtFileIfMissing(appCtx: Context, artFileKey: String, bmp: Bitmap) {
        runCatching {
            val dir = File(appCtx.filesDir, ART_DIR)
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, artFileKey)
            if (outFile.exists() && outFile.length() > 0L) return
            val scaled = scaleSquareOrFit(bmp, MAX_SAVE_ART_PX)
            outFile.outputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 86, out)
            }
            pruneOldArtFiles(dir)
        }
    }

    private fun pruneOldArtFiles(dir: File) {
        val files = dir.listFiles() ?: return
        if (files.size <= MAX_SAVED_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_SAVED_FILES)
            .forEach { runCatching { it.delete() } }
    }

    private fun decodeUriBitmap(appCtx: Context, uriStr: String): Bitmap? {
        return try {
            val parsed = Uri.parse(uriStr)
            val bytes = when (parsed.scheme?.lowercase()) {
                "http", "https" -> {
                    val conn = (URL(uriStr).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5_000
                        readTimeout = 6_000
                        instanceFollowRedirects = true
                    }
                    if (conn.responseCode !in 200..299) null
                    else conn.inputStream.use { it.readBytes() }
                }
                else -> appCtx.contentResolver.openInputStream(parsed)?.use { it.readBytes() }
            } ?: return null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (maxDim / sample > MAX_ART_PX * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            scaleSquareOrFit(bmp, MAX_ART_PX)
        } catch (_: Exception) {
            null
        }
    }

    private fun scaleSquareOrFit(bmp: Bitmap, maxSide: Int): Bitmap {
        val w = bmp.width
        val h = bmp.height
        if (w <= maxSide && h <= maxSide) return bmp
        val scale = maxSide.toFloat() / maxOf(w, h).toFloat()
        val nw = (w * scale).toInt().coerceAtLeast(1)
        val nh = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, nw, nh, true)
    }
}
