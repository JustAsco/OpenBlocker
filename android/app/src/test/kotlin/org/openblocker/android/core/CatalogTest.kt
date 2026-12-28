package org.openblocker.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Tests against the real catalog.json, so a change made for the desktop app can't break this one. */
class CatalogTest {
    private val catalog = Catalog.parse(File("../../src-tauri/core/catalog.json").readText())

    @Test
    fun `has the categories that are about whole websites`() {
        for (id in listOf("social", "video", "gaming", "news", "shopping", "chat", "music", "gambling", "adult")) {
            assertNotNull(id, catalog.category(id))
        }
        assertNull("parts of websites can't be blocked here", catalog.category("shorts"))
        assertNotNull("apps only", catalog.category("browsers"))
        assertTrue("the default is there", AppState().lists.single().categories.all { catalog.category(it) != null })
    }

    @Test
    fun `every domain can be blocked as it is written`() {
        for (domain in catalog.categories.flatMap { it.domains }) assertEquals(domain, Domains.normalize(domain))
    }

    @Test
    fun `categories include apps`() {
        fun blocks(category: String, app: String, isGame: Boolean = false) = BlockList(1, categories = setOf(category)).blocksApp(app, isGame, catalog)
        assertTrue(blocks("social", "com.instagram.android"))
        assertTrue(blocks("chat", "com.whatsapp"))
        assertFalse(blocks("social", "com.whatsapp"))
        assertTrue("every game", blocks("gaming", "com.some.game", isGame = true))
        assertFalse(blocks("social", "com.some.game", isGame = true))
        assertTrue("chosen by the user", BlockList(1, apps = setOf("com.a")).blocksApp("com.a", false, catalog))
    }

    @Test
    fun `apps are written as package names`() {
        val name = Regex("""[a-zA-Z]\w*(\.[a-zA-Z]\w*)+""")
        val apps = catalog.categories.flatMap { it.apps }
        assertTrue(apps.size > 50)
        for (app in apps) assertTrue(app, name.matches(app))
        assertEquals("each in one category", apps.size, apps.toSet().size)
    }

    @Test
    fun `related domains are included`() {
        val domains = BlockList(1, categories = setOf("video")).domains(catalog)
        assertTrue("youtube.com" in domains && "youtu.be" in domains)
    }

    @Test
    fun `a service is a website and its app`() {
        val list = BlockList(1, services = setOf("instagram.com"))
        assertTrue("instagram.com" in list.domains(catalog))
        assertTrue(list.blocksApp("com.instagram.android", false, catalog))
        assertFalse(list.blocksApp("com.facebook.katana", false, catalog))
        assertEquals("counted as one, whatever else belongs to it", 1, list.websites(catalog).size)

        val ids = catalog.categories.flatMap { it.services }.map { it.id }
        assertEquals("each in one category", ids.size, ids.toSet().size)
        assertEquals("gone from the catalog, but still blocked", setOf("gone.com"), BlockList(1, services = setOf("gone.com")).domains(catalog))
    }

    @Test
    fun `finds services by name and address`() {
        fun find(text: String) = catalog.search(text).map { it.id }
        assertEquals("instagram.com", find("insta").first())
        assertEquals("youtube.com", find(" YouTube ").first())
        assertEquals("the best match first", "x.com", find("x").first())
        assertTrue(find("").isEmpty() && find("no such thing").isEmpty())
    }
}
