package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.protocol.ClusterIcon
import kotlin.math.PI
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
    )

    data class SnappedRoutePoint(
        val point: LatLngPoint,
        val bearingDeg: Float,
        val distanceFromRouteMeters: Double,
        val segmentIndex: Int,
    )

    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val STEP_ADVANCE_M = 28.0
    private const val OFF_ROUTE_M = 38.0
    private const val ARRIVAL_M = 30.0
    private const val TURN_PREVIEW_METERS = 350.0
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

        // Keep route progress ordered: nearby parallel roads and side streets must not
        // steal the active step and announce a turn hundreds of metres early.
        var bestIdx = startIdx
        var bestDist = distanceToStepMeters(pos, steps[startIdx])
        // Recover from a genuine GPS jump only when the active leg is clearly behind us.
        if (bestDist > OFF_ROUTE_M) {
            for (i in (startIdx + 1)..steps.lastIndex) {
                val d = distanceToStepMeters(pos, steps[i])
                if (d < bestDist - OFF_ROUTE_M) {
                    bestDist = d
                    bestIdx = i
                }
            }
        }

        // Advance promptly once near corner end or already onto the next step polyline.
        while (bestIdx < steps.lastIndex) {
            val nearEnd = haversineMeters(pos, steps[bestIdx].end) <= STEP_ADVANCE_M
            val nextDist = distanceToStepMeters(pos, steps[bestIdx + 1])
            val remHere = remainingInStepMeters(pos, steps[bestIdx])
            if (nearEnd || (nextDist <= 18.0 && remHere <= 32.0)) {
                bestIdx++
                bestDist = nextDist
            } else {
                break
            }
        }

        val currentStep = steps[bestIdx]
        val distLeftInStep = remainingInStepMeters(pos, currentStep)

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
            val maneuverIcon = iconForStep(upcoming, leftHandTraffic)
            // Keep the rider oriented on the current road until the next maneuver
            // is within 350 m. Do not show or announce a distant turn as immediate.
            val showTurnNow = maneuverIcon in ROUNDABOUT_ICONS || distLeftInStep <= TURN_PREVIEW_METERS
            bannerIcon = if (showTurnNow) maneuverIcon else ClusterIcon.STRAIGHT
            bannerInstruction = if (showTurnNow) {
                upcoming.instruction.ifBlank { maneuverIcon.label }
            } else {
                "Continue straight"
            }
            rawNextIcon = if (showTurnNow) thenStep?.let { iconForStep(it, leftHandTraffic) } else null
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
        )
    }

    private fun sameInstruction(a: String, b: String?): Boolean {
        if (b.isNullOrBlank()) return true
        val normA = a.replace(Regex("""\s+"""), " ").trim()
        val normB = b.replace(Regex("""\s+"""), " ").trim()
        return normA.equals(normB, ignoreCase = true)
    }

    private fun iconForStep(step: RouteStep, leftHandTraffic: Boolean): ClusterIcon {
        val maneuver = step.maneuver.trim().uppercase()
        if (maneuver == "ROUNDABOUT_LEFT" || maneuver == "ROUNDABOUT_RIGHT") {
            roundaboutIconFromGeometry(step, leftHandTraffic)?.let { return it }
        }
        return mapManeuverToIcon(step.maneuver, step.instruction, leftHandTraffic)
    }

    /**
     * Uses the route polyline's actual change in travel bearing through a
     * roundabout. Exit numbers alone are unreliable on non-standard layouts.
     * The angle is bucketed into the same 45-degree variants drawn by TurnArt.
     */
    private fun roundaboutIconFromGeometry(step: RouteStep, leftHandTraffic: Boolean): ClusterIcon? {
        val pts = stepPolyline(step)
        if (pts.size < 3) return null
        val first = (0 until pts.lastIndex).firstOrNull {
            haversineMeters(pts[it], pts[it + 1]) >= 2.0
        } ?: return null
        val last = (pts.lastIndex - 1 downTo 0).firstOrNull {
            haversineMeters(pts[it], pts[it + 1]) >= 2.0
        } ?: return null
        val entryBearing = bearingDegrees(pts[first], pts[first + 1])
        val exitBearing = bearingDegrees(pts[last], pts[last + 1])
        val signed = ((exitBearing - entryBearing + 540f) % 360f) - 180f
        val travelled = if (leftHandTraffic) {
            if (signed < 0f) signed + 360f else signed
        } else {
            if (signed > 0f) 360f - signed else -signed
        }
        // A tiny delta usually means the polyline omits the circular arc;
        // fall back to the textual exit number in that case.
        if (travelled < 35f) return null
        return ClusterIcon.roundabout(travelled.coerceIn(0f, 359.9f), leftHandTraffic)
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
                NavText.maneuverFromText(instruction, leftHandTraffic) ?: ClusterIcon.ENTER_ROUNDABOUT
            "FERRY", "FERRY_TRAIN" -> ClusterIcon.FERRY
            "STRAIGHT", "DEPART", "NAME_CHANGE", "MANEUVER_UNSPECIFIED", "" ->
                NavText.maneuverFromText(instruction, leftHandTraffic) ?: ClusterIcon.STRAIGHT
            else -> NavText.maneuverFromText(instruction, leftHandTraffic) ?: ClusterIcon.STRAIGHT
        }
    }

    private fun stepPolyline(step: RouteStep): List<LatLngPoint> =
        if (step.points.size >= 2) step.points else listOf(step.start, step.end)

    private fun distanceToStepMeters(pos: LatLngPoint, step: RouteStep): Double {
        val pts = stepPolyline(step)
        var minD = Double.MAX_VALUE
        for (i in 0 until pts.lastIndex) {
            val d = distanceToSegmentMeters(pos, pts[i], pts[i + 1])
            if (d < minD) minD = d
        }
        return minD
    }

    private fun remainingInStepMeters(pos: LatLngPoint, step: RouteStep): Double {
        val pts = stepPolyline(step)
        var bestSeg = 0
        var bestProj = pts[0]
        var bestDist = Double.MAX_VALUE
        for (i in 0 until pts.lastIndex) {
            val (d, proj) = projectOnSegment(pos, pts[i], pts[i + 1])
            if (d < bestDist) {
                bestDist = d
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
     * Snaps a raw GPS fix onto the nearest road segment of [points] when within
     * [maxSnapMeters], returning the road-locked coordinate and forward road bearing.
     */
    fun snapToRoute(
        pos: LatLngPoint,
        points: List<LatLngPoint>,
        maxSnapMeters: Double = OFF_ROUTE_M,
    ): SnappedRoutePoint? {
        if (points.size < 2) return null
        var bestDist = Double.MAX_VALUE
        var bestProj = points[0]
        var bestSeg = 0
        for (i in 0 until points.lastIndex) {
            val (d, proj) = projectOnSegment(pos, points[i], points[i + 1])
            if (d < bestDist) {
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
