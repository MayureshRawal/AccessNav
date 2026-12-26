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

    /** Settings that belong to this install only, so a restore leaves them alone. */
    private val LOCAL_KEYS = setOf(
        Prefs.K_BACKUP_URI, Prefs.K_BACKUP_FOLDER, Prefs.K_BACKUP_LAST, Prefs.K_BACKUP_LAST_SIZE, Prefs.K_BACKUP_AFTER_TRIP,
        "active_trip", Prefs.K_CONTACTS_DENIALS, Prefs.K_MAPS_API_KEY,
        Prefs.K_MAPS_API_KEYS, Prefs.K_MAPS_API_KEY_INDEX, Prefs.K_MAPS_KEY_EXHAUSTED,
    )

    private val lock = Any()

    /** Writes a backup to [out]. Includes private files, preferences, and SQLite databases (RoadSense). */
    fun write(ctx: Context, out: OutputStream): Info = synchronized(lock) {
        val app = ctx.applicationContext
        val appVersion = version(app)
        val files = app.filesDir
        val all = files.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }.toList()
        val dbFiles = collectDatabaseFiles(app)
        val trips = TripStore.all(app).size
        val routes = all.count { it.parentFile?.name == "routes" }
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
                    .put("routes", routes)
                    .put("databases", dbFiles.size)
                    .toString(2).toByteArray(),
            )
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("prefs.json"))
            zip.write(Prefs(app).exportAll(LOCAL_KEYS).toString().toByteArray())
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
     * first, so a broken file changes nothing.
     */
    fun restore(ctx: Context, input: InputStream) = synchronized(lock) {
        val app = ctx.applicationContext
        val staging = File(app.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        val dbStaging = File(app.cacheDir, "restore_db").apply { deleteRecursively(); mkdirs() }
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

        // Unpacked fine: swap the data in.
        val files = app.filesDir
        files.listFiles()?.forEach { it.deleteRecursively() }
        staging.walkTopDown().filter { it.isFile }.forEach { f ->
            val target = File(files, f.relativeTo(staging).path)
            target.parentFile?.mkdirs()
            f.copyTo(target, overwrite = true)
        }
        staging.deleteRecursively()
        val dbDir = app.getDatabasePath("roadsense_master.db").parentFile
        if (dbDir != null) {
            dbDir.mkdirs()
            dbStaging.walkTopDown().filter { it.isFile }.forEach { f ->
                val target = File(dbDir, f.name)
                f.copyTo(target, overwrite = true)
            }
        }
        dbStaging.deleteRecursively()
        prefs?.let { Prefs(app).importAll(it, LOCAL_KEYS) }
        AppLog.d("Backup", "Restored a backup (including databases)")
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
