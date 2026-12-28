package com.mayureshraval.accessnav.nav

import android.content.Context
import com.mayureshraval.accessnav.util.AppLog
import org.json.JSONArray
import java.io.File

/** Read existing raster downloads only. World Imagery does not enable tile export. */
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

    private fun rootDir(ctx: Context): File = File(ctx.applicationContext.filesDir, "offline_tiles").also { it.mkdirs() }
    internal data class CachedTile(val coord: TileCoord, val source: String, val file: File)

    /** Include older downloads and only count tiles that were actually written. */
    internal fun cachedTiles(ctx: Context): List<CachedTile> {
        val root = rootDir(ctx)
        // The legacy OSM raster cache can contain access-blocked placeholder images.
        return listOf("sat").flatMap { source ->
            val directory = File(root, source)
            val extension = if (source == "sat") "jpg" else "png"
            directory.walkTopDown().maxDepth(3).mapNotNull { file ->
                if (!file.isFile || file.extension != extension || !isSatelliteTile(file)) return@mapNotNull null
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

    private fun isSatelliteTile(file: File): Boolean {
        if (!file.isFile || file.length() <= 256) return false
        return runCatching { file.inputStream().use { it.read() == 0xff && it.read() == 0xd8 && it.read() == 0xff } }
            .getOrDefault(false)
    }

    internal fun hasLegacyStreetTiles(ctx: Context): Boolean = File(rootDir(ctx), "osm").isDirectory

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

}
