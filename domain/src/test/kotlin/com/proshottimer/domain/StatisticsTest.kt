package com.proshottimer.domain

import com.proshottimer.domain.analysis.SeriesAnalyzer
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

class StatisticsTest {

    private val config = TimingConfig()

    @Test
    fun `aggregates average splits and reactions across series`() {
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_6, 2)), config,
        )
        fun fire(series: Int, reaction: Long, split: Long): com.proshottimer.domain.stats.SeriesStatsPoint {
            val open = s.windowsForSeries(series).first().openAtMs
            val shots = (0 until 5).map { open + reaction + it * split }
            val a = SeriesAnalyzer.analyze(s.series[series].spec, s.windowsForSeries(series), shots)
            return Statistics.point(recordedAtEpochMs = series.toLong(), kind = SeriesKind.RFPM_6, windowMs = 6_000, analysis = a)
        }
        val p1 = fire(0, reaction = 800, split = 1_000)
        val p2 = fire(1, reaction = 600, split = 1_200)
        val agg = Statistics.aggregate(listOf(p1, p2))

        assertEquals(2, agg.seriesCount)
        assertEquals(1_100.0, agg.avgSplitMs!!, 1e-9)
        assertEquals(700.0, agg.avgFirstShotReactionMs!!, 1e-9)
        assertEquals(1.0, agg.inWindowRate!!, 1e-9)
        assertEquals(0.0, agg.avgSplitStdDevMs!!, 1e-9, "Perfectly even splits have zero stddev")
    }

    @Test
    fun `byKind separates the 4s vs 6s vs 8s breakdowns`() {
        val points = listOf(SeriesKind.RFPM_4, SeriesKind.RFPM_4, SeriesKind.RFPM_6).mapIndexed { i, kind ->
            com.proshottimer.domain.stats.SeriesStatsPoint(
                recordedAtEpochMs = i.toLong(), kind = kind, windowMs = 4_000, expectedShots = 5,
                shotCount = 5, inWindowCount = 5, lateCount = 0, avgSplitMs = 800.0 + i,
                splitStdDevMs = 50.0, firstShotReactionMs = 700, exposureReactionsMs = listOf(700),
            )
        }
        val byKind = Statistics.byKind(points)
        assertEquals(setOf(SeriesKind.RFPM_4, SeriesKind.RFPM_6), byKind.keys)
        assertEquals(2, byKind[SeriesKind.RFPM_4]!!.seriesCount)
        assertEquals(1, byKind[SeriesKind.RFPM_6]!!.seriesCount)
    }

    @Test
    fun `dry-fire release consistency comes from single-shot reactions across reps`() {
        val plan = SessionPlanner.plan(IssfEvent.DRY_FIRE, TrainingScope.DryFire(4_000, reps = 3))
        val s = ScheduleBuilder.build(plan, config)
        val reactions = listOf(900L, 1_000L, 1_100L)
        val points = reactions.mapIndexed { i, r ->
            val open = s.windowsForSeries(i).first().openAtMs
            val a = SeriesAnalyzer.analyze(s.series[i].spec, s.windowsForSeries(i), listOf(open + r))
            Statistics.point(i.toLong(), SeriesKind.DRY_FIRE, 4_000, a)
        }
        val agg = Statistics.aggregate(points)
        assertEquals(1_000.0, agg.avgFirstShotReactionMs!!, 1e-9)
        // Population stddev of 900/1000/1100 is sqrt(20000/3) ~ 81.6 ms.
        assertEquals(81.6497, agg.reactionStdDevMs!!, 0.01)
        assertNull(agg.avgSplitMs, "Single-shot series produce no splits to average")
    }

    @Test
    fun `incomplete series contribute counts but never averages`() {
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_8, 1)), config,
        )
        val open = s.windows[0].openAtMs
        val a = SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), listOf(open + 800, open + 1_900))
        val p = Statistics.point(0, SeriesKind.RFPM_8, 8_000, a)
        assertNull(p.avgSplitMs)
        val agg = Statistics.aggregate(listOf(p))
        assertNull(agg.avgSplitMs)
        assertTrue(agg.inWindowRate!! < 1.0)
    }

    @Test
    fun `after an early first shot the second one does not pass for the first`() {
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_8, 1)), config,
        )
        val open = s.windows[0].openAtMs
        val a = SeriesAnalyzer.analyze(s.series[0].spec, s.windows, listOf(-100L, 1_200, 2_400, 3_600, 4_800).map { open + it })
        val agg = Statistics.aggregate(listOf(Statistics.point(0, SeriesKind.RFPM_8, 8_000, a)))
        assertNull(a.firstShotReactionMs, "What the review shows")
        assertNull(agg.avgReactionMs, "What Progress and Home show")
    }

    @Test
    fun `surplus shots in one series do not hide misses in another`() {
        fun point(inWindow: Int) = com.proshottimer.domain.stats.SeriesStatsPoint(
            recordedAtEpochMs = 0, kind = SeriesKind.STP_150, windowMs = 150_000, expectedShots = 5,
            shotCount = inWindow, inWindowCount = inWindow, lateCount = 0, avgSplitMs = null,
            splitStdDevMs = null, firstShotReactionMs = null, exposureReactionsMs = emptyList(),
        )
        assertEquals(1.0, Statistics.aggregate(listOf(point(17), point(10))).inWindowRate!!, 1e-9)
        assertEquals(0.8, Statistics.aggregate(listOf(point(17), point(3))).inWindowRate!!, 1e-9)
    }

    @Test
    fun `trends have one entry per session, oldest first, and count every duel exposure`() {
        fun point(session: Long, at: Long, reactions: List<Long>) = com.proshottimer.domain.stats.SeriesStatsPoint(
            recordedAtEpochMs = at, kind = SeriesKind.DUEL, windowMs = 3_000, expectedShots = 5,
            shotCount = reactions.size, inWindowCount = reactions.size, lateCount = 0, avgSplitMs = null,
            splitStdDevMs = null, firstShotReactionMs = reactions.first(), exposureReactionsMs = reactions,
            sessionId = session,
        )
        val sessions = Statistics.bySession(
            listOf(point(2, 50, listOf(1_000, 2_000)), point(1, 20, listOf(1_500)), point(1, 10, listOf(1_700))),
        )
        assertEquals(listOf(10L, 50L), sessions.map { it.startedAtEpochMs })
        assertEquals(listOf(1_600.0, 1_500.0), sessions.map { it.stats.avgReactionMs })
        assertEquals(1_000.0, sessions.last().stats.avgFirstShotReactionMs)
        assertTrue(Statistics.bySession(emptyList()).isEmpty())
    }
}
