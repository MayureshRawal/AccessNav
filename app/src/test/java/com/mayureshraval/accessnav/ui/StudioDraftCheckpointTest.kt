package com.mayureshraval.accessnav.ui

import org.junit.Assert.*
import org.junit.Test

class StudioDraftCheckpointTest {
    data class Draft(val styles: Map<String, String>, val undo: List<String>, val redo: List<String>)

    @Test fun cancelRestoresOpeningStylesAssetsAndHistoryWithoutUndoingEarlierCommit() {
        val before = Draft(mapOf("panel" to "old.png", "offset" to "7", "group" to "A"), listOf("earlier committed"), listOf("redoable"))
        var current = before.copy(styles = mapOf("panel" to "new.png", "offset" to "99", "group" to "B"), undo = listOf("preview"), redo = emptyList())
        val checkpoint = StudioDraftCheckpoint(before)
        checkpoint.cancel { current = it }
        assertEquals(before, current)
        assertFalse(checkpoint.isOpen)
    }

    @Test fun applyMakesLateDismissAndPickerCancellationHarmless() {
        val checkpoint = StudioDraftCheckpoint("original")
        var current = "applied preview"
        checkpoint.apply()
        checkpoint.cancel { current = it }
        assertEquals("applied preview", current)
        assertFalse(checkpoint.isOpen)
    }

    @Test fun doubleCancelRestoresOnlyOnce() {
        val checkpoint = StudioDraftCheckpoint("original")
        var count = 0
        checkpoint.cancel { count++ }
        checkpoint.cancel { count++ }
        assertEquals(1, count)
        assertFalse(checkpoint.isOpen)
    }

    @Test fun separateWindowKeepsPreviouslyAppliedStyle() {
        val first = StudioDraftCheckpoint("original")
        first.apply()
        val second = StudioDraftCheckpoint("first committed")
        var current = "second preview"
        second.cancel { current = it }
        assertEquals("first committed", current)
    }
}
