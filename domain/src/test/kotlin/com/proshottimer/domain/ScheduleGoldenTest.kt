package com.proshottimer.domain

import com.proshottimer.domain.engine.ScheduleBuilder
import com.proshottimer.domain.engine.SessionPlanner
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.IssfRuleset
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.StageType
import com.proshottimer.domain.model.TimingConfig
import com.proshottimer.domain.model.TrainingScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.fail
import java.io.File

/**
 * Golden-file tests: for fixed (event, scope, repCount, seed) the emitted cue
 * schedule must match the committed golden file byte for byte. Regenerate with
 *   ./gradlew :domain:test -Dgolden.record=true
 * then REVIEW THE DIFF - the golden files are the spec rendered as data.
 */
class ScheduleGoldenTest {

    private val config = TimingConfig() // spec defaults, jitter off

    private fun check(name: String, event: IssfEvent, scope: TrainingScope, seed: Long = 0L, sighting: Boolean = false) {
        val schedule = ScheduleBuilder.build(SessionPlanner.plan(event, scope, sighting), config, seed)
        val actual = schedule.toGoldenText()
        if (System.getProperty("golden.record") == "true") {
            val out = File("src/test/resources/golden/$name.txt")
            out.parentFile.mkdirs()
            out.writeText(actual)
            fail("Recorded golden file $name.txt - rerun without -Dgolden.record")
        }
        val resource = javaClass.getResourceAsStream("/golden/$name.txt")
            ?: fail("Missing golden file $name.txt - record with -Dgolden.record=true")
        assertEquals(resource.bufferedReader().readText(), actual, "Schedule for $name diverged from golden file")
    }

    @Test fun rfpm_series_8s() = check("rfpm_series_8s", IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_8, 1))
    @Test fun rfpm_series_6s() = check("rfpm_series_6s", IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_6, 1))
    @Test fun rfpm_series_4s() = check("rfpm_series_4s", IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 1))
    @Test fun rfpm_full_stage() = check("rfpm_full_stage", IssfEvent.RFPM, TrainingScope.SingleStage(StageType.RFPM_STAGE))
    @Test fun stp_series_150s() = check("stp_series_150s", IssfEvent.STP, TrainingScope.IsolatedSeries(SeriesKind.STP_150, 1))
    @Test fun stp_series_20s() = check("stp_series_20s", IssfEvent.STP, TrainingScope.IsolatedSeries(SeriesKind.STP_20, 1))
    @Test fun stp_series_10s() = check("stp_series_10s", IssfEvent.STP, TrainingScope.IsolatedSeries(SeriesKind.STP_10, 1))
    @Test fun precision_series_240s() = check("precision_series_240s", IssfEvent.SP, TrainingScope.IsolatedSeries(SeriesKind.PRECISION, 1))
    @Test fun precision_series_300s_rules_2023() {
        // The pre-2026 rulebook stays selectable; its golden file is the old 300 s series.
        val plan = SessionPlanner.plan(IssfEvent.SP, TrainingScope.IsolatedSeries(SeriesKind.PRECISION, 1), ruleset = IssfRuleset.ISSF_2023)
        val actual = ScheduleBuilder.build(plan, config).toGoldenText()
        if (System.getProperty("golden.record") == "true") {
            File("src/test/resources/golden/precision_series_300s_rules_2023.txt").writeText(actual)
            fail("Recorded golden file")
        }
        val resource = javaClass.getResourceAsStream("/golden/precision_series_300s_rules_2023.txt")
            ?: fail("Missing golden file - record with -Dgolden.record=true")
        assertEquals(resource.bufferedReader().readText(), actual)
    }
    @Test fun sp_full_match_with_sighting() = check("sp_full_match_with_sighting", IssfEvent.SP, TrainingScope.FullMatch, sighting = true)
    @Test fun duel_series() = check("duel_series", IssfEvent.SP, TrainingScope.IsolatedSeries(SeriesKind.DUEL, 1))
    @Test fun dry_fire_3s() = check("dry_fire_3s", IssfEvent.DRY_FIRE, TrainingScope.DryFire(windowMs = 3_000, reps = 1))
    @Test fun rfpm_6s_x3_with_jitter_seed42() {
        // Jitter on: the seed fully determines the schedule.
        val scope = TrainingScope.IsolatedSeries(SeriesKind.RFPM_6, 3)
        val jitterConfig = config.copy(readyJitterEnabled = true)
        val schedule = ScheduleBuilder.build(SessionPlanner.plan(IssfEvent.RFPM, scope), jitterConfig, seed = 42L)
        val again = ScheduleBuilder.build(SessionPlanner.plan(IssfEvent.RFPM, scope), jitterConfig, seed = 42L)
        assertEquals(schedule, again, "Same inputs must produce an identical schedule")

        val actual = schedule.toGoldenText()
        if (System.getProperty("golden.record") == "true") {
            File("src/test/resources/golden/rfpm_6s_x3_jitter_seed42.txt").writeText(actual)
            fail("Recorded golden file")
        }
        val resource = javaClass.getResourceAsStream("/golden/rfpm_6s_x3_jitter_seed42.txt")
            ?: fail("Missing golden file - record with -Dgolden.record=true")
        assertEquals(resource.bufferedReader().readText(), actual)
    }
}
