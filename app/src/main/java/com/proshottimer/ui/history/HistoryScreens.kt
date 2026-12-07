package com.proshottimer.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.proshottimer.R
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.stats.AggregateStats
import com.proshottimer.domain.stats.Statistics
import com.proshottimer.ui.Routes
import com.proshottimer.ui.appContainer
import com.proshottimer.ui.common.seriesKindLabel
import com.proshottimer.ui.review.formatSeconds
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToLong

@Composable
fun HistoryScreen(nav: NavHostController) {
    val container = appContainer()
    val sessions by remember { container.training.sessionsWithCounts() }.collectAsState(initial = emptyList())
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.history_title), style = MaterialTheme.typography.headlineMedium)
        if (sessions.isEmpty()) {
            Text(stringResource(R.string.history_empty), color = MaterialTheme.colorScheme.secondary)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(sessions, key = { it.session.id }) { row ->
                Card(
                    onClick = { nav.navigate(Routes.sessionDetail(row.session.id)) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            format.format(Date(row.session.startedAtEpochMs)),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            pluralStringResource(R.plurals.series_count, row.seriesCount, row.seriesCount),
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        if (row.session.endedAtEpochMs == null) {
                            Text(stringResource(R.string.history_in_progress), color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SessionDetailScreen(nav: NavHostController, sessionId: Long) {
    val container = appContainer()
    val series by remember { container.training.seriesForSession(sessionId) }.collectAsState(initial = emptyList())

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.session_detail_title), style = MaterialTheme.typography.headlineMedium)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(series, key = { it.id }) { s ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            seriesKindLabel(SeriesKind.fromName(s.seriesKind)) + (if (s.sighting) " · " + stringResource(R.string.label_sighting) else "") +
                                "  ·  " + stringResource(R.string.series_rep, s.repIndex + 1, s.repCount),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(s.verdictText, style = MaterialTheme.typography.bodyLarge)
                        s.firstShotReactionMs?.let {
                            Text(
                                stringResource(R.string.metric_reaction) + ": " + formatSeconds(it),
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        s.actualElapsedMs?.let {
                            Text(
                                stringResource(R.string.series_advanced, formatSeconds(it)),
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Numbers-first statistics (spec 13): aggregates per series type from the same
 * analyzer output the feedback screen used. No decorative charts.
 */
@Composable
fun StatsScreen() {
    val container = appContainer()
    val byKind by produceState<Map<SeriesKind, AggregateStats>>(initialValue = emptyMap()) {
        value = Statistics.byKind(container.training.statsPoints())
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.stats_title), style = MaterialTheme.typography.headlineMedium)
        if (byKind.isEmpty()) {
            Text(stringResource(R.string.stats_empty), color = MaterialTheme.colorScheme.secondary)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(byKind.entries.toList(), key = { it.key }) { (kind, agg) ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${seriesKindLabel(kind)} (${agg.seriesCount})", style = MaterialTheme.typography.titleMedium)
                        StatRow(stringResource(R.string.stats_avg_split), agg.avgSplitMs?.let { formatSeconds(it.roundToLong()) })
                        StatRow(stringResource(R.string.stats_split_sd), agg.avgSplitStdDevMs?.let { formatSeconds(it.roundToLong()) })
                        StatRow(stringResource(R.string.stats_avg_reaction), agg.avgFirstShotReactionMs?.let { formatSeconds(it.roundToLong()) })
                        StatRow(stringResource(R.string.stats_in_window), agg.inWindowRate?.let { "${(it * 100).roundToLong()}%" })
                        StatRow(stringResource(R.string.stats_reaction_sd), agg.reactionStdDevMs?.let { formatSeconds(it.roundToLong()) })
                    }
                }
            }
        }
    }
}

@Composable
private fun StatRow(label: String, value: String?) {
    if (value == null) return // no fabricated numbers: absent means not measurable
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.secondary)
        Text(value)
    }
}
