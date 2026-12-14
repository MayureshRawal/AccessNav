package com.mayureshraval.accessnav.media

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.mayureshraval.accessnav.alerts.AlertTracker
import com.mayureshraval.accessnav.nav.MapsNavListener
import com.mayureshraval.accessnav.ui.Palette
import com.mayureshraval.accessnav.ui.Ui

/**
 * In-app music controls for Spotify, YouTube Music, or any active Android
 * media app. Reads current track & playback state from [MediaSessionManager]
 * (reusing [MapsNavListener] notification access) and falls back cleanly to
 * hardware media key events via [AudioManager] if no session is readable.
 */
object MusicControl {

    const val YT_MUSIC_PKG = "com.google.android.apps.youtube.music"

    data class TrackState(
        val title: String,
        val artist: String,
        val playing: Boolean,
        val hasSession: Boolean,
        val pkg: String? = null,
        val albumArt: Bitmap? = null,
        val artUri: String? = null,
        val artKey: String? = null,
        val durationMs: Long = 0L,
        val positionMs: Long = 0L,
        val playbackSpeed: Float = 1f,
        val positionAtMs: Long = 0L,
    )

    private var appCtx: Context? = null
    private var sessionMgr: MediaSessionManager? = null
    private var activeCtrl: MediaController? = null
    private var listenerAttached = false
    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<(TrackState) -> Unit>()

    @Volatile
    var current: TrackState = TrackState("Music Ready", "Tap ▶ to play or Browse", false, false)
        private set

    fun activeController(): MediaController? = activeCtrl

    private val ctrlCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = refreshState()
        override fun onMetadataChanged(metadata: MediaMetadata?) = refreshState()
        override fun onQueueChanged(queue: MutableList<android.media.session.MediaSession.QueueItem>?) = refreshState()
        override fun onSessionDestroyed() = attachPrimarySession()
    }

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener {
        attachPrimarySession()
    }

    fun startListening(context: Context, onChange: (TrackState) -> Unit) {
        appCtx = context.applicationContext
        listeners += onChange
        if (!listenerAttached) {
            listenerAttached = true
            val mgr = appCtx?.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            sessionMgr = mgr
            val comp = appCtx?.let { ComponentName(it, MapsNavListener::class.java) }
            if (mgr != null && comp != null) {
                runCatching { mgr.addOnActiveSessionsChangedListener(sessionsChanged, comp, main) }
            }
        }
        attachPrimarySession()
        onChange(current)
    }

    fun stopListening(onChange: (TrackState) -> Unit) {
        listeners -= onChange
        if (listeners.isEmpty() && listenerAttached) {
            listenerAttached = false
            runCatching { activeCtrl?.unregisterCallback(ctrlCallback) }
            activeCtrl = null
            runCatching { sessionMgr?.removeOnActiveSessionsChangedListener(sessionsChanged) }
        }
    }

    fun prev() {
        val c = activeCtrl
        if (c != null) c.transportControls.skipToPrevious()
        else sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        main.postDelayed({ refreshState() }, 250L)
    }

    fun togglePlayPause() {
        val c = activeCtrl
        if (c != null) {
            val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
            if (playing) c.transportControls.pause() else c.transportControls.play()
        } else {
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
        main.postDelayed({ refreshState() }, 250L)
    }

    fun next() {
        val c = activeCtrl
        if (c != null) c.transportControls.skipToNext()
        else sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
        main.postDelayed({ refreshState() }, 250L)
    }

    /** Opens YouTube Music app (or active music player / YT Music web fallback). */
    fun openYtMusicApp(context: Context) {
        val pm = context.packageManager
        val ytIntent = pm.getLaunchIntentForPackage(YT_MUSIC_PKG)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        if (ytIntent != null && runCatching { context.startActivity(ytIntent); true }.getOrDefault(false)) {
            return
        }
        val ytDeep = Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com")).apply {
            setPackage(YT_MUSIC_PKG)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(ytDeep); true }.getOrDefault(false)) {
            return
        }
        val ctrl = activeCtrl
        if (ctrl != null) {
            val sa = ctrl.sessionActivity
            if (sa != null && runCatching { sa.send(); true }.getOrDefault(false)) {
                return
            }
            val pkgLaunch = pm.getLaunchIntentForPackage(ctrl.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
            if (pkgLaunch != null && runCatching { context.startActivity(pkgLaunch); true }.getOrDefault(false)) return
        }
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (!runCatching { context.startActivity(web); true }.getOrDefault(false)) {
            Toast.makeText(context, "YouTube Music is not installed", Toast.LENGTH_SHORT).show()
        }
    }

    private fun sendMediaKey(keyCode: Int) {
        val am = appCtx?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }

    private fun attachPrimarySession() {
        val ctx = appCtx ?: return
        val mgr = sessionMgr ?: return
        val comp = ComponentName(ctx, MapsNavListener::class.java)
        val sessions = try {
            mgr.getActiveSessions(comp)
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        val chosen = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.firstOrNull()
        if (chosen != activeCtrl) {
            runCatching { activeCtrl?.unregisterCallback(ctrlCallback) }
            activeCtrl = chosen
            runCatching { chosen?.registerCallback(ctrlCallback, main) }
        }
        refreshState()
    }

    fun onMediaNotification(context: Context, pkg: String, notif: Notification) {
        if (pkg in AlertTracker.SMS_PACKAGES) return
        val icon = notif.getLargeIcon() ?: return
        val drawable = runCatching { icon.loadDrawable(context) }.getOrNull() ?: return
        val bmp = if (drawable is BitmapDrawable && drawable.bitmap != null) {
            drawable.bitmap
        } else {
            val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 192
            val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 192
            Bitmap.createBitmap(w.coerceAtMost(320), h.coerceAtMost(320), Bitmap.Config.ARGB_8888).also { out ->
                val canvas = Canvas(out)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
            }
        }
        YtMusicBrowser.cacheNotificationArt("pkg:$pkg", bmp)
        val snap = current
        if (snap.pkg == pkg && (snap.albumArt == null || snap.albumArt.isRecycled)) {
            if (!snap.artKey.isNullOrBlank()) {
                YtMusicBrowser.cacheNotificationArt(snap.artKey, bmp)
            }
            val updated = snap.copy(albumArt = bmp)
            current = updated
            main.post { listeners.toList().forEach { it(updated) } }
        }
    }

    private fun refreshState() {
        val ctx = appCtx
        val c = activeCtrl
        val nextState = if (c == null) {
            val am = ctx?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val playing = runCatching { am?.isMusicActive == true }.getOrDefault(false)
            TrackState(
                title = if (playing) "Audio Playing" else "YouTube Music",
                artist = if (playing) "Spotify / YT Music / Media" else "Tap Browse or ▶ to play",
                playing = playing,
                hasSession = false,
            )
        } else {
            val meta = c.metadata
            val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
                .ifBlank { meta?.description?.title?.toString().orEmpty() }
                .ifBlank { "Music Player" }
            val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty()
                .ifBlank { meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.trim().orEmpty() }
                .ifBlank { c.packageName }
            val pb = c.playbackState
            val playing = pb?.state == PlaybackState.STATE_PLAYING
            val durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
            val positionMs = pb?.position?.coerceAtLeast(0L) ?: 0L
            val speed = pb?.playbackSpeed?.takeIf { it > 0f } ?: 1f
            val posAtMs = pb?.lastPositionUpdateTime?.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()

            val inlineArt = YtMusicBrowser.extractMetadataArt(meta)
            val artUri = YtMusicBrowser.extractMetadataArtUri(meta)
            val key = YtMusicBrowseLogic.normalizeKey(title, artist)
            val artKey = artUri ?: "track:$key"
            val fileKey = YtMusicBrowseLogic.safeArtFileKey(title, artist)
            val pkg = c.packageName

            if (ctx != null && YtMusicBrowseLogic.isRecordableTrack(title, artist, pkg)) {
                YtMusicBrowser.recordPlayedTrack(ctx, title, artist, pkg, artUri, inlineArt)
            }

            val immediateArt = inlineArt
                ?: YtMusicBrowser.lookupCachedArt(artKey)
                ?: YtMusicBrowser.lookupCachedArt(fileKey)
                ?: YtMusicBrowser.lookupCachedArt("pkg:$pkg")

            val baseState = TrackState(
                title = title,
                artist = artist,
                playing = playing,
                hasSession = true,
                pkg = pkg,
                albumArt = immediateArt,
                artUri = artUri,
                artKey = artKey,
                durationMs = durationMs,
                positionMs = positionMs,
                playbackSpeed = speed,
                positionAtMs = posAtMs,
            )

            if (ctx != null && immediateArt == null && (artUri != null || YtMusicBrowseLogic.isRecordableTrack(title, artist, pkg))) {
                YtMusicBrowser.loadArtAsync(ctx, artKey, null, artUri, fileKey) { decoded ->
                    if (decoded != null && !decoded.isRecycled && current.artKey == artKey) {
                        val patched = current.copy(albumArt = decoded)
                        current = patched
                        listeners.toList().forEach { it(patched) }
                    }
                }
            }
            baseState
        }
        current = nextState
        val snapshot = listeners.toList()
        snapshot.forEach { it(nextState) }
    }

    /** Circular YouTube Music emblem (#FF0033 circle + white ring + play triangle). */
    class YtMusicIconView(context: Context, dp: (Int) -> Int, private val boxDp: Int = 30) : View(context) {
        private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF0033") }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
        }
        private val triPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val triPath = Path()
        private val sizePx = dp(boxDp)

        init {
            ringPaint.strokeWidth = dp(2).toFloat().coerceAtLeast(2f)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(sizePx, sizePx)
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val r = minOf(cx, cy) * 0.92f
            canvas.drawCircle(cx, cy, r, redPaint)
            canvas.drawCircle(cx, cy, r * 0.62f, ringPaint)
            val tr = r * 0.34f
            triPath.reset()
            triPath.moveTo(cx - tr * 0.45f, cy - tr * 0.72f)
            triPath.lineTo(cx + tr * 0.85f, cy)
            triPath.lineTo(cx - tr * 0.45f, cy + tr * 0.72f)
            triPath.close()
            canvas.drawPath(triPath, triPaint)
        }
    }

    /** Custom crisp geometric Canvas button for Prev / Play / Pause / Next (avoids boxy OS emojis). */
    private class MediaGlyphView(
        context: Context,
        private val dp: (Int) -> Int,
        private val glyph: Int,
        private val primary: Boolean,
    ) : View(context) {
        companion object {
            const val PREV = 0
            const val PLAY = 1
            const val PAUSE = 2
            const val NEXT = 3
        }

        private var activeGlyph = glyph
        private var ytBrandPrimary = false
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val path = Path()
        private val sizePx = dp(if (primary) 38 else 34)

        fun setGlyph(g: Int) {
            if (activeGlyph == g) return
            activeGlyph = g
            invalidate()
        }

        fun setPrimaryYtBrand(useYtRed: Boolean) {
            if (!primary || ytBrandPrimary == useYtRed) return
            ytBrandPrimary = useYtRed
            invalidate()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(sizePx, sizePx)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w * 0.5f
            val cy = h * 0.5f
            val radius = minOf(cx, cy) - dp(1)

            fillPaint.color = when {
                primary && ytBrandPrimary -> Color.parseColor("#E5192D")
                primary -> Palette.ACCENT
                else -> Palette.INSET
            }
            canvas.drawCircle(cx, cy, radius, fillPaint)
            if (!primary) {
                fillPaint.style = Paint.Style.STROKE
                fillPaint.strokeWidth = dp(1).toFloat()
                fillPaint.color = Palette.BORDER
                canvas.drawCircle(cx, cy, radius, fillPaint)
                fillPaint.style = Paint.Style.FILL
            }

            iconPaint.color = when {
                primary && ytBrandPrimary -> Color.WHITE
                primary -> Palette.ON_ACCENT
                else -> Palette.TEXT
            }
            iconPaint.style = Paint.Style.FILL

            when (activeGlyph) {
                PLAY -> {
                    val s = radius * 0.44f
                    path.reset()
                    path.moveTo(cx - s * 0.55f, cy - s * 0.95f)
                    path.lineTo(cx + s * 1.05f, cy)
                    path.lineTo(cx - s * 0.55f, cy + s * 0.95f)
                    path.close()
                    canvas.drawPath(path, iconPaint)
                }
                PAUSE -> {
                    val barW = radius * 0.24f
                    val barH = radius * 0.84f
                    val gap = radius * 0.18f
                    val cr = barW * 0.45f
                    rect.set(cx - gap - barW, cy - barH * 0.5f, cx - gap, cy + barH * 0.5f)
                    canvas.drawRoundRect(rect, cr, cr, iconPaint)
                    rect.set(cx + gap, cy - barH * 0.5f, cx + gap + barW, cy + barH * 0.5f)
                    canvas.drawRoundRect(rect, cr, cr, iconPaint)
                }
                PREV -> {
                    val s = radius * 0.36f
                    val barW = dp(2).toFloat().coerceAtLeast(2.5f)
                    rect.set(cx - s * 1.15f, cy - s * 0.9f, cx - s * 1.15f + barW, cy + s * 0.9f)
                    canvas.drawRoundRect(rect, barW * 0.5f, barW * 0.5f, iconPaint)
                    path.reset()
                    path.moveTo(cx + s * 0.95f, cy - s * 0.9f)
                    path.lineTo(cx - s * 0.65f, cy)
                    path.lineTo(cx + s * 0.95f, cy + s * 0.9f)
                    path.close()
                    canvas.drawPath(path, iconPaint)
                }
                NEXT -> {
                    val s = radius * 0.36f
                    val barW = dp(2).toFloat().coerceAtLeast(2.5f)
                    rect.set(cx + s * 1.15f - barW, cy - s * 0.9f, cx + s * 1.15f, cy + s * 0.9f)
                    canvas.drawRoundRect(rect, barW * 0.5f, barW * 0.5f, iconPaint)
                    path.reset()
                    path.moveTo(cx - s * 0.95f, cy - s * 0.9f)
                    path.lineTo(cx + s * 0.65f, cy)
                    path.lineTo(cx - s * 0.95f, cy + s * 0.9f)
                    path.close()
                    canvas.drawPath(path, iconPaint)
                }
            }
        }
    }

    /** Slim top edge progress line mirroring the YT Music mini-player bar. */
    private class ProgressBarView(context: Context, dp: (Int) -> Int) : View(context) {
        private val trackPaint = Paint().apply { color = Palette.BORDER }
        private val fillPaint = Paint().apply { color = Color.parseColor("#FF0033") }
        private val heightPx = dp(3).coerceAtLeast(3)
        private var fraction = 0f

        fun setFraction(value: Float, useYtRed: Boolean) {
            val clamped = value.coerceIn(0f, 1f)
            fillPaint.color = if (useYtRed) Color.parseColor("#FF0033") else Palette.ACCENT
            if (kotlin.math.abs(clamped - fraction) < 0.002f) return
            fraction = clamped
            invalidate()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), heightPx)
        }

        override fun onDraw(canvas: Canvas) {
            if (fraction <= 0f) return
            val w = width.toFloat()
            val h = height.toFloat()
            canvas.drawRect(0f, 0f, w, h, trackPaint)
            canvas.drawRect(0f, 0f, w * fraction, h, fillPaint)
        }
    }

    /** Creates a compact player strip with album cover + Browse sheet usable in [MapsScreen] and [RideScreen]. */
    class Strip(private val ui: Ui, private val floatingOverlay: Boolean) {
        private var lastState: TrackState = current
        private val stripHandler = Handler(Looper.getMainLooper())
        private val progressTick = object : Runnable {
            override fun run() {
                updateProgressBar()
                if (lastState.playing && lastState.durationMs > 0L && view.isAttachedToWindow) {
                    stripHandler.postDelayed(this, 1_000L)
                }
            }
        }

        private val progressLine = ProgressBarView(ui.ctx, ui::dp)
        private val coverRadiusPx = ui.dp(10).toFloat()
        private val coverArtView = ImageView(ui.ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            contentDescription = "Album cover"
        }
        private val ytBadgeFallback = YtMusicIconView(ui.ctx, ui::dp, 42).apply {
            contentDescription = "Open YouTube Music"
        }
        private val coverBox = FrameLayout(ui.ctx).apply {
            background = ui.rounded(Palette.INSET, 10, Palette.BORDER)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, coverRadiusPx)
                }
            }
            clipToOutline = true
            isClickable = true
            isFocusable = true
            setOnClickListener { openYtMusicApp(ui.ctx) }
            addView(ytBadgeFallback, FrameLayout.LayoutParams(ui.dp(42), ui.dp(42), Gravity.CENTER))
            addView(coverArtView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        private val titleView = ui.text("YouTube Music", 13.5f, Palette.TEXT, Ui.Weight.BOLD).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val artistView = ui.text("Tap Browse or ▶ to play", 11.5f, Palette.MUTED).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val openYtPill = ui.text("YT ↗", 10.5f, Palette.ACCENT_SOFT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4))
            background = ui.pressable(Palette.ACCENT_BG, 8)
            isClickable = true
            isFocusable = true
            setOnClickListener { openYtMusicApp(ui.ctx) }
        }
        private val browsePill = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.pressable(Palette.INSET, 10, Palette.BORDER)
            setPadding(ui.dp(8), ui.dp(4), ui.dp(10), ui.dp(4))
            isClickable = true
            isFocusable = true
            contentDescription = "Browse YouTube Music tracks"
            setOnClickListener { YtMusicBrowseSheet(ui.ctx, ui).show() }
            addView(
                YtMusicIconView(ui.ctx, ui::dp, 18),
                LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)).apply { marginEnd = ui.dp(6) },
            )
            addView(ui.text("Browse ▾", 11.5f, Palette.TEXT_SOFT, Ui.Weight.BOLD))
        }
        private val prevBtn = MediaGlyphView(ui.ctx, ui::dp, MediaGlyphView.PREV, primary = false).apply {
            contentDescription = "Previous track"
            isClickable = true
            isFocusable = true
            setOnClickListener { prev() }
        }
        private val playBtn = MediaGlyphView(ui.ctx, ui::dp, MediaGlyphView.PLAY, primary = true).apply {
            contentDescription = "Play or pause"
            isClickable = true
            isFocusable = true
            setOnClickListener { togglePlayPause() }
        }
        private val nextBtn = MediaGlyphView(ui.ctx, ui::dp, MediaGlyphView.NEXT, primary = false).apply {
            contentDescription = "Next track"
            isClickable = true
            isFocusable = true
            setOnClickListener { next() }
        }

        private val metaArea = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ui.dp(44)
            isClickable = true
            isFocusable = true
            setPadding(0, ui.dp(1), ui.dp(4), ui.dp(1))
            setOnClickListener { YtMusicBrowseSheet(ui.ctx, ui).show() }
            addView(coverBox, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)).apply { marginEnd = ui.dp(10) })
            addView(
                ui.vstack(1, titleView, artistView),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        }

        private val topRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(metaArea, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = ui.dp(8)
            })
            addView(prevBtn, LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)).apply { marginEnd = ui.dp(6) })
            addView(playBtn, LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)).apply { marginEnd = ui.dp(6) })
            addView(nextBtn, LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)))
        }

        private val browseRow = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(browsePill)
            addView(View(ui.ctx), LinearLayout.LayoutParams(0, 1, 1f))
            addView(openYtPill)
        }

        val view: LinearLayout = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.VERTICAL
            val bg = if (floatingOverlay) {
                (Palette.SHEET and 0x00FFFFFF) or (0xF2 shl 24)
            } else {
                Palette.SURFACE
            }
            background = ui.rounded(bg, 20, Palette.BORDER)
            if (floatingOverlay) elevation = ui.dp(4).toFloat()
            val outerRadiusPx = ui.dp(20).toFloat()
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, outerRadiusPx)
                }
            }
            clipToOutline = true
            addView(progressLine, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val inner = LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(12), ui.dp(8), ui.dp(10), ui.dp(9))
                addView(topRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = ui.dp(6)
                })
                addView(browseRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            addView(inner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = rescheduleProgress()
                override fun onViewDetachedFromWindow(v: View) = stripHandler.removeCallbacks(progressTick)
            })
        }

        private fun updateProgressBar() {
            val s = lastState
            val elapsed = if (s.playing && s.positionAtMs > 0L) {
                (SystemClock.elapsedRealtime() - s.positionAtMs).coerceAtLeast(0L)
            } else {
                0L
            }
            val frac = YtMusicBrowseLogic.computeProgressFraction(
                positionMs = s.positionMs,
                durationMs = s.durationMs,
                playing = s.playing,
                playbackSpeed = s.playbackSpeed,
                elapsedSinceUpdateMs = elapsed,
            )
            progressLine.setFraction(frac, useYtRed = s.pkg == YT_MUSIC_PKG || s.pkg == null)
        }

        private fun rescheduleProgress() {
            stripHandler.removeCallbacks(progressTick)
            updateProgressBar()
            if (lastState.playing && lastState.durationMs > 0L && view.isAttachedToWindow) {
                stripHandler.postDelayed(progressTick, 1_000L)
            }
        }

        val listener: (TrackState) -> Unit = { s ->
            lastState = s
            titleView.text = s.title
            artistView.text = s.artist
            val art = s.albumArt
            if (art != null && !art.isRecycled) {
                coverArtView.setImageBitmap(art)
                coverArtView.visibility = View.VISIBLE
                ytBadgeFallback.visibility = View.GONE
            } else {
                coverArtView.setImageDrawable(null)
                coverArtView.visibility = View.GONE
                ytBadgeFallback.visibility = View.VISIBLE
            }
            playBtn.setGlyph(if (s.playing) MediaGlyphView.PAUSE else MediaGlyphView.PLAY)
            playBtn.setPrimaryYtBrand(s.pkg == YT_MUSIC_PKG || s.hasSession)
            playBtn.contentDescription = if (s.playing) "Pause" else "Play"
            rescheduleProgress()
        }
    }
}
