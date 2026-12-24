package com.proshottimer.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.proshottimer.R
import com.proshottimer.data.repo.CorrectedShot
import com.proshottimer.domain.analysis.AnalyzedShot
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.service.PendingSeries
import com.proshottimer.ui.common.SecondaryButton
import com.proshottimer.ui.common.formatThousandths
import com.proshottimer.ui.theme.Ink
import com.proshottimer.ui.theme.Space

/** How far one tap moves a shot. The timeline is for bigger moves. */
internal const val NUDGE_MS = 10L

/**
 * The series in the order it was fired: shots, sounds the app is unsure about
 * and, in a duel, exposures without a shot. Tapping a shot opens its corrections,
 * which also makes every correction possible without dragging.
 */
@Composable
internal fun ShotList(
    pending: PendingSeries,
    selected: Int,
    onSelect: (Int) -> Unit,
    onNudge: (index: Int, byMs: Long) -> Unit,
    onDelete: (Int) -> Unit,
    onSettle: (List<CorrectedShot>, mine: Boolean) -> Unit,
) {
    val analysis = pending.feedback.analysis
    val zero = pending.windows.first().openAtMs
    val duel = pending.spec.kind == SeriesKind.DUEL

    val rows = buildList<Pair<Long, @Composable () -> Unit>> {
        analysis.shots.forEachIndexed { i, shot ->
            add(shot.timeMs - zero to {
                ShotRow(
                    number = i + 1,
                    // In a duel every exposure starts its own clock.
                    ms = if (duel) shot.offsetFromOpenMs else shot.timeMs - zero,
                    shot = shot,
                    detail = when {
                        duel -> stringResource(R.string.review_exposure, shot.exposure + 1)
                        i == 0 -> null
                        else -> "+" + formatThousandths(shot.timeMs - analysis.shots[i - 1].timeMs)
                    },
                    selected = i == selected,
                    onSelect = { onSelect(i) },
                    onNudge = { onNudge(i, it) },
                    onDelete = { onDelete(i) },
                )
            })
        }
        pending.uncertain.forEach { sound ->
            add(sound.offsetMs to { UncertainRow(sound, onMine = { onSettle(listOf(sound), true) }, onRemove = { onSettle(listOf(sound), false) }) })
        }
        if (duel) {
            analysis.perExposure.filter { it.shotCount == 0 }.forEach { missed ->
                add(pending.windows[missed.exposure].openAtMs - zero to { MissedRow(missed.exposure + 1) })
            }
        }
    }.sortedBy { it.first }

    Column(Modifier.fillMaxWidth()) {
        if (pending.uncertain.isNotEmpty()) {
            Text(
                stringResource(R.string.review_uncertain),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = Space.l, vertical = Space.s),
            )
        }
        if (pending.uncertain.size > 1) {
            Row(
                Modifier.padding(horizontal = Space.l).padding(bottom = Space.s),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                SecondaryButton(
                    stringResource(R.string.review_uncertain_all_mine), { onSettle(pending.uncertain, true) }, Modifier.weight(1f),
                )
                SecondaryButton(
                    stringResource(R.string.review_uncertain_remove_all), { onSettle(pending.uncertain, false) }, Modifier.weight(1f),
                )
            }
        }
        rows.forEach { (_, row) -> row() }
    }
}

@Composable
private fun ShotRow(
    number: Int,
    ms: Long,
    shot: AnalyzedShot,
    detail: String?,
    selected: Boolean,
    onSelect: () -> Unit,
    onNudge: (Long) -> Unit,
    onDelete: () -> Unit,
) {
    val miss = when {
        shot.isLate -> stringResource(R.string.review_ot, formatThousandths(shot.lateByMs)) +
            if (shot.withinEstTolerance) ", " + stringResource(R.string.metric_est_ok) else ""
        shot.isEarly -> stringResource(R.string.review_early)
        else -> null
    }
    val color = if (miss != null) Ink.Miss else Ink.Text
    Column(Modifier.background(if (selected) Ink.Panel else Ink.Background)) {
        HorizontalDivider(color = Ink.Line)
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = stringResource(R.string.review_correct), onClick = onSelect)
                .semantics(mergeDescendants = true) { this.selected = selected }
                .testTag("shot_$number")
                .heightIn(min = Space.touch)
                .padding(horizontal = Space.l, vertical = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            val spoken = stringResource(R.string.review_shot, number)
            Text(
                "$number", style = MaterialTheme.typography.bodyLarge, color = Ink.Dim,
                modifier = Modifier.widthIn(min = 20.dp).semantics { contentDescription = spoken },
            )
            Text(formatThousandths(ms), style = MaterialTheme.typography.headlineMedium, color = color, modifier = Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                miss?.let { Text(it, style = MaterialTheme.typography.titleSmall, color = Ink.Miss) }
                detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Ink.Dim) }
            }
        }
        if (selected) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Space.l).padding(bottom = Space.s),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                val step = "%.2f".format(NUDGE_MS / 1000.0)
                val earlier = stringResource(R.string.review_earlier, step)
                val later = stringResource(R.string.review_later, step)
                SecondaryButton("\u2212$step", { onNudge(-NUDGE_MS) }, Modifier.weight(1f).semantics { contentDescription = earlier })
                SecondaryButton("+$step", { onNudge(NUDGE_MS) }, Modifier.weight(1f).semantics { contentDescription = later })
                SecondaryButton(stringResource(R.string.review_delete_shot), onDelete, Modifier.weight(1.4f))
            }
        }
    }
}

/** Dashed and amber: a question, not a shot. */
@Composable
private fun UncertainRow(sound: CorrectedShot, onMine: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Ink.CautionPanel)
            .drawBehind {
                val w = 2.dp.toPx()
                drawRect(
                    Ink.Caution, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w),
                    style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
                )
            }
            .heightIn(min = 60.dp)
            .padding(horizontal = Space.l, vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        Text("?", style = MaterialTheme.typography.titleLarge, color = Ink.Caution, modifier = Modifier.widthIn(min = 20.dp))
        Text(
            formatThousandths(sound.offsetMs), style = MaterialTheme.typography.headlineSmall, color = Ink.Caution,
            modifier = Modifier.weight(1f),
        )
        SecondaryButton(stringResource(R.string.review_uncertain_mine), onMine)
        SecondaryButton(stringResource(R.string.review_uncertain_remove), onRemove)
    }
}

@Composable
private fun MissedRow(exposure: Int) {
    HorizontalDivider(color = Ink.Line)
    Row(
        Modifier.fillMaxWidth().heightIn(min = Space.touch).padding(horizontal = Space.l, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(stringResource(R.string.metric_miss), style = MaterialTheme.typography.titleSmall, color = Ink.Miss)
        Text(stringResource(R.string.review_exposure, exposure), style = MaterialTheme.typography.bodyMedium, color = Ink.Dim)
    }
}
