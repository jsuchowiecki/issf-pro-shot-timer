package com.proshottimer.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.proshottimer.R
import com.proshottimer.ui.theme.Ink
import com.proshottimer.ui.theme.Space
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Back arrow and title at the top of every screen but Home and Range. */
@Composable
fun ScreenTitle(text: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(start = Space.xs, end = Space.l, top = Space.s, bottom = Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconAction(R.drawable.ic_back, stringResource(R.string.action_back), onClick = onBack)
        Text(
            text,
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.padding(start = Space.xs).semantics { heading() },
        )
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.headlineSmall,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
fun IconAction(@DrawableRes icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(Space.touch)) {
        Icon(painterResource(icon), contentDescription = label)
    }
}

/** The one main action of a screen. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    minHeight: Dp = 72.dp,
    style: TextStyle = MaterialTheme.typography.headlineMedium,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(horizontal = Space.m, vertical = Space.s),
        modifier = modifier.heightIn(min = minHeight),
    ) { Text(text, style = style, textAlign = TextAlign.Center) }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    minHeight: Dp = Space.touch,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(2.dp, if (enabled) Ink.Outline else Ink.Line),
        contentPadding = PaddingValues(horizontal = Space.m, vertical = Space.s),
        modifier = modifier.heightIn(min = minHeight),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }
}

/**
 * Buttons side by side, each as wide as its text and an equal share of what is left, so that a long
 * label keeps to one line where equal widths would break it. Very large text first breaks between
 * words; where even single words don't fit, the buttons stand one above the other.
 */
@Composable
fun ButtonRow(modifier: Modifier = Modifier, buttons: @Composable () -> Unit) {
    Layout(buttons, modifier) { measurables, constraints ->
        val gap = Space.s.roundToPx()
        val width = constraints.maxWidth
        val room = width - gap * (measurables.size - 1)
        val widths = listOf(
            measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) },
            measurables.map { it.minIntrinsicWidth(Constraints.Infinity) },
        ).firstOrNull { it.sum() <= room }?.let { fitting -> fitting.map { it + (room - fitting.sum()) / fitting.size } }
        if (widths == null) {
            val stacked = measurables.map { it.measure(Constraints.fixedWidth(width)) }
            return@Layout layout(width, stacked.sumOf { it.height } + gap * (stacked.size - 1)) {
                var y = 0
                stacked.forEach {
                    it.placeRelative(0, y)
                    y += it.height + gap
                }
            }
        }
        val height = measurables.zip(widths).maxOf { (button, w) -> button.minIntrinsicHeight(w) }
        val placeables = measurables.zip(widths).map { (button, w) ->
            button.measure(Constraints(minWidth = w, maxWidth = w, minHeight = height))
        }
        layout(width, placeables.maxOf { it.height }) {
            var x = 0
            placeables.forEach {
                it.placeRelative(x, 0)
                x += it.width + gap
            }
        }
    }
}

/** A full-width row under a hairline; the building block of every list. */
@Composable
fun ListRow(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    minHeight: Dp = 60.dp,
    content: @Composable RowScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        HorizontalDivider(color = Ink.Line)
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                .heightIn(min = minHeight)
                .padding(horizontal = Space.l, vertical = Space.s),
            horizontalArrangement = Arrangement.spacedBy(Space.m),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** One option out of several: white when chosen, so the choice does not rest on hue. */
@Composable
fun Choice(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelLarge,
    minHeight: Dp = Space.touch,
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (selected) Ink.Text else Color.Transparent,
        contentColor = if (selected) Ink.Background else Ink.Text,
        border = BorderStroke(2.dp, if (selected) Ink.Text else Ink.Outline),
        modifier = modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Box(
            Modifier.heightIn(min = minHeight).padding(horizontal = Space.m, vertical = Space.s),
            contentAlignment = Alignment.Center,
        ) { Text(text, style = style, textAlign = TextAlign.Center) }
    }
}

/** Asked before something is lost that can't be brought back. The way out is always the second button. */
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    dismiss: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismiss) } },
    )
}

/**
 * A value with minus and plus; holding either one keeps going. [name] is what a
 * screen reader hears on the two buttons.
 */
@Composable
fun Stepper(
    name: String,
    value: String,
    onLess: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    canLess: Boolean = true,
    canMore: Boolean = true,
) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        RepeatingAction(R.drawable.ic_minus, stringResource(R.string.action_less, name), canLess, onLess)
        Text(
            value,
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(76.dp),
        )
        RepeatingAction(R.drawable.ic_plus, stringResource(R.string.action_more, name), canMore, onMore)
    }
}

@Composable
private fun RepeatingAction(@DrawableRes icon: Int, label: String, enabled: Boolean, onStep: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val step by rememberUpdatedState(onStep)
    var repeated by remember { mutableStateOf(false) }
    LaunchedEffect(pressed) {
        repeated = false
        if (pressed) {
            delay(REPEAT_AFTER_MS)
            while (true) {
                repeated = true
                step()
                delay(REPEAT_EVERY_MS)
            }
        }
    }
    IconButton(
        // Lifting the finger after a hold is not one more tap.
        onClick = { if (!repeated) step() },
        enabled = enabled,
        interactionSource = source,
        modifier = Modifier.size(Space.touch),
    ) { Icon(painterResource(icon), contentDescription = label) }
}

private const val REPEAT_AFTER_MS = 500L
private const val REPEAT_EVERY_MS = 100L

/** The next multiple of [by] in its direction, kept inside [range]: 5 s goes to 10, not to 15. */
fun stepped(value: Long, by: Long, range: LongRange): Long {
    val size = abs(by)
    val next = if (by > 0) Math.floorDiv(value, size) + 1 else -Math.floorDiv(-value, size) - 1
    return (next * size).coerceIn(range)
}

/** A number and what it is. */
@Composable
fun Figure(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(value, style = MaterialTheme.typography.headlineMedium, maxLines = 1, softWrap = false)
        Text(label, style = MaterialTheme.typography.labelSmall, color = Ink.Dim)
    }
}

/** Something the shooter should know before trusting what is on the screen. */
@Composable
fun Notice(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().background(Ink.CautionPanel, RectangleShape).padding(Space.m),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Text("!", style = MaterialTheme.typography.titleMedium, color = Ink.Caution)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Ink.Text)
    }
}

/**
 * One line of text, as large as fits, up to [maxHeight]. [template] fixes the
 * size for text that changes, so a countdown does not jump. Ignores the system
 * font scale on purpose: it already fills the space there is.
 */
@Composable
fun FitText(
    text: String,
    style: TextStyle,
    maxHeight: Dp,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    template: String = text,
    align: Alignment = Alignment.Center,
) {
    BoxWithConstraints(modifier, contentAlignment = align) {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val height = if (constraints.hasBoundedHeight) minOf(maxHeight, this.maxHeight) else maxHeight
        val fitted = remember(template, style, constraints.maxWidth, height, density) {
            with(density) {
                // Width grows in step with size, so one measurement at a known size is enough.
                val probe = style.copy(fontSize = 100.dp.toSp(), lineHeight = 100.dp.toSp())
                val width = measurer.measure(template, probe, softWrap = false, maxLines = 1).size.width + 1
                val byWidth = 100.dp * (constraints.maxWidth.toFloat() / width)
                minOf(byWidth, height).toSp()
            }
        }
        Text(
            text, color = color, softWrap = false, maxLines = 1,
            style = style.copy(fontSize = fitted, lineHeight = fitted),
        )
    }
}
