package com.proshottimer.ui.scope

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.proshottimer.R
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.IssfRules
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.StageType
import com.proshottimer.domain.model.TrainingScope
import com.proshottimer.ui.Routes
import com.proshottimer.ui.back
import com.proshottimer.ui.common.PrimaryButton
import com.proshottimer.ui.common.ScreenTitle
import com.proshottimer.ui.common.Stepper
import com.proshottimer.ui.common.eventTitle
import com.proshottimer.ui.open
import com.proshottimer.ui.theme.Ink
import com.proshottimer.ui.theme.Space
import java.text.DecimalFormatSymbols
import kotlin.math.roundToLong

/** One flat choice per event: pick a time limit / stage / match, reps, Start. */
private sealed class Option(val labelRes: Int) {
    class Series(val kind: SeriesKind, labelRes: Int, val defaultReps: Int) : Option(labelRes)
    class Stage(val stage: StageType, labelRes: Int) : Option(labelRes)
    class Match(labelRes: Int) : Option(labelRes)
    class Dry(val windowMs: Long, labelRes: Int) : Option(labelRes)
    class Custom(labelRes: Int) : Option(labelRes)
}

private fun optionsFor(event: IssfEvent): List<Option> = when (event) {
    IssfEvent.RFPM -> listOf(
        Option.Series(SeriesKind.RFPM_8, R.string.scope_8s, 5),
        Option.Series(SeriesKind.RFPM_6, R.string.scope_6s, 5),
        Option.Series(SeriesKind.RFPM_4, R.string.scope_4s, 5),
        Option.Stage(StageType.RFPM_STAGE, R.string.scope_stage),
        Option.Match(R.string.scope_match),
        Option.Custom(R.string.scope_custom),
    )
    IssfEvent.STP -> listOf(
        Option.Series(SeriesKind.STP_150, R.string.scope_150s, 2),
        Option.Series(SeriesKind.STP_20, R.string.scope_20s, 4),
        Option.Series(SeriesKind.STP_10, R.string.scope_10s, 4),
        Option.Stage(StageType.STP_STAGE_20, R.string.scope_stage_20),
        Option.Stage(StageType.STP_STAGE_10, R.string.scope_stage_10),
        Option.Match(R.string.scope_match),
        Option.Custom(R.string.scope_custom),
    )
    IssfEvent.CFP, IssfEvent.SP -> listOf(
        Option.Series(SeriesKind.PRECISION, R.string.scope_precision_series, 3),
        Option.Series(SeriesKind.DUEL, R.string.scope_duel_series, 6),
        Option.Stage(StageType.PRECISION_STAGE, R.string.scope_precision_stage),
        Option.Stage(StageType.DUEL_STAGE, R.string.scope_duel_stage),
        Option.Match(R.string.scope_match),
        Option.Custom(R.string.scope_custom),
    )
    IssfEvent.DRY_FIRE -> listOf(
        Option.Dry(IssfRules.DUEL_FACE_MS, R.string.scope_dry_3s),
        Option.Dry(IssfRules.RFPM_WINDOW_4_MS, R.string.scope_dry_4s),
        Option.Dry(IssfRules.RFPM_WINDOW_6_MS, R.string.scope_dry_6s),
        Option.Dry(IssfRules.RFPM_WINDOW_8_MS, R.string.scope_dry_8s),
        Option.Custom(R.string.scope_dry_custom),
    )
}

@Composable
fun ScopePickerScreen(nav: NavHostController, eventName: String) {
    val event = remember(eventName) { IssfEvent.valueOf(eventName) }
    val options = remember(event) { optionsFor(event) }
    // Saveable: coming back from the range, the same drill is still chosen.
    var selectedIndex by rememberSaveable { mutableIntStateOf(0) }
    val selected = options[selectedIndex]
    var reps by rememberSaveable { mutableIntStateOf(defaultReps(options.first(), event)) }
    var customSeconds by rememberSaveable { mutableStateOf("5") }
    var customShots by rememberSaveable { mutableStateOf("5") }
    // Null while a custom value can't be read; START waits for it.
    val scope = buildScope(event, selected, reps, customSeconds, customShots)

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        ScreenTitle(eventTitle(event), onBack = { nav.back() })
        val list = @Composable { modifier: Modifier ->
            Column(modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                options.forEachIndexed { index, option ->
                    OptionRow(stringResource(option.labelRes), index == selectedIndex) {
                        selectedIndex = index
                        reps = defaultReps(option, event)
                    }
                }
            }
        }
        // Under the thumb, and always in view however long the list is.
        val choices = @Composable { modifier: Modifier ->
            Column(
                modifier.padding(horizontal = Space.l, vertical = Space.m),
                verticalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                if (selected is Option.Custom) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                        NumberField(
                            customSeconds, { customSeconds = it }, stringResource(R.string.scope_custom_seconds),
                            KeyboardType.Decimal, error = stringResource(R.string.scope_custom_range, "0" + DecimalFormatSymbols.getInstance().decimalSeparator + "5", "3600")
                                .takeIf { customWindowMs(customSeconds) == null },
                            Modifier.weight(1f),
                        )
                        if (event != IssfEvent.DRY_FIRE) {
                            NumberField(
                                customShots, { customShots = it }, stringResource(R.string.scope_custom_shots),
                                KeyboardType.Number, error = stringResource(R.string.scope_custom_range, "1", "20").takeIf { customShotCount(customShots) == null },
                                Modifier.weight(1f),
                            )
                        }
                    }
                }
                if (selected is Option.Series || selected is Option.Dry || selected is Option.Custom) {
                    Stepper(
                        stringResource(R.string.scope_reps), "$reps",
                        onLess = { reps = (reps - 1).coerceAtLeast(1) },
                        onMore = { reps = (reps + 1).coerceAtMost(50) },
                        canLess = reps > 1,
                        canMore = reps < 50,
                    )
                }
                PrimaryButton(
                    stringResource(R.string.scope_start),
                    onClick = { scope?.let { nav.open(Routes.range(it.encode())) } },
                    enabled = scope != null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            if (maxWidth > maxHeight) {
                Row {
                    list(Modifier.weight(1f).fillMaxHeight())
                    choices(Modifier.weight(1f).align(Alignment.Bottom))
                }
            } else {
                Column {
                    list(Modifier.weight(1f))
                    choices(Modifier)
                }
            }
        }
    }
}

@Composable
private fun OptionRow(text: String, selected: Boolean, onClick: () -> Unit) {
    HorizontalDivider(color = Ink.Line)
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) Ink.Text else Ink.Background)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(horizontal = Space.l, vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.headlineSmall,
            color = if (selected) Ink.Background else Ink.Text,
        )
    }
}

@Composable
private fun NumberField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    keyboard: KeyboardType,
    /** What is accepted, once the value is not. */
    error: String?,
    modifier: Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        singleLine = true,
        textStyle = MaterialTheme.typography.titleLarge,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = modifier,
    )
}

/** A Polish keyboard types "5,5". Null when it is no number, or no window anyone could shoot in. */
internal fun customWindowMs(text: String): Long? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.5..3_600.0 }?.let { (it * 1000).roundToLong() }

internal fun customShotCount(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..20 }

private fun defaultReps(option: Option, event: IssfEvent): Int = when (option) {
    is Option.Series -> option.defaultReps
    is Option.Dry -> 10
    is Option.Custom -> if (event == IssfEvent.DRY_FIRE) 10 else 3
    else -> 1
}

private fun buildScope(
    event: IssfEvent,
    option: Option,
    reps: Int,
    customSeconds: String,
    customShots: String,
): ScopeParam? {
    val scope = when (option) {
        is Option.Series -> TrainingScope.IsolatedSeries(option.kind, reps)
        is Option.Stage -> TrainingScope.SingleStage(option.stage)
        is Option.Match -> TrainingScope.FullMatch
        is Option.Dry -> TrainingScope.DryFire(option.windowMs, reps)
        is Option.Custom -> {
            val windowMs = customWindowMs(customSeconds) ?: return null
            if (event == IssfEvent.DRY_FIRE) {
                TrainingScope.DryFire(windowMs, reps)
            } else {
                val shots = customShotCount(customShots) ?: return null
                TrainingScope.Custom(windowMs, shots, reps)
            }
        }
    }
    return ScopeParam(event, scope)
}
