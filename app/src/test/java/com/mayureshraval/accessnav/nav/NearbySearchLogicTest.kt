package com.mayureshraval.accessnav.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbySearchLogicTest {

    @Test fun exactDamRanksAheadOfCloserRoadAndPartialNames() {
        val candidates = listOf("Owe Dam" to 21_900, "Chota Morbe Dam" to 32_400,
            "Morbe Dam Road" to 32_800, "Morbe Dam" to 47_000)
        val ranked = candidates.map { (title, distance) ->
            NearbySearchLogic.RankedItem(title, "", null, null, distance, title)
        }
        val sorted = NearbySearchLogic.mergeAndSortClosestFirst(ranked, emptyList(), query = "morbe dam")
        assertEquals("Morbe Dam", sorted.first().title)
        assertEquals("Owe Dam", sorted[1].title)
    }

    @Test
    fun buildOsmNameRegexMatchesVariantsOfDmart() {
        val pat = NearbySearchLogic.buildOsmNameRegex("dmart")
        val regex = Regex(pat, RegexOption.IGNORE_CASE)
        assertTrue(regex.containsMatchIn("DMart"))
        assertTrue(regex.containsMatchIn("D-Mart"))
        assertTrue(regex.containsMatchIn("D Mart"))
        assertTrue(regex.containsMatchIn("DMart Ready"))

        val multi = Regex(NearbySearchLogic.buildOsmNameRegex("thane station"), RegexOption.IGNORE_CASE)
        assertTrue(multi.containsMatchIn("Thane Railway Station"))
    }

    @Test
    fun mergesAndSortsClosestFirstRegardlessOfProviderOrder() {
        val googleHits = listOf(
            NearbySearchLogic.RankedItem("D-Mart Powai", "Powai, Mumbai", 19.1200, 72.9050, 14_500, "g_powai"),
            NearbySearchLogic.RankedItem("D-Mart Thane", "Thane West", 19.2200, 72.9780, 1_100, "g_thane"),
        )
        val osmHits = listOf(
            NearbySearchLogic.RankedItem("DMart Kolshet", "Kolshet Rd", 19.2205, 72.9782, 1_150, "o_dup_thane"),
            NearbySearchLogic.RankedItem("D-Mart Kasarvadavali", "GB Rd", 19.2680, 72.9660, 620, "o_closest"),
        )

        val sorted = NearbySearchLogic.mergeAndSortClosestFirst(googleHits, osmHits)
        assertEquals(3, sorted.size)
        assertEquals("D-Mart Kasarvadavali", sorted[0].title)
        assertEquals(620, sorted[0].distanceMeters)
        assertEquals("g_thane", sorted[1].payload)
        assertEquals("g_powai", sorted[2].payload)
    }

    @Test
    fun mergeAndSortClosestFirstRemovesPrimaryDuplicatesAndOverlappingStoreCluster() {
        val tcsItems = listOf(
            NearbySearchLogic.RankedItem("TCS Studio - One-Bedroom Apartment", "Hiranandani Estate", 19.255, 72.978, 1_400, "s1"),
            NearbySearchLogic.RankedItem("TCS Olympus Block-A", "Hiranandani Estate", 19.259, 72.981, 1_900, "a1"),
            NearbySearchLogic.RankedItem("TCS Olympus Block-A", "Hiranandani Estate", 19.25905, 72.98105, 1_900, "a2"),
            NearbySearchLogic.RankedItem("TCS Security Block", "Hiranandani Estate", 19.2592, 72.9812, 1_900, "sec"),
            NearbySearchLogic.RankedItem("TCS Olympus, Block-B", "Hiranandani Estate", 19.2594, 72.9814, 1_900, "b1"),
        )
        val tcsMerged = NearbySearchLogic.mergeAndSortClosestFirst(tcsItems, emptyList(), query = "tcs")
        assertEquals(
            listOf(
                "TCS Studio - One-Bedroom Apartment",
                "TCS Olympus Block-A",
                "TCS Olympus, Block-B",
                "TCS Security Block",
            ),
            tcsMerged.map { it.title },
        )

        val dmartCluster = listOf(
            NearbySearchLogic.RankedItem("DMart - Kavesar, Thane", "Ghodbunder Road", 19.2670, 72.9685, 490, "g1"),
            NearbySearchLogic.RankedItem("Vijay Garden (DMart)", "Parkwoods", 19.2672, 72.9682, 490, "o1"),
            NearbySearchLogic.RankedItem("D Mart Thane West", "Parkwoods", 19.2666, 72.9688, 500, "g2"),
            NearbySearchLogic.RankedItem("D mart", "MH SH 42, Kavesar", 19.2662, 72.9690, 630, "o2"),
            NearbySearchLogic.RankedItem("DMart Ready", "Waghbil", 19.2740, 72.9715, 1_000, "o3"),
        )
        val dmartMerged = NearbySearchLogic.mergeAndSortClosestFirst(dmartCluster.take(2), dmartCluster.drop(2), query = "dmart")
        assertEquals(listOf("DMart - Kavesar, Thane", "DMart Ready"), dmartMerged.map { it.title })
    }

    @Test
    fun routeDirectnessScorePrefersShortDirectRoadOverBackAlleyLoop() {
        val backLoop = NearbySearchLogic.routeDirectnessScore(durationSeconds = 290, distanceMeters = 1_100)
        val directRoad = NearbySearchLogic.routeDirectnessScore(durationSeconds = 300, distanceMeters = 600)
        assertTrue(directRoad < backLoop)

        val fastHighway = NearbySearchLogic.routeDirectnessScore(durationSeconds = 180, distanceMeters = 2_000)
        val cloggedStreet = NearbySearchLogic.routeDirectnessScore(durationSeconds = 360, distanceMeters = 1_500)
        assertTrue(fastHighway < cloggedStreet)
    }
}

class HelpPlaceTest {
    @Test fun expandsOnlyUntilFirstMatch() {
        val seen = mutableListOf<Int>()
        val result = HelpPlace.GARAGE.find { km ->
            seen += km
            if (km == 15) listOf("Repair") else emptyList()
        }
        assertEquals(listOf(5, 10, 15), seen)
        assertEquals(15 to listOf("Repair"), result)
        seen.clear()
        HelpPlace.HOSPITAL.find { seen += it; emptyList<String>() }
        assertEquals(listOf(5, 10, 15, 20, 25, 30), seen)
    }
}
