package com.proshottimer.domain

import com.proshottimer.domain.analysis.SeriesAnalyzer
import com.proshottimer.domain.engine.CueSchedule
import com.proshottimer.domain.engine.ScheduleBuilder
import com.proshottimer.domain.engine.SessionPlanner
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.TimingConfig
import com.proshottimer.domain.model.TrainingScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SeriesAnalyzerTest {

    private val config = TimingConfig()

    private fun rfpm8(): CueSchedule = ScheduleBuilder.build(
        SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_8, 1)), config,
    )

    // With default config the 8 s window opens at 67 000 (60 s load + 7 s ready) and closes at 75 000.
    private val open = 67_000L
    private val close = 75_000L

    @Test
    fun `splits and first-shot reaction from a clean five-shot series`() {
        val s = rfpm8()
        val spec = s.series[0].spec
        // Reaction 800 ms, then splits of 1200, 1100, 1300, 1200 ms.
        val shots = listOf(open + 800, open + 2_000, open + 3_100, open + 4_400, open + 5_600)
        val a = SeriesAnalyzer.analyze(spec, s.windowsForSeries(0), shots)

        assertEquals(800L, a.firstShotReactionMs)
        assertEquals(listOf(1_200L, 1_100L, 1_300L, 1_200L), a.splits)
        assertEquals(5, a.inWindowCount)
        assertEquals(0, a.lateCount)
        assertEquals(close - (open + 5_600), a.timeMarginMs, "Margin is close minus last shot")
        assertEquals(5_600L, a.totalTimeUsedMs)
        assertTrue(a.splitStdDevMs != null && a.splitStdDevMs!! < 100.0)
    }

    @Test
    fun `a shot exactly at close is in-window, one ms later is late`() {
        val s = rfpm8()
        val spec = s.series[0].spec
        val boundary = SeriesAnalyzer.analyze(
            spec, s.windowsForSeries(0),
            listOf(open + 500, open + 1_500, open + 2_500, open + 3_500, close),
        )
        assertEquals(0, boundary.lateCount, "Shot at the close instant counts")
        assertEquals(5, boundary.inWindowCount)

        val late = SeriesAnalyzer.analyze(
            spec, s.windowsForSeries(0),
            listOf(open + 500, open + 1_500, open + 2_500, open + 3_500, close + 1),
        )
        assertEquals(1, late.lateCount, "Shot 1 ms after close is late")
        assertEquals(4, late.inWindowCount)
        assertTrue(late.shots.last().isLate)
    }

    @Test
    fun `a shot before the open is early, not in-window`() {
        val s = rfpm8()
        val a = SeriesAnalyzer.analyze(
            s.series[0].spec, s.windowsForSeries(0),
            listOf(open - 200, open + 1_000, open + 2_000, open + 3_000, open + 4_000),
        )
        assertTrue(a.shots.first().isEarly)
        assertEquals(4, a.inWindowCount)
        assertNull(a.firstShotReactionMs, "Reaction is undefined when the first shot precedes the open")
    }

    @Test
    fun `incomplete series reports shortfall data without a fabricated consistency`() {
        val s = rfpm8()
        val a = SeriesAnalyzer.analyze(
            s.series[0].spec, s.windowsForSeries(0),
            listOf(open + 900, open + 2_100, open + 3_200),
        )
        assertEquals(3, a.shotCount)
        assertTrue(a.countMismatch)
        assertNull(a.splitStdDevMs, "No consistency verdict from 3 of 5 shots")
        assertEquals(listOf(1_200L, 1_100L), a.splits, "Real measured splits are still reported")
    }

    @Test
    fun `duel shots resolve to their exposures with per-exposure reactions`() {
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.SP, TrainingScope.IsolatedSeries(SeriesKind.DUEL, 1)), config,
        )
        val windows = s.windowsForSeries(0)
        assertEquals(5, windows.size)
        // One shot in each exposure, reactions 700..1100 ms.
        val shots = windows.mapIndexed { i, w -> w.openAtMs + 700 + i * 100L }
        val a = SeriesAnalyzer.analyze(s.series[0].spec, windows, shots)

        assertEquals(5, a.inWindowCount)
        assertEquals(listOf(700L, 800L, 900L, 1_000L, 1_100L), a.perExposure.map { it.reactionMs })
        assertTrue(a.perExposure.all { it.inWindow })
    }

    @Test
    fun `duel shot in the away interval is late and belongs to the previous exposure`() {
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.SP, TrainingScope.IsolatedSeries(SeriesKind.DUEL, 1)), config,
        )
        val windows = s.windowsForSeries(0)
        // Exposure 2's shot breaks 400 ms after its face turned away.
        val shots = windows.mapIndexed { i, w ->
            if (i == 2) w.closeAtMs + 400 else w.openAtMs + 800
        }
        val a = SeriesAnalyzer.analyze(s.series[0].spec, windows, shots)

        val lateShot = a.shots.single { it.isLate }
        assertEquals(2, lateShot.exposure, "Late shot belongs to the exposure it missed")
        assertFalse(a.perExposure[2].inWindow)
        assertEquals(4, a.perExposure.count { it.inWindow })
    }

    @Test
    fun `zero and one shot are handled without crashing or fake averages`() {
        val s = rfpm8()
        val none = SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), emptyList())
        assertEquals(0, none.shotCount)
        assertNull(none.firstShotReactionMs)
        assertNull(none.splitStdDevMs)
        assertNull(none.timeMarginMs)
        assertTrue(none.splits.isEmpty())

        val one = SeriesAnalyzer.analyze(s.series[0].spec, s.windowsForSeries(0), listOf(open + 1_000))
        assertEquals(1_000L, one.firstShotReactionMs)
        assertTrue(one.splits.isEmpty())
        assertNull(one.splitStdDevMs)
    }
}
