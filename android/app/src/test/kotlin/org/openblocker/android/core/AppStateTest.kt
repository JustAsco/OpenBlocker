package org.openblocker.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AppStateTest {
    private val now = 1_000_000L
    private val hour = 3_600_000L

    @Test
    fun `a block ends by itself`() {
        val s = AppState().start(now, now + hour, Lock.NONE)!!
        assertNotNull(s.activeBlock(now + hour - 1))
        assertNull(s.activeBlock(now + hour))
        assertNotNull(AppState().start(now, null, Lock.NONE)!!.activeBlock(now + 1000 * hour))
    }

    @Test
    fun `a flexible block can be changed and stopped`() {
        val s = AppState(sites = listOf("a.com")).start(now, now + hour, Lock.NONE)!!
        assertNull(s.stop(now)!!.block)
        assertEquals(emptyList<String>(), s.removeSite("a.com", now)!!.sites)
        assertEquals(emptySet<String>(), s.setCategory("social", false, now)!!.categories)
        assertEquals(now + 1000, s.start(now, now + 1000, Lock.NONE)!!.block!!.endsAt)
    }

    @Test
    fun `a locked block only gets longer and covers more`() {
        val s = AppState(sites = listOf("a.com")).start(now, now + hour, Lock.TIMER)!!
        assertNull("stop", s.stop(now + 1))
        assertNull("remove a site", s.removeSite("a.com", now + 1))
        assertNull("switch a category off", s.setCategory("social", false, now + 1))
        assertNull("replace it by a shorter one", s.start(now + 1, now + 2, Lock.TIMER))
        assertNull("replace it by a flexible one", s.start(now + 1, now + 2 * hour, Lock.NONE))
        assertNull("replace it by an endless one, which can't be locked", s.start(now + 1, null, Lock.TIMER))

        assertEquals(now + 2 * hour, s.start(now + 1, now + 2 * hour, Lock.TIMER)!!.block!!.endsAt)
        assertEquals(now + hour + 900_000, s.extend(now + 1, 900_000)!!.block!!.endsAt)
        assertEquals(listOf("b.com", "a.com"), s.addSite("b.com").sites)
        assertTrue("video" in s.setCategory("video", true, now + 1)!!.categories)
        assertNotNull("switching off what is off", s.setCategory("news", false, now + 1))

        // Once it's over, everything is possible again.
        assertNotNull(s.stop(now + hour))
        assertNotNull(s.removeSite("a.com", now + hour))
    }

    @Test
    fun `a block with a text is as strict as a locked one until the text is typed`() {
        val s = AppState(sites = listOf("a.com")).start(now, now + hour, Lock.TEXT)!!
        assertNull("stop", s.stop(now + 1))
        assertNull("remove a site", s.removeSite("a.com", now + 1))
        assertNull("switch a category off", s.setCategory("social", false, now + 1))
        assertNull("replace it by a shorter one", s.start(now + 1, now + 2, Lock.TEXT))
        assertNull("replace it by a flexible one", s.start(now + 1, now + 2 * hour, Lock.NONE))
        assertNull("shorten the text", s.setUnlockText(UnlockSettings(length = 20), now + 1))
        assertNotNull("make it stricter", s.start(now + 1, now + 2 * hour, Lock.TIMER))
        assertNotNull("make it longer", s.extend(now + 1, 1000))

        assertNull(s.unlock(now + 1)!!.block)
        assertNull("a lock has no text", AppState().start(now, now + hour, Lock.TIMER)!!.unlock(now + 1))
    }

    @Test
    fun `apps follow the same rules as websites`() {
        val s = AppState().addApp("com.a").start(now, now + hour, Lock.TIMER)!!
        assertNull(s.removeApp("com.a", now + 1))
        assertNotNull("wasn't there", s.removeApp("com.b", now + 1))
        assertEquals(setOf("com.a", "com.b"), s.addApp("com.b").apps)
        assertEquals(emptySet<String>(), s.removeApp("com.a", now + hour)!!.apps)
    }

    @Test
    fun `a block with a text can be endless`() {
        val s = AppState().start(now, null, Lock.TEXT)!!
        assertNull(s.stop(now + 1000 * hour))
        assertNull("an end is shorter", s.start(now + 1, now + hour, Lock.TIMER))
        assertNull(s.unlock(now + 1000 * hour)!!.block)
    }

    @Test
    fun `there is no lock without an end`() {
        assertThrows(IllegalArgumentException::class.java) { Block(now, null, Lock.TIMER) }
        assertEquals(Lock.NONE, AppState().start(now, null, Lock.TIMER)!!.block!!.lock)
    }

    @Test
    fun `only a running block with an end can be extended`() {
        assertNull(AppState().extend(now, 1))
        assertNull(AppState().start(now, null, Lock.NONE)!!.extend(now, 1))
        assertNull(AppState().start(now, now + 1, Lock.NONE)!!.extend(now + 1, 1))
        assertNull("already over", AppState().start(now, now, Lock.NONE))
    }

    @Test
    fun `survives saving and loading`() {
        for (s in listOf(
            AppState(),
            AppState(categories = emptySet(), sites = listOf("b.com", "a.com")),
            AppState(apps = setOf("com.a", "com.b"), websitesOnly = true),
            AppState().start(now, now + hour, Lock.TIMER)!!,
            AppState().start(now, null, Lock.NONE)!!,
            AppState(unlockText = UnlockSettings(UnlockStyle.REFLECTION, 250)).start(now, null, Lock.TEXT)!!,
        )) {
            assertEquals(s, AppState.fromJson(s.toJson()))
        }
        assertEquals("missing fields are defaults", AppState(), AppState.fromJson("{}"))
    }

    @Test
    fun `a lock from the first version survives the update`() {
        fun old(endsAt: Any, locked: Boolean) =
            AppState.fromJson("""{"version":1,"categories":["social"],"sites":[],"block":{"startedAt":1,"endsAt":$endsAt,"locked":$locked}}""").block
        assertEquals(Block(1, now, Lock.TIMER), old(now, true))
        assertEquals(Block(1, now, Lock.NONE), old(now, false))
        assertEquals(Block(1, null, Lock.NONE), old("null", false))
    }
}
