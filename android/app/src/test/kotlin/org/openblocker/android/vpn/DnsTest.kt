package org.openblocker.android.vpn

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A DNS query as a phone sends it; type 1 is A, 28 is AAAA, 65 is HTTPS. */
fun query(name: String, type: Int = 1, id: Int = 0x1234, extra: ByteArray = byteArrayOf()): ByteArray {
    val header = byteArrayOf((id shr 8).toByte(), id.toByte(), 1, 0, 0, 1, 0, 0, 0, 0, 0, if (extra.isEmpty()) 0 else 1)
    val labels = name.split('.').flatMap { listOf(it.length.toByte()) + it.toByteArray(Charsets.ISO_8859_1).toList() }
    return header + labels.toByteArray() + byteArrayOf(0, 0, type.toByte(), 0, 1) + extra
}

val EDNS = byteArrayOf(0, 0, 41, 0x10, 0, 0, 0, 0, 0, 0, 0)

class DnsTest {
    @Test
    fun `reads the question`() {
        val q = Dns.question(query("WWW.YouTube.com", type = 28, extra = EDNS))!!
        assertEquals("www.youtube.com", q.name)
        assertEquals(28, q.type)
    }

    @Test
    fun `a blocked name doesn't exist`() {
        val query = query("youtube.com", id = 0xbeef, extra = EDNS)
        val answer = Dns.blocked(query, Dns.question(query)!!)
        assertEquals("same id", 0xbeef, answer.short(0))
        assertEquals("response, recursion desired and available, no such name", 0x8183, answer.short(2))
        assertEquals("one question", 1, answer.short(4))
        assertEquals("no answers", 0, answer.short(6))
        assertEquals(0, answer.short(10))
        assertArrayEquals(query.copyOfRange(12, query.size - EDNS.size), answer.copyOfRange(12, answer.size))
        assertTrue(Dns.isAnswerTo(query, answer, answer.size))
        assertTrue(!Dns.isFailure(answer))
        assertTrue(Dns.isFailure(Dns.failed(query, Dns.question(query)!!)))
    }

    @Test
    fun `ignores everything that isn't a plain query`() {
        val good = query("a.com")
        for (length in 0 until good.size) assertNull("cut to $length", Dns.question(good.copyOf(length)))
        assertNull("a response", Dns.question(good.copyOf().also { it[2] = 0x81.toByte() }))
        assertNull("two questions", Dns.question(good.copyOf().also { it[5] = 2 }))
        assertNull("a compressed name", Dns.question(good.copyOf().also { it[12] = 0xc0.toByte() }))
    }
}
