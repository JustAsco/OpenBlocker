package org.openblocker.android.core

import org.junit.Assert.assertEquals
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
        assertNull("programs only", catalog.category("browsers"))
        assertTrue("the default is there", catalog.category(AppState().categories.single()) != null)
    }

    @Test
    fun `every domain can be blocked as it is written`() {
        for (domain in catalog.categories.flatMap { it.domains }) assertEquals(domain, Domains.normalize(domain))
    }

    @Test
    fun `related domains are included`() {
        val domains = AppState(categories = setOf("video")).domains(catalog)
        assertTrue("youtube.com" in domains && "youtu.be" in domains)
    }
}
