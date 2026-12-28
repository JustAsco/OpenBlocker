package org.openblocker.android.core

import org.junit.Assert.assertEquals
import org.junit.Test

class VisibleAppsTest {
    private val visible = VisibleApps()

    @Test
    fun `follows from app to app`() {
        visible.cameToFront("home", "Launcher", 1)
        visible.left("home", "Launcher")
        visible.cameToFront("insta", "Splash", 2)
        assertEquals(mapOf("insta" to 2L), visible.apps)
        // The next screen comes before the previous one has left, or after.
        visible.cameToFront("insta", "Main", 3)
        visible.left("insta", "Splash")
        assertEquals(mapOf("insta" to 3L), visible.apps)
        visible.left("insta", "Main")
        assertEquals(emptyMap<String, Long>(), visible.apps)
    }

    @Test
    fun `sees both sides of a split screen`() {
        visible.cameToFront("notes", "Main", 1)
        visible.cameToFront("insta", "Main", 2)
        assertEquals(mapOf("notes" to 1L, "insta" to 2L), visible.apps)
    }

    @Test
    fun `reading the same events again changes nothing`() {
        repeat(2) {
            visible.cameToFront("a", "Main", 1)
            visible.left("a", "Main")
            visible.cameToFront("b", "Main", 1)
        }
        assertEquals(mapOf("b" to 1L), visible.apps)
    }

    @Test
    fun `only the newest counts among old events`() {
        visible.cameToFront("crashed", "Main", 1)
        visible.cameToFront("home", "Launcher", 2)
        visible.keepNewest()
        assertEquals(mapOf("home" to 2L), visible.apps)
        visible.left("home", "Launcher")
        visible.keepNewest()
        assertEquals(emptyMap<String, Long>(), visible.apps)
    }
}
