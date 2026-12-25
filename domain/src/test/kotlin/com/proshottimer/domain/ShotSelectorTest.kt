package com.proshottimer.domain

import com.proshottimer.domain.detection.DetectedShot
import com.proshottimer.domain.detection.Onset
import com.proshottimer.domain.detection.ShotSelector
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShotSelectorTest {

    private fun sound(timeMs: Long, level: Float = 0.3f, overThreshold: Float = 5f) = Onset(timeMs, level, overThreshold)

    private fun select(
        vararg onsets: Onset,
        blanked: List<LongRange> = emptyList(),
        usualLevel: Float? = null,
    ): List<DetectedShot> =
        ShotSelector.select(onsets.toList(), blanked, refractoryMs = 300, expectedShots = 5, usualLevel = usualLevel)

    @Test
    fun `nothing heard gives no shots`() = assertEquals(emptyList<DetectedShot>(), select())

    @Test
    fun `an echo or target impact within the refractory period is not a second shot`() {
        assertEquals(listOf(1_000L), select(sound(1_000), sound(1_149, level = 0.25f)).map { it.timeMs })
    }

    @Test
    fun `the refractory period ends exactly on time`() {
        assertEquals(listOf(1_000L), select(sound(1_000), sound(1_299)).map { it.timeMs })
        assertEquals(listOf(1_000L, 1_300L), select(sound(1_000), sound(1_300)).map { it.timeMs })
    }

    @Test
    fun `the shooter's own shot replaces a quieter one just before it`() {
        for (gap in listOf(60L, 100, 200, 299)) {
            val shots = select(sound(1_000, level = 0.1f), sound(1_000 + gap, level = 0.3f))
            assertEquals(listOf(1_000 + gap), shots.map { it.timeMs }, "gap $gap")
        }
    }

    @Test
    fun `the replacement gets a refractory period of its own`() {
        val shots = select(sound(1_000, 0.1f), sound(1_200, 0.3f), sound(1_350, 0.25f))
        assertEquals(listOf(1_200L), shots.map { it.timeMs })
    }

    @Test
    fun `a cue tone does not hide the shot that follows it`() {
        // Given: the close tone at 5030, inside its blanked range, and a late shot 200 ms after it
        val blanked = listOf(5_000L..5_180L)
        // When, then: only the shot is left
        assertEquals(listOf(5_230L), select(sound(5_030), sound(5_230), blanked = blanked).map { it.timeMs })
    }

    @Test
    fun `a much quieter sound is kept but uncertain`() {
        val shots = select(sound(1_000), sound(2_000), sound(2_500, level = 0.08f), sound(3_000, level = 0.25f))
        assertEquals(listOf(2_500L), shots.filter { it.isUncertain }.map { it.timeMs })
        assertEquals(4, shots.size)
    }

    @Test
    fun `calibrated level flags a series in which only the next lane was heard`() {
        assertFalse(select(sound(1_000, 0.08f), sound(2_000, 0.08f)).any { it.isUncertain })
        assertTrue(select(sound(1_000, 0.08f), sound(2_000, 0.08f), usualLevel = 0.3f).all { it.isUncertain })
    }

    @Test
    fun `louder than usual is never a reason for doubt`() {
        assertFalse(select(sound(1_000, 0.6f), usualLevel = 0.2f).single().isUncertain)
    }

    @Test
    fun `a lone sound that only just passed the threshold is uncertain`() {
        assertTrue(select(sound(1_000, overThreshold = 1.05f)).single().isUncertain)
        assertFalse(select(sound(1_000, overThreshold = 2f)).single().isUncertain)
    }
}
