package com.mayureshraval.accessnav.nav

import android.app.PendingIntent
import android.os.Handler
import android.os.Looper
import com.mayureshraval.accessnav.protocol.ClusterIcon
import com.mayureshraval.accessnav.protocol.SuzukiFrames
import java.time.LocalTime
import java.util.concurrent.CopyOnWriteArrayList

/** Latest guidance from Google Maps or in-app routing, shared between the listener, the service and the UI. */
data class NavSnapshot(
    val icon: ClusterIcon?,
    /** "maps-icon", "text", "previous", "arrived", "maps-inapp" or "none" - how [icon] was decided. */
    val iconSource: String,
    val metersToTurn: Double?,
    val instruction: String?,
    val remainingMeters: Double?,
    val eta: LocalTime?,
    /** Byte 23: OK normally, REROUTING while Maps recalculates. */
    val status: SuzukiFrames.NavStatus = SuzukiFrames.NavStatus.OK,
    val updatedAt: Long = System.currentTimeMillis(),
    /** True when this snapshot came from external Google Maps notifications rather than in-app routing. */
    val fromExternalGoogleMaps: Boolean = iconSource != SOURCE_INAPP,
    /** Optional destination label (e.g. from "Arriving at X" or external handoff). */
    val destinationHint: String? = null,
    /** Remaining route duration in seconds when provided by the source, or null. */
    val remainingSeconds: Int? = null,
    /** Detected external Google Maps voice state (0=Mute, 1=Alerts, 2=All), or null if unknown. */
    val externalVoiceMode: Int? = null,
    /** Upcoming target road name when no final destination name is present in notifications. */
    val roadHint: String? = null,
) {
    val isInApp: Boolean get() = iconSource == SOURCE_INAPP

    companion object {
        const val SOURCE_INAPP = "maps-inapp"
    }
}

object NavRepository {

    /** Maps removes and reposts its notification mid-route or during app switch; debounce generously. */
    private const val END_DEBOUNCE_MS = 10_000L
    private const val IN_APP_END_HOLD_MS = 6_000L

    private val lock = Any()

    @Volatile var current: NavSnapshot? = null
        private set

    /** Latest snapshot received from external Google Maps notifications while its route is active. */
    @Volatile var latestExternal: NavSnapshot? = null
        private set

    /** Epoch millis when external Google Maps last posted a guidance update. */
    @Volatile var lastExternalUpdateAt: Long = 0L
        private set

    /** Epoch millis when in-app 3D guidance last posted an update. */
    @Volatile var lastInAppUpdateAt: Long = 0L
        private set

    /** True when external Google Maps took over priority from an in-app navigation session. */
    @Volatile var externalOverrideActive: Boolean = false
        private set

    @Volatile private var appInForeground: Boolean = false
    @Volatile private var inAppSessionActive: Boolean = false
    @Volatile private var inAppSessionStartedAt: Long = 0L
    @Volatile var externalTripSeq: Long = 0L
        private set
    @Volatile private var externalRemovalPending: Boolean = false
    @Volatile private var externalHandoffPending: Boolean = false
    @Volatile private var externalDestinationHint: String? = null
    @Volatile private var inAppDestinationHint: String? = null
    @Volatile private var muteActionIntent: PendingIntent? = null
    @Volatile private var alertsActionIntent: PendingIntent? = null
    @Volatile private var unmuteActionIntent: PendingIntent? = null
    @Volatile private var exitNavActionIntent: PendingIntent? = null

    private val listeners = CopyOnWriteArrayList<(NavSnapshot?) -> Unit>()
    private val externalListeners = CopyOnWriteArrayList<(NavSnapshot?) -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private val endRunnable = Runnable {
        var clearedCurrent = false
        synchronized(lock) {
            latestExternal = null
            externalOverrideActive = false
            externalDestinationHint = null
            externalHandoffPending = false
            externalRemovalPending = false
            externalTripSeq++
            muteActionIntent = null
            alertsActionIntent = null
            unmuteActionIntent = null
            exitNavActionIntent = null
            if (current?.fromExternalGoogleMaps == true) {
                current = null
                clearedCurrent = true
            }
        }
        externalListeners.forEach { it(null) }
        if (clearedCurrent) listeners.forEach { it(null) }
    }
    private val inAppEndRunnable = Runnable { clearInApp() }

    /** Tracks whether the in-app Maps HUD is foregrounded so background in-app ticks yield cleanly to Google Maps. */
    fun setAppForeground(foreground: Boolean) {
        synchronized(lock) {
            appInForeground = foreground
        }
    }

    /** Marks the start of an explicit in-app 3D navigation session. */
    fun beginInAppSession(destHint: String? = null) {
        main.removeCallbacks(inAppEndRunnable)
        synchronized(lock) {
            inAppSessionActive = true
            inAppSessionStartedAt = System.currentTimeMillis()
            externalOverrideActive = false
            externalHandoffPending = false
            inAppDestinationHint = destHint?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    /** Marks an explicit handoff to external Google Maps (e.g. "Open in Maps") and preserves any destination label. */
    fun markExternalHandoff(destHint: String? = null) {
        synchronized(lock) {
            externalHandoffPending = true
            externalDestinationHint = destHint?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    fun markExternalRemoved() {
        synchronized(lock) {
            externalRemovalPending = true
        }
    }

    /** True when an active in-app navigation session should yield to external Google Maps. */
    fun shouldYieldInAppToExternal(): Boolean =
        externalOverrideActive || (latestExternal != null && current?.fromExternalGoogleMaps == true)

    fun update(s: NavSnapshot) {
        if (s.fromExternalGoogleMaps) {
            main.removeCallbacks(endRunnable)
            val published: NavSnapshot
            val publishCurrent: Boolean
            synchronized(lock) {
                lastExternalUpdateAt = s.updatedAt
                val prevExt = latestExternal
                val newlyStartedExternal = prevExt == null
                val incomingHint = s.destinationHint?.trim()?.takeIf { it.isNotEmpty() }
                val remJump = prevExt?.remainingMeters != null && s.remainingMeters != null &&
                    kotlin.math.abs(s.remainingMeters - prevExt.remainingMeters) > 500.0
                val hintChanged = incomingHint != null &&
                    !incomingHint.equals(prevExt?.destinationHint, ignoreCase = true)
                val startedNewTrip = newlyStartedExternal ||
                    (externalRemovalPending && (remJump || hintChanged || (s.remainingMeters == null && prevExt?.remainingMeters != null)))
                if (startedNewTrip) {
                    externalTripSeq++
                    if (!externalHandoffPending && incomingHint == null) {
                        externalDestinationHint = null
                    }
                }
                externalRemovalPending = false
                if (incomingHint != null) {
                    externalDestinationHint = incomingHint
                }
                publishCurrent = if (!inAppSessionActive) {
                    true
                } else if (!appInForeground || externalHandoffPending || newlyStartedExternal) {
                    externalOverrideActive = true
                    inAppSessionActive = false
                    if (!externalHandoffPending && incomingHint == null) {
                        // User switched to Google Maps on their own; don't leak stale in-app destination hints.
                        externalDestinationHint = null
                    }
                    externalHandoffPending = false
                    true
                } else {
                    false
                }
                val hintToApply = incomingHint ?: externalDestinationHint
                published = if (hintToApply != null) s.copy(destinationHint = hintToApply) else s.copy(destinationHint = null)
                latestExternal = published
                if (publishCurrent) {
                    current = published
                }
            }
            main.post {
                externalListeners.forEach { it(published) }
                if (publishCurrent) listeners.forEach { it(published) }
            }
            return
        }

        // In-app update ("maps-inapp"): never overwrite an active external Google Maps takeover.
        val effective: NavSnapshot
        synchronized(lock) {
            if (externalOverrideActive) return
            main.removeCallbacks(inAppEndRunnable)
            lastInAppUpdateAt = s.updatedAt
            val hint = s.destinationHint?.trim()?.takeIf { it.isNotEmpty() } ?: inAppDestinationHint
            effective = if (s.destinationHint == null && hint != null) s.copy(destinationHint = hint) else s
            current = effective
        }
        main.post { listeners.forEach { it(effective) } }
    }

    fun scheduleEnd(holdMs: Long = END_DEBOUNCE_MS) {
        main.removeCallbacks(endRunnable)
        main.postDelayed(endRunnable, holdMs)
    }

    /** Schedules end of the in-app navigation session (e.g. after arrival hold) without touching external GMaps. */
    fun scheduleInAppEnd(holdMs: Long = IN_APP_END_HOLD_MS) {
        main.removeCallbacks(inAppEndRunnable)
        main.postDelayed(inAppEndRunnable, holdMs)
    }

    /** Stores notification action PendingIntents exposed by Google Maps for 2-way voice/exit control. */
    fun setExternalActions(
        muteIntent: PendingIntent?,
        alertsIntent: PendingIntent?,
        unmuteIntent: PendingIntent?,
        exitIntent: PendingIntent?,
    ) {
        synchronized(lock) {
            muteActionIntent = muteIntent
            alertsActionIntent = alertsIntent
            unmuteActionIntent = unmuteIntent
            exitNavActionIntent = exitIntent
        }
    }

    /** Sends a stored Google Maps notification sound/mute action if available. */
    fun sendExternalVoiceAction(targetMode: Int): Boolean {
        val intent = synchronized(lock) {
            when (targetMode) {
                0 -> muteActionIntent
                1 -> alertsActionIntent ?: muteActionIntent
                else -> unmuteActionIntent
            }
        } ?: return false
        return runCatching { intent.send(); true }.getOrDefault(false)
    }

    /** Sends Google Maps' notification "Exit navigation" action if available. */
    fun sendExternalExitAction(): Boolean {
        val intent = synchronized(lock) { exitNavActionIntent } ?: return false
        return runCatching { intent.send(); true }.getOrDefault(false)
    }

    /** Clears only the in-app route state, preserving any active external Google Maps session. */
    fun clearInApp() {
        main.removeCallbacks(inAppEndRunnable)
        val nextCurrent: NavSnapshot?
        val notify: Boolean
        synchronized(lock) {
            inAppSessionActive = false
            inAppDestinationHint = null
            if (current?.isInApp == true) {
                nextCurrent = latestExternal
                current = nextCurrent
                notify = true
            } else {
                nextCurrent = current
                notify = false
            }
        }
        if (notify) {
            main.post { listeners.forEach { it(nextCurrent) } }
        }
    }

    fun clear() {
        main.removeCallbacks(endRunnable)
        main.removeCallbacks(inAppEndRunnable)
        synchronized(lock) {
            current = null
            latestExternal = null
            inAppSessionActive = false
            externalOverrideActive = false
            externalHandoffPending = false
            externalDestinationHint = null
            externalRemovalPending = false
            externalTripSeq++
            inAppDestinationHint = null
        }
        main.post {
            listeners.forEach { it(null) }
            externalListeners.forEach { it(null) }
        }
    }

    fun addListener(l: (NavSnapshot?) -> Unit) { listeners.add(l) }
    fun removeListener(l: (NavSnapshot?) -> Unit) { listeners.remove(l) }

    fun addExternalListener(l: (NavSnapshot?) -> Unit) { externalListeners.add(l) }
    fun removeExternalListener(l: (NavSnapshot?) -> Unit) { externalListeners.remove(l) }
}
