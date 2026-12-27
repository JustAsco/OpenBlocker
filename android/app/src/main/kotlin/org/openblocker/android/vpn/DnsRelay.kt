package org.openblocker.android.vpn

import android.util.Log
import java.io.DataInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/** The DNS servers of the network the phone is on, and how to send something through that network. */
interface Upstream {
    val servers: List<InetSocketAddress>

    @Throws(IOException::class)
    fun bind(socket: DatagramSocket)

    @Throws(IOException::class)
    fun bind(socket: Socket)
}

/**
 * Hands a DNS lookup that isn't blocked to the DNS server the phone would have asked anyway.
 *
 * This is the only code in the app that uses the network. It sends what other programs asked,
 * unchanged, to the servers the current network announced; it never makes a request of its own and
 * no address is written down anywhere in the app. [OfflineTest] keeps it that way.
 */
class DnsRelay(private val upstream: () -> Upstream?, private val retryAfterMs: Int = 1_500, private val giveUpAfterMs: Int = 6_000) {

    /** The server's answer to [query], or null if none could be had. Blocks for up to [giveUpAfterMs]. */
    fun resolve(query: ByteArray): ByteArray? {
        val upstream = upstream() ?: return null
        val servers = upstream.servers
        if (servers.isEmpty()) return null
        return try {
            DatagramSocket().use { socket ->
                upstream.bind(socket)
                ask(query, socket, upstream)
            }
        } catch (e: IOException) {
            Log.w(TAG, "lookup failed", e)
            null
        }
    }

    /**
     * Asks one server after the other, moving on when there's no answer after a moment. A late answer
     * from an earlier server still counts. A server that answers "failed" is only believed if none
     * of the others knows better, which is how Android itself uses several servers.
     */
    private fun ask(query: ByteArray, socket: DatagramSocket, upstream: Upstream): ByteArray? {
        val servers = upstream.servers
        val toAsk = ArrayDeque(if (servers.size == 1) servers + servers else servers)
        val waitingFor = mutableSetOf<InetSocketAddress>()
        val buffer = DatagramPacket(ByteArray(MAX_ANSWER), MAX_ANSWER)
        val deadline = now() + giveUpAfterMs
        var askNextAt = now()
        var failure: ByteArray? = null
        while (true) {
            val now = now()
            if (now >= deadline) return failure
            if (toAsk.isNotEmpty() && now >= askNextAt) {
                val server = toAsk.removeFirst()
                try {
                    socket.send(DatagramPacket(query, query.size, server))
                    waitingFor += server
                    askNextAt = now + retryAfterMs
                } catch (e: IOException) {
                    // e.g. an IPv6 server on a network without IPv6: on to the next one
                    Log.w(TAG, "can't ask $server", e)
                }
                continue
            }
            if (waitingFor.isEmpty() && toAsk.isEmpty()) return failure
            val until = if (toAsk.isEmpty()) deadline else minOf(deadline, askNextAt)
            socket.soTimeout = (until - now).toInt().coerceAtLeast(1)
            buffer.length = MAX_ANSWER
            try {
                socket.receive(buffer)
            } catch (_: SocketTimeoutException) {
                continue
            }
            val from = waitingFor.find { it.port == buffer.port && it.address == buffer.address } ?: continue
            if (!Dns.isAnswerTo(query, buffer.data, buffer.length)) continue
            val answer = buffer.data.copyOf(buffer.length)
            if (!Dns.isFailure(answer)) {
                return if (Dns.isTruncated(answer)) askOverTcp(query, from, upstream) ?: answer else answer
            }
            failure = answer
            waitingFor -= from
            toAsk.removeAll { it == from }
            askNextAt = now()
        }
    }

    /** Fetches an answer that is too long for one UDP packet. */
    private fun askOverTcp(query: ByteArray, server: InetSocketAddress, upstream: Upstream): ByteArray? = try {
        Socket().use { socket ->
            upstream.bind(socket)
            socket.soTimeout = giveUpAfterMs
            socket.connect(server, retryAfterMs)
            socket.getOutputStream().write(byteArrayOf((query.size shr 8).toByte(), query.size.toByte()) + query)
            val input = DataInputStream(socket.getInputStream())
            val answer = ByteArray(input.readUnsignedShort())
            input.readFully(answer)
            answer.takeIf { Dns.isAnswerTo(query, it, it.size) && it.size <= MAX_ANSWER }
        }
    } catch (e: IOException) {
        Log.w(TAG, "lookup over TCP failed", e)
        null
    }

    private fun now() = System.nanoTime() / 1_000_000

    private companion object {
        const val TAG = "OpenBlocker"

        /** What Android's own resolver has room for. */
        const val MAX_ANSWER = 8 * 1024
    }
}
