package org.openblocker.android.apps

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.text.format.DateUtils
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.openblocker.android.BlockedActivity
import org.openblocker.android.Blocker
import org.openblocker.android.core.VisibleApps

/**
 * Blocks apps: looks twice a second which app is on screen, and opens [BlockedActivity] over a
 * blocked one. Android has no way of being told instead, short of an accessibility service, which
 * could read everything on the screen.
 *
 * What it reads is only compared with the block list, never stored.
 */
class AppWatcher(private val context: Context, private val blocker: Blocker) {
    private val usage = context.getSystemService(UsageStatsManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private var job: Job? = null

    /** Watches while a block is running and the screen is on. To be called again when the screen turns on. */
    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.Default) {
            val watch = Watch()
            while (isActive && power.isInteractive && blocker.state.value.isBlocking(System.currentTimeMillis())) {
                if (AppAccess.check(context).granted) {
                    watch.look()
                    delay(LOOK_EVERY_MS)
                } else {
                    delay(CHECK_ACCESS_EVERY_MS)
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private inner class Watch {
        private val visible = VisibleApps()
        private val neverBlocked = blocker.installed.neverBlocked()
        private val games = HashMap<String, Boolean>()
        private var readUntil = 0L

        private var handled: Pair<String, Long>? = null
        private var handledAt = 0L
        private var sentHome = false

        fun look() {
            read()
            val now = System.currentTimeMillis()
            val blocked = visible.apps.entries.firstOrNull { isBlocked(it.key) }?.toPair() ?: return
            when {
                blocked != handled -> {
                    handled = blocked
                    handledAt = now
                    sentHome = false
                    context.startActivity(BlockedActivity.intent(context, blocked.first))
                }
                // Still there, e.g. next to the block screen on a split screen.
                !sentHome && now - handledAt > GONE_AFTER_MS -> {
                    Log.i(TAG, "still on screen, going to the home screen")
                    sentHome = true
                    context.startActivity(BlockedActivity.homeIntent())
                }
            }
        }

        private fun isBlocked(app: String): Boolean =
            app !in neverBlocked && blocker.state.value
                .blocking(app, games.getOrPut(app) { blocker.installed.isGame(app) }, blocker.catalog, System.currentTimeMillis())
                .isNotEmpty()

        /** Catches up with what happened since the last look. */
        @Suppress("DEPRECATION") // the new names of the events mean the same, but don't exist on Android 8 and 9
        private fun read() {
            val now = System.currentTimeMillis()
            val first = readUntil == 0L || readUntil > now // the clock was turned back
            if (first) visible.clear()
            // An app can have been open for hours when the watching starts.
            val events = usage.queryEvents(if (first) now - DateUtils.DAY_IN_MILLIS else readUntil, now + 1) ?: return
            val event = UsageEvents.Event()
            while (events.getNextEvent(event)) {
                val app = event.packageName ?: continue
                val screen = event.className.orEmpty()
                when (event.eventType) {
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> visible.cameToFront(app, screen, event.timeStamp)
                    UsageEvents.Event.MOVE_TO_BACKGROUND, ACTIVITY_STOPPED -> visible.left(app, screen)
                    DEVICE_SHUTDOWN, DEVICE_STARTUP -> visible.clear()
                }
                readUntil = maxOf(readUntil, event.timeStamp) // the same moment is read again: there may be more to come
            }
            if (first) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) visible.keepNewest()
                readUntil = maxOf(readUntil, 1)
            }
        }
    }

    private companion object {
        const val TAG = "OpenBlocker"
        const val LOOK_EVERY_MS = 500L
        const val CHECK_ACCESS_EVERY_MS = 2_000L
        const val GONE_AFTER_MS = 1_500L

        // From UsageEvents.Event. Android 8 and 9 don't report them.
        const val ACTIVITY_STOPPED = 23
        const val DEVICE_SHUTDOWN = 26
        const val DEVICE_STARTUP = 27
    }
}
