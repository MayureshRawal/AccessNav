package com.mayureshraval.accessnav.nav

import android.content.Context
import android.webkit.WebResourceResponse
import com.mayureshraval.accessnav.util.AppLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.LinkedHashSet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/**
 * Downloads and caches OSM map tiles on disk for offline region travel and
 * offline route + alternate-route (outbound & return) corridors.
 */
object OfflineMapTiles {
    data class TileCoord(val z: Int, val x: Int, val y: Int)

    data class SavedRegion(
        val id: String,
        val name: String,
        val kind: String, // "region" or "route"
        val tileCount: Int,
        val sizeBytes: Long,
        val savedAtMs: Long,
    )

    data class DownloadResult(
        val ok: Boolean,
        val downloaded: Int,
        val skipped: Int,
        val failed: Int,
        val totalBytes: Long,
        val error: String? = null,
    )

    private const val MAX_TILES_PER_JOB = 320
    private const val USER_AGENT = "AccessNav/1.0 (offline region cache; Android)"

    private fun rootDir(ctx: Context): File = File(ctx.applicationContext.filesDir, "offline_tiles").also { it.mkdirs() }
    private fun tileFile(ctx: Context, z: Int, x: Int, y: Int, source: String = "osm"): File {
        val ext = if (source == "sat") "jpg" else "png"
        return File(File(File(rootDir(ctx), source), "$z"), "$x/$y.$ext")
    }
    internal data class CachedTile(val coord: TileCoord, val source: String, val file: File)

    /** Include older downloads and only count tiles that were actually written. */
    internal fun cachedTiles(ctx: Context): List<CachedTile> {
        val root = rootDir(ctx)
        return listOf("osm", "sat").flatMap { source ->
            val directory = File(root, source)
            val extension = if (source == "sat") "jpg" else "png"
            directory.walkTopDown().maxDepth(3).mapNotNull { file ->
                if (!file.isFile || file.extension != extension || file.length() <= 256L) return@mapNotNull null
                val z = file.parentFile?.parentFile?.name?.toIntOrNull() ?: return@mapNotNull null
                if (z !in 0..22) return@mapNotNull null
                val x = file.parentFile?.name?.toIntOrNull() ?: return@mapNotNull null
                val y = file.nameWithoutExtension.toIntOrNull() ?: return@mapNotNull null
                val max = 1 shl z
                if (x !in 0 until max || y !in 0 until max) return@mapNotNull null
                CachedTile(TileCoord(z, x, y), source, file)
            }.toList()
        }.sortedWith(compareBy({ it.source }, { it.coord.z }, { it.coord.x }, { it.coord.y }))
    }

    private fun regionsFile(ctx: Context): File = File(rootDir(ctx), "regions.json")

    private fun latLngToTile(lat: Double, lng: Double, zoom: Int): Pair<Int, Int> {
        val n = 1 shl zoom
        val safeLat = lat.coerceIn(-85.0511, 85.0511)
        val latRad = safeLat * PI / 180.0
        val x = floor((lng + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
        val y = floor((1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n).toInt().coerceIn(0, n - 1)
        return x to y
    }

    /** Computes Web Mercator tiles covering a circle of [radiusKm] around ([lat], [lng]). */
    fun tilesForRegion(
        lat: Double,
        lng: Double,
        radiusKm: Double,
        zooms: IntRange = 12..15,
        maxTiles: Int = MAX_TILES_PER_JOB,
    ): List<TileCoord> {
        val dLat = radiusKm / 111.0
        val dLng = radiusKm / max(10.0, 111.0 * cos(lat * PI / 180.0))
        val set = LinkedHashSet<TileCoord>()
        for (z in zooms) {
            val (x0, y0) = latLngToTile(lat + dLat, lng - dLng, z)
            val (x1, y1) = latLngToTile(lat - dLat, lng + dLng, z)
            for (x in min(x0, x1)..max(x0, x1)) {
                for (y in min(y0, y1)..max(y0, y1)) {
                    if (set.size >= maxTiles) return set.toList()
                    set.add(TileCoord(z, x, y))
                }
            }
        }
        return set.toList()
    }

    /**
     * Computes Web Mercator tiles covering one or more polylines (active route +
     * alternate routes for outbound & return travel) with a [bufferKm] corridor.
     */
    fun tilesForRoutes(
        routes: List<List<Pair<Double, Double>>>,
        bufferKm: Double = 0.65,
        zooms: IntRange = 12..15,
        maxTiles: Int = MAX_TILES_PER_JOB,
    ): List<TileCoord> {
        val set = LinkedHashSet<TileCoord>()
        for (z in zooms) {
            for (pts in routes) {
                if (pts.isEmpty()) continue
                val step = max(1, pts.size / 160)
                var i = 0
                while (i < pts.size) {
                    val (lat, lng) = pts[i]
                    val dLat = bufferKm / 111.0
                    val dLng = bufferKm / max(10.0, 111.0 * cos(lat * PI / 180.0))
                    val (x0, y0) = latLngToTile(lat + dLat, lng - dLng, z)
                    val (x1, y1) = latLngToTile(lat - dLat, lng + dLng, z)
                    for (x in min(x0, x1)..max(x0, x1)) {
                        for (y in min(y0, y1)..max(y0, y1)) {
                            if (set.size >= maxTiles) return set.toList()
                            set.add(TileCoord(z, x, y))
                        }
                    }
                    i += step
                }
            }
        }
        return set.toList()
    }

    fun downloadTiles(
        ctx: Context,
        name: String,
        kind: String,
        tiles: List<TileCoord>,
        source: String = "osm",
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
    ): DownloadResult {
        if (tiles.isEmpty()) return DownloadResult(ok = false, downloaded = 0, skipped = 0, failed = 0, totalBytes = 0L, error = "No tiles in selection")
        val appCtx = ctx.applicationContext
        val total = tiles.size
        val doneCount = AtomicInteger(0)
        val downloaded = AtomicInteger(0)
        val skipped = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val bytes = AtomicInteger(0)

        val pool = Executors.newFixedThreadPool(4)
        try {
            val futures = tiles.map { tile ->
                pool.submit {
                    val f = tileFile(appCtx, tile.z, tile.x, tile.y, source)
                    if (f.exists() && f.length() > 256L) {
                        skipped.incrementAndGet()
                        bytes.addAndGet(f.length().toInt())
                    } else {
                        var conn: HttpURLConnection? = null
                        try {
                            val urlStr = if (source == "sat") {
                                "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/${tile.z}/${tile.y}/${tile.x}"
                            } else {
                                "https://tile.openstreetmap.org/${tile.z}/${tile.x}/${tile.y}.png"
                            }
                            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                                connectTimeout = 8000
                                readTimeout = 10000
                                setRequestProperty("User-Agent", USER_AGENT)
                            }
                            if (conn.responseCode in 200..299) {
                                f.parentFile?.mkdirs()
                                val tmp = File(f.parentFile, f.name + ".tmp")
                                conn.inputStream.use { input ->
                                    tmp.outputStream().use { output -> input.copyTo(output) }
                                }
                                if (tmp.length() > 256L) {
                                    tmp.renameTo(f)
                                    downloaded.incrementAndGet()
                                    bytes.addAndGet(f.length().toInt())
                                } else {
                                    tmp.delete()
                                    failed.incrementAndGet()
                                }
                            } else {
                                failed.incrementAndGet()
                            }
                        } catch (e: Exception) {
                            failed.incrementAndGet()
                        } finally {
                            runCatching { conn?.disconnect() }
                        }
                    }
                    val d = doneCount.incrementAndGet()
                    if (d == total || d % 8 == 0) {
                        onProgress?.invoke(d, total)
                    }
                }
            }
            futures.forEach { runCatching { it.get() } }
        } finally {
            pool.shutdown()
        }

        val okCount = downloaded.get() + skipped.get()
        if (okCount > 0) {
            saveRegionMeta(
                appCtx,
                SavedRegion(
                    id = "${kind}_${source}_${System.currentTimeMillis()}",
                    name = name,
                    kind = kind,
                    tileCount = okCount,
                    sizeBytes = bytes.get().toLong(),
                    savedAtMs = System.currentTimeMillis(),
                ),
            )
        }
        return DownloadResult(
            ok = okCount > 0,
            downloaded = downloaded.get(),
            skipped = skipped.get(),
            failed = failed.get(),
            totalBytes = bytes.get().toLong(),
            error = if (okCount == 0) "Download failed (check network)" else null,
        )
    }

    /** Serves cached OSM or Esri Satellite tiles for offline WebView requests. */
    fun interceptTile(ctx: Context, url: String): WebResourceResponse? {
        val satMatch = Regex("World_Imagery/MapServer/tile/(\\d+)/(\\d+)/(\\d+)").find(url)
        if (satMatch != null) {
            val z = satMatch.groupValues[1].toIntOrNull() ?: return null
            val y = satMatch.groupValues[2].toIntOrNull() ?: return null
            val x = satMatch.groupValues[3].toIntOrNull() ?: return null
            val f = tileFile(ctx, z, x, y, "sat")
            if (!f.exists() || f.length() <= 256L) return null
            return runCatching {
                WebResourceResponse(
                    "image/jpeg",
                    null,
                    200,
                    "OK",
                    mapOf("Cache-Control" to "max-age=2592000"),
                    FileInputStream(f),
                )
            }.getOrNull()
        }
        if (!url.contains("tile.openstreetmap.org/")) return null
        val m = Regex("tile\\.openstreetmap\\.org/(\\d+)/(\\d+)/(\\d+)\\.png").find(url) ?: return null
        val z = m.groupValues[1].toIntOrNull() ?: return null
        val x = m.groupValues[2].toIntOrNull() ?: return null
        val y = m.groupValues[3].toIntOrNull() ?: return null
        val f = tileFile(ctx, z, x, y, "osm")
        if (!f.exists() || f.length() <= 256L) return null
        return runCatching {
            WebResourceResponse(
                "image/png",
                null,
                200,
                "OK",
                mapOf("Cache-Control" to "max-age=2592000"),
                FileInputStream(f),
            )
        }.getOrNull()
    }

    fun listSavedRegions(ctx: Context): List<SavedRegion> = try {
        val f = regionsFile(ctx)
        if (!f.exists()) emptyList() else {
            val arr = JSONArray(f.readText())
            val out = ArrayList<SavedRegion>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out += SavedRegion(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    kind = o.optString("kind", "region"),
                    tileCount = o.optInt("tiles", 0),
                    sizeBytes = o.optLong("bytes", 0L),
                    savedAtMs = o.optLong("at", 0L),
                )
            }
            out
        }
    } catch (e: Exception) {
        AppLog.d("OfflineMaps", "Could not read regions: $e")
        emptyList()
    }

    fun totalCacheBytes(ctx: Context): Long = try {
        val dir = rootDir(ctx)
        if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile && it.name != "regions.json" }.sumOf { it.length() }
    } catch (_: Exception) {
        0L
    }

    fun clearAll(ctx: Context) {
        runCatching {
            rootDir(ctx).deleteRecursively()
            rootDir(ctx).mkdirs()
        }
    }

    private fun saveRegionMeta(ctx: Context, entry: SavedRegion) {
        try {
            val existing = listSavedRegions(ctx).filterNot { it.name == entry.name && it.kind == entry.kind }
            val all = listOf(entry) + existing
            val arr = JSONArray()
            all.take(20).forEach { r ->
                arr.put(
                    JSONObject()
                        .put("id", r.id)
                        .put("name", r.name)
                        .put("kind", r.kind)
                        .put("tiles", r.tileCount)
                        .put("bytes", r.sizeBytes)
                        .put("at", r.savedAtMs),
                )
            }
            regionsFile(ctx).writeText(arr.toString())
        } catch (e: Exception) {
            AppLog.d("OfflineMaps", "Could not save region metadata: $e")
        }
    }
}
