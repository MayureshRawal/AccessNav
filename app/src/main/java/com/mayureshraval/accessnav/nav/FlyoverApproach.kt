package com.mayureshraval.accessnav.nav

/** Approaches to elevated roads on the selected route, measured along the route. */
internal object FlyoverApproach {
    const val WARNING_METRES = 1_000.0

    data class Hit(val key: String, val metres: Double, val name: String, val side: String? = null) {
        fun notice(): String {
            val spokenDistance = if (metres >= 950) "one kilometer" else VoiceGuidance.formatSpokenDistance(metres)
            return side?.let { "$it to take the ${name.lowercase(java.util.Locale.ROOT)} in $spokenDistance" }
                ?: "$name in $spokenDistance"
        }
    }

    private val flyover = Regex("""\b(?:fly[ -]?over|viaduct|overpass|elevated road)\b""", RegexOption.IGNORE_CASE)
    private val serviceRoad = Regex("""\b(?:service|frontage) road\b|\bservice rd\b""", RegexOption.IGNORE_CASE)
    private val incidental = Regex("""\b(?:under|beneath|below|past|towards?)\b|\bpass by\b""", RegexOption.IGNORE_CASE)

    fun namedAhead(steps: List<RouteNavigator.RouteStep>, guidance: RouteNavigator.GuidanceState): Hit? {
        var metres = guidance.metersToTurn
        if (!metres.isFinite() || metres < 0) return null
        for (index in guidance.stepIndex + 1..steps.lastIndex) {
            if (metres > WARNING_METRES) break
            val instruction = steps[index].instruction
            val match = flyover.find(instruction)
            if (match != null && !serviceRoad.containsMatchIn(instruction) &&
                !incidental.containsMatchIn(instruction.substring(0, match.range.first))
            ) {
                return Hit("step:$index", metres, "Flyover", VoiceGuidance.laneAdvice(instruction, steps[index].maneuver)?.side)
            }
            metres += steps[index].distanceMeters.coerceAtLeast(0)
        }
        return null
    }

    /**
     * Build 3D viaduct deck polylines directly from Google Routes API steps whose
     * instructions or road names refer to a flyover, overpass, viaduct, or elevated road.
     * Works immediately with zero extra API calls even when Overpass is unreachable.
     */
    fun decksFromSteps(steps: List<RouteNavigator.RouteStep>): List<RoadLevelOverlay.BridgeDeck> {
        val decks = ArrayList<RoadLevelOverlay.BridgeDeck>()
        for (step in steps) {
            if (step.points.size < 2) continue
            val instruction = step.instruction
            val match = flyover.find(instruction) ?: continue
            if (serviceRoad.containsMatchIn(instruction)) continue
            if (incidental.containsMatchIn(instruction.substring(0, match.range.first))) continue
            val pts = step.points.map { RoadLevelOverlay.Point(it.latitude, it.longitude) }
            decks += RoadLevelOverlay.BridgeDeck(pts, layer = 1, onRoute = true)
        }
        return decks
    }

    fun cumulativeDistances(points: List<RoadLevelOverlay.Point>): DoubleArray = DoubleArray(points.size).also {
        for (i in 1 until points.size) it[i] = it[i - 1] + distance(points[i - 1], points[i])
    }

    fun mappedAhead(
        spans: List<RoadLevelOverlay.Span>, points: List<RoadLevelOverlay.Point>, cumulative: DoubleArray,
        segment: Int, position: RoadLevelOverlay.Point,
    ): Hit? {
        val end = points.getOrNull(segment + 1) ?: return null
        val at = cumulative.getOrNull(segment + 1)?.minus(distance(position, end)) ?: return null
        return spans.asSequence()
            .filter { it.kind == "bridge" && it.start > segment }
            .mapNotNull { span ->
                val start = cumulative.getOrNull(span.start) ?: return@mapNotNull null
                val finish = cumulative.getOrNull(span.end + 1) ?: return@mapNotNull null
                val metres = start - at
                // Short tagged crossings are common on culverts. Reserve the
                // early warning for a meaningful elevated stretch.
                if (finish - start < 55 || metres !in 0.0..WARNING_METRES) null
                else Hit("bridge:${span.start}", metres, "Elevated road")
            }.minByOrNull { it.metres }
    }

    private fun distance(a: RoadLevelOverlay.Point, b: RoadLevelOverlay.Point): Double =
        RouteNavigator.haversineMeters(RouteNavigator.LatLngPoint(a.lat, a.lng), RouteNavigator.LatLngPoint(b.lat, b.lng))

    class Notices {
        private val keys = mutableSetOf<String>()
        private val warned = mutableListOf<Pair<String, Double>>()

        fun reset() {
            keys.clear()
            warned.clear()
        }

        fun take(hit: Hit, remaining: Double): String? {
            if (!keys.add(hit.key)) return null
            val afterEntry = remaining - hit.metres
            val source = hit.key.substringBefore(':')
            // Route directions and map tags can describe the same structure.
            if (warned.any { (other, position) -> other != source && kotlin.math.abs(afterEntry - position) < 110 }) {
                return null
            }
            warned += source to afterEntry
            return hit.notice()
        }
    }
}
