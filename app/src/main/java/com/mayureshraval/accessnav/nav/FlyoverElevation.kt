package com.mayureshraval.accessnav.nav

import kotlin.math.roundToInt

/** Measures relative height changes only around a matched flyover. */
internal class FlyoverElevation {
    data class Sample(val metres: Double, val source: String)
    enum class Phase { CLIMBING, ELEVATED, DESCENDING }
    data class Change(val phase: Phase, val metres: Int?, val source: String?)

    private var bridge: Int? = null
    private var sensor: String? = null
    private var filtered: Double? = null
    private var base: Double? = null
    private var peak: Double? = null

    fun reset() {
        bridge = null
        sensor = null
        filtered = null
        base = null
        peak = null
    }

    fun observe(id: Int, beforeEntry: Boolean, pastExit: Boolean, sample: Sample?): Change? {
        if (bridge != id || (sample != null && sensor != sample.source)) {
            reset()
            bridge = id
            sensor = sample?.source
        }
        if (sample == null || !sample.metres.isFinite()) {
            return if (!beforeEntry && !pastExit) Change(Phase.ELEVATED, null, null) else null
        }
        val previous = filtered
        val altitude = previous?.let { it * 0.72 + sample.metres * 0.28 } ?: sample.metres
        filtered = altitude
        if (beforeEntry) {
            base = altitude
            peak = altitude
            return null
        }
        peak = maxOf(peak ?: altitude, altitude)
        val drop = (peak ?: altitude) - altitude
        val rise = base?.let { altitude - it }
        val threshold = if (sample.source == "Barometer") 2.0 else 4.0
        if (drop >= threshold) {
            if (pastExit && rise != null && rise < threshold / 2) return null
            return Change(Phase.DESCENDING, drop.roundToInt(), sample.source)
        }
        if (pastExit) return null
        return if (rise != null && rise >= threshold) {
            val phase = if (previous != null && altitude - previous >= 0.12) Phase.CLIMBING else Phase.ELEVATED
            Change(phase, rise.roundToInt(), sample.source)
        } else Change(Phase.ELEVATED, null, null)
    }
}
