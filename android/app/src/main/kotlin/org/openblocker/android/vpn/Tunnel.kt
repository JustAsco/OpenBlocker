package org.openblocker.android.vpn

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.io.FileDescriptor
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Reads the DNS queries Android sends into the virtual network and answers them: "no such name" for
 * blocked websites, the real server's answer for everything else. Owns [device] and closes it.
 */
class Tunnel(
    private val device: ParcelFileDescriptor,
    private val relay: DnsRelay,
    private val isBlocked: (String) -> Boolean,
    /** Called (on another thread) when Android takes the virtual network away. */
    private val onGone: (Tunnel) -> Unit,
) {
    private val fd: FileDescriptor = device.fileDescriptor
    private val wake: Array<FileDescriptor> = Os.pipe()
    private val writeLock = Any()
    private var closed = false

    /** Lookups wait for a server, so each needs a thread; a page load can ask for dozens of names at once. */
    private val lookups = ThreadPoolExecutor(MAX_LOOKUPS, MAX_LOOKUPS, 10, TimeUnit.SECONDS, LinkedBlockingQueue(MAX_WAITING))
        .apply { allowCoreThreadTimeOut(true) }

    private val thread = Thread(::run, "dns-filter").apply { start() }

    /** Stops answering and closes the virtual network. */
    fun close() {
        synchronized(writeLock) {
            if (closed) return
            closed = true
            // The thread is asleep in poll(); closing the device under it wouldn't wake it up.
            ignoringErrors { val _ = Os.write(wake[1], byteArrayOf(0), 0, 1) }
        }
        lookups.shutdownNow()
        thread.join(1_000)
    }

    private fun run() {
        val packet = ByteArray(MAX_PACKET)
        val events = arrayOf(fd, wake[0]).map { StructPollfd().apply { this.fd = it; events = OsConstants.POLLIN.toShort() } }.toTypedArray()
        try {
            while (true) {
                try {
                    Os.poll(events, -1)
                } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.EINTR) continue
                    throw e
                }
                if (events[1].revents.toInt() != 0) return
                // Anything but "readable" means Android took the virtual network away.
                if (events[0].revents.toInt() and OsConstants.POLLIN == 0) return
                val length = read(packet)
                if (length > 0) handle(Packet.parse(packet, length))
            }
        } catch (e: ErrnoException) {
            Log.w(TAG, "virtual network gone", e)
        } catch (e: IOException) {
            Log.w(TAG, "virtual network gone", e)
        } finally {
            val gone = synchronized(writeLock) {
                val unexpected = !closed
                closed = true
                ignoringErrors { device.close() }
                wake.forEach { ignoringErrors { Os.close(it) } }
                unexpected
            }
            if (gone) onGone(this)
        }
    }

    private fun read(into: ByteArray): Int = try {
        Os.read(fd, into, 0, into.size)
    } catch (e: ErrnoException) {
        if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) 0 else throw e
    }

    private fun handle(packet: Packet?) {
        when (packet) {
            is Packet.Tcp -> packet.refuse()?.let(::write)
            is Packet.Udp -> {
                if (packet.destinationPort != DNS_PORT) return
                val question = Dns.question(packet.payload) ?: return
                if (isBlocked(question.name)) {
                    write(packet.reply(Dns.blocked(packet.payload, question)))
                    return
                }
                try {
                    lookups.execute {
                        write(packet.reply(relay.resolve(packet.payload) ?: Dns.failed(packet.payload, question)))
                    }
                } catch (_: RejectedExecutionException) {
                    // Swamped or closing. Programs ask again on their own.
                }
            }
            null -> {}
        }
    }

    private fun write(packet: ByteArray) {
        // Never write to a closed descriptor: its number may already belong to another file.
        synchronized(writeLock) {
            if (!closed) ignoringErrors { val _ = Os.write(fd, packet, 0, packet.size) }
        }
    }

    /** For cleaning up and for writing, where a failure means the virtual network is gone anyway. */
    private inline fun ignoringErrors(action: () -> Unit) {
        try {
            action()
        } catch (_: ErrnoException) {
        } catch (_: IOException) {
        }
    }

    companion object {
        const val DNS_PORT = 53
        private const val TAG = "OpenBlocker"
        private const val MAX_PACKET = 32 * 1024
        private const val MAX_LOOKUPS = 32
        private const val MAX_WAITING = 256
    }
}
