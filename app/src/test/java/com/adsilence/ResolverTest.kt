package com.adsilence

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException

class ResolverTest {
    private val query = byteArrayOf(0x12, 0x34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0) +
        byteArrayOf(7) + "example".toByteArray() + byteArrayOf(3) + "com".toByteArray() + byteArrayOf(0, 0, 1, 0, 1)
    private val question = Dns.parseQuestion(query, query.size)!!
    private val plainReply = Dns.errorReply(query, question, 3)
    private var clock = 0L
    private var plainCalls = 0

    private class Fake(val answer: (ByteArray) -> ByteArray) : DohClient {
        var calls = 0
        override fun ask(query: ByteArray): ByteArray { calls++; return answer(query) }
        override fun close() = Unit
    }

    private fun echo(q: ByteArray) = Dns.errorReply(q, question, 0)
    private fun resolver(client: DohClient?, strict: Boolean = false) =
        Resolver({ _, _ -> plainCalls++; plainReply }, client, strict, { clock })

    @Test fun hidesTheIdAndRestoresIt() {
        val client = Fake { assertEquals(0, u16(it, 0)); echo(it) }
        val reply = resolver(client).resolve(query, question)!!
        assertEquals(0x1234, u16(reply, 0))
        assertEquals(0, plainCalls)
    }

    @Test fun retriesOnceAfterAQuickFailure() {
        lateinit var client: Fake
        client = Fake { if (client.calls == 1) throw IOException() else echo(it) }
        val r = resolver(client)
        r.resolve(query, question)
        assertEquals(0, plainCalls)
        assertFalse(r.encryptionFailed)
    }

    @Test fun fallsBackThenTriesAgain() {
        var broken = true
        val client = Fake { clock += 4000; if (broken) throw IOException() else echo(it) }
        val r = resolver(client)
        assertSame(plainReply, r.resolve(query, question))
        assertTrue(r.encryptionFailed)
        r.resolve(query, question)
        assertEquals("no new attempt while waiting", 1, client.calls)
        broken = false
        clock += Resolver.RETRY_AFTER_MS
        r.resolve(query, question)
        assertFalse(r.encryptionFailed)
        assertEquals(2, plainCalls)
    }

    @Test fun strictNeverUsesPlainDns() {
        var broken = true
        val client = Fake { clock += 4000; if (broken) throw IOException() else echo(it) }
        val r = resolver(client, strict = true)
        assertNull(r.resolve(query, question))
        assertTrue(r.encryptionFailed)
        broken = false
        assertNotNull("tries again at once", r.resolve(query, question))
        assertFalse(r.encryptionFailed)
        assertEquals(0, plainCalls)
    }

    @Test fun newNetworkIsTriedAtOnce() {
        val client = Fake { clock += 4000; throw IOException() }
        val r = resolver(client)
        r.resolve(query, question)
        r.onNetworkChanged()
        r.resolve(query, question)
        assertEquals(2, client.calls)
    }

    @Test fun rejectsAnswersToOtherQuestions() {
        val r = resolver(Fake { ByteArray(40) })
        assertSame(plainReply, r.resolve(query, question))
    }

    /** Needs internet, so it runs only when ADSILENCE_LIVE is set. */
    @Test fun realProvidersAnswer() {
        assumeTrue(System.getenv("ADSILENCE_LIVE") != null)
        for (p in DnsProvider.entries) if (p.host != null && !p.needsHttp2) {
            val reply = resolver(SimpleDohClient(p.host)).resolve(query, question)!!
            assertTrue(p.name, u16(reply, 6) > 0)
        }
        assertEquals(0, plainCalls)
    }
}
