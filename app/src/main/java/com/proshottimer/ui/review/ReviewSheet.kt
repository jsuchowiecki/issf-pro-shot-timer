package com.proshottimer.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.proshottimer.R
import com.proshottimer.data.repo.CorrectedShot
import com.proshottimer.domain.analysis.ShotPlacement
import com.proshottimer.domain.analysis.Verdict
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.ShotSource
import com.proshottimer.service.PendingSeries
import com.proshottimer.service.TrainingSessionManager
import com.proshottimer.ui.theme.LocalRangePalette
import com.proshottimer.ui.theme.RangeColors
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Post-series screen: mode-aware feedback + the mandatory manual-correction
 * timeline. Auto-detected shots are editable, never authoritative (spec 4.3):
 * everything shown recomputes live from the edited set, and Save persists the
 * corrected data that all statistics derive from.
 */
@Composable
fun ReviewSheet(
    pending: PendingSeries,
    manager: TrainingSessionManager,
    onClosed: () -> Unit,
) {
    var current by remember(pending.seriesIndex) { mutableStateOf(pending) }
    var selectedShot by remember(pending.seriesIndex) { mutableIntStateOf(-1) }
    val scope = rememberCoroutineScope()

    // Undo history of corrected-shot sets. Deleting a real shot by accident is
    // easy with gloves on, and recompute() is pure, so a stack of snapshots is
    // all that is needed to make every edit reversible.
    val undoStack = remember(pending.seriesIndex) {
        mutableStateListOf<Pair<List<CorrectedShot>, List<CorrectedShot>>>()
    }

    fun pushUndo() {
        undoStack.add(current.corrected to current.uncertain)
        if (undoStack.size > MAX_UNDO) undoStack.removeAt(0)
    }

    fun edit(shots: List<CorrectedShot>) {
        current = manager.recompute(current, shots)
        if (selectedShot >= shots.size) selectedShot = shots.size - 1
    }

    /** Answers the question about uncertain sounds: the shooter's own shots, or somebody else's. */
    fun settle(sounds: List<CorrectedShot>, mine: Boolean) {
        pushUndo()
        selectedShot = -1
        current = current.copy(uncertain = current.uncertain - sounds.toSet())
        if (mine) edit(current.corrected + sounds)
    }

    val analysis = current.feedback.analysis
    val verdictText = verdictText(current.feedback.verdict, current.micWasAvailable)

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // Save and Discard stay pinned below the scrolling content: in landscape
        // the review is taller than the screen and they would sit off the bottom.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.review_title, pending.seriesIndex + 1),
                    style = MaterialTheme.typography.headlineSmall,
                )

                // Detected-vs-expected: prominent, never blocking (spec 7).
                if (analysis.countMismatch || !pending.micWasAvailable) {
                    Surface(color = Color(0x33FFC400)) {
                        Text(
                            text = if (!pending.micWasAvailable) {
                                stringResource(R.string.review_no_mic)
                            } else {
                                stringResource(
                                    R.string.review_count_mismatch,
                                    analysis.shotCount,
                                    analysis.expectedShots,
                                )
                            },
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(12.dp).fillMaxWidth(),
                        )
                    }
                }

                if (pending.audioLostMs > 0) {
                    Surface(color = Color(0x33FFC400)) {
                        Text(
                            stringResource(R.string.review_audio_lost, formatSeconds(pending.audioLostMs)),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(12.dp).fillMaxWidth(),
                        )
                    }
                }

                Text(verdictText, style = MaterialTheme.typography.titleLarge)

                if (current.uncertain.isNotEmpty()) {
                    UncertainSounds(current.uncertain, onSettle = ::settle)
                }

                FeedbackMetrics(current)

                Text(
                    stringResource(
                        if (LocalRangePalette.current == RangeColors.ColorBlind) {
                            R.string.review_timeline_hint_color_blind
                        } else {
                            R.string.review_timeline_hint
                        },
                    ),
                    color = MaterialTheme.colorScheme.secondary,
                )
                ShotTimeline(
                    pending = current,
                    selected = selectedShot,
                    onSelect = { selectedShot = it },
                    // One snapshot per drag gesture, not per pointer delta.
                    onNudgeStart = { pushUndo() },
                    onNudge = { index, newOffset ->
                        edit(
                            current.corrected.mapIndexed { i, s ->
                                if (i == index) s.copy(offsetMs = newOffset, source = ShotSource.ADJUSTED) else s
                            },
                        )
                    },
                )

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = {
                        // Never on top of an existing shot, and selected, so it can be dragged at once.
                        val zero = current.windows.first().openAtMs
                        val offset = ShotPlacement.nextAddedShotMs(
                            current.windows,
                            current.corrected.map { it.offsetMs + zero },
                        ) - zero
                        pushUndo()
                        edit(current.corrected + CorrectedShot(offset, ShotSource.ADDED, isLate = false))
                        selectedShot = current.corrected.indexOfFirst { it.offsetMs == offset }
                    }) { Text(stringResource(R.string.review_add_shot)) }

                    OutlinedButton(
                        onClick = {
                            if (selectedShot in current.corrected.indices) {
                                pushUndo()
                                edit(current.corrected.filterIndexed { i, _ -> i != selectedShot })
                                selectedShot = -1
                            }
                        },
                        enabled = selectedShot >= 0,
                    ) { Text(stringResource(R.string.review_delete_shot)) }

                    OutlinedButton(
                        onClick = {
                            val (shots, uncertain) = undoStack.removeAt(undoStack.lastIndex)
                            current = current.copy(uncertain = uncertain)
                            edit(shots)
                        },
                        enabled = undoStack.isNotEmpty(),
                    ) { Text(stringResource(R.string.review_undo)) }
                }

                // Only meaningful when the microphone actually listened.
                if (current.micWasAvailable) {
                    Text(stringResource(R.string.review_detection_limits), style = MaterialTheme.typography.bodySmall)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        manager.closeReview()
                        onClosed()
                    },
                    modifier = Modifier.weight(1f).height(64.dp),
                ) { Text(stringResource(R.string.review_discard)) }
                Button(
                    onClick = {
                        scope.launch {
                            manager.saveReviewed(current, verdictText)
                            onClosed()
                        }
                    },
                    modifier = Modifier.weight(1f).height(64.dp),
                ) { Text(stringResource(R.string.review_save)) }
            }
        }
    }
}

/** The sounds the app would not decide on by itself, each with the two possible answers. */
@Composable
private fun UncertainSounds(sounds: List<CorrectedShot>, onSettle: (List<CorrectedShot>, Boolean) -> Unit) {
    Surface(color = Color(0x33FFC400)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.review_uncertain), style = MaterialTheme.typography.titleMedium)
            for (sound in sounds) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "? ${formatSeconds(sound.offsetMs)}",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = { onSettle(listOf(sound), true) }) {
                        Text(stringResource(R.string.review_uncertain_mine))
                    }
                    OutlinedButton(onClick = { onSettle(listOf(sound), false) }) {
                        Text(stringResource(R.string.review_uncertain_remove))
                    }
                }
            }
            if (sounds.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onSettle(sounds, true) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.review_uncertain_all_mine))
                    }
                    OutlinedButton(onClick = { onSettle(sounds, false) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.review_uncertain_remove_all))
                    }
                }
            }
        }
    }
}

/** Mode-aware metric rows (spec 11), all from the corrected analysis. */
@Composable
private fun FeedbackMetrics(pending: PendingSeries) {
    val a = pending.feedback.analysis
    val f = pending.feedback
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        a.firstShotReactionMs?.let {
            MetricRow(stringResource(R.string.metric_reaction), formatSeconds(it))
        }
        // OT (over time): every shot past its window close, with how late it was.
        // Text rather than a canvas glyph - range-readable and no TextMeasurer.
        val otShots = a.shots.withIndex().filter { it.value.isLate }
        val estOk = stringResource(R.string.metric_est_ok)
        if (otShots.isNotEmpty()) {
            MetricRow(
                stringResource(R.string.metric_ot),
                otShots.joinToString("  ") { (i, shot) ->
                    "#${i + 1} +${formatSeconds(shot.lateByMs)}" + if (shot.withinEstTolerance) " ($estOk)" else ""
                },
            )
        }
        when (pending.spec.kind) {
            SeriesKind.DUEL -> {
                a.perExposure.forEach { e ->
                    MetricRow(
                        stringResource(R.string.metric_exposure_n, e.exposure + 1),
                        e.reactionMs?.let { formatSeconds(it) } ?: stringResource(R.string.metric_miss),
                    )
                }
                f.duelReactionSpreadMs?.let {
                    MetricRow(stringResource(R.string.metric_reaction_spread), formatSeconds(it))
                }
            }
            SeriesKind.DRY_FIRE -> Unit // reaction row above is the whole story
            else -> {
                if (a.splits.isNotEmpty()) {
                    MetricRow(
                        stringResource(R.string.metric_splits),
                        a.splits.joinToString("  ") { formatSeconds(it) },
                    )
                }
                a.splitStdDevMs?.let {
                    MetricRow(stringResource(R.string.metric_split_sd), formatSeconds(it.roundToLong()))
                }
                f.fastestSplitMs?.let { fastest ->
                    MetricRow(
                        stringResource(R.string.metric_fast_slow),
                        "${formatSeconds(fastest)} / ${formatSeconds(f.slowestSplitMs ?: fastest)}",
                    )
                }
                a.timeMarginMs?.let {
                    MetricRow(stringResource(R.string.metric_margin), formatSeconds(it))
                }
                a.totalTimeUsedMs?.let {
                    MetricRow(stringResource(R.string.metric_time_used), formatSeconds(it))
                }
            }
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.secondary)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * The correction timeline: window segments in green over a red closed track,
 * shot markers as vertical lozenges. Tap selects, horizontal drag nudges.
 */
@Composable
private fun ShotTimeline(
    pending: PendingSeries,
    selected: Int,
    onSelect: (Int) -> Unit,
    onNudgeStart: () -> Unit,
    onNudge: (index: Int, newOffsetMs: Long) -> Unit,
) {
    val zero = pending.windows.first().openAtMs
    val palette = LocalRangePalette.current
    val start = -500L

    /** Late, but within the EST tolerance after its exposure's close (see AnalyzedShot). */
    fun inEstBand(shot: CorrectedShot): Boolean {
        val t = shot.offsetMs + zero
        val w = pending.windows.lastOrNull { it.openAtMs <= t } ?: return false
        if (t <= w.closeAtMs) return false
        val tolerance = pending.spec.exposures.getOrNull(w.exposure)?.estToleranceMs ?: 0L
        return t <= w.closeAtMs + tolerance
    }
    // Span covers the full extended listen tail so registered-only ghosts show.
    val end = pending.windows.last().closeAtMs - zero + 1_100L
    val span = (end - start).toFloat()

    fun msToX(ms: Long, width: Float) = (ms - start) / span * width
    fun xToMs(x: Float, width: Float) = (x / width * span + start).roundToLong()

    var dragIndex by remember { mutableIntStateOf(-1) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp)
            .background(MaterialTheme.colorScheme.surface)
            .pointerInput(pending.corrected) {
                detectTapGestures { tap ->
                    val width = size.width.toFloat()
                    val nearest = pending.corrected.withIndex()
                        .minByOrNull { abs(msToX(it.value.offsetMs, width) - tap.x) }
                    if (nearest != null && abs(msToX(nearest.value.offsetMs, width) - tap.x) < 48f) {
                        onSelect(nearest.index)
                    }
                }
            }
            .pointerInput(pending.corrected) {
                detectDragGestures(
                    onDragStart = { down ->
                        val width = size.width.toFloat()
                        val nearest = pending.corrected.withIndex()
                            .minByOrNull { abs(msToX(it.value.offsetMs, width) - down.x) }
                        dragIndex = if (nearest != null &&
                            abs(msToX(nearest.value.offsetMs, width) - down.x) < 64f
                        ) nearest.index else -1
                        if (dragIndex >= 0) {
                            onSelect(dragIndex)
                            onNudgeStart()
                        }
                    },
                    onDragEnd = { dragIndex = -1 },
                    onDrag = { change, _ ->
                        if (dragIndex >= 0) {
                            val width = size.width.toFloat()
                            onNudge(dragIndex, xToMs(change.position.x, width).coerceIn(start, end))
                        }
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val trackTop = size.height * 0.35f
            val trackHeight = size.height * 0.3f
            // Closed track
            drawRoundRect(
                color = palette.closed.copy(alpha = 0.4f),
                topLeft = Offset(0f, trackTop),
                size = Size(size.width, trackHeight),
                cornerRadius = CornerRadius(6f),
            )
            // Open windows
            pending.windows.forEach { w ->
                val x0 = msToX(w.openAtMs - zero, size.width)
                val x1 = msToX(w.closeAtMs - zero, size.width)
                drawRect(
                    color = palette.open.copy(alpha = 0.65f),
                    topLeft = Offset(x0, trackTop),
                    size = Size(x1 - x0, trackHeight),
                )
            }
            // Sounds still in question: hollow, so they do not read as shots.
            pending.uncertain.forEach { sound ->
                drawRoundRect(
                    color = Color(0xFFFFC400),
                    topLeft = Offset(msToX(sound.offsetMs, size.width) - 5f, size.height * 0.15f),
                    size = Size(10f, size.height * 0.7f),
                    cornerRadius = CornerRadius(4f),
                    style = Stroke(width = 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f))),
                )
            }
            // Shots. Early and OT (late) are both misses under ISSF rules - both red.
            pending.corrected.forEachIndexed { i, shot ->
                val x = msToX(shot.offsetMs, size.width)
                val color = when {
                    i == selected -> palette.readyAccent
                    inEstBand(shot) -> palette.estBand
                    shot.isLate || shot.offsetMs < 0 -> palette.closed
                    else -> Color.White
                }
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x - 5f, size.height * 0.15f),
                    size = Size(10f, size.height * 0.7f),
                    cornerRadius = CornerRadius(4f),
                )
            }
        }
    }
}

@Composable
fun verdictText(verdict: Verdict, micWasAvailable: Boolean = true): String = when (verdict) {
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
        if (micWasAvailable) R.string.verdict_shortfall else R.string.verdict_shortfall_manual,
        verdict.detected,
        verdict.expected,
    )
    is Verdict.Surplus -> stringResource(
        if (micWasAvailable) R.string.verdict_surplus else R.string.verdict_surplus_manual,
        verdict.detected,
        verdict.expected,
    )
    is Verdict.DryFireMultipleOnsets -> stringResource(R.string.verdict_dry_multi, verdict.detected)
    is Verdict.NoShotDetected -> stringResource(
        if (micWasAvailable) R.string.verdict_no_shot else R.string.verdict_no_shot_manual,
    )
    is Verdict.DuelMissedExposures -> stringResource(R.string.verdict_duel_missed, verdict.missed, verdict.outOf)
    is Verdict.DuelClean -> stringResource(R.string.verdict_duel_clean, formatSeconds(verdict.reactionSpreadMs))
}

/** 1.234 s style, always ms precision - these are the numbers shooters compare. */
fun formatSeconds(ms: Long): String = "%.3f s".format(ms / 1000.0)

/** Deep enough to walk back a correction session, shallow enough to stay honest. */
private const val MAX_UNDO = 20
