package com.proshottimer.ui.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.proshottimer.R
import com.proshottimer.data.repo.CorrectedShot
import com.proshottimer.domain.analysis.ShotPlacement
import com.proshottimer.domain.analysis.Verdict
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.ShotSource
import com.proshottimer.service.PendingSeries
import com.proshottimer.service.TrainingSessionManager
import com.proshottimer.ui.common.ButtonRow
import com.proshottimer.ui.common.ConfirmDialog
import com.proshottimer.ui.common.Figure
import com.proshottimer.ui.common.Notice
import com.proshottimer.ui.common.PrimaryButton
import com.proshottimer.ui.common.SecondaryButton
import com.proshottimer.ui.common.formatSeconds
import com.proshottimer.ui.common.formatThousandths
import com.proshottimer.ui.common.seriesLabel
import com.proshottimer.ui.theme.Ink
import com.proshottimer.ui.theme.Space
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong

/**
 * Post-series screen: the verdict, the numbers behind it, and the shots, each of
 * which can be corrected. Detected shots are editable, never authoritative:
 * everything shown recomputes from the edited set, and Save persists the
 * corrected data that all statistics derive from.
 *
 * Everything a correction needs sits in the lower part of the screen, where the
 * thumb of the hand that holds the phone reaches it.
 */
@Composable
fun ReviewSheet(
    pending: PendingSeries,
    manager: TrainingSessionManager,
    onClosed: () -> Unit,
) {
    val draft = viewModel<ReviewDraftHolder>().of(pending)
    val scope = rememberCoroutineScope()

    // Undo history of shot sets. Deleting a real shot by accident is easy with
    // gloves on, and recompute() is pure, so snapshots make every edit reversible.
    val undoStack = draft.undoStack

    fun pushUndo() {
        undoStack.add(draft.current.corrected to draft.current.uncertain)
        if (undoStack.size > MAX_UNDO) undoStack.removeAt(0)
    }

    fun edit(shots: List<CorrectedShot>) {
        draft.current = manager.recompute(draft.current, shots)
        if (draft.selected >= shots.size) draft.selected = shots.size - 1
    }

    /** Moves a shot, keeping it selected even if it passes its neighbour, and returns its new number. */
    fun move(index: Int, toMs: Long): Int {
        val moved = draft.current.corrected[index].copy(offsetMs = toMs, source = ShotSource.ADJUSTED)
        val others = draft.current.corrected.filterIndexed { i, _ -> i != index }
        val at = others.count { it.offsetMs <= toMs }
        edit(others.take(at) + moved + others.drop(at))
        draft.selected = at
        return at
    }

    /** Answers the question about uncertain sounds: the shooter's own shots, or somebody else's. */
    fun settle(sounds: List<CorrectedShot>, mine: Boolean) {
        pushUndo()
        draft.selected = -1
        draft.current = draft.current.copy(uncertain = draft.current.uncertain - sounds.toSet())
        if (mine) edit(draft.current.corrected + sounds)
    }

    fun add() {
        // Never on top of an existing shot, and selected, so it can be moved at once.
        val zero = draft.current.windows.first().openAtMs
        val offset = ShotPlacement.nextAddedShotMs(draft.current.windows, draft.current.corrected.map { it.offsetMs + zero }) - zero
        pushUndo()
        edit(draft.current.corrected + CorrectedShot(offset, ShotSource.ADDED, isLate = false))
        draft.selected = draft.current.corrected.indexOfFirst { it.offsetMs == offset }
    }

    fun undo() {
        val (shots, uncertain) = undoStack.removeAt(undoStack.lastIndex)
        draft.selected = -1
        draft.current = draft.current.copy(uncertain = uncertain)
        edit(shots)
    }

    val verdict = verdictText(
        draft.current.feedback.verdict,
        // Shots added by hand were not detected, so the sentence must not say so.
        detected = draft.current.micWasAvailable && draft.current.corrected.none { it.source == ShotSource.ADDED },
    )

    val summary = @Composable {
        Summary(draft.current, verdict)
        ShotTimeline(
            pending = draft.current,
            selected = draft.selected,
            onSelect = { draft.selected = it },
            // One snapshot per drag gesture, not per pointer delta.
            onMoveStart = ::pushUndo,
            onMove = ::move,
            modifier = Modifier.padding(horizontal = Space.l, vertical = Space.s),
        )
    }
    val shots = @Composable {
        ShotList(
            pending = draft.current,
            selected = draft.selected,
            onSelect = { draft.selected = if (it == draft.selected) -1 else it },
            onNudge = { index, byMs ->
                pushUndo()
                move(index, draft.current.corrected[index].offsetMs + byMs)
            },
            onDelete = { index ->
                pushUndo()
                draft.selected = -1
                edit(draft.current.corrected.filterIndexed { i, _ -> i != index })
            },
            onSettle = ::settle,
        )
        // Only meaningful when the microphone actually listened.
        if (draft.current.micWasAvailable) {
            Text(
                stringResource(R.string.review_detection_limits),
                style = MaterialTheme.typography.bodySmall,
                color = Ink.Dim,
                modifier = Modifier.padding(horizontal = Space.l, vertical = Space.m),
            )
        }
    }

    var confirmDiscard by rememberSaveable(pending.seriesIndex) { mutableStateOf(false) }

    fun discard() {
        if (draft.closing) return
        draft.closing = true
        manager.closeReview()
        onClosed()
    }

    fun save() {
        if (draft.closing) return
        draft.closing = true
        // Undispatched: a screen recreated before the first step would leave Save switched off and nothing saved.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // To the end, even if the screen is recreated meanwhile: half a save would be saved again.
            withContext(NonCancellable) { manager.saveReviewed(draft.current, verdict) }
            onClosed()
        }
    }

    if (confirmDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.discard_confirm_title),
            text = stringResource(R.string.discard_confirm_text),
            confirm = stringResource(R.string.review_discard),
            dismiss = stringResource(R.string.discard_confirm_keep),
            onConfirm = {
                confirmDiscard = false
                discard()
            },
            onDismiss = { confirmDiscard = false },
        )
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.safeDrawingPadding()) {
            val wide = maxWidth > maxHeight
            // The actions stay below the scrolling content, so a long series can't push them off the screen.
            Column {
                if (wide) {
                    Row(Modifier.weight(1f)) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { summary() }
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { shots() }
                    }
                } else {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        summary()
                        shots()
                    }
                }
                val edits = @Composable { m: Modifier ->
                    ButtonRow(m) {
                        SecondaryButton(stringResource(R.string.review_add_shot), ::add)
                        SecondaryButton(
                            stringResource(R.string.review_undo), ::undo,
                            enabled = undoStack.isNotEmpty(),
                        )
                        SecondaryButton(
                            stringResource(R.string.review_discard),
                            // An empty series is nothing to lose.
                            { if (draft.current.corrected.isEmpty() && draft.current.uncertain.isEmpty()) discard() else confirmDiscard = true },
                            enabled = !draft.closing,
                        )
                    }
                }
                val save = @Composable { m: Modifier ->
                    PrimaryButton(stringResource(R.string.review_save), ::save, m, enabled = !draft.closing, minHeight = if (wide) Space.touch else 72.dp)
                }
                if (wide) {
                    Row(
                        Modifier.padding(horizontal = Space.l, vertical = Space.s),
                        horizontalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        edits(Modifier.weight(3f))
                        save(Modifier.weight(2f))
                    }
                } else {
                    Column(
                        Modifier.padding(horizontal = Space.l, vertical = Space.m),
                        verticalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        edits(Modifier.fillMaxWidth())
                        save(Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

/** The verdict first, then anything that makes it doubtful, then the numbers. */
@Composable
private fun Summary(pending: PendingSeries, verdict: String) {
    Column(
        Modifier.padding(start = Space.l, end = Space.l, top = Space.l, bottom = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Column {
            Text(
                stringResource(R.string.review_title, pending.seriesIndex + 1) + ", " + seriesLabel(pending.spec.kind, pending.spec.windowMs),
                style = MaterialTheme.typography.bodyMedium,
                color = Ink.Dim,
            )
            Text(
                verdict,
                style = if (verdict.length > LONG_VERDICT) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.displaySmall,
                modifier = Modifier.semantics {
                    heading()
                    // Read out again whenever a correction changes it.
                    liveRegion = LiveRegionMode.Polite
                },
            )
        }
        if (!pending.micWasAvailable) Notice(stringResource(R.string.review_no_mic))
        if (pending.audioLostMs > 0) Notice(stringResource(R.string.review_audio_lost, formatSeconds(pending.audioLostMs)))
        Figures(pending)
    }
}

/** The numbers that matter for this kind of series. What can't be measured is left out, never made up. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Figures(pending: PendingSeries) {
    val a = pending.feedback.analysis
    // Measured from the last shot in time, so with a late one it would claim time that was not there.
    val margin = R.string.metric_margin to a.timeMarginMs.takeIf { a.lateCount == 0 }
    val figures = when (pending.spec.kind) {
        SeriesKind.DUEL -> listOf(
            R.string.metric_avg_reaction to a.perExposure.mapNotNull { it.reactionMs }.ifEmpty { null }?.average()?.roundToLong(),
            R.string.metric_reaction_spread to pending.feedback.duelReactionSpreadMs,
        )
        SeriesKind.DRY_FIRE -> listOf(R.string.metric_reaction to a.firstShotReactionMs)
        SeriesKind.STP_150, SeriesKind.PRECISION -> listOf(
            R.string.metric_reaction to a.firstShotReactionMs,
            R.string.metric_time_used to a.totalTimeUsedMs,
            margin,
        )
        else -> listOf(
            R.string.metric_reaction to a.firstShotReactionMs,
            R.string.metric_avg_split to a.splits.takeIf { a.isComplete && it.isNotEmpty() }?.average()?.roundToLong(),
            R.string.metric_split_sd to a.splitStdDevMs?.roundToLong(),
            margin,
        )
    }.filter { it.second != null }
    FlowRow(
        // One row at normal text size, so that the whole series fits under it.
        maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.15f) 2 else 4,
        horizontalArrangement = Arrangement.spacedBy(Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        figures.forEach { (label, ms) -> Figure(formatThousandths(ms!!), stringResource(label), Modifier.weight(1f)) }
    }
}

@Composable
fun verdictText(verdict: Verdict, detected: Boolean = true): String = when (verdict) {
    is Verdict.CleanNoRhythm -> stringResource(
        if (verdict.shots == 1) R.string.verdict_clean_single else R.string.verdict_clean,
    )
    is Verdict.CleanConsistent -> stringResource(R.string.verdict_clean_consistent)
    is Verdict.CleanButUneven -> stringResource(R.string.verdict_clean_uneven, formatSeconds(verdict.splitStdDevMs.roundToLong()))
    is Verdict.LateShot -> stringResource(
        if (verdict.withinEstTolerance) R.string.verdict_late_est else R.string.verdict_late,
        verdict.shotNumber,
        formatSeconds(verdict.lateByMs),
    )
    is Verdict.CleanSlowFire -> stringResource(
        R.string.verdict_clean_slow_fire,
        verdict.totalTimeUsedMs?.let { formatSeconds(it) } ?: "-",
    )
    is Verdict.EarlyShot -> stringResource(R.string.verdict_early, verdict.shotNumber, formatSeconds(verdict.earlyByMs))
    // Without the microphone every shot was entered by hand: "recorded", not "detected".
    is Verdict.Shortfall -> stringResource(
        if (detected) R.string.verdict_shortfall else R.string.verdict_shortfall_manual,
        verdict.detected,
        verdict.expected,
    )
    is Verdict.Surplus -> stringResource(
        if (detected) R.string.verdict_surplus else R.string.verdict_surplus_manual,
        verdict.detected,
        verdict.expected,
    )
    is Verdict.DryFireMultipleOnsets -> stringResource(R.string.verdict_dry_multi, verdict.detected)
    is Verdict.NoShotDetected -> stringResource(
        if (detected) R.string.verdict_no_shot else R.string.verdict_no_shot_manual,
    )
    is Verdict.DuelMissedExposures -> stringResource(R.string.verdict_duel_missed, verdict.missed, verdict.outOf)
    is Verdict.DuelClean -> stringResource(R.string.verdict_duel_clean, formatSeconds(verdict.reactionSpreadMs))
}

/** Verdicts longer than this get the smaller of the two title sizes. */
private const val LONG_VERDICT = 34

/** Deep enough to walk back a correction session, shallow enough to stay honest. */
private const val MAX_UNDO = 20
