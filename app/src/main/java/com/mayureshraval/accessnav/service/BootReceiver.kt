package com.mayureshraval.accessnav.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mayureshraval.accessnav.maint.MaintNotifier
import com.mayureshraval.accessnav.util.AppLog
import com.mayureshraval.accessnav.util.Prefs

/**
 * Restarts the dash link after a reboot, or after the app updates itself,
 * if a bike is paired and Start On Boot is on.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        AppLog.attach(context)
        AppLog.d("App", if (intent.action == Intent.ACTION_BOOT_COMPLETED) "Phone restarted" else "App updated")
        MaintNotifier.schedule(context)
        // Android can forget to watch for the bike after an update or reboot.
        Wake.rewatch(context)
        val prefs = Prefs(context)
        if (prefs.startOnBoot && prefs.clusterAddress != null && DashService.hasConnectPermission(context)) {
            DashService.start(context)
        }
    }
}
