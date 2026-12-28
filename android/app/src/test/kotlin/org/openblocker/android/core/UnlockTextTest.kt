package org.openblocker.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Tests against the real texts.json, which belongs to the desktop app as well. */
class UnlockTextTest {
    private val texts = UnlockTexts.parse(File("../../src-tauri/core/texts.json").readText())

    private fun create(style: UnlockStyle, length: Int, language: String = "en", seed: Int = 1) =
        texts.create(UnlockSettings(style, length), language, "Social media", 42, "17:30", Random(seed))

    @Test
    fun `random characters have exactly the length and nothing ambiguous`() {
        for (length in listOf(20, 120, 500)) {
            val text = create(UnlockStyle.RANDOM, length)
            assertEquals(length, text.length)
            assertTrue(text, text.all { it.isLetterOrDigit() && it !in "lI1oO0" })
        }
        assertNotEquals(create(UnlockStyle.RANDOM, 50, seed = 1), create(UnlockStyle.RANDOM, 50, seed = 2))
    }

    @Test
    fun `sentences are filled in, long enough and can be typed`() {
        for (language in listOf("en", "de")) {
            for (seed in 1..50) {
                val text = create(UnlockStyle.REFLECTION, 400, language, seed)
                assertTrue(text.length in 400..700)
                assertFalse(text, '{' in text || "  " in text)
                // What a phone's keyboard has on its first pages.
                assertTrue(text, text.all { it.isLetterOrDigit() || it in " .,:?!'" })
            }
        }
        // Every sentence once before any comes twice.
        val all = create(UnlockStyle.REFLECTION, 500, "en", 3).split(". ")
        assertEquals(all.size, all.toSet().size)
    }

    @Test
    fun `languages without texts get English`() {
        assertEquals(create(UnlockStyle.REFLECTION, 100, "en"), create(UnlockStyle.REFLECTION, 100, "fr"))
        assertNotEquals(create(UnlockStyle.REFLECTION, 100, "en"), create(UnlockStyle.REFLECTION, 100, "de"))
    }

    @Test
    fun `tells typing from pasting`() {
        assertEquals(1, insertedCharacters("", "a"))
        assertEquals(1, insertedCharacters("hel", "hell"))
        assertEquals("in the middle", 1, insertedCharacters("helo", "hello"))
        assertEquals("a letter replaced", 1, insertedCharacters("hallo", "hello"))
        assertEquals("deleted", 0, insertedCharacters("hello", "he"))
        assertEquals("all deleted", 0, insertedCharacters("hello", ""))
        assertEquals(0, insertedCharacters("same", "same"))
        assertEquals("pasted", 5, insertedCharacters("ab", "a12345b"))
        assertEquals("a word completed", 3, insertedCharacters("he", "hello"))
    }
}
