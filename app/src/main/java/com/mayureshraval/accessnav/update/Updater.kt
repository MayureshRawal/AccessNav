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
    private val checkGate = UpdateCheckGate()
    private fun elapsed() = android.os.SystemClock.elapsedRealtime()
    @Volatile private var latestEtag: String? = null
    @Volatile private var cachedLatest: Release? = null
    @Volatile var availableRelease: Release? = null
        private set

    @Volatile var state: State = State.Idle
        private set

    fun addListener(l: (State) -> Unit) { listeners.add(l) }
    fun removeListener(l: (State) -> Unit) { listeners.remove(l) }

    @Synchronized private fun set(s: State) {
        // Reserve busy state synchronously so a second tap/navigation cannot launch a second request.
        state = s
        main.post { listeners.forEach { it(s) } }
    }

    val busy: Boolean
        get() = state is State.Checking || state is State.Downloading || state is State.Installing

    /** A deliberate manual check bypasses the normal time cooldown, but not an API rate limit. */
    fun check(installed: String): Boolean =
        requestCheck(installed, UpdateCheckGate.Trigger.MANUAL, true, true) { true }

    internal fun autoCheck(
        installed: String, trigger: UpdateCheckGate.Trigger, online: Boolean, stillForeground: () -> Boolean,
    ): Boolean = requestCheck(installed, trigger, online, stillForeground()) { stillForeground() }

    @Synchronized private fun requestCheck(
        installed: String, trigger: UpdateCheckGate.Trigger, online: Boolean, foreground: Boolean,
        stillForeground: () -> Boolean,
    ): Boolean {
        if (busy) return false
        val manual = trigger == UpdateCheckGate.Trigger.MANUAL
        if (com.mayureshraval.accessnav.util.SimHooks.isSim) {
            if (manual) set(State.Failed("Mayuresh Sim is a test build; it doesn't update from GitHub"))
            return false
        }
        if (!checkGate.tryStart(elapsed(), trigger, enabled = foreground, foreground = foreground, online = online)) return false
        set(State.Checking)
        Thread {
            try {
                val latest = fetchLatest()
                AppLog.d("Update", "Latest release ${latest.version}, installed $installed")
                val result = if (Versions.isNewer(latest.version, installed)) {
                    val prior = availableRelease?.takeIf { it.version == latest.version }
                    // Only fetch additional notes when discovery changes the version; never launch
                    // a second automatic request after the Activity has gone to the background.
                    val notes = if (prior != null && !manual) prior.notes else if (checkGate.quotaOpen(elapsed()) && (manual || stillForeground())) try {
                        ReleaseNotes.since(fetchNotes(), installed, latest.version).ifBlank { latest.notes }
                    } catch (e: Exception) {
                        AppLog.d("Update", "Couldn't read older release notes: $e")
                        latest.notes
                    } else latest.notes
                    val release = latest.copy(notes = notes)
                    availableRelease = release
                    State.Available(release)
                } else {
                    availableRelease = null
                    State.UpToDate(latest.version)
                }
                checkGate.finish(elapsed(), true)
                set(result)
            } catch (e: Exception) {
                AppLog.d("Update", "Check failed: $e")
                checkGate.finish(elapsed(), false)
                set(State.Failed(if (e is RateLimited) "GitHub update checks are temporarily rate-limited. Try later."
                    else "Couldn't reach GitHub. Check your connection."))
            }
        }.start()
        return true
    }

    /** Downloads [release] straight into an install session, retrying automatically on network switches. */
    @Synchronized fun install(ctx: Context, release: Release) {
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
        if (!checkGate.quotaOpen(elapsed())) {
            val cached = lastReleases
            main.post { onResult(if (cached.isNotEmpty()) Result.success(cached) else Result.failure(RateLimited())) }
            return
        }
        Thread {
            try {
                val list = ArrayList<Release>()
                val seen = HashSet<String>()
                var page = 1
                while (page <= 15) {
                    val conn = open("$ALL&page=$page")
                    conn.setRequestProperty("Accept", "application/vnd.github+json")
                    val arr = try {
                        val code = conn.responseCode
                        updateQuota(conn, code)
                        if (code != 200) {
                            if (page == 1) error("HTTP $code")
                            break
                        }
                        org.json.JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                    } finally { conn.disconnect() }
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
                    if (arr.length() < 100 || !checkGate.quotaOpen(elapsed())) break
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

    private class RateLimited : Exception("GitHub request quota reached")

    /** Honor explicit server throttles and keep a little headroom for manual release history. */
    private fun updateQuota(conn: HttpURLConnection, code: Int) {
        val retryHeader = conn.getHeaderField("Retry-After")
        val retrySeconds = retryHeader?.toLongOrNull() ?: retryHeader?.let {
            runCatching { (java.time.ZonedDateTime.parse(it, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - System.currentTimeMillis()) / 1000L }.getOrNull()
        }
        val remaining = conn.getHeaderField("X-RateLimit-Remaining")?.toIntOrNull()
        val resetSeconds = conn.getHeaderField("X-RateLimit-Reset")?.toLongOrNull()
        val limited = code == 429 || (code == 403 && (retrySeconds != null || remaining == 0))
        if (limited || (remaining != null && remaining <= 2)) {
            val untilReset = resetSeconds?.let { (it - System.currentTimeMillis() / 1000L) * 1000L }
            val wait = maxOf((retrySeconds ?: 0L).coerceIn(0L, 86_400L) * 1000L, untilReset ?: 0L)
                .takeIf { it > 0L } ?: 15 * 60_000L
            checkGate.limitUntil(elapsed() + wait.coerceIn(1_000L, 24 * 60 * 60_000L))
        }
        if (limited) throw RateLimited()
    }

    private fun fetchLatest(): Release {
        val conn = open(LATEST)
        try {
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            latestEtag?.let { conn.setRequestProperty("If-None-Match", it) }
            val code = conn.responseCode
            updateQuota(conn, code)
            if (code == 304) return cachedLatest ?: error("GitHub returned an empty cached release")
            if (code != 200) error("HTTP $code")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            require(!json.optBoolean("draft") && !json.optBoolean("prerelease")) { "Release is not published stable" }
            val assets = json.getJSONArray("assets")
            var apk: JSONObject? = null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (asset.optString("name").endsWith(".apk") && asset.optString("state", "uploaded") == "uploaded") { apk = asset; break }
            }
            apk ?: error("release has no uploaded APK")
            val version = json.getString("tag_name").removePrefix("v")
            require(version.matches(Regex("[0-9]+(?:\\.[0-9]+)+"))) { "Invalid stable version" }
            val url = apk.getString("browser_download_url")
            require(url.startsWith("https://github.com/$REPO/releases/download/", ignoreCase = true)) { "Unexpected APK download URL" }
            val release = Release(version, cleanNotes(json.optString("body")), json.optString("html_url", RELEASES_PAGE),
                url, apk.optLong("size", -1), formatPublishedAt(json.optString("published_at")))
            cachedLatest = release
            latestEtag = conn.getHeaderField("ETag")
            return release
        } finally { conn.disconnect() }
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
        try {
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            val code = conn.responseCode
            updateQuota(conn, code)
            if (code != 200) error("HTTP $code")
            val arr = org.json.JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
            return (0 until arr.length()).mapNotNull { i ->
                val r = arr.getJSONObject(i)
                if (r.optBoolean("draft") || r.optBoolean("prerelease")) null
                else r.optString("tag_name").removePrefix("v") to cleanNotes(r.optString("body"))
            }
        } finally { conn.disconnect() }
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
