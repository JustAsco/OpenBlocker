package org.openblocker.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService

/** Continues running blocks after the phone was restarted or the app was updated. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!context.blocker.state.value.isBlocking(System.currentTimeMillis())) return
        if (VpnService.prepare(context) == null) context.blocker.startFiltering() else Notifications.interrupted(context)
    }
}
