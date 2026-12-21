package com.mayureshraval.accessnav.roadsense

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import kotlin.math.sqrt

/** Shares RouteRecorder's GPS fixes and lifetime, including its permission and power settings. */
class RideSensor(context: Context, private val record: (Jerk) -> Unit) : SensorEventListener {
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val filter = ImpactFilter()
    private val gravity = DoubleArray(3)
    var fix: Location? = null

    init {
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
            ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sensor != null) sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val loc = fix ?: return
        if (!loc.hasSpeed() || !loc.hasAccuracy()) return
        var squared = 0.0
        for (i in 0..2) {
            val value = event.values[i].toDouble()
            if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) gravity[i] += 0.1 * (value - gravity[i])
            val linear = value - gravity[i]
            squared += linear * linear
        }
        val age = (event.timestamp - loc.elapsedRealtimeNanos) / 1_000_000
        val speed = loc.speed * 3.6
        val peak = filter.sample(event.timestamp / 1_000_000, sqrt(squared), speed, age, loc.accuracy) ?: return
        record(Jerk(loc.time + age, loc.latitude, loc.longitude, peak, speed))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    fun stop() = sensors.unregisterListener(this)
}
