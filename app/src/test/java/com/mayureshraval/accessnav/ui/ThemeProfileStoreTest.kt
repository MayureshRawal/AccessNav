package com.mayureshraval.accessnav.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ThemeProfileStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val raw = """{"format":"accessnav_style_pack","version":2,"assets":{"image-key":"aGVsbG8="}}"""

    @Test fun distinctLooksAndArtworkSurviveRestartAndStudioReset() {
        val root = temporary.newFolder()
        val textures = File(root, "studio_textures").apply { mkdirs() }
        File(textures, "art.png").writeText("live image")
        val library = File(root, "studio_profiles")
        val first = ThemeProfileStore(library).saveNamed("Night Ride", raw)
        val second = ThemeProfileStore(library).saveNamed("Day Ride", raw.replace("aGVsbG8=", "YWJj"))
        textures.deleteRecursively() // same scope as Design Studio Factory Reset
        val reopened = ThemeProfileStore(library)
        assertEquals(setOf(first.id, second.id), reopened.list().map { it.id }.toSet())
        assertEquals(raw, reopened.readPack(first.id))
        assertTrue(reopened.readPack(second.id).contains("YWJj"))
    }

    @Test fun keepsThreeRecoveriesAndNamedProfileSeparately() {
        var now = 0L
        val root = temporary.newFolder()
        val store = ThemeProfileStore(root, clock = { ++now })
        val named = store.saveNamed("Keep", raw)
        val recovery = (1..5).map { store.saveRecovery("Reset $it", "$raw$it") }
        val reopened = ThemeProfileStore(root)
        assertEquals(recovery.takeLast(3).map { it.id }.reversed(), reopened.list().filter { it.recovery }.map { it.id })
        assertEquals(raw, reopened.readPack(named.id))
        assertEquals("${raw}5", reopened.readPack(recovery.last().id))
        assertThrows(IllegalArgumentException::class.java) { reopened.readPack(recovery.first().id) }
    }

    @Test fun invalidReplacementCannotEraseExistingProfile() {
        val store = ThemeProfileStore(temporary.newFolder(), maxPackBytes = 256)
        val first = store.saveNamed("Night", raw)
        assertThrows(IllegalArgumentException::class.java) {
            store.saveNamed("Night", "x".repeat(1024), replacing = first.id)
        }
        assertEquals(raw, store.readPack(first.id))
        assertThrows(IllegalArgumentException::class.java) { store.saveNamed(" night ", raw) }
        val renamed = store.rename(first.id, "Evening")
        assertEquals(first.id, renamed.id)
        assertEquals("Evening", store.list().single().name)
        assertEquals(raw, store.readPack(first.id))
    }

    @Test fun boundedLibraryAndPathProtection() {
        val store = ThemeProfileStore(temporary.newFolder(), maxPackBytes = 256)
        val entries = (1..ThemeProfileStore.MAX_NAMED).map { store.saveNamed("Look $it", raw) }
        assertThrows(IllegalArgumentException::class.java) { store.saveNamed("Extra", raw) }
        assertThrows(IllegalArgumentException::class.java) { store.readPack("../outside") }
        store.delete(entries.first().id)
        val replacement = store.saveNamed("Extra", raw)
        assertEquals(raw, store.readPack(replacement.id))
    }

    @Test fun truncatedPayloadIsNeverReturnedAsAValidPack() {
        val root = temporary.newFolder()
        val store = ThemeProfileStore(root)
        val saved = store.saveNamed("Day", raw)
        val file = File(root, "${saved.id}.profile")
        java.io.RandomAccessFile(file, "rw").use { it.setLength(file.length() - 1) }
        assertThrows(java.io.EOFException::class.java) { store.readPack(saved.id) }
    }
}
