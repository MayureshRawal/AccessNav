package com.mayureshraval.accessnav.trips

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class TripHistoryRowsTest {
    private val zone = ZoneId.of("Asia/Kolkata")

    private fun ride(start: Long, starred: Boolean = false) =
        Trip(start, start + 120_000L, 1.0, 60, 30, 1, 2, starred = starred)

    @Test fun largeHistoryKeepsEveryRideAndNewestFirstGrouping() {
        val base = Instant.parse("2026-12-31T10:00:00Z").toEpochMilli()
        val trips = (0L until 550).map { ride(base - 3600_000L * it, starred = it > 300) }.reversed()
        val rows = TripHistoryRow.build(trips, false, zone)
        assertEquals(550, rows.filterIsInstance<TripHistoryRow.Ride>().size)
        val days = rows.filterIsInstance<TripHistoryRow.Day>()
        assertTrue(days.zipWithNext().all { (a,b) -> a.date > b.date })
        assertTrue(days.first().first)
        assertTrue(days.drop(1).none { it.first })
        assertTrue(rows.filterIsInstance<TripHistoryRow.Ride>().zipWithNext().all { (a,b) -> a.trip.start > b.trip.start })
        assertEquals(rows.size, rows.map { it.stableId }.toSet().size)
    }

    @Test fun starredFilterOmitsEmptyDaysAndRetainsRideIdentity() {
        val a = ride(Instant.parse("2026-12-31T10:00:00Z").toEpochMilli())
        val b = ride(Instant.parse("2026-12-30T10:00:00Z").toEpochMilli(), true)
        val rows = TripHistoryRow.build(listOf(b, a), true, zone)
        assertEquals(2, rows.size)
        assertEquals(b, (rows.last() as TripHistoryRow.Ride).trip)
        assertEquals(b.id, rows.last().stableId)
        assertTrue(TripHistoryRow.build(listOf(a), true, zone).isEmpty())
    }

    @Test fun anchorSurvivesInsertAndPlaceNameRefresh() {
        val a = ride(Instant.parse("2026-12-31T10:00:00Z").toEpochMilli())
        val b = ride(a.start - 86_400_000L)
        val before = TripHistoryRow.build(listOf(a,b), false, zone)
        val index = TripHistoryRow.anchorIndex(before, b.id)
        val after = TripHistoryRow.build(listOf(a.copy(startPlace = "Mumbai"), b, ride(a.start + 60_000L)), false, zone)
        val moved = TripHistoryRow.anchorIndex(after, b.id)
        assertTrue(moved > index)
        assertEquals(b, (after[moved] as TripHistoryRow.Ride).trip)
    }

    @Test fun groupsByLocalDateRatherThanUtcMidnight() {
        val a = ride(Instant.parse("2026-12-31T18:29:00Z").toEpochMilli())
        val b = ride(Instant.parse("2026-12-31T18:31:00Z").toEpochMilli())
        val rows = TripHistoryRow.build(listOf(a,b), false, zone)
        assertEquals(listOf("2027-01-01","2026-12-31"), rows.filterIsInstance<TripHistoryRow.Day>().map { it.date.toString() })
    }
}
