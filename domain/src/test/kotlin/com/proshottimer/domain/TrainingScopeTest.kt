package com.proshottimer.domain

import com.proshottimer.domain.engine.ScheduleBuilder
import com.proshottimer.domain.engine.SessionPlanner
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.StageType
import com.proshottimer.domain.model.TimingConfig
import com.proshottimer.domain.model.TrainingScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Section 18 "Training scope" acceptance tests. */
class TrainingScopeTest {

    private val config = TimingConfig()

    @Test
    fun `isolated RFPM 6s x3 yields exactly three 6s windows and no other durations`() {
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_6, 3)), config,
        )
        assertEquals(3, s.windows.size)
        assertTrue(s.windows.all { it.nominalDurationMs == 6_000L }, "No 8 s or 4 s windows may appear")
        assertEquals(3, s.series.size)
        assertTrue(s.series.all { it.spec.kind == SeriesKind.RFPM_6 })
    }

    @Test
    fun `isolated STP 10s x4 yields four 10s windows only`() {
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.STP, TrainingScope.IsolatedSeries(SeriesKind.STP_10, 4)), config,
        )
        assertEquals(4, s.windows.size)
        assertTrue(s.windows.all { it.nominalDurationMs == 10_000L })
    }

    @Test
    fun `SP duel stage yields 6 duel series and no precision windows`() {
        val plan = SessionPlanner.plan(IssfEvent.SP, TrainingScope.SingleStage(StageType.DUEL_STAGE))
        assertEquals(6, plan.size)
        assertTrue(plan.all { it.kind == SeriesKind.DUEL })
        val s = ScheduleBuilder.build(plan, config)
        assertEquals(30, s.windows.size, "6 series x 5 exposures")
        assertTrue(s.windows.all { it.nominalDurationMs == 3_000L }, "No precision windows")
    }

    @Test
    fun `SP precision stage yields 6 x 240s and no duel exposures`() {
        val plan = SessionPlanner.plan(IssfEvent.SP, TrainingScope.SingleStage(StageType.PRECISION_STAGE))
        assertEquals(6, plan.size)
        assertTrue(plan.all { it.kind == SeriesKind.PRECISION })
        val s = ScheduleBuilder.build(plan, config)
        assertEquals(6, s.windows.size, "One window per precision series - no duel exposures")
        assertTrue(s.windows.all { it.nominalDurationMs == 240_000L }, "Precision series is 240 s under the 2025 rules (8.7.6.4)")
    }

    @Test
    fun `custom scope produces a single matching window`() {
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.Custom(windowMs = 5_500, expectedShots = 3, reps = 1)),
            config,
        )
        val w = s.windows.single()
        assertEquals(5_500L, w.nominalDurationMs)
        assertEquals(3, w.expectedShots)
    }

    @Test
    fun `full RFPM match is two stages of six series`() {
        val plan = SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.FullMatch)
        assertEquals(12, plan.size)
        assertEquals(60, plan.sumOf { it.expectedShotsTotal })
        val durations = plan.map { it.windowMs }
        assertEquals(listOf(8_000L, 8_000L, 6_000L, 6_000L, 4_000L, 4_000L), durations.take(6))
        assertEquals(durations.take(6), durations.drop(6), "Second stage repeats the first")
    }

    @Test
    fun `full STP match is 150 then 20 then 10, four series each`() {
        val plan = SessionPlanner.plan(IssfEvent.STP, TrainingScope.FullMatch)
        assertEquals(12, plan.size)
        assertEquals(
            List(4) { 150_000L } + List(4) { 20_000L } + List(4) { 10_000L },
            plan.map { it.windowMs },
        )
    }

    @Test
    fun `full SP match is precision stage then duel stage`() {
        val plan = SessionPlanner.plan(IssfEvent.SP, TrainingScope.FullMatch)
        assertEquals(12, plan.size)
        assertTrue(plan.take(6).all { it.kind == SeriesKind.PRECISION })
        assertTrue(plan.drop(6).all { it.kind == SeriesKind.DUEL })
        assertEquals(60, plan.sumOf { it.expectedShotsTotal })
    }

    @Test
    fun `manual advance closes the window early and records actual elapsed time`() {
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.STP, TrainingScope.IsolatedSeries(SeriesKind.STP_150, 2)), config,
        )
        val w0 = s.windows[0]
        // Shooter finished after 42 s of the 150 s window and hit Advance.
        val advanced = s.collapseWindow(0, actualElapsedMs = 42_000)

        val newW0 = advanced.windows[0]
        assertEquals(42_000L, newW0.actualElapsedMs, "Actual elapsed, not nominal, must be recorded")
        assertEquals(w0.openAtMs + 42_000, newW0.closeAtMs)
        assertEquals(newW0.closeAtMs + config.afterWindowMs, newW0.afterEndAtMs)

        // Everything downstream moves earlier by the unused 108 s; nothing before moves.
        val delta = 150_000L - 42_000L
        assertEquals(s.windows[1].openAtMs - delta, advanced.windows[1].openAtMs)
        assertEquals(s.totalDurationMs - delta, advanced.totalDurationMs)
        assertEquals(w0.openAtMs, newW0.openAtMs, "The open instant must not move")

        // The original schedule is untouched (pure function).
        assertEquals(null, s.windows[0].actualElapsedMs)
    }

    @Test
    fun `invalid event-scope combinations are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.DUEL, 2))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SessionPlanner.plan(IssfEvent.STP, TrainingScope.SingleStage(StageType.RFPM_STAGE))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SessionPlanner.plan(IssfEvent.DRY_FIRE, TrainingScope.FullMatch)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_6, 0))
        }
    }
}
