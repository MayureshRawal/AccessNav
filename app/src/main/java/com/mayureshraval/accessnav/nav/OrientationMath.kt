package com.mayureshraval.accessnav.nav

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Pure-Kotlin tilt-compensated compass & sensor-fusion math.
 *
 * Handles smooth switching between flat (palm) and upright/tilted (handlebar
 * mount "watching straight") device orientations without gimbal-lock flips,
 * learns magnetic handlebar bias from GPS course while moving, and detects
 * anomalous geomagnetic interference for Figure-8 recalibration.
 */
object OrientationMath {

    data class HeadingSample(
        val rawAzimuthDeg: Float,
        val correctedAzimuthDeg: Float,
        val pitchDeg: Float,
        val uprightMode: Boolean,
    )

    fun normalizeDeg(deg: Float): Float = ((deg % 360f) + 360f) % 360f

    fun shortestAngleDiff(fromDeg: Float, toDeg: Float): Float {
        var d = (toDeg - fromDeg) % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    /**
     * Computes true forward horizontal azimuth from a 3x3 world-from-device
     * rotation matrix [r] (row-major length >= 9, as returned by
     * `SensorManager.getRotationMatrixFromVector`), compensating for upright /
     * tilted mounts with hysteresis so holding the phone straight at the rider
     * never causes 45-degree axis-swap jumps.
     */
    fun computeTiltCompensatedHeading(
        r: FloatArray,
        prevUprightMode: Boolean,
        biasOffsetDeg: Float = 0f,
    ): HeadingSample {
        if (r.size < 9) return HeadingSample(0f, 0f, 0f, prevUprightMode)

        // r[7] = World Up component of device +Y axis (~0 flat, ~1 upright)
        val yUp = r[7].coerceIn(-1f, 1f)
        val pitchDeg = Math.toDegrees(asin(yUp.toDouble())).toFloat()

        // Hysteresis deadband (~37 deg to ~50 deg) avoids oscillation near 45 deg
        val upright = if (prevUprightMode) {
            abs(yUp) > 0.60f
        } else {
            abs(yUp) > 0.76f
        }

        // Flat: follow top edge of screen (+Y_dev -> East=r[1], North=r[4])
        // Upright/Tilted: follow back camera forward (-Z_dev -> East=-r[2], North=-r[5])
        val east: Double
        val north: Double
        if (upright) {
            // If tilted back past vertical or upside down, use whichever has horizontal component
            val camEast = -r[2].toDouble()
            val camNorth = -r[5].toDouble()
            if (hypot(camEast, camNorth) >= 0.08) {
                east = camEast
                north = camNorth
            } else {
                east = r[1].toDouble()
                north = r[4].toDouble()
            }
        } else {
            east = r[1].toDouble()
            north = r[4].toDouble()
        }

        val rawDeg = normalizeDeg(Math.toDegrees(atan2(east, north)).toFloat())
        val corrected = normalizeDeg(rawDeg + biasOffsetDeg)
        return HeadingSample(rawDeg, corrected, pitchDeg, upright)
    }

    /**
     * Smoothly updates geomagnetic mounting bias using authoritative GPS bearing
     * when moving steadily (>= 8 km/h) so low-speed & stationary heading stays aligned
     * even near handlebar steel.
     */
    fun updateBiasOffset(
        currentBiasDeg: Float,
        gpsBearingDeg: Float,
        rawCompassDeg: Float,
        speedKmh: Int,
        alpha: Float = 0.08f,
    ): Float {
        if (speedKmh < 8) return currentBiasDeg
        val observedBias = shortestAngleDiff(rawCompassDeg, gpsBearingDeg)
        val delta = shortestAngleDiff(currentBiasDeg, observedBias)
        return shortestAngleDiff(0f, currentBiasDeg + delta * alpha)
    }

    /** Magnitude of geomagnetic vector (uT). Earth's normal surface field is ~22..68 uT. */
    fun magneticFieldMicroTesla(bx: Float, by: Float, bz: Float): Float =
        sqrt(bx * bx + by * by + bz * bz)

    /** Returns true when sensor accuracy is low/unreliable or field strength shows magnetic interference. */
    fun needsFigure8Calibration(sensorAccuracy: Int, magMicroTesla: Float?): Boolean {
        if (sensorAccuracy <= 1) return true // SENSOR_STATUS_UNRELIABLE (0) or ACCURACY_LOW (1)
        if (magMicroTesla != null && (magMicroTesla < 16f || magMicroTesla > 110f)) return true
        return false
    }
}
