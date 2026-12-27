package com.mayureshraval.accessnav.nav

import android.content.Context
import com.mayureshraval.accessnav.util.AppLog
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * Manages the prebuilt 3D flyover data pack stored permanently in app data (filesDir).
 *
 * Downloads the compact gzipped pack from GitHub on first use, verifies SHA-256 integrity,
 * decompresses it once into app data, and serves it directly to the WebView via same-origin
 * shouldInterceptRequest() so toggling 3D is instant and completely offline afterwards.
 */
object FlyoverPackStore {
    const val PACK_VERSION = 5
    const val EXPECTED_GZ_BYTES = 580_000L
    private const val DIR_NAME = "flyovers"
    private const val FILE_NAME = "mumbai_thane_150km_v5.json"
    private const val META_NAME = "mumbai_thane_150km_v5.meta.json"
    private const val VIRTUAL_URL_PATH = "/__accessnav__/flyovers.json"

    private val DOWNLOAD_URLS = listOf(
        "github-raw" to "https://raw.githubusercontent.com/MayureshRawal/AccessNav/master/data/flyovers/mumbai_thane_150km_v5.json.gz",
        "jsdelivr" to "https://cdn.jsdelivr.net/gh/MayureshRawal/AccessNav@master/data/flyovers/mumbai_thane_150km_v5.json.gz",
    )

    private val META_URLS = listOf(
        "github-raw" to "https://raw.githubusercontent.com/MayureshRawal/AccessNav/master/data/flyovers/mumbai_thane_150km_v5.meta.json",
        "jsdelivr" to "https://cdn.jsdelivr.net/gh/MayureshRawal/AccessNav@master/data/flyovers/mumbai_thane_150km_v5.meta.json",
    )

    data class Status(
        val ready: Boolean,
        val count: Int,
        val sizeBytes: Long,
        val region: String,
    )

    data class DownloadResult(
        val ok: Boolean,
        val file: File?,
        val count: Int,
        val error: String = "",
    )

    fun isVirtualPackUrl(url: String): Boolean =
        url.startsWith("https://localhost$VIRTUAL_URL_PATH")

    fun packFile(context: Context): File =
        File(File(context.filesDir, DIR_NAME), FILE_NAME)

    private fun metaFile(context: Context): File =
        File(File(context.filesDir, DIR_NAME), META_NAME)

    fun localStatus(context: Context): Status {
        val f = packFile(context)
        if (!f.exists() || f.length() < 1024L) {
            return Status(ready = false, count = 0, sizeBytes = 0L, region = "")
        }
        val meta = runCatching { JSONObject(metaFile(context).readText()) }.getOrNull()
        if (meta == null || meta.optInt("version") != PACK_VERSION || meta.optLong("rawBytes") != f.length()) {
            return Status(ready = false, count = 0, sizeBytes = 0L, region = "")
        }
        return Status(true, meta.optInt("count"), f.length(), meta.optString("region"))
    }

    /**
     * Checks GitHub metadata for a newer flyover pack (by SHA-256) compared to the local copy.
     * Returns the new SHA-256 string if an update is available, or null if up to date / unreachable.
     */
    fun checkRemoteUpdate(context: Context): String? {
        val localMeta = runCatching { JSONObject(metaFile(context).readText()) }.getOrNull()
        val localSha = localMeta?.optString("sha256", "")?.trim().orEmpty()
        for ((label, metaUrl) in META_URLS) {
            val conn = runCatching { URL(metaUrl).openConnection() as HttpURLConnection }.getOrNull() ?: continue
            try {
                conn.useCaches = false
                conn.connectTimeout = 3_500
                conn.readTimeout = 4_500
                conn.setRequestProperty("User-Agent", "AccessNav/1.0 FlyoverPack")
                conn.setRequestProperty("Connection", "close")
                val code = conn.responseCode
                if (code !in 200..299) continue
                val obj = JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                if (obj.optInt("version") != PACK_VERSION) continue
                val remoteSha = obj.optString("sha256", "").trim()
                if (remoteSha.isBlank()) continue
                if (!remoteSha.equals(localSha, ignoreCase = true)) {
                    AppLog.d("Flyover3D", "pack update found [$label]: local=${localSha.take(8)} remote=${remoteSha.take(8)}")
                    return remoteSha
                }
                AppLog.d("Flyover3D", "pack up to date [$label]: sha=${localSha.take(8)}")
                return null
            } catch (ex: Exception) {
                AppLog.d("Flyover3D", "pack update check [$label] failed: ${ex.javaClass.simpleName}")
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    fun downloadPack(
        context: Context,
        expectedSha256: String? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int, phase: String) -> Unit,
    ): DownloadResult {
        val dir = File(context.filesDir, DIR_NAME)
        if (!dir.exists() && !dir.mkdirs()) {
            val msg = "cannot create app data dir: ${dir.absolutePath}"
            AppLog.d("Flyover3D", "pack ERROR: $msg")
            return DownloadResult(false, null, 0, msg)
        }

        // Fetch remote metadata first (best-effort) with tight timeouts so progress never feels frozen.
        var shaTarget = expectedSha256?.takeIf { it.isNotBlank() }
        var totalExpected = EXPECTED_GZ_BYTES
        for ((label, metaUrl) in META_URLS) {
            val conn = runCatching { URL(metaUrl).openConnection() as HttpURLConnection }.getOrNull() ?: continue
            try {
                conn.useCaches = false
                conn.connectTimeout = 3_500
                conn.readTimeout = 4_500
                conn.setRequestProperty("User-Agent", "AccessNav/1.0 FlyoverPack")
                conn.setRequestProperty("Connection", "close")
                val code = conn.responseCode
                AppLog.d("Flyover3D", "meta [$label] HTTP $code ($metaUrl)")
                if (code in 200..299) {
                    val txt = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val obj = JSONObject(txt)
                    if (obj.optInt("version") != PACK_VERSION) continue
                    val gzB = obj.optLong("gzBytes", 0L)
                    if (gzB > 0L) totalExpected = gzB
                    val sha = obj.optString("sha256", "").trim()
                    if (sha.isNotBlank()) shaTarget = sha
                    AppLog.d("Flyover3D", "meta ok: version=${obj.optInt("version")} count=${obj.optInt("count")} gzBytes=$totalExpected sha=${shaTarget?.take(12)}")
                    break
                }
            } catch (ex: Exception) {
                AppLog.d("Flyover3D", "meta [$label] failed: ${ex.javaClass.simpleName}: ${ex.message}")
            } finally {
                conn.disconnect()
            }
        }

        val errors = ArrayList<String>()
        for ((label, urlStr) in DOWNLOAD_URLS) {
            for (attempt in 1..2) {
                val t0 = System.currentTimeMillis()
                AppLog.d("Flyover3D", "download start [$label] attempt $attempt: $urlStr")
                onProgress(0L, totalExpected, 0, if (attempt > 1) "Retrying on current network…" else "Connecting…")
                val conn = runCatching { URL(urlStr).openConnection() as HttpURLConnection }.getOrNull()
                if (conn == null) {
                    errors += "$label:bad-url"
                    break
                }
                try {
                    conn.useCaches = false
                    conn.instanceFollowRedirects = true
                    conn.connectTimeout = 6_000
                    conn.readTimeout = 12_000
                    conn.setRequestProperty("User-Agent", "AccessNav/1.0 FlyoverPack")
                    conn.setRequestProperty("Accept-Encoding", "identity")
                    conn.setRequestProperty("Connection", "close")
                    val code = conn.responseCode
                    AppLog.d("Flyover3D", "download [$label] HTTP $code contentLength=${conn.contentLengthLong}")
                    if (code !in 200..299) {
                        errors += "$label:http$code"
                        break
                    }
                    val totalBytes = if (conn.contentLengthLong > 0L) conn.contentLengthLong else totalExpected
                    val baos = ByteArrayOutputStream(totalBytes.toInt().coerceAtLeast(32_768))
                    val buf = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastLoggedPct = -1
                    var lastUiMs = 0L
                    var lastUiPct = -1
                    conn.inputStream.use { input ->
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            baos.write(buf, 0, n)
                            downloaded += n
                            val pct = ((downloaded * 100L) / totalBytes.coerceAtLeast(1L)).toInt().coerceIn(0, 99)
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastUiMs >= 45L || pct >= lastUiPct + 2) {
                                lastUiMs = nowMs
                                lastUiPct = pct
                                onProgress(downloaded, totalBytes, pct, "Downloading 3D flyovers…")
                            }
                            if (pct >= lastLoggedPct + 25) {
                                lastLoggedPct = pct
                                AppLog.d("Flyover3D", "download [$label] $pct% ($downloaded / $totalBytes B)")
                            }
                        }
                    }
                    val gzBytes = baos.toByteArray()
                    val dlMs = System.currentTimeMillis() - t0
                    AppLog.d("Flyover3D", "download [$label] complete: ${gzBytes.size} B in ${dlMs}ms")

                if (shaTarget != null) {
                    val actualSha = sha256Hex(gzBytes)
                    if (!actualSha.equals(shaTarget, ignoreCase = true)) {
                        val msg = "$label:sha-mismatch(expected=${shaTarget.take(8)},got=${actualSha.take(8)})"
                        AppLog.d("Flyover3D", "verify FAIL: $msg")
                        errors += msg
                        continue
                    }
                    AppLog.d("Flyover3D", "verify SHA-256 ok: ${actualSha.take(16)}…")
                }

                onProgress(downloaded, totalBytes, 99, "Saving to app data…")
                val u0 = System.currentTimeMillis()
                val jsonBytes = if (gzBytes.size >= 2 && gzBytes[0] == 0x1f.toByte() && gzBytes[1] == 0x8b.toByte()) {
                    GZIPInputStream(ByteArrayInputStream(gzBytes)).use { it.readBytes() }
                } else {
                    gzBytes
                }
                val root = JSONObject(String(jsonBytes, Charsets.UTF_8))
                val decks = root.optJSONArray("decks")
                if (root.optInt("v") != PACK_VERSION || root.optString("source") != "osm-bridge-ways" ||
                    decks == null || decks.length() == 0 || root.optInt("count") != decks.length()
                ) {
                    errors += "$label:invalid-pack"
                    continue
                }
                val count = decks.length()
                val region = root.optString("region", "Mumbai + Thane (150 km)")

                val tmpFile = File(dir, "$FILE_NAME.tmp")
                tmpFile.writeBytes(jsonBytes)
                val destFile = packFile(context)
                if (destFile.exists()) destFile.delete()
                if (!tmpFile.renameTo(destFile)) {
                    tmpFile.copyTo(destFile, overwrite = true)
                    tmpFile.delete()
                }
                metaFile(context).writeText(
                    JSONObject()
                        .put("version", root.optInt("v", PACK_VERSION))
                        .put("count", count)
                        .put("region", region)
                        .put("rawBytes", jsonBytes.size)
                        .put("gzBytes", gzBytes.size)
                        .put("sha256", sha256Hex(gzBytes))
                        .put("savedAt", System.currentTimeMillis())
                        .toString()
                )
                val unzipMs = System.currentTimeMillis() - u0
                AppLog.d("Flyover3D", "SAVED app data: ${destFile.absolutePath} decks=$count raw=${jsonBytes.size}B in ${unzipMs}ms")
                onProgress(totalBytes, totalBytes, 100, "Ready ($count flyovers)")
                return DownloadResult(true, destFile, count)
            } catch (ex: Exception) {
                val msg = "$label:${ex.javaClass.simpleName}:${ex.message?.take(60)}"
                AppLog.d("Flyover3D", "download ERROR attempt $attempt $msg")
                if (attempt == 2) errors += msg
                else runCatching { Thread.sleep(400L) }
            } finally {
                conn.disconnect()
            }
            }
        }
        val finalErr = errors.joinToString("; ").ifBlank { "no download mirrors available" }
        AppLog.d("Flyover3D", "ALL mirrors failed: $finalErr")
        return DownloadResult(false, null, 0, finalErr)
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b.toInt() and 0xff))
        }
        return sb.toString()
    }
}
