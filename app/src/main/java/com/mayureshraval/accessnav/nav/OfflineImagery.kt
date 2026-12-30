package com.mayureshraval.accessnav.nav

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import kotlin.math.atan
import kotlin.math.sinh

/** Reads a user-supplied raster MBTiles archive in the standard TMS coordinate order. */
internal object OfflineImagery {
    data class Package(val file: File, val minZoom: Int, val maxZoom: Int,
                       val latitude: Double, val longitude: Double, val attribution: String)

    fun file(context: Context) = File(context.filesDir, "offline_tiles/imagery.mbtiles")

    fun load(context: Context): Package? = runCatching { inspect(file(context)) }.getOrNull()

    @Synchronized
    fun importPackage(context: Context, uri: Uri) {
        val target = file(context)
        val directory = checkNotNull(target.parentFile)
        check(directory.isDirectory || directory.mkdirs())
        val temp = File.createTempFile("imagery-", ".partial", directory)
        try {
            val stream = requireNotNull(context.contentResolver.openInputStream(uri)) { "Cannot open this file" }
            stream.use { input ->
                temp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        check(directory.usableSpace > count + 32L * 1024 * 1024) { "Insufficient device storage" }
                        output.write(buffer, 0, count)
                    }
                }
            }
            inspect(temp)
            check(temp.renameTo(target)) { "Could not save satellite imagery" }
        } finally {
            temp.delete()
        }
    }

    private fun inspect(file: File): Package {
        require(file.isFile) { "No imported imagery" }
        return open(file).use { db ->
            val metadata = mutableMapOf<String, String>()
            db.rawQuery("SELECT name, value FROM metadata LIMIT 100", null).use {
                while (it.moveToNext()) metadata[it.getString(0)] = it.getString(1)
            }
            require(metadata["format"]?.lowercase() in setOf("jpg", "jpeg", "png", "webp")) {
                "Choose an MBTiles archive containing raster imagery"
            }
            require(metadata["scheme"]?.lowercase() != "xyz") { "Choose a TMS MBTiles archive" }
            val min = metadata["minzoom"]?.toIntOrNull() ?: zoomLimit(db, false)
            val max = metadata["maxzoom"]?.toIntOrNull() ?: zoomLimit(db, true)
            require(min in 0..22 && max in min..22) { "Invalid imagery zoom range" }
            db.rawQuery("SELECT zoom_level, tile_column, tile_row, tile_data FROM tiles LIMIT 1", null).use {
                require(it.moveToFirst()) { "The imagery archive contains no tiles" }
                val z = it.getInt(0)
                require(z in min..max)
                val axis = (1 shl z).toDouble()
                val lon = (it.getInt(1) + 0.5) / axis * 360 - 180
                val lat = Math.toDegrees(atan(sinh(Math.PI * (2 * (it.getInt(2) + 0.5) / axis - 1))))
                val bounds = metadata["bounds"]?.split(',')?.mapNotNull(String::toDoubleOrNull)
                val center = metadata["center"]?.split(',')?.mapNotNull(String::toDoubleOrNull)
                    ?: bounds?.takeIf { it.size == 4 }?.let { listOf((it[0] + it[2]) / 2, (it[1] + it[3]) / 2) }
                val image = decode(it.getBlob(3))
                requireNotNull(image) { "The archive does not contain readable raster tiles" }
                image.recycle()
                Package(file, min, max, center?.getOrNull(1)?.takeIf { n -> n in -85.0..85.0 } ?: lat,
                    center?.getOrNull(0)?.takeIf { n -> n in -180.0..180.0 } ?: lon,
                    metadata["attribution"].orEmpty().replace(Regex("<[^>]+>"), "").take(150))
            }
        }
    }

    private fun zoomLimit(db: SQLiteDatabase, max: Boolean): Int {
        val order = if (max) "DESC" else "ASC"
        return db.rawQuery("SELECT zoom_level FROM tiles ORDER BY zoom_level $order LIMIT 1", null).use {
            require(it.moveToFirst()) { "The imagery archive contains no tiles" }
            it.getInt(0)
        }
    }

    private fun open(file: File) = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)

    fun tile(pack: Package, z: Int, x: Int, y: Int): Bitmap? = runCatching {
        open(pack.file).use { db ->
            val row = (1 shl z) - y - 1
            db.rawQuery("SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=? LIMIT 1",
                arrayOf(z.toString(), x.toString(), row.toString())).use {
                if (it.moveToFirst()) decode(it.getBlob(0)) else null
            }
        }
    }.getOrNull()

    private fun decode(bytes: ByteArray): Bitmap? {
        if (bytes.size > 8 * 1024 * 1024) return null
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth !in 1..1024 || size.outHeight !in 1..1024) return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}
