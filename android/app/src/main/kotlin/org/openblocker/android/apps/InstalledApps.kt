package org.openblocker.android.apps

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.provider.Settings
import android.telecom.TelecomManager
import androidx.core.graphics.drawable.toBitmap
import java.text.Collator

data class InstalledApp(val packageName: String, val name: String, val isGame: Boolean)

/** What the phone knows about its apps. */
class InstalledApps(private val context: Context) {
    private val packages: PackageManager = context.packageManager

    /** Everything that can be opened and may be blocked, by name. Takes a moment: not for the main thread. */
    fun all(): List<InstalledApp> {
        val never = neverBlocked()
        return handling(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER))
            .filter { it !in never }
            .mapNotNull { name -> info(name)?.let { InstalledApp(name, it.loadLabel(packages).toString(), isGame(it)) } }
            .sortedWith(compareBy(Collator.getInstance()) { it.name })
    }

    /**
     * Apps the phone can't be used without: you could end up unable to get anywhere, to make a call
     * or to take OpenBlocker's permissions away again.
     */
    fun neverBlocked(): Set<String> = buildSet {
        add(context.packageName)
        add("com.android.systemui")
        add("com.android.phone") // emergency calls
        addAll(handling(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)))
        addAll(handling(Intent(Settings.ACTION_SETTINGS)))
        context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage?.let(::add)
    }

    private fun handling(intent: Intent): Set<String> = packages.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }.toSet()

    private fun info(packageName: String): ApplicationInfo? = try {
        packages.getApplicationInfo(packageName, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    fun isGame(packageName: String): Boolean = info(packageName)?.let(::isGame) == true

    @Suppress("DEPRECATION") // older games only have the flag
    private fun isGame(info: ApplicationInfo): Boolean =
        info.category == ApplicationInfo.CATEGORY_GAME || info.flags and ApplicationInfo.FLAG_IS_GAME != 0

    /** The app's name, or its package name if it isn't installed (any more). */
    fun name(packageName: String): String = info(packageName)?.loadLabel(packages)?.toString() ?: packageName

    fun icon(packageName: String, pixels: Int): Bitmap? = try {
        packages.getApplicationIcon(packageName).toBitmap(pixels, pixels)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
}
