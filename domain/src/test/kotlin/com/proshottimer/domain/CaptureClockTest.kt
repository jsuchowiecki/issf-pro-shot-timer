package com.proshottimer.domain

import com.proshottimer.domain.detection.CaptureClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CaptureClockTest {

    private val rate = 48_000
    private fun frames(ms: Long) = ms * rate / 1000

    @Test
    fun `without reports it counts samples from the start`() {
        assertEquals(1_250.0, CaptureClock(250, rate).realMs(frames(1_000)), 0.01)
    }

    @Test
    fun `lost audio does not move the shots after it`() {
        // Given: 200 ms lost before the second report
        val clock = CaptureClock(0, rate)
        clock.onReport(frames(1_000), 1_000.0)
        clock.onReport(frames(2_000), 2_200.0)

        // Then: a sound 1 s later is placed where it was made, and the loss is known
        assertEquals(3_200.0, clock.realMs(frames(3_000)), 0.01)
        assertEquals(200L, clock.lostMs)
    }

    @Test
    fun `a sound card that runs fast does not drift away over an hour`() {
        // Given: a clock 100 ppm fast, reported once a second for an hour
        val clock = CaptureClock(0, rate)
        for (s in 1..3_600) clock.onReport((s * rate * 1.0001).toLong(), s * 1000.0)

        assertEquals(3_600_500.0, clock.realMs((3_600.5 * rate * 1.0001).toLong()), 1.0)
        assertEquals(0L, clock.lostMs)
    }

    @Test
    fun `a single nonsense report is ignored, a repeated one is believed`() {
        val clock = CaptureClock(0, rate)
        clock.onReport(frames(1_000), 1_000.0)
        clock.onReport(frames(1_100), 987_654.0)
        assertEquals(2_000.0, clock.realMs(frames(2_000)), 0.01)

        clock.onReport(frames(2_000), 7_000.0)
        clock.onReport(frames(2_100), 7_100.0)
        assertEquals(8_000.0, clock.realMs(frames(3_000)), 0.01)
        assertEquals(5_000L, clock.lostMs)
    }

    @Test
    fun `a report that does not advance is ignored`() {
        val clock = CaptureClock(0, rate)
        clock.onReport(frames(1_000), 1_000.0)
        clock.onReport(frames(1_000), 1_300.0)
        assertEquals(1_000.0, clock.realMs(frames(1_000)), 0.01)
    }
}
