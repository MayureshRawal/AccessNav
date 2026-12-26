package com.mayureshraval.accessnav.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Handler
import android.os.Looper
import com.mayureshraval.accessnav.BuildConfig
import com.mayureshraval.accessnav.util.AppLog
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/** A release published on GitHub. */
data class Release(
    val version: String,
    val notes: String,
    val pageUrl: String,
    val apkUrl: String,
    val apkSize: Long,
    val publishedAt: String = "",
)

/**
 * Checks the project's GitHub releases for a newer build, downloads its APK
 * and hands it to Android's installer. Every CI build is signed with the same
 * key, so a release installs over the current app and keeps its settings.
 */
object Updater {

    val REPO: String get() = BuildConfig.UPDATE_REPO
    private val LATEST: String get() = "https://api.github.com/repos/$REPO/releases/latest"
    val RELEASES_PAGE: String get() = "https://github.com/$REPO/releases"
    private val ALL: String get() = "https://api.github.com/repos/$REPO/releases?per_page=100"

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val latest: String) : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val done: Long, val total: Long, val phase: String = "") : State
        /** Waiting for the rider to confirm in Android's prompt. */
        data class Installing(val release: Release) : State
        data class Failed(val message: String, val release: Release? = null) : State
    }

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(State) -> Unit>()

    @Volatile var state: State = State.Idle
        private set

    fun addListener(l: (State) -> Unit) { listeners.add(l) }
    fun removeListener(l: (State) -> Unit) { listeners.remove(l) }

    private fun set(s: State) = main.post {
        state = s
        listeners.forEach { it(s) }
    }

    val busy: Boolean
        get() = state is State.Checking || state is State.Downloading || state is State.Installing

    /** Looks for a newer release than [installed]. */
    fun check(installed: String) {
        if (busy) return
        // The Mayuresh Sim test build is built locally and isn't on GitHub.
        if (com.mayureshraval.accessnav.util.SimHooks.isSim) {
            set(State.Failed("Mayuresh Sim is a test build; it doesn't update from GitHub"))
            return
        }
        set(State.Checking)
        Thread {
            try {
                val latest = fetchLatest()
                AppLog.d("Update", "Latest release ${latest.version}, installed $installed")
                if (Versions.isNewer(latest.version, installed)) {
                    // Skipped a few versions? Show what changed in all of them.
                    val notes = try {
                        ReleaseNotes.since(fetchNotes(), installed, latest.version).ifBlank { latest.notes }
                    } catch (e: Exception) {
                        AppLog.d("Update", "Couldn't read older release notes: $e")
                        latest.notes
                    }
                    set(State.Available(latest.copy(notes = notes)))
                } else {
                    set(State.UpToDate(latest.version))
                }
            } catch (e: Exception) {
                AppLog.d("Update", "Check failed: $e")
                set(State.Failed("Couldn't reach GitHub. Check your connection."))
            }
        }.start()
    }

    /** Downloads [release] straight into an install session, retrying automatically on network switches. */
    fun install(ctx: Context, release: Release) {
        if (busy) return
        val app = ctx.applicationContext
        set(State.Downloading(release, 0, release.apkSize, "Connecting…"))
        Thread {
            val installer = app.packageManager.packageInstaller
            var sessionId = -1
            var lastError: Exception? = null
            for (attempt in 1..3) {
                var conn: HttpURLConnection? = null
                try {
                    if (attempt > 1) {
                        set(State.Downloading(release, 0, release.apkSize, "Retrying on current network ($attempt/3)…"))
                        Thread.sleep(600L * (attempt - 1))
                    }
                    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                    params.setAppPackageName(app.packageName)
                    if (release.apkSize > 0) params.setSize(release.apkSize)
                    sessionId = installer.createSession(params)
                    installer.openSession(sessionId).use { session ->
                        conn = open(release.apkUrl)
                        val code = conn!!.responseCode
                        if (code !in 200..299) error("HTTP $code")
                        val total = conn!!.contentLengthLong.takeIf { it > 0 } ?: release.apkSize
                        set(State.Downloading(release, 0, total, "Downloading…"))
                        conn!!.inputStream.use { input ->
                            session.openWrite("mayuresh-nav.apk", 0, total.takeIf { it > 0 } ?: -1).use { out ->
                                val buf = ByteArray(64 * 1024)
                                var done = 0L
                                var lastShown = 0L
                                var lastShownMs = 0L
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    done += n
                                    val nowMs = System.currentTimeMillis()
                                    if (done - lastShown >= 48 * 1024 || nowMs - lastShownMs >= 100L) {
                                        lastShown = done
                                        lastShownMs = nowMs
                                        set(State.Downloading(release, done, total, "Downloading…"))
                                    }
                                }
                                set(State.Downloading(release, done, total, "Preparing install…"))
                                session.fsync(out)
                            }
                        }
                        AppLog.d("Update", "Downloaded ${release.version} on attempt $attempt, asking Android to install")
                        set(State.Installing(release))
                        val intent = Intent(app, InstallReceiver::class.java).putExtra(InstallReceiver.EXTRA_VERSION, release.version)
                        val pi = PendingIntent.getBroadcast(
                            app, sessionId, intent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                        )
                        PostUpdate.expect(app, release.version)
                        session.commit(pi.intentSender)
                    }
                    return@Thread
                } catch (e: Exception) {
                    lastError = e
                    PostUpdate.clearExpected(app, release.version)
                    AppLog.d("Update", "Download attempt $attempt failed: $e")
                    if (sessionId >= 0) {
                        try { installer.abandonSession(sessionId) } catch (_: Exception) {}
                        sessionId = -1
                    }
                } finally {
                    conn?.disconnect()
                }
            }
            AppLog.d("Update", "All download attempts failed: $lastError")
            set(State.Failed("Download failed. Check connection and try again.", release))
        }.start()
    }

    /** Clears a stuck Installing state if the user dismissed Android's prompt without a callback. */
    fun reset() {
        if (state is State.Installing) set(State.Idle)
    }

    /** Called by [InstallReceiver] when Android reports how the install went. */
    internal fun finished(ok: Boolean, message: String?) {
        val release = (state as? State.Installing)?.release
        if (ok) {
            set(State.Idle) // The app restarts on the new version.
        } else {
            val friendly = when {
                message.isNullOrBlank() -> "Install cancelled or blocked by Android."
                message.contains("VERSION_DOWNGRADE", ignoreCase = true) ->
                    "Android blocked downgrading over a newer versionCode. Save a backup first, uninstall the current app, then install v${release?.version ?: "this release"}."
                else -> message
            }
            set(State.Failed(friendly, release))
        }
    }

    @Volatile var lastReleases: List<Release> = emptyList()
        private set

    /** Fetches all published non-draft releases that include an APK asset (newest first), across all pages. */
    fun fetchAllReleases(onResult: (Result<List<Release>>) -> Unit) {
        Thread {
            try {
                val list = ArrayList<Release>()
                val seen = HashSet<String>()
                var page = 1
                while (page <= 15) {
                    val conn = open("$ALL&page=$page")
                    conn.setRequestProperty("Accept", "application/vnd.github+json")
                    if (conn.responseCode != 200) {
                        if (page == 1) error("HTTP ${conn.responseCode}")
                        break
                    }
                    val arr = org.json.JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                    if (arr.length() == 0) break
                    for (i in 0 until arr.length()) {
                        val r = arr.getJSONObject(i)
                        if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
                        val version = r.optString("tag_name").removePrefix("v")
                        if (version.isBlank() || !seen.add(version)) continue
                        val assets = r.optJSONArray("assets") ?: continue
                        var apk: JSONObject? = null
                        for (j in 0 until assets.length()) {
                            val a = assets.getJSONObject(j)
                            if (a.optString("name").endsWith(".apk")) { apk = a; break }
                        }
                        if (apk == null) continue
                        list += Release(
                            version = version,
                            notes = cleanNotes(r.optString("body")),
                            pageUrl = r.optString("html_url", RELEASES_PAGE),
                            apkUrl = apk.optString("browser_download_url"),
                            apkSize = apk.optLong("size", -1),
                            publishedAt = formatPublishedAt(r.optString("published_at")),
                        )
                    }
                    if (page == 1 && list.isNotEmpty()) {
                        val snapshot = list.toList()
                        lastReleases = snapshot
                        main.post { onResult(Result.success(snapshot)) }
                    }
                    if (arr.length() < 100) break
                    page++
                }
                val finalList = list.toList()
                lastReleases = finalList
                main.post { onResult(Result.success(finalList)) }
            } catch (e: Exception) {
                AppLog.d("Update", "Failed to load release history: $e")
                main.post { onResult(Result.failure(e)) }
            }
        }.start()
    }

    private fun fetchLatest(): Release {
        val conn = open(LATEST)
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val json = JSONObject(body)
        val assets = json.getJSONArray("assets")
        var apk: JSONObject? = null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.getString("name").endsWith(".apk")) { apk = a; break }
        }
        apk ?: error("release has no APK")
        return Release(
            version = json.getString("tag_name").removePrefix("v"),
            notes = cleanNotes(json.optString("body")),
            pageUrl = json.optString("html_url", RELEASES_PAGE),
            apkUrl = apk.getString("browser_download_url"),
            apkSize = apk.optLong("size", -1),
            publishedAt = formatPublishedAt(json.optString("published_at")),
        )
    }

    private fun formatPublishedAt(iso: String): String {
        if (iso.isBlank()) return ""
        return try {
            java.time.Instant.parse(iso)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", java.util.Locale.US))
        } catch (_: Exception) {
            iso.take(10)
        }
    }

    /** Every recent release as (version, notes). */
    private fun fetchNotes(): List<Pair<String, String>> {
        val conn = open(ALL)
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
        val arr = org.json.JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
        return (0 until arr.length()).mapNotNull { i ->
            val r = arr.getJSONObject(i)
            if (r.optBoolean("draft") || r.optBoolean("prerelease")) null
            else r.optString("tag_name").removePrefix("v") to cleanNotes(r.optString("body"))
        }
    }

    /** The release notes list commits as "- message (abc1234)"; keep the messages. */
    private fun cleanNotes(body: String): String =
        body.lines()
            .map { it.trim() }
            .filter { it.startsWith("- ") || it.startsWith("* ") }
            .joinToString("\n") { "• " + it.drop(2).replace(Regex("""\s*\(?\b[0-9a-f]{7,40}\b\)?$"""), "") }
            .ifEmpty { body.trim() }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            useCaches = false
            connectTimeout = 8_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "MayureshNav")
            setRequestProperty("Connection", "close")
        }
}
