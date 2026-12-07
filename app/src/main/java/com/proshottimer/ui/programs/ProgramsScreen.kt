package com.proshottimer.ui.programs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.proshottimer.R
import com.proshottimer.data.db.ProgramEntity
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.IssfRules
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.TrainingScope
import com.proshottimer.ui.Routes
import com.proshottimer.ui.appContainer
import com.proshottimer.ui.common.scopeLabel
import kotlinx.coroutines.launch

@Composable
fun ProgramsScreen(nav: NavHostController) {
    val container = appContainer()
    val programs by remember { container.programs.all() }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.programs_title), style = MaterialTheme.typography.headlineMedium)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
            items(programs, key = { it.id }) { program ->
                ProgramRow(
                    program = program,
                    onRun = { nav.navigate(Routes.range("PROGRAM~${program.id}")) },
                    onDelete = if (program.isBuiltIn) null else {
                        { scope.launch { container.programs.delete(program) } }
                    },
                )
            }
        }
        Button(
            onClick = { nav.navigate(Routes.PROGRAM_BUILDER) },
            modifier = Modifier.fillMaxWidth().height(64.dp),
        ) { Text(stringResource(R.string.programs_new)) }
    }
}

@Composable
private fun ProgramRow(program: ProgramEntity, onRun: () -> Unit, onDelete: (() -> Unit)?) {
    Card(onClick = onRun, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(programDisplayName(program), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.programs_delete)) }
                }
                TextButton(onClick = onRun) { Text(stringResource(R.string.programs_run)) }
            }
        }
    }
}

/** Built-in program names are stored as resource keys and localized here. */
@Composable
fun programDisplayName(program: ProgramEntity): String = if (!program.isBuiltIn) program.name else {
    when (program.name) {
        "program_rfpm_ladder" -> stringResource(R.string.program_rfpm_ladder)
        "program_rfpm_4s_isolation" -> stringResource(R.string.program_rfpm_4s_isolation)
        "program_duel_endurance" -> stringResource(R.string.program_duel_endurance)
        "program_stp_match_sim" -> stringResource(R.string.program_stp_match_sim)
        "program_warmup" -> stringResource(R.string.program_warmup)
        "program_dryfire_release" -> stringResource(R.string.program_dryfire_release)
        else -> program.name
    }
}

/* ------------------------------------------------------------- builder ---- */

private data class DraftBlock(val scope: ScopeParam, val restMs: Long = 60_000)

/**
 * Deliberately minimal builder: pick event + series kind + reps per block,
 * reorder with up/down, remove, save. Nothing a block doesn't need (spec 12).
 */
@Composable
fun ProgramBuilderScreen(nav: NavHostController) {
    val container = appContainer()
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    val blocks = remember { mutableStateListOf<DraftBlock>() }
    var pickerEvent by remember { mutableStateOf(IssfEvent.RFPM) }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.builder_title), style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(stringResource(R.string.builder_name)) },
            modifier = Modifier.fillMaxWidth(),
        )

        blocks.forEachIndexed { i, block ->
            Card(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("${i + 1}. ${scopeLabel(block.scope)}", style = MaterialTheme.typography.bodyLarge)
                    Row {
                        TextButton(onClick = { if (i > 0) { blocks.add(i - 1, blocks.removeAt(i)) } }) { Text("↑") }
                        TextButton(onClick = { if (i < blocks.lastIndex) { blocks.add(i + 1, blocks.removeAt(i)) } }) { Text("↓") }
                        TextButton(onClick = { blocks.removeAt(i) }) { Text("✕") }
                    }
                }
            }
        }

        Text(stringResource(R.string.builder_add_block), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IssfEvent.entries.forEach { e ->
                FilterChip(
                    selected = pickerEvent == e,
                    onClick = { pickerEvent = e },
                    label = { Text(if (e == IssfEvent.DRY_FIRE) "DRY" else e.name) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            blockChoicesFor(pickerEvent).forEach { (label, scopeParam) ->
                OutlinedButton(onClick = { blocks.add(DraftBlock(scopeParam)) }) { Text(label) }
            }
        }

        Button(
            onClick = {
                scope.launch {
                    container.programs.create(name.ifBlank { "Program" }, blocks.map { it.scope to it.restMs })
                    nav.popBackStack()
                }
            },
            enabled = blocks.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(64.dp),
        ) { Text(stringResource(R.string.builder_save)) }
    }
}

private fun blockChoicesFor(event: IssfEvent): List<Pair<String, ScopeParam>> = when (event) {
    IssfEvent.RFPM -> listOf(
        "8s x5" to ScopeParam(event, TrainingScope.IsolatedSeries(SeriesKind.RFPM_8, 5)),
        "6s x5" to ScopeParam(event, TrainingScope.IsolatedSeries(SeriesKind.RFPM_6, 5)),
        "4s x5" to ScopeParam(event, TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 5)),
    )
    IssfEvent.STP -> listOf(
        "150s x2" to ScopeParam(event, TrainingScope.IsolatedSeries(SeriesKind.STP_150, 2)),
        "20s x4" to ScopeParam(event, TrainingScope.IsolatedSeries(SeriesKind.STP_20, 4)),
        "10s x4" to ScopeParam(event, TrainingScope.IsolatedSeries(SeriesKind.STP_10, 4)),
    )
    IssfEvent.CFP, IssfEvent.SP -> listOf(
        "Precision x3" to ScopeParam(event, TrainingScope.IsolatedSeries(SeriesKind.PRECISION, 3)),
        "Duel x6" to ScopeParam(event, TrainingScope.IsolatedSeries(SeriesKind.DUEL, 6)),
    )
    IssfEvent.DRY_FIRE -> listOf(
        "3s x10" to ScopeParam(event, TrainingScope.DryFire(IssfRules.DUEL_FACE_MS, 10)),
        "4s x10" to ScopeParam(event, TrainingScope.DryFire(IssfRules.RFPM_WINDOW_4_MS, 10)),
        "8s x10" to ScopeParam(event, TrainingScope.DryFire(IssfRules.RFPM_WINDOW_8_MS, 10)),
    )
}
