package com.mayureshraval.accessnav.nav

import org.junit.Assert.assertTrue
import org.junit.Test

class VectorRegionsTest {
    @Test fun stagedAndDownloadedGlyphsUseSameValidation() {
        val glyph = byteArrayOf(10, 0)
        val tile = byteArrayOf(26, 0)
        for (separator in listOf("/", "_")) {
            val fontKey = "font${separator}2304-2559"
            VectorRegions.validate(fontKey, glyph)
            assertTrue(runCatching { VectorRegions.validate(fontKey, tile) }.isFailure)
            VectorRegions.validate("tile${separator}0${separator}0${separator}0", tile)
        }
    }
}
