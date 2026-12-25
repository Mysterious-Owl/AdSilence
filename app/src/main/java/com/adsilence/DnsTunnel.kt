package com.adsilence

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Reads DNS queries from the tunnel, answers blocked ones and forwards the rest. */
class DnsTunnel(
    private val tun: ParcelFileDescriptor,
    private val resolver: Resolver,
    private val ownerOf: (srcPort: Int) -> String,
    private val onFailure: () -> Unit,
) {
    private val wakePipe = Os.pipe() // closing the write end interrupts poll()
    private val writeLock = Any()
    @Volatile private var stopping = false
    private var closed = false
    private val thread = Thread(::loop, "dns-tunnel")
    private val workers = ThreadPoolExecutor(
        THREADS, THREADS, 30, TimeUnit.SECONDS, ArrayBlockingQueue(256),
        ThreadPoolExecutor.DiscardPolicy(), // clients retry lost DNS packets by themselves
    ).apply { allowCoreThreadTimeOut(true) }

    fun start() = thread.start()

    fun stop() {
        if (stopping) return // closing the pipe twice could close someone else's file
        stopping = true
        try {
            Os.close(wakePipe[1])
        } catch (_: ErrnoException) {
        }
        workers.shutdownNow()
        resolver.close()
    }

    private fun loop() {
        val packet = ByteArray(32 * 1024)
        val tunPoll = pollFor(tun.fileDescriptor)
        val wakePoll = pollFor(wakePipe[0])
        try {
            while (true) {
                try {
                    Os.poll(arrayOf(tunPoll, wakePoll), -1)
                    if (wakePoll.revents.toInt() != 0) break
                    if (tunPoll.revents.toInt() and OsConstants.POLLIN == 0) break // tunnel is gone
                    val n = Os.read(tun.fileDescriptor, packet, 0, packet.size)
                    if (n > 0) handle(packet, n)
                } catch (e: ErrnoException) {
                    if (e.errno != OsConstants.EAGAIN && e.errno != OsConstants.EINTR) throw e
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Tunnel stopped", e)
        } finally {
            synchronized(writeLock) {
                closed = true
                tun.close()
            }
            Os.close(wakePipe[0])
            if (!stopping) onFailure()
        }
    }

    private fun pollFor(target: java.io.FileDescriptor) = StructPollfd().apply {
        fd = target
        events = OsConstants.POLLIN.toShort()
    }

    private fun handle(packet: ByteArray, length: Int) {
        val udp = IpPacket.parseUdp(packet, length)
        if (udp == null) {
            IpPacket.tcpReset(packet, length)?.let(::write)
            return
        }
        if (udp.dstPort != 53) return
        val query = udp.payload
        val question = Dns.parseQuestion(query, query.size) ?: return
        // On a worker, because finding the app behind a lookup is a call into the system.
        workers.execute {
            try {
                answer(udp, query, question)
            } catch (e: Exception) {
                Log.w(TAG, "Could not answer a lookup", e) // one bad lookup must not stop the app
            }
        }
    }

    private fun answer(udp: IpPacket.Udp, query: ByteArray, question: Dns.Question) {
        when {
            // Tells Firefox not to bypass us with its own encrypted DNS.
            question.name == "use-application-dns.net" ->
                write(IpPacket.udpReply(udp, Dns.errorReply(query, question, Dns.RCODE_NXDOMAIN)))
            Filter.shouldBlock(question.name) -> {
                Stats.record(ownerOf(udp.srcPort), question.name, true)
                write(IpPacket.udpReply(udp, Dns.blockedReply(query, question)))
            }
            else -> {
                // Must come before replying: the app closes its socket once it has an answer.
                val app = ownerOf(udp.srcPort)
                val reply = resolver.resolve(query, question)
                val disguised = reply != null &&
                    Filter.shouldBlockAlias(question.name, Dns.aliases(reply, question))
                Stats.record(app, question.name, disguised)
                val answer = when {
                    reply == null -> Dns.errorReply(query, question, Dns.RCODE_SERVFAIL)
                    disguised -> Dns.blockedReply(query, question)
                    else -> reply
                }
                write(IpPacket.udpReply(udp, answer))
            }
        }
    }

    private fun write(packet: ByteArray) = synchronized(writeLock) {
        if (closed) return@synchronized
        try {
            Os.write(tun.fileDescriptor, packet, 0, packet.size)
        } catch (e: ErrnoException) {
            Log.w(TAG, "Dropped a DNS reply", e)
        }
    }

    private companion object {
        const val THREADS = 24
    }
}
