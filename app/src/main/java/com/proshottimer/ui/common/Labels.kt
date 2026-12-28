package com.proshottimer.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.proshottimer.R
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.StageType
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

/** The kind with its time, also for the kinds whose name does not say it: "Custom 5.5 s". */
@Composable
fun seriesLabel(kind: SeriesKind, windowMs: Long): String = when (kind) {
    SeriesKind.CUSTOM, SeriesKind.DRY_FIRE, SeriesKind.PRECISION -> seriesKindLabel(kind) + " " + windowLabel(windowMs)
    else -> seriesKindLabel(kind)
}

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
    is TrainingScope.SingleStage -> when (s.stage) {
        StageType.RFPM_STAGE -> stringResource(R.string.label_stage_rfpm)
        StageType.STP_STAGE_150 -> stringResource(R.string.label_stage, windowLabel(150_000))
        StageType.STP_STAGE_20 -> stringResource(R.string.label_stage, windowLabel(20_000))
        StageType.STP_STAGE_10 -> stringResource(R.string.label_stage, windowLabel(10_000))
        StageType.PRECISION_STAGE -> stringResource(R.string.label_stage_precision)
        StageType.DUEL_STAGE -> stringResource(R.string.label_stage_duel)
    }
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
fun scopeLabel(param: ScopeParam): String = eventCode(param.event) + " · " + drillTitle(param)

/** What a program consists of. An event is named once for all the blocks in a row that share it. */
@Composable
fun programSummary(blocks: List<ScopeParam>): String {
    val parts = blocks.mapIndexed { i, block ->
        if (i > 0 && blocks[i - 1].event == block.event) drillTitle(block) else scopeLabel(block)
    }
    return parts.joinToString(", ")
}

@Composable
private fun eventCode(event: IssfEvent): String =
    if (event == IssfEvent.DRY_FIRE) stringResource(R.string.kind_dry) else event.name

@Composable
private fun drill(what: String, reps: Int) = "$what\u00A0" + stringResource(R.string.label_reps, reps)

/** "6 s", "5.5 s": no decimals that say nothing. */
@Composable
fun windowLabel(ms: Long): String = stringResource(R.string.label_seconds, DecimalFormat("0.##").format(ms / 1000.0))

/** 1.234 s style, always ms precision - these are the numbers shooters compare. */
fun formatSeconds(ms: Long): String = "%.3f s".format(ms / 1000.0)

/** The same without the unit, for columns of numbers that all have it. */
fun formatThousandths(ms: Long): String = "%.3f".format(ms / 1000.0)
