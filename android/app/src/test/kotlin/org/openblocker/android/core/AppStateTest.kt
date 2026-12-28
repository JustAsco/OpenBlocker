package org.openblocker.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppStateTest {
    private val now = 1_000_000L
    private val hour = 3_600_000L
    private val catalog = Catalog.parse(File("../../src-tauri/core/catalog.json").readText())

    private val instagram = BlockList(1, services = setOf("instagram.com"), duration = Duration.ALWAYS)
    private val youtube = BlockList(2, services = setOf("youtube.com"), duration = Duration.HOURS_4)

    @Test
    fun `Instagram always and YouTube for 4 hours`() {
        val first = AppState(listOf(instagram, youtube)).edit(1) { it.start(now) }!!
        assertEquals("the other one isn't running yet", listOf(1), first.active(now).map { it.id })
        assertFalse("youtube.com" in first.domains(catalog, now))

        val s = first.edit(2) { it.start(now + hour) }!!
        fun sites(at: Long) = s.domains(catalog, at)
        fun blocks(app: String, at: Long) = s.blocking(app, false, catalog, at).isNotEmpty()

        assertTrue(sites(now + hour).containsAll(listOf("instagram.com", "youtube.com", "youtu.be")))
        assertTrue(blocks("com.instagram.android", now + hour) && blocks("com.google.android.youtube", now + hour))
        assertFalse("not the whole categories", "facebook.com" in sites(now + hour) || blocks("com.netflix.mediaclient", now + hour))
        assertEquals("only one of them has an end", now + 5 * hour, s.nextEnd(now + hour))

        val later = now + 5 * hour
        assertTrue(s.isBlocking(later))
        assertNull(s.nextEnd(later))
        assertTrue("instagram.com" in sites(later) && "youtube.com" !in sites(later))
        assertTrue(blocks("com.instagram.android", later) && !blocks("com.google.android.youtube", later))
    }

    @Test
    fun `what two blocks cover is free when both are over`() {
        val s = AppState(listOf(instagram.copy(block = Block(now, now + hour, Lock.NONE)), instagram.copy(id = 2, block = Block(now, now + 2 * hour, Lock.NONE))))
        assertEquals(listOf(1, 2), s.blocking("com.instagram.android", false, catalog, now).map { it.id })
        assertEquals(listOf(2), s.blocking("com.instagram.android", false, catalog, now + hour).map { it.id })
        assertTrue("instagram.com" in s.domains(catalog, now + hour))
        assertEquals(now + 2 * hour, s.nextEnd(now + hour))
        assertTrue(s.domains(catalog, now + 2 * hour).isEmpty())
    }

    @Test
    fun `a lock is about its own list only`() {
        val s = AppState(listOf(instagram.start(now, now + hour, Lock.TIMER)!!, youtube.start(now, now + hour, Lock.NONE)!!))
        assertNull(s.edit(1) { it.stop(now + 1) })
        assertNull(s.edit(1) { it.setService("instagram.com", false, now + 1) })
        assertNull(s.remove(1, now + 1))
        assertNull(s.edit(2) { it.stop(now + 1) }!!.list(2)!!.block)
        assertEquals(listOf(1), s.remove(2, now + 1)!!.lists.map { it.id })
        assertEquals("over", listOf(2), s.remove(1, now + hour)!!.lists.map { it.id })
        assertNull("no such list", s.edit(3) { it })
    }

    @Test
    fun `new lists are empty and get a number of their own`() {
        val s = AppState(listOf(instagram, youtube)).remove(1, now)!!.add()
        assertEquals(BlockList(3), s.lists.last())
        assertEquals("never filled", listOf(2), s.tidy(now).lists.map { it.id })
        assertEquals(listOf(BlockList(1)), AppState(emptyList()).add().lists)

        val running = AppState(listOf(instagram.start(now, now + hour, Lock.NONE)!!.setService("instagram.com", false, now)!!))
        assertEquals("still running", running, running.tidy(now))
        assertTrue(running.tidy(now + hour).lists.isEmpty())
    }

    @Test
    fun `survives saving and loading`() {
        for (s in listOf(
            AppState(),
            AppState(emptyList()),
            AppState(listOf(BlockList(7, sites = listOf("b.com", "a.com"), apps = setOf("com.a", "com.b"))), websitesOnly = true),
            AppState(listOf(instagram.start(now)!!, youtube.copy(lock = Lock.TIMER).start(now)!!, BlockList(3))),
            AppState(listOf(instagram.copy(lock = Lock.TEXT, unlockText = UnlockSettings(UnlockStyle.REFLECTION, 250)).start(now)!!)),
        )) {
            assertEquals(s, AppState.fromJson(s.toJson()))
        }
        assertEquals("missing fields are defaults", AppState(), AppState.fromJson("{}"))
    }

    @Test
    fun `the single block from before becomes the first list`() {
        val old = """{"version":1,"categories":["news"],"sites":["a.com"],"apps":["com.a"],"unlockText":{"style":"reflection","length":250},"websitesOnly":true"""
        val list = BlockList(1, setOf("news"), emptySet(), listOf("a.com"), setOf("com.a"), unlockText = UnlockSettings(UnlockStyle.REFLECTION, 250))
        assertEquals(AppState(listOf(list), websitesOnly = true), AppState.fromJson("$old}"))

        val locked = AppState.fromJson("""$old,"block":{"startedAt":1,"endsAt":$now,"lock":"timer"}}""").lists.single()
        assertEquals(list.copy(lock = Lock.TIMER, block = Block(1, now, Lock.TIMER)), locked)
        assertNull("still locked", locked.stop(now - 1))

        val endless = AppState.fromJson("""$old,"block":{"startedAt":1,"endsAt":null,"lock":"text"}}""").lists.single()
        assertEquals(list.copy(duration = Duration.ALWAYS, lock = Lock.TEXT, block = Block(1, null, Lock.TEXT)), endless)
        assertNotNull(endless.unlock(now))
    }

    @Test
    fun `a lock from the first version survives the update`() {
        fun old(endsAt: Any, locked: Boolean) =
            AppState.fromJson("""{"version":1,"categories":["social"],"sites":[],"block":{"startedAt":1,"endsAt":$endsAt,"locked":$locked}}""").lists.single().block
        assertEquals(Block(1, now, Lock.TIMER), old(now, true))
        assertEquals(Block(1, now, Lock.NONE), old(now, false))
        assertEquals(Block(1, null, Lock.NONE), old("null", false))
    }
}
