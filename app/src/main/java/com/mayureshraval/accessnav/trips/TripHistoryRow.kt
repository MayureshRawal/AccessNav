package com.mayureshraval.accessnav.trips

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Lightweight, newest-first rows for the virtual Trips history. No Android Views or disk reads. */
internal sealed class TripHistoryRow {
    abstract val stableId: Long

    data class Day(val date: LocalDate, val trips: List<Trip>, val first: Boolean) : TripHistoryRow() {
        // Trip IDs are epoch milliseconds. Day IDs use a disjoint negative range.
        override val stableId: Long get() = Long.MIN_VALUE / 2 + date.toEpochDay()
    }

    data class Ride(val trip: Trip) : TripHistoryRow() {
        override val stableId: Long get() = trip.id
    }

    companion object {
        fun build(all: List<Trip>, starredOnly: Boolean, zone: ZoneId): List<TripHistoryRow> {
            val shown = if (starredOnly) all.filter { it.starred } else all
            val days = shown.sortedByDescending { it.start }.groupBy {
                Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate()
            }
            return buildList {
                days.entries.forEachIndexed { index, (date, trips) ->
                    add(Day(date, trips, index == 0))
                    trips.forEach { add(Ride(it)) }
                }
            }
        }

        /** Restore the same visible ride/day when a name or an earlier history row changes. */
        fun anchorIndex(rows: List<TripHistoryRow>, stableId: Long): Int =
            rows.indexOfFirst { it.stableId == stableId }
    }
}
