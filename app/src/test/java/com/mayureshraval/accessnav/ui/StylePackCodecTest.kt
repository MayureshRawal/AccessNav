package com.mayureshraval.accessnav.ui

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class StylePackCodecTest {
    @get:Rule val tmp = TemporaryFolder()
    private val image = byteArrayOf(11, 22, 33, 44)
    private val font = byteArrayOf(10, 20, 30)
    private fun styleRoot(path: String) = JSONObject().apply {
        put("tokens", JSONObject().put("tabR", 24))
        put("screens", JSONObject())
        put("elements", JSONObject().put("_TABBAR_", JSONObject().put("bar.0", JSONObject()
            .put("bgi", path).put("ttp", path).put("irp", path).put("ox", 12))))
    }
    private fun style(root: JSONObject) = root.getJSONObject("elements").getJSONObject("_TABBAR_").getJSONObject("bar.0")
    private fun reject(block: () -> Unit) {
        try { block(); fail("Expected rejected style pack") } catch (_: IllegalArgumentException) { }
    }

    @Test fun portableArtworkSurvivesResetAndDistinctDeviceStorage() {
        val source = tmp.newFolder("original")
        val asset = File(source, "picked.png").apply { writeBytes(image) }
        val root = styleRoot(asset.absolutePath).put("themeImage", "content://selected/wallpaper").put("fontFile", "font")
        val encoded = StylePackCodec.export(root, source, { key, _ -> if (key == "fontFile") font else image }, { _, _ -> })
        val doc = JSONObject(encoded)
        assertEquals(2, doc.getInt("version"))
        assertEquals(2, doc.getJSONObject("assets").length()) // same image used four times
        assertFalse(encoded.contains(source.absolutePath))
        assertFalse(encoded.contains("content://"))
        assertTrue(source.deleteRecursively()) // factory reset
        val dest = tmp.newFolder("other")
        val validated = mutableSetOf<String>()
        val loaded = StylePackCodec.prepare(encoded, dest) { kind, _ -> validated += kind }
        assertEquals(setOf("image", "font"), validated)
        val imported = style(loaded.root)
        for (key in listOf("bgi", "ttp", "irp")) {
            val file = File(imported.getString(key))
            assertTrue(file.canonicalPath.startsWith(dest.canonicalPath + File.separator))
            assertArrayEquals(image, file.readBytes())
        }
        assertEquals(12, imported.getInt("ox"))
        assertEquals(24, loaded.root.getJSONObject("tokens").getInt("tabR"))
        assertArrayEquals(image, File(loaded.root.getString("themeImage")).readBytes())
        assertArrayEquals(font, File(loaded.root.getString("fontFile")).readBytes())
        loaded.discard()
        assertFalse(File(imported.getString("bgi")).exists())
    }

    @Test fun legacyMissingOrUntrustedArtworkIsClearedNotRead() {
        val studio = tmp.newFolder("studio")
        val outside = tmp.newFile("private.txt").apply { writeText("not artwork") }
        val existing = File(studio, "local.png").apply { writeBytes(image) }
        val root = styleRoot(outside.absolutePath).put("version", 1).put("format", StylePackCodec.FORMAT)
        style(root).put("bgi", existing.absolutePath).put("ttp", File(studio, "missing.png").absolutePath)
        val p = StylePackCodec.prepare(root.toString(), studio) { _, _ -> fail("Legacy files must not be decoded") }
        assertEquals(2, p.missing)
        assertEquals(existing.canonicalPath, style(p.root).getString("bgi"))
        assertEquals("", style(p.root).getString("ttp"))
        assertEquals("", style(p.root).getString("irp"))
        assertEquals("not artwork", outside.readText())
    }

    @Test fun cannotExportPathsOutsideStudioOrMissingArtwork() {
        val studio = tmp.newFolder("studio")
        val privateFile = tmp.newFile("private.txt")
        reject { StylePackCodec.export(styleRoot(privateFile.absolutePath), studio, { _, _ -> byteArrayOf() }, { _, _ -> }) }
        reject { StylePackCodec.export(styleRoot(File(studio, "missing.png").absolutePath), studio, { _, _ -> byteArrayOf() }, { _, _ -> }) }
    }

    @Test fun corruptOrPathInjectedAssetsFailWithoutLeavingStagedFiles() {
        val studio = tmp.newFolder("studio")
        val asset = File(studio, "picked.png").apply { writeBytes(image) }
        val encoded = StylePackCodec.export(styleRoot(asset.absolutePath), studio, { _, _ -> byteArrayOf() }, { _, _ -> })
        val doc = JSONObject(encoded)
        val id = style(doc).getString("bgi")
        doc.getJSONObject("assets").put(id, "AQID")
        val dest = tmp.newFolder("other")
        reject { StylePackCodec.prepare(doc.toString(), dest) { _, _ -> } }
        assertEquals(0, dest.listFiles()!!.size)
        val injected = JSONObject(encoded)
        style(injected).put("irp", "../../private")
        reject { StylePackCodec.prepare(injected.toString(), dest) { _, _ -> } }
        assertEquals(0, dest.listFiles()!!.size)
        val missing = JSONObject(encoded)
        missing.getJSONObject("assets").remove(id)
        try { StylePackCodec.prepare(missing.toString(), dest) { _, _ -> }; fail("Expected missing asset rejection") }
        catch (_: org.json.JSONException) { }
        assertEquals(0, dest.listFiles()!!.size)
    }

    @Test fun boundedReaderRejectsOversizedInput() {
        assertArrayEquals(image, StylePackCodec.readBounded(ByteArrayInputStream(image), image.size))
        reject { StylePackCodec.readBounded(ByteArrayInputStream(image), image.size - 1) }
    }

    @Test fun validationFailureDoesNotLeaveAnyNewArtwork() {
        val studio = tmp.newFolder("studio")
        val asset = File(studio, "picked.png").apply { writeBytes(image) }
        val encoded = StylePackCodec.export(styleRoot(asset.absolutePath), studio, { _, _ -> byteArrayOf() }, { _, _ -> })
        val dest = tmp.newFolder("other")
        reject { StylePackCodec.prepare(encoded, dest) { _, _ -> throw IllegalArgumentException("Invalid image") } }
        assertEquals(0, dest.listFiles()!!.size)
    }
}
