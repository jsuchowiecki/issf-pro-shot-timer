package com.proshottimer.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.proshottimer.R
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.TrainingScope
import java.text.DecimalFormat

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
        SeriesKind.PRECISION -> R.string.kind_precision
        SeriesKind.DUEL -> R.string.kind_duel
        SeriesKind.DRY_FIRE -> R.string.kind_dry
        SeriesKind.CUSTOM -> R.string.kind_custom
    },
)

@Composable
fun eventTitle(event: IssfEvent): String = stringResource(
    when (event) {
        IssfEvent.RFPM -> R.string.event_rfpm
        IssfEvent.STP -> R.string.event_stp
        IssfEvent.CFP -> R.string.event_cfp
        IssfEvent.SP -> R.string.event_sp
        IssfEvent.DRY_FIRE -> R.string.event_dry_fire
    },
)

/** What the drill is, without the event: "6 s × 5". Short enough for the biggest type. */
@Composable
fun drillTitle(param: ScopeParam): String = when (val s = param.scope) {
    is TrainingScope.FullMatch -> stringResource(R.string.label_match)
    is TrainingScope.SingleStage -> stringResource(R.string.label_stage)
    is TrainingScope.Custom -> drill(windowLabel(s.windowMs), s.reps)
    is TrainingScope.DryFire -> drill(windowLabel(s.windowMs), s.reps)
    is TrainingScope.IsolatedSeries -> drill(
        when (s.kind) {
            SeriesKind.RFPM_8 -> windowLabel(8_000)
            SeriesKind.RFPM_6 -> windowLabel(6_000)
            SeriesKind.RFPM_4 -> windowLabel(4_000)
            SeriesKind.STP_150 -> windowLabel(150_000)
            SeriesKind.STP_20 -> windowLabel(20_000)
            SeriesKind.STP_10 -> windowLabel(10_000)
            else -> seriesKindLabel(s.kind)
        },
        s.reps,
    )
}

/** Human-readable scope description for program blocks. */
@Composable
fun scopeLabel(param: ScopeParam): String =
    (if (param.event == IssfEvent.DRY_FIRE) stringResource(R.string.kind_dry) else param.event.name) + " · " + drillTitle(param)

@Composable
private fun drill(what: String, reps: Int) = "$what " + stringResource(R.string.label_reps, reps)

/** "6 s", "5.5 s": no decimals that say nothing. */
@Composable
fun windowLabel(ms: Long): String = stringResource(R.string.label_seconds, DecimalFormat("0.##").format(ms / 1000.0))

/** 1.234 s style, always ms precision - these are the numbers shooters compare. */
fun formatSeconds(ms: Long): String = "%.3f s".format(ms / 1000.0)

/** The same without the unit, for columns of numbers that all have it. */
fun formatThousandths(ms: Long): String = "%.3f".format(ms / 1000.0)
