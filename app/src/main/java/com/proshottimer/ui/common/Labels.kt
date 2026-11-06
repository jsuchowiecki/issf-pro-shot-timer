package com.proshottimer.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.proshottimer.R
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.TrainingScope

/** Localized series-kind label. Raw enum names never reach the user. */
@Composable
fun seriesKindLabel(kind: SeriesKind): String = stringResource(
    when (kind) {
        SeriesKind.RFPM_8 -> R.string.kind_rfpm_8
        SeriesKind.RFPM_6 -> R.string.kind_rfpm_6
        SeriesKind.RFPM_4 -> R.string.kind_rfpm_4
        SeriesKind.STP_150 -> R.string.kind_stp_150
        SeriesKind.STP_20 -> R.string.kind_stp_20
        SeriesKind.STP_10 -> R.string.kind_stp_10
        SeriesKind.PRECISION_300 -> R.string.kind_precision
        SeriesKind.DUEL -> R.string.kind_duel
        SeriesKind.DRY_FIRE -> R.string.kind_dry
        SeriesKind.CUSTOM -> R.string.kind_custom
    },
)

/** Human-readable scope description for program blocks and history rows. */
@Composable
fun scopeLabel(param: ScopeParam): String = when (val s = param.scope) {
    is TrainingScope.FullMatch ->
        "${param.event.name} · ${stringResource(R.string.label_match)}"
    is TrainingScope.SingleStage ->
        "${param.event.name} · ${stringResource(R.string.label_stage)}"
    is TrainingScope.IsolatedSeries ->
        seriesKindLabel(s.kind) + " " + stringResource(R.string.label_reps, s.reps)
    is TrainingScope.Custom ->
        stringResource(R.string.kind_custom) + " %.1f s ".format(s.windowMs / 1000.0) +
            stringResource(R.string.label_reps, s.reps)
    is TrainingScope.DryFire ->
        stringResource(R.string.label_dry_window, s.windowMs / 1000.0) + " " +
            stringResource(R.string.label_reps, s.reps)
}
