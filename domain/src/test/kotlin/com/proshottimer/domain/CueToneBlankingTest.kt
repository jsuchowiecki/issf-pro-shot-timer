package com.proshottimer.domain

import com.proshottimer.domain.detection.CueToneBlanking
import com.proshottimer.domain.detection.Onset
import com.proshottimer.domain.detection.ShotSelector
import com.proshottimer.domain.engine.ScheduleBuilder
import com.proshottimer.domain.engine.SessionPlanner
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.TimingConfig
import com.proshottimer.domain.model.TrainingScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The mic hears the app's own open/close tones; onsets inside the scheduled
 * blanking intervals must be dropped, everything else kept.
 */
class CueToneBlankingTest {

    private val config = TimingConfig()

    /** The selection the app runs, without a refractory period so that only blanking acts. */
    private fun keep(timesMs: List<Long>, blanked: List<LongRange>): List<Long> =
        ShotSelector.select(
            timesMs.map { Onset(it, level = 0.3f, overThreshold = 5f) },
            blanked, refractoryMs = 0, expectedShots = 5,
        ).map { it.timeMs }

    @Test
    fun `onsets at the window boundaries are dropped, real shots survive`() {
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_8, 1)), config,
        )
        val w = s.windows.single()
        val ranges = CueToneBlanking.ranges(s.windows)

        val openTone = w.openAtMs + 10
        val realFirstShot = w.openAtMs + 600
        val realLastShot = w.closeAtMs - 200
        val closeTone = w.closeAtMs + 40
        val genuineLate = w.closeAtMs + CueToneBlanking.CLOSE_BLANK_MS + 50

        val kept = keep(
            listOf(openTone, realFirstShot, realLastShot, closeTone, genuineLate),
            ranges,
        )
        assertEquals(listOf(realFirstShot, realLastShot, genuineLate), kept)
    }

    @Test
    fun `every duel exposure boundary is blanked independently`() {
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.SP, TrainingScope.IsolatedSeries(SeriesKind.DUEL, 1)), config,
        )
        val ranges = CueToneBlanking.ranges(s.windows)
        assertEquals(10, ranges.size, "5 exposures x (open + close)")

        // A tone artefact at every boundary, plus one real shot per exposure.
        val artefacts = s.windows.flatMap { listOf(it.openAtMs + 5, it.closeAtMs + 30) }
        val realShots = s.windows.map { it.openAtMs + 800 }
        val kept = keep((artefacts + realShots).sorted(), ranges)
        assertEquals(realShots.sorted(), kept)
    }

    @Test
    fun `boundary edges are inclusive at start and end of the blank`() {
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 1)), config,
        )
        val w = s.windows.single()
        val ranges = CueToneBlanking.ranges(s.windows)

        assertEquals(
            emptyList<Long>(),
            keep(listOf(w.openAtMs, w.openAtMs + CueToneBlanking.OPEN_BLANK_MS), ranges),
        )
        assertEquals(
            listOf(w.openAtMs + CueToneBlanking.OPEN_BLANK_MS + 1),
            keep(listOf(w.openAtMs + CueToneBlanking.OPEN_BLANK_MS + 1), ranges),
        )
    }
}
