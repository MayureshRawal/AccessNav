package com.mayureshraval.accessnav.trips

import org.junit.Assert.*
import org.junit.Test

class TripSelectionTest {
    private fun ride(id: Long, end: Long = id + 60_000L, km: Double = 2.0,
                     starred: Boolean = false, name: String? = null, movedAt: Long? = null) =
        Trip(id, end, km, 60, 35, 100, 102, name = name, starred = starred, movedAt = movedAt)

    @Test fun selectionUsesStableIdsNotRowPositions() {
        val selection = TripSelection()
        selection.toggle(12)
        selection.toggle(99)
        assertTrue(selection.active)
        assertEquals(setOf(12L, 99L), selection.snapshot())
        selection.retain(setOf(99L, 42L))
        assertFalse(selection.contains(12))
        assertTrue(selection.contains(99))
        selection.toggle(99)
        assertFalse(selection.active)
    }

    @Test fun selectAllUsesCurrentFilterAndCanClear() {
        val selection = TripSelection()
        selection.toggle(1)
        selection.toggleAll(setOf(2L, 3L, 4L))
        assertEquals(setOf(2L, 3L, 4L), selection.snapshot())
        assertTrue(selection.allSelected(setOf(2L, 3L, 4L)))
        selection.toggleAll(setOf(2L, 3L, 4L))
        assertEquals(0, selection.count)
    }

    @Test fun mergesExactlySelectedRidesInChronologicalOrderAndKeepsTotals() {
        val a = ride(100_000L, name = "Morning")
        val b = ride(200_000L, km = 3.0, starred = true)
        val c = ride(300_000L, km = 1.0)
        val d = ride(400_000L, km = 5.0)
        val parts = TripBulkMerge.parts(listOf(d, b, a, c), setOf(c.id, a.id, b.id))!!
        assertEquals(listOf(a, b, c), parts)
        val combined = TripBulkMerge.merged(parts)
        assertEquals(a.id, combined.id)
        assertEquals(c.end, combined.end)
        assertEquals(6.0, combined.distanceKm, .001)
        assertEquals(180L, combined.movingSeconds)
        assertEquals(2, combined.stops)
        assertEquals(80L, combined.stopSeconds)
        assertEquals(180L, combined.ridingSeconds)
        assertEquals(3, combined.legs.size)
        assertTrue(combined.starred)
        assertEquals("Morning", combined.name)
    }

    @Test fun rejectsMissingSkippedAndOverlappingRides() {
        val a = ride(100_000)
        val b = ride(200_000)
        val c = ride(300_000)
        val all = listOf(c, b, a)
        assertNull(TripBulkMerge.parts(all, setOf(a.id)))
        assertNull(TripBulkMerge.parts(all, setOf(a.id, 999L)))
        assertNull(TripBulkMerge.parts(all, setOf(a.id, c.id)))
        val overlapping = ride(130_000)
        assertNull(TripBulkMerge.parts(listOf(a, overlapping), setOf(a.id, overlapping.id)))
        assertNotNull(TripBulkMerge.parts(all, setOf(b.id, c.id)))
    }

    @Test fun olderManualRideDoesNotStartAtSecondRideMovement() {
        val a = ride(100_000)
        val b = ride(200_000, movedAt = 210_000)
        val combined = TripBulkMerge.merged(listOf(a, b))
        assertEquals(a.rideStart, combined.rideStart)
        assertEquals(50L, combined.stopSeconds)
        assertEquals(110L, combined.ridingSeconds)
    }
}
