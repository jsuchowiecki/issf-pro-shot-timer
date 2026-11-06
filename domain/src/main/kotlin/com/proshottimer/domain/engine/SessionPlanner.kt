package com.proshottimer.domain.engine

import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.IssfRules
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

    fun plan(event: IssfEvent, scope: TrainingScope, sighting: Boolean = false): List<SeriesSpec> {
        val core = when (scope) {
            is TrainingScope.FullMatch -> fullMatch(event)
            is TrainingScope.SingleStage -> stage(event, scope.stage)
            is TrainingScope.IsolatedSeries -> isolated(event, scope.kind, scope.reps)
            is TrainingScope.Custom -> List(scope.reps) { SeriesSpec.custom(scope.windowMs, scope.expectedShots) }
            is TrainingScope.DryFire -> {
                require(event == IssfEvent.DRY_FIRE) { "DryFire scope requires the DRY_FIRE event" }
                List(scope.reps) { SeriesSpec.dryFire(scope.windowMs) }
            }
        }
        // Optional sighting series: one series of the first type in the plan, fired before it.
        return if (sighting && core.isNotEmpty()) listOf(core.first()) + core else core
    }

    private fun fullMatch(event: IssfEvent): List<SeriesSpec> = when (event) {
        IssfEvent.RFPM -> List(IssfRules.RFPM_STAGES_PER_MATCH) { rfpmStage() }.flatten()
        IssfEvent.STP ->
            stpStage(IssfRules.STP_WINDOW_150_MS) +
                stpStage(IssfRules.STP_WINDOW_20_MS) +
                stpStage(IssfRules.STP_WINDOW_10_MS)
        IssfEvent.CFP, IssfEvent.SP -> precisionStage() + duelStage()
        IssfEvent.DRY_FIRE -> throw IllegalArgumentException("Dry-fire has no match; use TrainingScope.DryFire")
    }

    private fun stage(event: IssfEvent, stage: StageType): List<SeriesSpec> {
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
            StageType.PRECISION_STAGE -> precisionStage()
            StageType.DUEL_STAGE -> duelStage()
        }
    }

    private fun isolated(event: IssfEvent, kind: SeriesKind, reps: Int): List<SeriesSpec> {
        require(reps > 0) { "Rep count must be positive, was $reps" }
        val spec = when (kind) {
            SeriesKind.RFPM_8 -> SeriesSpec.rfpm(IssfRules.RFPM_WINDOW_8_MS)
            SeriesKind.RFPM_6 -> SeriesSpec.rfpm(IssfRules.RFPM_WINDOW_6_MS)
            SeriesKind.RFPM_4 -> SeriesSpec.rfpm(IssfRules.RFPM_WINDOW_4_MS)
            SeriesKind.STP_150 -> SeriesSpec.stp(IssfRules.STP_WINDOW_150_MS)
            SeriesKind.STP_20 -> SeriesSpec.stp(IssfRules.STP_WINDOW_20_MS)
            SeriesKind.STP_10 -> SeriesSpec.stp(IssfRules.STP_WINDOW_10_MS)
            SeriesKind.PRECISION_300 -> SeriesSpec.precision()
            SeriesKind.DUEL -> SeriesSpec.duel()
            SeriesKind.DRY_FIRE, SeriesKind.CUSTOM ->
                throw IllegalArgumentException("Use TrainingScope.DryFire / TrainingScope.Custom for $kind")
        }
        val kindBelongsToEvent = when (event) {
            IssfEvent.RFPM -> kind in setOf(SeriesKind.RFPM_8, SeriesKind.RFPM_6, SeriesKind.RFPM_4)
            IssfEvent.STP -> kind in setOf(SeriesKind.STP_150, SeriesKind.STP_20, SeriesKind.STP_10)
            IssfEvent.CFP, IssfEvent.SP -> kind in setOf(SeriesKind.PRECISION_300, SeriesKind.DUEL)
            IssfEvent.DRY_FIRE -> false
        }
        require(kindBelongsToEvent) { "Series kind $kind does not belong to event $event" }
        return List(reps) { spec }
    }

    private fun rfpmStage(): List<SeriesSpec> = IssfRules.RFPM_STAGE_ORDER.map { SeriesSpec.rfpm(it) }

    private fun stpStage(windowMs: Long): List<SeriesSpec> =
        List(IssfRules.STP_SERIES_PER_STAGE) { SeriesSpec.stp(windowMs) }

    private fun precisionStage(): List<SeriesSpec> =
        List(IssfRules.PRECISION_SERIES_PER_STAGE) { SeriesSpec.precision() }

    private fun duelStage(): List<SeriesSpec> =
        List(IssfRules.DUEL_SERIES_PER_STAGE) { SeriesSpec.duel() }
}
