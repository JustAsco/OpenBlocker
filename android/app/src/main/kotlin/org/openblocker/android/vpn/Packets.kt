package org.openblocker.android.vpn

/**
 * The few bits of IPv4, UDP and TCP the DNS filter needs. The virtual network only carries packets
 * to one made-up DNS server address, so there is no general network traffic to handle here.
 */
sealed interface Packet {
    val source: Int
    val destination: Int
    val sourcePort: Int
    val destinationPort: Int

    class Udp(
        override val source: Int,
        override val destination: Int,
        override val sourcePort: Int,
        override val destinationPort: Int,
        val payload: ByteArray,
    ) : Packet {
        /** The packet that answers this one, ready to be written to the virtual network. */
        fun reply(payload: ByteArray): ByteArray {
            val udpLength = UDP_HEADER + payload.size
            val out = ipHeader(destination, source, PROTOCOL_UDP, udpLength)
            out.putShort(IP_HEADER, destinationPort)
            out.putShort(IP_HEADER + 2, sourcePort)
            out.putShort(IP_HEADER + 4, udpLength)
            payload.copyInto(out, IP_HEADER + UDP_HEADER)
            val sum = transportChecksum(out, PROTOCOL_UDP, udpLength)
            out.putShort(IP_HEADER + 6, if (sum == 0) 0xffff else sum) // 0 would mean "no checksum"
            return out
        }
    }

    class Tcp(
        override val source: Int,
        override val destination: Int,
        override val sourcePort: Int,
        override val destinationPort: Int,
        private val sequence: Int,
        private val acknowledgement: Int,
        private val flags: Int,
        private val segmentLength: Int,
    ) : Packet {
        /**
         * "Connection refused" (RFC 9293, 3.10.7.1), or null for a reset, which is never answered.
         * Without it, programs trying DNS over TCP or TLS would wait for a timeout.
         */
        fun refuse(): ByteArray? {
            if (flags and RST != 0) return null
            val out = ipHeader(destination, source, PROTOCOL_TCP, TCP_HEADER)
            out.putShort(IP_HEADER, destinationPort)
            out.putShort(IP_HEADER + 2, sourcePort)
            if (flags and ACK != 0) {
                out.putInt(IP_HEADER + 4, acknowledgement)
                out[IP_HEADER + 13] = RST.toByte()
            } else {
                out.putInt(IP_HEADER + 8, sequence + segmentLength)
                out[IP_HEADER + 13] = (RST or ACK).toByte()
            }
            out[IP_HEADER + 12] = (TCP_HEADER / 4 shl 4).toByte()
            out.putShort(IP_HEADER + 16, transportChecksum(out, PROTOCOL_TCP, TCP_HEADER))
            return out
        }
    }

    companion object {
        /** The UDP or TCP packet in the first [length] bytes of [data], or null for anything else. */
        fun parse(data: ByteArray, length: Int): Packet? {
            if (length < IP_HEADER || data[0].toInt() and 0xf0 != 0x40) return null
            val header = (data[0].toInt() and 0x0f) * 4
            val total = data.short(2)
            if (header < IP_HEADER || total > length || total < header) return null
            if (data.short(6) and 0x3fff != 0) return null // fragments: never happens for DNS queries
            val source = data.int(12)
            val destination = data.int(16)
            return when (data[9].toInt()) {
                PROTOCOL_UDP -> {
                    if (total < header + UDP_HEADER) return null
                    val udpLength = data.short(header + 4)
                    if (udpLength < UDP_HEADER || header + udpLength > total) return null
                    Udp(source, destination, data.short(header), data.short(header + 2), data.copyOfRange(header + UDP_HEADER, header + udpLength))
                }
                PROTOCOL_TCP -> {
                    if (total < header + TCP_HEADER) return null
                    val tcpHeader = (data[header + 12].toInt() and 0xf0 shr 4) * 4
                    if (tcpHeader < TCP_HEADER || header + tcpHeader > total) return null
                    val flags = data[header + 13].toInt() and 0xff
                    // SYN and FIN each take one sequence number.
                    val segment = total - header - tcpHeader + (flags shr 1 and 1) + (flags and 1)
                    Tcp(source, destination, data.short(header), data.short(header + 2), data.int(header + 4), data.int(header + 8), flags, segment)
                }
                else -> null
            }
        }
    }
}

private const val IP_HEADER = 20
private const val UDP_HEADER = 8
private const val TCP_HEADER = 20
private const val PROTOCOL_TCP = 6
private const val PROTOCOL_UDP = 17
private const val RST = 0x04
private const val ACK = 0x10

private fun ipHeader(source: Int, destination: Int, protocol: Int, payloadLength: Int): ByteArray {
    val out = ByteArray(IP_HEADER + payloadLength)
    out[0] = 0x45
    out.putShort(2, out.size)
    out.putShort(6, 0x4000) // don't fragment
    out[8] = 64
    out[9] = protocol.toByte()
    out.putInt(12, source)
    out.putInt(16, destination)
    out.putShort(10, checksum(out, 0, IP_HEADER, 0))
    return out
}

/** UDP and TCP checksum: over the segment plus a pseudo header with addresses, protocol and length. */
private fun transportChecksum(packet: ByteArray, protocol: Int, length: Int): Int {
    var pseudo = protocol + length
    for (i in 12 until 20 step 2) pseudo += packet.short(i)
    return checksum(packet, IP_HEADER, length, pseudo)
}

private fun checksum(data: ByteArray, offset: Int, length: Int, initial: Int): Int {
    var sum = initial.toLong()
    var i = offset
    while (i + 1 < offset + length) {
        sum += data.short(i)
        i += 2
    }
    if (i < offset + length) sum += data[i].toInt() and 0xff shl 8
    while (sum shr 16 != 0L) sum = (sum and 0xffff) + (sum shr 16)
    return sum.toInt().inv() and 0xffff
}

internal fun ByteArray.short(i: Int): Int = (this[i].toInt() and 0xff shl 8) or (this[i + 1].toInt() and 0xff)

internal fun ByteArray.int(i: Int): Int = (short(i) shl 16) or short(i + 2)

internal fun ByteArray.putShort(i: Int, value: Int) {
    this[i] = (value shr 8).toByte()
    this[i + 1] = value.toByte()
}

private fun ByteArray.putInt(i: Int, value: Int) {
    putShort(i, value ushr 16)
    putShort(i + 2, value)
}
