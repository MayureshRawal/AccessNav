package com.mayureshraval.accessnav.roadsense

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.sqrt

/** Fuses phone motion with the route recorder's GPS and the dash's speed. Runs on the main thread. */
class RideSensor(context: Context, previous: List<Jerk>, private val record: (Jerk) -> Unit) : SensorEventListener {
    private data class Speed(val ms: Long, val mps: Double)

    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val detector = RoadConditionDetector()
    private val gravity = DoubleArray(3)
    private val rawGravity = DoubleArray(3)
    private val gyro = DoubleArray(3)
    private val handler = Handler(Looper.getMainLooper())
    private var gravityAt = 0L
    private var gyroAt = 0L
    private var accelerometerAt = 0L
    private var location: Location? = null
    private val recentLocations = ArrayDeque<Location>()
    private var gpsPrevious: Speed? = null
    private var gpsCurrent: Speed? = null
    private var dashPrevious: Speed? = null
    private var dashCurrent: Speed? = null
    private var ready = false
    private var lastVisual = 0L
    private var latestSampleAt = 0L
    private val watchdog = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (now - latestSampleAt > 4_500) RoadSenseLive.status(RoadSenseLive.Status.GPS)
            handler.postDelayed(this, 2_000)
        }
    }

    init {
        val acceleration = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
            ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        ready = acceleration != null && sensors.registerListener(this, acceleration, SensorManager.SENSOR_DELAY_GAME, handler)
        if (ready) {
            for (type in listOf(Sensor.TYPE_GRAVITY, Sensor.TYPE_GYROSCOPE)) {
                sensors.getDefaultSensor(type)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, handler) }
            }
            handler.postDelayed(watchdog, 2_000)
        }
        RoadSenseLive.begin(previous, ready)
    }

    fun onLocation(fix: Location) {
        if (!fix.hasAccuracy() || fix.accuracy > 25f) return
        if (fix.elapsedRealtimeNanos <= (location?.elapsedRealtimeNanos ?: 0L)) return
        location = fix
        recentLocations.addLast(fix)
        while (recentLocations.size > 20 || fix.elapsedRealtimeNanos - recentLocations.first().elapsedRealtimeNanos > 12_000_000_000L) {
            recentLocations.removeFirst()
        }
        if (fix.hasSpeed() && (!fix.hasSpeedAccuracy() || fix.speedAccuracyMetersPerSecond <= 2f)) {
            gpsPrevious = gpsCurrent
            gpsCurrent = Speed(fix.elapsedRealtimeNanos / 1_000_000, fix.speed.toDouble())
        }
    }

    fun onDashSpeed(kmh: Int) {
        dashPrevious = dashCurrent
        dashCurrent = Speed(SystemClock.elapsedRealtime(), kmh / 3.6)
    }

    private fun fallingSpeed(previous: Speed?, current: Speed, time: Long, maxAge: Long): Double? {
        if (previous == null || time - current.ms !in 0..maxAge) return null
        val interval = current.ms - previous.ms
        if (interval !in 350L..6_000L) return null
        val drop = previous.mps - current.mps
        return if (drop >= 1.6) drop * 1000 / interval else null
    }

    override fun onSensorChanged(event: SensorEvent) {
        val time = event.timestamp / 1_000_000
        val values = event.values
        when (event.sensor.type) {
            Sensor.TYPE_GRAVITY -> {
                for (i in 0..2) gravity[i] = values[i].toDouble()
                gravityAt = time
                return
            }
            Sensor.TYPE_GYROSCOPE -> {
                for (i in 0..2) gyro[i] = values[i].toDouble()
                gyroAt = time
                return
            }
        }

        val dt = time - accelerometerAt
        accelerometerAt = time
        val raw = event.sensor.type == Sensor.TYPE_ACCELEROMETER
        if (raw) {
            val alpha = if (dt in 1..300) dt / (800.0 + dt) else 1.0
            for (i in 0..2) rawGravity[i] += alpha * (values[i] - rawGravity[i])
        }

        val fix = location
        val age = time - (fix?.elapsedRealtimeNanos ?: 0L) / 1_000_000
        val gps = gpsCurrent?.takeIf { time - it.ms in 0L..4_500L }
        val dash = dashCurrent?.takeIf { time - it.ms in 0L..6_000L }
        val speed = gps?.mps ?: dash?.mps
        if (fix == null || age !in 0L..4_500L || speed == null) {
            detector.pause()
            RoadSenseLive.status(RoadSenseLive.Status.GPS)
            return
        }
        latestSampleAt = time

        var squared = 0.0
        var vertical = 0.0
        var yaw = 0.0
        val hasGyro = gyroAt != 0L && time - gyroAt in 0L..200L
        val hasGravity = gravityAt != 0L && time - gravityAt in 0L..300L
        val up = if (hasGravity) gravity else rawGravity
        val upMagnitude = sqrt(up.sumOf { it * it })
        val directed = upMagnitude in 6.0..13.0
        for (i in 0..2) {
            val linear = values[i] - if (raw) up[i] else 0.0
            squared += linear * linear
            if (directed) {
                vertical += linear * up[i] / upMagnitude
                yaw += gyro[i] * up[i] / upMagnitude
            }
        }
        if (!directed) vertical = sqrt(squared)
        val horizontal = if (directed) sqrt((squared - vertical * vertical).coerceAtLeast(0.0)) else 0.0
        val rotation = if (hasGyro) sqrt(gyro.sumOf { it * it }) else null
        val decel = if (gps != null) fallingSpeed(gpsPrevious, gps, time, 2_500)
            else dash?.let { fallingSpeed(dashPrevious, it, time, 2_500) }
        val result = detector.sample(RoadConditionDetector.Sample(time, vertical, horizontal,
            yaw.takeIf { hasGyro && directed }, rotation, speed, decel, directed))
        RoadSenseLive.status(if (speed < 1.0 || (speed < 2.2 && decel == null)) RoadSenseLive.Status.STOPPED
            else RoadSenseLive.Status.MONITORING)
        for (eventReading in result.events) {
            val eventTime = eventReading.observedAtMs ?: time
            val eventFix = if (eventReading.observedAtMs == null) fix else recentLocations.minByOrNull {
                kotlin.math.abs(it.elapsedRealtimeNanos / 1_000_000 - eventTime)
            } ?: fix
            val eventAge = eventTime - eventFix.elapsedRealtimeNanos / 1_000_000
            val eventSpeed = if (eventReading.observedAtMs != null && eventFix.hasSpeed()) eventFix.speed.toDouble() else speed
            record(Jerk(eventFix.time + eventAge, eventFix.latitude, eventFix.longitude, eventReading.intensity,
                eventSpeed * 3.6, eventReading.condition))
        }
        if (result.events.isNotEmpty() || (result.visual != null && time - lastVisual >= 300)) {
            lastVisual = time
            RoadSenseLive.update(time, result)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    fun stop() {
        sensors.unregisterListener(this)
        handler.removeCallbacks(watchdog)
        RoadSenseLive.status(RoadSenseLive.Status.OFF)
    }
}
