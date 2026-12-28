package org.openblocker.android.ui

import android.content.Context
import android.content.res.Resources
import android.text.format.DateFormat
import android.text.format.DateUtils
import org.openblocker.android.R
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/** "14:30", or "Tue 14:30" if that isn't today, in the phone's own format. */
fun formatTime(context: Context, millis: Long): String {
    val time = DateFormat.getTimeFormat(context).format(Date(millis))
    if (DateUtils.isToday(millis)) return time
    return DateUtils.formatDateTime(context, millis, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY) + " " + time
}

/** "25 websites, 3 apps", leaving out what there is none of (unless there's nothing at all). */
fun countLabel(resources: Resources, websites: Int, apps: Int): String = listOfNotNull(
    if (websites > 0 || apps == 0) resources.getQuantityString(R.plurals.websites, websites, websites) else null,
    if (apps > 0) resources.getQuantityString(R.plurals.apps, apps, apps) else null,
).joinToString()

/** "59:59" or "1:59:59". */
fun formatCountdown(millis: Long): String {
    val seconds = (millis.coerceAtLeast(0) + 999) / 1000
    val h = seconds / 3600
    val m = seconds / 60 % 60
    val s = seconds % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%02d:%02d", m, s)
}

/** The next midnight on the phone's clock, also on days when the clocks change. */
fun endOfDay(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
    Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
