package com.proshottimer.domain

import com.proshottimer.domain.detection.Onset
import com.proshottimer.domain.detection.Sensitivity
import com.proshottimer.domain.detection.ShotCalibration
import com.proshottimer.domain.detection.ShotCalibration.Result
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShotCalibrationTest {

    private val floor = 0.003f

    /** A shot whose loudest frame is [peak] and whose level is [level]. */
    private fun shot(peak: Float, level: Float, dry: Boolean) = Onset(
        0, level, peak / Sensitivity.threshold(ShotCalibration.LISTENING_SENSITIVITY, floor, dry),
    )

    @Test
    fun `the threshold lands between the noise and the quietest shot`() {
        for ((dry, peaks) in listOf(false to listOf(0.30f, 0.25f, 0.35f), true to listOf(0.02f, 0.03f, 0.025f))) {
            val result = ShotCalibration.evaluate(peaks.map { shot(it, it / 2, dry) }, floor, dry)
            val threshold = Sensitivity.threshold((result as Result.Ready).sensitivity, floor, dry)
            assertTrue(threshold > floor * 1.5 && threshold < peaks.min() / 1.5, "dry=$dry threshold=$threshold")
        }
    }

    @Test
    fun `the usual level is the middle one`() {
        val result = ShotCalibration.evaluate(listOf(0.10f, 0.12f, 0.20f).map { shot(0.3f, it, false) }, floor, false)
        assertEquals(0.12f, (result as Result.Ready).usualLevel)
    }

    @Test
    fun `shots close to the noise are refused`() {
        assertEquals(Result.TooQuiet, ShotCalibration.evaluate(listOf(shot(0.01f, 0.008f, false)), floor, false))
    }

    @Test
    fun `a neighbour's shot among the five is noticed`() {
        val levels = listOf(0.2f, 0.2f, 0.05f, 0.2f, 0.2f)
        assertEquals(Result.Uneven, ShotCalibration.evaluate(levels.map { shot(0.3f, it, false) }, floor, false))
    }

    @Test
    fun `sensitivity for a multiplier inverts the threshold`() {
        for (dry in listOf(false, true)) for (s in listOf(0f, 0.3f, 1f)) {
            val multiplier = Sensitivity.threshold(s, floor, dry) / floor
            assertEquals(s, Sensitivity.forMultiplier(multiplier, dry), 0.001f)
        }
    }
}
