package com.adsilence

import java.io.DataInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Finds answers for lookups that are not blocked. With encrypted DNS chosen it is always tried
 * first; where a network blocks it, ordinary DNS takes over, or with [strict] nothing does.
 * [encryptionFailed] lets the app say so.
 */
class Resolver(
    private val plain: (ByteArray, Dns.Question) -> ByteArray?,
    private val secure: DohClient?,
    private val strict: Boolean = false,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    @Volatile private var plainUntil: Long? = null

    val encryptionFailed get() = plainUntil != null

    fun resolve(query: ByteArray, question: Dns.Question): ByteArray? {
        if (secure != null && (strict || plainUntil.let { it == null || now() >= it })) {
            try {
                return askSecurely(secure, query, question).also { plainUntil = null }
            } catch (_: IOException) {
                plainUntil = now() + RETRY_AFTER_MS
                if (strict) return null
            }
        }
        return plain(query, question)
    }

    /** A new network deserves a new attempt. */
    fun onNetworkChanged() {
        plainUntil = null
    }

    fun close() = secure?.close() ?: Unit

    private fun askSecurely(client: DohClient, query: ByteArray, question: Dns.Question): ByteArray {
        val anonymous = query.copyOf() // the standard asks for an ID of zero
        put16(anonymous, 0, 0)
        val started = now()
        val reply = try {
            client.ask(anonymous)
        } catch (e: IOException) {
            // A connection left over from the previous network fails at once; a new one may work.
            if (now() - started > QUICK_FAILURE_MS) throw e
            client.ask(anonymous)
        }
        if (reply.size > MAX_REPLY || !Dns.isReplyTo(anonymous, question, reply, reply.size)) {
            throw IOException("Unusable reply")
        }
        reply[0] = query[0]
        reply[1] = query[1]
        return reply
    }

    companion object {
        const val MAX_REPLY = 8000 // must fit in one packet of the tunnel
        const val RETRY_AFTER_MS = 60_000L
        private const val QUICK_FAILURE_MS = 1000L
    }
}

/** Ordinary, unencrypted DNS to the servers of the current network. */
class PlainDns(
    private val servers: () -> List<InetAddress>,
    private val protectUdp: (DatagramSocket) -> Unit,
    private val protectTcp: (Socket) -> Unit,
) {
    fun ask(query: ByteArray, question: Dns.Question): ByteArray? {
        for (server in servers().take(3)) {
            try {
                val reply = askUdp(server, query, question)
                if (!Dns.isTruncated(reply)) return reply
                // Too big for UDP: fetch it over TCP so that apps never need TCP to reach us.
                return try {
                    askTcp(server, query, question)
                } catch (_: IOException) {
                    reply
                }
            } catch (_: IOException) {
                // Try the next server.
            }
        }
        return null
    }

    private fun askUdp(server: InetAddress, query: ByteArray, question: Dns.Question): ByteArray {
        DatagramSocket().use { socket ->
            protectUdp(socket)
            socket.connect(InetSocketAddress(server, 53))
            socket.send(DatagramPacket(query, query.size))
            val deadline = System.nanoTime() + TIMEOUT_MS * 1_000_000L
            val buffer = ByteArray(8192)
            while (true) {
                val remaining = (deadline - System.nanoTime()) / 1_000_000
                if (remaining <= 0) throw IOException("DNS timeout")
                socket.soTimeout = remaining.toInt()
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                if (Dns.isReplyTo(query, question, buffer, packet.length)) return buffer.copyOf(packet.length)
            }
        }
    }

    private fun askTcp(server: InetAddress, query: ByteArray, question: Dns.Question): ByteArray =
        Socket().use { socket ->
            protectTcp(socket)
            socket.soTimeout = TIMEOUT_MS
            socket.connect(InetSocketAddress(server, 53), TIMEOUT_MS)
            val framed = ByteArray(query.size + 2)
            put16(framed, 0, query.size)
            System.arraycopy(query, 0, framed, 2, query.size)
            socket.getOutputStream().write(framed)
            val input = DataInputStream(socket.getInputStream())
            val length = input.readUnsignedShort()
            if (length > Resolver.MAX_REPLY) throw IOException("Reply too large for the tunnel")
            val reply = ByteArray(length).also(input::readFully)
            if (!Dns.isReplyTo(query, question, reply, length)) throw IOException("Mismatched reply")
            reply
        }

    private companion object {
        const val TIMEOUT_MS = 3000
    }
}
