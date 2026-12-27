package com.mayureshraval.accessnav.roadsense

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.mayureshraval.accessnav.util.AppLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Central SQLite store (`roadsense_master.db`) with a serialized write queue
 * for the RoadSense Calibration Lab, separating verified user labels from
 * unverified model predictions and exporting `RoadSense_Training_Export.zip`.
 */
class RoadSenseDataRepository private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val appCtx = context.applicationContext
    private val writer = Executors.newSingleThreadExecutor { r ->
        Thread(r, "RoadSenseDbWriter").apply { isDaemon = true }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS sensor_samples (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                at_ms INTEGER NOT NULL,
                ax REAL NOT NULL,
                ay REAL NOT NULL,
                az REAL NOT NULL,
                gx REAL NOT NULL,
                gy REAL NOT NULL,
                gz REAL NOT NULL,
                jerk REAL NOT NULL,
                speed_kmh REAL NOT NULL,
                lat REAL,
                lng REAL,
                stage TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_samples_at_stage ON sensor_samples(at_ms, stage)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS events (
                id TEXT PRIMARY KEY,
                stage TEXT NOT NULL,
                started_at_ms INTEGER NOT NULL,
                peak_at_ms INTEGER NOT NULL,
                ended_at_ms INTEGER NOT NULL,
                peak_accel REAL NOT NULL,
                peak_jerk REAL NOT NULL,
                speed_kmh REAL NOT NULL,
                lat REAL,
                lng REAL,
                predicted TEXT NOT NULL,
                verified_label TEXT,
                deferred INTEGER NOT NULL DEFAULT 1,
                sample_count INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS user_labels (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                event_id TEXT,
                stage TEXT NOT NULL,
                label TEXT NOT NULL,
                verified INTEGER NOT NULL DEFAULT 1,
                source TEXT NOT NULL,
                at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS calibration_profiles (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                profile_json TEXT NOT NULL,
                updated_at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS model_predictions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                event_id TEXT,
                predicted_label TEXT NOT NULL,
                confidence REAL NOT NULL,
                model_version TEXT NOT NULL,
                at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching {
                db.execSQL(
                    """
                    DELETE FROM sensor_samples
                    WHERE id NOT IN (SELECT MIN(id) FROM sensor_samples GROUP BY at_ms, stage)
                    """.trimIndent(),
                )
            }
        }
        onCreate(db)
        if (oldVersion < 2) {
            runCatching {
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_samples_at_stage ON sensor_samples(at_ms, stage)")
            }
        }
    }

    fun recordSample(sample: LabSample) {
        writer.execute {
            runCatching {
                val cv = ContentValues().apply {
                    put("at_ms", sample.atMs)
                    put("ax", sample.ax)
                    put("ay", sample.ay)
                    put("az", sample.az)
                    put("gx", sample.gx)
                    put("gy", sample.gy)
                    put("gz", sample.gz)
                    put("jerk", sample.jerk)
                    put("speed_kmh", sample.speedKmh)
                    if (sample.lat != null) put("lat", sample.lat) else putNull("lat")
                    if (sample.lng != null) put("lng", sample.lng) else putNull("lng")
                    put("stage", sample.stage.name)
                }
                writableDatabase.insertWithOnConflict("sensor_samples", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }.onFailure { AppLog.d("RoadSenseLab", "recordSample failed: $it") }
        }
    }

    fun recordEvent(event: LabEvent, samples: List<LabSample> = emptyList()) {
        writer.execute {
            runCatching {
                val db = writableDatabase
                db.beginTransaction()
                try {
                    val cv = ContentValues().apply {
                        put("id", event.id)
                        put("stage", event.stage.name)
                        put("started_at_ms", event.startedAtMs)
                        put("peak_at_ms", event.peakAtMs)
                        put("ended_at_ms", event.endedAtMs)
                        put("peak_accel", event.peakAccel)
                        put("peak_jerk", event.peakJerk)
                        put("speed_kmh", event.speedKmh)
                        if (event.lat != null) put("lat", event.lat) else putNull("lat")
                        if (event.lng != null) put("lng", event.lng) else putNull("lng")
                        put("predicted", event.predicted)
                        if (event.verifiedLabel != null) put("verified_label", event.verifiedLabel) else putNull("verified_label")
                        put("deferred", if (event.deferred) 1 else 0)
                        put("sample_count", if (samples.isNotEmpty()) samples.size else event.sampleCount)
                    }
                    db.insertWithOnConflict("events", null, cv, SQLiteDatabase.CONFLICT_REPLACE)

                    val pred = ContentValues().apply {
                        put("event_id", event.id)
                        put("predicted_label", event.predicted)
                        put("confidence", 0.5)
                        put("model_version", "heuristic-v2-lpf")
                        put("at_ms", event.peakAtMs)
                    }
                    db.insert("model_predictions", null, pred)

                    for (s in samples) {
                        val scv = ContentValues().apply {
                            put("at_ms", s.atMs)
                            put("ax", s.ax)
                            put("ay", s.ay)
                            put("az", s.az)
                            put("gx", s.gx)
                            put("gy", s.gy)
                            put("gz", s.gz)
                            put("jerk", s.jerk)
                            put("speed_kmh", s.speedKmh)
                            if (s.lat != null) put("lat", s.lat) else putNull("lat")
                            if (s.lng != null) put("lng", s.lng) else putNull("lng")
                            put("stage", s.stage.name)
                        }
                        db.insertWithOnConflict("sensor_samples", null, scv, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }.onFailure { AppLog.d("RoadSenseLab", "recordEvent failed: $it") }
        }
    }

    fun confirmEventLabel(eventId: String, stage: LabStage, label: String, source: String = "button") {
        val now = System.currentTimeMillis()
        writer.execute {
            runCatching {
                val db = writableDatabase
                val evCv = ContentValues().apply {
                    put("verified_label", label)
                    put("deferred", 0)
                }
                db.update("events", evCv, "id = ?", arrayOf(eventId))
                val lblCv = ContentValues().apply {
                    put("event_id", eventId)
                    put("stage", stage.name)
                    put("label", label)
                    put("verified", 1)
                    put("source", source)
                    put("at_ms", now)
                }
                db.insert("user_labels", null, lblCv)
            }.onFailure { AppLog.d("RoadSenseLab", "confirmEventLabel failed: $it") }
        }
    }

    fun recordUserLabel(stage: LabStage, label: String, source: String = "button") {
        val now = System.currentTimeMillis()
        writer.execute {
            runCatching {
                val cv = ContentValues().apply {
                    putNull("event_id")
                    put("stage", stage.name)
                    put("label", label)
                    put("verified", 1)
                    put("source", source)
                    put("at_ms", now)
                }
                writableDatabase.insert("user_labels", null, cv)
            }.onFailure { AppLog.d("RoadSenseLab", "recordUserLabel failed: $it") }
        }
    }

    fun stats(): LabStats = runCatching {
        val db = readableDatabase
        val sampleCount = countTable(db, "sensor_samples")
        val eventCount = countTable(db, "events")
        val labelCount = countTable(db, "user_labels")
        val deferredCount = db.rawQuery("SELECT COUNT(*) FROM events WHERE deferred = 1", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        val stageCounts = LinkedHashMap<LabStage, Int>()
        db.rawQuery("SELECT stage, COUNT(*) FROM user_labels GROUP BY stage", null).use { c ->
            while (c.moveToNext()) {
                val st = LabStage.entries.firstOrNull { it.name == c.getString(0) } ?: continue
                stageCounts[st] = c.getInt(1)
            }
        }
        LabStats(sampleCount, eventCount, labelCount, deferredCount, stageCounts)
    }.getOrDefault(LabStats())

    fun deferredEvents(limit: Int = 20): List<LabEvent> = runCatching {
        val out = ArrayList<LabEvent>()
        readableDatabase.rawQuery(
            "SELECT id, stage, started_at_ms, peak_at_ms, ended_at_ms, peak_accel, peak_jerk, speed_kmh, lat, lng, predicted, verified_label, deferred, sample_count FROM events WHERE deferred = 1 ORDER BY peak_at_ms DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val st = LabStage.entries.firstOrNull { it.name == c.getString(1) } ?: LabStage.SPEED_BREAKER
                out += LabEvent(
                    id = c.getString(0),
                    stage = st,
                    startedAtMs = c.getLong(2),
                    peakAtMs = c.getLong(3),
                    endedAtMs = c.getLong(4),
                    peakAccel = c.getDouble(5),
                    peakJerk = c.getDouble(6),
                    speedKmh = c.getDouble(7),
                    lat = if (c.isNull(8)) null else c.getDouble(8),
                    lng = if (c.isNull(9)) null else c.getDouble(9),
                    predicted = c.getString(10),
                    verifiedLabel = if (c.isNull(11)) null else c.getString(11),
                    deferred = c.getInt(12) == 1,
                    sampleCount = c.getInt(13),
                )
            }
        }
        out
    }.getOrDefault(emptyList())

    fun latestProfile(): CalibrationProfile = runCatching {
        readableDatabase.rawQuery(
            "SELECT profile_json FROM calibration_profiles ORDER BY updated_at_ms DESC LIMIT 1",
            null,
        ).use { c ->
            if (c.moveToFirst()) parseProfile(JSONObject(c.getString(0))) else CalibrationProfile()
        }
    }.getOrDefault(CalibrationProfile())

    fun recomputeAndSaveProfile(): CalibrationProfile {
        val db = readableDatabase
        val samples = ArrayList<LabSample>()
        db.rawQuery(
            "SELECT at_ms, ax, ay, az, gx, gy, gz, jerk, speed_kmh, lat, lng, stage FROM sensor_samples ORDER BY at_ms DESC LIMIT 5000",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val st = LabStage.entries.firstOrNull { it.name == c.getString(11) } ?: continue
                samples += LabSample(
                    atMs = c.getLong(0),
                    ax = c.getDouble(1),
                    ay = c.getDouble(2),
                    az = c.getDouble(3),
                    gx = c.getDouble(4),
                    gy = c.getDouble(5),
                    gz = c.getDouble(6),
                    jerk = c.getDouble(7),
                    speedKmh = c.getDouble(8),
                    lat = if (c.isNull(9)) null else c.getDouble(9),
                    lng = if (c.isNull(10)) null else c.getDouble(10),
                    stage = st,
                )
            }
        }
        val verifiedEvents = ArrayList<LabEvent>()
        db.rawQuery(
            "SELECT id, stage, started_at_ms, peak_at_ms, ended_at_ms, peak_accel, peak_jerk, speed_kmh, lat, lng, predicted, verified_label, deferred, sample_count FROM events WHERE verified_label IS NOT NULL",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val st = LabStage.entries.firstOrNull { it.name == c.getString(1) } ?: continue
                verifiedEvents += LabEvent(
                    id = c.getString(0),
                    stage = st,
                    startedAtMs = c.getLong(2),
                    peakAtMs = c.getLong(3),
                    endedAtMs = c.getLong(4),
                    peakAccel = c.getDouble(5),
                    peakJerk = c.getDouble(6),
                    speedKmh = c.getDouble(7),
                    lat = if (c.isNull(8)) null else c.getDouble(8),
                    lng = if (c.isNull(9)) null else c.getDouble(9),
                    predicted = c.getString(10),
                    verifiedLabel = c.getString(11),
                    deferred = c.getInt(12) == 1,
                    sampleCount = c.getInt(13),
                )
            }
        }
        val now = System.currentTimeMillis()
        val profile = CalibrationAnalyzer.computeProfile(samples, verifiedEvents, now)
        val json = profileToJson(profile).toString()
        writer.execute {
            runCatching {
                writableDatabase.insert(
                    "calibration_profiles",
                    null,
                    ContentValues().apply {
                        put("profile_json", json)
                        put("updated_at_ms", now)
                    },
                )
            }
        }
        return profile
    }

    fun clearAll() {
        writer.execute {
            runCatching {
                val db = writableDatabase
                db.delete("sensor_samples", null, null)
                db.delete("events", null, null)
                db.delete("user_labels", null, null)
                db.delete("model_predictions", null, null)
                db.delete("calibration_profiles", null, null)
            }
        }
    }

    /** Exports `RoadSense_Training_Export.zip` to cacheDir/share for ShareFileProvider. */
    fun exportZip(anonymizeGps: Boolean = false): File {
        val shareDir = File(appCtx.cacheDir, "share").apply { mkdirs() }
        val outFile = File(shareDir, EXPORT_ZIP_NAME)
        val db = readableDatabase
        val stats = stats()
        val profile = latestProfile()

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { zip ->
            // 1. sensor_samples.csv
            zip.putNextEntry(ZipEntry("sensor_samples.csv"))
            zip.write("at_ms,ax,ay,az,gx,gy,gz,jerk,speed_kmh,lat,lng,stage\n".toByteArray())
            db.rawQuery("SELECT at_ms,ax,ay,az,gx,gy,gz,jerk,speed_kmh,lat,lng,stage FROM sensor_samples ORDER BY at_ms ASC", null).use { c ->
                while (c.moveToNext()) {
                    val lat = if (c.isNull(9)) "" else formatCoord(c.getDouble(9), anonymizeGps)
                    val lng = if (c.isNull(10)) "" else formatCoord(c.getDouble(10), anonymizeGps)
                    val line = String.format(
                        Locale.US,
                        "%d,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.2f,%s,%s,%s\n",
                        c.getLong(0), c.getDouble(1), c.getDouble(2), c.getDouble(3),
                        c.getDouble(4), c.getDouble(5), c.getDouble(6), c.getDouble(7),
                        c.getDouble(8), lat, lng, c.getString(11),
                    )
                    zip.write(line.toByteArray())
                }
            }
            zip.closeEntry()

            // 2. events.jsonl
            zip.putNextEntry(ZipEntry("events.jsonl"))
            db.rawQuery("SELECT id,stage,started_at_ms,peak_at_ms,ended_at_ms,peak_accel,peak_jerk,speed_kmh,lat,lng,predicted,verified_label,deferred,sample_count FROM events ORDER BY peak_at_ms ASC", null).use { c ->
                while (c.moveToNext()) {
                    val obj = JSONObject()
                        .put("id", c.getString(0))
                        .put("stage", c.getString(1))
                        .put("startedAtMs", c.getLong(2))
                        .put("peakAtMs", c.getLong(3))
                        .put("endedAtMs", c.getLong(4))
                        .put("peakAccel", c.getDouble(5))
                        .put("peakJerk", c.getDouble(6))
                        .put("speedKmh", c.getDouble(7))
                        .put("predicted", c.getString(10))
                        .put("deferred", c.getInt(12) == 1)
                        .put("sampleCount", c.getInt(13))
                    if (!c.isNull(8)) obj.put("lat", formatCoordNum(c.getDouble(8), anonymizeGps))
                    if (!c.isNull(9)) obj.put("lng", formatCoordNum(c.getDouble(9), anonymizeGps))
                    if (!c.isNull(11)) obj.put("verifiedLabel", c.getString(11))
                    zip.write((obj.toString() + "\n").toByteArray())
                }
            }
            zip.closeEntry()

            // 3. user_labels.csv
            zip.putNextEntry(ZipEntry("user_labels.csv"))
            zip.write("id,event_id,stage,label,verified,source,at_ms\n".toByteArray())
            db.rawQuery("SELECT id,event_id,stage,label,verified,source,at_ms FROM user_labels ORDER BY at_ms ASC", null).use { c ->
                while (c.moveToNext()) {
                    val evId = if (c.isNull(1)) "" else c.getString(1)
                    val line = "${c.getLong(0)},$evId,${c.getString(2)},${c.getString(3)},${c.getInt(4)},${c.getString(5)},${c.getLong(6)}\n"
                    zip.write(line.toByteArray())
                }
            }
            zip.closeEntry()

            // 4. calibration_profiles.json
            zip.putNextEntry(ZipEntry("calibration_profiles.json"))
            val profilesArr = JSONArray()
            db.rawQuery("SELECT profile_json FROM calibration_profiles ORDER BY updated_at_ms ASC", null).use { c ->
                while (c.moveToNext()) profilesArr.put(JSONObject(c.getString(0)))
            }
            if (profilesArr.length() == 0) profilesArr.put(profileToJson(profile))
            zip.write(profilesArr.toString(2).toByteArray())
            zip.closeEntry()

            // 5. model_predictions.jsonl
            zip.putNextEntry(ZipEntry("model_predictions.jsonl"))
            db.rawQuery("SELECT id,event_id,predicted_label,confidence,model_version,at_ms FROM model_predictions ORDER BY at_ms ASC", null).use { c ->
                while (c.moveToNext()) {
                    val obj = JSONObject()
                        .put("id", c.getLong(0))
                        .put("eventId", if (c.isNull(1)) JSONObject.NULL else c.getString(1))
                        .put("predictedLabel", c.getString(2))
                        .put("confidence", c.getDouble(3))
                        .put("modelVersion", c.getString(4))
                        .put("atMs", c.getLong(5))
                    zip.write((obj.toString() + "\n").toByteArray())
                }
            }
            zip.closeEntry()

            // 6. metadata.json
            zip.putNextEntry(ZipEntry("metadata.json"))
            val meta = JSONObject()
                .put("app", "AccessNav")
                .put("vehicle", "Suzuki Access 125")
                .put("schemaVersion", DB_VERSION)
                .put("exportedAtMs", System.currentTimeMillis())
                .put("anonymizedGps", anonymizeGps)
                .put("sampleCount", stats.sampleCount)
                .put("eventCount", stats.eventCount)
                .put("verifiedLabelCount", stats.verifiedLabelCount)
                .put("deferredEventCount", stats.deferredEventCount)
            zip.write(meta.toString(2).toByteArray())
            zip.closeEntry()
        }
        return outFile
    }

    private fun countTable(db: SQLiteDatabase, table: String): Int =
        db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }

    private fun formatCoord(value: Double, anonymize: Boolean): String =
        if (anonymize) String.format(Locale.US, "%.2f", value) else String.format(Locale.US, "%.6f", value)

    private fun formatCoordNum(value: Double, anonymize: Boolean): Double =
        if (anonymize) kotlin.math.round(value * 100.0) / 100.0 else value

    private fun profileToJson(p: CalibrationProfile): JSONObject {
        val buckets = JSONObject()
        p.smoothBaselineByBucket.forEach { (k, v) -> buckets.put(k, v) }
        return JSONObject()
            .put("engineIdleRms", p.engineIdleRms)
            .put("smoothBaselineByBucket", buckets)
            .put("roughThreshold", p.roughThreshold)
            .put("breakerThreshold", p.breakerThreshold)
            .put("potholeThreshold", p.potholeThreshold)
            .put("verifiedSampleCount", p.verifiedSampleCount)
            .put("verifiedEventCount", p.verifiedEventCount)
            .put("updatedAtMs", p.updatedAtMs)
    }

    private fun parseProfile(obj: JSONObject): CalibrationProfile {
        val bObj = obj.optJSONObject("smoothBaselineByBucket")
        val buckets = LinkedHashMap<String, Double>()
        if (bObj != null) {
            val keys = bObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                buckets[k] = bObj.optDouble(k, 0.9)
            }
        }
        return CalibrationProfile(
            engineIdleRms = obj.optDouble("engineIdleRms", 0.35),
            smoothBaselineByBucket = if (buckets.isNotEmpty()) buckets else CalibrationProfile().smoothBaselineByBucket,
            roughThreshold = obj.optDouble("roughThreshold", 1.65),
            breakerThreshold = obj.optDouble("breakerThreshold", 4.2),
            potholeThreshold = obj.optDouble("potholeThreshold", 4.8),
            verifiedSampleCount = obj.optInt("verifiedSampleCount", 0),
            verifiedEventCount = obj.optInt("verifiedEventCount", 0),
            updatedAtMs = obj.optLong("updatedAtMs", 0L),
        )
    }

    companion object {
        const val DB_NAME = "roadsense_master.db"
        const val DB_VERSION = 2
        const val EXPORT_ZIP_NAME = "RoadSense_Training_Export.zip"

        @Volatile private var instance: RoadSenseDataRepository? = null

        fun get(context: Context): RoadSenseDataRepository =
            instance ?: synchronized(this) {
                instance ?: RoadSenseDataRepository(context).also { instance = it }
            }
    }
}
