package com.mayureshraval.accessnav.ui

/** One explicit decision for a live editing session; late dismiss/picker callbacks cannot commit it twice. */
internal class StudioDraftCheckpoint<T>(private val opening: T) {
    var isOpen: Boolean = true
        private set

    fun apply() {
        isOpen = false
    }

    fun cancel(restore: (T) -> Unit) {
        if (!isOpen) return
        isOpen = false
        restore(opening)
    }
}
