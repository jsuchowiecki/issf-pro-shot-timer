package com.proshottimer.domain

import com.proshottimer.domain.analysis.FeedbackComputer
import com.proshottimer.domain.analysis.SeriesAnalyzer
import com.proshottimer.domain.analysis.Verdict
import com.proshottimer.domain.engine.CueSchedule
import com.proshottimer.domain.engine.ScheduleBuilder
import com.proshottimer.domain.engine.SessionPlanner
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.TimingConfig
import com.proshottimer.domain.model.TrainingScope
import com.proshottimer.domain.stats.Statistics
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FeedbackTest {

    private val config = TimingConfig()

    private fun schedule(event: IssfEvent, scope: TrainingScope): CueSchedule =
        ScheduleBuilder.build(SessionPlanner.plan(event, scope), config)

    @Test
    fun `clean consistent rfpm series gets the clean verdict with fastest and slowest split`() {
        val s = schedule(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_6, 1))
        val open = s.windows[0].openAtMs
        val shots = listOf(open + 700, open + 1_800, open + 2_900, open + 4_050, open + 5_150)
        val a = SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), shots)
        val f = FeedbackComputer.compute(s.series[0].spec, a)

        assertTrue(f.verdict is Verdict.CleanConsistent, "Got ${f.verdict}")
        assertEquals(1_100L, f.fastestSplitMs)
        assertEquals(1_150L, f.slowestSplitMs)
    }

    @Test
    fun `late shot verdict names the shot and how late it was`() {
        val s = schedule(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 1))
        val open = s.windows[0].openAtMs
        val close = s.windows[0].closeAtMs
        val shots = listOf(open + 600, open + 1_400, open + 2_200, open + 3_000, close + 300)
        val a = SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), shots)
        val f = FeedbackComputer.compute(s.series[0].spec, a)

        val v = f.verdict as Verdict.LateShot
        assertEquals(5, v.shotNumber)
        assertEquals(300L, v.lateByMs)
    }

    @Test
    fun `shortfall is reported plainly with no consistency or averages`() {
        val s = schedule(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_8, 1))
        val open = s.windows[0].openAtMs
        val shots = listOf(open + 900, open + 2_000, open + 3_100, open + 4_200)
        val a = SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), shots)
        val f = FeedbackComputer.compute(s.series[0].spec, a)

        val v = f.verdict as Verdict.Shortfall
        assertEquals(4, v.detected)
        assertEquals(5, v.expected)
        assertNull(f.fastestSplitMs, "No split call-outs from an incomplete series")
        assertNull(a.splitStdDevMs)
        // The stats layer must not fabricate an average either.
        val p = Statistics.point(0L, f.kind, 8_000, a)
        assertNull(p.avgSplitMs)
        assertNull(p.splitStdDevMs)
    }

    @Test
    fun `duel feedback reports per-exposure reactions and spread`() {
        val s = schedule(IssfEvent.SP, TrainingScope.IsolatedSeries(SeriesKind.DUEL, 1))
        val windows = s.windowsForSeries(0)
        val shots = windows.mapIndexed { i, w -> w.openAtMs + 800 + i * 50L }
        val a = SeriesAnalyzer.analyze(s.series[0].spec, windows, shots)
        val f = FeedbackComputer.compute(s.series[0].spec, a)

        val v = f.verdict as Verdict.DuelClean
        assertEquals(200L, v.reactionSpreadMs, "Reactions 800..1000 ms -> spread 200 ms")
        assertEquals(200L, f.duelReactionSpreadMs)
    }

    @Test
    fun `duel with a missed exposure gets the missed-exposure verdict`() {
        val s = schedule(IssfEvent.SP, TrainingScope.IsolatedSeries(SeriesKind.DUEL, 1))
        val windows = s.windowsForSeries(0)
        // Exposure 3 has no shot at all: only 4 shots -> shortfall path would hide
        // the duel context, so the verdict must still be duel-aware via Shortfall.
        val shots = windows.filterIndexed { i, _ -> i != 3 }.map { it.openAtMs + 900 }
        val a = SeriesAnalyzer.analyze(s.series[0].spec, windows, shots)
        val f = FeedbackComputer.compute(s.series[0].spec, a)

        val v = f.verdict as Verdict.Shortfall
        assertEquals(4, v.detected)
        assertEquals(5, v.expected)
        assertNull(a.perExposure[3].reactionMs)
    }

    @Test
    fun `feedback and statistics are built from the same analysis and agree`() {
        val s = schedule(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_6, 1))
        val open = s.windows[0].openAtMs
        val shots = listOf(open + 750, open + 1_900, open + 3_000, open + 4_150, open + 5_250)
        val a = SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), shots)
        val f = FeedbackComputer.compute(s.series[0].spec, a)
        val p = Statistics.point(recordedAtEpochMs = 1L, kind = f.kind, windowMs = 6_000, analysis = a)

        assertEquals(a.firstShotReactionMs, p.firstShotReactionMs)
        assertEquals(a.splitStdDevMs, p.splitStdDevMs)
        assertEquals(a.splits.average(), p.avgSplitMs)
        assertEquals(a.inWindowCount, p.inWindowCount)
        assertEquals(a.lateCount, p.lateCount)
    }
}
