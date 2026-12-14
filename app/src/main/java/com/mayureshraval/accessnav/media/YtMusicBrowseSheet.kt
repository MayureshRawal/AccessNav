package com.mayureshraval.accessnav.media

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.mayureshraval.accessnav.media.YtMusicBrowseLogic.MediaSource
import com.mayureshraval.accessnav.media.YtMusicBrowseLogic.TrackEntry
import com.mayureshraval.accessnav.media.YtMusicSearchClient.SearchItem
import com.mayureshraval.accessnav.ui.Palette
import com.mayureshraval.accessnav.ui.Ui
import java.util.concurrent.Executors

/**
 * 3-column YouTube Music browse drawer + live YouTube Music search with album
 * artwork suggestions and instant Song playback (`music.youtube.com/watch?v=...`).
 */
class YtMusicBrowseSheet(
    private val context: Context,
    private val ui: Ui,
) {
    private val main = Handler(Looper.getMainLooper())
    private val netExec = Executors.newSingleThreadExecutor()
    private var dialog: Dialog? = null
    private var searchGen = 0
    private var debounceRunnable: Runnable? = null
    private var suppressWatch = false
    private var inSearchMode = false

    private lateinit var searchInput: EditText
    private lateinit var searchClearBtn: TextView
    private lateinit var statusLine: TextView
    private lateinit var folderBarScroll: HorizontalScrollView
    private lateinit var folderBar: LinearLayout
    private lateinit var gridHost: LinearLayout

    fun show() {
        val dlg = Dialog(context)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog = dlg

        val grab = View(context).apply { background = ui.rounded(Palette.MUTED, 3).apply { alpha = 150 } }
        val handleHitArea = FrameLayout(context).apply {
            contentDescription = "Minimize browse drawer"
            isClickable = true
            isFocusable = true
            addView(
                grab,
                FrameLayout.LayoutParams(ui.dp(42), ui.dp(4), Gravity.CENTER),
            )
        }

        val ytBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.pressable(Palette.INSET, 999, Palette.BORDER)
            setPadding(ui.dp(14), ui.dp(8), ui.dp(18), ui.dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                dlg.dismiss()
                MusicControl.openYtMusicApp(context)
            }
            addView(
                MusicControl.YtMusicIconView(context, ui::dp, 26),
                LinearLayout.LayoutParams(ui.dp(26), ui.dp(26)).apply { marginEnd = ui.dp(10) },
            )
            addView(ui.text("Open YouTube Music", 14.5f, Palette.TEXT, Ui.Weight.BOLD))
        }
        val topBar = FrameLayout(context).apply {
            addView(
                ytBtn,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
            )
        }

        val searchIcon = MagnifierView(context, ui::dp, Palette.MUTED)
        searchInput = EditText(context).apply {
            hint = "Search songs, artists on YT Music…"
            setHintTextColor(Palette.MUTED)
            setTextColor(Palette.TEXT)
            textSize = 14f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null
            setPadding(ui.dp(8), ui.dp(9), ui.dp(4), ui.dp(9))
        }
        searchClearBtn = ui.text("✕", 14f, Palette.MUTED, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8))
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener {
                suppressWatch = true
                searchInput.setText("")
                suppressWatch = false
                searchClearBtn.visibility = View.GONE
                cancelPendingSearch()
                inSearchMode = false
                renderCatalog()
            }
        }
        val searchGoBtn = ui.text("Search", 12.5f, Color.WHITE, Ui.Weight.BOLD).apply {
            background = ui.pressable(Color.parseColor("#E5192D"), 12)
            setPadding(ui.dp(13), ui.dp(8), ui.dp(13), ui.dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val q = searchInput.text?.toString()?.trim().orEmpty()
                if (q.isEmpty()) {
                    searchInput.requestFocus()
                } else {
                    runFullSongSearch(q)
                }
            }
        }
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO) {
                val q = searchInput.text?.toString()?.trim().orEmpty()
                if (q.isNotEmpty()) runFullSongSearch(q)
                true
            } else {
                false
            }
        }
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                searchClearBtn.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
                if (suppressWatch) return
                onSearchQueryTyped(q)
            }
        })

        val searchBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(Palette.INSET, 16, Palette.BORDER)
            setPadding(ui.dp(10), ui.dp(3), ui.dp(4), ui.dp(3))
            addView(searchIcon, LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)))
            addView(searchInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(searchClearBtn)
            addView(searchGoBtn)
        }

        statusLine = ui.caption("", 11.5f, Palette.MUTED).apply {
            gravity = Gravity.CENTER
            maxLines = 2
        }

        folderBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        folderBarScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(folderBar)
        }

        gridHost = ui.vstack(12)
        val gridScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(gridHost, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        lateinit var sheetRef: LinearLayout
        var dismissing = false
        fun dismissAnimated() {
            if (dismissing) return
            dismissing = true
            hideKeyboard()
            val dropY = (sheetRef.height.takeIf { it > 0 } ?: ui.dp(420)).toFloat()
            sheetRef.animate()
                .translationY(dropY)
                .alpha(0.35f)
                .setDuration(170L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    runCatching { if (dlg.isShowing) dlg.dismiss() }
                }
                .start()
        }

        handleHitArea.setOnClickListener { dismissAnimated() }

        val closeBtn = CloseCircleView(context, ui::dp).apply {
            contentDescription = "Close browse sheet"
            isClickable = true
            isFocusable = true
            setOnClickListener { dismissAnimated() }
        }
        val closeWrap = FrameLayout(context).apply {
            addView(closeBtn, FrameLayout.LayoutParams(ui.dp(44), ui.dp(44), Gravity.CENTER))
        }

        val sheet = DragDismissSheetLayout(
            context = context,
            canScrollUp = { gridScroll.scrollY > 0 },
            headerBottomPx = { gridScroll.top },
            minDragPx = ui.dp(120).toFloat(),
            onDismiss = { dismissAnimated() },
        ).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(18), ui.dp(6), ui.dp(18), ui.dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Palette.SHEET)
                val r = ui.dp(26).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            addView(handleHitArea, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(24)).apply {
                bottomMargin = ui.dp(6)
            })
            addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(10)
            })
            addView(searchBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(8)
            })
            addView(statusLine, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(6)
            })
            addView(folderBarScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(8)
            })
            addView(gridScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                bottomMargin = ui.dp(10)
            })
            addView(closeWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        sheetRef = sheet

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val topScrim = View(context).apply {
                isClickable = true
                setOnClickListener { dismissAnimated() }
            }
            val topScrimHeight = (context.resources.displayMetrics.heightPixels * 0.14f).toInt()
            addView(topScrim, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, topScrimHeight).apply {
                weight = 0f
            })
            addView(sheet, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        dlg.setContentView(root)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(0x88000000.toInt()))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        }
        dlg.setOnDismissListener {
            cancelPendingSearch()
            dialog = null
        }
        renderCatalog()
        dlg.show()

        YtMusicBrowser.connectAndRefreshBrowser(
            context = context,
            preferredPkg = MusicControl.activeController()?.packageName,
        ) {
            if (dlg.isShowing && !inSearchMode) renderCatalog()
        }
    }

    private fun cancelPendingSearch() {
        searchGen++
        debounceRunnable?.let { main.removeCallbacks(it) }
        debounceRunnable = null
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    private fun onSearchQueryTyped(raw: String) {
        cancelPendingSearch()
        val q = raw.trim()
        if (q.isEmpty()) {
            inSearchMode = false
            renderCatalog()
            return
        }
        inSearchMode = true
        folderBarScroll.visibility = View.GONE
        val localMatches = findLocalMatches(q)
        renderSuggestionsView(
            query = q,
            localMatches = localMatches,
            bundle = null,
            loading = q.length >= 2,
        )
        if (q.length < 2) return

        val gen = ++searchGen
        val task = Runnable {
            netExec.execute {
                val bundle = YtMusicSearchClient.fetchSuggestions(q)
                main.post {
                    if (dialog?.isShowing != true || gen != searchGen || !inSearchMode) return@post
                    renderSuggestionsView(
                        query = q,
                        localMatches = localMatches,
                        bundle = bundle,
                        loading = false,
                    )
                }
            }
        }
        debounceRunnable = task
        main.postDelayed(task, 180L)
    }

    private fun runFullSongSearch(rawQuery: String) {
        val query = rawQuery.trim()
        if (query.isEmpty()) return
        hideKeyboard()
        cancelPendingSearch()
        inSearchMode = true
        folderBarScroll.visibility = View.GONE
        suppressWatch = true
        searchInput.setText(query)
        searchInput.setSelection(query.length)
        suppressWatch = false
        searchClearBtn.visibility = View.VISIBLE

        val localMatches = findLocalMatches(query)
        statusLine.text = "Searching YouTube Music songs for \"$query\"…"
        gridHost.removeAllViews()
        localMatches.forEach { addLocalMatchRow(it) }

        val gen = ++searchGen
        netExec.execute {
            val songs = YtMusicSearchClient.searchSongs(query)
            main.post {
                if (dialog?.isShowing != true || gen != searchGen || !inSearchMode) return@post
                renderFullSongResults(query, localMatches, songs)
            }
        }
    }

    private fun findLocalMatches(query: String): List<TrackEntry> {
        val ctrl = MusicControl.activeController()
        val snap = YtMusicBrowser.snapshotCatalog(context, ctrl)
        val queue = YtMusicBrowser.readQueueTracks(ctrl)
        return YtMusicBrowseLogic.filterLocalMatches(query, queue, snap.items, limit = 3)
    }

    private fun renderSuggestionsView(
        query: String,
        localMatches: List<TrackEntry>,
        bundle: YtMusicSearchClient.SuggestionBundle?,
        loading: Boolean,
    ) {
        statusLine.text = when {
            loading -> "Searching YouTube Music for \"$query\"…"
            bundle != null && (bundle.items.isNotEmpty() || bundle.textQueries.isNotEmpty()) ->
                "Tap a song to play in YouTube Music, or a query to view all songs"
            localMatches.isNotEmpty() -> "Matching tracks in Queue / Recent · Tap Search for YT Music"
            else -> "Tap Search to find songs on YouTube Music"
        }

        gridHost.removeAllViews()
        localMatches.forEach { addLocalMatchRow(it) }

        if (bundle != null) {
            bundle.items.forEach { item ->
                addSearchResultRow(item)
            }
            bundle.textQueries.forEach { sug ->
                addTextSuggestionRow(sug)
            }
        }

        addOpenYtSearchFallbackRow(query)
    }

    private fun renderFullSongResults(
        query: String,
        localMatches: List<TrackEntry>,
        songs: List<SearchItem>,
    ) {
        statusLine.text = if (songs.isNotEmpty()) {
            "Songs for \"$query\" · Tap any song to play in YouTube Music"
        } else {
            "No direct song results found — tap below to search in YouTube Music app"
        }
        gridHost.removeAllViews()
        localMatches.forEach { addLocalMatchRow(it) }
        songs.forEach { addSearchResultRow(it) }
        addOpenYtSearchFallbackRow(query)
    }

    private fun addLocalMatchRow(entry: TrackEntry) {
        val dlg = dialog ?: return
        val row = buildResultRowShell(
            artKey = entry.id,
            artUri = entry.artUri,
            artFileKey = entry.artFileKey,
            title = entry.title,
            subtitle = listOfNotNull(
                if (entry.source == MediaSource.SESSION_QUEUE) "In Queue" else "Recent",
                entry.artist.takeIf { it.isNotBlank() && !it.startsWith("com.") },
            ).joinToString(" · "),
            actionGlyph = "▶",
            accentAction = entry.source == MediaSource.SESSION_QUEUE,
        ) {
            val active = MusicControl.activeController()
            YtMusicBrowser.playEntry(context, entry, active)
            dlg.dismiss()
        }
        gridHost.addView(row)
    }

    private fun addSearchResultRow(item: SearchItem) {
        val dlg = dialog ?: return
        val row = buildResultRowShell(
            artKey = item.id,
            artUri = item.thumbUrl,
            artFileKey = YtMusicBrowseLogic.safeArtFileKey(item.title, item.subtitle),
            title = item.title,
            subtitle = item.subtitle.ifBlank { if (item.isArtist) "Artist" else "Song · YouTube Music" },
            actionGlyph = if (item.videoId != null) "▶" else "›",
            accentAction = item.videoId != null,
        ) {
            if (item.videoId != null) {
                YtMusicSearchClient.playSearchItem(context, item)
                dlg.dismiss()
            } else if (item.isArtist) {
                runFullSongSearch(item.title)
            } else {
                YtMusicSearchClient.playSearchItem(context, item)
                dlg.dismiss()
            }
        }
        gridHost.addView(row)
    }

    private fun addTextSuggestionRow(suggestion: String) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.pressable(Palette.INSET, 12, Palette.BORDER)
            setPadding(ui.dp(12), ui.dp(10), ui.dp(10), ui.dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { runFullSongSearch(suggestion) }
        }
        val icon = MagnifierView(context, ui::dp, Palette.MUTED)
        val label = ui.text(suggestion, 13.5f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val fillArrow = ui.text("↖", 16f, Palette.MUTED, Ui.Weight.BOLD).apply {
            setPadding(ui.dp(10), ui.dp(4), ui.dp(8), ui.dp(4))
            isClickable = true
            isFocusable = true
            contentDescription = "Fill search query"
            setOnClickListener {
                searchInput.setText(suggestion)
                searchInput.setSelection(suggestion.length)
                searchInput.requestFocus()
            }
        }
        row.addView(icon, LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)).apply { marginEnd = ui.dp(12) })
        row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(fillArrow)
        gridHost.addView(row)
    }

    private fun addOpenYtSearchFallbackRow(query: String) {
        val dlg = dialog ?: return
        val btn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = ui.pressable(Palette.ACCENT_BG, 14)
            setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                YtMusicSearchClient.openYtUri(context, YtMusicBrowseLogic.buildYtMusicSearchUrl(query))
                dlg.dismiss()
            }
            addView(
                MusicControl.YtMusicIconView(context, ui::dp, 20),
                LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)).apply { marginEnd = ui.dp(8) },
            )
            addView(
                ui.text("Search \"$query\" inside YouTube Music ↗", 12.5f, Palette.ACCENT_SOFT, Ui.Weight.BOLD).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
            )
        }
        gridHost.addView(btn)
    }

    private fun buildResultRowShell(
        artKey: String,
        artUri: String?,
        artFileKey: String?,
        title: String,
        subtitle: String,
        actionGlyph: String,
        accentAction: Boolean,
        onClick: () -> Unit,
    ): LinearLayout {
        val sidePx = ui.dp(48)
        val radiusPx = ui.dp(10).toFloat()
        val artFrame = FrameLayout(context).apply {
            background = ui.rounded(Palette.INSET, 10, Palette.BORDER)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                }
            }
            clipToOutline = true
        }
        val placeholder = NoteTilePlaceholderView(context).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val artView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            visibility = View.GONE
            tag = artKey
        }
        artFrame.addView(placeholder)
        artFrame.addView(artView)

        YtMusicBrowser.loadArtAsync(
            context = context,
            artKey = artKey,
            inlineBitmap = null,
            artUri = artUri,
            artFileKey = artFileKey,
        ) { bmp ->
            if (bmp != null && !bmp.isRecycled && artView.tag == artKey) {
                artView.setImageBitmap(bmp)
                artView.visibility = View.VISIBLE
                placeholder.visibility = View.GONE
            }
        }

        val textCol = ui.vstack(
            2,
            ui.text(title, 14f, Palette.TEXT, Ui.Weight.BOLD).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            ui.text(subtitle, 12f, Palette.MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
        )
        val badge = ui.text(
            actionGlyph,
            13f,
            if (accentAction) Color.WHITE else Palette.TEXT_SOFT,
            Ui.Weight.BOLD,
        ).apply {
            gravity = Gravity.CENTER
            background = ui.rounded(if (accentAction) Color.parseColor("#E5192D") else Palette.INSET, 999)
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.pressable(Palette.SURFACE, 14, Palette.BORDER)
            setPadding(ui.dp(10), ui.dp(8), ui.dp(12), ui.dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            addView(artFrame, LinearLayout.LayoutParams(sidePx, sidePx).apply { marginEnd = ui.dp(12) })
            addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(10) })
            addView(badge, LinearLayout.LayoutParams(ui.dp(30), ui.dp(30)))
        }
    }

    private fun renderCatalog() {
        val dlg = dialog ?: return
        if (!dlg.isShowing || inSearchMode) return
        val ctrl = MusicControl.activeController()
        val snap = YtMusicBrowser.snapshotCatalog(context, ctrl)

        statusLine.text = when {
            snap.statusNote != null -> snap.statusNote
            snap.browserConnected -> {
                val loc = snap.currentFolderTitle ?: "Library"
                "Connected to YT Music · $loc"
            }
            snap.queueCount > 0 -> "Live YT Music Queue (${snap.queueCount}) · Tap any song to play"
            snap.historyCount > 0 && snap.browserRejected ->
                "Recent YT Music (${snap.historyCount}) · Search above to play any song"
            snap.historyCount > 0 ->
                "Recent YT Music (${snap.historyCount}) · Play a mix or search above"
            else ->
                "Search any song above or play YouTube Music to fill covers & Queue"
        }

        folderBar.removeAllViews()
        if (snap.canGoBack || snap.folders.isNotEmpty()) {
            folderBarScroll.visibility = View.VISIBLE
            if (snap.canGoBack) {
                folderBar.addView(chip("‹ Back", active = true) {
                    YtMusicBrowser.goBackBrowserFolder(context) { renderCatalog() }
                })
            }
            snap.folders.forEach { folder ->
                folderBar.addView(chip(folder.title, active = false) {
                    val mid = folder.mediaId ?: return@chip
                    YtMusicBrowser.openBrowserFolder(context, mid, folder.title) { renderCatalog() }
                })
            }
        } else {
            folderBarScroll.visibility = View.GONE
        }

        gridHost.removeAllViews()
        val items = snap.items
        if (items.isEmpty()) {
            gridHost.addView(
                ui.card(
                    ui.text("Search or Play YouTube Music", 14.5f, Palette.TEXT, Ui.Weight.BOLD),
                    ui.text(
                        "Type a song or artist above for instant YT Music search results, or start playing a mix in YT Music to mirror its live Queue here.",
                        12.5f,
                        Palette.MUTED,
                    ),
                    gapDp = 6,
                    padDp = 16,
                ),
            )
            return
        }

        val cols = 3
        val tileSidePx = computeTileSidePx()
        items.chunked(cols).forEach { rowItems ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }
            for (i in 0 until cols) {
                val item = rowItems.getOrNull(i)
                val cell: View = if (item == null) {
                    View(context)
                } else {
                    buildTile(item, tileSidePx) {
                        val active = MusicControl.activeController()
                        YtMusicBrowser.playEntry(context, item, active) {
                            renderCatalog()
                        }
                        if (!item.browsable) {
                            dlg.dismiss()
                        }
                    }
                }
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i > 0) marginStart = ui.dp(10)
                }
                row.addView(cell, lp)
            }
            gridHost.addView(row)
        }
    }

    private fun computeTileSidePx(): Int {
        val width = context.resources.displayMetrics.widthPixels
        val outerPad = ui.dp(18) * 2
        val colGaps = ui.dp(10) * 2
        return ((width - outerPad - colGaps) / 3).coerceIn(ui.dp(78), ui.dp(120))
    }

    private fun buildTile(item: TrackEntry, sidePx: Int, onClick: () -> Unit): LinearLayout {
        val radiusPx = ui.dp(12).toFloat()
        val artFrame = FrameLayout(context).apply {
            background = ui.rounded(Palette.INSET, 12, Palette.BORDER)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                }
            }
            clipToOutline = true
        }
        val placeholder = NoteTilePlaceholderView(context).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val artView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            visibility = View.GONE
            tag = item.id
        }
        artFrame.addView(placeholder)
        artFrame.addView(artView)

        if (item.source == MediaSource.SESSION_QUEUE) {
            val badge = ui.text("QUEUE", 8.5f, Color.WHITE, Ui.Weight.BOLD).apply {
                background = ui.rounded(0xCC000000.toInt(), 6)
                setPadding(ui.dp(5), ui.dp(2), ui.dp(5), ui.dp(2))
            }
            artFrame.addView(
                badge,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                    setMargins(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(5))
                },
            )
        }

        YtMusicBrowser.loadArtAsync(
            context = context,
            artKey = item.id,
            inlineBitmap = null,
            artUri = item.artUri,
            artFileKey = item.artFileKey,
        ) { bmp ->
            if (bmp != null && !bmp.isRecycled && artView.tag == item.id) {
                artView.setImageBitmap(bmp)
                artView.visibility = View.VISIBLE
                placeholder.visibility = View.GONE
            }
        }

        val label = ui.text(item.title, 12f, Palette.TEXT, Ui.Weight.MEDIUM).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            addView(artFrame, LinearLayout.LayoutParams(sidePx, sidePx).apply { bottomMargin = ui.dp(6) })
            addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun chip(text: String, active: Boolean, onClick: () -> Unit): TextView =
        ui.text(text, 12f, if (active) Palette.ON_ACCENT else Palette.TEXT_SOFT, Ui.Weight.MEDIUM).apply {
            background = if (active) ui.accentPressable(999) else ui.pressable(Palette.INSET, 999, Palette.BORDER)
            setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(8)
            }
        }

    private class MagnifierView(ctx: Context, private val dp: (Int) -> Int, color: Int) : View(ctx) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            val s = minOf(width, height).toFloat()
            stroke.strokeWidth = dp(2).toFloat().coerceAtLeast(2f)
            val r = s * 0.30f
            val cx = s * 0.42f
            val cy = s * 0.42f
            canvas.drawCircle(cx, cy, r, stroke)
            val off = r * 0.72f
            canvas.drawLine(cx + off, cy + off, s * 0.86f, s * 0.86f, stroke)
        }
    }

    private class NoteTilePlaceholderView(ctx: Context) : View(ctx) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.TILE }
        private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Palette.MUTED
            style = Paint.Style.FILL
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
            val cx = width * 0.5f
            val cy = height * 0.5f
            val r = minOf(width, height) * 0.11f
            val stemX = cx + r * 0.65f
            val stemTop = cy - r * 2.1f
            val stemBottom = cy + r * 0.9f
            canvas.drawCircle(cx - r * 0.3f, stemBottom, r, notePaint)
            canvas.drawRect(stemX - r * 0.25f, stemTop, stemX + r * 0.25f, stemBottom, notePaint)
            canvas.drawRect(stemX - r * 0.25f, stemTop, stemX + r * 1.35f, stemTop + r * 0.72f, notePaint)
        }
    }

    private class CloseCircleView(ctx: Context, private val dp: (Int) -> Int) : View(ctx) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Palette.INSET
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Palette.BORDER
            style = Paint.Style.STROKE
        }
        private val xPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Palette.TEXT
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val radius = minOf(cx, cy) - dp(1)
            strokePaint.strokeWidth = dp(1).toFloat()
            xPaint.strokeWidth = dp(2).toFloat().coerceAtLeast(2.2f)
            canvas.drawCircle(cx, cy, radius, bgPaint)
            canvas.drawCircle(cx, cy, radius, strokePaint)
            val arm = radius * 0.34f
            canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, xPaint)
            canvas.drawLine(cx - arm, cy + arm, cx + arm, cy - arm, xPaint)
        }
    }

    /** LinearLayout that tracks downward drags from the header or top-of-scroll to minimize cleanly. */
    private class DragDismissSheetLayout(
        context: Context,
        private val canScrollUp: () -> Boolean,
        private val headerBottomPx: () -> Int,
        private val minDragPx: Float,
        private val onDismiss: () -> Unit,
    ) : LinearLayout(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var downRawX = 0f
        private var downRawY = 0f
        private var downInHeader = false
        private var dragging = false
        private var velocityTracker: VelocityTracker? = null

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    animate().cancel()
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    downInHeader = ev.y <= headerBottomPx()
                    dragging = false
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(ev)
                    val dy = ev.rawY - downRawY
                    val dx = kotlin.math.abs(ev.rawX - downRawX)
                    if (dy > touchSlop && dy > dx * 1.15f && (downInHeader || !canScrollUp())) {
                        dragging = true
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    velocityTracker?.recycle()
                    velocityTracker = null
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            velocityTracker?.addMovement(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    downInHeader = event.y <= headerBottomPx()
                    if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
                    velocityTracker?.addMovement(event)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downRawY
                    if (!dragging && dy > touchSlop && (downInHeader || !canScrollUp())) {
                        dragging = true
                    }
                    if (dragging) {
                        translationY = dy.coerceAtLeast(0f)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        velocityTracker?.computeCurrentVelocity(1000)
                        val vy = velocityTracker?.yVelocity ?: 0f
                        val shouldDismiss = event.actionMasked == MotionEvent.ACTION_UP &&
                            YtMusicBrowseLogic.shouldDismissSheetDrag(translationY, height, vy, minDragPx)
                        dragging = false
                        velocityTracker?.recycle()
                        velocityTracker = null
                        if (shouldDismiss) {
                            onDismiss()
                        } else {
                            animate().translationY(0f).setDuration(160L).setInterpolator(DecelerateInterpolator()).start()
                        }
                        return true
                    }
                    velocityTracker?.recycle()
                    velocityTracker = null
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
