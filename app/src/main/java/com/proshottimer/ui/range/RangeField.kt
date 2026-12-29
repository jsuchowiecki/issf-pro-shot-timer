package com.proshottimer.ui.range

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.proshottimer.R
import com.proshottimer.service.RangePhase
import com.proshottimer.service.RangeState
import com.proshottimer.ui.common.FitText
import com.proshottimer.ui.common.Notice
import com.proshottimer.ui.common.PrimaryButton
import com.proshottimer.ui.common.SecondaryButton
import com.proshottimer.ui.common.seriesLabel
import com.proshottimer.ui.theme.LocalRangePalette
import com.proshottimer.ui.theme.Space
import kotlinx.coroutines.launch

/**
 * What the shooter sees past the front sight. Fire is one unbroken bright field;
 * a closed target is a darker field in a thick black frame. The two differ in
 * colour, brightness, outline, shape and word, so any one of them is enough.
 * Nothing moves while a window is open except the countdown.
 */
@Composable
internal fun RangeField(
    state: RangeState,
    warnings: List<String>,
    /** The open window is long enough that ending it early makes sense. */
    canAdvanceWindow: Boolean,
    onBegin: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onAdvance: () -> Unit,
    /** Stop outside a series: asks first. */
    onAskStop: () -> Unit,
    /** Stop inside a series: the one-second hold was the question. */
    onStop: () -> Unit,
) {
    val palette = LocalRangePalette.current
    val phase = state.phase
    val open = phase == RangePhase.OPEN
    val closed = phase == RangePhase.READY || phase == RangePhase.TAIL
    val field = when {
        open -> palette.open
        closed -> palette.closed
        else -> palette.neutral
    }

    CompositionLocalProvider(LocalContentColor provides if (open) palette.onOpen else palette.onCue) {
        BoxWithConstraints(Modifier.fillMaxSize().background(field).testTag("range_field")) {
            // The review covers this phase. It closes a few frames before the rest begins, and
            // "REVIEW 0.0" would flash up in between.
            if (phase == RangePhase.REVIEW) return@BoxWithConstraints
            val wide = maxWidth > maxHeight
            val frame = if (wide) 16.dp else 24.dp
            // The field and its frame run under the system bars; only the content keeps clear of them.
            if (closed) Box(Modifier.fillMaxSize().border(frame, Color.Black).testTag("range_frame"))
            Column(
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = frame + Space.m, vertical = if (wide) frame + Space.xs else frame + Space.s),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                Progress(state, oneLine = wide)
                warnings.forEach { Notice(it) }
                if (wide) {
                    Row(
                        Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Space.l),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            Modifier.weight(1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) { Word(state, 110.dp) }
                        if (phase != RangePhase.ARMED) Countdown(state, Modifier.weight(1f).fillMaxHeight())
                    }
                } else {
                    Column(
                        Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(Space.m, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Word(state, 128.dp)
                        // Nothing is counting while armed; a frozen number would read as a stalled timer.
                        if (phase != RangePhase.ARMED) Countdown(state, Modifier.weight(1f, fill = false).fillMaxWidth())
                    }
                }
                Controls(state, wide, canAdvanceWindow, onBegin, onPause, onResume, onAdvance, onAskStop, onStop)
            }
        }
    }
}

/** Which series of how many, and which exposure of a duel. */
@Composable
private fun Progress(state: RangeState, oneLine: Boolean) {
    val waiting = state.phase == RangePhase.LOAD || state.phase == RangePhase.REST
    val lines = buildList {
        add(
            stringResource(
                if (state.phase == RangePhase.REST) R.string.range_next else R.string.range_progress,
                state.seriesIndex + 1, state.seriesCount,
            ),
        )
        // While there is time to read. A live field stays as empty as it can be.
        if (waiting && state.kind != null) add(seriesLabel(state.kind, state.windowMs))
        if (state.sighting) add(stringResource(R.string.range_sighting))
        if (state.exposureCount > 1 && !waiting && state.phase != RangePhase.ARMED) {
            add(stringResource(R.string.range_exposure, state.exposureIndex + 1, state.exposureCount))
        }
    }
    val style = MaterialTheme.typography.titleLarge
    if (oneLine) Text(lines.joinToString("   "), style = style) else lines.forEach { Text(it, style = style) }
}

/** The shape and the word that carry the state without colour. */
@Composable
private fun ColumnScope.Word(state: RangeState, maxHeight: Dp) {
    val phase = state.phase
    val triangle = phase == RangePhase.OPEN
    val square = phase == RangePhase.READY || phase == RangePhase.TAIL
    val ink = LocalContentColor.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(Space.m, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (triangle || square) {
            Canvas(Modifier.size(if (triangle) maxHeight * 0.6f else 48.dp).testTag("range_glyph")) {
                if (triangle) {
                    drawPath(
                        Path().apply {
                            lineTo(size.width, size.height / 2)
                            lineTo(0f, size.height)
                            close()
                        },
                        ink,
                    )
                } else {
                    drawRect(ink)
                }
            }
        }
        FitText(
            phaseLabel(phase, state.exposureIndex),
            style = MaterialTheme.typography.displayLarge,
            maxHeight = maxHeight,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
    if (phase == RangePhase.READY && state.readyPosition) {
        Text(stringResource(R.string.range_ready_45), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    }
    // In a stage or a program the time limit changes from one series to the next.
    if (phase == RangePhase.ARMED && state.kind != null) {
        FitText(
            seriesLabel(state.kind, state.windowMs),
            style = MaterialTheme.typography.displayMedium,
            maxHeight = 72.dp,
            modifier = Modifier.fillMaxWidth().testTag("range_drill"),
        )
    }
}

@Composable
private fun Countdown(state: RangeState, modifier: Modifier) {
    val text = formatCountdown(state.phaseRemainingMs)
    FitText(
        text,
        style = MaterialTheme.typography.displayLarge,
        maxHeight = 340.dp,
        // As wide as the widest number of this length: the size changes only when a digit drops off.
        template = text.map { if (it.isDigit()) '0' else it }.joinToString(""),
        modifier = modifier.testTag("range_countdown"),
    )
}

/** Big and one-handed. While a series is live every control needs a one-second hold. */
@Composable
private fun Controls(
    state: RangeState,
    wide: Boolean,
    canAdvanceWindow: Boolean,
    onBegin: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onAdvance: () -> Unit,
    onAskStop: () -> Unit,
    onStop: () -> Unit,
) {
    val phase = state.phase
    // The labels of a live series take two lines in Polish.
    val live = phase == RangePhase.READY || phase == RangePhase.OPEN || phase == RangePhase.TAIL
    val height = if (!wide) 84.dp else if (live) 72.dp else 64.dp
    when (phase) {
        // One unmissable target for a gloved hand, with Stop in reach but clearly second.
        RangePhase.ARMED -> {
            val begin = @Composable { m: Modifier ->
                PrimaryButton(
                    stringResource(R.string.range_begin_series), onBegin, m.testTag("range_begin"),
                    minHeight = if (wide) 72.dp else 132.dp,
                    style = MaterialTheme.typography.displaySmall,
                )
            }
            val stop = @Composable { m: Modifier ->
                SecondaryButton(stringResource(R.string.range_stop), onAskStop, m, minHeight = if (wide) 72.dp else 60.dp)
            }
            if (wide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                    stop(Modifier.weight(1f))
                    begin(Modifier.weight(2f))
                }
            } else {
                begin(Modifier.fillMaxWidth())
                stop(Modifier.fillMaxWidth())
            }
        }
        // The shooter holds a loaded pistol and looks at the target. A brushed thumb or
        // sleeve must never close a window or pause it. Advance is offered only in long
        // windows (STP 150 s, precision), where finishing early is a real use.
        RangePhase.READY, RangePhase.OPEN, RangePhase.TAIL -> {
            val ink = LocalContentColor.current
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                HoldButton(
                    stringResource(R.string.range_hold_pause), ink, "hold_pause", onPause,
                    Modifier.weight(1f).height(height),
                )
                if (phase == RangePhase.OPEN && canAdvanceWindow) {
                    HoldButton(
                        stringResource(R.string.range_hold_advance), ink, "hold_advance", onAdvance,
                        Modifier.weight(1f).height(height),
                    )
                }
                HoldButton(
                    stringResource(R.string.range_hold_stop), ink, "hold_stop", onStop,
                    Modifier.weight(1f).height(height),
                )
            }
        }
        else -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            val paused = phase == RangePhase.PAUSED
            SecondaryButton(
                stringResource(if (paused) R.string.range_resume else R.string.range_pause),
                if (paused) onResume else onPause,
                Modifier.weight(1f), minHeight = height,
            )
            // Outside a series Advance only skips the load phase or a rest, and there is nothing to skip while time stands still.
            if (!paused) SecondaryButton(stringResource(R.string.range_advance), onAdvance, Modifier.weight(1f), minHeight = height)
            SecondaryButton(stringResource(R.string.range_stop), onAskStop, Modifier.weight(1f), minHeight = height)
        }
    }
}

/** How long a live-series control must be held. */
private const val HOLD_MS = 1_000

/**
 * A control that acts only after a continuous [HOLD_MS] press, with a fill that
 * shows the progress. Lifting early, or the gesture being cancelled (palm
 * rejection, a second finger, sliding off), does nothing.
 */
@Composable
private fun HoldButton(
    label: String,
    color: Color,
    tag: String,
    onHeld: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val currentOnHeld by rememberUpdatedState(onHeld)
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .border(3.dp, color, shape)
            .drawBehind {
                drawRect(color.copy(alpha = 0.35f), size = Size(size.width * progress.value, size.height))
            }
            .testTag(tag)
            .semantics {
                role = Role.Button
                // Screen readers cannot hold; their long-press action acts directly.
                onLongClick(label) { currentOnHeld(); true }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val hold = scope.launch {
                        progress.snapTo(0f)
                        progress.animateTo(1f, tween(HOLD_MS, easing = LinearEasing))
                        currentOnHeld()
                    }
                    waitForUpOrCancellation()
                    hold.cancel()
                    scope.launch { progress.snapTo(0f) }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Shrinks to fit rather than breaking a word: the button's size is fixed by the hand, not the text.
        Column(Modifier.padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            label.lines().forEach {
                FitText(it, MaterialTheme.typography.titleLarge, maxHeight = 24.dp, color = color)
            }
        }
    }
}

/** READY before the first exposure is the ISSF "ATTENTION"; later duel exposures say READY. */
@Composable
private fun phaseLabel(phase: RangePhase, exposure: Int): String = stringResource(
    when (phase) {
        RangePhase.ARMED -> R.string.phase_armed
        RangePhase.LOAD -> R.string.phase_load
        RangePhase.READY -> if (exposure == 0) R.string.phase_attention else R.string.phase_ready
        RangePhase.OPEN -> R.string.phase_fire
        RangePhase.TAIL -> R.string.phase_closed
        RangePhase.REST -> R.string.phase_rest
        RangePhase.REVIEW -> R.string.phase_review
        RangePhase.PAUSED -> R.string.phase_paused
        RangePhase.DONE -> R.string.phase_done
        RangePhase.ABORTED -> R.string.phase_aborted
        RangePhase.IDLE -> R.string.phase_wait
    },
)

/** m:ss for long phases, s.t below one minute - always one glance. */
private fun formatCountdown(ms: Long): String {
    val totalSeconds = ms / 1000
    return if (totalSeconds >= 60) {
        "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
    } else {
        "%d.%d".format(totalSeconds, (ms % 1000) / 100)
    }
}
