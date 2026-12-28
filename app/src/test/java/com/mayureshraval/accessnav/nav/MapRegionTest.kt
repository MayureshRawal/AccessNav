package com.mayureshraval.accessnav.nav

import org.junit.Assert.*
import org.junit.Test

class MapRegionTest {
    @Test fun radiusAndZoom() {
        val r=MapRegion(MapRegion.Mode.RADIUS,listOf(19.2 to 72.98),5)
        assertTrue(r.contains(19.2,72.98))
        assertFalse(r.contains(r.north,r.east))
        assertEquals(78.54,r.areaKm2,0.01)
        val tiles=r.tiles()
        assertTrue("0/0/0" in tiles)
        assertTrue(tiles.any { it.startsWith("14/") })
        assertTrue(tiles.containsAll(r.copy(km=2).tiles()))
        assertEquals(r, VectorRegions.decode(VectorRegions.metadata(r)))
    }
    @Test fun corridorFollowsTurns() {
        val r=MapRegion(MapRegion.Mode.ROUTE,listOf(19.2 to 72.98,19.2 to 73.28,19.5 to 73.28),5)
        assertTrue(r.contains(19.21,73.13))
        assertFalse(r.contains(19.45,73.05))
        val bbox=MapRegion(MapRegion.Mode.CUSTOM,listOf(r.south to r.west,r.north to r.east))
        assertTrue(r.tiles().size < bbox.tiles().size)
        assertTrue(bbox.contains(19.45,73.05))
        assertTrue(r.tiles().containsAll(MapRegion(MapRegion.Mode.RADIUS,listOf(19.2 to 73.13),2).tiles()))
    }
    @Test fun excessiveAreaIsRejectedInsteadOfTruncated() {
        val r=MapRegion(MapRegion.Mode.CUSTOM,listOf(17.0 to 70.0,21.0 to 74.0))
        assertTrue(runCatching { r.tiles() }.isFailure)
    }
}
