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
    fun `consistency is only claimed from three shots up`() {
        for (count in 1..3) {
            val s = schedule(IssfEvent.RFPM, TrainingScope.Custom(windowMs = 6_000, expectedShots = count, reps = 1))
            val shots = List(count) { s.windows[0].openAtMs + 1_000 + it * 1_000L }
            val v = FeedbackComputer.compute(
                s.series[0].spec, SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), shots),
            ).verdict
            val expected = if (count < 3) Verdict.CleanNoRhythm(count) else Verdict.CleanConsistent(0.0)
            assertEquals(expected, v, "$count shots")
        }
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
    fun `a late shot inside the EST green extension is flagged as within EST tolerance`() {
        val s = schedule(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 1))
        val open = s.windows[0].openAtMs
        val close = s.windows[0].closeAtMs
        val inBand = listOf(open + 600, open + 1_400, open + 2_200, open + 3_000, close + 100)
        val v = FeedbackComputer.compute(s.series[0].spec, SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), inBand)).verdict
        assertTrue(v is Verdict.LateShot && v.withinEstTolerance, "close + 100 ms: EST green is time + 0.1 s. Got $v")

        val outside = inBand.dropLast(1) + (close + 101)
        val v2 = FeedbackComputer.compute(s.series[0].spec, SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), outside)).verdict
        assertTrue(v2 is Verdict.LateShot && !v2.withinEstTolerance, "close + 101 ms is outside. Got $v2")
    }

    @Test
    fun `duel EST tolerance is the 3_1s green plus 0_2s after-time`() {
        val s = schedule(IssfEvent.SP, TrainingScope.IsolatedSeries(SeriesKind.DUEL, 1))
        val w = s.windowsForSeries(0)
        val spec = s.series[0].spec
        val edge = SeriesAnalyzer.analyze(spec, w, listOf(w[0].closeAtMs + 300))
        assertTrue(edge.shots.single().isLate && edge.shots.single().withinEstTolerance, "3.3 s after open still records on EST")
        val past = SeriesAnalyzer.analyze(spec, w, listOf(w[0].closeAtMs + 301))
        assertTrue(!past.shots.single().withinEstTolerance)
    }

    @Test
    fun `slow-fire series report pace, never an uneven rhythm`() {
        for ((event, kind) in listOf(IssfEvent.STP to SeriesKind.STP_150, IssfEvent.CFP to SeriesKind.PRECISION)) {
            val s = schedule(event, TrainingScope.IsolatedSeries(kind, 1))
            val open = s.windows[0].openAtMs
            // Very uneven splits, as aimed slow fire always is.
            val shots = listOf(open + 10_000, open + 25_000, open + 31_000, open + 70_000, open + 90_000)
            val f = FeedbackComputer.compute(s.series[0].spec, SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), shots))
            val v = f.verdict
            assertTrue(v is Verdict.CleanSlowFire, "$kind got $v")
            assertEquals(90_000L, (v as Verdict.CleanSlowFire).totalTimeUsedMs)
        }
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

    @Test
    fun `lateness is measured from the real close when the shooter ended the window early`() {
        // Given: a 240 s precision window closed by hand after 100 s
        val s = schedule(IssfEvent.SP, TrainingScope.IsolatedSeries(SeriesKind.PRECISION, 1)).collapseWindow(0, 100_000)
        val w = s.windows.single()

        // When: the last shot falls 0.5 s after that close
        val times = listOf(20_000L, 40_000, 60_000, 80_000).map { w.openAtMs + it } + (w.closeAtMs + 500)
        val f = FeedbackComputer.compute(s.series[0].spec, SeriesAnalyzer.analyze(s.series[0].spec, s.windows, times))

        // Then: it was half a second late, not minus 139.5 s
        assertEquals(500L, (f.verdict as Verdict.LateShot).lateByMs)
        assertEquals(listOf(0L, 0L, 0L, 0L, 500L), f.analysis.shots.map { it.lateByMs })
    }
}
