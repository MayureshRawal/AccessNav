package com.mayureshraval.accessnav.util

import com.mayureshraval.accessnav.protocol.ClusterModel
import com.mayureshraval.accessnav.protocol.PixelArtDash
import com.mayureshraval.accessnav.protocol.SuzukiFrames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiKeyAndProberTest {

    @Test
    fun apiKeyPoolRotatesAndSkipsExhaustedKeys() {
        val keys = ApiKeyPool.parseKeys("AIzaKey1\nAIzaKey2, AIzaKey3\nAIzaKey1")
        assertEquals(listOf("AIzaKey1", "AIzaKey2", "AIzaKey3"), keys)
        assertEquals("••••Key1", ApiKeyPool.maskKey("AIzaKey1"))

        val r1 = ApiKeyPool.findNextAvailable(keys, "AIzaKey1", emptySet())
        assertFalse(r1.allExhausted)
        assertEquals("AIzaKey2", r1.nextKey)
        assertEquals(1, r1.nextIndex)

        val r2 = ApiKeyPool.findNextAvailable(keys, "AIzaKey2", setOf("AIzaKey1", "AIzaKey3"))
        assertTrue(r2.allExhausted)
        assertNull(r2.nextKey)
    }

    @Test
    fun detectsServer429AndQuotaResponses() {
        assertTrue(ApiKeyPool.isRateLimitOrQuotaError(429, ""))
        assertTrue(ApiKeyPool.isRateLimitOrQuotaError(403, """{"error":{"status":"RESOURCE_EXHAUSTED"}}"""))
        assertTrue(ApiKeyPool.isRateLimitOrQuotaError(200, """{"status":"OVER_QUERY_LIMIT"}"""))
        assertTrue(ApiKeyPool.isRateLimitOrQuotaError(200, "OverQuotaMapError"))
        assertFalse(ApiKeyPool.isRateLimitOrQuotaError(200, """{"status":"OK"}"""))
        assertFalse(ApiKeyPool.isRateLimitOrQuotaError(404, "Not found"))
    }

    @Test
    fun stopwatchAndAnimationsFormatCorrectLengths() {
        val sw = PixelArtDash.formatStopwatchTriptych(elapsedMs = 65_430L, lapCount = 0)
        assertEquals(4, sw.left4.length)
        assertEquals("010543", sw.mid6)
        assertEquals("0065", sw.right4)

        val swLap = PixelArtDash.formatStopwatchTriptych(elapsedMs = 12_340L, lapCount = 2)
        assertEquals("LAP2", swLap.left4)

        val swBanner = PixelArtDash.formatStopwatchBanner20(elapsedMs = 65_430L, running = true, lapCount = 1)
        assertEquals(20, swBanner.length)
        assertTrue(swBanner.startsWith("SW 01:05.4 RUN L1"))

        assertEquals(6, PixelArtDash.ANIMATIONS.size)
        for (anim in PixelArtDash.ANIMATIONS) {
            assertTrue(anim.frames4_6_4.isNotEmpty())
            assertTrue(anim.frames20.isNotEmpty())
            assertTrue(anim.frames4_6_4.all { it.left4.length == 4 && it.mid6.length == 6 && it.right4.length == 4 })
            assertTrue(anim.frames20.all { it.length == 20 })
        }

        val win0 = PixelArtDash.tickerFrame20("ACCESS 125 ABS", 0)
        val win3 = PixelArtDash.tickerFrame20("ACCESS 125 ABS", 3)
        assertEquals(20, win0.length)
        assertEquals(20, win3.length)
        assertTrue(win0 != win3)
    }

    @Test
    fun secretProberBuildsValidChecksummed30ByteFrames() {
        val f = SuzukiFrames.rawFrame(0x38, ByteArray(26) { 0x55 }, SuzukiFrames.Checksum.INVERTED)
        assertEquals(SuzukiFrames.FRAME_SIZE, f.size)
        assertEquals(SuzukiFrames.START, f[0])
        assertEquals(0x38.toByte(), f[1])
        assertEquals(0x55.toByte(), f[2])
        assertEquals(SuzukiFrames.checksum(f, SuzukiFrames.Checksum.INVERTED), f[28])
        assertEquals(SuzukiFrames.END, f[29])

        val navProbe = SuzukiFrames.navigationSlotProbe(8, slotIndex = 25, slotValue = 0xAA, mode = SuzukiFrames.Checksum.INVERTED)
        assertEquals(0xAA.toByte(), navProbe[25])
        assertEquals(SuzukiFrames.checksum(navProbe, SuzukiFrames.Checksum.INVERTED), navProbe[28])

        val statProbe = SuzukiFrames.statusSlotProbe(16, 0x77, SuzukiFrames.Checksum.INVERTED, ClusterModel.StatusLayout.A)
        assertEquals(0x77.toByte(), statProbe[16])
        assertEquals(SuzukiFrames.checksum(statProbe, SuzukiFrames.Checksum.INVERTED), statProbe[28])
    }
}
