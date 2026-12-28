package org.openblocker.android.apps

import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import android.provider.Settings

/** The two permissions for blocking apps. Android only lets the user grant them, in its settings. */
data class AppAccess(
    /** Seeing which app is open. */
    val usage: Boolean,
    /** Opening the block screen on top of it. */
    val overlay: Boolean,
) {
    val granted: Boolean get() = usage && overlay

    companion object {
        fun check(context: Context) = AppAccess(usage = mayReadUsage(context), overlay = Settings.canDrawOverlays(context))

        @Suppress("DEPRECATION") // its replacements come and go, this one works on every version
        private fun mayReadUsage(context: Context): Boolean = context.getSystemService(AppOpsManager::class.java)
            .checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED

        fun openUsageSettings(context: Context) = open(context, Settings.ACTION_USAGE_ACCESS_SETTINGS)
        fun openOverlaySettings(context: Context) = open(context, Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        fun openAppInfo(context: Context) = open(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS)

        /** Opens a settings page, for this app right away where the phone supports that. */
        private fun open(context: Context, page: String) {
            val forThisApp = Intent(page, Uri.fromParts("package", context.packageName, null))
            for (intent in listOf(forThisApp, Intent(page), Intent(Settings.ACTION_SETTINGS))) {
                try {
                    context.startActivity(intent)
                    return
                } catch (_: ActivityNotFoundException) {
                    // the next one is more general
                }
            }
        }
    }
}
