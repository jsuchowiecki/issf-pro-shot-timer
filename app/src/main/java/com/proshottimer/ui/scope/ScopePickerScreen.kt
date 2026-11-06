package com.proshottimer.ui.scope

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
        Option.Series(SeriesKind.PRECISION_300, R.string.scope_precision_series, 3),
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
    var selected by remember { mutableStateOf(options.first()) }
    var reps by remember { mutableIntStateOf(defaultReps(options.first(), event)) }
    var customSeconds by remember { mutableStateOf("5") }
    var customShots by remember { mutableStateOf("5") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(eventTitle(event), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.scope_pick_hint), color = MaterialTheme.colorScheme.secondary)

        options.forEach { option ->
            FilterChip(
                selected = selected == option,
                onClick = {
                    selected = option
                    reps = defaultReps(option, event)
                },
                label = {
                    Text(
                        stringResource(option.labelRes),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(vertical = 14.dp),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (selected is Option.Series || selected is Option.Dry || selected is Option.Custom) {
            RepsStepper(reps) { reps = it.coerceIn(1, 50) }
        }

        if (selected is Option.Custom) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = customSeconds,
                    onValueChange = { customSeconds = it },
                    label = { Text(stringResource(R.string.scope_custom_seconds)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                if (event != IssfEvent.DRY_FIRE) {
                    OutlinedTextField(
                        value = customShots,
                        onValueChange = { customShots = it },
                        label = { Text(stringResource(R.string.scope_custom_shots)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f, fill = false))
        Button(
            onClick = {
                buildScope(event, selected, reps, customSeconds, customShots)?.let {
                    nav.navigate(Routes.range(it.encode()))
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp),
        ) {
            Text(stringResource(R.string.scope_start), style = MaterialTheme.typography.headlineSmall)
        }
    }
}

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
            val seconds = customSeconds.toDoubleOrNull() ?: return null
            val windowMs = (seconds * 1000).toLong().coerceIn(500, 3_600_000)
            if (event == IssfEvent.DRY_FIRE) {
                TrainingScope.DryFire(windowMs, reps)
            } else {
                val shots = customShots.toIntOrNull()?.coerceIn(1, 20) ?: return null
                TrainingScope.Custom(windowMs, shots, reps)
            }
        }
    }
    return ScopeParam(event, scope)
}

@Composable
private fun RepsStepper(reps: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.scope_reps), style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = { onChange(reps - 1) }, modifier = Modifier.size(56.dp)) { Text("-") }
        Text("$reps", style = MaterialTheme.typography.headlineMedium)
        OutlinedButton(onClick = { onChange(reps + 1) }, modifier = Modifier.size(56.dp)) { Text("+") }
    }
}

@Composable
private fun eventTitle(event: IssfEvent): String = stringResource(
    when (event) {
        IssfEvent.RFPM -> R.string.event_rfpm
        IssfEvent.STP -> R.string.event_stp
        IssfEvent.CFP -> R.string.event_cfp
        IssfEvent.SP -> R.string.event_sp
        IssfEvent.DRY_FIRE -> R.string.event_dry_fire
    },
)
