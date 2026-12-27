package org.openblocker.android.vpn

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import kotlin.concurrent.thread
import kotlin.system.measureTimeMillis

private val LOCAL = InetAddress.getLoopbackAddress()

/** A DNS server on this machine that answers whatever [answer] returns, if anything. */
private class FakeServer(val delayMs: Long = 0, val answer: (ByteArray) -> ByteArray?) : AutoCloseable {
    private val socket = DatagramSocket(0, LOCAL)
    val address = InetSocketAddress(LOCAL, socket.localPort)
    val queries = java.util.Collections.synchronizedList(mutableListOf<ByteArray>())

    init {
        thread(isDaemon = true) {
            try {
                while (true) {
                    val p = DatagramPacket(ByteArray(4096), 4096)
                    socket.receive(p)
                    val query = p.data.copyOf(p.length)
                    queries += query
                    Thread.sleep(delayMs)
                    answer(query)?.let { socket.send(DatagramPacket(it, it.size, p.socketAddress)) }
                }
            } catch (_: SocketException) {
                // closed
            }
        }
    }

    override fun close() = socket.close()
}

private fun ok(query: ByteArray) = query.copyOf().also { it[2] = 0x81.toByte(); it[3] = 0x80.toByte() }

private fun code(query: ByteArray, code: Int) = ok(query).also { it[3] = (0x80 or code).toByte() }

class DnsRelayTest {
    private val open = mutableListOf<AutoCloseable>()

    @After
    fun close() = open.forEach { it.close() }

    private fun server(delayMs: Long = 0, answer: (ByteArray) -> ByteArray?) = FakeServer(delayMs, answer).also { open += it }

    private fun relay(vararg servers: InetSocketAddress, retryMs: Int = 200, giveUpMs: Int = 1500) = DnsRelay(
        {
            object : Upstream {
                override val servers = servers.toList()
                override fun bind(socket: DatagramSocket) = Unit
                override fun bind(socket: Socket) = Unit
            }
        },
        retryMs,
        giveUpMs,
    )

    private val query = query("example.org", extra = EDNS)

    @Test
    fun `passes query and answer on unchanged`() {
        val s = server(answer = ::ok)
        assertArrayEquals(ok(query), relay(s.address).resolve(query))
        assertArrayEquals(query, s.queries.single())
    }

    @Test
    fun `a website that doesn't exist is an answer, not a failure`() {
        val first = server { code(it, 3) }
        val second = server(answer = ::ok)
        assertArrayEquals(code(query, 3), relay(first.address, second.address).resolve(query))
        assertEquals("only asks one server when that's enough", 0, second.queries.size)
    }

    @Test
    fun `moves on from a silent server`() {
        val silent = server { null }
        val good = server(answer = ::ok)
        val ms = measureTimeMillis { assertArrayEquals(ok(query), relay(silent.address, good.address).resolve(query)) }
        assertTrue("$ms", ms in 150..1000)
    }

    @Test
    fun `asks a single silent server twice, then gives up`() {
        val silent = server { null }
        val ms = measureTimeMillis { assertNull(relay(silent.address, giveUpMs = 600).resolve(query)) }
        assertTrue("$ms", ms in 500..1500)
        assertEquals(2, silent.queries.size)
    }

    @Test
    fun `moves on from a failing server at once, but reports the failure if none is better`() {
        val failing = server { code(it, 2) }
        val good = server(answer = ::ok)
        val ms = measureTimeMillis { assertArrayEquals(ok(query), relay(failing.address, good.address, retryMs = 1000).resolve(query)) }
        assertTrue("$ms", ms < 800)
        assertArrayEquals(code(query, 2), relay(failing.address).resolve(query))
        assertArrayEquals(code(query, 5), relay(failing.address, server { code(it, 5) }.address).resolve(query))
    }

    @Test
    fun `a slow answer still counts, even if the next server can't be reached`() {
        val slow = server(delayMs = 600, answer = ::ok)
        assertArrayEquals(ok(query), relay(slow.address, server { null }.address).resolve(query))
        assertArrayEquals(ok(query), relay(slow.address, InetSocketAddress(InetAddress.getByName("255.255.255.255"), 53)).resolve(query))
    }

    @Test
    fun `ignores answers that don't belong to the query`() {
        val confused = server { q -> ok(q).also { it[0] = (it[0] + 1).toByte() } } // another id
        assertNull(relay(confused.address, giveUpMs = 500).resolve(query))
        val echo = server { it } // a query isn't an answer
        assertNull(relay(echo.address, giveUpMs = 500).resolve(query))
    }

    @Test
    fun `fetches long answers over TCP`() {
        val tcp = ServerSocket(0, 5, LOCAL).also { open += it }
        val long = ok(query) + ByteArray(3000) { 7 }
        thread(isDaemon = true) {
            tcp.accept().use { c ->
                val input = DataInputStream(c.getInputStream())
                val got = ByteArray(input.readUnsignedShort()).also(input::readFully)
                if (got.contentEquals(query)) c.getOutputStream().write(byteArrayOf((long.size shr 8).toByte(), long.size.toByte()) + long)
            }
        }
        val udp = DatagramSocket(tcp.localPort, LOCAL).also { open += it }
        thread(isDaemon = true) {
            val p = DatagramPacket(ByteArray(4096), 4096)
            udp.receive(p)
            val truncated = ok(query).also { it[2] = 0x83.toByte() }
            udp.send(DatagramPacket(truncated, truncated.size, p.socketAddress))
        }
        assertArrayEquals(long, relay(InetSocketAddress(LOCAL, tcp.localPort)).resolve(query))
    }

    @Test
    fun `keeps the short answer when TCP doesn't work`() {
        val truncated = server { q -> ok(q).also { it[2] = 0x83.toByte() } }
        assertTrue(Dns.isTruncated(relay(truncated.address).resolve(query)!!))
    }

    @Test
    fun `without a network there is no answer`() {
        assertNull(relay().resolve(query))
        assertNull(DnsRelay({ null }).resolve(query))
    }
}
