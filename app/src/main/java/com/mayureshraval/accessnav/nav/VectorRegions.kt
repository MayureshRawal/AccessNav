package com.mayureshraval.accessnav.nav

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** OpenFreeMap / OpenMapTiles. The published directory is the commit point for a region. */
internal object VectorRegions {
    const val GLYPHS = "https://tiles.openfreemap.org/fonts/Noto%20Sans%20Regular/"
    private val ranges = listOf("0-255", "256-511", "2304-2559", "8192-8447")
    const val MAX_BYTES = 50_000_000L
    private val resources = listOf("light.json", "dark.json", "icons.json", "icons.png", "icons@2x.json", "icons@2x.png")
    private val running = AtomicBoolean()
    val busy get() = running.get()
    data class Saved(val dir: File, val info: JSONObject) {
        val name get() = info.getString("name")
        val shape by lazy { decode(info) }
        @Volatile var incomplete=false
        val tileKeys by lazy { shape.tiles() }
        fun checkResources():Boolean {
            incomplete = !File(dir,"places.idx").exists() ||
                resources.any { !File(dir,it).exists() } ||
                ranges.any { !File(dir,"font_$it").exists() } ||
                tileKeys.any { !File(dir,"tile_"+it.replace('/','_')).exists() }
            return !incomplete
        }
        fun contains(lat: Double,lng: Double) = shape.contains(lat,lng)
    }

    private fun root(ctx: Context) = File(ctx.filesDir, "offline_tiles/vector")

    fun list(ctx: Context): List<Saved> = root(ctx).listFiles().orEmpty()
        .filter { it.isDirectory && it.name.startsWith("map-") }
        .sortedByDescending { it.lastModified() }.mapNotNull { dir ->
            runCatching {
                val json = JSONObject(File(dir, "region.json").readText())
                require(json.getJSONArray("bounds").length() == 4 && json.getString("name").isNotBlank())
                Saved(dir, json).also { it.shape }
            }.getOrNull()
        }

    fun decode(meta: JSONObject): MapRegion {
        val points = meta.getJSONArray("points")
        return MapRegion(MapRegion.Mode.valueOf(meta.getString("mode")), (0 until points.length()).map {
            val pair = points.getJSONArray(it)
            pair.getDouble(1) to pair.getDouble(0)
        }, meta.getInt("km"))
    }

    fun hasMaps(ctx: Context): Boolean {
        val old = File(ctx.filesDir, "offline_tiles")
        return OfflineImagery.file(ctx).isFile || list(ctx).isNotEmpty() || File(old, "streets").list()?.any { it.endsWith(".json") } == true ||
            OfflineMapTiles.listSavedRegions(ctx).any { "_sat_" in it.id }
    }

    fun metadata(region: MapRegion) = JSONObject()
        .put("mode", region.mode.name).put("km", region.km)
        .put("bounds", JSONArray(listOf(region.west, region.south, region.east, region.north)))
        .put("points", JSONArray().apply {
            region.points.forEach { (lat, lng) -> put(JSONArray().put(lng).put(lat)) }
        })

    fun input(saved: List<Saved>, path: String) = saved.asSequence()
        .map { File(it.dir, path.replace('/', '_')) }.firstOrNull { it.isFile }
        ?.let { runCatching { GZIPInputStream(it.inputStream().buffered()) }.getOrNull() }

    private fun fetch(url: String, tile: Boolean = false, limit: Long = MAX_BYTES): ByteArray {
        val http = URL(url).openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 15000
            http.readTimeout = 25000
            http.instanceFollowRedirects = false
            http.setRequestProperty("User-Agent", "AccessNav Android offline maps (github.com/MayureshRawal/AccessNav)")
            http.setRequestProperty("Accept-Encoding","gzip")
            val status = http.responseCode
            if (tile && status == 204) return byteArrayOf()
            if (status != 200) error("Map server returned HTTP $status. Try again later.")
            val bytes = http.inputStream.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16384)
                while (true) {
                    val n = stream.read(buf)
                    if (n == -1) break
                    require(out.size() + n <= limit) { "50 MB OpenFreeMap limit. Select a smaller area." }
                    require(out.size() + n <= 8_388_608) { "Map response too large" }
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            val data = if (bytes.size >= 2 && bytes[0].toInt()==31 && bytes[1].toInt()==-117)
                GZIPInputStream(bytes.inputStream()).use { it.readBytes() } else bytes
            if (tile) require(data.isEmpty() || data[0].toInt() == 26) { "Invalid vector tile" }
            return data
        } finally {
            http.disconnect()
        }
    }

    fun template(): String {
        val url = JSONObject(String(fetch("https://tiles.openfreemap.org/planet"), Charsets.UTF_8))
            .getJSONArray("tiles").getString(0)
        require(url.startsWith("https://tiles.openfreemap.org/planet/") && url.endsWith("/{z}/{x}/{y}.pbf"))
        return url
    }

    fun partial(ctx: Context, region: MapRegion) = File(root(ctx), "partial-" +
        java.util.UUID.nameUUIDFromBytes(metadata(region).toString().toByteArray()))

    internal fun validate(path: String, data: ByteArray) {
        val key = path.replace('/', '_') // Download keys and staged filenames must use the same checks.
        when {
            key.endsWith(".json") -> JSONObject(String(data, Charsets.UTF_8))
            key.endsWith(".png") -> require(data.size > 24 && data[1].toInt() == 80)
            key.startsWith("font_") -> require(data.firstOrNull()?.toInt() == 10)
            else -> require(data.isEmpty() || data.first().toInt() == 26)
        }
    }

    /** A dry run measures compressed data from representative tiles, including the exact style resources.
     * They remain staged for the actual install. Never fan out oversized jobs into automatic requests. */
    fun save(ctx: Context, region: MapRegion, name: String, measure: Boolean,
             cancelled: () -> Boolean, progress: (String,Int,Int,Long) -> Unit): Long {
        check(running.compareAndSet(false, true)) { "A map download is already running" }
        try {
            val tiles = region.tiles().sortedBy { it.substringBefore('/').toInt() }
            val meta = metadata(region)
            val dir = partial(ctx,region).apply { mkdirs() }
            val template = template()
            val existing = list(ctx).filter { it.info.optString("source") == template }
            val source = File(dir, "source")
            if (source.exists() && source.readText() != template) {
                dir.deleteRecursively()
                dir.mkdirs()
            }
            source.writeText(template)
            var bytes = dir.listFiles().orEmpty().filter { it.name!="source" && it.extension!="tmp" && it.extension!="idx" && it.name!="region.json" }.sumOf { it.length() }
            val total = tiles.size + resources.size + ranges.size
            var count = 0
            fun store(key: String, url: String, layer: String): File {
                check(!cancelled()) { "Download paused" }
                val file = File(dir, key.replace('/', '_'))
                if (file.exists()) {
                    val valid = runCatching {
                        GZIPInputStream(file.inputStream()).use { validate(key, it.readBytes()) }
                    }.isSuccess
                    if (!valid) { bytes -= file.length(); file.delete() }
                }
                if (!file.exists()) {
                    require(dir.usableSpace > 10_000_000) { "Low storage. Free space and resume." }
                    val duplicate = existing.asSequence().map { File(it.dir,file.name) }.firstOrNull { it.exists() }
                    if (duplicate != null && key.startsWith("tile/") && duplicate.parentFile != dir &&
                        runCatching { GZIPInputStream(duplicate.inputStream()).use { validate(key,it.readBytes()) } }.isSuccess) {
                        runCatching { android.system.Os.link(duplicate.path, file.path) }
                    }
                    if (!file.exists()) {
                        val data = fetch(url, key.startsWith("tile/"), MAX_BYTES - bytes)
                        validate(key, data)
                        val tmp = File(dir,"${file.name}.tmp")
                        GZIPOutputStream(tmp.outputStream().buffered()).use { it.write(data) }
                        require(bytes + tmp.length() <= MAX_BYTES) { "50 MB provider limit. Choose a smaller area." }
                        if (!tmp.renameTo(file)) throw IOException("Could not store map")
                    }
                    bytes += file.length()
                }
                require(bytes <= MAX_BYTES) { "50 MB provider limit. Choose a smaller area." }
                progress(layer, ++count,total,bytes)
                return file
            }
            val light = store("light.json","https://tiles.openfreemap.org/styles/liberty","Light style")
            store("dark.json","https://tiles.openfreemap.org/styles/dark","Dark style")
            val sprites = JSONObject(GZIPInputStream(light.inputStream()).bufferedReader().use { it.readText() }).getString("sprite")
            require(sprites.startsWith("https://tiles.openfreemap.org/sprites/"))
            resources.drop(2).forEach { store(it,sprites+it.removePrefix("icons"),"Place icons") }
            for (range in ranges) store("font/$range","$GLYPHS$range.pbf","Label fonts")
            val prefix = template.substringBefore("{z}")
            if (measure) {
                var estimate = resources.sumOf { File(dir,it).length() } + ranges.sumOf { File(dir,"font_$it").length() }
                val bands = tiles.groupBy { it.substringBefore('/').toInt().coerceAtLeast(10) }
                for ((z,group) in bands) {
                    val samples = minOf(if (z>=13) 3 else 1,group.size)
                    val size = (0 until samples).sumOf {
                        val key = group[(it*2+1)*group.size/(samples*2)]
                        store("tile/$key","$prefix$key.pbf","Measuring z$z").length()
                    }
                    estimate += size * group.size / samples
                }
                return estimate
            }
            for (key in tiles) store("tile/$key","$prefix$key.pbf","Vector streets, buildings & POIs")
            check(count == total && !cancelled()) { "Download paused" }
            progress("Verifying",count,total,bytes)
            for (file in dir.listFiles().orEmpty()) if (file!=source && file.extension!="tmp" && file.extension!="idx" && file.name!="region.json")
                GZIPInputStream(file.inputStream().buffered()).use { validate(file.name,it.readBytes()) }
            progress("Indexing places",count,total,bytes)
            RegionPlaces.index(dir,region)
            check(!cancelled()) { "Download paused" }
            bytes += File(dir,"places.idx").length()
            meta.put("name",name).put("source",template).put("count",count).put("bytes",bytes)
            File(dir,"region.json").writeText(meta.toString())
            val final = File(root(ctx),"map-${System.currentTimeMillis()}")
            check(dir.renameTo(final)) { "Could not finish saving map" }
            val oldKey = dir.name
            for (r in list(ctx)) if (r.dir != final && partial(ctx,decode(r.info)).name == oldKey) r.dir.deleteRecursively()
            return bytes
        } finally { running.set(false) }
    }
}
