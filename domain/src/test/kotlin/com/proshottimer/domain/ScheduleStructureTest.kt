package com.proshottimer.domain

import com.proshottimer.domain.engine.Cue
import com.proshottimer.domain.engine.ScheduleBuilder
import com.proshottimer.domain.engine.SessionPlanner
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.IssfRules
import com.proshottimer.domain.model.IssfRuleset
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.StageType
import com.proshottimer.domain.model.TimingConfig
import com.proshottimer.domain.model.TrainingScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Structural assertions that hold regardless of config values. These are the
 * independent cross-check on the golden files: if a golden file were recorded
 * from a broken builder, these tests still fail.
 */
class ScheduleStructureTest {

    private val config = TimingConfig()

    @Test
    fun `duel series has exactly 5 exposures of 3s open and 7s away - off-by-one guard`() {
        val schedule = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.SP, TrainingScope.IsolatedSeries(SeriesKind.DUEL, 1)), config,
        )
        val windows = schedule.windows
        assertEquals(5, windows.size, "Duel series must end after the 5th exposure, not the 4th or 6th")
        assertEquals(5, windows.sumOf { it.expectedShots }, "One expected shot per exposure, 5 total")
        windows.forEach { w ->
            assertEquals(IssfRules.DUEL_FACE_MS, w.nominalDurationMs, "Face time is 3 s")
            assertEquals(1, w.expectedShots)
        }
        // Consecutive opens are exactly face + away = 10 s apart.
        windows.zipWithNext { a, b ->
            assertEquals(IssfRules.DUEL_FACE_MS + IssfRules.DUEL_AWAY_MS, b.openAtMs - a.openAtMs)
        }
        // The series ends after the 5th exposure's OT registration tail; the 6th exposure does not exist.
        val complete = schedule.cues.first { it.cue is Cue.SeriesComplete }
        assertEquals(windows.last().closeAtMs + config.afterWindowMs, complete.atMs)
        assertEquals(5, schedule.cues.count { it.cue is Cue.WindowOpen })
    }

    @Test
    fun `rfpm stage runs series in the order 8-8-6-6-4-4 with rests between`() {
        val schedule = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.SingleStage(StageType.RFPM_STAGE)), config,
        )
        assertEquals(6, schedule.series.size)
        assertEquals(
            listOf(8_000L, 8_000L, 6_000L, 6_000L, 4_000L, 4_000L),
            schedule.windows.map { it.nominalDurationMs },
        )
        assertEquals(5, schedule.cues.count { it.cue is Cue.InterSeriesRest }, "A rest after every series but the last")
        // Rests actually separate the series in time.
        schedule.series.zipWithNext { a, b ->
            assertEquals(config.interSeriesRestMs, b.startAtMs - a.completeAtMs)
        }
    }

    @Test
    fun `every window duration matches its ISSF nominal exactly`() {
        // The schedule is the timing reference; window durations must be exact,
        // not merely within the ISSF 0.1 s tolerance (that budget belongs to playback).
        val cases = mapOf(
            TrainingScope.IsolatedSeries(SeriesKind.RFPM_8, 1) to 8_000L,
            TrainingScope.IsolatedSeries(SeriesKind.RFPM_6, 1) to 6_000L,
            TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 1) to 4_000L,
        )
        for ((scope, expected) in cases) {
            val s = ScheduleBuilder.build(SessionPlanner.plan(IssfEvent.RFPM, scope), config)
            assertEquals(expected, s.windows.single().nominalDurationMs)
        }
        val stp = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.STP, TrainingScope.IsolatedSeries(SeriesKind.STP_150, 1)), config,
        )
        assertEquals(150_000L, stp.windows.single().nominalDurationMs)
        val precision = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.CFP, TrainingScope.IsolatedSeries(SeriesKind.PRECISION, 1)), config,
        )
        assertEquals(240_000L, precision.windows.single().nominalDurationMs, "8.7.6.4: 240 seconds per series")
    }

    @Test
    fun `shots stay registered for a full second after close as OT`() {
        // Anything from close to close+1s is still a shot the shooter fired; the
        // analyzer flags it late and the UI shows OT. The series must not end
        // before that tail elapses or those shots would never be heard.
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 1)), config,
        )
        val w = s.windows.single()
        assertEquals(1_000L, config.afterWindowMs, "OT registration window is one second")
        assertEquals(w.closeAtMs + 1_000, w.afterEndAtMs)
        val complete = s.cues.first { it.cue is Cue.SeriesComplete }
        assertTrue(complete.atMs >= w.afterEndAtMs, "Series must outlast its OT tail")
    }

    @Test
    fun `every STP series starts with ATTENTION but only 20s and 10s need the READY position`() {
        fun attention(kind: SeriesKind): Cue.Attention {
            val s = ScheduleBuilder.build(
                SessionPlanner.plan(IssfEvent.STP, TrainingScope.IsolatedSeries(kind, 1)), config,
            )
            val cue = s.cues.single { it.cue is Cue.Attention }
            assertEquals(IssfRules.ATTENTION_DELAY_MS, s.windows.single().openAtMs - cue.atMs, "7 s red before green (8.7.6.5 d)")
            return cue.cue as Cue.Attention
        }
        assertTrue(!attention(SeriesKind.STP_150).readyPosition, "150 s series: no READY position (8.7.6.5 e)")
        assertTrue(attention(SeriesKind.STP_20).readyPosition)
        assertTrue(attention(SeriesKind.STP_10).readyPosition)
    }

    @Test
    fun `precision series starts with ATTENTION and 7s red, without the READY position`() {
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.CFP, TrainingScope.IsolatedSeries(SeriesKind.PRECISION, 1)), config,
        )
        val cue = s.cues.single { it.cue is Cue.Attention }
        assertEquals(IssfRules.ATTENTION_DELAY_MS, s.windows.single().openAtMs - cue.atMs, "8.7.6.4 g")
        assertTrue(!(cue.cue as Cue.Attention).readyPosition)
    }

    @Test
    fun `ready jitter is seeded, bounded and off by default`() {
        val plan = SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 5))

        val noJitterA = ScheduleBuilder.build(plan, config, seed = 1)
        val noJitterB = ScheduleBuilder.build(plan, config, seed = 2)
        assertEquals(noJitterA, noJitterB, "Seed must be irrelevant with jitter disabled")

        val jitterConfig = config.copy(readyJitterEnabled = true)
        val a = ScheduleBuilder.build(plan, jitterConfig, seed = 1)
        val b = ScheduleBuilder.build(plan, jitterConfig, seed = 1)
        val c = ScheduleBuilder.build(plan, jitterConfig, seed = 99)
        assertEquals(a, b, "Same seed, same schedule")
        assertNotEquals(a, c, "Different seed should move at least one ready interval")

        // Every ready interval stays within +/- range of the base value.
        for (schedule in listOf(a, c)) {
            schedule.series.forEach { info ->
                val ready = schedule.cues.first { it.cue == Cue.Attention(info.index, 0, readyPosition = true) }.atMs
                val open = schedule.windowsForSeries(info.index).first().openAtMs
                val interval = open - ready
                assertTrue(
                    interval in (config.readyIntervalMs - config.readyJitterRangeMs)..(config.readyIntervalMs + config.readyJitterRangeMs),
                    "Ready interval $interval outside jitter bounds",
                )
            }
        }
    }

    @Test
    fun `sighting series prepends one 8s sighting series to an RFP stage`() {
        val plan = SessionPlanner.plan(
            IssfEvent.RFPM, TrainingScope.SingleStage(StageType.RFPM_STAGE), sighting = true,
        )
        assertEquals(7, plan.size)
        assertEquals(SeriesKind.RFPM_8, plan.first().kind)
        assertTrue(plan.first().sighting)
        assertTrue(plan.drop(1).none { it.sighting })
    }

    @Test
    fun `full RFP match gets a sighting series before each stage`() {
        val plan = SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.FullMatch, sighting = true)
        assertEquals(14, plan.size)
        assertEquals(listOf(0, 7), plan.withIndex().filter { it.value.sighting }.map { it.index }, "8.7.6.3 b")
        assertEquals(60, plan.filter { !it.sighting }.sumOf { it.expectedShotsTotal })
    }

    @Test
    fun `full 25m Pistol match gets a sighting series of each stage's own type`() {
        val plan = SessionPlanner.plan(IssfEvent.SP, TrainingScope.FullMatch, sighting = true)
        assertEquals(14, plan.size)
        assertTrue(plan[0].sighting && plan[0].kind == SeriesKind.PRECISION, "Precision sighting first (8.7.6.4 a)")
        assertTrue(plan[7].sighting && plan[7].kind == SeriesKind.DUEL, "Duel sighting before the rapid-fire stage")
    }

    @Test
    fun `full STP match gets one 150s sighting series before match firing only`() {
        val plan = SessionPlanner.plan(IssfEvent.STP, TrainingScope.FullMatch, sighting = true)
        assertEquals(13, plan.size)
        assertTrue(plan[0].sighting)
        assertEquals(150_000L, plan[0].windowMs, "8.7.6.5 a: within 150 seconds")
        assertEquals(1, plan.count { it.sighting })
    }

    @Test
    fun `custom and dry-fire scopes never get a sighting series`() {
        assertTrue(SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.Custom(5_000, 5, 2), sighting = true).none { it.sighting })
        assertTrue(SessionPlanner.plan(IssfEvent.DRY_FIRE, TrainingScope.DryFire(3_000, 2), sighting = true).none { it.sighting })
    }

    @Test
    fun `the 2023 ruleset keeps the five-minute precision series`() {
        val plan = SessionPlanner.plan(
            IssfEvent.CFP, TrainingScope.SingleStage(StageType.PRECISION_STAGE), ruleset = IssfRuleset.ISSF_2023,
        )
        assertTrue(plan.all { it.windowMs == 300_000L })
    }

    @Test
    fun `every series kind has a length under every ruleset`() {
        val scopes = mapOf(
            IssfEvent.RFPM to listOf(SeriesKind.RFPM_8, SeriesKind.RFPM_6, SeriesKind.RFPM_4),
            IssfEvent.STP to listOf(SeriesKind.STP_150, SeriesKind.STP_20, SeriesKind.STP_10),
            IssfEvent.SP to listOf(SeriesKind.PRECISION, SeriesKind.DUEL),
        )
        for (ruleset in IssfRuleset.entries) for ((event, kinds) in scopes) for (kind in kinds) {
            val plan = SessionPlanner.plan(event, TrainingScope.IsolatedSeries(kind, 1), ruleset = ruleset)
            assertTrue(plan.single().windowMs > 0, "$kind under $ruleset")
        }
    }

    @Test
    fun `legacy PRECISION_300 name still parses`() {
        assertEquals(SeriesKind.PRECISION, SeriesKind.fromName("PRECISION_300"))
        assertEquals(SeriesKind.DUEL, SeriesKind.fromName("DUEL"))
    }

    @Test
    fun `load phase can be disabled`() {
        val noLoad = config.copy(loadPhaseEnabled = false)
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_8, 1)), noLoad,
        )
        assertTrue(s.cues.none { it.cue is Cue.LoadStart })
        assertEquals(config.readyIntervalMs, s.windows.single().openAtMs, "Window opens right after the ready interval")
    }

    @Test
    fun `cues are emitted in non-decreasing time order`() {
        // Duel is the stress case: exposure tails overlap the next ready prompt.
        val s = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.SP, TrainingScope.SingleStage(StageType.DUEL_STAGE)), config,
        )
        s.cues.zipWithNext { a, b -> assertTrue(a.atMs <= b.atMs, "Cue order broken at ${a.atMs} -> ${b.atMs}") }
    }
}
