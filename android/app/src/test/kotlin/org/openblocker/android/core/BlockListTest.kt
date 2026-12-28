package org.openblocker.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class BlockListTest {
    private val now = 1_000_000L
    private val hour = 3_600_000L
    private val social = BlockList(id = 1, categories = setOf("social"))

    private fun category(id: String) = Category(id, id, "", "", listOf(Service("One", listOf("$id-one.com")), Service("Two", listOf("$id-two.com"))), emptySet(), emptyList())

    @Test
    fun `a block ends by itself`() {
        val s = social.start(now, now + hour, Lock.NONE)!!
        assertNotNull(s.activeBlock(now + hour - 1))
        assertNull(s.activeBlock(now + hour))
        assertNotNull(social.start(now, null, Lock.NONE)!!.activeBlock(now + 1000 * hour))
    }

    @Test
    fun `a flexible block can be changed and stopped`() {
        val s = social.copy(sites = listOf("a.com")).start(now, now + hour, Lock.NONE)!!
        assertNull(s.stop(now)!!.block)
        assertEquals(emptyList<String>(), s.removeSite("a.com", now)!!.sites)
        assertEquals(emptySet<String>(), s.setCategory(category("social"), false, now)!!.categories)
        assertEquals(now + 1000, s.start(now, now + 1000, Lock.NONE)!!.block!!.endsAt)
    }

    @Test
    fun `a locked block only gets longer and covers more`() {
        val s = social.copy(sites = listOf("a.com")).start(now, now + hour, Lock.TIMER)!!
        assertNull("stop", s.stop(now + 1))
        assertNull("remove a site", s.removeSite("a.com", now + 1))
        assertNull("switch a category off", s.setCategory(category("social"), false, now + 1))
        assertNull("replace it by a shorter one", s.start(now + 1, now + 2, Lock.TIMER))
        assertNull("replace it by a flexible one", s.start(now + 1, now + 2 * hour, Lock.NONE))
        assertNull("replace it by an endless one, which can't be locked", s.start(now + 1, null, Lock.TIMER))

        assertEquals(now + 2 * hour, s.start(now + 1, now + 2 * hour, Lock.TIMER)!!.block!!.endsAt)
        assertEquals(now + hour + 900_000, s.extend(now + 1, 900_000)!!.block!!.endsAt)
        assertEquals(listOf("b.com", "a.com"), s.addSite("b.com").sites)
        assertTrue("video" in s.setCategory(category("video"), true, now + 1)!!.categories)
        assertNotNull("switching off what is off", s.setCategory(category("news"), false, now + 1))
        assertTrue("youtube.com" in s.setService("youtube.com", true, now + 1)!!.services)

        // Once it's over, everything is possible again.
        assertNotNull(s.stop(now + hour))
        assertNotNull(s.removeSite("a.com", now + hour))
    }

    @Test
    fun `a block with a text is as strict as a locked one until the text is typed`() {
        val s = social.copy(sites = listOf("a.com")).start(now, now + hour, Lock.TEXT)!!
        assertNull("stop", s.stop(now + 1))
        assertNull("remove a site", s.removeSite("a.com", now + 1))
        assertNull("switch a category off", s.setCategory(category("social"), false, now + 1))
        assertNull("replace it by a shorter one", s.start(now + 1, now + 2, Lock.TEXT))
        assertNull("replace it by a flexible one", s.start(now + 1, now + 2 * hour, Lock.NONE))
        assertNull("shorten the text", s.setUnlockText(UnlockSettings(length = 20), now + 1))
        assertNotNull("make it stricter", s.start(now + 1, now + 2 * hour, Lock.TIMER))
        assertNotNull("make it longer", s.extend(now + 1, 1000))

        assertNull(s.unlock(now + 1)!!.block)
        assertNull("a lock has no text", social.start(now, now + hour, Lock.TIMER)!!.unlock(now + 1))
    }

    @Test
    fun `apps follow the same rules as websites`() {
        val s = social.addApp("com.a").start(now, now + hour, Lock.TIMER)!!
        assertNull(s.removeApp("com.a", now + 1))
        assertNotNull("wasn't there", s.removeApp("com.b", now + 1))
        assertEquals(setOf("com.a", "com.b"), s.addApp("com.b").apps)
        assertEquals(emptySet<String>(), s.removeApp("com.a", now + hour)!!.apps)
    }

    @Test
    fun `a block with a text can be endless`() {
        val s = social.start(now, null, Lock.TEXT)!!
        assertNull(s.stop(now + 1000 * hour))
        assertNull("an end is shorter", s.start(now + 1, now + hour, Lock.TIMER))
        assertNull(s.unlock(now + 1000 * hour)!!.block)
    }

    @Test
    fun `there is no lock without an end`() {
        assertThrows(IllegalArgumentException::class.java) { Block(now, null, Lock.TIMER) }
        assertEquals(Lock.NONE, social.start(now, null, Lock.TIMER)!!.block!!.lock)
    }

    @Test
    fun `only a running block with an end can be extended`() {
        assertNull(social.extend(now, 1))
        assertNull(social.start(now, null, Lock.NONE)!!.extend(now, 1))
        assertNull(social.start(now, now + 1, Lock.NONE)!!.extend(now + 1, 1))
        assertNull("already over", social.start(now, now, Lock.NONE))
    }

    @Test
    fun `starts the way it was set up`() {
        assertEquals(Block(now, now + 4 * hour, Lock.TIMER), social.copy(duration = Duration.HOURS_4, lock = Lock.TIMER).start(now)!!.block)
        assertEquals(Block(now, null, Lock.TEXT), social.copy(duration = Duration.ALWAYS, lock = Lock.TEXT).start(now)!!.block)

        val endless = social.copy(duration = Duration.ALWAYS, lock = Lock.TIMER)
        assertEquals("can't be locked", Lock.NONE, endless.effectiveLock)
        assertEquals(Block(now, null, Lock.NONE), endless.start(now)!!.block)
        assertEquals("remembered for a block with an end", Lock.TIMER, endless.copy(duration = Duration.HOUR_1).effectiveLock)
    }

    @Test
    fun `the rest of the day ends at midnight`() {
        val berlin = ZoneId.of("Europe/Berlin")
        val evening = 1_798_484_400_000 // 2026-12-28 20:00
        assertEquals(evening + 4 * hour, Duration.REST_OF_DAY.endsAt(evening, berlin))
        assertEquals("a whole day from midnight on", evening + 28 * hour, Duration.REST_OF_DAY.endsAt(evening + 4 * hour, berlin))
    }

    @Test
    fun `a category takes the place of its single services`() {
        val s = BlockList(1, services = setOf("news-one.com", "other.com"))
        assertEquals(BlockList(1, categories = setOf("news"), services = setOf("other.com")), s.setCategory(category("news"), true, now))
    }

    @Test
    fun `a single service follows the same rules as websites`() {
        val s = BlockList(1).setService("a.com", true, now)!!.start(now, now + hour, Lock.TIMER)!!
        assertNull(s.setService("a.com", false, now + 1))
        assertNotNull("wasn't there", s.setService("b.com", false, now + 1))
        assertTrue(s.setService("a.com", false, now + hour)!!.isEmpty)
        assertFalse(s.isEmpty)
    }
}
