package org.openblocker.android.ui

import android.content.Context
import android.content.res.Resources
import android.text.format.DateFormat
import android.text.format.DateUtils
import org.openblocker.android.Blocker
import org.openblocker.android.R
import org.openblocker.android.core.BlockList
import org.openblocker.android.core.Category
import org.openblocker.android.core.Domains
import java.util.Date
import java.util.Locale

/** "14:30", or "Tue 14:30" if that isn't today, in the phone's own format. */
fun formatTime(context: Context, millis: Long): String {
    val time = DateFormat.getTimeFormat(context).format(Date(millis))
    if (DateUtils.isToday(millis)) return time
    return DateUtils.formatDateTime(context, millis, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY) + " " + time
}

/** "until 14:30" or "until you turn it off". */
fun untilLabel(context: Context, endsAt: Long?): String =
    if (endsAt == null) context.getString(R.string.until_turned_off) else context.getString(R.string.until_time, formatTime(context, endsAt))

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

/** What's on a list, by name: "Social media", "YouTube", "reddit.com", "Clock". */
fun names(context: Context, blocker: Blocker, list: BlockList): List<String> =
    blocker.catalog.categories.filter { it.id in list.categories }.map { categoryName(context, it) } +
        list.services.map { blocker.catalog.service(it).name }.sortedBy(String::lowercase) +
        list.sites.map(Domains::display) +
        list.apps.map(blocker.installed::name).sortedBy(String::lowercase)

/** "Instagram", or "Social media +2" for a list with more on it. */
fun shortName(context: Context, blocker: Blocker, list: BlockList): String {
    val names = names(context, blocker, list)
    return if (names.size > 1) "${names.first()} +${names.size - 1}" else names.firstOrNull().orEmpty()
}

fun categoryName(context: Context, category: Category): String = when (category.id) {
    "social" -> context.getString(R.string.category_social)
    "video" -> context.getString(R.string.category_video)
    "gaming" -> context.getString(R.string.category_gaming)
    "news" -> context.getString(R.string.category_news)
    "shopping" -> context.getString(R.string.category_shopping)
    "chat" -> context.getString(R.string.category_chat)
    "music" -> context.getString(R.string.category_music)
    "gambling" -> context.getString(R.string.category_gambling)
    "adult" -> context.getString(R.string.category_adult)
    "browsers" -> context.getString(R.string.category_browsers)
    else -> category.name // added to the catalog later
}
