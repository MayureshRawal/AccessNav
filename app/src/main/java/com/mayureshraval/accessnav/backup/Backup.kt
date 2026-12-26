package com.mayureshraval.accessnav.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.mayureshraval.accessnav.trips.TripStore
import com.mayureshraval.accessnav.util.AppLog
import com.mayureshraval.accessnav.util.Prefs
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * One zip with everything Mayuresh Nav keeps: the files in its private storage
 * (trips, routes, fuel, maintenance, avatar) and its settings.
 *
 * manifest.json  what's inside and when it was made
 * prefs.json     settings, with their types
 * files/...      the app's private files
 */
object Backup {

    const val FORMAT = 1
    /** "MayureshNav-2026-11-15_21-14.zip": the date and time it was made. */
    fun fileName(at: Long): String = "MayureshNav-" + java.time.Instant.ofEpochMilli(at)
        .atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm", java.util.Locale.US)) + ".zip"

    data class Info(val createdAt: Long, val appVersion: String, val trips: Int, val routes: Int, val bytes: Long)

    /** Live breakdown of everything included in a complete backup. */
    data class Inventory(
        val trips: Int,
        val totalKm: Double,
        val routes: Int,
        val rideEvents: Int,
        val odoKm: Int?,
        val fuelBars: Int?,
        val fuelEntries: Int,
        val maintItems: Int,
        val papers: Int,
        val entrances: Int,
        val recentSearches: Int,
        val rsSamples: Int,
        val rsEvents: Int,
        val rsLabels: Int,
        val rsCorrections: Int,
        val estimatedBytes: Long,
    )

    /** Settings that belong to this install only, so a restore leaves them alone. */
    private val LOCAL_KEYS = setOf(
        Prefs.K_BACKUP_URI, Prefs.K_BACKUP_FOLDER, Prefs.K_BACKUP_LAST, Prefs.K_BACKUP_LAST_SIZE, Prefs.K_BACKUP_AFTER_TRIP,
        "active_trip", Prefs.K_CONTACTS_DENIALS, Prefs.K_MAPS_API_KEY,
        Prefs.K_MAPS_API_KEYS, Prefs.K_MAPS_API_KEY_INDEX, Prefs.K_MAPS_KEY_EXHAUSTED,
    )

    /** Additional SharedPreferences files outside `mayuresh_nav`. */
    private val EXTRA_PREFS = listOf("accessnav_recent_searches", "local_rsa")

    /** Top-level folders inside filesDir excluded from backup (re-downloadable or recursive). */
    private val SKIP_DIRS = setOf("flyovers", "backups")

    /** Local diagnostic files excluded from backup/restore. */
    private val SKIP_FILES = setOf("last_crash.txt")

    private val lock = Any()

    /** Computes a quick summary of all app data included in the complete export. */
    fun inspectInventory(ctx: Context): Inventory {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        val trips = runCatching { TripStore.all(app) }.getOrDefault(emptyList())
        val totalKm = trips.sumOf { it.distanceKm }
        val files = collectAppFiles(app)
        val dbFiles = collectDatabaseFiles(app)
        val routes = files.count { it.parentFile?.name == "routes" }
        val rideEvents = files.count { it.parentFile?.name == "ride_events" }
        val bike = prefs.lastBike
        val fuelEntries = runCatching { com.mayureshraval.accessnav.fuel.FuelStore.refills(app).size }.getOrDefault(0)
        val maintItems = runCatching { com.mayureshraval.accessnav.maint.MaintStore.state(app).reminders.size }.getOrDefault(0)
        val papers = runCatching { com.mayureshraval.accessnav.papers.PaperStore.all(app).size }.getOrDefault(0)
        val entrances = runCatching { com.mayureshraval.accessnav.trips.SavedEntranceStore.all(app).size }.getOrDefault(0)
        val recentSearches = runCatching {
            app.getSharedPreferences("accessnav_recent_searches", Context.MODE_PRIVATE).all.size
        }.getOrDefault(0)
        val rsCorrections = runCatching {
            com.mayureshraval.accessnav.roadsense.RoadSenseCorrectionStore.all(app).size
        }.getOrDefault(0)
        val (rsSamples, rsEvents, rsLabels) = runCatching {
            val dbFile = app.getDatabasePath(com.mayureshraval.accessnav.roadsense.RoadSenseDataRepository.DB_NAME)
            if (!dbFile.isFile) Triple(0, 0, 0)
            else {
                val repo = com.mayureshraval.accessnav.roadsense.RoadSenseDataRepository.get(app)
                val db = repo.readableDatabase
                fun count(table: String): Int = db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c ->
                    if (c.moveToFirst()) c.getInt(0) else 0
                }
                Triple(count("sensor_samples"), count("events"), count("user_labels"))
            }
        }.getOrDefault(Triple(0, 0, 0))
        val bytes = files.sumOf { it.length() } + dbFiles.sumOf { it.length() }
        return Inventory(
            trips = trips.size,
            totalKm = totalKm,
            routes = routes,
            rideEvents = rideEvents,
            odoKm = bike?.odoKm?.takeIf { it > 0 },
            fuelBars = bike?.fuelBars,
            fuelEntries = fuelEntries,
            maintItems = maintItems,
            papers = papers,
            entrances = entrances,
            recentSearches = recentSearches,
            rsSamples = rsSamples,
            rsEvents = rsEvents,
            rsLabels = rsLabels,
            rsCorrections = rsCorrections,
            estimatedBytes = bytes,
        )
    }

    /** Writes a complete backup `.zip` to `cacheDir/share/` ready to share or save anywhere. */
    fun exportShareZip(ctx: Context): File {
        val app = ctx.applicationContext
        val dir = File(app.cacheDir, "share").apply { mkdirs() }
        val name = fileName(System.currentTimeMillis()).replace("MayureshNav-", "MayureshNav-Complete-")
        val out = File(dir, name)
        out.outputStream().use { write(app, it) }
        return out
    }

    private fun collectAppFiles(app: Context): List<File> {
        val root = app.filesDir
        return root.walkTopDown()
            .onEnter { dir -> dir == root || dir.name !in SKIP_DIRS }
            .filter { it.isFile && !it.name.endsWith(".tmp") && it.name !in SKIP_FILES }
            .toList()
    }

    private fun exportSharedPrefsJson(ctx: Context, name: String): JSONObject {
        val sp = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
        val out = JSONObject()
        for ((k, v) in sp.all) {
            when (v) {
                is Boolean -> out.put(k, JSONObject().put("t", "b").put("v", v))
                is Int -> out.put(k, JSONObject().put("t", "i").put("v", v))
                is Long -> out.put(k, JSONObject().put("t", "l").put("v", v))
                is Float -> out.put(k, JSONObject().put("t", "f").put("v", v.toDouble()))
                is String -> out.put(k, JSONObject().put("t", "s").put("v", v))
                is Set<*> -> out.put(k, JSONObject().put("t", "ss").put("v", org.json.JSONArray(v.filterIsInstance<String>())))
            }
        }
        return out
    }

    private fun importSharedPrefsJson(ctx: Context, name: String, data: JSONObject) {
        val ed = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
        val keys = data.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val entry = data.optJSONObject(k) ?: continue
            when (entry.optString("t")) {
                "b" -> ed.putBoolean(k, entry.optBoolean("v"))
                "i" -> ed.putInt(k, entry.optInt("v"))
                "l" -> ed.putLong(k, entry.optLong("v"))
                "f" -> ed.putFloat(k, entry.optDouble("v").toFloat())
                "s" -> ed.putString(k, entry.optString("v"))
                "ss" -> {
                    val arr = entry.optJSONArray("v")
                    val set = HashSet<String>()
                    if (arr != null) for (i in 0 until arr.length()) set.add(arr.optString(i))
                    ed.putStringSet(k, set)
                }
            }
        }
        ed.apply()
    }

    private fun buildScooterSummary(app: Context, inv: Inventory): JSONObject {
        val prefs = Prefs(app)
        val bike = prefs.lastBike
        return JSONObject()
            .put("savedBikeName", prefs.clusterName ?: JSONObject.NULL)
            .put("savedBikeAddress", prefs.clusterAddress ?: JSONObject.NULL)
            .put("lastOdoKm", bike?.odoKm ?: JSONObject.NULL)
            .put("lastSpeedKmh", bike?.speedKmh ?: JSONObject.NULL)
            .put("lastFuelBars", bike?.fuelBars ?: JSONObject.NULL)
            .put("lastEngineTempC", bike?.engineTempC ?: JSONObject.NULL)
            .put("fuelEntriesCount", inv.fuelEntries)
            .put("maintenanceItemsCount", inv.maintItems)
            .put("papersCount", inv.papers)
            .put("note", "Raw scooter telemetry, fuel fill-ups, and maintenance files are in prefs.json and files/.")
    }

    private fun buildRoadSenseSummary(app: Context, inv: Inventory): JSONObject {
        val obj = JSONObject()
            .put("database", com.mayureshraval.accessnav.roadsense.RoadSenseDataRepository.DB_NAME)
            .put("schemaVersion", com.mayureshraval.accessnav.roadsense.RoadSenseDataRepository.DB_VERSION)
            .put("sensorSamples", inv.rsSamples)
            .put("events", inv.rsEvents)
            .put("userLabels", inv.rsLabels)
            .put("corrections", inv.rsCorrections)
        runCatching {
            val profile = com.mayureshraval.accessnav.roadsense.RoadSenseDataRepository.get(app).latestProfile()
            obj.put(
                "calibrationProfile",
                JSONObject()
                    .put("engineIdleRms", profile.engineIdleRms)
                    .put("roughThreshold", profile.roughThreshold)
                    .put("breakerThreshold", profile.breakerThreshold)
                    .put("potholeThreshold", profile.potholeThreshold)
                    .put("verifiedSampleCount", profile.verifiedSampleCount)
                    .put("verifiedEventCount", profile.verifiedEventCount)
                    .put("updatedAtMs", profile.updatedAtMs),
            )
        }
        return obj
    }

    private fun buildTripsSummary(inv: Inventory): JSONObject = JSONObject()
        .put("tripsCount", inv.trips)
        .put("totalDistanceKm", Math.round(inv.totalKm * 100.0) / 100.0)
        .put("routeMapsCount", inv.routes)
        .put("rideEventLogsCount", inv.rideEvents)
        .put("savedEntrancesCount", inv.entrances)
        .put("recentSearchesCount", inv.recentSearches)

    /** Writes a backup to [out]. Includes private files, preferences, extra prefs, SQLite databases (RoadSense), and readable JSON summaries. */
    fun write(ctx: Context, out: OutputStream): Info = synchronized(lock) {
        val app = ctx.applicationContext
        val appVersion = version(app)
        val files = app.filesDir
        val all = collectAppFiles(app)
        val dbFiles = collectDatabaseFiles(app)
        val inv = inspectInventory(app)
        val trips = inv.trips
        val routes = inv.routes
        val created = System.currentTimeMillis()
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(
                JSONObject()
                    .put("app", "com.mayureshraval.accessnav")
                    .put("format", FORMAT)
                    .put("created", created)
                    .put("version", appVersion)
                    .put("trips", trips)
                    .put("totalKm", Math.round(inv.totalKm * 100.0) / 100.0)
                    .put("routes", routes)
                    .put("databases", dbFiles.size)
                    .put("odoKm", inv.odoKm ?: JSONObject.NULL)
                    .put("rsEvents", inv.rsEvents)
                    .put("rsSamples", inv.rsSamples)
                    .put("extraPrefs", EXTRA_PREFS.size)
                    .toString(2).toByteArray(),
            )
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("prefs.json"))
            zip.write(Prefs(app).exportAll(LOCAL_KEYS).toString().toByteArray())
            zip.closeEntry()
            for (prefName in EXTRA_PREFS) {
                val json = exportSharedPrefsJson(app, prefName)
                if (json.length() > 0) {
                    zip.putNextEntry(ZipEntry("extra_prefs/$prefName.json"))
                    zip.write(json.toString(2).toByteArray())
                    zip.closeEntry()
                }
            }
            zip.putNextEntry(ZipEntry("summary/scooter_odo.json"))
            zip.write(buildScooterSummary(app, inv).toString(2).toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("summary/roadsense.json"))
            zip.write(buildRoadSenseSummary(app, inv).toString(2).toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("summary/trips_and_places.json"))
            zip.write(buildTripsSummary(inv).toString(2).toByteArray())
            zip.closeEntry()
            for (f in all) {
                zip.putNextEntry(ZipEntry("files/" + f.relativeTo(files).invariantSeparatorsPath))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            for (db in dbFiles) {
                zip.putNextEntry(ZipEntry("databases/" + db.name))
                db.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        val totalBytes = all.sumOf { it.length() } + dbFiles.sumOf { it.length() }
        Info(created, appVersion, trips, routes, totalBytes)
    }

    private fun collectDatabaseFiles(app: Context): List<File> {
        runCatching {
            val dbFile = app.getDatabasePath(com.mayureshraval.accessnav.roadsense.RoadSenseDataRepository.DB_NAME)
            if (dbFile.isFile) {
                val repo = com.mayureshraval.accessnav.roadsense.RoadSenseDataRepository.get(app)
                repo.writableDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() }
            }
        }
        val out = ArrayList<File>()
        val seen = HashSet<String>()
        for (name in app.databaseList().orEmpty()) {
            val base = app.getDatabasePath(name)
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                val f = File(base.path + suffix)
                if (f.isFile && seen.add(f.absolutePath)) out += f
            }
        }
        return out
    }

    /** Reads the manifest of a backup without changing anything. Null if it isn't a Mayuresh Nav backup. */
    fun peek(input: InputStream): Info? {
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: return null
                if (e.name == "manifest.json") {
                    val m = JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                    if (m.optString("app") != "com.mayureshraval.accessnav") return null
                    if (m.optInt("format", 0) > FORMAT) throw NewerBackup()
                    return Info(m.optLong("created"), m.optString("version"), m.optInt("trips"), m.optInt("routes"), 0)
                }
            }
        }
    }

    class NewerBackup : Exception("This backup is from a newer Mayuresh Nav. Update the app first.")

    /**
     * Replaces the app's data with the backup's. Unpacks into a fresh folder
     * first, so a broken file changes nothing. Preserves downloaded 3D flyover packs.
     */
    fun restore(ctx: Context, input: InputStream) = synchronized(lock) {
        val app = ctx.applicationContext
        val staging = File(app.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        val dbStaging = File(app.cacheDir, "restore_db").apply { deleteRecursively(); mkdirs() }
        val extraPrefs = LinkedHashMap<String, JSONObject>()
        var prefs: JSONObject? = null
        var sawManifest = false
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                when {
                    e.name == "manifest.json" -> {
                        val m = JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                        require(m.optString("app") == "com.mayureshraval.accessnav") { "Not a Mayuresh Nav backup" }
                        if (m.optInt("format", 0) > FORMAT) throw NewerBackup()
                        sawManifest = true
                    }
                    e.name == "prefs.json" -> prefs = JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                    e.name.startsWith("extra_prefs/") && e.name.endsWith(".json") -> {
                        val name = e.name.removePrefix("extra_prefs/").removeSuffix(".json")
                        if (name in EXTRA_PREFS) {
                            extraPrefs[name] = JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                        }
                    }
                    e.name.startsWith("files/") && !e.isDirectory -> {
                        val rel = e.name.removePrefix("files/")
                        val target = File(staging, rel)
                        // Never write outside the staging folder.
                        require(target.canonicalPath.startsWith(staging.canonicalPath + File.separator)) { "Bad entry" }
                        target.parentFile?.mkdirs()
                        target.outputStream().use { zip.copyTo(it) }
                    }
                    e.name.startsWith("databases/") && !e.isDirectory -> {
                        val rel = e.name.removePrefix("databases/")
                        val target = File(dbStaging, rel)
                        require(target.canonicalPath.startsWith(dbStaging.canonicalPath + File.separator)) { "Bad db entry" }
                        target.parentFile?.mkdirs()
                        target.outputStream().use { zip.copyTo(it) }
                    }
                }
            }
        }
        require(sawManifest) { "Not a Mayuresh Nav backup" }

        // Unpacked fine: swap the data in while preserving downloaded 3D flyover packs.
        val files = app.filesDir
        files.listFiles()?.forEach { f ->
            if (f.name !in SKIP_DIRS) f.deleteRecursively()
        }
        staging.walkTopDown().filter { it.isFile }.forEach { f ->
            val rel = f.relativeTo(staging).path
            if (rel.substringBefore(File.separator) in SKIP_DIRS) return@forEach
            val target = File(files, rel)
            target.parentFile?.mkdirs()
            f.copyTo(target, overwrite = true)
        }
        staging.deleteRecursively()
        val dbDir = app.getDatabasePath(com.mayureshraval.accessnav.roadsense.RoadSenseDataRepository.DB_NAME).parentFile
        if (dbDir != null) {
            dbDir.mkdirs()
            val stagedDbs = dbStaging.walkTopDown().filter { it.isFile }.toList()
            if (stagedDbs.isNotEmpty()) {
                // Clear stale WAL/SHM/journal files before copying restored DBs to prevent corruption.
                val baseNames = stagedDbs.map {
                    it.name.removeSuffix("-wal").removeSuffix("-shm").removeSuffix("-journal")
                }.toSet()
                for (base in baseNames) {
                    for (suffix in listOf("-wal", "-shm", "-journal")) {
                        runCatching { File(dbDir, base + suffix).delete() }
                    }
                }
                stagedDbs.forEach { f ->
                    val target = File(dbDir, f.name)
                    f.copyTo(target, overwrite = true)
                }
            }
        }
        dbStaging.deleteRecursively()
        prefs?.let { Prefs(app).importAll(it, LOCAL_KEYS) }
        for ((name, data) in extraPrefs) {
            importSharedPrefsJson(app, name, data)
        }
        AppLog.d("Backup", "Restored complete backup (files, prefs, extra prefs, databases)")
    }

    /**
     * Backs up into the rider's chosen folder as a new file named with the
     * date and time, then deletes the previous one, so the folder only ever
     * holds the latest backup. False if there is no folder or it can't be
     * written; the previous backup is then left as it was.
     */
    fun toSavedFolder(ctx: Context): Boolean {
        val prefs = Prefs(ctx)
        val tree = prefs.backupFolder?.let { Uri.parse(it) } ?: return false
        val resolver = ctx.contentResolver
        return try {
            val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                tree, android.provider.DocumentsContract.getTreeDocumentId(tree),
            )
            val name = fileName(System.currentTimeMillis())
            val doc = android.provider.DocumentsContract.createDocument(resolver, parent, "application/zip", name) ?: return false
            val info = try {
                (resolver.openOutputStream(doc, "wt") ?: throw IllegalStateException("No output")).use { write(ctx, it) }
            } catch (e: Exception) {
                try { android.provider.DocumentsContract.deleteDocument(resolver, doc) } catch (_: Exception) {}
                throw e
            }
            // The new one is safely written: remove the old one.
            val old = prefs.backupUri?.let { Uri.parse(it) }
            if (old != null && old != doc) {
                try {
                    android.provider.DocumentsContract.deleteDocument(resolver, old)
                } catch (e: Exception) {
                    AppLog.d("Backup", "Could not delete the previous backup: $e")
                }
            }
            prefs.backupUri = doc.toString()
            prefs.backupLastAt = info.createdAt
            prefs.backupLastSize = info.bytes
            AppLog.d("Backup", "Backed up ${info.trips} trips + RoadSense DB to $name")
            true
        } catch (e: Exception) {
            AppLog.d("Backup", "Could not back up: $e")
            false
        }
    }

    /** Rolling automatic snapshot inside app-external storage so backups work even without a chosen SAF folder. */
    fun writeAutoSnapshot(ctx: Context): File? {
        val app = ctx.applicationContext
        return try {
            val dir = File(app.getExternalFilesDir("backups") ?: File(app.filesDir, "backups"), "").apply { mkdirs() }
            val tmp = File(dir, "MayureshNav-auto-latest.zip.tmp")
            val dest = File(dir, "MayureshNav-auto-latest.zip")
            val info = tmp.outputStream().use { write(app, it) }
            if (tmp.renameTo(dest).not()) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            val prefs = Prefs(app)
            if (prefs.backupFolder == null) {
                prefs.backupLastAt = info.createdAt
                prefs.backupLastSize = info.bytes
            }
            AppLog.d("Backup", "Auto-snapshot saved (${info.trips} trips, ${info.bytes} bytes)")
            dest
        } catch (e: Exception) {
            AppLog.d("Backup", "Auto-snapshot failed: $e")
            null
        }
    }

    /** The name of the folder or file at [uri], for showing in Settings. */
    fun displayName(ctx: Context, uri: Uri, tree: Boolean): String? = try {
        val doc = if (tree) android.provider.DocumentsContract.buildDocumentUriUsingTree(
            uri, android.provider.DocumentsContract.getTreeDocumentId(uri),
        ) else uri
        ctx.contentResolver.query(doc, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }

    @Volatile private var lastAutoTriggerMs = 0L

    /** After a trip is saved: always write an auto-snapshot and update the chosen folder when enabled. */
    fun afterTrip(ctx: Context) {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        lastAutoTriggerMs = System.currentTimeMillis()
        Thread {
            if (prefs.backupAfterTrip && prefs.backupFolder != null) {
                toSavedFolder(app)
            }
            writeAutoSnapshot(app)
        }.start()
    }

    /** On engine/key shutoff: debounced backup of all rides, RoadSense DB, and preferences. */
    fun onEngineOff(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - lastAutoTriggerMs < 15_000L) return
        lastAutoTriggerMs = now
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        Thread {
            if (prefs.backupAfterTrip && prefs.backupFolder != null) {
                toSavedFolder(app)
            }
            writeAutoSnapshot(app)
        }.start()
    }

    @Suppress("DEPRECATION")
    fun version(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    /** Keeps write access to the chosen backup folder after the app restarts. */
    fun keepAccess(ctx: Context, uri: Uri) {
        try {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (e: Exception) {
            AppLog.d("Backup", "Could not keep access to the backup folder: $e")
        }
    }
}
