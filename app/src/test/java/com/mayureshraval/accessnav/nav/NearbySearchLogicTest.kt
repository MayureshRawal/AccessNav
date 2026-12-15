package com.mayureshraval.accessnav.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbySearchLogicTest {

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
}
