package com.mayureshraval.accessnav.roadsense

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

enum class RoadCondition(val label: String) {
    SMOOTH("Smooth"),
    JERK("Jerk"),
    ROUGH("Rough surface"),
    POTHOLE("Possible pothole"),
    SPEED_BUMP("Possible speed bump"),
    BRAKING("Braking");

    val impact get() = this == JERK || this == POTHOLE || this == SPEED_BUMP
}

/** Estimates conditions at a fixed phone mount. Acceleration is in m/s², rotation in rad/s. */
class RoadConditionDetector {
    data class Sample(
        val atMs: Long,
        val upward: Double,
        val horizontal: Double,
        val yaw: Double?,
        val rotation: Double?,
        val speedMps: Double,
        val deceleration: Double?,
        val directedVertical: Boolean,
    )

    data class Reading(val condition: RoadCondition, val intensity: Double, val observedAtMs: Long? = null)

    data class Result(val events: List<Reading> = emptyList(), val visual: Reading? = null)

    private data class Pulse(
        val start: Long,
        val firstUp: Boolean,
        val threshold: Double,
        val pitchReliable: Boolean,
        val speed: Double,
        var up: Double = 0.0,
        var down: Double = 0.0,
        var aboveThreshold: Int = 0,
        var lastStrongAt: Long = start,
        var reboundAt: Long? = null,
        var handled: Boolean = false,
        var braking: Boolean = false,
    )

    private var lastAt: Long? = null
    private var startedAt = 0L
    private var lastUpward = 0.0
    private var lastImpact = Long.MIN_VALUE / 2
    private var noise = 0.65
    // Quietest recent 2 s vibration for this mount. Unlike [noise], which follows the current
    // shaking, this falls straight to a quieter window but rises only slowly, so a rough road
    // is judged against the smooth road before it and is not mistaken for the new normal.
    private var quietFloor: Double? = null
    private var floorWindows = 0
    private var pulse: Pulse? = null
    private var verticalEnergy = 0.0
    private var windowCount = 0
    private var windowStart = 0L
    private var smoothWindows = 0
    private var smoothSection = false
    private var brakeSince: Long? = null
    private var brakeEnding: Long? = null
    private var braking = false
    private var brakePeak = 0.0
    private var lastSlowdown = Long.MIN_VALUE / 2
    private var bumpCandidate: BumpCandidate? = null

    private data class BumpCandidate(val start: Long, val finishedAt: Long, val peak: Double, var slowest: Double)

    fun pause() {
        lastAt = null
        pulse = null
        windowCount = 0
        verticalEnergy = 0.0
        smoothWindows = 0
        smoothSection = false
        brakeSince = null
        brakeEnding = null
        braking = false
        brakePeak = 0.0
        lastSlowdown = Long.MIN_VALUE / 2
        bumpCandidate = null
    }

    fun sample(s: Sample): Result {
        val previousAt = lastAt
        val upwardChange = abs(s.upward - lastUpward)
        lastUpward = s.upward
        val speedFloor = if (bumpCandidate != null || s.atMs - lastSlowdown <= 4_000 ||
            braking || brakeSince != null || s.deceleration?.let { it >= 1.5 } == true
        ) 0.5 else 2.2
        if (s.speedMps < speedFloor) {
            pause()
            return Result()
        }
        if (previousAt == null || s.atMs - previousAt > 260 || s.atMs <= previousAt) {
            pause()
            startedAt = s.atMs
            windowStart = s.atMs
        }
        lastAt = s.atMs
        val magnitude = abs(s.upward)
        val turnRate = abs(s.yaw ?: 0.0)
        val handling = (s.rotation ?: 0.0) >= 2.6
        val threshold = max(4.0, noise * 4.5)
        if (pulse == null && magnitude < threshold && !handling) {
            noise = (noise + (magnitude - noise) * 0.015).coerceIn(0.25, 2.0)
        }

        if (s.atMs - startedAt < 1_000) return Result()
        val events = ArrayList<Reading>(2)
        var visual: Reading? = null

        // A level change needs both sustained horizontal force and a falling
        // measured road speed. Gyro yaw filters acceleration from turning.
        val decel = s.deceleration ?: 0.0
        if (decel >= 1.25 && turnRate < 0.48 && !handling) lastSlowdown = s.atMs
        bumpCandidate?.let { bump ->
            bump.slowest = minOf(bump.slowest, s.speedMps)
            when {
                s.atMs - bump.finishedAt > 6_000 || handling || turnRate > 0.7 -> bumpCandidate = null
                s.atMs - bump.finishedAt >= 350 && s.speedMps - bump.slowest >= 1.25 -> {
                    val reading = Reading(RoadCondition.SPEED_BUMP, bump.peak, bump.start)
                    events += reading
                    visual = reading
                    bumpCandidate = null
                    lastSlowdown = Long.MIN_VALUE / 2
                }
            }
        }
        val slowing = decel >= 1.5 && s.horizontal >= 1.25 && turnRate < 0.48 && !handling
        if (slowing) {
            brakeEnding = null
            val start = brakeSince ?: s.atMs.also { brakeSince = it }
            brakePeak = max(brakePeak, minOf(decel, s.horizontal))
            if (!braking && s.atMs - start >= 450) {
                braking = true
                events += Reading(RoadCondition.BRAKING, brakePeak)
            }
            if (braking && visual == null) visual = Reading(RoadCondition.BRAKING, brakePeak)
        } else {
            val ended = brakeEnding ?: s.atMs.also { brakeEnding = it }
            if (s.atMs - ended >= 240) {
                brakeSince = null
                brakePeak = 0.0
                braking = false
            }
        }

        val dt = previousAt?.let { s.atMs - it } ?: 0L
        val slowApproach = s.atMs - lastSlowdown <= 4_000 && s.speedMps <= 10.0
        val softRise = slowApproach && s.directedVertical && s.rotation != null && s.upward > 0
        val pulseThreshold = if (softRise) max(1.7, noise * 3.3) else threshold
        val impulse = dt in 1L..150L && upwardChange * 1_000 / dt >= (if (softRise) 7.0 else 15.0)
        if (pulse == null && bumpCandidate == null && impulse && magnitude >= pulseThreshold &&
            !handling && s.speedMps >= (if (softRise) 0.9 else 2.2) &&
            s.atMs - lastImpact >= 1_050
        ) {
            pulse = Pulse(s.atMs, s.upward > 0, pulseThreshold, s.directedVertical && s.rotation != null, s.speedMps)
        }
        pulse?.let { p ->
            p.up = max(p.up, s.upward)
            p.down = max(p.down, -s.upward)
            if (magnitude >= p.threshold) p.aboveThreshold++
            if (magnitude >= p.threshold * 0.55) {
                p.lastStrongAt = s.atMs
                if (p.reboundAt == null && (s.upward > 0) != p.firstUp) p.reboundAt = s.atMs
            }
            p.handled = p.handled || handling || turnRate > 0.7
            p.braking = p.braking || braking || decel >= 2.1
            val duration = s.atMs - p.start
            val expectingCrest = p.firstUp && p.pitchReliable && s.atMs - lastSlowdown <= 4_000 && p.reboundAt == null
            if (duration >= (if (expectingCrest) 850 else 500) ||
                (!expectingCrest && duration >= 170 && s.atMs - p.lastStrongAt >= 100)
            ) {
                pulse = null
                if (p.aboveThreshold >= 2 && !p.handled) {
                    val peak = max(p.up, p.down)
                    val rebound = p.reboundAt?.minus(p.start)
                    val slowedThenCrested = p.firstUp && p.pitchReliable && p.speed <= 10.0 &&
                        s.atMs - lastSlowdown <= 4_500 && p.up >= 1.7 && p.down >= 1.0 &&
                        rebound != null && rebound in 85L..800L
                    if (slowedThenCrested) {
                        bumpCandidate = BumpCandidate(p.start, s.atMs, peak, s.speedMps)
                        lastImpact = s.atMs
                        return@let
                    }
                    val paired = p.pitchReliable && !p.braking && minOf(p.up, p.down) >= max(2.8, p.threshold * 0.60)
                    val kind = when {
                        paired && !p.firstUp && p.down >= 5.5 && peak >= 7.0 && rebound != null && rebound in 35L..210L ->
                            RoadCondition.POTHOLE
                        paired && p.firstUp && p.speed <= 10.0 && p.up >= 5.5 && rebound != null && rebound in 100L..370L ->
                            RoadCondition.SPEED_BUMP
                        else -> RoadCondition.JERK
                    }
                    lastImpact = s.atMs
                    if (p.threshold >= 4.0) visual = Reading(kind, peak).also { events += it }
                }
            }
        }

        verticalEnergy += magnitude * magnitude
        windowCount++
        if (s.atMs - windowStart >= 2_000) {
            val rms = sqrt(verticalEnergy / windowCount)
            val validWindow = windowCount >= 20 && !slowing && !handling && pulse == null
            val floor = quietFloor
            if (validWindow && s.atMs - lastImpact >= 1_500) {
                quietFloor = when {
                    floor == null || rms < floor -> rms.coerceAtLeast(MIN_FLOOR)
                    else -> floor + (rms - floor) * FLOOR_RISE
                }
                floorWindows++
            }
            val reference = quietFloor ?: rms
            val smoothLimit = minOf(reference * SMOOTH_FACTOR + 0.1, SMOOTH_CEILING)
            val roughLimit = max(1.2, reference * ROUGH_FACTOR)
            if (validWindow && floorWindows >= 2 && rms <= smoothLimit && s.atMs - lastImpact >= 2_000) {
                smoothWindows++
                if (smoothWindows >= 2) {
                    val reading = Reading(RoadCondition.SMOOTH, rms)
                    if (!smoothSection) events += reading
                    smoothSection = true
                    if (visual == null) visual = reading
                }
            } else {
                smoothWindows = 0
                smoothSection = false
                // The live feed can show rough texture without counting it as a jerk.
                if (visual == null && !slowing && !handling && rms > roughLimit &&
                    s.atMs - lastImpact >= 1_500
                ) visual = Reading(RoadCondition.ROUGH, rms)
            }
            windowCount = 0
            verticalEnergy = 0.0
            windowStart = s.atMs
        }
        return Result(events, visual)
    }

    private companion object {
        const val MIN_FLOOR = 0.15
        const val FLOOR_RISE = 0.015
        const val SMOOTH_FACTOR = 1.35
        const val ROUGH_FACTOR = 1.9
        // Above this vertical vibration a surface is never called smooth, whatever the baseline.
        const val SMOOTH_CEILING = 2.0
    }
}
