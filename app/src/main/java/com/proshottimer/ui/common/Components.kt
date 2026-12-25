package com.proshottimer.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.proshottimer.R
import com.proshottimer.ui.theme.Ink
import com.proshottimer.ui.theme.Space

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

/** A value with minus and plus. [name] is what a screen reader hears on the two buttons. */
@Composable
fun Stepper(
    name: String,
    value: String,
    onLess: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IconAction(R.drawable.ic_minus, stringResource(R.string.action_less, name), onClick = onLess)
        Text(
            value,
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(76.dp),
        )
        IconAction(R.drawable.ic_plus, stringResource(R.string.action_more, name), onClick = onMore)
    }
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
