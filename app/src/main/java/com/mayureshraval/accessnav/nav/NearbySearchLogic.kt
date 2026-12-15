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

    /**
     * Merges nearby POI hits cleanly, keeping Google Places items when an
     * identical place (< 140 m or same normalized title+sub) already exists, and
     * sorts strictly nearest-first (`distanceMeters` ascending, unknowns last).
     */
    fun <T> mergeAndSortClosestFirst(
        primary: List<RankedItem<T>>,
        secondary: List<RankedItem<T>>,
    ): List<RankedItem<T>> {
        val out = ArrayList<RankedItem<T>>(primary.size + secondary.size)
        out.addAll(primary)
        for (cand in secondary) {
            val dup = out.any { existing ->
                val sameCoords = existing.lat != null && existing.lng != null && cand.lat != null && cand.lng != null &&
                    abs(existing.lat - cand.lat) < 0.0014 && abs(existing.lng - cand.lng) < 0.0014
                val sameName = existing.title.lowercase(Locale.US).replace("-", "").replace(" ", "") ==
                    cand.title.lowercase(Locale.US).replace("-", "").replace(" ", "")
                val closeDist = existing.distanceMeters != null && cand.distanceMeters != null &&
                    abs(existing.distanceMeters - cand.distanceMeters) < 160
                sameCoords || (sameName && closeDist)
            }
            if (!dup) out += cand
        }
        return out.sortedWith(
            compareBy<RankedItem<T>> { it.distanceMeters ?: Int.MAX_VALUE }
                .thenBy { it.title.lowercase(Locale.US) },
        )
    }
}
