package com.mayureshraval.accessnav.trips

/** Selection is by persisted ID, never by the recyclable row's position. */
internal class TripSelection {
    private val ids = linkedSetOf<Long>()
    val active get() = ids.isNotEmpty()
    val count get() = ids.size
    fun contains(id: Long) = id in ids
    fun toggle(id: Long) { if (!ids.remove(id)) ids.add(id) }
    fun clear() = ids.clear()
    fun retain(visible: Set<Long>) = ids.retainAll(visible)
    fun snapshot(): Set<Long> = ids.toSet()
    fun allSelected(visible: Set<Long>) = visible.isNotEmpty() && ids.containsAll(visible)
    fun toggleAll(visible: Set<Long>) { if (allSelected(visible)) ids.clear() else { ids.clear(); ids.addAll(visible) } }
}

internal object TripBulkMerge {
    /** A merged trip spans a single interval. Skipped or overlapping rides within
     * that interval must not become fictional stops or double-count the timeline. */
    fun parts(all: List<Trip>, ids: Set<Long>): List<Trip>? {
        if (ids.size < 2) return null
        val ordered = all.sortedBy { it.start }
        val parts = ordered.filter { it.id in ids }
        if (parts.size != ids.size) return null
        val firstIndex = ordered.indexOfFirst { it.id == parts.first().id }
        if (ordered.subList(firstIndex, firstIndex + parts.size).map { it.id } != parts.map { it.id }) return null
        if (parts.zipWithNext().any { (a, b) -> a.end > b.start }) return null
        if (ordered.any { it.id !in ids && it.start < parts.last().end && it.end > parts.first().start }) return null
        return parts
    }

    fun merged(parts: List<Trip>): Trip = parts.reduce(TripMerge::merge)
}
