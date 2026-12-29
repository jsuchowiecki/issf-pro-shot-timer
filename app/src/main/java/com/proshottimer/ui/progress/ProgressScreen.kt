package com.proshottimer.ui.progress

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import com.proshottimer.data.db.SeriesResultEntity
import com.proshottimer.data.db.SessionEntity
import com.proshottimer.data.export.HistoryExport
import com.proshottimer.data.repo.JudgedSeries
import com.proshottimer.domain.analysis.AnalyzedShot
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.stats.AggregateStats
import com.proshottimer.domain.stats.SeriesStatsPoint
import com.proshottimer.domain.stats.Statistics
import com.proshottimer.ui.Routes
import com.proshottimer.ui.appContainer
import com.proshottimer.ui.back
import com.proshottimer.ui.common.Choice
import com.proshottimer.ui.common.Figure
import com.proshottimer.ui.common.ListRow
import com.proshottimer.ui.common.ScreenTitle
import com.proshottimer.ui.common.SecondaryButton
import com.proshottimer.ui.common.SectionTitle
import com.proshottimer.ui.common.formatSeconds
import com.proshottimer.ui.common.formatThousandths
import com.proshottimer.ui.common.seriesKindLabel
import com.proshottimer.ui.common.seriesLabel
import com.proshottimer.ui.open
import com.proshottimer.ui.review.verdictText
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
    val points by produceState<List<SeriesStatsPoint>?>(null, sessions) { if (sessions != null) value = container.training.statsPoints() }
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Up here and saveable, so that it is still chosen after a look at one of the sessions.
    var chosenKind by rememberSaveable { mutableStateOf<SeriesKind?>(null) }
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
    val kindsBySession = remember(points) { points.orEmpty().groupBy({ it.sessionId }, { it.kind }).mapValues { (_, kinds) -> kinds.distinct() } }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        ScreenTitle(stringResource(R.string.home_progress), onBack = { nav.back() })
        // Only once everything is there: rows arriving in turn would move the place the list was left at.
        if (rows != null && trend != null) LazyColumn(Modifier.fillMaxSize()) {
            if (rows.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.progress_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(Space.l),
                    )
                }
            }
            if (trend.isNotEmpty()) item { Trends(trend, chosenKind, onChoose = { chosenKind = it }) }
            if (rows.isNotEmpty()) {
                item {
                    Column(
                        Modifier.padding(start = Space.l, end = Space.l, top = Space.xl, bottom = Space.s),
                        verticalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                            SectionTitle(stringResource(R.string.progress_sessions), Modifier.weight(1f))
                            SecondaryButton(
                                stringResource(R.string.export_csv),
                                onClick = {
                                    exported = null
                                    // A phone without a file picker can't save.
                                    runCatching { export.launch("shots-${LocalDate.now()}.csv") }
                                        .onFailure { exported = R.string.export_failed }
                                },
                            )
                        }
                        exportResult?.let {
                            Text(
                                stringResource(it),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                }
            }
            items(rows, key = { it.session.id }) { row ->
                ListRow(onClick = { nav.open(Routes.sessionDetail(row.session.id)) }) {
                    Column(Modifier.weight(1f)) {
                        Text(format.format(Date(row.session.startedAtEpochMs)), style = MaterialTheme.typography.titleMedium)
                        kindsBySession[row.session.id]?.let { kinds ->
                            Text(
                                kinds.map { seriesKindLabel(it) }.joinToString(", "),
                                style = MaterialTheme.typography.bodyMedium, color = Ink.Dim,
                            )
                        }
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
private fun Trends(points: List<SeriesStatsPoint>, chosen: SeriesKind?, onChoose: (SeriesKind) -> Unit) {
    // Kinds in the order they were last fired; what is trained now comes first.
    val kinds = remember(points) { points.sortedByDescending { it.recordedAtEpochMs }.map { it.kind }.distinct() }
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
            kinds.forEach { Choice(seriesKindLabel(it), selected = it == kind, onClick = { onChoose(it) }) }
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

/** One session, series by series, with every shot that was kept. */
@Composable
fun SessionDetailScreen(nav: NavHostController, sessionId: Long) {
    val container = appContainer()
    val series by remember { container.training.seriesForSession(sessionId) }.collectAsState(initial = emptyList())
    val session by produceState<SessionEntity?>(null, sessionId) { value = container.training.sessionById(sessionId) }
    val locale = LocalConfiguration.current.locales[0]
    val day = remember(locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale) }
    val time = remember(locale) { DateFormat.getTimeInstance(DateFormat.SHORT, locale) }
    val startedAt = session?.let { Date(it.startedAtEpochMs) }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        ScreenTitle(startedAt?.let(day::format).orEmpty(), onBack = { nav.back() })
        LazyColumn {
            if (startedAt != null) {
                item {
                    Text(
                        time.format(startedAt) + ", " + pluralStringResource(R.plurals.series_count, series.size, series.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Ink.Dim,
                        modifier = Modifier.padding(start = Space.l, end = Space.l, bottom = Space.m),
                    )
                }
            }
            items(series, key = { it.id }) { SeriesRow(it) }
        }
    }
}

@Composable
private fun SeriesRow(s: SeriesResultEntity) {
    val container = appContainer()
    val judged by produceState<JudgedSeries?>(null, s) { value = container.training.judge(s) }
    ListRow {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            val kind = SeriesKind.fromName(s.seriesKind)
            Text(
                // Before v6 an advanced series stored the time it was open, which is not what was planned.
                (if (s.actualElapsedMs == null) seriesLabel(kind, s.windowDurationMs) else seriesKindLabel(kind)) + " · " +
                    stringResource(R.string.series_rep, s.repIndex + 1, s.repCount) +
                    if (s.sighting) " · " + stringResource(R.string.label_sighting) else "",
                style = MaterialTheme.typography.bodyMedium,
                color = Ink.Dim,
            )
            // Worded now, not when it was saved, so that it follows the language. One empty line until it is there.
            Text(judged?.let { verdictText(it.verdict, it.detected) }.orEmpty(), style = MaterialTheme.typography.titleMedium)
            judged?.analysis?.shots?.takeIf { it.isNotEmpty() }?.let { ShotTimes(it) }
            s.actualElapsedMs?.let {
                Text(
                    stringResource(R.string.series_advanced, formatSeconds(it)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Ink.Dim,
                )
            }
        }
    }
}

/** Each from the opening of its own window, as in the review. A late one says OT, so it does not rest on colour. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShotTimes(shots: List<AnalyzedShot>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
        shots.forEach { shot ->
            Text(
                formatThousandths(shot.offsetFromOpenMs) + if (shot.isLate) " OT" else "",
                style = MaterialTheme.typography.headlineSmall,
                color = if (shot.inWindow) Ink.Text else Ink.Miss,
            )
        }
    }
}

/** Averages are in fractions of a millisecond; nobody shoots to those. */
internal fun Double.asSeconds(): String = formatThousandths(roundToLong())
