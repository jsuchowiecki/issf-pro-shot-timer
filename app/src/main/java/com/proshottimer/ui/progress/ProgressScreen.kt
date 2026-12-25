package com.proshottimer.ui.progress

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.navigation.NavHostController
import com.proshottimer.R
import com.proshottimer.data.export.HistoryExport
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.stats.AggregateStats
import com.proshottimer.domain.stats.SeriesStatsPoint
import com.proshottimer.domain.stats.Statistics
import com.proshottimer.ui.Routes
import com.proshottimer.ui.appContainer
import com.proshottimer.ui.common.Choice
import com.proshottimer.ui.common.Figure
import com.proshottimer.ui.common.ListRow
import com.proshottimer.ui.common.ScreenTitle
import com.proshottimer.ui.common.SecondaryButton
import com.proshottimer.ui.common.SectionTitle
import com.proshottimer.ui.common.formatSeconds
import com.proshottimer.ui.common.formatThousandths
import com.proshottimer.ui.common.seriesKindLabel
import com.proshottimer.ui.theme.Ink
import com.proshottimer.ui.theme.Space
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.launch

/** Am I getting faster and steadier? Then the sessions behind the answer. */
@Composable
fun ProgressScreen(nav: NavHostController) {
    val container = appContainer()
    val sessions by remember { container.training.sessionsWithCounts() }.collectAsState(initial = null)
    val points by produceState(emptyList<SeriesStatsPoint>(), sessions) { value = container.training.statsPoints() }
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exported by remember { mutableStateOf<Int?>(null) }
    // The shooter picks the place; the app itself sends nothing anywhere.
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            scope.launch {
                val saved = HistoryExport(context, container.training).save(uri, locale)
                exported = if (saved) R.string.export_done else R.string.export_failed
            }
        }
    }
    val exportResult = exported
    // Read once per composition, so that the list can't see one of them change halfway through measuring.
    val rows = sessions
    val trend = points

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        ScreenTitle(stringResource(R.string.home_progress), onBack = { nav.popBackStack() })
        LazyColumn(Modifier.fillMaxSize()) {
            if (rows?.isEmpty() == true) {
                item {
                    Text(
                        stringResource(R.string.progress_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(Space.l),
                    )
                }
            }
            if (trend.isNotEmpty()) item { Trends(trend) }
            if (!rows.isNullOrEmpty()) {
                item {
                    SectionTitle(
                        stringResource(R.string.progress_sessions),
                        Modifier.padding(start = Space.l, end = Space.l, top = Space.xl, bottom = Space.s),
                    )
                }
            }
            items(rows.orEmpty(), key = { it.session.id }) { row ->
                ListRow(onClick = { nav.navigate(Routes.sessionDetail(row.session.id)) }) {
                    Column(Modifier.weight(1f)) {
                        Text(format.format(Date(row.session.startedAtEpochMs)), style = MaterialTheme.typography.titleMedium)
                        if (row.session.endedAtEpochMs == null) {
                            Text(stringResource(R.string.history_in_progress), style = MaterialTheme.typography.bodyMedium, color = Ink.Dim)
                        }
                    }
                    Text(
                        pluralStringResource(R.plurals.series_count, row.seriesCount, row.seriesCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Ink.Dim,
                    )
                }
            }
            if (!rows.isNullOrEmpty()) {
                item {
                    Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                        SecondaryButton(
                            stringResource(R.string.export_csv),
                            onClick = {
                                exported = null
                                // A phone without a file picker can't save.
                                runCatching { export.launch("shots-${LocalDate.now()}.csv") }
                                    .onFailure { exported = R.string.export_failed }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            stringResource(exportResult ?: R.string.export_hint),
                            style = if (exportResult == null) MaterialTheme.typography.bodySmall else MaterialTheme.typography.titleMedium,
                            color = if (exportResult == null) Ink.Dim else Ink.Text,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            }
        }
    }
}

private class Metric(val label: Int, val value: (AggregateStats) -> Double?)

/** Only what is a measure of quality for this kind: a slow-fire series has no rhythm to judge. */
private fun metricsFor(kind: SeriesKind): List<Metric> {
    val reaction = Metric(R.string.metric_reaction) { it.avgReactionMs }
    return when (kind) {
        SeriesKind.STP_150, SeriesKind.PRECISION -> listOf(reaction)
        SeriesKind.DUEL, SeriesKind.DRY_FIRE -> listOf(
            Metric(R.string.metric_avg_reaction) { it.avgReactionMs },
            Metric(R.string.stats_reaction_sd) { it.reactionStdDevMs },
        )
        else -> listOf(
            reaction,
            Metric(R.string.metric_avg_split) { it.avgSplitMs },
            Metric(R.string.metric_split_sd) { it.avgSplitStdDevMs },
        )
    }
}

@Composable
private fun Trends(points: List<SeriesStatsPoint>) {
    // Kinds in the order they were last fired; what is trained now comes first.
    val kinds = remember(points) { points.sortedByDescending { it.recordedAtEpochMs }.map { it.kind }.distinct() }
    var chosen by remember { mutableStateOf<SeriesKind?>(null) }
    val kind = chosen?.takeIf { it in kinds } ?: kinds.first()
    val ofKind = remember(points, kind) { points.filter { it.kind == kind } }
    val sessions = remember(ofKind) { Statistics.bySession(ofKind) }
    var selected by remember(sessions) { mutableIntStateOf(sessions.lastIndex) }
    val total = remember(ofKind) { Statistics.aggregate(ofKind) }
    val locale = LocalConfiguration.current.locales[0]
    val day = remember(locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale) }

    Column(verticalArrangement = Arrangement.spacedBy(Space.l)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.l),
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            kinds.forEach { Choice(seriesKindLabel(it), selected = it == kind, onClick = { chosen = it }) }
        }
        Row(Modifier.padding(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
            Figure("${total.seriesCount}", stringResource(R.string.stats_series))
            total.inWindowRate?.let { Figure("${(it * 100).roundToInt()}%", stringResource(R.string.stats_in_window)) }
        }
        metricsFor(kind).forEach { metric ->
            val values = sessions.map { metric.value(it.stats) }
            if (values.any { it != null }) {
                TrendChart(
                    title = stringResource(metric.label),
                    values = values,
                    dates = sessions.map { day.format(Date(it.startedAtEpochMs)) },
                    selected = selected,
                    onSelect = { selected = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Space.l),
                )
            }
        }
        Text(
            stringResource(if (sessions.size > 1) R.string.progress_hint else R.string.progress_one_session),
            style = MaterialTheme.typography.bodySmall,
            color = Ink.Dim,
            modifier = Modifier.padding(horizontal = Space.l),
        )
    }
}

@Composable
fun SessionDetailScreen(nav: NavHostController, sessionId: Long) {
    val container = appContainer()
    val series by remember { container.training.seriesForSession(sessionId) }.collectAsState(initial = emptyList())

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        ScreenTitle(stringResource(R.string.session_detail_title), onBack = { nav.popBackStack() })
        LazyColumn {
            items(series, key = { it.id }) { s ->
                ListRow {
                    Column(Modifier.weight(1f)) {
                        Text(
                            seriesKindLabel(SeriesKind.fromName(s.seriesKind)) + " · " +
                                stringResource(R.string.series_rep, s.repIndex + 1, s.repCount) +
                                if (s.sighting) " · " + stringResource(R.string.label_sighting) else "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Ink.Dim,
                        )
                        Text(s.verdictText, style = MaterialTheme.typography.titleMedium)
                        s.actualElapsedMs?.let {
                            Text(
                                stringResource(R.string.series_advanced, formatSeconds(it)),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Ink.Dim,
                            )
                        }
                    }
                    s.firstShotReactionMs?.let { Figure(formatThousandths(it), stringResource(R.string.metric_reaction)) }
                }
            }
        }
    }
}

/** Averages are in fractions of a millisecond; nobody shoots to those. */
internal fun Double.asSeconds(): String = formatThousandths(roundToLong())
