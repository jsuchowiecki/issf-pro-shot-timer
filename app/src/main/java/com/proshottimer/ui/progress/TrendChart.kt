package com.proshottimer.ui.progress

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.proshottimer.R
import com.proshottimer.ui.theme.Ink
import com.proshottimer.ui.theme.Space
import kotlin.math.abs

/**
 * One measure, one point per session, evenly spaced: training days are irregular
 * and gaps say nothing about form. A session without the measure (no complete
 * series) breaks the line instead of being guessed. The scale covers the values
 * only, and says so with a label at each end.
 *
 * Tapping or dragging picks a session; its value and date stand above the chart.
 */
@Composable
internal fun TrendChart(
    title: String,
    /** Milliseconds, oldest session first; null where it could not be measured. */
    values: List<Double?>,
    dates: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val known = values.filterNotNull()
    val low = known.min()
    val high = known.max()
    val description = pluralStringResource(
        R.plurals.chart_description, known.size, title, known.size, known.first().asSeconds(), known.last().asSeconds(), low.asSeconds(),
    )
    val select by rememberUpdatedState(onSelect)
    val measurer = rememberTextMeasurer()
    val axis = MaterialTheme.typography.labelSmall.copy(color = Ink.Dim, fontFeatureSettings = "tnum")

    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(dates[selected], style = MaterialTheme.typography.bodySmall, color = Ink.Dim)
            }
            Text(values[selected]?.let { it.asSeconds() + " s" } ?: "\u2013", style = MaterialTheme.typography.headlineLarge)
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(112.dp)
                .testTag("trend_chart")
                .semantics { contentDescription = description }
                .pointerInput(values.size) {
                    detectTapGestures { select(indexAt(it.x, size.width.toFloat(), GUTTER.toPx(), values.size)) }
                }
                .pointerInput(values.size) {
                    detectHorizontalDragGestures { change, _ ->
                        select(indexAt(change.position.x, size.width.toFloat(), GUTTER.toPx(), values.size))
                    }
                },
        ) {
            val left = GUTTER.toPx()
            val inset = 10.dp.toPx()
            // One value, or equal ones, sit in the middle.
            fun y(v: Double) = if (high - low < 1) size.height / 2 else {
                (inset + (high - v) / (high - low) * (size.height - 2 * inset)).toFloat()
            }
            fun x(i: Int) = xAt(i, size.width, left, values.size)

            for (v in listOf(high, low).distinct()) {
                val label = measurer.measure(v.asSeconds(), axis)
                drawText(label, topLeft = Offset(0f, y(v) - label.size.height / 2f))
                drawLine(Ink.Line, Offset(left, y(v)), Offset(size.width, y(v)), 1.dp.toPx())
            }
            drawLine(Ink.Outline, Offset(x(selected), 0f), Offset(x(selected), size.height), 1.dp.toPx())

            val line = Path()
            var broken = true
            values.forEachIndexed { i, v ->
                if (v == null) {
                    broken = true
                } else {
                    if (broken) line.moveTo(x(i), y(v)) else line.lineTo(x(i), y(v))
                    broken = false
                }
            }
            drawPath(line, Ink.Dim, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            values.forEachIndexed { i, v ->
                if (v == null) return@forEachIndexed
                val at = Offset(x(i), y(v))
                // A ring of background keeps each point apart from the line and its neighbours.
                drawCircle(Ink.Background, (if (i == selected) 9.dp else 5.dp).toPx(), at)
                drawCircle(if (i == selected) Ink.Text else Ink.Dim, (if (i == selected) 7.dp else 3.5.dp).toPx(), at)
            }
        }
    }
}

/** Room for the scale's labels. */
private val GUTTER = 52.dp

/** Keeps the first and last point clear of the edges. */
private const val EDGE = 0.04f

private fun xAt(i: Int, width: Float, left: Float, count: Int): Float {
    val span = (width - left) * (1 - 2 * EDGE)
    val from = left + (width - left) * EDGE
    return if (count == 1) from + span / 2 else from + span * i / (count - 1)
}

private fun indexAt(x: Float, width: Float, left: Float, count: Int): Int =
    (0 until count).minBy { abs(xAt(it, width, left, count) - x) }
