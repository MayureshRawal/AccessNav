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
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            PostUpdate.reopen(context)
            return
        }
        val version = intent.getStringExtra(EXTRA_VERSION)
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
                    PostUpdate.clearExpected(context, version)
                    Updater.finished(false, "Android didn't show the install prompt.")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                AppLog.d("Update", "Installed ${intent.getStringExtra(EXTRA_VERSION)}")
                Updater.finished(true, null)
                PostUpdate.reopen(context, fromInstaller = true)
            }
            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                PostUpdate.clearExpected(context, version)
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
                PostUpdate.clearExpected(context, version)
                AppLog.d("Update", "Install ended: status $status, $message")
                Updater.finished(false, message)
            }
        }
    }

    companion object {
        const val EXTRA_VERSION = "version"
    }
}
