package org.openblocker.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService

/** Continues a running block after the phone was restarted or the app was updated. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val block = context.blocker.state.value.activeBlock(System.currentTimeMillis())
        if (block == null) return
        if (VpnService.prepare(context) == null) context.blocker.startFiltering() else Notifications.interrupted(context)
    }
}
