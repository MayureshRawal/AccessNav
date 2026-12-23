package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.protocol.ClusterIcon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure JVM route progression and turn-by-turn engine for in-app 3D Maps
 * navigation. Takes parsed Google Routes API v2 steps and live GPS fixes to
 * produce countdown distance, upcoming turn [ClusterIcon], remaining ETA,
 * off-route state, and arrival state — both for the in-app banner and for the
 * Suzuki Access 125 cluster via [NavRepository].
 */
object RouteNavigator {

    data class LatLngPoint(val latitude: Double, val longitude: Double)

    data class RouteStep(
        val maneuver: String,
        val instruction: String,
        val distanceMeters: Int,
        val durationSeconds: Int,
        val start: LatLngPoint,
        val end: LatLngPoint,
        val points: List<LatLngPoint>,
        /** Exit ordinal reported by the routing engine for roundabout/rotary maneuvers. */
        val roundaboutExitOrdinal: Int? = null,
    )

    data class GuidanceState(
        val stepIndex: Int,
        val icon: ClusterIcon,
        val metersToTurn: Double,
        val instruction: String,
        val nextInstruction: String?,
        val nextIcon: ClusterIcon?,
        val nextMetersToTurn: Double? = null,
        val remainingMeters: Double,
        val remainingSeconds: Int,
        val offRoute: Boolean,
        val arrived: Boolean,
        val voiceInstruction: String = instruction,
        val voiceManeuver: String = "",
    )

    data class SnappedRoutePoint(
        val point: LatLngPoint,
        val bearingDeg: Float,
        val distanceFromRouteMeters: Double,
        val segmentIndex: Int,
    )

    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val OFF_ROUTE_M = 38.0
    private const val TURN_DONE_NEXT_LEG_M = 18.0
    private const val TURN_DONE_REMAINING_M = 14.0
    private const val TURN_DONE_SLOW_M = 8.0
    private const val ARRIVAL_M = 30.0
    private const val TURN_PREVIEW_METERS = 150.0
    private const val RING_EXIT_SEGMENT_M = 18.0
    private const val RING_MIN_M = 12.0
    private const val HEADING_WINDOW_M = 12.0
    private val ROUNDABOUT_ICONS = setOf(
        ClusterIcon.ENTER_ROUNDABOUT,
        ClusterIcon.RAB_CW_45, ClusterIcon.RAB_CW_90, ClusterIcon.RAB_CW_135,
        ClusterIcon.RAB_CW_180, ClusterIcon.RAB_CW_225, ClusterIcon.RAB_CW_270,
        ClusterIcon.RAB_CW_315,
        ClusterIcon.RAB_CCW_45, ClusterIcon.RAB_CCW_90, ClusterIcon.RAB_CCW_135,
        ClusterIcon.RAB_CCW_180, ClusterIcon.RAB_CCW_225, ClusterIcon.RAB_CCW_270,
        ClusterIcon.RAB_CCW_315,
    )

    fun evaluate(
        steps: List<RouteStep>,
        currentStepIdx: Int,
        pos: LatLngPoint,
        dest: LatLngPoint?,
        destLabel: String,
        leftHandTraffic: Boolean = true,
        bearingDeg: Float? = null,
        speedKmh: Int = 0,
    ): GuidanceState {
        if (steps.isEmpty()) {
            val dist = dest?.let { haversineMeters(pos, it) } ?: 0.0
            val arrived = dest != null && dist <= ARRIVAL_M
            return GuidanceState(
                stepIndex = 0,
                icon = if (arrived) ClusterIcon.DESTINATION else ClusterIcon.STRAIGHT,
                metersToTurn = dist,
                instruction = if (arrived) "Arrived at $destLabel" else "Proceed toward $destLabel",
                nextInstruction = null,
                nextIcon = null,
                remainingMeters = dist,
                remainingSeconds = ((dist / 1000.0) / 28.0 * 3600.0).toInt().coerceAtLeast(if (arrived) 0 else 60),
                offRoute = false,
                arrived = arrived,
            )
        }

        val finalDest = dest ?: steps.last().end
        val distToFinal = haversineMeters(pos, finalDest)
        val startIdx = currentStepIdx.coerceIn(0, steps.lastIndex)

        if (distToFinal <= ARRIVAL_M && startIdx >= (steps.lastIndex - 1).coerceAtLeast(0)) {
            return GuidanceState(
                stepIndex = steps.lastIndex,
                icon = ClusterIcon.DESTINATION,
                metersToTurn = distToFinal,
                instruction = "Arrived at $destLabel",
                nextInstruction = null,
                nextIcon = null,
                remainingMeters = distToFinal,
                remainingSeconds = 0,
                offRoute = false,
                arrived = true,
            )
        }

        // Progress is monotonic. A nearby later leg alone is not proof that the
        // rider has reached it: parallel roads, flyovers and overlapping route
        // geometry can all be laterally close while still being on the current leg.
        var bestIdx = startIdx
        var bestDist = distanceToStepMeters(pos, steps[startIdx])

        // Recover at most one step per GPS fix, and only when the next leg is
        // genuinely close. At riding speed, require the GPS course to agree with
        // that leg so a parallel carriageway cannot steal the active instruction.
        if (bestDist > OFF_ROUTE_M && startIdx < steps.lastIndex) {
            val candidateIdx = startIdx + 1
            val candidate = steps[candidateIdx]
            val candidateDist = distanceToStepMeters(pos, candidate)
            val candidateBearing = nearestSegmentBearing(pos, candidate)
            val headingMatches = speedKmh < 8 || bearingDeg == null || candidateBearing == null ||
                angularDifference(bearingDeg, candidateBearing) <= 55f
            if (candidateDist <= 18.0 && candidateDist < bestDist - 12.0 && headingMatches) {
                bestIdx = candidateIdx
                bestDist = candidateDist
            }
        }

        // Advance to the next leg only once the turn has actually been made: the rider is
        // at/past the end of this leg AND on the next leg's line AND (when the GPS course is
        // trustworthy) travelling along it. Being merely near the corner is not enough, so the
        // turn icon stays up until the turn is done, instead of flipping to the following
        // instruction while the rider is still approaching the corner (e.g. under a flyover
        // where GPS wanders).
        while (bestIdx < steps.lastIndex) {
            val nextStep = steps[bestIdx + 1]
            val nextDist = distanceToStepMeters(pos, nextStep)
            val remHere = remainingInStepMeters(pos, steps[bestIdx], bearingDeg.takeIf { speedKmh >= 8 })
            val nextBearing = nearestSegmentBearing(pos, nextStep)
            val courseKnown = speedKmh >= 8 && bearingDeg != null && nextBearing != null
            val turnMade = if (courseKnown) {
                nextDist <= TURN_DONE_NEXT_LEG_M && remHere <= TURN_DONE_REMAINING_M &&
                    angularDifference(bearingDeg!!, nextBearing!!) <= 55f
            } else {
                // No reliable course (stopped / slow): require being right on the corner.
                nextDist <= TURN_DONE_SLOW_M && remHere <= TURN_DONE_SLOW_M
            }
            // Safety net for a stale GPS course: clearly off the old leg and right on the next one.
            // Do not let this geometric fallback override a course that points almost
            // directly against the next leg; that is evidence the rider has not turned.
            // A moderately stale course can still be recovered when the position is
            // unambiguously on the next leg.
            val clearlyOnNextLeg = nextDist <= TURN_DONE_SLOW_M &&
                distanceToStepMeters(pos, steps[bestIdx]) > 25.0 &&
                (!courseKnown || angularDifference(bearingDeg!!, nextBearing!!) < 120f)
            if (turnMade || clearlyOnNextLeg) {
                bestIdx++
                bestDist = nextDist
            } else {
                break
            }
        }

        val currentStep = steps[bestIdx]
        val distLeftInStep = remainingInStepMeters(pos, currentStep, bearingDeg.takeIf { speedKmh >= 8 })

        var totalRemM = distLeftInStep
        var totalRemSec = if (currentStep.distanceMeters > 0) {
            (currentStep.durationSeconds * (distLeftInStep / currentStep.distanceMeters).coerceIn(0.0, 1.2)).toInt()
        } else {
            0
        }
        for (i in (bestIdx + 1)..steps.lastIndex) {
            totalRemM += steps[i].distanceMeters.toDouble()
            totalRemSec += steps[i].durationSeconds
        }

        val upcoming = steps.getOrNull(bestIdx + 1)
        val thenStep = steps.getOrNull(bestIdx + 2)

        val bannerIcon: ClusterIcon
        val bannerInstruction: String
        val rawNextInst: String?
        val rawNextIcon: ClusterIcon?

        if (upcoming != null) {
            val maneuverIcon = iconForStep(
                step = upcoming,
                leftHandTraffic = leftHandTraffic,
                incomingStep = currentStep,
            )
            // Keep the rider oriented on the current road until the next maneuver
            // is within 150 m. Do not show or announce a distant turn as immediate.
            val showTurnNow = distLeftInStep <= TURN_PREVIEW_METERS
            bannerIcon = if (showTurnNow) maneuverIcon else ClusterIcon.STRAIGHT
            bannerInstruction = if (showTurnNow) {
                upcoming.instruction.ifBlank { maneuverIcon.label }
            } else {
                "Continue straight"
            }
            rawNextIcon = if (showTurnNow) thenStep?.let {
                iconForStep(it, leftHandTraffic, upcoming)
            } else null
            rawNextInst = if (showTurnNow) thenStep?.instruction?.takeIf { it.isNotBlank() } else null
        } else {
            val rawLast = currentStep.instruction.ifBlank { "Arrive at $destLabel" }
            val lastIcon = mapManeuverToIcon(currentStep.maneuver, rawLast, leftHandTraffic)
            bannerIcon = if (lastIcon == ClusterIcon.STRAIGHT && distLeftInStep < 250.0) ClusterIcon.DESTINATION else lastIcon
            bannerInstruction = rawLast
            rawNextIcon = ClusterIcon.DESTINATION
            rawNextInst = "Destination: $destLabel"
        }

        val suppressNext = sameInstruction(bannerInstruction, rawNextInst)
        val nextBannerInst = if (suppressNext) null else rawNextInst
        val nextBannerIcon = if (suppressNext) null else rawNextIcon

        return GuidanceState(
            stepIndex = bestIdx,
            icon = bannerIcon,
            metersToTurn = distLeftInStep,
            instruction = bannerInstruction,
            nextInstruction = nextBannerInst,
            nextIcon = nextBannerIcon,
            nextMetersToTurn = if (upcoming != null && nextBannerInst != null) distLeftInStep + upcoming.distanceMeters.toDouble() else null,
            remainingMeters = totalRemM,
            remainingSeconds = totalRemSec.coerceAtLeast(if (distToFinal <= ARRIVAL_M) 0 else 15),
            offRoute = bestDist > OFF_ROUTE_M,
            arrived = false,
            voiceInstruction = upcoming?.let {
                it.instruction.ifBlank { iconForStep(it, leftHandTraffic, currentStep).label }
            } ?: bannerInstruction,
            voiceManeuver = upcoming?.maneuver.orEmpty(),
        )
    }

    private fun sameInstruction(a: String, b: String?): Boolean {
        if (b.isNullOrBlank()) return true
        val normA = a.replace(Regex("""\s+"""), " ").trim()
        val normB = b.replace(Regex("""\s+"""), " ").trim()
        return normA.equals(normB, ignoreCase = true)
    }

    private fun iconForStep(
        step: RouteStep,
        leftHandTraffic: Boolean,
        incomingStep: RouteStep? = null,
    ): ClusterIcon {
        val maneuver = step.maneuver.trim().uppercase()
        if (maneuver == "ROUNDABOUT_LEFT" || maneuver == "ROUNDABOUT_RIGHT") {
            return roundaboutIcon(step, incomingStep, leftHandTraffic)
        }
        return mapManeuverToIcon(step.maneuver, step.instruction, leftHandTraffic)
    }

    /**
     * Icon for a roundabout step. The angle travelled round the ring comes
     * from the route geometry when it can be read; otherwise from the exit
     * number in the instruction ("take the 2nd exit"), as a typical four-way
     * roundabout. Only when neither is available is the exit-less icon used.
     */
    private fun roundaboutIcon(step: RouteStep, incomingStep: RouteStep?, leftHandTraffic: Boolean): ClusterIcon {
        val ordinal = step.roundaboutExitOrdinal ?: NavText.roundaboutExitNumber(step.instruction)
        val geometric = roundaboutTravelAngle(step, incomingStep, leftHandTraffic)
        val plausible = geometric != null && (ordinal == null || ordinalFits(ordinal, geometric))
        return when {
            plausible -> ClusterIcon.roundabout(geometric!!, leftHandTraffic)
            ordinal != null -> NavText.roundaboutByExit(ordinal, leftHandTraffic)
            else -> ClusterIcon.ENTER_ROUNDABOUT
        }
    }

    /**
     * Sanity check of a geometric angle against the exit number. Exit 1 cannot
     * be most of the way round, and exit 3 cannot be a sliver off the entry.
     * A result outside this means the geometry was misread, not an odd roundabout.
     */
    private fun ordinalFits(ordinal: Int, arcDeg: Float): Boolean {
        val lo = (ordinal - 1) * 35f
        val hi = ordinal * 110f + 90f
        return arcDeg in lo..hi
    }

    /**
     * Angle travelled round a roundabout, in degrees clockwise on left-hand
     * traffic (counter-clockwise on right-hand), measured from the entry.
     *
     * Entering at 6 o'clock heading up: a left exit is 90 degrees round, straight
     * on 180, a right exit 270 and a U-turn nearly 360. So the angle is 180 plus
     * the signed turn between the road in and the road out (left negative) for
     * clockwise traffic, and 180 minus it for counter-clockwise.
     */
    private fun roundaboutTravelAngle(
        roundaboutStep: RouteStep,
        incomingStep: RouteStep?,
        leftHandTraffic: Boolean,
    ): Float? {
        val ring = stepPolyline(roundaboutStep)
        val entry = incomingStep?.let { headingAtEnd(stepPolyline(it)) }
            ?: headingAtStart(ring)
            ?: return null
        val exit = exitHeading(ring) ?: return null
        val turn = signedDelta(entry, exit)
        val arc = if (leftHandTraffic) 180.0 + turn else 180.0 - turn
        return arc.coerceIn(25.0, 345.0).toFloat()
    }

    /**
     * Heading of the road leaving the roundabout, read from the step's own
     * polyline. Round the ring the vertices are close together; the exit road
     * starts at the first long segment after the ring, which is not on the
     * circle. A polyline with no such segment is read at its end.
     */
    private fun exitHeading(points: List<LatLngPoint>): Double? {
        if (points.size < 2) return null
        var travelled = 0.0
        for (i in 1 until points.size) {
            val len = haversineMeters(points[i - 1], points[i])
            if (len >= RING_EXIT_SEGMENT_M && (travelled >= RING_MIN_M || i == 1 || i == points.lastIndex)) {
                return bearingDegrees(points[i - 1], points[i]).toDouble()
            }
            travelled += len
        }
        return headingAtEnd(points)
    }

    /** Heading over roughly the last [HEADING_WINDOW_M] metres of a polyline. */
    private fun headingAtEnd(points: List<LatLngPoint>): Double? {
        if (points.size < 2) return null
        val last = points.last()
        var j = points.lastIndex - 1
        while (j > 0 && haversineMeters(points[j], last) < HEADING_WINDOW_M) j--
        return bearingDegrees(points[j], last).toDouble()
    }

    /** Heading over roughly the first [HEADING_WINDOW_M] metres of a polyline. */
    private fun headingAtStart(points: List<LatLngPoint>): Double? {
        if (points.size < 2) return null
        val first = points.first()
        var j = 1
        while (j < points.lastIndex && haversineMeters(first, points[j]) < HEADING_WINDOW_M) j++
        return bearingDegrees(first, points[j]).toDouble()
    }

    /** Signed turn from one compass bearing to another: right positive, in (-180, 180]. */
    private fun signedDelta(from: Double, to: Double): Double {
        val d = ((to - from) % 360.0 + 360.0) % 360.0
        return if (d > 180.0) d - 360.0 else d
    }

    fun mapManeuverToIcon(maneuver: String, instruction: String, leftHandTraffic: Boolean = true): ClusterIcon {
        val m = maneuver.trim().uppercase()
        return when (m) {
            "TURN_LEFT" -> ClusterIcon.TURN_LEFT
            "TURN_SHARP_LEFT" -> ClusterIcon.SHARP_LEFT
            "TURN_SLIGHT_LEFT" -> ClusterIcon.SLIGHT_LEFT
            "TURN_RIGHT" -> ClusterIcon.TURN_RIGHT
            "TURN_SHARP_RIGHT" -> ClusterIcon.SHARP_RIGHT
            "TURN_SLIGHT_RIGHT" -> ClusterIcon.SLIGHT_RIGHT
            "UTURN_LEFT" -> if (leftHandTraffic) ClusterIcon.U_TURN else ClusterIcon.U_TURN_RHT
            "UTURN_RIGHT" -> if (leftHandTraffic) ClusterIcon.U_TURN_RHT else ClusterIcon.U_TURN
            "RAMP_LEFT" -> ClusterIcon.OFF_RAMP_LEFT
            "RAMP_RIGHT" -> ClusterIcon.OFF_RAMP_RIGHT
            "FORK_LEFT" -> ClusterIcon.KEEP_LEFT
            "FORK_RIGHT" -> ClusterIcon.KEEP_RIGHT
            "MERGE" -> NavText.maneuverFromText(instruction, leftHandTraffic) ?: ClusterIcon.CONTINUE_STRAIGHT
            "ROUNDABOUT_LEFT", "ROUNDABOUT_RIGHT" ->
                NavText.roundaboutExitNumber(instruction)?.let { NavText.roundaboutByExit(it, leftHandTraffic) }
                    ?: ClusterIcon.ENTER_ROUNDABOUT
            "FERRY", "FERRY_TRAIN" -> ClusterIcon.FERRY
            "STRAIGHT", "DEPART", "NAME_CHANGE", "MANEUVER_UNSPECIFIED", "" ->
                NavText.maneuverFromText(instruction, leftHandTraffic) ?: ClusterIcon.STRAIGHT
            else -> NavText.maneuverFromText(instruction, leftHandTraffic) ?: ClusterIcon.STRAIGHT
        }
    }

    private fun stepPolyline(step: RouteStep): List<LatLngPoint> =
        if (step.points.size >= 2) step.points else listOf(step.start, step.end)

    private fun nearestSegmentBearing(pos: LatLngPoint, step: RouteStep): Float? {
        val pts = stepPolyline(step)
        if (pts.size < 2) return null
        var bestDistance = Double.MAX_VALUE
        var bestBearing: Float? = null
        for (i in 0 until pts.lastIndex) {
            val distance = distanceToSegmentMeters(pos, pts[i], pts[i + 1])
            if (distance < bestDistance) {
                bestDistance = distance
                bestBearing = bearingDegrees(pts[i], pts[i + 1])
            }
        }
        return bestBearing
    }

    private fun angularDifference(a: Float, b: Float): Float =
        abs(((a - b + 540f) % 360f) - 180f)

    private fun distanceToStepMeters(pos: LatLngPoint, step: RouteStep): Double {
        val pts = stepPolyline(step)
        var minD = Double.MAX_VALUE
        for (i in 0 until pts.lastIndex) {
            val d = distanceToSegmentMeters(pos, pts[i], pts[i + 1])
            if (d < minD) minD = d
        }
        return minD
    }

    private fun remainingInStepMeters(
        pos: LatLngPoint,
        step: RouteStep,
        travelBearingDeg: Float? = null,
    ): Double {
        val pts = stepPolyline(step)
        var bestSeg = 0
        var bestProj = pts[0]
        var bestScore = Double.MAX_VALUE
        for (i in 0 until pts.lastIndex) {
            val (lateralDistance, proj) = projectOnSegment(pos, pts[i], pts[i + 1])
            // At a self-crossing or overlapping segment, several projections can
            // be equally close. Prefer the segment matching the actual GPS course
            // while moving; never let compass-only heading influence countdown.
            val headingPenalty = travelBearingDeg?.let { course ->
                angularDifference(course, bearingDegrees(pts[i], pts[i + 1])).toDouble() * 0.35
            } ?: 0.0
            val score = lateralDistance + headingPenalty
            if (score < bestScore) {
                bestScore = score
                bestSeg = i
                bestProj = proj
            }
        }
        var sum = haversineMeters(bestProj, pts[bestSeg + 1])
        for (i in (bestSeg + 1) until pts.lastIndex) {
            sum += haversineMeters(pts[i], pts[i + 1])
        }
        return sum.coerceAtLeast(0.0)
    }

    private fun projectOnSegment(p: LatLngPoint, a: LatLngPoint, b: LatLngPoint): Pair<Double, LatLngPoint> {
        val latScale = 111_320.0
        val lonScale = 111_320.0 * cos((a.latitude + b.latitude) * 0.5 * PI / 180.0)
        val ax = (a.longitude - p.longitude) * lonScale
        val ay = (a.latitude - p.latitude) * latScale
        val bx = (b.longitude - p.longitude) * lonScale
        val by = (b.latitude - p.latitude) * latScale
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq <= 1e-6) 0.0 else (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0)
        val proj = LatLngPoint(
            a.latitude + (b.latitude - a.latitude) * t,
            a.longitude + (b.longitude - a.longitude) * t,
        )
        return haversineMeters(p, proj) to proj
    }

    fun distanceToSegmentMeters(p: LatLngPoint, a: LatLngPoint, b: LatLngPoint): Double =
        projectOnSegment(p, a, b).first

    /**
     * Keep the last road-locked marker briefly through moderate GPS degradation.
     * Accurate fixes and large displacements must never be hidden by this grace period.
     */
    fun shouldRetainLastSnappedPosition(
        rawPosition: LatLngPoint,
        lastSnappedPosition: LatLngPoint,
        snapAgeMs: Long,
        accuracyMeters: Float,
        speedMetersPerSecond: Float,
    ): Boolean {
        if (snapAgeMs !in 0L..4_000L) return false
        if (accuracyMeters <= 18f || accuracyMeters > 45f) return false
        val plausibleDisplacement = maxOf(
            24.0,
            accuracyMeters.toDouble() * 0.75 +
                speedMetersPerSecond.coerceAtLeast(0f).toDouble() * (snapAgeMs / 1_000.0),
        )
        return haversineMeters(rawPosition, lastSnappedPosition) <= plausibleDisplacement
    }

    /**
     * Snaps a raw GPS fix onto the nearest road segment of [points] when within
     * [maxSnapMeters], returning the road-locked coordinate and forward road bearing.
     */
    fun snapToRoute(
        pos: LatLngPoint,
        points: List<LatLngPoint>,
        maxSnapMeters: Double = OFF_ROUTE_M,
        previousSegmentIndex: Int? = null,
        travelBearingDeg: Float? = null,
        backwardSegmentWindow: Int = 3,
        forwardSegmentWindow: Int = 30,
    ): SnappedRoutePoint? {
        if (points.size < 2) return null
        // When tracking is established, search only around the previous match.
        // This prevents a crossing road or parallel carriageway elsewhere on the
        // route from stealing the puck because it is fractionally closer.
        val start = previousSegmentIndex?.let {
            (it - backwardSegmentWindow.coerceAtLeast(0)).coerceIn(0, points.lastIndex - 1)
        } ?: 0
        val end = previousSegmentIndex?.let {
            (it + forwardSegmentWindow.coerceAtLeast(0)).coerceIn(start, points.lastIndex - 1)
        } ?: (points.lastIndex - 1)

        var bestScore = Double.MAX_VALUE
        var bestDist = Double.MAX_VALUE
        var bestProj = points[0]
        var bestSeg = 0
        for (i in start..end) {
            val (d, proj) = projectOnSegment(pos, points[i], points[i + 1])
            val headingPenalty = travelBearingDeg?.let { course ->
                angularDifference(course, bearingDegrees(points[i], points[i + 1])).toDouble() * 0.12
            } ?: 0.0
            val continuityPenalty = previousSegmentIndex?.let { previous ->
                // Small tie-breaker only: geometry distance remains dominant.
                abs(i - previous).toDouble() * 0.08
            } ?: 0.0
            val score = d + headingPenalty + continuityPenalty
            if (score < bestScore) {
                bestScore = score
                bestDist = d
                bestProj = proj
                bestSeg = i
            }
        }
        if (bestDist > maxSnapMeters) return null
        val bearing = bearingDegrees(points[bestSeg], points[bestSeg + 1])
        return SnappedRoutePoint(
            point = bestProj,
            bearingDeg = bearing,
            distanceFromRouteMeters = bestDist,
            segmentIndex = bestSeg,
        )
    }

    /** Forward compass bearing in degrees [0, 360) from [a] toward [b]. */
    fun bearingDegrees(a: LatLngPoint, b: LatLngPoint): Float {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        val deg = Math.toDegrees(atan2(y, x))
        return (((deg % 360.0) + 360.0) % 360.0).toFloat()
    }

    fun formatDuration(seconds: Int): String {
        val totalMins = ((seconds + 59) / 60).coerceAtLeast(1)
        if (totalMins < 60) return "$totalMins min"
        val hrs = totalMins / 60
        val rem = totalMins % 60
        return if (rem == 0) "${hrs}h" else "${hrs}h ${rem}m"
    }

    fun haversineMeters(a: LatLngPoint, b: LatLngPoint): Double {
        val dLat = (b.latitude - a.latitude) * PI / 180.0
        val dLon = (b.longitude - a.longitude) * PI / 180.0
        val lat1 = a.latitude * PI / 180.0
        val lat2 = b.latitude * PI / 180.0
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        return 2.0 * EARTH_RADIUS_M * atan2(sqrt(h), sqrt((1.0 - h).coerceAtLeast(0.0)))
    }
}
