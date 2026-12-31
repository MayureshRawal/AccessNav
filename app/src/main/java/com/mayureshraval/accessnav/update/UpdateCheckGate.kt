package com.mayureshraval.accessnav.update

/** Process-scoped scheduling decisions use monotonic time, not the device's wall clock. */
internal class UpdateCheckGate {
    enum class Trigger { RESUME, NAVIGATION, PERIODIC, NETWORK_RECOVERY, MANUAL }
    companion object {
        const val STALE_MS = 60_000L
        const val PERIODIC_MS = 90_000L
        private const val MAX_FAILURE_MS = 15 * 60_000L
    }

    private var lastStarted: Long? = null
    private var lastFailed = false
    private var failures = 0
    private var failureUntil = 0L
    private var rateUntil = 0L
    private var inFlight = false

    @Synchronized fun tryStart(now: Long, trigger: Trigger, enabled: Boolean, foreground: Boolean, online: Boolean): Boolean {
        val manual = trigger == Trigger.MANUAL
        if (inFlight || now < rateUntil) return false
        if (!manual && (!enabled || !foreground || !online)) return false
        if (!manual) {
            // A genuinely restored connection can retry an offline failure immediately, not an API quota.
            val recovered = trigger == Trigger.NETWORK_RECOVERY && lastFailed
            if (!recovered && now < failureUntil) return false
            val cooldown = if (trigger == Trigger.PERIODIC) PERIODIC_MS else STALE_MS
            if (!recovered && lastStarted?.let { now - it < cooldown } == true) return false
        }
        inFlight = true
        lastStarted = now
        return true
    }

    @Synchronized fun finish(now: Long, success: Boolean) {
        inFlight = false
        lastFailed = !success
        if (success) {
            failures = 0
            failureUntil = 0L
        } else {
            failures = (failures + 1).coerceAtMost(6)
            failureUntil = now + (30_000L shl (failures - 1)).coerceAtMost(MAX_FAILURE_MS)
        }
    }

    @Synchronized fun limitUntil(deadline: Long) { rateUntil = maxOf(rateUntil, deadline) }
    @Synchronized fun quotaOpen(now: Long): Boolean = now >= rateUntil
}
