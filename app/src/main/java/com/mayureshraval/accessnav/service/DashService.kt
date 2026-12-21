package com.mayureshraval.accessnav.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateFormat
import com.mayureshraval.accessnav.R
import com.mayureshraval.accessnav.alerts.Alert
import com.mayureshraval.accessnav.alerts.ParkedAlerts
import com.mayureshraval.accessnav.ble.ClusterLink
import com.mayureshraval.accessnav.fuel.FuelStore
import com.mayureshraval.accessnav.fuel.Refill
import com.mayureshraval.accessnav.maint.MaintNotifier
import com.mayureshraval.accessnav.maint.MaintStore
import com.mayureshraval.accessnav.nav.NavRepository
import com.mayureshraval.accessnav.nav.NavSnapshot
import com.mayureshraval.accessnav.nav.RouteWatch
import com.mayureshraval.accessnav.protocol.BikeData
import com.mayureshraval.accessnav.protocol.ClusterIcon
import com.mayureshraval.accessnav.protocol.ClusterModel
import com.mayureshraval.accessnav.protocol.ClusterModels
import com.mayureshraval.accessnav.protocol.DashDistance
import com.mayureshraval.accessnav.protocol.EngineState
import com.mayureshraval.accessnav.protocol.SuzukiFrames
import com.mayureshraval.accessnav.thermal.ThermalSession
import com.mayureshraval.accessnav.thermal.Thermals
import com.mayureshraval.accessnav.trips.DropJudge
import com.mayureshraval.accessnav.trips.DropWatch
import com.mayureshraval.accessnav.trips.TripLog
import com.mayureshraval.accessnav.ui.MainActivity
import com.mayureshraval.accessnav.util.AppLog
import com.mayureshraval.accessnav.util.Clock
import com.mayureshraval.accessnav.util.Prefs
import com.mayureshraval.accessnav.util.SimHooks
import com.mayureshraval.accessnav.widget.RangeWidget
import java.time.LocalTime
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Keeps the link to the cluster and feeds it, with the same timing as Suzuki
 * Ride Connect:
 *  - after connecting, the hello frame 4 times, 200 ms apart
 *  - while navigating, the nav frame every 200 ms
 *  - the status/clock frame every 2 s
 *  - when navigation ends, the nav frame with the active flag cleared, 10 times
 */
class DashService : Service(), ClusterLink.Listener {

    private lateinit var prefs: Prefs
    private lateinit var link: ClusterLink
    private val main = Handler(Looper.getMainLooper())

    private var tick = 0
    private var helloLeft = 0
    private var endFramesLeft = 0
    private var navWasActive = false
    /** A Maps route reached the dash since the last clear (for the log only). */
    private var routeShown = false
    /** Dash Test frame (an icon or test text) and until when to show it. */
    private var testFrame: ((ClusterModel) -> ByteArray)? = null
    private var testUntil = 0L
    /** Startup animation: ticks to wait after the hello, then frames left to show. */
    private var splashWait = 0
    private var splashLeft = 0
    private var greetingPending = false

    private var testWeather = SuzukiFrames.Weather.NONE
    private var testWeatherUntil = 0L

    /** The text on the dash's call screen right now (greeting or alert), if any. */
    private var retries = 0
    /** When the bike was last lost (or the search began); 0 while connected. */
    private var lostAt = 0L
    /** In battery-saving mode, alternate a quick direct try with a quiet wait. */
    private var directTurn = true
    private var slowLogged = false
    private var deepLogged = false
    private var lastConnectWasBackground = false
    /** Initial connection attempts must not leave a foreground search running indefinitely. */
    private var connectedOnceThisService = false
    private var initialSearchTimerStarted = false
    private var initialSearchExpired = false
    private val initialSearchTimeout = Runnable {
        if (!connectedOnceThisService && link.state != ClusterLink.State.READY) {
            initialSearchExpired = true
            main.removeCallbacks(connectTimeout)
            AppLog.d("Dash", "No bike connected within 60 seconds; stopping the initial search")
            link.disconnect()
            stopSelf()
        }
    }
    private var lastNavHex: String? = null
    private var statusLogged = false
    /** Status frames still to send with the "clear" flags set. */
    private var clearSmsLeft = 0
    private var clearMissedLeft = 0

    /** A direct connect that hangs is abandoned after this and retried. */
    private val connectTimeout = Runnable {
        when (link.state) {
            ClusterLink.State.CONNECTING -> {
                AppLog.d("Dash", if (lastConnectWasBackground) "Still no bike, trying directly" else "Bike not answering, retrying")
                link.disconnect()
            }
            // e.g. Bluetooth was off: the link never left DISCONNECTED, so
            // nothing else would schedule another attempt.
            ClusterLink.State.DISCONNECTED -> if (prefs.autoConnect) connectIfNeeded()
            ClusterLink.State.READY -> Unit
        }
    }

    /** The bike went off or a ride started or ended: the notification says so. */
    private val tripListener: () -> Unit = { main.post { updateNotification() } }

    private val navListener: (NavSnapshot?) -> Unit = { nav ->
        updateNotification()
        // A route starting wakes the loop at once instead of at the next minute.
        if (nav != null && !loopFast) wake()
    }

    /**
     * Follows the phone's Bluetooth switch. When it goes off the link is
     * closed straight away (Android doesn't always report the drop, which
     * left the app looking connected); when it comes back on, the app
     * reconnects by itself.
     */
    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> main.post { onBluetoothOff() }
                BluetoothAdapter.STATE_ON -> main.post { onBluetoothOn() }
            }
        }
    }

    /** Latest fuel, ODO and trip readings from the dash, while connected. */
    @Volatile private var bike: BikeData? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppLog.attach(this)
        prefs = Prefs(this)
        link = ClusterLink(this, this)
        instance = this
        lostAt = System.currentTimeMillis()
        bluetoothOff = !isBluetoothOn()
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(bluetoothReceiver, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(bluetoothReceiver, filter)
        NavRepository.addListener(navListener)
        TripLog.addListener(tripListener)
        TripLog.finishIfIdle(this)
        Wake.rewatch(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (!connectedOnceThisService && !initialSearchExpired && !initialSearchTimerStarted) {
            initialSearchTimerStarted = true
            main.postDelayed(initialSearchTimeout, INITIAL_SEARCH_TIMEOUT_MS)
        }
        connectIfNeeded()
        return START_STICKY
    }

    override fun onDestroy() {
        DropWatch.cancel()
        main.removeCallbacks(initialSearchTimeout)
        SimHooks.onDashGone?.invoke()
        bikeOffForAlerts()
        if (bike != null) {
            TripLog.onDisconnected(this)
            com.mayureshraval.accessnav.trips.Parking.onBikeOff(this)
        }
        instance = null
        try { unregisterReceiver(bluetoothReceiver) } catch (_: Exception) {}
        main.removeCallbacksAndMessages(null)
        NavRepository.removeListener(navListener)
        TripLog.removeListener(tripListener)
        link.release()
        notifyState()
        RangeWidget.refresh(this)
        super.onDestroy()
    }

    // ---- connection -------------------------------------------------------

    private fun isBluetoothOn(): Boolean =
        (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.isEnabled == true

    private fun onBluetoothOff() {
        if (bluetoothOff) return
        bluetoothOff = true
        AppLog.d("Dash", "Bluetooth turned off, waiting for it to come back")
        main.removeCallbacks(connectTimeout)
        link.disconnect()
        updateNotification()
        notifyState()
    }

    private fun onBluetoothOn() {
        if (!bluetoothOff) return
        bluetoothOff = false
        retries = 0
        lostAt = System.currentTimeMillis()
        slowLogged = false
        deepLogged = false
        directTurn = true
        AppLog.d("Dash", "Bluetooth back on, reconnecting")
        // Give the Bluetooth stack a moment to settle.
        main.postDelayed({ connectIfNeeded() }, 1_500)
        updateNotification()
        notifyState()
    }

    /** True while Wake On Ignition is being set up: the dash only shows up in Android's list when nothing is connected to it. */
    private var setupHold = false
    private val releaseHold = Runnable { holdForSetup(false) }
    private var bondLogged = false

    private fun connectIfNeeded() {
        if (initialSearchExpired || link.state != ClusterLink.State.DISCONNECTED) return
        if (bluetoothOff || setupHold) return
        // Mayuresh Sim pairs with the phone playing the dash on purpose (see SimChecks).
        if (isBikeBonded(this) && !bondLogged && !SimHooks.isSim) {
            AppLog.d("Dash", "The bike is paired in Android's Bluetooth settings; the dash refuses the app while it is. Forget it there.")
            bondLogged = true
        }
        val addr = prefs.clusterAddress
        if (addr == null) {
            AppLog.d("Dash", "No cluster chosen yet")
            return
        }
        if (!hasConnectPermission(this)) {
            AppLog.d("Dash", "Bluetooth permission missing")
            return
        }
        // For the first minutes after losing the bike: direct connects,
        // retried with backoff (see onStateChanged), so short stops reconnect
        // quickly. After that, to spare the battery while the bike is parked,
        // Android's low-power background connect waits for it, with a quick
        // direct try every couple of minutes (the background connect alone
        // can take minutes to notice the bike).
        // ...except while a dash lost mid-ride may come back any moment.
        val slow = isSaving() && !TripLog.dashLost && !DropWatch.watching
        // Wake On Ignition: Android watches for the bike, so stop until it does.
        // ...but not while a Maps route is open: the notification shows the way left.
        if (slow && prefs.autoConnect && Wake.isSetUp(this) && !RouteWatch.isOpen(this)) {
            AppLog.d("Dash", "No bike for ${FAST_WINDOW_MS / 60_000} min, sleeping until Android sees it again")
            link.disconnect()
            stopSelf()
            return
        }
        // Deep sleep: after an hour parked, only Android's low-power wait.
        val deep = lostAt > 0 && System.currentTimeMillis() - lostAt > DEEP_SLEEP_MS
        if (slow && !slowLogged) {
            AppLog.d("Dash", "No bike for ${FAST_WINDOW_MS / 60_000} min, saving battery: waiting quietly, quick check every 2 min")
            slowLogged = true
        }
        if (deep && !deepLogged) {
            AppLog.d("Dash", "No bike for ${DEEP_SLEEP_MS / 60_000} min, deep sleep: low-power wait only")
            deepLogged = true
        }
        // Mayuresh Sim: the simulated dash moves address, so find it by name first.
        SimHooks.findDash?.let { find ->
            if (simSearching) return
            simSearching = true
            find { found ->
                main.post {
                    simSearching = false
                    if (link.state != ClusterLink.State.DISCONNECTED || instance == null) return@post
                    if (found != null && !found.equals(prefs.clusterAddress, ignoreCase = true)) {
                        AppLog.d("Sim", "Mayuresh Dash Sim is now at $found")
                        prefs.clusterAddress = found
                    }
                    lastConnectWasBackground = false
                    link.connect(found ?: addr, background = false)
                    main.removeCallbacks(connectTimeout)
                    main.postDelayed(connectTimeout, CONNECT_TIMEOUT_MS)
                }
            }
            return
        }
        val background = slow && (deep || !directTurn)
        if (slow) directTurn = !directTurn
        lastConnectWasBackground = background
        link.connect(addr, background = background)
        main.removeCallbacks(connectTimeout)
        main.postDelayed(connectTimeout, if (background) SLOW_WAIT_MS else CONNECT_TIMEOUT_MS)
    }

    /** Mayuresh Sim is looking for the simulated dash (see [SimHooks.findDash]). */
    private var simSearching = false

    private fun isSaving(): Boolean =
        lostAt > 0 && System.currentTimeMillis() - lostAt > FAST_WINDOW_MS

    override fun onStateChanged(state: ClusterLink.State) {
        main.post {
            AppLog.d("Dash", "Link $state")
            when (state) {
                ClusterLink.State.READY -> {
                    connectedOnceThisService = true
                    main.removeCallbacks(initialSearchTimeout)
                    main.removeCallbacks(connectTimeout)
                    onBike = true
                    // After the welcome and greeting have had their turn.
                    main.removeCallbacks(showOwed)
                    main.postDelayed(showOwed, OWED_DELAY_MS)
                    DropWatch.cancel()
                    main.removeCallbacks(lostGiveUp)
                    if (TripLog.dashLost) AppLog.d("Dash", "Dash is back, the ride carries on")
                    lastReadingAt = SystemClock.elapsedRealtime()
                    main.removeCallbacks(silentCheck)
                    main.postDelayed(silentCheck, SILENT_CHECK_MS)
                    retries = 0
                    lostAt = 0
                    slowLogged = false
                    deepLogged = false
                    directTurn = true
                    lastNavHex = null
                    statusLogged = false
                    helloLeft = 4
                    tick = 0
                    statusAt = 0L
                    main.removeCallbacks(loop)
                    main.post(loop)
                }
                ClusterLink.State.DISCONNECTED -> {
                    if (lostAt == 0L) lostAt = System.currentTimeMillis()
                    holdUnseen()
                    main.removeCallbacks(silentCheck)
                    val last = bike
                    if (last != null) {
                        TripLog.onDisconnected(this)
                        val fresh = SystemClock.elapsedRealtime() - lastReadingAt < DropJudge.FRESH_READING_MS
                        DropWatch.start(this, last.speedKmh.takeIf { fresh }) { onDropJudged(it) }
                    }
                    bike = null
                    thermalPayload = null
                    lastFrame7Hex = null
                    main.removeCallbacks(loop)
                    main.removeCallbacks(connectTimeout)
                    if (bluetoothOff) {
                        AppLog.d("Dash", "Waiting for Bluetooth")
                    } else if (!initialSearchExpired && prefs.autoConnect && instance != null) {
                        // 2 s, 4 s, 8 s, then every 15 s while the bike is off;
                        // in battery-saving mode straight on to the next step.
                        // A dash lost while riding is a dropped connection, not the bike
                        // off: for the first minute retry every 2 s instead.
                        val quick = TripLog.dashLost && System.currentTimeMillis() - lostAt < DropJudge.LOST_QUICK_MS
                        val delay = when {
                            isSaving() -> 500L
                            quick -> 2_000L
                            else -> minOf(2_000L shl retries.coerceAtMost(3), 15_000L)
                        }
                        retries++
                        if (!isSaving()) AppLog.d("Dash", "Reconnecting in ${delay / 1000} s")
                        main.postDelayed({ connectIfNeeded() }, delay)
                    }
                }
                ClusterLink.State.CONNECTING -> Unit
            }
            updateNotification()
            notifyState()
            RangeWidget.refresh(this)
        }
    }

    // ---- alerts that came while the dash was away ----------------------------

    /** The dash was connected and hasn't been judged switched off since. */
    private var onBike = false

    /**
     * The bike is off: anything held from a dropout now counts as from a
     * parked bike, and where the parked choice is Never stays on the phone.
     */
    private fun bikeOffForAlerts() {
        onBike = false
        owedMissed?.riding = false
        owedMessage?.riding = false
        if (owedMissed != null && prefs.parkedCalls == ParkedAlerts.NEVER) {
            AppLog.d("Dash", "Bike off, leaving the missed call on the phone")
            owedMissed = null
        }
        if (owedMessage != null && prefs.parkedMessages == ParkedAlerts.NEVER) {
            AppLog.d("Dash", "Bike off, leaving the message on the phone")
            owedMessage = null
        }
    }

    /** The last missed call and message sent to the dash, and when. */
    private var sentMissed: Pair<Alert.Missed, Long>? = null
    private var sentMessage: Pair<Alert.Message, Long>? = null

    /**
     * The link just dropped. The dash can go quiet a few seconds before the
     * link is seen to drop, and what was sent after it last spoke may never
     * have reached it: keep that for when it's back.
     */
    private fun holdUnseen() {
        val missed = sentMissed?.takeIf { it.second > lastReadingAt }?.first
        val message = sentMessage?.takeIf { it.second > lastReadingAt }?.first
        sentMissed = null
        sentMessage = null
        if (missed == null && message == null) return
        if (missed != null && owedMissed == null) hold(missed, onBike, prefs.parkedCalls)
        if (message != null && owedMessage == null) hold(message, onBike, prefs.parkedMessages)
        AppLog.d("Dash", "Dash went quiet just after a missed call or message, showing it again when it's back")
    }

    private val showOwed = Runnable {
        if (link.state != ClusterLink.State.READY) return@Runnable
        // From a dropout mid-ride it always shows; from a parked bike only
        // as long as its parked choice allows.
        val now = Clock.now()
        if (owedMissed?.let { it.riding || ParkedAlerts.keeps(prefs.parkedCalls, it.at, now) } == false) {
            AppLog.d("Dash", "Missed call from while parked is too old for the dash")
            owedMissed = null
        }
        if (owedMessage?.let { it.riding || ParkedAlerts.keeps(prefs.parkedMessages, it.at, now) } == false) {
            AppLog.d("Dash", "Message from while parked is too old for the dash")
            owedMessage = null
        }
        val missed = owedMissed?.alert
        val message = owedMessage?.alert
        if (missed == null && message == null) return@Runnable
        AppLog.d("Dash", "Showing what came in while the dash was away")
        missed?.let { showAlert(it) }
        // One after the other, so each gets its moment on screen.
        message?.let { m -> main.postDelayed({ if (owedMessage?.alert === m) showAlert(m) }, if (missed != null) 5_000L else 0L) }
    }

    // ---- dash dropping out --------------------------------------------------

    /** When the last reading came from the dash; it sends one every 5 s. */
    private var lastReadingAt = 0L

    /** Where the last drop happened, for the parked spot if the dash never comes back. */
    private var dropLat: Double? = null
    private var dropLng: Double? = null

    /**
     * Connected but the dash has gone quiet: it sometimes stops talking
     * without dropping the link. Reconnect instead of waiting for it.
     */
    private val silentCheck = object : Runnable {
        override fun run() {
            if (link.state != ClusterLink.State.READY) return
            val quiet = SystemClock.elapsedRealtime() - lastReadingAt
            if (quiet >= SILENT_MS) {
                AppLog.d("Dash", "Dash silent for ${quiet / 1000} s, reconnecting")
                link.disconnect()
                return
            }
            main.postDelayed(this, SILENT_CHECK_MS)
        }
    }

    /** What DropWatch made of the dash going quiet. */
    private fun onDropJudged(j: DropJudge) {
        if (link.state == ClusterLink.State.READY) return
        dropLat = j.dropLat
        dropLng = j.dropLng
        when (j.verdict) {
            DropJudge.Verdict.DASH_LOST -> {
                AppLog.d("Dash", "Dash dropped while riding (${j.reason}): the ride goes on, reconnecting every 2 s for a minute")
                TripLog.onDashLost(this)
                // Back to quick retries, whatever the backoff had reached.
                lostAt = System.currentTimeMillis()
                main.removeCallbacks(lostGiveUp)
                main.postDelayed(lostGiveUp, Clock.scaled(DropJudge.LOST_LIMIT_MS))
            }
            else -> {
                AppLog.d("Dash", "Bike switched off (${j.reason})")
                bikeOffForAlerts()
                TripLog.confirmBikeOff(this)
                com.mayureshraval.accessnav.trips.Parking.onBikeOff(this, j.dropLat, j.dropLng)
            }
        }
        updateNotification()
        notifyState()
    }

    /** A dash lost mid-ride that never came back: count it as the bike off where it dropped. */
    private val lostGiveUp = Runnable {
        if (link.state == ClusterLink.State.READY || !TripLog.dashLost) return@Runnable
        AppLog.d("Dash", "Dash not back in ${DropJudge.LOST_LIMIT_MS / 60_000} min: counting it as the bike off where it dropped")
        TripLog.confirmBikeOff(this)
        com.mayureshraval.accessnav.trips.Parking.onBikeOff(this, dropLat, dropLng)
        bikeOffForAlerts()
        updateNotification()
        notifyState()
    }

    // ---- from the dash ------------------------------------------------------

    override fun onNotification(value: ByteArray) {
        // The test build's simulated dash also sends its ride time and a
        // made-up position; the real dash never does.
        if (value.size == SuzukiFrames.FRAME_SIZE && value[1] == 'Z'.code.toByte()) {
            SimHooks.onSimFrame?.invoke(value)
            return
        }
        val data = BikeData.parse(value) ?: return
        val thermal = BikeData.thermalPayload(value)
        val hex = SuzukiFrames.hex(value)
        main.post {
            if (link.state != ClusterLink.State.READY) return@post
            val thermalChanged = thermal != thermalPayload
            thermalPayload = thermal
            lastFrame7Hex = hex
            onBikeData(data, thermalChanged)
        }
    }

    private var thermalPayload: com.mayureshraval.accessnav.protocol.ThermalPayload? = null

    private fun onBikeData(data: BikeData, thermalChanged: Boolean) {
        // Link health runs on real time, not ride time (which Mayuresh Sim can skip ahead).
        lastReadingAt = SystemClock.elapsedRealtime()
        TripLog.onReading(this, data)
        data.fuelBars?.let { bars -> FuelStore.onReading(this, data.odoKm, bars)?.let { askAboutRefill(it) } }
        if (data.odoKm > 0) MaintNotifier.show(this, MaintStore.onOdo(this, data.odoKm))
        data.engineTempC?.let { c ->
            val events = Thermals.onReading(c, Clock.now(), prefs.engineWarmC, prefs.engineHotC)
            if (ThermalSession.Event.OVERHEAT in events && prefs.overheatDashAlert) {
                AppLog.d("Thermals", "Engine $c°C: overheat alert")
                showDashMessage(OVERHEAT_TEXT)
            }
            if (ThermalSession.Event.WARMED_UP in events && prefs.warmedUpDashAlert) {
                AppLog.d("Thermals", "Engine $c°C: warmed up alert")
                showDashMessage(WARMED_UP_TEXT)
            }
        }
        val changed = data.copy(speedKmh = 0) != bike?.copy(speedKmh = 0)
        val speedChanged = data.speedKmh != bike?.speedKmh
        bike = data
        updateNotification()
        prefs.lastBikeAt = System.currentTimeMillis()
        if (changed) {
            prefs.lastBike = data
            val maxBars = FuelStore.maxBars(this)
            AppLog.d("Bike", "ODO ${data.odoKm} km, Trip A ${data.tripAKm}, Trip B ${data.tripBKm}, " +
                (data.fuelBars?.let { "fuel $it/$maxBars" } ?: "battery ${data.batteryPercent}%") +
                (data.engineTempC?.let { ", engine $it" + if (prefs.engineBarMode) " (${EngineState.chBars(it)}/6 C-H)" else "°C" } ?: ""))
            notifyState()
            RangeWidget.refresh(this)
        } else if (speedChanged || thermalChanged) {
            // The Ride tab's speedometer follows the bike.
            notifyState()
        }
    }

    // ---- send loop --------------------------------------------------------

    private val loop = object : Runnable {
        override fun run() {
            if (link.state != ClusterLink.State.READY) return
            step()
            // Every 200 ms while something is moving on the dash. On a ride
            // without a route only the clock goes out, so the loop sleeps until
            // the next minute; anything that needs the dash sooner calls wake().
            loopFast = busy()
            main.postDelayed(this, if (loopFast) 200 else msToNextMinute())
        }
    }

    /** True while the loop runs every 200 ms. */
    private var loopFast = false

    /** Runs the send loop now, e.g. a route started or a flag needs sending. */
    fun wake() {
        main.post {
            if (link.state != ClusterLink.State.READY) return@post
            main.removeCallbacks(loop)
            main.post(loop)
        }
    }

    /** Just after the next minute starts, so the dash clock flips on time. */
    private fun msToNextMinute(): Long {
        val now = System.currentTimeMillis()
        return (60_000L - now % 60_000L + 50L).coerceIn(200L, IDLE_MAX_MS)
    }

    /** Navigation, the startup animation, a Dash Test or the end of a route: frames every 200 ms. */
    private fun busy(): Boolean =
        NavRepository.current != null || helloLeft > 0 || splashWait > 0 || splashLeft > 0 ||
            testFrame != null || endFramesLeft > 0 || navWasActive || greetingPending

    /** When the status frame (clock, speed alert, clear flags) last went out, and with what. */
    private var statusAt = 0L
    private var statusMinute = -1
    private var statusSpeedAlert = -1

    /**
     * During a route (or anything else moving on the dash) every 2 s, as
     * always. On a ride without a route only when the minute changes, so the
     * dash clock stays right, or straight away when something in it changed.
     */
    private fun statusDue(now: Long): Boolean {
        if (statusAt == 0L || clearSmsLeft > 0 || clearMissedLeft > 0) return true
        if (prefs.speedAlertKmh != statusSpeedAlert) return true
        if (busy()) return now - statusAt >= 2_000
        return LocalTime.now().minute != statusMinute || now - statusAt >= 60_000
    }

    private fun step() {
        val name = link.deviceName ?: prefs.clusterName
        val model = ClusterModels.fromBleName(name)
        val mode = model.checksum

        if (helloLeft > 0) {
            val first = name != null && prefs.isFirstPairing(name)
            val hello = SuzukiFrames.hello(prefs.riderName, first, mode)
            if (helloLeft == 4) AppLog.d("Dash", "-> ${SuzukiFrames.hex(hello)} (hello, ${model.displayName})")
            link.send(hello)
            helloLeft--
            if (helloLeft == 0) {
                if (name != null) prefs.markPaired(name)
                startSplash()
            }
            tick++
            return
        }

        val nowMs = System.currentTimeMillis()
        if (model.statusLayout != ClusterModel.StatusLayout.NONE && statusDue(nowMs)) {
            statusAt = nowMs
            statusMinute = LocalTime.now().minute
            statusSpeedAlert = prefs.speedAlertKmh
            val w = testWeather.takeIf { nowMs < testWeatherUntil } ?: SuzukiFrames.Weather.NONE
            val status = SuzukiFrames.status(
                LocalTime.now(), speedAlertKmh = prefs.speedAlertKmh,
                clearSms = clearSmsLeft > 0, clearMissedCall = clearMissedLeft > 0,
                weather = w,
                mode = mode, layout = model.statusLayout,
            )
            if (clearSmsLeft > 0) clearSmsLeft--
            if (clearMissedLeft > 0) clearMissedLeft--
            if (!statusLogged) {
                AppLog.d("Dash", "-> ${SuzukiFrames.hex(status)} (status: every 2 s during a route, else once a minute)")
                statusLogged = true
            } else if (!busy()) {
                // Once a minute without a route: worth a line, to see the dash keeps up.
                AppLog.d("Dash", "-> status (clock ${LocalTime.now().withNano(0)})")
            }
            link.send(status, coalesceKey = "status")
        }
        tick++

        val now = System.currentTimeMillis()
        val test = testFrame?.takeIf { now < testUntil }
        if (test == null) testFrame = null
        val nav = NavRepository.current
        // Navigation always wins: a route cancels the startup animation,
        // the greeting and any Dash Test straight away.
        if (nav != null && (splashWait > 0 || splashLeft > 0 || greetingPending || testFrame != null)) {
            AppLog.d("Dash", "Route active, startup animation and tests skipped")
            splashWait = 0
            splashLeft = 0
            greetingPending = false
            testFrame = null
        }
        // A route starting mid-greeting closes it: the call screen would hide the arrows.
        if (nav != null && callText != null) {
            AppLog.d("Dash", "Route active, greeting closed")
            closeCallText()
        }
        val splash = nav == null && splashWait == 0 && splashLeft > 0
        if (nav == null && splashWait > 0) splashWait--

        when {
            nav != null -> {
                routeShown = true
                val frame = navFrame(nav, model)
                val hex = SuzukiFrames.hex(frame)
                if (hex != lastNavHex) {
                    AppLog.d("Dash", "-> $hex")
                    lastNavHex = hex
                }
                link.send(frame, coalesceKey = "nav")
                navWasActive = true
                endFramesLeft = 0
            }
            splash -> {
                val icon = SPIN[(SPIN_FRAMES - splashLeft) % SPIN.size]
                link.send(dotsFrame(icon, mode), coalesceKey = "nav")
                navWasActive = true
                splashLeft--
            }
            test != null && splashWait == 0 && splashLeft == 0 -> {
                link.send(test(model), coalesceKey = "nav")
                navWasActive = true
            }
            navWasActive && splashWait == 0 -> {
                navWasActive = false
                // A short clear is enough before the greeting.
                endFramesLeft = if (greetingPending) 3 else 10
                AppLog.d("Dash", if (routeShown) "Navigation ended, clearing dash" else "Startup done, clearing dash")
                routeShown = false
            }
        }
        if (endFramesLeft > 0 && test == null && nav == null && !splash) {
            link.send(
                SuzukiFrames.navigation(
                    ClusterIcon.STRAIGHT.id, DashDistance.ZERO, "000000", DashDistance.ZERO,
                    active = false, mode = mode, etaLeadingSpace = model.etaLeadingSpace,
                ),
                coalesceKey = "nav",
            )
            endFramesLeft--
            if (endFramesLeft == 0 && greetingPending) showGreeting(mode)
        }
    }

    /** After the "Welcome" screen: spin the compass arrow, if turned on and no route is active. */
    private fun startSplash() {
        val greeting = prefs.startupGreeting.isNotBlank()
        if (!prefs.startupAnimation && !greeting) return
        if (NavRepository.current != null) {
            AppLog.d("Dash", "Route active, startup animation skipped")
            return
        }
        splashWait = SPLASH_WAIT_TICKS
        splashLeft = if (prefs.startupAnimation) SPIN_FRAMES else 0
        greetingPending = greeting
        // Greeting without the animation: clear the (empty) screen, then greet.
        if (splashLeft == 0) navWasActive = true
    }

    /**
     * After Welcome and the animation: the rider's greeting. It stays on the
     * call screen, the only screen the app can close on time (marking the
     * "call" answered), so it lasts exactly Shown For; the message screen
     * would keep it up for 10 s.
     */
    private fun showGreeting(mode: SuzukiFrames.Checksum) {
        greetingPending = false
        if (NavRepository.current != null) return
        showCallText(prefs.startupGreeting, mode, prefs.greetingSeconds * 1000L)
    }

    /**
     * Puts [text] on the dash's SMS message screen ("SMS1" over the text).
     * It reads as a note, not a call to pick up. Without a route the dash
     * shows a big envelope for about 10 s, and nothing the app sends closes it
     * sooner; during a route the arrow and distance stay up and the text
     * replaces ETA and remaining for those 10 s. Afterwards the status frames
     * clear the unread-message icon it lit next to the clock.
     */
    private fun showMessageText(text: String, mode: SuzukiFrames.Checksum) {
        val show = SuzukiFrames.message(text, count = 1, whatsapp = false, mode = mode)
        AppLog.d("Dash", "-> ${SuzukiFrames.hex(show)} (\"$text\")")
        repeat(3) { i -> main.postDelayed({ link.send(show) }, i * 200L) }
        main.removeCallbacks(clearMessageIcon)
        main.postDelayed(clearMessageIcon, MESSAGE_SCREEN_MS)
    }

    private val clearMessageIcon = Runnable { clearSmsLeft = CLEAR_REPEATS; wake() }
    private val clearMissedIcon = Runnable { clearMissedLeft = CLEAR_REPEATS; wake() }

    // The greeting on the call screen right now, if any.
    private var callText: String? = null
    private var callMode = SuzukiFrames.Checksum.SUM
    private val closeCall = Runnable { closeCallText() }

    /** Puts [text] on the call screen for [ms], then marks it answered, which closes it. */
    private fun showCallText(text: String, mode: SuzukiFrames.Checksum, ms: Long) {
        main.removeCallbacks(closeCall)
        callText = text
        callMode = mode
        val show = SuzukiFrames.call(text, ringing = true, mode = mode)
        AppLog.d("Dash", "-> ${SuzukiFrames.hex(show)} (\"$text\" for ${ms / 1000} s)")
        repeat(3) { i -> main.postDelayed({ link.send(show) }, i * 200L) }
        main.postDelayed(closeCall, ms)
    }

    private fun closeCallText() {
        main.removeCallbacks(closeCall)
        val text = callText ?: return
        callText = null
        val close = SuzukiFrames.call(text, ringing = false, mode = callMode)
        repeat(3) { i -> main.postDelayed({ link.send(close) }, i * 200L) }
    }

    /**
     * A short alert on the message screen. It never hides the turn arrow:
     * during a route the text shows below it, so alerts show with or
     * without one.
     */
    private fun showDashMessage(text: String): Boolean {
        if (link.state != ClusterLink.State.READY) return false
        showMessageText(text, ClusterModels.fromBleName(link.deviceName ?: prefs.clusterName).checksum)
        return true
    }

    /** Reject Unknown Callers with Show On Dash: REJECTED on the dash. */
    fun showRejectedCall() {
        main.post { showDashMessage(REJECTED_TEXT) }
    }

    /** From Dash Test: shows one of the engine alerts now. False if the dash isn't connected. */
    fun testThermalAlert(overheat: Boolean): Boolean =
        showDashMessage(if (overheat) OVERHEAT_TEXT else WARMED_UP_TEXT)

    /** Nav screen with dots in the number spots: the dash has no blank character. */
    private fun dotsFrame(icon: Int, mode: SuzukiFrames.Checksum): ByteArray =
        SuzukiFrames.navigationText(icon, "....", "......", "....", mode)

    /** Sends a call or message alert 3 times, 200 ms apart, as Ride Connect does. */
    private fun showAlert(alert: Alert) {
        // Clearing is kept until the dash is back: the status frames sent
        // after reconnecting carry it, so an indicator lit before the bike
        // was switched off doesn't stay on.
        when (alert) {
            Alert.ClearMissed -> { owedMissed = null; sentMissed = null; clearMissedLeft = CLEAR_REPEATS; wake(); return }
            Alert.ClearMessages -> { owedMessage = null; sentMessage = null; clearSmsLeft = CLEAR_REPEATS; wake(); return }
            else -> Unit
        }
        if (link.state != ClusterLink.State.READY) {
            // A missed call or unread message that stays is shown once the
            // dash is back (from a parked bike, as its parked choice says);
            // a call ringing now, or a passing one, is past.
            when {
                !hold(alert, onBike, prefs.parkedFor(alert)) -> AppLog.d("Dash", "Not connected, alert dropped")
                onBike -> AppLog.d("Dash", "Not connected, showing it when the dash is back")
                else -> AppLog.d("Dash", "Bike off, keeping it for the next ride")
            }
            return
        }
        if (alert is Alert.Missed) owedMissed = null
        if (alert is Alert.Message) owedMessage = null
        // Until the dash speaks again, it may have gone quiet and missed it.
        val sentAt = SystemClock.elapsedRealtime()
        if (alert is Alert.Missed && !alert.fleeting) sentMissed = alert to sentAt
        if (alert is Alert.Message && !alert.fleeting) sentMessage = alert to sentAt
        val mode = ClusterModels.fromBleName(link.deviceName ?: prefs.clusterName).checksum
        val frame = when (alert) {
            is Alert.Ringing -> SuzukiFrames.call(alert.caller, ringing = true, whatsapp = alert.whatsapp, mode = mode)
            is Alert.Answered -> SuzukiFrames.call(alert.caller, ringing = false, whatsapp = alert.whatsapp, mode = mode)
            is Alert.Missed -> SuzukiFrames.missedCall(alert.caller, alert.count, alert.whatsapp, mode)
            is Alert.Message -> SuzukiFrames.message(alert.sender, alert.count, alert.whatsapp, mode)
            Alert.ClearMissed, Alert.ClearMessages -> null
        } ?: return
        // Shown, then cleared so it doesn't stay as unread; anything that
        // should stay cancels a clear still waiting.
        when (alert) {
            is Alert.Message -> {
                main.removeCallbacks(clearMessageIcon)
                if (alert.fleeting) main.postDelayed(clearMessageIcon, MESSAGE_SCREEN_MS)
            }
            is Alert.Missed -> {
                main.removeCallbacks(clearMissedIcon)
                if (alert.fleeting) main.postDelayed(clearMissedIcon, FLEETING_MISSED_MS)
            }
            else -> Unit
        }
        var after = 0L
        if (alert is Alert.Missed) {
            // A missed call frame doesn't close the dash's ringing screen; it
            // stays up until its own timeout, up to 15 s after the call
            // ended. Closing the call first, the way an answered call does,
            // takes it down straight away.
            val close = SuzukiFrames.call(alert.caller, ringing = false, whatsapp = alert.whatsapp, mode = mode)
            AppLog.d("Dash", "-> ${SuzukiFrames.hex(close)} (call ended)")
            repeat(3) { i -> main.postDelayed({ link.send(close) }, i * 200L) }
            after = 600L
        }
        AppLog.d("Dash", "-> ${SuzukiFrames.hex(frame)} (alert)")
        repeat(3) { i -> main.postDelayed({ link.send(frame) }, after + i * 200L) }
    }

    private fun navFrame(nav: NavSnapshot, model: ClusterModel): ByteArray =
        SuzukiFrames.navigation(
            iconId = model.adjustIcon((nav.icon ?: ClusterIcon.STRAIGHT).id),
            toTurn = nav.metersToTurn?.let { DashDistance.fromMeters(it, roundDownTo10 = true) } ?: DashDistance.ZERO,
            eta = SuzukiFrames.etaField(nav.eta, DateFormat.is24HourFormat(this)),
            remaining = nav.remainingMeters?.let { DashDistance.fromMeters(it) } ?: DashDistance.ZERO,
            status = nav.status,
            mode = model.checksum,
            etaLeadingSpace = model.etaLeadingSpace,
        )

    /** Raw icon ID, deliberately not passed through [ClusterModel.adjustIcon]. */
    private fun iconTestFrame(iconId: Int, model: ClusterModel): ByteArray =
        SuzukiFrames.navigation(
            iconId = iconId,
            toTurn = DashDistance.fromMeters(350.0, roundDownTo10 = true),
            eta = SuzukiFrames.etaField(LocalTime.now().plusMinutes(12), DateFormat.is24HourFormat(this)),
            remaining = DashDistance.fromMeters(12_300.0),
            mode = model.checksum,
            etaLeadingSpace = model.etaLeadingSpace,
        )

    // ---- notification -----------------------------------------------------

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_link), NotificationManager.IMPORTANCE_LOW),
        )
        try {
            // connectedDevice needs BLUETOOTH_CONNECT to be granted at this point.
            val notification = buildNotification()
            val connected = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (prefs.recordRoute && com.mayureshraval.accessnav.util.Places.hasForeground(this)) {
                try {
                    startForeground(NOTIF_ID, notification, connected or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                    return
                } catch (_: SecurityException) {
                    AppLog.d("Dash", "Location foreground service unavailable from this launch")
                }
            }
            startForeground(NOTIF_ID, notification, connected)
        } catch (e: Exception) {
            AppLog.d("Dash", "Cannot run in the foreground: $e")
            stopSelf()
        }
    }

    /** What the notification last said: Maps updates every second, the text far less often. */
    private var lastNotificationText: String? = null

    private fun updateNotification() {
        if (instance == null) return
        val n = buildNotification()
        val e = n.extras
        val key = "${e.getCharSequence(Notification.EXTRA_TITLE)}\u0000${e.getCharSequence(Notification.EXTRA_TEXT)}\u0000" +
            "${e.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)}\u0000${if (e.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)) n.`when` else 0}"
        if (key == lastNotificationText) return
        lastNotificationText = key
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n)
    }

    /** "Refuelled?" notification; tapping it opens the refill form. */
    private fun askAboutRefill(r: Refill) {
        if (!prefs.askAtRefill) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(REFILL_CHANNEL, "Refills", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            this, 2,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_REFILL, r.id)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, REFILL_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_nav)
            .setContentTitle("Refuelled?")
            .setContentText("Fuel went from ${r.barsBefore} to ${r.barsAfter} bars at ${r.odoKm} km. Tap to add litres and amount paid.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(REFILL_NOTIF_ID, n)
        } catch (e: SecurityException) {
            AppLog.d("Fuel", "Cannot show the refill notification: $e")
        }
    }

    /** Engine temperature as last shown: refreshed at most every 30 s, at once when it turns hot. */
    private var shownEngineC: Int? = null
    private var shownEngineAt = 0L

    private fun engineForNotification(now: Long): Int? {
        val live = bike?.engineTempC?.takeIf { link.state == ClusterLink.State.READY } ?: return null.also { shownEngineC = null }
        val hot = prefs.engineHotC
        val shown = shownEngineC
        val hotFlipped = hot > 0 && (live >= hot) != (shown != null && shown >= hot)
        if (shown == null || now - shownEngineAt >= ENGINE_REFRESH_MS || hotFlipped) {
            shownEngineC = live
            shownEngineAt = now
        }
        return shownEngineC
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_RIDE, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val now = System.currentTimeMillis()
        val linkNow = when {
            bluetoothOff -> NotifText.Link.BLUETOOTH_OFF
            link.state == ClusterLink.State.READY -> NotifText.Link.CONNECTED
            TripLog.dashLost -> NotifText.Link.DASH_LOST
            TripLog.bikeOff -> NotifText.Link.BIKE_OFF
            else -> NotifText.Link.WAITING
        }
        val nav = NavRepository.current?.takeIf { RouteWatch.isOpen(this, now) }
        val data = bike ?: prefs.lastBike
        val range = data?.takeIf { it.fuelBars != null }?.let { FuelStore.range(this, it.odoKm)?.km }
        val shown = NotifText.compose(
            NotifText.Input(
                link = linkNow,
                engineC = engineForNotification(now),
                hotC = prefs.engineHotC,
                routeKmLeft = nav?.remainingMeters?.let { it / 1000.0 },
                eta = nav?.eta,
                rangeKm = range,
                tempAsBars = prefs.engineBarMode,
            ),
        )
        val title: CharSequence = if (shown.hot) {
            android.text.SpannableString(shown.title).apply {
                setSpan(android.text.style.ForegroundColorSpan(HOT_COLOR), 0, length, 0)
            }
        } else {
            shown.title
        }
        // The ride timer, while riding.
        val rideStart = if (linkNow == NotifText.Link.CONNECTED) TripLog.active(this)?.start else null
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_nav)
            .setContentTitle(title)
            .setContentText(shown.text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .apply {
                if (shown.hot) setColor(HOT_COLOR)
                if (rideStart != null) {
                    setWhen(rideStart)
                    setShowWhen(true)
                    setUsesChronometer(true)
                } else {
                    setShowWhen(false)
                }
            }
            .build()
    }

    companion object {
        private const val CHANNEL = "dash_link"
        private const val NOTIF_ID = 17

        /** How often the engine temperature in the notification may change. */
        private const val ENGINE_REFRESH_MS = 30_000L
        private val HOT_COLOR = 0xFFFF5A6E.toInt()
        private const val REFILL_CHANNEL = "refills"
        const val REFILL_NOTIF_ID = 18
        private const val CONNECT_TIMEOUT_MS = 20_000L
        private const val INITIAL_SEARCH_TIMEOUT_MS = 60_000L
        /** The dash sends a reading every 5 s; none for this long while connected means it has stopped talking. */
        private const val SILENT_MS = 20_000L
        private const val SILENT_CHECK_MS = 5_000L
        /** Fast reconnect attempts for this long after losing the bike. */
        private const val FAST_WINDOW_MS = 5 * 60_000L
        /** Then a quiet background wait of this long between quick direct tries. */
        private const val SLOW_WAIT_MS = 2 * 60_000L
        /** After this long parked, no more quick direct tries. */
        private const val DEEP_SLEEP_MS = 60 * 60_000L
        private const val CLEAR_REPEATS = 3
        /** Longest the send loop sleeps on a ride without a route. */
        private const val IDLE_MAX_MS = 60_050L

        /** Compass arrows clockwise from north: one turn of the spinning arrow. */
        private val SPIN = listOf(
            ClusterIcon.HEAD_NORTH, ClusterIcon.HEAD_NORTHEAST, ClusterIcon.HEAD_EAST, ClusterIcon.HEAD_SOUTHEAST,
            ClusterIcon.HEAD_SOUTH, ClusterIcon.HEAD_SOUTHWEST, ClusterIcon.HEAD_WEST, ClusterIcon.HEAD_NORTHWEST,
        ).map { it.id }
        /** One turn, one arrow every 200 ms: about 1.6 s. */
        private const val SPIN_FRAMES = 8
        /** Let the "Welcome" screen show for about 3 s before the animation. */
        private const val SPLASH_WAIT_TICKS = 15
        /** Longest Engine Overheat stays over the arrows during a route. */
        /** How long the dash keeps a message up by itself. */
        private const val MESSAGE_SCREEN_MS = 11_000L
        /** An unsaved number's missed call: just long enough to close the ringing screen. */
        private const val FLEETING_MISSED_MS = 4_000L
        /** After reconnecting, wait for the welcome, startup animation and greeting first. */
        private const val OWED_DELAY_MS = 12_000L
        const val OVERHEAT_TEXT = "ENGINE HOT"
        const val REJECTED_TEXT = "REJECTED"
        const val WARMED_UP_TEXT = "WARMED UP"
        const val ACTION_STOP = "com.mayureshraval.accessnav.STOP"

        @Volatile var instance: DashService? = null
            private set

        /** The phone's Bluetooth is off; the link waits and reconnects when it is back. */
        @Volatile var bluetoothOff = false
            private set

        private val stateListeners = CopyOnWriteArrayList<() -> Unit>()
        fun addStateListener(l: () -> Unit) { stateListeners.add(l) }
        fun removeStateListener(l: () -> Unit) { stateListeners.remove(l) }
        private fun notifyState() { stateListeners.forEach { it() } }

        val linkState: ClusterLink.State
            get() = instance?.link?.state ?: ClusterLink.State.DISCONNECTED

        /** Live readings from the dash, or null when not connected or none yet. */
        val liveBike: BikeData?
            get() = instance?.bike

        val liveThermalPayload: com.mayureshraval.accessnav.protocol.ThermalPayload?
            get() = instance?.thermalPayload?.takeIf { linkState == ClusterLink.State.READY }

        /** Latest raw 30-byte "'7'" telemetry frame hex from the dash, for diagnostics. */
        @Volatile var lastFrame7Hex: String? = null
            private set

        /** Sends a status-frame weather code (byte 21) for 15 s (Family B clusters only). */
        fun testWeather(w: SuzukiFrames.Weather): Boolean {
            val s = instance ?: return false
            if (s.link.state != ClusterLink.State.READY) return false
            s.main.post {
                s.testWeather = w
                s.testWeatherUntil = System.currentTimeMillis() + 15_000L
                s.statusAt = 0L
                s.wake()
                AppLog.d("Dash", "Testing weather code ${w.code} (${w.name})")
            }
            return true
        }

        fun hasConnectPermission(ctx: Context): Boolean =
            Build.VERSION.SDK_INT < 31 ||
                ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, DashService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, DashService::class.java).setAction(ACTION_STOP))
        }

        /**
         * Wake On Ignition setup: let go of the dash so it advertises and
         * Android can find it, then reconnect when [hold] is false again.
         */
        fun holdForSetup(hold: Boolean) {
            val s = instance ?: return
            s.main.post {
                s.setupHold = hold
                s.main.removeCallbacks(s.releaseHold)
                if (hold) {
                    AppLog.d("Wake", "Letting go of the dash so Android can find it")
                    s.main.removeCallbacks(s.connectTimeout)
                    s.link.disconnect()
                    // Never stay let go for long, whatever happens to the setup.
                    s.main.postDelayed(s.releaseHold, 2 * 60_000L)
                } else {
                    s.retries = 0
                    s.lostAt = System.currentTimeMillis()
                    s.connectIfNeeded()
                }
            }
        }

        /**
         * True if the bike is paired in Android's Bluetooth settings. The dash
         * then refuses Mayuresh Nav's connection, so the app asks to forget it.
         */
        fun isBikeBonded(ctx: Context): Boolean {
            if (!hasConnectPermission(ctx)) return false
            val addr = Prefs(ctx).clusterAddress ?: return false
            return try {
                val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return false
                adapter.bondedDevices?.any { it.address.equals(addr, ignoreCase = true) } == true
            } catch (e: SecurityException) {
                false
            }
        }

        /**
         * The latest missed call and unread message that couldn't reach the
         * dash. Kept here rather than in the link itself, so with a parked
         * choice other than Never they survive the link sleeping for Wake On Ignition (or
         * being stopped). Only in memory, never saved.
         */
        private var owedMissed: Owed<Alert.Missed>? = null
        private var owedMessage: Owed<Alert.Message>? = null

        /** Keeps a missed call or unread message for when the dash is back; false if it isn't one to keep. */
        private fun hold(alert: Alert, riding: Boolean, parked: Int): Boolean {
            if (!riding && parked == ParkedAlerts.NEVER) return false
            when {
                alert is Alert.Missed && !alert.fleeting -> owedMissed = Owed(alert, Clock.now(), riding)
                alert is Alert.Message && !alert.fleeting -> owedMessage = Owed(alert, Clock.now(), riding)
                else -> return false
            }
            return true
        }

        /**
         * Shows a call or message alert on the dash, if it is connected.
         * [parked] is the choice for it while parked (Missed or Unread While Parked).
         */
        fun sendAlert(alert: Alert, parked: Int = ParkedAlerts.NEVER) {
            val s = instance
            if (s == null) {
                // Link not running: the bike is off.
                when {
                    alert == Alert.ClearMissed -> owedMissed = null
                    alert == Alert.ClearMessages -> owedMessage = null
                    hold(alert, riding = false, parked) -> AppLog.d("Dash", "Bike off, keeping it for the next ride")
                }
                return
            }
            s.main.post { s.showAlert(alert) }
        }

        /**
         * Shows [iconId] on the dash for 8 s with dummy distances, to check the
         * icon table. False while a route is active: navigation comes first.
         */
        fun testIcon(iconId: Int): Boolean {
            val s = instance ?: return false
            if (NavRepository.current != null) return false
            s.main.post {
                s.testFrame = { m -> s.iconTestFrame(iconId, m) }
                s.testUntil = System.currentTimeMillis() + 8_000
                s.wake()
                AppLog.d("Dash", "Testing icon $iconId (${ClusterIcon.fromId(iconId)?.label ?: "unlisted"})")
            }
            return true
        }

        /**
         * Shows [iconId] for 15 s with nav status [code] ('0'..'6'), to see
         * what the dash does with each status. The arrow is swapped for the
         * placeholder where the Suzuki apps do. False while a route is active.
         */
        fun testStatus(iconId: Int, code: Char): Boolean {
            val s = instance ?: return false
            if (NavRepository.current != null) return false
            val status = SuzukiFrames.NavStatus.of(code)
            s.main.post {
                s.testFrame = { m ->
                    SuzukiFrames.navigation(
                        iconId = iconId,
                        toTurn = DashDistance.fromMeters(350.0, roundDownTo10 = true),
                        eta = SuzukiFrames.etaField(LocalTime.now().plusMinutes(12), DateFormat.is24HourFormat(s)),
                        remaining = DashDistance.fromMeters(12_300.0),
                        status = status,
                        mode = m.checksum,
                        etaLeadingSpace = m.etaLeadingSpace,
                    )
                }
                s.testUntil = System.currentTimeMillis() + 15_000
                s.wake()
                AppLog.d("Dash", "Testing nav status $code ($status) with icon $iconId")
            }
            return true
        }

        /**
         * Sends a message from "Mayuresh Test" with app letter [app] ('N', 'W',
         * 'X'), then clears it, to see what the dash shows for each app.
         * False unless the dash is connected.
         */
        fun testMessage(app: Char): Boolean {
            val s = instance ?: return false
            if (s.link.state != ClusterLink.State.READY) return false
            s.main.post {
                val mode = ClusterModels.fromBleName(s.link.deviceName ?: s.prefs.clusterName).checksum
                val f = SuzukiFrames.message("Mayuresh Test", 1, mode = mode, app = app)
                AppLog.d("Dash", "Testing message app '$app': ${SuzukiFrames.hex(f)}")
                repeat(3) { i -> s.main.postDelayed({ s.link.send(f) }, i * 200L) }
                s.main.removeCallbacks(s.clearMessageIcon)
                s.main.postDelayed(s.clearMessageIcon, MESSAGE_SCREEN_MS)
            }
            return true
        }

        /**
         * Puts free text in the distance, ETA and remaining spots for 15 s, to
         * see what the dash can show there. False while a route is active.
         */
        fun testText(toTurn: String, eta: String, remaining: String): Boolean {
            val s = instance ?: return false
            if (NavRepository.current != null) return false
            s.main.post {
                s.testFrame = { m ->
                    SuzukiFrames.navigationText(ClusterIcon.STRAIGHT.id, toTurn, eta, remaining, m.checksum)
                }
                s.testUntil = System.currentTimeMillis() + 15_000
                s.wake()
                val f = SuzukiFrames.navigationText(ClusterIcon.STRAIGHT.id, toTurn, eta, remaining)
                AppLog.d("Dash", "Testing text \"$toTurn\" \"$eta\" \"$remaining\": ${SuzukiFrames.hex(f)}")
            }
            return true
        }

        /** Sends a 20-char Hello `'6'` banner frame cleanly for [durationMs] without call/SMS popups. */
        fun testHelloBanner(text: String, durationMs: Long = 15_000L): Boolean {
            val s = instance ?: return false
            if (NavRepository.current != null) return false
            val line = text.take(20)
            s.main.post {
                s.testFrame = { m -> SuzukiFrames.hello(line, firstPairing = false, mode = m.checksum) }
                s.testUntil = System.currentTimeMillis() + durationMs
                s.wake()
                AppLog.d("Dash", "Testing hello banner \"$line\"")
            }
            return true
        }

        /** Sends a custom raw checksummed 30-byte protocol frame (for Secret Dash Prober). */
        fun testSecretRawFrame(
            durationMs: Long = 8_000L,
            frameBuilder: (ClusterModel) -> ByteArray,
        ): Boolean {
            val s = instance ?: return false
            if (NavRepository.current != null) return false
            s.main.post {
                s.testFrame = frameBuilder
                s.testUntil = System.currentTimeMillis() + durationMs
                s.wake()
                val preview = frameBuilder(ClusterModels.fromBleName(s.link.deviceName ?: s.prefs.clusterName))
                AppLog.d("Dash", "Secret probe frame -> ${SuzukiFrames.hex(preview)}")
            }
            return true
        }

        /** Cancels any active Dash Test animation / stopwatch frame immediately. */
        fun stopDashTestFrame() {
            val s = instance ?: return
            s.main.post {
                s.testFrame = null
                s.testUntil = 0L
                s.wake()
            }
        }
    }
}

/** A missed call or message held for the dash: when it came, and whether mid-ride. */
private class Owed<A : Alert>(val alert: A, val at: Long, var riding: Boolean)
