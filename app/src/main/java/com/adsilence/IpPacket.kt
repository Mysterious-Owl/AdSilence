package com.adsilence

/** Just enough IPv4 to talk to the fake DNS server inside the tunnel. */
object IpPacket {
    private const val TCP = 6
    private const val UDP = 17
    private const val IP_HEADER = 20
    private const val UDP_HEADER = 8
    private const val TCP_HEADER = 20

    class Udp(val header: ByteArray, val srcPort: Int, val dstPort: Int, val payload: ByteArray) {
        val dstAddress get() = header.copyOfRange(16, 20)
    }

    fun parseUdp(b: ByteArray, len: Int): Udp? {
        val ihl = headerLength(b, len, UDP) ?: return null
        if (len < ihl + UDP_HEADER) return null
        val udpLen = u16(b, ihl + 4)
        if (udpLen < UDP_HEADER || ihl + udpLen > len) return null
        return Udp(
            b.copyOf(IP_HEADER), u16(b, ihl), u16(b, ihl + 2),
            b.copyOfRange(ihl + UDP_HEADER, ihl + udpLen),
        )
    }

    fun udpReply(request: Udp, payload: ByteArray): ByteArray {
        val out = ByteArray(IP_HEADER + UDP_HEADER + payload.size)
        writeIpHeader(out, request.header, UDP)
        put16(out, IP_HEADER, request.dstPort)
        put16(out, IP_HEADER + 2, request.srcPort)
        put16(out, IP_HEADER + 4, UDP_HEADER + payload.size)
        System.arraycopy(payload, 0, out, IP_HEADER + UDP_HEADER, payload.size)
        val sum = transportChecksum(out, UDP)
        put16(out, IP_HEADER + 6, if (sum == 0) 0xffff else sum)
        return out
    }

    /**
     * Refuses a TCP connection. Android probes for DNS-over-TLS on port 853; an explicit
     * reset makes it fall back to plain DNS at once rather than waiting for a timeout.
     */
    fun tcpReset(b: ByteArray, len: Int): ByteArray? {
        val ihl = headerLength(b, len, TCP) ?: return null
        if (len < ihl + TCP_HEADER) return null
        val flags = b[ihl + 13].toInt()
        if (flags and 0x02 == 0 || flags and 0x10 != 0) return null // only answer an initial SYN
        val out = ByteArray(IP_HEADER + TCP_HEADER)
        writeIpHeader(out, b, TCP)
        put16(out, IP_HEADER, u16(b, ihl + 2))
        put16(out, IP_HEADER + 2, u16(b, ihl))
        val ack = ((u16(b, ihl + 4).toLong() shl 16) or u16(b, ihl + 6).toLong()) + 1
        put16(out, IP_HEADER + 8, (ack shr 16).toInt() and 0xffff)
        put16(out, IP_HEADER + 10, ack.toInt() and 0xffff)
        out[IP_HEADER + 12] = 0x50
        out[IP_HEADER + 13] = 0x14 // RST + ACK
        put16(out, IP_HEADER + 16, transportChecksum(out, TCP))
        return out
    }

    private fun headerLength(b: ByteArray, len: Int, protocol: Int): Int? {
        if (len < IP_HEADER || b[0].toInt() shr 4 != 4 || b[9].toInt() != protocol) return null
        if (u16(b, 6) and 0x3fff != 0) return null // fragmented
        val ihl = (b[0].toInt() and 0x0f) * 4
        return if (ihl < IP_HEADER) null else ihl
    }

    /** Writes a header going back to the sender of [request]. */
    private fun writeIpHeader(out: ByteArray, request: ByteArray, protocol: Int) {
        out[0] = 0x45
        put16(out, 2, out.size)
        out[6] = 0x40 // don't fragment
        out[8] = 64
        out[9] = protocol.toByte()
        System.arraycopy(request, 16, out, 12, 4)
        System.arraycopy(request, 12, out, 16, 4)
        put16(out, 10, fold(sum(out, 0, IP_HEADER)))
    }

    private fun transportChecksum(p: ByteArray, protocol: Int): Int {
        val length = p.size - IP_HEADER
        return fold(sum(p, 12, 8) + protocol + length + sum(p, IP_HEADER, length))
    }

    private fun sum(b: ByteArray, off: Int, len: Int): Long {
        var s = 0L
        var i = off
        while (i + 1 < off + len) {
            s += u16(b, i)
            i += 2
        }
        if (len % 2 == 1) s += (b[off + len - 1].toInt() and 0xff) shl 8
        return s
    }

    private fun fold(sum: Long): Int {
        var s = sum
        while (s shr 16 != 0L) s = (s and 0xffff) + (s shr 16)
        return s.inv().toInt() and 0xffff
    }
}
