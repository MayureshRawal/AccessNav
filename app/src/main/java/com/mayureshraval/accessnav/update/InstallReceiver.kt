package com.mayureshraval.accessnav.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.mayureshraval.accessnav.util.AppLog

/** Receives the installer's result and shows Android's "Update this app?" prompt. */
class InstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    Updater.finished(false, "Android didn't show the install prompt.")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                AppLog.d("Update", "Installed ${intent.getStringExtra(EXTRA_VERSION)}")
                Updater.finished(true, null)
                reopen(context)
            }
            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                // Signed with a different key from the installed app, which
                // happens once when the app moves to its release key.
                AppLog.d("Update", "Install ended: signature conflict, $message")
                Updater.finished(
                    false,
                    "This update is signed with Mayuresh Nav's new release key, so Android can't install it over this " +
                        "version. Uninstall Mayuresh Nav, then install the new version from GitHub. This is needed only once.",
                )
            }
            else -> {
                AppLog.d("Update", "Install ended: status $status, $message")
                Updater.finished(false, message)
            }
        }
    }

    private fun reopen(context: Context) {
        val launch = Intent(context, com.mayureshraval.accessnav.ui.MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val open = android.app.PendingIntent.getActivity(context, 0, launch, android.app.PendingIntent.FLAG_IMMUTABLE)
        val notifications = context.getSystemService(android.app.NotificationManager::class.java)
        // Android can suppress a background activity start after replacing the package.
        // Leave a user-initiated path back into the app in that case.
        if (notifications?.areNotificationsEnabled() == true) {
            notifications.createNotificationChannel(android.app.NotificationChannel(
                "app_updates", "App updates", android.app.NotificationManager.IMPORTANCE_DEFAULT))
            notifications.notify(REOPEN_NOTIFICATION, android.app.Notification.Builder(context, "app_updates")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("AccessNav update installed")
                .setContentText("Tap to reopen AccessNav")
                .setAutoCancel(true)
                .setContentIntent(open)
                .build())
        }
        runCatching { context.startActivity(launch) }
            .onFailure { AppLog.d("Update", "Automatic reopen unavailable: ${it.javaClass.simpleName}") }
    }

    companion object {
        const val REOPEN_NOTIFICATION = 1064
        const val EXTRA_VERSION = "version"
    }
}
