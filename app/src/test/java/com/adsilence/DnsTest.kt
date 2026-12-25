package com.adsilence

import org.junit.Assert.*
import org.junit.Test

class DnsTest {
    private fun query(name: String, type: Int): ByteArray {
        val labels = name.split('.').flatMap { listOf(it.length.toByte()) + it.toByteArray().toList() }
        return byteArrayOf(0x12, 0x34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0) + labels + byteArrayOf(0, 0, type.toByte(), 0, 1)
    }

    /** An IPv4 packet from 10.111.222.1:40000 to 10.111.222.2:53. */
    private fun packet(protocol: Int, transport: ByteArray): ByteArray {
        val ip = ByteArray(20)
        ip[0] = 0x45
        ip[3] = (20 + transport.size).toByte()
        ip[9] = protocol.toByte()
        byteArrayOf(10, 111, 222.toByte(), 1, 10, 111, 222.toByte(), 2).copyInto(ip, 12)
        return ip + transport
    }

    private fun udp(payload: ByteArray) = packet(
        17, byteArrayOf(0x9C.toByte(), 0x40, 0, 53, 0, (8 + payload.size).toByte(), 0, 0) + payload,
    )

    /** Independent check: a valid checksum makes the one's-complement sum 0xffff. */
    private fun onesSum(b: ByteArray): Int {
        var s = b.toList().chunked(2).sumOf { (it[0].toInt() and 0xff) * 256 + ((it.getOrNull(1)?.toInt() ?: 0) and 0xff) }
        while (s > 0xffff) s = (s and 0xffff) + (s shr 16)
        return s
    }

    private fun assertChecksums(p: ByteArray) {
        assertEquals(0xffff, onesSum(p.copyOf(20)))
        val length = p.size - 20
        val pseudo = p.copyOfRange(12, 20) + byteArrayOf(0, p[9], (length shr 8).toByte(), length.toByte())
        assertEquals(0xffff, onesSum(pseudo + p.copyOfRange(20, p.size)))
    }

    @Test fun parsesNameCaseInsensitively() {
        val q = query("Ads.Example.COM", 1)
        assertEquals("ads.example.com", Dns.parseQuestion(q, q.size)!!.name)
    }

    @Test fun rejectsMalformedQueries() {
        val q = query("ads.example.com", 1)
        for (n in 0 until q.size) assertNull("length $n", Dns.parseQuestion(q, n))
        q[12] = 0xC0.toByte()
        assertNull(Dns.parseQuestion(q, q.size))
    }

    @Test fun blocksAddressLookupsWithZeroAddress() {
        for ((type, size) in listOf(1 to 4, 28 to 16)) {
            val q = query("ads.example.com", type)
            val r = Dns.blockedReply(q, Dns.parseQuestion(q, q.size)!!)
            assertEquals(q.size + 12 + size, r.size)
            assertEquals(1, r[7].toInt())
            assertEquals(size, r[q.size + 11].toInt())
            assertTrue(r.takeLast(size).all { it.toInt() == 0 })
            assertTrue(Dns.isReplyTo(q, Dns.parseQuestion(q, q.size)!!, r, r.size))
        }
        val https = query("ads.example.com", 65)
        assertEquals(0, Dns.blockedReply(https, Dns.parseQuestion(https, https.size)!!)[7].toInt())
    }

    @Test fun readsAliasesAndSurvivesDamage() {
        val q = query("metrics.shop.com", 1)
        val question = Dns.parseQuestion(q, q.size)!!
        val target = byteArrayOf(5) + "track".toByteArray() + byteArrayOf(0xC0.toByte(), 20) // "track" + ".shop.com"
        val reply = q + byteArrayOf(0xC0.toByte(), 12, 0, 5, 0, 1, 0, 0, 0, 60, 0, target.size.toByte()) + target
        reply[2] = 0x81.toByte()
        reply[7] = 1
        assertEquals(listOf("track.shop.com"), Dns.aliases(reply, question))
        for (n in question.end until reply.size) Dns.aliases(reply.copyOf(n), question)
        reply[reply.size - 1] = (reply.size - 2).toByte() // a pointer to itself
        assertEquals(emptyList<String>(), Dns.aliases(reply, question))
    }

    @Test fun ignoresForeignReplies() {
        val q = query("example.com", 1)
        val question = Dns.parseQuestion(q, q.size)!!
        val wrongId = Dns.blockedReply(q, question).also { it[0] = 0 }
        assertFalse(Dns.isReplyTo(q, question, wrongId, wrongId.size))
        val other = query("exbmple.com", 1)
        val wrongName = Dns.blockedReply(other, Dns.parseQuestion(other, other.size)!!)
        assertFalse(Dns.isReplyTo(q, question, wrongName, wrongName.size))
    }

    @Test fun udpReplySwapsEndpointsAndHasValidChecksums() {
        for (payload in listOf(byteArrayOf(1, 2, 3), byteArrayOf(-1, -2, -3, -4))) {
            val p = udp(payload)
            val request = IpPacket.parseUdp(p, p.size)!!
            assertArrayEquals(payload, request.payload)
            val r = IpPacket.udpReply(request, payload)
            assertChecksums(r)
            val back = IpPacket.parseUdp(r, r.size)!!
            assertEquals(53, back.srcPort)
            assertEquals(40000, back.dstPort)
            assertEquals(2, r[15].toInt())
            assertEquals(1, r[19].toInt())
        }
    }

    @Test fun resetsTcpConnections() {
        val syn = byteArrayOf(0x9C.toByte(), 0x40, 3, 0x55, 0, 0, -1, -1, 0, 0, 0, 0, 0x50, 2, 0, 0, 0, 0, 0, 0)
        val r = IpPacket.tcpReset(packet(6, syn), 40)!!
        assertChecksums(r)
        assertEquals(0x14, r[33].toInt())
        assertArrayEquals(byteArrayOf(0, 1, 0, 0), r.copyOfRange(28, 32)) // sequence + 1, with carry
    }
}
