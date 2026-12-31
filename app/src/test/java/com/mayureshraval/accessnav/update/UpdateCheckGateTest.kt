package com.mayureshraval.accessnav.update

import org.junit.Assert.*
import org.junit.Test
import com.mayureshraval.accessnav.update.UpdateCheckGate.Trigger

class UpdateCheckGateTest {
    private fun UpdateCheckGate.start(t: Long, trigger: Trigger, enabled: Boolean = true,
                                      foreground: Boolean = true, online: Boolean = true) =
        tryStart(t, trigger, enabled, foreground, online)

    @Test fun firstForegroundImmediateAndTabSwitchRateLimited() {
        val gate = UpdateCheckGate()
        assertTrue(gate.start(0, Trigger.RESUME))
        assertFalse(gate.start(1, Trigger.NAVIGATION))
        gate.finish(1000, true)
        assertFalse(gate.start(59_999, Trigger.NAVIGATION))
        assertTrue(gate.start(60_000, Trigger.NAVIGATION))
    }

    @Test fun periodicChecksLeaveHeadroomAndResumeDoesNotRestartCooldown() {
        val gate = UpdateCheckGate()
        assertTrue(gate.start(100, Trigger.RESUME))
        gate.finish(200, true)
        assertFalse(gate.start(20_100, Trigger.RESUME))
        assertFalse(gate.start(90_099, Trigger.PERIODIC))
        assertTrue(gate.start(90_100, Trigger.PERIODIC))
    }

    @Test fun offlineDisabledAndBackgroundChecksDoNothing() {
        val gate = UpdateCheckGate()
        assertFalse(gate.start(0, Trigger.RESUME, enabled = false))
        assertFalse(gate.start(0, Trigger.PERIODIC, foreground = false))
        assertFalse(gate.start(0, Trigger.NAVIGATION, online = false))
        assertTrue(gate.start(1, Trigger.NETWORK_RECOVERY))
    }

    @Test fun manualBypassesCooldownButNotConcurrentCheckOrRateLimit() {
        val gate = UpdateCheckGate()
        assertTrue(gate.start(0, Trigger.MANUAL, enabled = false, online = false))
        assertFalse(gate.start(1, Trigger.MANUAL))
        gate.finish(10, true)
        assertTrue(gate.start(11, Trigger.MANUAL))
        gate.limitUntil(10_000)
        gate.finish(12, false)
        assertFalse(gate.start(9_999, Trigger.MANUAL))
        assertFalse(gate.start(9_999, Trigger.NETWORK_RECOVERY))
        assertTrue(gate.start(10_000, Trigger.MANUAL))
    }

    @Test fun repeatedFailuresBackOffAndGenuineNetworkRecoveryMayRetry() {
        val gate = UpdateCheckGate()
        assertTrue(gate.start(0, Trigger.RESUME))
        gate.finish(1000, false)
        assertFalse(gate.start(2000, Trigger.NAVIGATION))
        assertTrue(gate.start(2000, Trigger.NETWORK_RECOVERY))
        gate.finish(3_000, false)
        assertFalse(gate.start(62_000, Trigger.NAVIGATION))
        assertTrue(gate.start(63_000, Trigger.NAVIGATION))
        gate.finish(64_000, false)
        assertFalse(gate.start(130_000, Trigger.NAVIGATION))
        assertTrue(gate.start(184_000, Trigger.PERIODIC))
        gate.finish(185_000, true)
        assertTrue(gate.start(244_000, Trigger.RESUME))
    }
}
