package com.proshottimer.audio

import com.proshottimer.domain.detection.CueToneBlanking
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What makes the start of the shooting time stand out, and what keeps it out of the shot detection. */
class CueTonesTest {

    private fun energy(t: Tone) = t.samples.sumOf { (it * it).toDouble() }

    /** Pitch from the number of times the wave crosses zero upwards. */
    private fun pitchHz(t: Tone, fromMs: Int, toMs: Int): Double {
        val part = t.samples.slice(fromMs * 48 until toMs * 48)
        return part.zipWithNext().count { (a, b) -> a < 0 && b >= 0 } * 1000.0 / (toMs - fromMs)
    }

    @Test
    fun theStartIsMuchLouderThanBefore() {
        // The old start tone: 80 ms of a plain sine at 0.95. Twice the energy is 3 dB.
        val before = 0.95 * 0.95 / 2 * 80 * 48
        assertTrue("Only ${energy(CueTones.OPEN) / before} times the energy", energy(CueTones.OPEN) > 2.8 * before)
    }

    @Test
    fun theStartJumpsUpAndTheEndIsOneLowNote() {
        assertEquals(2_100.0, pitchHz(CueTones.OPEN, 0, 60), 40.0)
        assertEquals(3_150.0, pitchHz(CueTones.OPEN, 60, 160), 40.0)
        assertEquals(1_000.0, pitchHz(CueTones.CLOSE, 0, 60), 40.0)
        assertEquals(1_000.0, pitchHz(CueTones.CLOSE, 60, 120), 40.0)
    }

    @Test
    fun noToneClipsOrClicks() {
        for (tone in listOf(CueTones.OPEN, CueTones.CLOSE, CueTones.PREP)) {
            assertTrue(tone.samples.all { abs(it) <= 1f })
            assertTrue("Starts or ends with a jump", abs(tone.samples.first()) < 0.02f && abs(tone.samples.last()) < 0.02f)
        }
    }

    @Test
    fun theMicrophoneIgnoresEachToneUntilItIsOver() {
        assertTrue(CueToneBlanking.OPEN_BLANK_MS >= CueTones.OPEN.durationMs + 60)
        assertTrue(CueToneBlanking.CLOSE_BLANK_MS >= CueTones.CLOSE.durationMs + 60)
    }
}
