package com.mayureshraval.accessnav.nav

import org.junit.Assert.assertEquals
import org.junit.Test

class RegionRoadsTest {
    @Test fun decodesSeparateRoadSegmentsWithoutConnectingThem() {
        fun field(tag: Int, data: ByteArray) = byteArrayOf((tag * 8 + 2).toByte(), data.size.toByte()) + data
        val geometry = byteArrayOf(9, 0, 0, 10, 4, 0, 9, 0, 4, 10, 3, 0)
        val feature = byteArrayOf(24, 2) + field(4, geometry)
        val tile = field(3, field(1, "transportation".toByteArray()) + field(2, feature))
        val lines = mutableListOf<List<Pair<Double, Double>>>()
        RegionRoads.extract(tile, 1, 1, 0, lines::add)
        val delta = 2.0 / 8192.0
        assertEquals(listOf(
            listOf(0.5 to 0.0, (0.5 + delta) to 0.0),
            listOf((0.5 + delta) to delta, 0.5 to delta),
        ), lines)
    }
}
