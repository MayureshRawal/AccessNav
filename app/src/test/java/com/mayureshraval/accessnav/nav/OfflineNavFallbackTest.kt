package com.mayureshraval.accessnav.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineNavFallbackTest {

    @Test
    fun trafficFreshnessFormatsRecentStaleAndMissing() {
        val now = 1_000_000L
        assertEquals("Traffic: not yet updated", OfflineNavFallback.computeTrafficFreshness(null, now).label)
        val fresh = OfflineNavFallback.computeTrafficFreshness(now - 20_000L, now)
        assertFalse(fresh.stale)
        assertEquals("Traffic just now", fresh.label)

        val twoMin = OfflineNavFallback.computeTrafficFreshness(now - 125_000L, now)
        assertFalse(twoMin.stale)
        assertEquals("Traffic 2m ago", twoMin.label)

        val stale = OfflineNavFallback.computeTrafficFreshness(now - 360_000L, now)
        assertTrue(stale.stale)
        assertEquals("Traffic 6m ago (stale)", stale.label)
    }

    @Test
    fun evaluateSignalHandlesOnlineWeakAndOffline() {
        assertEquals(SignalQuality.OFFLINE, OfflineNavFallback.evaluateSignal(false, 1_000L, 6f))
        assertEquals(SignalQuality.WEAK, OfflineNavFallback.evaluateSignal(true, 15_000L, 8f))
        assertEquals(SignalQuality.WEAK, OfflineNavFallback.evaluateSignal(true, 1_000L, 50f))
        assertEquals(SignalQuality.ONLINE, OfflineNavFallback.evaluateSignal(true, 2_000L, 8f))
    }

    @Test
    fun reliablePositionRejectsPoorAccuracy() {
        assertTrue(OfflineNavFallback.shouldAcceptReliablePosition(12f))
        assertFalse(OfflineNavFallback.shouldAcceptReliablePosition(60f))
        assertFalse(OfflineNavFallback.shouldAcceptReliablePosition(Float.NaN))
    }
}
