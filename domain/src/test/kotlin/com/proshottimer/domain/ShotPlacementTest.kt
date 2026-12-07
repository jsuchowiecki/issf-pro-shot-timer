package com.proshottimer.domain

import com.proshottimer.domain.analysis.ShotPlacement
import com.proshottimer.domain.engine.WindowInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShotPlacementTest {

    private fun window(index: Int, openAtMs: Long, closeAtMs: Long) =
        WindowInfo(index, series = 0, exposure = index, openAtMs, closeAtMs, closeAtMs + 1_000, expectedShots = 1)

    @Test
    fun `the first added shot lands in the middle of an empty window`() {
        // Given: an 8 s window with no shots
        val windows = listOf(window(0, 10_000, 18_000))

        // When: a shot is added
        val at = ShotPlacement.nextAddedShotMs(windows, emptyList())

        // Then: it sits mid-window
        assertEquals(14_000, at)
    }

    @Test
    fun `a second added shot does not land on the first`() {
        // Given: an 8 s window holding one shot in its middle
        val windows = listOf(window(0, 10_000, 18_000))

        // When: another shot is added
        val at = ShotPlacement.nextAddedShotMs(windows, listOf(14_000))

        // Then: it goes into the middle of a free half, 2 s from the first shot
        assertEquals(12_000, at)
    }

    @Test
    fun `repeated adds keep splitting the widest gap`() {
        // Given: an 8 s window and five consecutive adds
        val windows = listOf(window(0, 10_000, 18_000))
        val shots = mutableListOf<Long>()

        // When: each add uses the placement of the shots so far
        repeat(5) { shots += ShotPlacement.nextAddedShotMs(windows, shots) }

        // Then: all five are distinct and inside the window
        assertEquals(5, shots.distinct().size)
        shots.forEach { assertTrue(it in 10_000..18_000, "$it is outside the window") }
    }

    @Test
    fun `a duel add fills the first exposure without a shot`() {
        // Given: three 3 s exposures, the first already holding a shot
        val windows = listOf(window(0, 0, 3_000), window(1, 10_000, 13_000), window(2, 20_000, 23_000))

        // When: a shot is added
        val at = ShotPlacement.nextAddedShotMs(windows, listOf(1_500))

        // Then: it lands mid second exposure
        assertEquals(11_500, at)
    }
}
