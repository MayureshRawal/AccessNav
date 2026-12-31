package com.mayureshraval.accessnav.nav

/** Deterministic live search orchestration, shared by both Maps search bars. */
internal object LiveDestinationSearch {
    const val DEBOUNCE_MS = 350L

    /** Check before AND after each provider so an old response cannot be published
     * or trigger further paid/network work after a new keystroke. */
    fun <T> firstAvailable(current: () -> Boolean, vararg providers: () -> List<T>): List<T> {
        for (provider in providers) {
            if (!current()) return emptyList()
            val results = try { provider() } catch (_: Exception) { emptyList() }
            if (!current()) return emptyList()
            if (results.isNotEmpty()) return results
        }
        return emptyList()
    }

    fun accepts(generation: Int, latest: Int, query: String, fieldText: String, visible: Boolean, editable: Boolean): Boolean =
        generation == latest && query == fieldText.trim() && visible && editable
}
