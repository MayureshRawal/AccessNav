package com.mayureshraval.accessnav.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import com.mayureshraval.accessnav.update.Release
import com.mayureshraval.accessnav.update.Updater
import com.mayureshraval.accessnav.update.Updater.State

/** The Updates part of Settings: check GitHub for a new release and install it. */
class UpdatesSection(private val host: MainActivity) {

    private val ui = host.ui
    private val prefs = host.prefs
    private val installed = host.versionName()

    private val status = ui.text("", 13f, Palette.MUTED, Ui.Weight.MEDIUM)
    private val checkRow = ui.row("Check For Updates", "Installed v$installed", status).apply {
        isClickable = true
        isFocusable = true
        // Touch ripple only: the card behind already has the surface colour.
        background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(Palette.RIPPLE), null, ui.rounded(android.graphics.Color.WHITE, 8),
        )
        setOnClickListener { if (!Updater.check(installed) && !Updater.busy) host.toast("Update check temporarily paused. Try again later.") }
    }

    /** Shown while a newer release is found, downloading or installing. */
    private val card = ui.card().apply { visibility = View.GONE }

    private val historyHeader = ui.text("Previous Releases", 14f, Palette.MUTED, Ui.Weight.BOLD).apply {
        setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(2))
    }
    private val historyStatus = ui.text("Loading release history…", 12.5f, Palette.MUTED)
    private val historyList = ui.vstack(8)
    private val historyCard = ui.card().apply {
        addView(historyStatus)
        addView(historyList)
    }
    private var expandedVersion: String? = null
    private var historyLoading = false
    private var historyLastLoadedAt = -1L

    val views: List<View> = listOf(
        ui.listCard(
            checkRow,
            ui.switchRow("Automatic Update Checks", "When opened or changing screens; about every 90 sec while open. Tap to install.", prefs.checkUpdatesOnLaunch) {
                prefs.checkUpdatesOnLaunch = it
                host.updateCheckPreferenceChanged()
            },
        ),
        card,
        historyHeader,
        historyCard,
    )

    private val listener: (State) -> Unit = { render(it) }

    fun onShow() {
        Updater.removeListener(listener)
        Updater.addListener(listener)
        render(Updater.state)
        if (Updater.lastReleases.isNotEmpty()) {
            renderHistory(Updater.lastReleases)
        }
        loadHistory()
    }

    fun onHide() {
        Updater.removeListener(listener)
    }

    private fun loadHistory() {
        if (historyLoading) return
        if (historyLastLoadedAt >= 0L && android.os.SystemClock.elapsedRealtime() - historyLastLoadedAt < 5 * 60_000L) return
        if (com.mayureshraval.accessnav.util.SimHooks.isSim) {
            historyStatus.text = "Release history is unavailable in the local sim build."
            historyStatus.visibility = View.VISIBLE
            return
        }
        historyLoading = true
        if (Updater.lastReleases.isEmpty()) {
            historyStatus.text = "Loading release history…"
            historyStatus.visibility = View.VISIBLE
        }
        Updater.fetchAllReleases { result ->
            historyLoading = false
            result.onSuccess { list -> historyLastLoadedAt = android.os.SystemClock.elapsedRealtime(); renderHistory(list) }
                .onFailure {
                    if (Updater.lastReleases.isEmpty()) {
                        historyStatus.text = "Couldn't load release history. Tap Check For Updates to retry."
                        historyStatus.visibility = View.VISIBLE
                    }
                }
        }
    }

    private fun renderHistory(releases: List<Release>) {
        historyList.removeAllViews()
        if (releases.isEmpty()) {
            historyStatus.text = "No published APK releases found."
            historyStatus.visibility = View.VISIBLE
            return
        }
        historyStatus.visibility = View.GONE
        releases.forEach { r ->
            val isCurrent = r.version == installed
            val isNewer = com.mayureshraval.accessnav.update.Versions.isNewer(r.version, installed)
            val expanded = expandedVersion == r.version
            val tagColor = when {
                isCurrent -> Palette.OK
                isNewer -> Palette.ACCENT_SOFT
                else -> Palette.MUTED
            }
            val badgeText = when {
                isCurrent -> "CURRENT"
                isNewer -> "NEW"
                else -> "OLDER"
            }
            val meta = buildString {
                if (r.publishedAt.isNotBlank()) append(r.publishedAt)
                if (r.apkSize > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("${mb(r.apkSize)} MB")
                }
            }
            val chevron = ui.text(if (expanded) "⌃" else "⌄", 18f, Palette.MUTED, Ui.Weight.BOLD).apply {
                setPadding(ui.dp(6), ui.dp(2), ui.dp(2), ui.dp(2))
            }
            val inlineLabel = when {
                isCurrent -> "Reinstall"
                isNewer -> "Update"
                else -> "Install"
            }
            val inlineInstallBtn = ui.text(inlineLabel, 11.5f, if (isNewer) Palette.ON_ACCENT else Palette.TEXT, Ui.Weight.BOLD).apply {
                background = if (isNewer) ui.accentGradient(10) else ui.cardSurface(Palette.SURFACE, 10, Palette.BORDER)
                setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (!isCurrent && !isNewer) {
                        host.toast("Note: Android blocks downgrading over a newer build. Save a backup first if needed.")
                    }
                    install(r)
                }
            }
            val headerRow = LinearLayout(ui.ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(ui.dp(10), ui.dp(10), ui.dp(8), ui.dp(10))
                val titleCol = ui.vstack(
                    2,
                    ui.hstack(
                        6,
                        ui.text("v${r.version}", 15f, Palette.TEXT, Ui.Weight.BOLD),
                        ui.text(badgeText, 9.5f, tagColor, Ui.Weight.BOLD).apply {
                            background = ui.rounded(
                                when {
                                    isCurrent -> 0x2222C55E
                                    isNewer -> 0x223B82F6
                                    else -> 0x2264748B
                                },
                                6,
                            )
                            setPadding(ui.dp(6), ui.dp(2), ui.dp(6), ui.dp(2))
                        },
                    ),
                    if (meta.isNotBlank()) ui.text(meta, 11f, Palette.MUTED) else View(ui.ctx),
                )
                addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(
                    inlineInstallBtn,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = ui.dp(4) },
                )
                addView(chevron)
                setOnClickListener {
                    expandedVersion = if (expandedVersion == r.version) null else r.version
                    renderHistory(releases)
                }
            }
            val rowBox = ui.vstack(0).apply {
                background = ui.rounded(Palette.INSET, 14, if (expanded) Palette.ACCENT else Palette.BORDER)
                addView(headerRow)
            }
            if (expanded) {
                val notesBody = ui.text(
                    r.notes.ifBlank { "No release notes provided for v${r.version}." },
                    12.5f,
                    Palette.TEXT_SOFT,
                )
                val btnLabel = when {
                    isCurrent -> "Reinstall v${r.version}"
                    isNewer -> "Update to v${r.version}"
                    else -> "Download & Install v${r.version}"
                }
                val actionBtn = ui.button(btnLabel, if (isNewer) Ui.Btn.PRIMARY else Ui.Btn.SECONDARY, 42) {
                    if (!isCurrent && !isNewer) {
                        host.toast("Note: Android blocks downgrading over a newer build. Save a backup first if needed.")
                    }
                    install(r)
                }
                val ghBtn = ui.button("Open On GitHub", Ui.Btn.SECONDARY, 38) { host.openUrl(r.pageUrl) }
                val details = ui.vstack(
                    8,
                    *listOfNotNull(
                        notesBody,
                        if (!isCurrent && !isNewer) {
                            ui.text(
                                "Note: Android requires uninstalling the newer app before installing an older versionCode. Save a backup in Settings → Backup first.",
                                11f,
                                Palette.MUTED,
                            )
                        } else null,
                        actionBtn,
                        ghBtn,
                    ).toTypedArray(),
                ).apply {
                    setPadding(ui.dp(12), ui.dp(2), ui.dp(12), ui.dp(12))
                }
                rowBox.addView(details)
            }
            historyList.addView(rowBox)
        }
    }

    private var dlVersionShown: String? = null
    private var dlTitle: android.widget.TextView? = null
    private var dlBar: ProgressBar? = null
    private var dlDetail: android.widget.TextView? = null

    private fun render(s: State) {
        val (label, color) = when (s) {
            State.Idle -> "Tap To Check" to Palette.MUTED
            State.Checking -> "Checking…" to Palette.ACCENT_SOFT
            is State.UpToDate -> "Up To Date" to Palette.OK
            is State.Available -> "Update Found" to Palette.ACCENT_SOFT
            is State.Downloading -> "Downloading" to Palette.ACCENT_SOFT
            is State.Installing -> "Installing" to Palette.ACCENT_SOFT
            is State.Failed -> "Failed" to Palette.DANGER
        }
        status.text = label
        status.setTextColor(color)

        // Keep a discovered update visible while a passive recheck runs instead of flashing the card away.
        if (s is State.Checking && Updater.availableRelease != null && card.childCount > 0) return
        if (s is State.Downloading) {
            downloading(s)
            card.visibility = View.VISIBLE
            card.background = ui.cardSurface(Palette.SURFACE, 20, Palette.BORDER)
            return
        }
        dlVersionShown = null
        dlTitle = null
        dlBar = null
        dlDetail = null
        card.removeAllViews()
        when (s) {
            is State.Available -> available(s.release)
            State.Checking -> Updater.availableRelease?.let { available(it) }
            is State.Installing -> {
                card.addView(ui.text("Installing v${s.release.version}", 16f, Palette.TEXT, Ui.Weight.MEDIUM))
                card.addView(ui.text("Confirm in Android's prompt. If you dismissed the prompt or Android blocked it, tap Cancel below.", 13f, Palette.MUTED))
                card.addView(ui.button("Cancel / Reset", Ui.Btn.SECONDARY, 42) { Updater.reset() })
            }
            is State.Failed -> {
                card.addView(ui.text(s.message, 13.5f, Palette.DANGER))
                card.addView(ui.button("Try Again", Ui.Btn.SECONDARY, 44) {
                    if (s.release != null) install(s.release) else Updater.check(installed)
                })
                if (s.release != null) {
                    card.addView(ui.button("Open v${s.release.version} On GitHub", Ui.Btn.SECONDARY, 42) { host.openUrl(s.release.pageUrl) })
                }
            }
            else -> Unit
        }
        card.visibility = if (card.childCount > 0) View.VISIBLE else View.GONE
        card.background = ui.cardSurface(Palette.SURFACE, 20, if (s is State.Available) Palette.ACCENT else Palette.BORDER)
    }

    private fun available(r: Release) {
        card.addView(ui.text("SuperAccess v${r.version}", 17f, Palette.TEXT, Ui.Weight.BOLD))
        val size = if (r.apkSize > 0) " · ${mb(r.apkSize)} MB" else ""
        val date = if (r.publishedAt.isNotBlank()) " · ${r.publishedAt}" else ""
        card.addView(ui.text("You have v$installed$size$date", 13f, Palette.MUTED))
        if (r.notes.isNotBlank()) {
            card.addView(ui.text("What's New", 14f, Palette.TEXT, Ui.Weight.MEDIUM))
            card.addView(ui.text(r.notes, 13f, Palette.TEXT_SOFT))
        }
        card.addView(ui.button("Download And Install", Ui.Btn.PRIMARY, 48) { install(r) })
        card.addView(ui.button("View On GitHub", Ui.Btn.SECONDARY, 44) { host.openUrl(r.pageUrl) })
    }

    private fun downloading(s: State.Downloading) {
        if (dlVersionShown != s.release.version || dlBar == null) {
            card.removeAllViews()
            dlVersionShown = s.release.version
            dlTitle = ui.text("Downloading v${s.release.version}", 16f, Palette.TEXT, Ui.Weight.MEDIUM)
            dlBar = ProgressBar(ui.ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                progressTintList = ColorStateList.valueOf(Palette.ACCENT)
            }
            dlDetail = ui.text("", 13f, Palette.MUTED)
            card.addView(dlTitle)
            card.addView(dlBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(8)))
            card.addView(dlDetail)
        }
        val bar = dlBar ?: return
        bar.isIndeterminate = s.total <= 0 || s.done <= 0L
        if (s.total > 0 && s.done > 0L) {
            bar.progress = (s.done * 1000 / s.total).toInt().coerceIn(0, 1000)
        }
        val of = if (s.total > 0) " of ${mb(s.total)}" else ""
        val phasePart = s.phase.takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty()
        dlDetail?.text = "$phasePart${mb(s.done)}$of MB"
    }

    private fun install(r: Release) {
        // Android asks once to let Mayuresh Nav install apps.
        if (Updater.busy) { host.toast("Update check or download in progress. Try again in a moment."); return }
        if (!host.packageManager.canRequestPackageInstalls()) {
            host.toast("Allow Mayuresh Nav to install apps, then come back and tap again")
            host.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${host.packageName}")),
            )
            return
        }
        Updater.install(host, r)
    }

    private fun mb(bytes: Long) = "%.1f".format(bytes / 1_048_576.0)
}
