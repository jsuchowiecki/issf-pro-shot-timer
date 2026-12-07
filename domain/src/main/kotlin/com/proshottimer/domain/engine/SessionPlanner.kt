package com.proshottimer.domain.engine

import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.IssfRules
import com.proshottimer.domain.model.IssfRuleset
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.SeriesSpec
import com.proshottimer.domain.model.StageType
import com.proshottimer.domain.model.TrainingScope

/**
 * Expands (event, scope) into the ordered list of series the session will run.
 * Pure and total: invalid combinations throw IllegalArgumentException so they
 * are caught in tests, not silently mis-scheduled.
 */
object SessionPlanner {

    /**
     * @param sighting add the ISSF sighting series: one before each stage of
     *   RFP (8 s, 8.7.6.3 b) and of 25m Pistol / Centre Fire (one series of the
     *   stage's own type, 8.7.6.4 a), and one 150 s series before Standard
     *   Pistol match firing (8.7.6.5 a). Custom and dry-fire scopes get none.
     * @param ruleset decides the precision series length.
     */
    fun plan(
        event: IssfEvent,
        scope: TrainingScope,
        sighting: Boolean = false,
        ruleset: IssfRuleset = IssfRuleset.CURRENT,
    ): List<SeriesSpec> {
        val stages: List<List<SeriesSpec>> = when (scope) {
            is TrainingScope.FullMatch -> fullMatch(event, ruleset)
            is TrainingScope.SingleStage -> listOf(stage(event, scope.stage, ruleset))
            is TrainingScope.IsolatedSeries -> listOf(isolated(event, scope.kind, scope.reps, ruleset))
            is TrainingScope.Custom -> listOf(List(scope.reps) { SeriesSpec.custom(scope.windowMs, scope.expectedShots) })
            is TrainingScope.DryFire -> {
                require(event == IssfEvent.DRY_FIRE) { "DryFire scope requires the DRY_FIRE event" }
                listOf(List(scope.reps) { SeriesSpec.dryFire(scope.windowMs) })
            }
        }
        val withSighting = sighting && scope !is TrainingScope.Custom && scope !is TrainingScope.DryFire
        if (!withSighting) return stages.flatten()
        return stages.flatMapIndexed { index, series ->
            val s = sightingFor(event, series, index)
            if (s == null) series else listOf(s) + series
        }
    }

    /** The sighting series that precedes stage [index], or null when the rules give none there. */
    private fun sightingFor(event: IssfEvent, stage: List<SeriesSpec>, index: Int): SeriesSpec? {
        if (stage.isEmpty()) return null
        val spec = when (event) {
            IssfEvent.RFPM -> SeriesSpec.rfpm(IssfRules.RFPM_WINDOW_8_MS)
            // Standard Pistol: one sighting series in 150 s before MATCH firing only.
            IssfEvent.STP -> if (index == 0) SeriesSpec.stp(IssfRules.STP_WINDOW_150_MS) else return null
            IssfEvent.CFP, IssfEvent.SP -> stage.first()
            IssfEvent.DRY_FIRE -> return null
        }
        return spec.copy(sighting = true)
    }

    private fun fullMatch(event: IssfEvent, ruleset: IssfRuleset): List<List<SeriesSpec>> = when (event) {
        IssfEvent.RFPM -> List(IssfRules.RFPM_STAGES_PER_MATCH) { rfpmStage() }
        IssfEvent.STP -> listOf(
            stpStage(IssfRules.STP_WINDOW_150_MS),
            stpStage(IssfRules.STP_WINDOW_20_MS),
            stpStage(IssfRules.STP_WINDOW_10_MS),
        )
        IssfEvent.CFP, IssfEvent.SP -> listOf(precisionStage(ruleset), duelStage())
        IssfEvent.DRY_FIRE -> throw IllegalArgumentException("Dry-fire has no match; use TrainingScope.DryFire")
    }

    private fun stage(event: IssfEvent, stage: StageType, ruleset: IssfRuleset): List<SeriesSpec> {
        val valid = when (stage) {
            StageType.RFPM_STAGE -> event == IssfEvent.RFPM
            StageType.STP_STAGE_150, StageType.STP_STAGE_20, StageType.STP_STAGE_10 -> event == IssfEvent.STP
            StageType.PRECISION_STAGE, StageType.DUEL_STAGE -> event == IssfEvent.CFP || event == IssfEvent.SP
        }
        require(valid) { "Stage $stage does not belong to event $event" }
        return when (stage) {
            StageType.RFPM_STAGE -> rfpmStage()
            StageType.STP_STAGE_150 -> stpStage(IssfRules.STP_WINDOW_150_MS)
            StageType.STP_STAGE_20 -> stpStage(IssfRules.STP_WINDOW_20_MS)
            StageType.STP_STAGE_10 -> stpStage(IssfRules.STP_WINDOW_10_MS)
            StageType.PRECISION_STAGE -> precisionStage(ruleset)
            StageType.DUEL_STAGE -> duelStage()
        }
    }

    private fun isolated(event: IssfEvent, kind: SeriesKind, reps: Int, ruleset: IssfRuleset): List<SeriesSpec> {
        require(reps > 0) { "Rep count must be positive, was $reps" }
        val spec = when (kind) {
            SeriesKind.RFPM_8 -> SeriesSpec.rfpm(IssfRules.RFPM_WINDOW_8_MS)
            SeriesKind.RFPM_6 -> SeriesSpec.rfpm(IssfRules.RFPM_WINDOW_6_MS)
            SeriesKind.RFPM_4 -> SeriesSpec.rfpm(IssfRules.RFPM_WINDOW_4_MS)
            SeriesKind.STP_150 -> SeriesSpec.stp(IssfRules.STP_WINDOW_150_MS)
            SeriesKind.STP_20 -> SeriesSpec.stp(IssfRules.STP_WINDOW_20_MS)
            SeriesKind.STP_10 -> SeriesSpec.stp(IssfRules.STP_WINDOW_10_MS)
            SeriesKind.PRECISION -> SeriesSpec.precision(ruleset.precisionWindowMs)
            SeriesKind.DUEL -> SeriesSpec.duel()
            SeriesKind.DRY_FIRE, SeriesKind.CUSTOM ->
                throw IllegalArgumentException("Use TrainingScope.DryFire / TrainingScope.Custom for $kind")
        }
        val kindBelongsToEvent = when (event) {
            IssfEvent.RFPM -> kind in setOf(SeriesKind.RFPM_8, SeriesKind.RFPM_6, SeriesKind.RFPM_4)
            IssfEvent.STP -> kind in setOf(SeriesKind.STP_150, SeriesKind.STP_20, SeriesKind.STP_10)
            IssfEvent.CFP, IssfEvent.SP -> kind in setOf(SeriesKind.PRECISION, SeriesKind.DUEL)
            IssfEvent.DRY_FIRE -> false
        }
        require(kindBelongsToEvent) { "Series kind $kind does not belong to event $event" }
        return List(reps) { spec }
    }

    private fun rfpmStage(): List<SeriesSpec> = IssfRules.RFPM_STAGE_ORDER.map { SeriesSpec.rfpm(it) }

    private fun stpStage(windowMs: Long): List<SeriesSpec> =
        List(IssfRules.STP_SERIES_PER_STAGE) { SeriesSpec.stp(windowMs) }

    private fun precisionStage(ruleset: IssfRuleset): List<SeriesSpec> =
        List(IssfRules.PRECISION_SERIES_PER_STAGE) { SeriesSpec.precision(ruleset.precisionWindowMs) }

    private fun duelStage(): List<SeriesSpec> =
        List(IssfRules.DUEL_SERIES_PER_STAGE) { SeriesSpec.duel() }
}
