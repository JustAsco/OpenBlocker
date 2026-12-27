package org.openblocker.android.vpn

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val PHONE = 0x0a6fde01
private const val SERVER = 0x0a6fde02

/** Adds up 16-bit words the way a receiver does: over valid data including its checksum the result is 0. */
private fun verify(data: ByteArray, from: Int, to: Int, pseudo: Int = 0): Int {
    var sum = pseudo
    val padded = data.copyOfRange(from, to).let { if (it.size % 2 == 0) it else it + 0 }
    for (i in padded.indices step 2) sum += padded.short(i)
    while (sum shr 16 != 0) sum = (sum and 0xffff) + (sum shr 16)
    return sum.inv() and 0xffff
}

private fun assertValid(packet: ByteArray, protocol: Int) {
    assertEquals("total length", packet.size, packet.short(2))
    assertEquals("IP checksum", 0, verify(packet, 0, 20))
    var pseudo = protocol + packet.size - 20
    for (i in 12 until 20 step 2) pseudo += packet.short(i)
    assertEquals("UDP/TCP checksum", 0, verify(packet, 20, packet.size, pseudo))
}

private fun tcp(flags: Int, sequence: Int, acknowledgement: Int, data: Int = 0): ByteArray {
    val p = ByteArray(40 + data)
    p[0] = 0x45
    p.putShort(2, p.size)
    p[9] = 6
    for ((at, v) in listOf(12 to PHONE, 16 to SERVER, 24 to sequence, 28 to acknowledgement)) {
        p.putShort(at, v ushr 16)
        p.putShort(at + 2, v)
    }
    p.putShort(20, 40000)
    p.putShort(22, 853)
    p[32] = 0x50
    p[33] = flags.toByte()
    return p
}

class PacketsTest {
    @Test
    fun `answers go back to the sender`() {
        for (size in listOf(1, 2, 33, 512, 4000)) { // odd and even, short and long
            val payload = ByteArray(size) { (it * 7).toByte() }
            val request = Packet.Udp(PHONE, SERVER, 40000, 53, byteArrayOf(1))
            val bytes = request.reply(payload)
            assertValid(bytes, 17)
            val reply = Packet.parse(bytes, bytes.size) as Packet.Udp
            assertEquals(SERVER, reply.source)
            assertEquals(PHONE, reply.destination)
            assertEquals(53, reply.sourcePort)
            assertEquals(40000, reply.destinationPort)
            assertArrayEquals(payload, reply.payload)
        }
    }

    @Test
    fun `refuses a new TCP connection`() {
        val syn = Packet.parse(tcp(0x02, sequence = -1, acknowledgement = 0), 40) as Packet.Tcp
        val reset = syn.refuse()!!
        assertValid(reset, 6)
        assertEquals("RST and ACK", 0x14, reset[33].toInt())
        assertEquals("acknowledges the SYN, also when the number wraps", 0, reset.int(28))
        assertEquals(853, reset.short(20))
    }

    @Test
    fun `resets a TCP connection it doesn't know`() {
        val bytes = tcp(0x18, sequence = 5, acknowledgement = 77, data = 3)
        val reset = (Packet.parse(bytes, bytes.size) as Packet.Tcp).refuse()!!
        assertValid(reset, 6)
        assertEquals("RST", 0x04, reset[33].toInt())
        assertEquals(77, reset.int(24))
        assertNull("never answers a reset", (Packet.parse(tcp(0x04, 1, 1), 40) as Packet.Tcp).refuse())
    }

    @Test
    fun `survives broken packets`() {
        val good = Packet.Udp(PHONE, SERVER, 40000, 53, byteArrayOf(1)).reply(query("a.com"))
        for (length in 0 until good.size) assertNull("cut to $length", Packet.parse(good, length))
        assertNull("IPv6", Packet.parse(good.copyOf().also { it[0] = 0x60 }, good.size))
        assertNull("ICMP", Packet.parse(good.copyOf().also { it[9] = 1 }, good.size))
        assertNull("a fragment", Packet.parse(good.copyOf().also { it[7] = 1 }, good.size))
        assertNull("header too short", Packet.parse(good.copyOf().also { it[0] = 0x44 }, good.size))
        assertNull("UDP longer than the packet", Packet.parse(good.copyOf().also { it[25] = 0xff.toByte() }, good.size))
        val random = java.util.Random(1)
        repeat(200_000) { // must never throw
            val junk = ByteArray(random.nextInt(80)).also(random::nextBytes)
            if (junk.isNotEmpty() && random.nextBoolean()) junk[0] = 0x45
            when (val p = Packet.parse(junk, junk.size)) {
                is Packet.Udp -> Dns.question(p.payload)
                is Packet.Tcp -> p.refuse()
                null -> {}
            }
            Dns.question(junk)
        }
    }
}
