package com.mayureshraval.accessnav.update

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.mayureshraval.accessnav.ui.MainActivity
import com.mayureshraval.accessnav.util.AppLog

/** Coordinates the installer callback, package replacement and first launch across process restarts. */
internal object PostUpdate {
    const val NOTIFICATION = 1064
    private const val EXTRA_REOPEN = "accessnav.reopen_after_update"
    private const val LAST_LAUNCH = "last_launch_update_time"
    private const val REOPEN_ATTEMPT = "reopen_attempt_update_time"
    private const val PENDING_VERSION = "pending_version"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("update_launch", Context.MODE_PRIVATE)

    @Suppress("DEPRECATION")
    private fun packageInfo(ctx: Context) = ctx.packageManager.getPackageInfo(ctx.packageName, 0)

    fun expect(ctx: Context, version: String) {
        // The installer may kill this process before delivering the result.
        check(prefs(ctx).edit().putString(PENDING_VERSION, version).commit())
    }

    fun clearExpected(ctx: Context, version: String?) {
        val prefs = prefs(ctx)
        if (version != null && version == prefs.getString(PENDING_VERSION, null)) {
            prefs.edit().remove(PENDING_VERSION).apply()
        }
    }

    fun consumeFirstLaunch(ctx: Context, intent: Intent): Boolean {
        val info = packageInfo(ctx)
        val prefs = prefs(ctx)
        val newInstallTime = info.lastUpdateTime != prefs.getLong(LAST_LAUNCH, 0L)
        prefs.edit().putLong(LAST_LAUNCH, info.lastUpdateTime).apply()
        return intent.getBooleanExtra(EXTRA_REOPEN, false) ||
            (newInstallTime && info.lastUpdateTime > info.firstInstallTime)
    }

    fun reopen(ctx: Context, fromInstaller: Boolean = false) {
        val info = packageInfo(ctx)
        val prefs = prefs(ctx)
        if (!fromInstaller && info.versionName != prefs.getString(PENDING_VERSION, null)) return
        if (info.lastUpdateTime == prefs.getLong(REOPEN_ATTEMPT, 0L) ||
            info.lastUpdateTime == prefs.getLong(LAST_LAUNCH, 0L)) return
        prefs.edit().putLong(REOPEN_ATTEMPT, info.lastUpdateTime).remove(PENDING_VERSION).apply()

        val launch = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_REOPEN, true)
        // Package replacement can leave us in the background. Android can deny
        // the immediate launch, so offer an explicit tap through the notification.
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm?.areNotificationsEnabled() == true) {
                val channel = "app_updates"
                nm.createNotificationChannel(NotificationChannel(channel, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
                val open = PendingIntent.getActivity(ctx, NOTIFICATION, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                nm.notify(NOTIFICATION, Notification.Builder(ctx, channel)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("AccessNav update installed")
                    .setContentText("Tap to open AccessNav")
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build())
            }
        }.onFailure { AppLog.d("Update", "Update notification unavailable: ${it.javaClass.simpleName}") }
        runCatching { ctx.startActivity(launch) }
            .onFailure { AppLog.d("Update", "Automatic reopen unavailable: ${it.javaClass.simpleName}") }
    }
}
