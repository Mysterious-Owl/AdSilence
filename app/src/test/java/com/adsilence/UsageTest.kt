package com.adsilence

import org.junit.Assert.*
import org.junit.Test

class UsageTest {
    @Test fun countsPerAppAndPeriod() {
        val u = Usage()
        u.record(10, "a", true)
        u.record(10, "a", false)
        u.record(11, "a", false)
        u.record(11, "b", true)
        assertEquals(3L, u.since(10)["a"]!!.total)
        assertEquals(1L, u.since(10)["a"]!!.blocked)
        assertEquals(1L, u.since(11)["a"]!!.total)
        u.dropBefore(11)
        assertEquals(1L, u.since(0)["a"]!!.total)
    }

    @Test fun survivesSavingAndIgnoresDamage() {
        val u = Usage()
        u.record(10, "com.x", true)
        val copy = Usage()
        copy.restore("garbage\n" + u.serialize() + "10\tcom.y\tNaN\t1\n10\tcom")
        assertEquals(setOf("com.x"), copy.since(0).keys)
        assertEquals(1L, copy.since(0)["com.x"]!!.blocked)
    }

    @Test fun logKeepsNewestFirstAndDropsOldest() {
        val log = RequestLog(2)
        for (d in listOf("a", "b", "a", "c")) log.add(d, true, 0)
        assertEquals(listOf("c" to 1, "a" to 2), log.newestFirst().map { it.domain to it.count })
    }

    @Test fun recognisesBankApps() {
        assertTrue(BankApps.matches("com.phonepe.app", "PhonePe"))
        assertTrue(BankApps.matches("com.example.x", "HDFC Bank"))
        assertTrue(BankApps.matches("com.canarabank.mobility", "ai1"))
        assertFalse(BankApps.matches("com.android.chrome", "Chrome"))
        assertFalse(BankApps.matches("com.whatsapp", "WhatsApp"))
        assertFalse(BankApps.matches("com.x.occupied", "Cupid"))
    }
}
