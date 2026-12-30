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
        RegionRoads.extract(tile, 14, 8192, 0) { lines.add(it.points) }
        val delta = 2.0 / (4096.0 * 16384)
        assertEquals(listOf(
            listOf(0.5 to 0.0, (0.5 + delta) to 0.0),
            listOf((0.5 + delta) to delta, 0.5 to delta),
        ), lines)
    }

    @Test fun namedRoadsUseLocalizedNamesAndMinorRoadsDropOutAtWideZoom() {
        fun field(tag: Int, data: ByteArray) = byteArrayOf((tag * 8 + 2).toByte(), data.size.toByte()) + data
        val geometry = byteArrayOf(9, 0, 0, 10, 8, 0)
        val feature = byteArrayOf(24, 2) + field(2, byteArrayOf(0, 0, 1, 1)) + field(4, geometry)
        val layer = field(1, "transportation_name".toByteArray()) + field(2, feature) +
            field(3, "class".toByteArray()) + field(3, "name:en".toByteArray()) +
            field(4, field(1, "minor".toByteArray())) + field(4, field(1, "Service Road".toByteArray()))
        val tile = field(3, layer)
        val roads = mutableListOf<RegionRoads.Road>()
        RegionRoads.extract(tile, 10, 0, 0) { roads.add(it) }
        assertEquals(emptyList<RegionRoads.Road>(), roads)
        RegionRoads.extract(tile, 14, 0, 0) { roads.add(it) }
        assertEquals("Service Road", roads.single().label)
        assertEquals(true, roads.single().labelOnly)
    }

}
