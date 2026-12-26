package com.adsilence

import org.junit.Assert.*
import org.junit.Test

class ProtectionTest {
    private fun state(
        running: Boolean = true, paused: Boolean = false, starting: Boolean = false, stopped: Boolean = false,
        privateDns: Boolean = false, anyListOn: Boolean = true, hasLists: Boolean = true, updating: Boolean = false,
    ) = Protection.of(running, paused, starting, stopped, privateDns, anyListOn, hasLists, updating)

    @Test fun blocksOnlyWhenNothingIsInTheWay() {
        assertEquals(Protection.BLOCKING, state())
        assertEquals(Protection.BLOCKING, state(updating = true)) // the lists already here keep working
        assertEquals(Protection.PRIVATE_DNS, state(privateDns = true))
        assertEquals(Protection.LISTS_OFF, state(anyListOn = false))
        assertEquals(Protection.LOADING_LISTS, state(hasLists = false, updating = true))
        assertEquals(Protection.NO_LISTS, state(hasLists = false))
    }

    @Test fun tellsBeingTurnedOffFromBeingStopped() {
        assertEquals(Protection.OFF, state(running = false))
        assertEquals(Protection.STOPPED, state(running = false, stopped = true))
        assertEquals(Protection.STARTING, state(running = false, stopped = true, starting = true))
        assertEquals(Protection.PAUSED, state(running = false, stopped = true, paused = true))
    }

    @Test fun everyProblemHasAReason() {
        for (p in Protection.entries) assertEquals(p.name, p.needsAttention, p.reason != 0)
        for (p in Protection.entries) if (p.fix != null) assertTrue(p.name, p.needsAttention)
    }

    @Test fun pauseEndsOnTimeOrWhenTheClockChanged() {
        val length = PauseLength.LONG.millis
        assertEquals(length, Pause.left(until = length, now = 0))
        assertEquals(1, Pause.left(until = 1001, now = 1000))
        assertEquals(0, Pause.left(until = 1000, now = 1000))
        assertEquals(0, Pause.left(until = 0, now = 1000))
        assertEquals(0, Pause.left(until = length + 1, now = 0))
    }

    @Test fun countdownRoundsUp() {
        assertEquals("60:00", Pause.countdown(PauseLength.LONG.millis))
        assertEquals("4:05", Pause.countdown(244_001))
        assertEquals("0:01", Pause.countdown(1))
        assertEquals("0:00", Pause.countdown(0))
    }

    @Test fun appsWithTheNewestBlockComeFirst() {
        fun entry(domain: String, at: Long, blocked: Boolean) = RequestLog.Entry(domain, 1, at, blocked)
        val sorted = Stats.byLatestBlock(
            mapOf(
                "old" to listOf(entry("a", 9, false), entry("b", 2, true)),
                "fine" to listOf(entry("c", 10, false)),
                "new" to listOf(entry("d", 5, true), entry("e", 1, true)),
            ),
        )
        assertEquals(listOf("new", "old"), sorted.map { it.first })
        assertEquals(listOf("b"), sorted[1].second.map { it.domain })
    }
}
