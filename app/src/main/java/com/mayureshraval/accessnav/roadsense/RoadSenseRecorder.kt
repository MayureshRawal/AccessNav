package com.mayureshraval.accessnav.roadsense

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt

/**
 * Local-only prototype recorder. It runs only while the RoadSense page is open;
 * no network calls, accounts, analytics, or background service.
 */
class RoadSenseRecorder(
    context: Context,
    private val onUpdate: (State) -> Unit,
) : SensorEventListener {
    data class State(
        val recording: Boolean,
        val status: String,
        val lastLabel: String = "Waiting for movement",
        val relativeIndex: Double? = null,
        val confidence: String = "Low",
        val savedWindows: Int = 0,
    )

    data class Report(
        val at: Long,
        val latitude: Double,
        val longitude: Double,
        val speedKmh: Double,
        val relativeIndex: Double,
        val label: String,
        val confidence: String,
    )

    private val app = context.applicationContext
    private val sensors = app.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val locations = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val handler = Handler(Looper.getMainLooper())
    private val engine = RoadSenseEngine()
    private val samples = ArrayList<Double>(256)
    private val gravity = FloatArray(3)
    private var useLinearAcceleration = true
    private var latestLocation: Location? = null
    private var windowStartedAt = 0L
    private var recording = false
    private var lastState = State(false, "Ready", savedWindows = loadReports().size)

    private val locationListener = LocationListener { location ->
        latestLocation = location
    }

    private val windowTask = object : Runnable {
        override fun run() {
            if (!recording) return
            finishWindow()
            handler.postDelayed(this, WINDOW_MS)
        }
    }

    fun state(): State = lastState.copy(recording = recording, savedWindows = loadReports().size)

    fun start(): Boolean {
        if (recording) return true
        if (app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) {
            publish(State(false, "Location permission is required to save road samples.", savedWindows = loadReports().size))
            return false
        }
        val linear = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        val accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val selected = linear ?: accelerometer
        if (selected == null) {
            publish(State(false, "This phone has no usable accelerometer.", savedWindows = loadReports().size))
            return false
        }
        useLinearAcceleration = linear != null
        engine.reset()
        samples.clear()
        latestLocation = null
        windowStartedAt = System.currentTimeMillis()
        recording = true
        sensors.registerListener(this, selected, SensorManager.SENSOR_DELAY_GAME)
        try {
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locationListener, Looper.getMainLooper())
        } catch (_: SecurityException) {
            recording = false
            sensors.unregisterListener(this)
            publish(State(false, "Location permission was not granted.", savedWindows = loadReports().size))
            return false
        } catch (_: Exception) {
            // GPS can be temporarily unavailable; sensor collection may continue,
            // but no geotagged report is stored until a fix arrives.
        }
        publish(State(true, "Recording locally · keep the phone firmly mounted", savedWindows = loadReports().size))
        handler.postDelayed(windowTask, WINDOW_MS)
        return true
    }

    fun stop() {
        if (!recording) return
        finishWindow()
        recording = false
        handler.removeCallbacks(windowTask)
        sensors.unregisterListener(this)
        runCatching { locations.removeUpdates(locationListener) }
        publish(State(false, "Recording stopped · saved on this phone only", savedWindows = loadReports().size))
    }

    fun clearSaved() {
        app.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().remove(KEY_REPORTS).apply()
        publish(lastState.copy(savedWindows = 0))
    }

    fun loadReports(): List<Report> {
        val raw = app.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(KEY_REPORTS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                Report(
                    o.optLong("at"), o.optDouble("lat"), o.optDouble("lng"),
                    o.optDouble("speed"), o.optDouble("index"), o.optString("label"),
                    o.optString("confidence"),
                )
            }
        }.getOrDefault(emptyList())
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!recording) return
        val v = event.values
        val ax: Float
        val ay: Float
        val az: Float
        if (useLinearAcceleration) {
            ax = v[0]; ay = v[1]; az = v[2]
        } else {
            // Fallback: remove slowly changing gravity from the raw accelerometer.
            for (i in 0..2) gravity[i] = 0.90f * gravity[i] + 0.10f * v[i]
            ax = v[0] - gravity[0]; ay = v[1] - gravity[1]; az = v[2] - gravity[2]
        }
        samples += sqrt((ax * ax + ay * ay + az * az).toDouble())
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun finishWindow() {
        val now = System.currentTimeMillis()
        val data = samples.toList()
        samples.clear()
        val elapsed = now - windowStartedAt
        windowStartedAt = now
        val fix = latestLocation
        if (elapsed < 2500L || data.size < RoadSenseEngine.MIN_SAMPLES) {
            publish(State(recording, "Collecting sensor samples…", savedWindows = loadReports().size))
            return
        }
        if (fix == null || now - fix.time > MAX_GPS_AGE_MS || !fix.hasAccuracy() || fix.accuracy > MAX_GPS_ACCURACY_M) {
            publish(State(recording, "Waiting for an accurate GPS fix", savedWindows = loadReports().size))
            return
        }
        val speed = if (fix.hasSpeed()) fix.speed * 3.6 else 0.0
        if (speed < MIN_SPEED_KMH) {
            publish(State(recording, "Ride above $MIN_SPEED_KMH km/h to sample road surface", savedWindows = loadReports().size))
            return
        }
        val result = engine.evaluate(data)
        val index = result.relativeIndex
        if (index == null) {
            publish(State(recording, "Calibrating this phone and mounting position…", confidence = result.confidence, savedWindows = loadReports().size))
            return
        }
        val report = Report(
            now, fix.latitude, fix.longitude, speed, index,
            result.label, result.confidence,
        )
        saveReport(report)
        publish(State(recording, "Recording locally · no cloud sharing", result.label, index, result.confidence, loadReports().size))
    }

    private fun saveReport(report: Report) {
        val prefs = app.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val array = JSONArray(prefs.getString(KEY_REPORTS, "[]"))
        array.put(JSONObject().apply {
            put("at", report.at); put("lat", report.latitude); put("lng", report.longitude)
            put("speed", report.speedKmh); put("index", report.relativeIndex)
            put("label", report.label); put("confidence", report.confidence)
        })
        // Bound storage to the latest 2,000 five-second windows.
        val trimmed = JSONArray()
        val start = (array.length() - MAX_REPORTS).coerceAtLeast(0)
        for (i in start until array.length()) trimmed.put(array.getJSONObject(i))
        prefs.edit().putString(KEY_REPORTS, trimmed.toString()).apply()
    }

    private fun publish(state: State) {
        lastState = state
        onUpdate(state)
    }

    companion object {
        private const val STORE = "roadsense_local"
        private const val KEY_REPORTS = "road_reports"
        private const val WINDOW_MS = 5_000L
        private const val MIN_SPEED_KMH = 8.0
        private const val MAX_GPS_ACCURACY_M = 30f
        private const val MAX_GPS_AGE_MS = 10_000L
        private const val MAX_REPORTS = 2_000
    }
}
