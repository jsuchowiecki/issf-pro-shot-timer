package com.proshottimer.domain

import com.proshottimer.domain.engine.SessionClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SessionClockTest {

    @Test
    fun `sounds made while waiting for START belong to no series`() {
        // Given: the timeline waits from the start and START comes after 20 s
        val clock = SessionClock()
        clock.startWaiting(0)
        clock.run(20_000, offsetMs = 20_000)

        // Then: nothing from the wait has a session time, whenever it is asked for
        for (t in listOf(0L, 8_000, 19_999)) assertNull(clock.sessionTimeOf(t), "at $t")
        assertEquals(0L, clock.sessionTimeOf(20_000))
        assertEquals(8_000L, clock.sessionTimeOf(28_000))
    }

    @Test
    fun `a sound read late keeps the offset that applied when it was made`() {
        // Given: a review from 10 s to 70 s, and a shot at 9.95 s that the microphone reports afterwards
        val clock = SessionClock()
        clock.startWaiting(10_000)
        clock.run(70_000, offsetMs = 60_000)

        assertEquals(9_950L, clock.sessionTimeOf(9_950))
        assertNull(clock.sessionTimeOf(30_000))
        assertEquals(10_500L, clock.sessionTimeOf(70_500))
    }

    @Test
    fun `resuming a pause while waiting for START keeps waiting`() {
        val clock = SessionClock()
        clock.startWaiting(1_000)
        clock.shift(5_000, offsetMs = 3_000)
        assertNull(clock.sessionTimeOf(6_000))
        assertEquals(3_000L, clock.now(6_000))
    }

    @Test
    fun `skipping ahead moves session time forward from that moment only`() {
        val clock = SessionClock()
        clock.shift(4_000, offsetMs = -50_000)
        assertEquals(3_999L, clock.sessionTimeOf(3_999))
        assertEquals(54_000L, clock.sessionTimeOf(4_000))
    }
}
