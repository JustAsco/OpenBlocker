package org.openblocker.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val s = AppState().start(now, now + hour, locked = false)!!
        assertNotNull(s.activeBlock(now + hour - 1))
        assertNull(s.activeBlock(now + hour))
        assertNotNull(AppState().start(now, null, locked = false)!!.activeBlock(now + 1000 * hour))
    }

    @Test
    fun `a flexible block can be changed and stopped`() {
        val s = AppState(sites = listOf("a.com")).start(now, now + hour, locked = false)!!
        assertNull(s.stop(now)!!.block)
        assertEquals(emptyList<String>(), s.removeSite("a.com", now)!!.sites)
        assertEquals(emptySet<String>(), s.setCategory("social", false, now)!!.categories)
        assertEquals(now + 1000, s.start(now, now + 1000, locked = false)!!.block!!.endsAt)
    }

    @Test
    fun `a locked block only gets longer and covers more`() {
        val s = AppState(sites = listOf("a.com")).start(now, now + hour, locked = true)!!
        assertNull("stop", s.stop(now + 1))
        assertNull("remove a site", s.removeSite("a.com", now + 1))
        assertNull("switch a category off", s.setCategory("social", false, now + 1))
        assertNull("replace it by a shorter one", s.start(now + 1, now + 2, locked = true))
        assertNull("replace it by a flexible one", s.start(now + 1, now + 2 * hour, locked = false))
        assertNull("replace it by an endless one, which can't be locked", s.start(now + 1, null, locked = true))

        assertEquals(now + 2 * hour, s.start(now + 1, now + 2 * hour, locked = true)!!.block!!.endsAt)
        assertEquals(now + hour + 900_000, s.extend(now + 1, 900_000)!!.block!!.endsAt)
        assertEquals(listOf("b.com", "a.com"), s.addSite("b.com").sites)
        assertTrue("video" in s.setCategory("video", true, now + 1)!!.categories)
        assertNotNull("switching off what is off", s.setCategory("news", false, now + 1))

        // Once it's over, everything is possible again.
        assertNotNull(s.stop(now + hour))
        assertNotNull(s.removeSite("a.com", now + hour))
    }

    @Test
    fun `there is no lock without an end`() {
        assertThrows(IllegalArgumentException::class.java) { Block(now, null, locked = true) }
        assertFalse(AppState().start(now, null, locked = true)!!.block!!.locked)
    }

    @Test
    fun `only a running block with an end can be extended`() {
        assertNull(AppState().extend(now, 1))
        assertNull(AppState().start(now, null, locked = false)!!.extend(now, 1))
        assertNull(AppState().start(now, now + 1, locked = false)!!.extend(now + 1, 1))
        assertNull("already over", AppState().start(now, now, locked = false))
    }

    @Test
    fun `survives saving and loading`() {
        for (s in listOf(
            AppState(),
            AppState(categories = emptySet(), sites = listOf("b.com", "a.com")),
            AppState().start(now, now + hour, locked = true)!!,
            AppState().start(now, null, locked = false)!!,
        )) {
            assertEquals(s, AppState.fromJson(s.toJson()))
        }
        assertEquals("missing fields are defaults", AppState(), AppState.fromJson("{}"))
    }
}
