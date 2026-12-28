package org.openblocker.android.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

enum class UnlockStyle(val id: String) {
    /** Letters and digits: mindless, but tedious. */
    RANDOM("random"),

    /** Sentences about why you want to stop early. */
    REFLECTION("reflection"),
}

/** What to type to end a [Lock.TEXT] block early. Same choices and defaults as on the desktop. */
data class UnlockSettings(val style: UnlockStyle = UnlockStyle.RANDOM, val length: Int = 120) {
    init {
        require(length in LENGTHS) { "length $length" }
    }

    companion object {
        val LENGTHS = 20..500
    }
}

/** Creates the texts to type. The sentences come from texts.json, which the desktop app uses too. */
class UnlockTexts(private val sentences: Map<String, List<String>>) {

    /**
     * A new text for a block of [name] that ends by itself in [minutesLeft], at [until]. Sentences are
     * strung together until the text is long enough, in [language] if there are any, else in English.
     */
    fun create(settings: UnlockSettings, language: String, name: String, minutesLeft: Long, until: String, random: Random = Random): String {
        if (settings.style == UnlockStyle.RANDOM) return String(CharArray(settings.length) { ALPHABET.random(random) })
        val text = StringBuilder()
        // More rounds than one only if all sentences together are too short.
        while (text.length < settings.length) {
            for (sentence in (sentences[language] ?: sentences.getValue("en")).shuffled(random)) {
                if (text.length >= settings.length) break
                if (text.isNotEmpty()) text.append(' ')
                text.append(sentence.replace("{list}", name).replace("{minutes}", minutesLeft.coerceAtLeast(1).toString()).replace("{until}", until))
            }
        }
        return text.toString()
    }

    companion object {
        /** Without characters that look alike, such as l, I and 1. */
        private const val ALPHABET = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        fun parse(json: String): UnlockTexts {
            val o = JSONObject(json)
            fun strings(a: JSONArray) = (0 until a.length()).map(a::getString)
            return UnlockTexts(o.keys().asSequence().associateWith { strings(o.getJSONArray(it)) })
        }
    }
}

/** How many characters one edit put in, wherever it was. Typing puts in one, pasting many. */
fun insertedCharacters(before: CharSequence, after: CharSequence): Int {
    val shorter = minOf(before.length, after.length)
    var start = 0
    while (start < shorter && before[start] == after[start]) start++
    var end = 0
    while (end < shorter - start && before[before.length - 1 - end] == after[after.length - 1 - end]) end++
    return after.length - start - end
}
