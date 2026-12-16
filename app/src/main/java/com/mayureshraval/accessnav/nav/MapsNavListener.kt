package com.mayureshraval.accessnav.nav

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.mayureshraval.accessnav.alerts.Alert
import com.mayureshraval.accessnav.alerts.AlertTracker
import com.mayureshraval.accessnav.alerts.AutoReply
import com.mayureshraval.accessnav.alerts.CallFilter
import com.mayureshraval.accessnav.alerts.ContactNames
import com.mayureshraval.accessnav.alerts.Notice
import com.mayureshraval.accessnav.ble.ClusterLink
import com.mayureshraval.accessnav.media.MusicControl
import com.mayureshraval.accessnav.protocol.ClusterIcon
import com.mayureshraval.accessnav.protocol.SuzukiFrames
import com.mayureshraval.accessnav.service.DashService
import com.mayureshraval.accessnav.util.AppLog
import com.mayureshraval.accessnav.util.Clock
import com.mayureshraval.accessnav.util.Prefs
import com.mayureshraval.accessnav.util.SimHooks
import java.time.LocalTime

/**
 * Reads Google Maps' turn-by-turn notification and publishes it to
 * [NavRepository], and passes call and message notifications on to the dash
 * as alerts. The user grants access once under
 * Settings > Notifications > Device & app notifications / Notification access.
 */
class MapsNavListener : NotificationListenerService() {

    private lateinit var prefs: Prefs
    private var lastIcon: ClusterIcon? = null
    // While Maps says "Rerouting..." its status line is a bare "Arrive ";
    // keep showing the last ETA / remaining distance instead of zeros.
    private var lastEta: LocalTime? = null
    private var lastRemaining: Double? = null
    private var lastRemainingSeconds: Int? = null
    /** Same arrow bitmap -> same answer; Maps reposts the notification every second or so. */
    private val arrowCache = HashMap<Int, ClusterIcon>()
    private var lastLogLine: String? = null

    private val main = Handler(Looper.getMainLooper())
    private val alerts = AlertTracker(
        defaultSmsPackage = { try { Telephony.Sms.getDefaultSmsPackage(this) } catch (_: Exception) { null } },
        skipBusinessSms = { prefs.skipBusinessSms },
        missedSavedOnly = { prefs.missedSavedOnly },
        messagesSavedOnly = { prefs.messagesSavedOnly },
        phoneState = { phoneState() },
        log = { AppLog.d("Calls", it) },
    )
    /** Reject Unknown Callers: who was declined, and which call notifications were already looked at. */
    private val callFilter = CallFilter()
    private val screenedCalls = HashMap<String, Boolean>()
    /** Caller names found for each call notification, by what it carried. */
    private val callerLookups = HashMap<String, Pair<String, ContactNames.Lookup>>()
    private val autoReply by lazy { AutoReply(this, prefs) }

    private val alertTick = object : Runnable {
        override fun run() {
            deliver(alerts.tick(Clock.now()))
            // Quick checks so the dash hears soon after the phone stops ringing.
            if (alerts.hasPending) main.postDelayed(this, 250)
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppLog.attach(this)
        prefs = Prefs(this)
        instance = this
    }

    /**
     * Mayuresh Sim's Fake Alerts: a made-up call or message notice, taken the
     * same way as a real one from here on (auto-reply and Reject Unknown
     * Callers aside, which need a real notification to act on).
     */
    fun fakePosted(n: Notice) = main.post { deliver(alerts.posted(n, Clock.now())) }

    fun fakeRemoved(n: Notice) = main.post { deliver(alerts.removed(n, Clock.now())) }

    override fun onListenerConnected() {
        AppLog.d("Maps", "Notification access active")
        refreshActiveGuidance()
    }

    /** Re-reads currently posted Google Maps navigation notifications and publishes to [NavRepository]. */
    fun refreshActiveGuidance() {
        try {
            val guidance = activeNotifications?.filter { isMapsGuidance(it) }.orEmpty()
            guidance.forEach { handle(it) }
            if (guidance.isEmpty()) RouteWatch.onNoneShown(this)
        } catch (e: Exception) {
            AppLog.d("Maps", "Could not read active notifications: $e")
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (isMapsGuidance(sbn)) {
            handle(sbn)
            return
        }
        val pkg = sbn.packageName
        if (pkg != packageName &&
            (pkg == MusicControl.YT_MUSIC_PKG ||
                sbn.notification.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true)
        ) {
            MusicControl.onMediaNotification(this, pkg, sbn.notification)
        }
        if (!isAllowedAlertSource(sbn)) return
        val n = notice(sbn)
        if (AlertTracker.isWhatsApp(n.pkg) && n.category == AlertTracker.CATEGORY_CALL) {
            val group = sbn.notification.extras.getBoolean(EXTRA_WA_GROUP_CALL)
            AppLog.d(
                "Calls",
                "WhatsApp call notification: type ${n.callType}, group call $group, " +
                    "ongoing ${n.ongoing}, summary ${n.groupSummary}, \"${n.text}\"",
            )
        } else if (AlertTracker.isWhatsApp(n.pkg) && n.category == AlertTracker.CATEGORY_MISSED_CALL) {
            AppLog.d("Calls", "WhatsApp missed-call notification: summary ${n.groupSummary}, \"${n.title}\", \"${n.text}\"")
        }
        if (declineIfUnknown(sbn, n)) return
        autoReply.onNotification(sbn, DashService.linkState == ClusterLink.State.READY)
        deliver(alerts.posted(n, Clock.now()))
    }

    /** Why the last notification went, for the log. */
    private var removeReason = 0

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?, reason: Int) {
        removeReason = reason
        super.onNotificationRemoved(sbn, rankingMap, reason)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (isMapsGuidance(sbn)) {
            AppLog.d("Maps", "Guidance notification removed")
            val arrived = RouteWatch.wasArriving(this)
            RouteWatch.onRemoved(this)
            lastEta = null
            lastRemaining = null
            lastRemainingSeconds = null
            lastIcon = null
            NavRepository.markExternalRemoved()
            if (arrived) {
                // Maps pulls its notification the moment you arrive, so the
                // dash never gets the destination icon. Hold it here instead.
                AppLog.d("Maps", "Arrived: holding the destination screen")
                NavRepository.update(
                    NavSnapshot(
                        icon = ClusterIcon.DESTINATION,
                        iconSource = "arrived",
                        metersToTurn = 0.0,
                        instruction = "Arrived",
                        remainingMeters = 0.0,
                        eta = null,
                        status = SuzukiFrames.NavStatus.ARRIVED,
                        fromExternalGoogleMaps = true,
                        remainingSeconds = 0,
                    ),
                )
                NavRepository.scheduleEnd(ARRIVAL_HOLD_MS)
            } else {
                NavRepository.scheduleEnd()
            }
        } else if (isAllowedAlertSource(sbn)) {
            val n = notice(sbn)
            if (n.category == AlertTracker.CATEGORY_CALL) {
                AppLog.d("Calls", "Call notification removed (${reasonName(removeReason)}), phone ${phoneState().name.lowercase()}")
            }
            callerLookups.remove(sbn.key)
            if (screenedCalls.remove(sbn.key) == true) return
            deliver(alerts.removed(n, Clock.now()))
        }
    }

    /**
     * Privacy gate: only allow WhatsApp and phone/call notifications.
     * All SMS/MMS apps (including OTPs) and unrelated apps are ignored here
     * before reading any notification extras, title, or message body.
     */
    private fun isAllowedAlertSource(sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName
        if (pkg == packageName) return false
        val defaultSms = try { Telephony.Sms.getDefaultSmsPackage(this) } catch (_: Exception) { null }
        if (pkg in AlertTracker.SMS_PACKAGES || pkg == defaultSms) return false
        if (AlertTracker.isWhatsApp(pkg) || pkg in AlertTracker.PHONE_PACKAGES) return true
        val cat = sbn.notification.category
        return cat == AlertTracker.CATEGORY_CALL || cat == AlertTracker.CATEGORY_MISSED_CALL
    }

    override fun onDestroy() {
        if (instance == this) instance = null
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---- calls and messages ----------------------------------------------

    private fun notice(sbn: StatusBarNotification): Notice {
        val n = sbn.notification
        val e = n.extras
        val person = callPerson(e)
        val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val isCall = n.category == AlertTracker.CATEGORY_CALL || n.category == AlertTracker.CATEGORY_MISSED_CALL
        val lookup = if (isCall && !AlertTracker.isWhatsApp(sbn.packageName)) callerLookup(sbn, person, title) else null
        return Notice(
            key = sbn.key,
            pkg = sbn.packageName,
            category = n.category,
            callType = e.getInt(EXTRA_CALL_TYPE, 0),
            callPerson = person?.name?.toString(),
            title = title,
            text = e.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            ongoing = sbn.isOngoing,
            groupSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0,
            savedName = lookup?.name,
            number = lookup?.number,
            contactsChecked = lookup?.checked == true,
        ).let { if (AlertTracker.isWhatsApp(sbn.packageName) && !isCall) withChat(it, n) else it }
    }

    private val chatLogged = HashSet<String>()

    /** WhatsApp: the group's name and the sender's number, from the chat style of the notification. */
    private fun withChat(base: Notice, n: Notification): Notice = try {
        val e = n.extras
        val group = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        val title = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        @Suppress("DEPRECATION")
        val messages = e.getParcelableArray(Notification.EXTRA_MESSAGES)
        val last = messages?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }?.lastOrNull()
        val person = last?.senderPerson
        // The last message is your own, e.g. an auto-reply WhatsApp added to the chat.
        val me = if (android.os.Build.VERSION.SDK_INT >= 33) {
            e.getParcelable(Notification.EXTRA_MESSAGING_PERSON, android.app.Person::class.java)
        } else {
            @Suppress("DEPRECATION")
            e.getParcelable<android.app.Person>(Notification.EXTRA_MESSAGING_PERSON)
        }
        val fromMe = last != null && (
            (person == null && last.sender == null) ||
                (person != null && me != null && person.name?.toString() == me.name?.toString() && person.key == me.key)
            )
        val ids = listOfNotNull(person?.key, person?.uri)
        val number = ids.firstNotNullOfOrNull { phoneFromChatId(it) }
        // For the log: what kind of sender id WhatsApp gave, never the id itself.
        val kind = when {
            number != null -> "number"
            ids.any { it.endsWith("@lid") } -> "private id"
            ids.isNotEmpty() -> "other id (" + ids.joinToString { idShape(it) } + ")"
            else -> "none"
        }
        if (chatLogged.add("${base.key}|$kind")) {
            if (chatLogged.size > 50) chatLogged.clear()
            AppLog.d("Messages", "WhatsApp ${if (group) "group" else "chat"}: sender id is $kind")
        }
        base.copy(groupName = title, isGroup = group, senderNumber = number, fromMe = fromMe)
    } catch (_: Exception) {
        base
    }

    /** What an id looks like, without what's in it: "12 digits@c.us", "tel:", "letters". */
    private fun idShape(id: String): String {
        val scheme = id.substringBefore(':', "").takeIf { it.isNotEmpty() && it.all(Char::isLetter) }
        if (scheme != null) return "$scheme:"
        val head = id.substringBefore('@')
        val domain = id.substringAfter('@', "").let { if (it.isEmpty()) "" else "@$it" }
        val digits = head.count { it.isDigit() }
        return if (digits == head.length && digits > 0) "$digits digits$domain" else "${head.length} chars$domain"
    }

    /** "919876543210@s.whatsapp.net" or "tel:+91…" -> "+919876543210"; other ids aren't numbers. */
    private fun phoneFromChatId(id: String): String? {
        val digits = when {
            id.endsWith("@s.whatsapp.net") || id.endsWith("@c.us") -> id.substringBefore('@')
            id.startsWith("tel:", ignoreCase = true) -> android.net.Uri.decode(id.substring(4))
            else -> return null
        }.filter { it.isDigit() || it == '+' }
        if (digits.count { it.isDigit() } !in 6..15) return null
        return if (digits.startsWith("+")) digits else "+$digits"
    }

    /**
     * The saved contact name for a phone call, looked up once per call
     * notification and again only when what it carries changes (the phone
     * app updates it while ringing).
     */
    private fun callerLookup(sbn: StatusBarNotification, person: Person?, title: String?): ContactNames.Lookup {
        val uris = (listOfNotNull(person?.uri) + peopleUris(sbn.notification.extras)).distinct()
        val sig = "${uris.joinToString()}|$title|${ContactNames.allowed(this)}"
        callerLookups[sbn.key]?.let { (s, l) -> if (s == sig) return l }
        val l = ContactNames.lookup(this, uris, title)
        if (callerLookups.size > 20) callerLookups.clear()
        callerLookups[sbn.key] = sig to l
        AppLog.d("Calls", "Caller name from ${l.source}")
        return l
    }

    @Suppress("DEPRECATION")
    private fun peopleUris(e: android.os.Bundle): List<String> = try {
        val list = if (android.os.Build.VERSION.SDK_INT >= 33) {
            e.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST, Person::class.java)
        } else {
            e.getParcelableArrayList<Person>(Notification.EXTRA_PEOPLE_LIST)
        }
        list.orEmpty().mapNotNull { it.uri } + e.getStringArray(Notification.EXTRA_PEOPLE).orEmpty().toList()
    } catch (_: Exception) { emptyList() }

    /** Ringing or on a call, from Android's audio mode; needs no permission. */
    private fun phoneState(): AlertTracker.PhoneState = SimHooks.fakePhoneState ?: try {
        when (getSystemService(android.media.AudioManager::class.java)?.mode) {
            android.media.AudioManager.MODE_RINGTONE -> AlertTracker.PhoneState.RINGING
            android.media.AudioManager.MODE_IN_CALL,
            android.media.AudioManager.MODE_IN_COMMUNICATION,
            -> AlertTracker.PhoneState.IN_CALL
            else -> AlertTracker.PhoneState.IDLE
        }
    } catch (_: Exception) {
        AlertTracker.PhoneState.IDLE
    }

    private fun reasonName(r: Int): String = when (r) {
        REASON_CLICK -> "tapped"
        REASON_CANCEL -> "swiped"
        REASON_CANCEL_ALL -> "cleared"
        REASON_APP_CANCEL -> "by the phone app"
        REASON_APP_CANCEL_ALL -> "by the phone app"
        REASON_LISTENER_CANCEL -> "by Mayuresh Nav"
        REASON_SNOOZED -> "snoozed"
        REASON_GROUP_SUMMARY_CANCELED -> "group cleared"
        else -> "reason $r"
    }

    @Suppress("DEPRECATION")
    private fun callPerson(e: android.os.Bundle): Person? = try {
        if (android.os.Build.VERSION.SDK_INT >= 33) e.getParcelable(EXTRA_CALL_PERSON, Person::class.java)
        else e.getParcelable(EXTRA_CALL_PERSON) as? Person
    } catch (_: Exception) { null }

    /**
     * Reject Unknown Callers: an incoming phone call (not WhatsApp) from a
     * number not in the contacts is declined with the phone app's own
     * Decline button. True if it was, so nothing about it goes to the dash.
     */
    private fun declineIfUnknown(sbn: StatusBarNotification, n: Notice): Boolean {
        screenedCalls[sbn.key]?.let { return it }
        if (!prefs.rejectUnknown) return false
        if (n.category != AlertTracker.CATEGORY_CALL || AlertTracker.isWhatsApp(n.pkg)) return false
        if (n.pkg !in AlertTracker.PHONE_PACKAGES && n.callType == 0) return false
        val incoming = n.callType == AlertTracker.TYPE_INCOMING || (n.callType == 0 && !n.ongoing)
        if (!incoming) return false
        if (!prefs.rejectAlways && DashService.linkState != ClusterLink.State.READY) return false
        val caller = n.screenName()
        val decline = callFilter.shouldDecline(caller, prefs.rejectAllowRepeat, Clock.now())
        screenedCalls[sbn.key] = decline
        if (!decline) {
            if (CallFilter.isUnknown(caller)) AppLog.d("Calls", "Unknown caller rang again, let through")
            return false
        }
        val intent = declineIntent(sbn.notification)
        if (intent == null) {
            AppLog.d("Calls", "Unknown caller, but ${n.pkg} has no Decline button to press")
            screenedCalls[sbn.key] = false
            return false
        }
        return try {
            intent.send()
            AppLog.d("Calls", "Declined an unknown caller")
            if (prefs.rejectShowOnDash) DashService.instance?.showRejectedCall()
            true
        } catch (e: Exception) {
            AppLog.d("Calls", "Could not decline: $e")
            screenedCalls[sbn.key] = false
            false
        }
    }

    /** The phone app's Decline action: the CallStyle one, else a button labelled Decline or Reject. */
    @Suppress("DEPRECATION")
    private fun declineIntent(n: Notification): android.app.PendingIntent? {
        try {
            val cs = if (android.os.Build.VERSION.SDK_INT >= 33) {
                n.extras.getParcelable(EXTRA_DECLINE_INTENT, android.app.PendingIntent::class.java)
            } else {
                n.extras.getParcelable(EXTRA_DECLINE_INTENT) as? android.app.PendingIntent
            }
            if (cs != null) return cs
        } catch (_: Exception) {
        }
        return n.actions?.firstOrNull { a -> DECLINE_WORDS.containsMatchIn(a.title?.toString().orEmpty()) }?.actionIntent
    }

    private fun deliver(list: List<Alert>) {
        if (alerts.hasPending) {
            main.removeCallbacks(alertTick)
            main.postDelayed(alertTick, 250)
        }
        for (a in list) {
            // The phone app's own missed-call notice for a call we declined.
            if (a is Alert.Missed && !a.whatsapp && callFilter.recentlyDeclined(a.caller, Clock.now())) continue
            val wanted = when (a) {
                is Alert.Ringing, is Alert.Answered, is Alert.Missed, Alert.ClearMissed -> prefs.callAlerts
                is Alert.Message, Alert.ClearMessages -> prefs.messageAlerts
            }
            if (!wanted) continue
            AppLog.d("Alert", a.toString())
            DashService.sendAlert(a, prefs.parkedFor(a))
        }
    }

    private fun isMapsGuidance(sbn: StatusBarNotification): Boolean =
        sbn.packageName == MapsIconTemplates.MAPS_PKG &&
            (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 &&
            (sbn.notification.category == Notification.CATEGORY_NAVIGATION || sbn.isOngoing)

    private fun handle(sbn: StatusBarNotification) {
        val e = sbn.notification.extras
        val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = e.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: e.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val sub = e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
            ?: e.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString()
        val critical = e.getCharSequence(EXTRA_SHORT_CRITICAL_TEXT)?.toString()
        val extraLines = collectExtraLines(e, sbn.notification.tickerText?.toString())
        val lht = prefs.leftHandTraffic

        val parsed = NavText.parse(title, text, sub, critical, LocalTime.now(), lht, extraLines)
        logExtrasIfNew(e)

        // The text wins when it has a distance; otherwise use the progress bar.
        val (barToTurn, barRemaining) = NavText.fromProgress(
            e.getInt(Notification.EXTRA_PROGRESS, 0),
            e.getInt(Notification.EXTRA_PROGRESS_MAX, 0),
            progressPoints(e),
        )
        val toTurn = parsed.metersToTurn ?: barToTurn
        val remaining = parsed.remainingMeters ?: barRemaining
        val remSeconds = parsed.remainingSeconds ?: parseDurationSeconds(sub)
        if (sbn.notification.category != Notification.CATEGORY_NAVIGATION &&
            toTurn == null && remaining == null && parsed.eta == null &&
            parsed.textIcon == null && !parsed.rerouting && remSeconds == null
        ) {
            return
        }
        val voiceState = inspectMapsActions(sbn.notification)
        RouteWatch.onPosted(this, title)

        var source = "none"
        var icon: ClusterIcon? = null

        val sig = largeIconSignature(sbn)
        if (sig != null) {
            val key = sig.cells.contentHashCode()
            val cachedIcon = arrowCache[key]
            if (cachedIcon != null) {
                icon = cachedIcon
                source = "maps-icon"
            } else {
                val m = MapsIconTemplates.matcher(this).match(sig)
                if (m != null && m.distance <= IconMatcher.MAX_DISTANCE && m.margin >= IconMatcher.MIN_MARGIN) {
                    icon = m.icon
                    source = "maps-icon"
                    if (arrowCache.size > 64) arrowCache.clear()
                    arrowCache[key] = m.icon
                    AppLog.d("Maps", "Arrow ${m.drawableName} -> ${m.icon.label} (d=%.3f, margin=%.3f)".format(m.distance, m.margin))
                } else if (m != null) {
                    AppLog.d("Maps", "Arrow unsure: best ${m.drawableName} d=%.3f margin=%.3f".format(m.distance, m.margin))
                }
            }
        }
        // Maps draws a plain "depart" arrow for "Head northeast"; the dash has
        // a compass arrow for it, as the Suzuki app shows.
        if (parsed.textIcon != null && ClusterIcon.compassDegrees(parsed.textIcon) != null) {
            icon = parsed.textIcon
            source = "text"
        }
        if (icon == null && parsed.textIcon != null) {
            icon = parsed.textIcon
            source = "text"
        }
        if (icon == null && lastIcon != null) {
            icon = lastIcon
            source = "previous"
        }
        if (icon != null) lastIcon = icon

        // Maps reposts every second or so: log only what changed.
        val logLine = "title=\"$title\" text=\"$text\" sub=\"$sub\" -> ${icon?.label} [$source]"
        if (logLine != lastLogLine) {
            AppLog.d("Maps", logLine)
            lastLogLine = logLine
        }
        val destHint = extractDestinationHint(title, text, extraLines) ?: parsed.destinationName
        val roadHint = if (destHint == null) parsed.locationHint else null
        NavRepository.update(
            NavSnapshot(
                icon = icon,
                iconSource = source,
                metersToTurn = toTurn,
                instruction = parsed.instruction,
                remainingMeters = (remaining ?: lastRemaining).also { lastRemaining = it },
                eta = (parsed.eta ?: lastEta).also { lastEta = it },
                // Only REROUTING here. The destination icon shows during
                // the final approach too, so ARRIVED is set only on real
                // arrival, below in onNotificationRemoved.
                status = if (parsed.rerouting) SuzukiFrames.NavStatus.REROUTING else SuzukiFrames.NavStatus.OK,
                fromExternalGoogleMaps = true,
                destinationHint = destHint,
                remainingSeconds = (remSeconds ?: lastRemainingSeconds).also { lastRemainingSeconds = it },
                externalVoiceMode = voiceState,
                roadHint = roadHint,
            ),
        )
    }

    private fun collectExtraLines(e: android.os.Bundle, ticker: String?): List<String> {
        val out = ArrayList<String>(6)
        for (k in listOf(
            Notification.EXTRA_BIG_TEXT,
            Notification.EXTRA_INFO_TEXT,
            Notification.EXTRA_SUMMARY_TEXT,
            Notification.EXTRA_CONVERSATION_TITLE,
        )) {
            e.getCharSequence(k)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
        }
        @Suppress("DEPRECATION")
        val lines = e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        lines?.forEach { cs -> cs?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it } }
        ticker?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
        return out.distinct()
    }

    private fun inspectMapsActions(n: Notification): Int? {
        val actions = n.actions
        if (actions.isNullOrEmpty()) {
            NavRepository.setExternalActions(null, null, null, null)
            return null
        }
        var muteIntent: PendingIntent? = null
        var alertsIntent: PendingIntent? = null
        var unmuteIntent: PendingIntent? = null
        var exitIntent: PendingIntent? = null
        for (a in actions) {
            val t = a.title?.toString()?.trim().orEmpty()
            if (t.isEmpty()) continue
            when {
                EXIT_WORDS.containsMatchIn(t) -> exitIntent = a.actionIntent
                UNMUTE_WORDS.containsMatchIn(t) -> unmuteIntent = a.actionIntent
                ALERTS_WORDS.containsMatchIn(t) -> alertsIntent = a.actionIntent
                MUTE_WORDS.containsMatchIn(t) -> muteIntent = a.actionIntent
            }
        }
        NavRepository.setExternalActions(muteIntent, alertsIntent, unmuteIntent, exitIntent)
        return when {
            unmuteIntent != null -> Prefs.VOICE_MUTE
            alertsIntent != null && muteIntent == null -> Prefs.VOICE_ALERTS
            muteIntent != null -> Prefs.VOICE_ALL
            else -> null
        }
    }

    private fun parseDurationSeconds(sub: String?): Int? {
        if (sub.isNullOrBlank()) return null
        val hours = DURATION_HOURS.find(sub)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val mins = DURATION_MINS.find(sub)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        if (hours == 0 && mins == 0) return null
        return (hours * 3600) + (mins * 60)
    }

    private fun extractDestinationHint(title: String?, text: String?, extras: List<String>): String? {
        for (candidate in listOfNotNull(title, text) + extras) {
            val m = ARRIVING_AT.find(candidate.trim())
            if (m != null) {
                val place = m.groupValues[1].trim()
                if (place.isNotEmpty()) return place
            }
        }
        return null
    }

    private var lastExtrasKeys: Set<String> = emptySet()
    private var pointsLogged = false

    /**
     * Positions of the ProgressStyle points (one per maneuver). Stored by
     * the framework as a list of Bundles under "android.progressPoints",
     * each with an int "position". Read defensively; the first point is
     * logged for diagnostics.
     */
    @Suppress("DEPRECATION")
    private fun progressPoints(e: android.os.Bundle): List<Int> = try {
        val raw = e.get(EXTRA_PROGRESS_POINTS)
        val bundles: List<android.os.Bundle> = when (raw) {
            is List<*> -> raw.filterIsInstance<android.os.Bundle>()
            is Array<*> -> raw.filterIsInstance<android.os.Bundle>()
            else -> emptyList()
        }
        if (!pointsLogged && bundles.isNotEmpty()) {
            pointsLogged = true
            val first = bundles.first()
            AppLog.d("Maps", "progress points: ${bundles.size}, first: " +
                first.keySet().joinToString(", ") { k -> "$k=${first.get(k)}" })
        }
        bundles.mapNotNull { b -> b.get("position") as? Int }
    } catch (ex: Exception) {
        AppLog.d("Maps", "Could not read progress points: $ex")
        emptyList()
    }

    /**
     * Logs every text field of the Maps notification whenever a key appears
     * that was not there before. Maps keeps moving the remaining distance
     * around, so this shows where it went.
     */
    @Suppress("DEPRECATION") // Bundle.get: we want every value, whatever its type.
    private fun logExtrasIfNew(e: android.os.Bundle) {
        val keys = e.keySet().toSet()
        if (keys == lastExtrasKeys) return
        lastExtrasKeys = keys
        val dump = keys.sorted().joinToString("; ") { k ->
            when (val v = e.get(k)) {
                is CharSequence, is Number, is Boolean -> "$k=$v"
                is List<*> -> "$k=[${v.size} x ${v.firstOrNull()?.javaClass?.simpleName}]"
                is Array<*> -> "$k=[${v.size} x ${v.firstOrNull()?.javaClass?.simpleName}]"
                null -> "$k=null"
                else -> "$k=<${v.javaClass.simpleName}>"
            }
        }
        AppLog.d("Maps", "extras: $dump")
    }

    private fun largeIconSignature(sbn: StatusBarNotification): IconSignature? {
        val icon = sbn.notification.getLargeIcon() ?: return null
        return try {
            val d = icon.loadDrawable(this) ?: return null
            val size = 96
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, size, size)
            d.draw(Canvas(bmp))
            MapsIconTemplates.signatureOf(bmp).also { bmp.recycle() }
        } catch (e: Exception) {
            AppLog.d("Maps", "Could not read arrow: $e")
            null
        }
    }

    companion object {
        /** How long the "Destination reached" screen stays up after arrival. */
        private const val ARRIVAL_HOLD_MS = 7_000L

        /** The running listener, while notification access is on. */
        @Volatile var instance: MapsNavListener? = null
            private set

        /** Safe trigger from UI resume to pull any active Google Maps guidance notification immediately, rebinding if OEM killed the listener. */
        fun refreshActive(context: Context? = null) {
            val l = instance
            if (l == null) {
                if (context != null) {
                    runCatching {
                        requestRebind(ComponentName(context.applicationContext, MapsNavListener::class.java))
                    }
                }
                return
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                l.refreshActiveGuidance()
            } else {
                l.main.post { l.refreshActiveGuidance() }
            }
        }

        /** Notification.Builder.setShortCriticalText (Android 16). */
        const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"

        /** WhatsApp's own extra on its call notifications: a group call. */
        const val EXTRA_WA_GROUP_CALL = "isGroupCall"

        /** Notification.ProgressStyle points (Android 16). */
        const val EXTRA_PROGRESS_POINTS = "android.progressPoints"

        /** Notification.CallStyle (Android 12). */
        const val EXTRA_CALL_TYPE = "android.callType"
        const val EXTRA_CALL_PERSON = "android.callPerson"
        /** Notification.CallStyle's Decline button. */
        const val EXTRA_DECLINE_INTENT = "android.declineIntent"
        private val DECLINE_WORDS = Regex("""(?i)\b(decline|reject|dismiss)\b|अस्वीकार|रिजेक्ट""")
        private val MUTE_WORDS = Regex("""(?i)\b(mute|sound\s*off|turn\s+off\s+voice|silence)\b""")
        private val UNMUTE_WORDS = Regex("""(?i)\b(unmute|sound\s*on|turn\s+on\s+voice|voice\s*on)\b""")
        private val ALERTS_WORDS = Regex("""(?i)\balerts?\s*(only)?\b""")
        private val EXIT_WORDS = Regex("""(?i)\b(exit\s*navigation|exit|stop\s*navigation)\b""")
        private val DURATION_HOURS = Regex("""(\d+)\s*(?:hr|hrs|hour|hours|h)\b""", RegexOption.IGNORE_CASE)
        private val DURATION_MINS = Regex("""(\d+)\s*(?:min|mins|minute|minutes)\b""", RegexOption.IGNORE_CASE)
        private val ARRIVING_AT = Regex("""^arriving\s+at\s+(.+)$""", RegexOption.IGNORE_CASE)
    }
}
