package org.openblocker.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class DomainsTest {
    /** The same cases as in src-tauri/core/src/hosts.rs, so both apps understand the same input. */
    @Test
    fun `normalizes like the desktop app`() {
        assertEquals("youtube.com", Domains.normalize("https://www.YouTube.com/watch?v=1"))
        assertEquals("reddit.com", Domains.normalize("*.reddit.com"))
        assertEquals("news.ycombinator.com", Domains.normalize("news.ycombinator.com:443"))
        assertEquals("x.com", Domains.normalize("user@x.com:8080/a"))
        assertEquals("reddit.com", Domains.normalize("reddit.com?x=/y"))
        assertEquals("1password.com", Domains.normalize("1password.com"))
        for (bad in listOf("", "localhost", "not a domain.com", "example", "-a.com", "a..com", "a_b.com", "com.", "http://")) {
            assertNull(bad, Domains.normalize(bad))
        }
        for (local in listOf("127.0.0.1", "http://192.168.1.1/admin", "tauri.localhost", "nas.local")) {
            assertNull(local, Domains.normalize(local))
        }
    }

    @Test
    fun `accepts international names`() {
        assertEquals("xn--mller-kva.de", Domains.normalize("https://www.Müller.de/shop"))
        assertEquals("müller.de", Domains.display("xn--mller-kva.de"))
        assertEquals("reddit.com", Domains.display("reddit.com"))
    }

    @Test
    fun `does not depend on the phone's language`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr")) // where "I".lowercase() is "ı"
            assertEquals("wikipedia.org", Domains.normalize("WIKIPEDIA.ORG"))
            assertTrue(setOf("imdb.com").coversHost("WWW.IMDB.COM"))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `notices parts of a website`() {
        assertEquals(SiteInput.PartOfSite("youtube.com"), Domains.parse("https://www.youtube.com/shorts/?x=1"))
        assertEquals(SiteInput.Site("youtube.com"), Domains.parse("https://youtube.com/"))
        assertEquals(SiteInput.Site("youtube.com"), Domains.parse(" youtube.com?a=b/c "))
        assertEquals(SiteInput.Invalid, Domains.parse("youtube"))
    }

    @Test
    fun `a domain covers its subdomains and nothing else`() {
        val blocked = setOf("youtube.com", "t.co", "news.ycombinator.com")
        for (host in listOf("youtube.com", "www.youtube.com", "a.b.youtube.com", "YouTube.com.", "t.co")) {
            assertTrue(host, blocked.coversHost(host))
        }
        for (host in listOf("notyoutube.com", "youtube.com.evil.org", "ycombinator.com", "at.co", "com", "", ".")) {
            assertFalse(host, blocked.coversHost(host))
        }
    }
}
