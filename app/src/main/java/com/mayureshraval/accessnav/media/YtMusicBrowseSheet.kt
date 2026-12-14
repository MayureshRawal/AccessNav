package com.mayureshraval.accessnav.media

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.mayureshraval.accessnav.media.YtMusicBrowseLogic.MediaSource
import com.mayureshraval.accessnav.media.YtMusicBrowseLogic.TrackEntry
import com.mayureshraval.accessnav.ui.Palette
import com.mayureshraval.accessnav.ui.Ui

/**
 * 3-column YouTube Music browse sheet matching the in-navigation grid drawer:
 * top "Open YouTube Music" button, quick play-search input, live MediaBrowser /
 * MediaSession Queue / Recent tracks with album artwork tiles, and a circular close button.
 */
class YtMusicBrowseSheet(
    private val context: Context,
    private val ui: Ui,
) {
    private var dialog: Dialog? = null
    private lateinit var statusLine: TextView
    private lateinit var folderBarScroll: HorizontalScrollView
    private lateinit var folderBar: LinearLayout
    private lateinit var gridHost: LinearLayout

    fun show() {
        val dlg = Dialog(context)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog = dlg

        val grab = View(context).apply { background = ui.rounded(Palette.BORDER, 3) }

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

        val searchInput = EditText(context).apply {
            hint = "Play song or artist on YT Music…"
            setHintTextColor(Palette.MUTED)
            setTextColor(Palette.TEXT)
            textSize = 13.5f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            background = null
            setPadding(ui.dp(12), ui.dp(8), ui.dp(6), ui.dp(8))
        }
        fun launchSearch() {
            val q = searchInput.text?.toString()?.trim().orEmpty()
            if (q.isEmpty()) return
            dlg.dismiss()
            YtMusicBrowser.playQueryInYtMusic(context, q, activeCtrl = MusicControl.activeController())
        }
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_SEARCH) {
                launchSearch()
                true
            } else {
                false
            }
        }
        val searchGoBtn = ui.text("Play", 12.5f, Color.WHITE, Ui.Weight.BOLD).apply {
            background = ui.pressable(Color.parseColor("#E5192D"), 12)
            setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { launchSearch() }
        }
        val searchBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.rounded(Palette.INSET, 16, Palette.BORDER)
            setPadding(ui.dp(4), ui.dp(3), ui.dp(4), ui.dp(3))
            addView(searchInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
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

        gridHost = ui.vstack(14)
        val gridScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(gridHost, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val closeBtn = CloseCircleView(context, ui::dp).apply {
            contentDescription = "Close browse sheet"
            isClickable = true
            isFocusable = true
            setOnClickListener { dlg.dismiss() }
        }
        val closeWrap = FrameLayout(context).apply {
            addView(closeBtn, FrameLayout.LayoutParams(ui.dp(46), ui.dp(46), Gravity.CENTER))
        }

        val sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(18))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Palette.SHEET)
                val r = ui.dp(26).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            addView(grab, LinearLayout.LayoutParams(ui.dp(38), ui.dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = ui.dp(14)
            })
            addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(12)
            })
            addView(searchBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(8)
            })
            addView(statusLine, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(8)
            })
            addView(folderBarScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ui.dp(10)
            })
            val maxGridHeight = (context.resources.displayMetrics.heightPixels * 0.50f).toInt()
            addView(gridScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxGridHeight).apply {
                bottomMargin = ui.dp(14)
            })
            addView(closeWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        dlg.setContentView(sheet)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(0))
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dlg.setOnDismissListener { dialog = null }
        renderCatalog()
        dlg.show()

        YtMusicBrowser.connectAndRefreshBrowser(
            context = context,
            preferredPkg = MusicControl.activeController()?.packageName,
        ) {
            if (dlg.isShowing) renderCatalog()
        }
    }

    private fun renderCatalog() {
        val dlg = dialog ?: return
        if (!dlg.isShowing) return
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
                "Recent YT Music (${snap.historyCount}) · YT Music restricts direct library sync to Google apps"
            snap.historyCount > 0 ->
                "Recent YT Music (${snap.historyCount}) · Play a mix in YT Music for live Queue"
            else ->
                "Play any song or mix in YouTube Music once to fill covers & Queue"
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
                    ui.text("No YT Music tracks cached yet", 14.5f, Palette.TEXT, Ui.Weight.BOLD),
                    ui.text(
                        "Tap Open YouTube Music above or type a song name to start playback — every track & album cover will appear right here.",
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
}
