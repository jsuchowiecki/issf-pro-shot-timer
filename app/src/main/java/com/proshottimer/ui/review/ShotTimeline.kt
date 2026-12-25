package com.proshottimer.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.proshottimer.R
import com.proshottimer.service.PendingSeries
import com.proshottimer.ui.theme.Ink
import com.proshottimer.ui.theme.LocalRangePalette
import kotlin.math.abs
import kotlin.math.roundToLong

/** Shots this close to a touch are the ones meant. */
private val REACH = 28.dp
private const val BEFORE_OPEN_MS = 500L

/** Past the last close, so that a late shot anywhere in the listening tail shows. */
private const val AFTER_CLOSE_MS = 1_100L

/**
 * The series to scale: open windows over closed time, one numbered marker per
 * shot. The numbers are those of the list below. Tap selects, a horizontal drag moves.
 * To a screen reader it is a picture with a summary; the list does the rest.
 */
@Composable
internal fun ShotTimeline(
    pending: PendingSeries,
    selected: Int,
    onSelect: (Int) -> Unit,
    onMoveStart: () -> Unit,
    /** Returns the shot's number after the move: it may have passed its neighbour. */
    onMove: (index: Int, toMs: Long) -> Int,
    modifier: Modifier = Modifier,
) {
    val palette = LocalRangePalette.current
    val zero = pending.windows.first().openAtMs
    val start = -BEFORE_OPEN_MS
    val end = pending.windows.last().closeAtMs - zero + AFTER_CLOSE_MS

    fun xOf(ms: Long, width: Float) = (ms - start).toFloat() / (end - start) * width
    fun msAt(x: Float, width: Float) = (x / width * (end - start) + start).roundToLong().coerceIn(start, end)

    // Read inside the gestures: they must outlive the edits they make.
    val shots by rememberUpdatedState(pending.corrected)
    val select by rememberUpdatedState(onSelect)
    val moveStart by rememberUpdatedState(onMoveStart)
    val move by rememberUpdatedState(onMove)

    fun nearest(x: Float, width: Float, reach: Float): Int =
        shots.indices.minByOrNull { abs(xOf(shots[it].offsetMs, width) - x) }
            ?.takeIf { abs(xOf(shots[it].offsetMs, width) - x) <= reach } ?: -1

    val analyzed = pending.feedback.analysis.shots
    val measurer = rememberTextMeasurer()
    val number = MaterialTheme.typography.labelSmall
    val description = pluralStringResource(R.plurals.timeline_shots, analyzed.size, analyzed.size) + ", " +
        stringResource(R.string.timeline_missed, analyzed.count { !it.inWindow }) + ", " +
        stringResource(R.string.timeline_uncertain, pending.uncertain.size)

    Canvas(
        modifier
            .fillMaxWidth()
            .height(84.dp)
            .testTag("shot_timeline")
            .semantics { contentDescription = description }
            .pointerInput(start, end) {
                detectTapGestures { tap ->
                    nearest(tap.x, size.width.toFloat(), REACH.toPx()).let { if (it >= 0) select(it) }
                }
            }
            .pointerInput(start, end) {
                var dragged = -1
                detectHorizontalDragGestures(
                    onDragStart = { down ->
                        dragged = nearest(down.x, size.width.toFloat(), REACH.toPx())
                        if (dragged >= 0) moveStart()
                    },
                    onHorizontalDrag = { change, _ ->
                        if (dragged >= 0) dragged = move(dragged, msAt(change.position.x, size.width.toFloat()))
                    },
                )
            },
    ) {
        val badge = 11.dp.toPx()
        val top = 2 * badge + 6.dp.toPx()
        val track = size.height - top
        drawRect(palette.closedTrack, Offset(0f, top), Size(size.width, track))
        pending.windows.forEach { w ->
            val from = xOf(w.openAtMs - zero, size.width)
            drawRect(palette.openTrack, Offset(from, top), Size(xOf(w.closeAtMs - zero, size.width) - from, track))
        }
        // Hollow and dashed, so that they do not read as shots.
        pending.uncertain.forEach { sound ->
            val w = 6.dp.toPx()
            drawRect(
                Ink.Caution,
                Offset(xOf(sound.offsetMs, size.width) - w / 2, top + 3.dp.toPx()),
                Size(w, track - 6.dp.toPx()),
                style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
            )
        }
        var lastBadgeEnd = Float.NEGATIVE_INFINITY
        analyzed.forEachIndexed { i, shot ->
            val x = xOf(shot.timeMs - zero, size.width)
            val color = if (shot.inWindow) Ink.Text else Ink.Miss
            val w = (if (i == selected) 8.dp else 5.dp).toPx()
            drawRoundRect(
                color, Offset(x - w / 2, top - 4.dp.toPx()), Size(w, track + 4.dp.toPx()), CornerRadius(w / 2),
            )
            // Where shots crowd, later numbers give way; the list still has them all. The selected one always shows.
            if (x - badge > lastBadgeEnd || i == selected) {
                val center = Offset(x.coerceIn(badge, size.width - badge), badge)
                if (i == selected) drawCircle(color, badge, center)
                val label = measurer.measure("${i + 1}", number)
                drawText(
                    label, color = if (i == selected) Ink.Background else color,
                    topLeft = Offset(center.x - label.size.width / 2f, center.y - label.size.height / 2f),
                )
                lastBadgeEnd = center.x + badge
            }
        }
    }
}
