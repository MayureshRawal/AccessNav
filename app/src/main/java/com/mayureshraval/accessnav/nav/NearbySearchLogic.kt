package com.mayureshraval.accessnav.nav

import java.util.Locale
import kotlin.math.abs

/**
 * Pure-Kotlin helpers for nearby place ranking and flexible POI regex building
 * (so "dmart" matches "DMart", "D-Mart", "D Mart", etc. around the rider).
 */
object NearbySearchLogic {

    /**
     * Escapes special regex chars and builds a case-insensitive Overpass QL pattern
     * that flexibly matches optional spaces/hyphens inside compact brand queries
     * like "dmart" ("D-Mart", "D Mart", "DMart Ready").
     */
    private fun escapePosixRegexChar(c: Char): String =
        if (c in ".+*?^$()[]{}|\\/") "\\$c" else c.toString()

    fun buildOsmNameRegex(query: String): String {
        val clean = query.trim().replace(Regex("""\s+"""), " ")
        if (clean.isEmpty()) return ""
        val alnumOnly = clean.filter { it.isLetterOrDigit() }
        if (!clean.contains(' ') && alnumOnly.length in 3..10 && alnumOnly.length == clean.length) {
            return clean.toCharArray().joinToString("[\\s\\-]?") { escapePosixRegexChar(it) }
        }
        return clean.split(' ')
            .filter { it.isNotBlank() }
            .joinToString(".*") { token ->
                buildString {
                    for (c in token) append(escapePosixRegexChar(c))
                }
            }
    }

    /** Haversine distance in integer metres for nearby place ranking. */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int =
        RouteNavigator.haversineMeters(
            RouteNavigator.LatLngPoint(lat1, lon1),
            RouteNavigator.LatLngPoint(lat2, lon2),
        ).toInt()

    data class RankedItem<T>(
        val title: String,
        val subtitle: String,
        val lat: Double?,
        val lng: Double?,
        val distanceMeters: Int?,
        val payload: T,
    )

    /** Match the place name itself before considering distance or an address match. */
    fun isExactName(query: String, title: String): Boolean {
        val name = compactAlphaNum(query)
        return name.isNotEmpty() && name == compactAlphaNum(title.substringBefore(','))
    }

    /**
     * Merges nearby POI hits cleanly, deduplicating both within `primary` and across
     * `primary`/`secondary` (same place title or overlapping same-brand complex within 380 m
     * unless distinguished by qualifiers like "Ready", "Block A/B", "Security", "Studio"), and
     * sorts exact place names first, then by distance.
     */
    fun <T> mergeAndSortClosestFirst(
        primary: List<RankedItem<T>>,
        secondary: List<RankedItem<T>>,
        query: String = "",
    ): List<RankedItem<T>> {
        val qBrand = compactAlphaNum(query).takeIf { it.length >= 3 }
        val sortedPool = (primary + secondary).sortedWith(
            compareBy<RankedItem<T>> { query.trim().none(Char::isWhitespace) || !isExactName(query, it.title) }
                .thenBy { if (it.lat != null && it.lng != null) 0 else 1 }
                .thenBy {
                    val comp = compactAlphaNum(it.title)
                    if (qBrand != null && comp.startsWith(qBrand)) 0 else 1
                }
                .thenBy { it.distanceMeters ?: Int.MAX_VALUE }
                .thenBy { it.title.lowercase(Locale.US) },
        )
        val out = ArrayList<RankedItem<T>>(sortedPool.size)
        for (cand in sortedPool) {
            val dup = out.any { existing -> isSamePlace(existing, cand, qBrand) }
            if (!dup) out += cand
        }
        return out.sortedWith(
            compareBy<RankedItem<T>> { query.trim().none(Char::isWhitespace) || !isExactName(query, it.title) }
                .thenBy { it.distanceMeters ?: Int.MAX_VALUE }
                .thenBy { it.title.lowercase(Locale.US) },
        )
    }

    /** Score used by both Google Routes and OSRM sorting: penalizes unnecessary distance detours (+1s per 10m). */
    fun routeDirectnessScore(durationSeconds: Int, distanceMeters: Int): Int =
        durationSeconds + (distanceMeters / 10)

    private fun compactAlphaNum(raw: String): String =
        raw.lowercase(Locale.US).replace(Regex("""[^a-z0-9]"""), "")

    private val QUALIFIER_PREFIXES = setOf("block", "wing", "sector", "phase", "gate", "tower", "building")
    private val DISTINCT_SITE_TYPES = setOf("ready", "studio", "security", "express", "mini", "depot", "warehouse", "annex", "annexe")

    private fun extractDistinctQualifiers(raw: String): Set<String> {
        val tokens = raw.lowercase(Locale.US)
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.isNotBlank() }
        val out = LinkedHashSet<String>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            if (t in QUALIFIER_PREFIXES && i + 1 < tokens.size) {
                out += "$t:${tokens[i + 1]}"
                i += 2
                continue
            }
            if (t in DISTINCT_SITE_TYPES) {
                out += t
            }
            i++
        }
        return out
    }

    private fun isSamePlace(a: RankedItem<*>, b: RankedItem<*>, qBrand: String?): Boolean {
        val na = compactAlphaNum(a.title)
        val nb = compactAlphaNum(b.title)
        if (na.isBlank() || nb.isBlank()) return false

        val coordDist = if (a.lat != null && a.lng != null && b.lat != null && b.lng != null) {
            distanceMeters(a.lat, a.lng, b.lat, b.lng)
        } else {
            null
        }
        val userDistGap = if (a.distanceMeters != null && b.distanceMeters != null) {
            abs(a.distanceMeters - b.distanceMeters)
        } else {
            null
        }

        val qualA = extractDistinctQualifiers(a.title)
        val qualB = extractDistinctQualifiers(b.title)
        if ((qualA.isNotEmpty() || qualB.isNotEmpty()) && qualA != qualB) {
            return false
        }

        // Exact normalized title match ("TCS Olympus Block-A" x2, or "D Mart" vs "DMart")
        if (na == nb) {
            if (coordDist == null || coordDist <= 500) return true
        }

        // Physical coordinate overlap (< 125m) without conflicting qualifiers -> same spot
        if (coordDist != null && coordDist <= 125) return true

        val withinCluster = when {
            coordDist != null -> coordDist <= 380
            userDistGap != null -> userDistGap <= 200
            else -> false
        }
        if (!withinCluster) return false

        // Same-brand complex within ~380m (e.g. "DMart - Kavesar", "Vijay Garden (DMart)", "D Mart Thane West")
        if (qBrand != null && na.contains(qBrand) && nb.contains(qBrand)) {
            return true
        }
        return false
    }
}

enum class HelpPlace(val title: String, val filter: String, val searchQuery: String, val icon: String, val pinColor: String, val pinPath: String) {
    GARAGE("Garages", """["shop"~"^(car_repair|motorcycle_repair|motorcycle|tyres)$"]""", "motorcycle repair garage", "⚒", "#a25712", "M4 20l9-9m-1-5a5 5 0 0 0 6 6l3-3-4 .5-2-2 .5-4Z M3 19l2 2"),
    HOSPITAL("Hospitals", """["amenity"="hospital"]""", "hospital", "✚", "#bc3545", "M9 3h6v6h6v6h-6v6H9v-6H3V9h6Z"),
    TOILET("Toilets", """["amenity"="toilets"]""", "public toilet", "🚻", "#2459a5", "M5 3h1m12 0h1M2 11l2-5h4l2 5M4 10v11m4-11v11M13 15l3-9h4l3 9h-10m4 0v6m2-6v6"),
    FOOD("Restaurants", """["amenity"="restaurant"]""", "restaurant", "🍴", "#aa4b23", "M4 3v7a3 3 0 0 0 6 0V3M7 3v18M17 21V3c-3 2-4 6-4 10h4"),
    PHARMACY("Pharmacies", """["amenity"="pharmacy"]""", "pharmacy", "💊", "#1b8066", "M5 13l8-8a4.3 4.3 0 0 1 6 6l-8 8a4.3 4.3 0 0 1-6-6ZM9 9l6 6"),
    PETROL("Petrol pumps", """["amenity"="fuel"]""", "petrol station", "⛽", "#6b46aa", "M4 21V4h10v17M3 21h12M6 7h6v5H6ZM14 14h2l2 5h2V9l-3-3");

    fun <T> find(search: (Int) -> List<T>): Pair<Int, List<T>> {
        for (km in 5..30 step 5) {
            val results = search(km)
            if (results.isNotEmpty()) return km to results
        }
        return 30 to emptyList()
    }
}
