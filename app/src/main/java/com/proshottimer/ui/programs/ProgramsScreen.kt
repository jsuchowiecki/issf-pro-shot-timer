package com.proshottimer.ui.programs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import com.proshottimer.ui.common.Choice
import com.proshottimer.ui.common.IconAction
import com.proshottimer.ui.common.ListRow
import com.proshottimer.ui.common.PrimaryButton
import com.proshottimer.ui.common.ScreenTitle
import com.proshottimer.ui.common.SecondaryButton
import com.proshottimer.ui.common.SectionTitle
import com.proshottimer.ui.common.drillTitle
import com.proshottimer.ui.common.scopeLabel
import com.proshottimer.ui.theme.Ink
import com.proshottimer.ui.theme.Space
import kotlinx.coroutines.launch

@Composable
fun ProgramsScreen(nav: NavHostController) {
    val container = appContainer()
    val programs by remember { container.programs.all() }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        ScreenTitle(stringResource(R.string.programs_title), onBack = { nav.popBackStack() })
        LazyColumn(Modifier.weight(1f)) {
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
        PrimaryButton(
            stringResource(R.string.programs_new),
            onClick = { nav.navigate(Routes.PROGRAM_BUILDER) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.m),
        )
    }
}

@Composable
private fun ProgramRow(program: ProgramEntity, onRun: () -> Unit, onDelete: (() -> Unit)?) {
    ListRow(onClick = onRun) {
        Text(programDisplayName(program), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (onDelete != null) {
            IconAction(R.drawable.ic_close, stringResource(R.string.programs_delete), onClick = onDelete)
        }
        Text(stringResource(R.string.programs_run), style = MaterialTheme.typography.headlineSmall, color = Ink.Dim)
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProgramBuilderScreen(nav: NavHostController) {
    val container = appContainer()
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    val blocks = remember { mutableStateListOf<DraftBlock>() }
    var pickerEvent by remember { mutableStateOf(IssfEvent.RFPM) }

    val untitled = stringResource(R.string.builder_untitled)

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        ScreenTitle(stringResource(R.string.builder_title), onBack = { nav.popBackStack() })
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Space.l),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.builder_name)) },
                singleLine = true,
                textStyle = MaterialTheme.typography.titleMedium,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Space.l),
            )

            Column {
                blocks.forEachIndexed { i, block ->
                    ListRow {
                        Text(
                            "${i + 1}. ${scopeLabel(block.scope)}",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Row {
                            IconAction(R.drawable.ic_up, stringResource(R.string.builder_up, i + 1), enabled = i > 0) {
                                blocks.add(i - 1, blocks.removeAt(i))
                            }
                            IconAction(
                                R.drawable.ic_down, stringResource(R.string.builder_down, i + 1), enabled = i < blocks.lastIndex,
                            ) { blocks.add(i + 1, blocks.removeAt(i)) }
                            IconAction(R.drawable.ic_close, stringResource(R.string.builder_remove, i + 1)) { blocks.removeAt(i) }
                        }
                    }
                }
            }

            SectionTitle(stringResource(R.string.builder_add_block), Modifier.padding(horizontal = Space.l))
            FlowRow(
                Modifier.padding(horizontal = Space.l).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
                verticalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                IssfEvent.entries.forEach { e ->
                    Choice(
                        if (e == IssfEvent.DRY_FIRE) stringResource(R.string.kind_dry) else e.name,
                        selected = pickerEvent == e,
                        onClick = { pickerEvent = e },
                    )
                }
            }
            FlowRow(
                Modifier.padding(horizontal = Space.l),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
                verticalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                blockChoicesFor(pickerEvent).forEach { block ->
                    SecondaryButton("+ " + drillTitle(block), onClick = { blocks.add(DraftBlock(block)) })
                }
            }
        }
        PrimaryButton(
            stringResource(R.string.builder_save),
            onClick = {
                scope.launch {
                    container.programs.create(name.ifBlank { untitled }, blocks.map { it.scope to it.restMs })
                    nav.popBackStack()
                }
            },
            enabled = blocks.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.m),
        )
    }
}

private fun blockChoicesFor(event: IssfEvent): List<ScopeParam> {
    fun series(kind: SeriesKind, reps: Int) = ScopeParam(event, TrainingScope.IsolatedSeries(kind, reps))
    fun dry(windowMs: Long) = ScopeParam(event, TrainingScope.DryFire(windowMs, 10))
    return when (event) {
        IssfEvent.RFPM -> listOf(series(SeriesKind.RFPM_8, 5), series(SeriesKind.RFPM_6, 5), series(SeriesKind.RFPM_4, 5))
        IssfEvent.STP -> listOf(series(SeriesKind.STP_150, 2), series(SeriesKind.STP_20, 4), series(SeriesKind.STP_10, 4))
        IssfEvent.CFP, IssfEvent.SP -> listOf(series(SeriesKind.PRECISION, 3), series(SeriesKind.DUEL, 6))
        IssfEvent.DRY_FIRE -> listOf(
            dry(IssfRules.DUEL_FACE_MS), dry(IssfRules.RFPM_WINDOW_4_MS), dry(IssfRules.RFPM_WINDOW_8_MS),
        )
    }
}
