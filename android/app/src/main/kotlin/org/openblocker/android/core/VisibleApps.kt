package org.openblocker.android.core

/**
 * Works out which apps are on screen from what Android reports: every single screen ("activity") of
 * an app that comes to the front or leaves it. There can be several at once, on a split screen.
 */
class VisibleApps {
    private data class Screen(val app: String, val name: String)

    private val since = LinkedHashMap<Screen, Long>()

    fun cameToFront(app: String, screen: String, at: Long) {
        val key = Screen(app, screen)
        since.remove(key) // so the newest is always the last
        since[key] = at
    }

    fun left(app: String, screen: String) {
        since.remove(Screen(app, screen))
    }

    /**
     * Forgets all but the newest. For events from long ago on Android 8 and 9: an app that crashed
     * while it was on screen never left it, as far as they report.
     */
    fun keepNewest() {
        val newest = since.entries.lastOrNull()?.toPair()
        since.clear()
        if (newest != null) since[newest.first] = newest.second
    }

    fun clear() = since.clear()

    /** The apps on screen, and when each came there (its newest screen, if it opened several). */
    val apps: Map<String, Long> get() = since.entries.associate { it.key.app to it.value }
}
