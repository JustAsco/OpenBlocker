package org.openblocker.android

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.openblocker.android.apps.AppAccess
import org.openblocker.android.ui.countLabel
import org.openblocker.android.ui.formatTime

object Notifications {
    const val BLOCKING_ID = 1
    private const val INTERRUPTED_ID = 2
    private const val BLOCKING = "blocking"
    private const val INTERRUPTED = "interrupted"

    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    /** The permanent, silent notification Android requires while the filter runs. */
    fun blocking(context: Context, blocker: Blocker): Notification {
        createChannels(context)
        val state = blocker.state.value
        val apps = if (AppAccess.check(context).granted) blocker.blockedApps(state, blocker.apps.value).size else 0
        val count = countLabel(context.resources, state.domains(blocker.catalog).size, apps)
        val endsAt = state.block?.endsAt
        val privateDns = blocker.privateDnsProvider()
        val title = if (privateDns == null) {
            context.getString(R.string.notification_blocking, count)
        } else {
            context.getString(R.string.private_dns_blocking_title)
        }
        val text = when {
            privateDns != null -> context.getString(R.string.private_dns_blocking_text, privateDns)
            endsAt == null -> context.getString(R.string.until_turned_off)
            else -> context.getString(R.string.until_time, formatTime(context, endsAt))
        }
        return NotificationCompat.Builder(context, BLOCKING)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(context))
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /** Tells the user that Android or another VPN stopped the filter during a block. */
    fun interrupted(context: Context) {
        createChannels(context)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
        ) {
            return
        }
        NotificationManagerCompat.from(context).notify(
            INTERRUPTED_ID,
            NotificationCompat.Builder(context, INTERRUPTED)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle(context.getString(R.string.paused_title))
                .setContentText(context.getString(R.string.paused_text))
                .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.paused_text)))
                .setContentIntent(openApp(context))
                .setAutoCancel(true)
                .build(),
        )
    }

    fun clearInterrupted(context: Context) = NotificationManagerCompat.from(context).cancel(INTERRUPTED_ID)

    private fun createChannels(context: Context) {
        NotificationManagerCompat.from(context).createNotificationChannelsCompat(
            listOf(
                NotificationChannelCompat.Builder(BLOCKING, NotificationManagerCompat.IMPORTANCE_LOW)
                    .setName(context.getString(R.string.channel_blocking)).setShowBadge(false).build(),
                NotificationChannelCompat.Builder(INTERRUPTED, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                    .setName(context.getString(R.string.channel_interrupted)).build(),
            ),
        )
    }
}
