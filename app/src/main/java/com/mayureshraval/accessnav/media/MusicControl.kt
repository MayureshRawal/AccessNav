package com.mayureshraval.accessnav.media

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.widget.LinearLayout
import android.widget.TextView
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

    data class TrackState(
        val title: String,
        val artist: String,
        val playing: Boolean,
        val hasSession: Boolean,
    )

    private var appCtx: Context? = null
    private var sessionMgr: MediaSessionManager? = null
    private var activeCtrl: MediaController? = null
    private var listenerAttached = false
    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<(TrackState) -> Unit>()

    @Volatile
    var current: TrackState = TrackState("Music Ready", "Tap ▶ to play or resume", false, false)
        private set

    private val ctrlCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = refreshState()
        override fun onMetadataChanged(metadata: MediaMetadata?) = refreshState()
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

    private fun refreshState() {
        val c = activeCtrl
        val nextState = if (c == null) {
            val am = appCtx?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val playing = runCatching { am?.isMusicActive == true }.getOrDefault(false)
            TrackState(
                title = if (playing) "Audio Playing" else "Music Control",
                artist = if (playing) "Spotify / YT Music / Media" else "Tap ▶ or grant notification access for track info",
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
            val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
            TrackState(title = title, artist = artist, playing = playing, hasSession = true)
        }
        current = nextState
        val snapshot = listeners.toList()
        snapshot.forEach { it(nextState) }
    }

    /** Creates a compact single-row player strip usable in both [MapsScreen] and [RideScreen]. */
    class Strip(private val ui: Ui, private val floatingOverlay: Boolean) {
        private val titleView = ui.text("Music Control", 13f, Palette.TEXT, Ui.Weight.BOLD).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val artistView = ui.text("Tap ▶ to play", 11f, Palette.MUTED).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val prevBtn = ctrlBtn("⏮") { prev() }
        private val playBtn = ui.text("▶", 13f, Palette.ON_ACCENT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            minWidth = ui.dp(34)
            minimumHeight = ui.dp(34)
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
            background = ui.accentPressable(12)
            isClickable = true
            isFocusable = true
            setOnClickListener { togglePlayPause() }
        }
        private val nextBtn = ctrlBtn("⏭") { next() }

        val view: LinearLayout = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val bg = if (floatingOverlay) {
                (Palette.SHEET and 0x00FFFFFF) or (0xF2 shl 24)
            } else {
                Palette.SURFACE
            }
            background = ui.rounded(bg, 18, Palette.BORDER)
            if (floatingOverlay) elevation = ui.dp(4).toFloat()
            setPadding(ui.dp(12), ui.dp(8), ui.dp(10), ui.dp(8))
            addView(
                ui.text("♪", 15f, Palette.ACCENT_SOFT, Ui.Weight.BOLD).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, 0, ui.dp(8), 0)
                },
            )
            addView(
                ui.vstack(1, titleView, artistView),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) },
            )
            addView(prevBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(6)
            })
            addView(playBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(6)
            })
            addView(nextBtn)
        }

        val listener: (TrackState) -> Unit = { s ->
            titleView.text = s.title
            artistView.text = s.artist
            playBtn.text = if (s.playing) "⏸" else "▶"
        }

        private fun ctrlBtn(glyph: String, onTap: () -> Unit): TextView =
            ui.text(glyph, 13f, Palette.TEXT, Ui.Weight.BOLD).apply {
                gravity = Gravity.CENTER
                minWidth = ui.dp(32)
                minimumHeight = ui.dp(32)
                setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(6))
                background = ui.pressable(Palette.INSET, 12, Palette.BORDER)
                isClickable = true
                isFocusable = true
                setOnClickListener { onTap() }
            }
    }
}
