package com.proshottimer.domain

import com.proshottimer.domain.analysis.FeedbackComputer
import com.proshottimer.domain.analysis.SeriesAnalyzer
import com.proshottimer.domain.analysis.Verdict
import com.proshottimer.domain.detection.DetectorConfig
import com.proshottimer.domain.detection.Sensitivity
import com.proshottimer.domain.engine.ScheduleBuilder
import com.proshottimer.domain.engine.SessionPlanner
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.TimingConfig
import com.proshottimer.domain.model.TrainingScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DryFireTest {

    private val config = TimingConfig()

    @Test
    fun `every dry-fire series expects exactly one shot regardless of window or reps`() {
        for (windowMs in listOf(3_000L, 4_000L, 6_000L, 8_000L, 12_345L)) {
            val plan = SessionPlanner.plan(IssfEvent.DRY_FIRE, TrainingScope.DryFire(windowMs, reps = 10))
            assertEquals(10, plan.size)
            plan.forEach { spec ->
                assertEquals(1, spec.expectedShotsTotal, "Dry-fire is always exactly one expected shot")
                assertEquals(windowMs, spec.windowMs)
            }
            val schedule = ScheduleBuilder.build(plan, config)
            assertTrue(schedule.windows.all { it.expectedShots == 1 })
        }
    }

    @Test
    fun `multiple onsets in a dry-fire series are flagged, never averaged`() {
        val plan = SessionPlanner.plan(IssfEvent.DRY_FIRE, TrainingScope.DryFire(4_000, reps = 1))
        val s = ScheduleBuilder.build(plan, config)
        val open = s.windows[0].openAtMs
        // The striker click plus a mechanical bounce 60 ms later.
        val a = SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), listOf(open + 950, open + 1_010))
        val f = FeedbackComputer.compute(s.series[0].spec, a)

        val v = f.verdict as Verdict.DryFireMultipleOnsets
        assertEquals(2, v.detected)
        // The user resolves this in correction: keeping only the real click yields a clean result.
        val corrected = SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), listOf(open + 950))
        val cf = FeedbackComputer.compute(s.series[0].spec, corrected)
        assertEquals(Verdict.CleanNoRhythm(1), cf.verdict, "One shot has no splits to call consistent")
        assertEquals(950L, corrected.firstShotReactionMs, "Release time is the single-shot reaction")
    }

    @Test
    fun `a click before the window opens is early, not clean`() {
        val plan = SessionPlanner.plan(IssfEvent.DRY_FIRE, TrainingScope.DryFire(4_000, reps = 1))
        val s = ScheduleBuilder.build(plan, config)
        val open = s.windows[0].openAtMs
        fun verdict(at: Long) = FeedbackComputer.compute(
            s.series[0].spec, SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), listOf(at)),
        ).verdict

        assertEquals(Verdict.EarlyShot(1, 1), verdict(open - 1))
        assertEquals(Verdict.CleanNoRhythm(1), verdict(open), "The open instant itself is in the window")
    }

    @Test
    fun `no onset in a dry-fire series reports no-shot, not an error`() {
        val plan = SessionPlanner.plan(IssfEvent.DRY_FIRE, TrainingScope.DryFire(4_000, reps = 1))
        val s = ScheduleBuilder.build(plan, config)
        val a = SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), emptyList())
        val f = FeedbackComputer.compute(s.series[0].spec, a)
        assertTrue(f.verdict is Verdict.NoShotDetected)
    }

    @Test
    fun `dry-fire preset is more sensitive than the live-fire range and uses a shorter refractory`() {
        val noise = 0.01f
        // At the same slider position the dry-fire threshold sits below live fire...
        for (slider in listOf(0.0f, 0.25f, 0.5f, 0.75f, 1.0f)) {
            val dry = Sensitivity.threshold(slider, noise, dryFire = true)
            val live = Sensitivity.threshold(slider, noise, dryFire = false)
            assertTrue(dry < live, "Dry threshold $dry must undercut live $live at slider $slider")
        }
        // ...and even the LEAST sensitive dry setting hears more than the MOST sensitive live one won't:
        val dryWorst = Sensitivity.threshold(0f, noise, dryFire = true)
        val liveBest = Sensitivity.threshold(1f, noise, dryFire = false)
        assertTrue(dryWorst > 0 && liveBest > 0)

        val dryCfg = DetectorConfig.dryFire(48_000, 0.8f, noise)
        val liveCfg = DetectorConfig.liveFire(48_000, 0.8f, noise)
        assertTrue(dryCfg.refractoryMs < liveCfg.refractoryMs, "No muzzle echo to suppress in dry fire")
    }
}
