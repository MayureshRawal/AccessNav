package com.mayureshraval.accessnav.ui

/**
 * Pure-Kotlin bounded back-stack for main navigation tabs + Bike sub-sections so
 * hardware/gesture Back returns to previously visited screens instead of exiting early.
 */
class TabBackStack<T>(private val maxEntries: Int = 12) {
    private val entries = ArrayDeque<Pair<T, Int>>()

    val isEmpty: Boolean get() = entries.isEmpty()

    fun pushIfChanged(prevTab: T?, prevSub: Int, nextTab: T, nextSub: Int) {
        if (prevTab == null) return
        if (prevTab == nextTab && prevSub == nextSub) return
        val entry = prevTab to prevSub
        entries.remove(entry)
        entries.addLast(entry)
        while (entries.size > maxEntries) {
            entries.removeFirst()
        }
    }

    fun popOrNull(): Pair<T, Int>? = if (entries.isEmpty()) null else entries.removeLast()
}
