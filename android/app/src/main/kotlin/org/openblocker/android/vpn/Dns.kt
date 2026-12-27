package org.openblocker.android.vpn

import java.util.Locale

/** The one question in a DNS query; [end] is where it stops in the message. */
class Question(val name: String, val type: Int, val end: Int)

/** Reading DNS queries and answering them ourselves (RFC 1035). */
object Dns {
    const val HEADER = 12
    private const val NXDOMAIN = 3
    private const val SERVFAIL = 2
    private const val NOT_IMPLEMENTED = 4
    private const val REFUSED = 5

    /** The question, or null if this isn't an ordinary query with exactly one. */
    fun question(message: ByteArray): Question? {
        if (message.size < HEADER) return null
        val flags = message.short(2)
        if (flags and 0xf800 != 0 || message.short(4) != 1) return null // a response, or not a standard query
        val name = StringBuilder()
        var i = HEADER
        while (true) {
            if (i >= message.size) return null
            val length = message[i++].toInt() and 0xff
            if (length == 0) break
            if (length > 63 || i + length > message.size || name.length > 255) return null
            if (name.isNotEmpty()) name.append('.')
            for (j in i until i + length) name.append((message[j].toInt() and 0xff).toChar())
            i += length
        }
        if (i + 4 > message.size) return null
        return Question(name.toString().lowercase(Locale.ROOT), message.short(i), i + 4)
    }

    /** "This name doesn't exist": how a blocked website is answered. */
    fun blocked(query: ByteArray, question: Question): ByteArray = answer(query, question, NXDOMAIN)

    /** "Couldn't look that up": when no DNS server can be reached, so programs fail right away. */
    fun failed(query: ByteArray, question: Question): ByteArray = answer(query, question, SERVFAIL)

    private fun answer(query: ByteArray, question: Question, code: Int): ByteArray {
        val out = query.copyOf(question.end) // the same id and question, without extra records
        val recursionDesired = query.short(2) and 0x0100
        out.putShort(2, 0x8080 or recursionDesired or code) // response, recursion available
        out.putShort(4, 1)
        for (i in 6 until HEADER) out[i] = 0
        return out
    }

    fun isAnswerTo(query: ByteArray, response: ByteArray, length: Int): Boolean =
        length >= HEADER && response[0] == query[0] && response[1] == query[1] && response[2].toInt() and 0x80 != 0

    /** The server couldn't or didn't want to answer; another one might. "No such name" isn't a failure. */
    fun isFailure(response: ByteArray): Boolean = when (response[3].toInt() and 0x0f) {
        SERVFAIL, NOT_IMPLEMENTED, REFUSED -> true
        else -> false
    }

    /** The server cut the answer short and wants to be asked again over TCP. */
    fun isTruncated(response: ByteArray): Boolean = response[2].toInt() and 0x02 != 0
}
