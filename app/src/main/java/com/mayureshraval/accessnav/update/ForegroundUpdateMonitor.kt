package com.mayureshraval.accessnav.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper

/** Runs only while the owning Activity is resumed. No alarm, worker, or background polling. */
internal class ForegroundUpdateMonitor(
    context: Context,
    private val installed: () -> String,
    private val enabled: () -> Boolean,
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    @Volatile private var active = false
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var wasOnline = false

    private fun online(): Boolean = runCatching {
        val manager = connectivity ?: return@runCatching false
        val network = manager.activeNetwork ?: return@runCatching false
        val capabilities = manager.getNetworkCapabilities(network) ?: return@runCatching false
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(false)

    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            trigger(UpdateCheckGate.Trigger.PERIODIC)
            main.postDelayed(this, UpdateCheckGate.PERIODIC_MS)
        }
    }

    fun start() {
        if (active) return
        active = true
        wasOnline = online()
        val listener = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = changed()
            override fun onLost(network: Network) = changed()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = changed()
            private fun changed() {
                main.post {
                    if (!active) return@post
                    val nowOnline = online()
                    val recovered = !wasOnline && nowOnline
                    wasOnline = nowOnline
                    if (recovered) trigger(UpdateCheckGate.Trigger.NETWORK_RECOVERY)
                }
            }
        }
        callback = listener
        runCatching { connectivity?.registerDefaultNetworkCallback(listener) }
        trigger(UpdateCheckGate.Trigger.RESUME)
        main.postDelayed(tick, UpdateCheckGate.PERIODIC_MS)
    }

    fun stop() {
        active = false
        main.removeCallbacks(tick)
        callback?.let { runCatching { connectivity?.unregisterNetworkCallback(it) } }
        callback = null
    }

    fun navigationChanged() = trigger(UpdateCheckGate.Trigger.NAVIGATION)

    private fun trigger(trigger: UpdateCheckGate.Trigger) {
        if (!active || !enabled()) return
        val isOnline = online()
        val effective = if (isOnline && !wasOnline) UpdateCheckGate.Trigger.NETWORK_RECOVERY else trigger
        wasOnline = isOnline
        Updater.autoCheck(installed(), effective, isOnline) { active && enabled() }
    }
}
