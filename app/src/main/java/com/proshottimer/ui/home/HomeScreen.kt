package com.proshottimer.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.proshottimer.R
import com.proshottimer.data.repo.LastDrill
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.TrainingScope
import com.proshottimer.ui.Routes
import com.proshottimer.ui.appContainer
import com.proshottimer.ui.common.FitText
import com.proshottimer.ui.common.IconAction
import com.proshottimer.ui.common.ListRow
import com.proshottimer.ui.common.PrimaryButton
import com.proshottimer.ui.common.SecondaryButton
import com.proshottimer.ui.common.Target
import com.proshottimer.ui.common.TargetFace
import com.proshottimer.ui.common.drillTitle
import com.proshottimer.ui.common.eventTitle
import com.proshottimer.ui.common.targetFor
import com.proshottimer.ui.open
import com.proshottimer.ui.theme.Ink
import com.proshottimer.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map

/** One tap repeats the last drill; every event is one tap further. */
@Composable
fun HomeScreen(nav: NavHostController) {
    val container = appContainer()
    // Null until the database has answered, so that a returning shooter never sees the first-run offer flash by.
    // The main thread is where the app collects this anyway. A Compose test does not, and then sometimes misses it.
    val answer by remember { container.training.lastDrill().map { Answer(it) } }
        .collectAsState(initial = null, context = Dispatchers.Main.immediate)

    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val sideBySide = maxWidth > maxHeight
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = Space.l, end = Space.s, top = Space.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                IconAction(R.drawable.ic_settings, stringResource(R.string.home_settings)) { nav.open(Routes.SETTINGS) }
            }
            if (sideBySide) {
                Row(Modifier.weight(1f)) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Drill(answer, nav, compact = true) }
                    Column(Modifier.weight(1f)) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Events(nav) }
                        Elsewhere(nav)
                    }
                }
            } else {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Drill(answer, nav, compact = false)
                    Events(nav)
                }
                Elsewhere(nav)
            }
        }
    }
}

@Composable
private fun Elsewhere(nav: NavHostController) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.m),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        SecondaryButton(
            stringResource(R.string.home_programs), { nav.open(Routes.PROGRAMS) }, Modifier.weight(1f), minHeight = 56.dp,
        )
        SecondaryButton(
            stringResource(R.string.home_progress), { nav.open(Routes.PROGRESS) }, Modifier.weight(1f), minHeight = 56.dp,
        )
    }
}

/** Offered before anything has been fired. */
private val FirstDrill = ScopeParam(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_8, 5))

private class Answer(val last: LastDrill?)

@Composable
private fun Drill(answer: Answer?, nav: NavHostController, compact: Boolean) {
    val height = if (compact) 88.dp else 112.dp
    val last = answer?.last
    val param = last?.param ?: FirstDrill
    val face = targetFor(param)
    Column(
        Modifier.drawWithContent { if (answer != null) drawContent() }.padding(start = Space.l, end = Space.l, bottom = Space.l),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Column {
            Text(
                stringResource(if (last == null) R.string.home_first_drill else R.string.home_last_drill, eventTitle(param.event)),
                style = MaterialTheme.typography.bodyMedium,
                color = Ink.Dim,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                FitText(
                    drillTitle(param),
                    style = MaterialTheme.typography.displayLarge,
                    maxHeight = height,
                    align = Alignment.CenterStart,
                    modifier = Modifier.weight(1f),
                )
                Target(
                    face, height,
                    stringResource(if (face == TargetFace.RAPID_FIRE) R.string.target_rapid else R.string.target_precision),
                )
            }
            last?.let { Text(summary(it), style = MaterialTheme.typography.bodyMedium, color = Ink.Dim) }
        }
        PrimaryButton(
            stringResource(R.string.home_repeat),
            onClick = { nav.open(Routes.range(param.encode())) },
            enabled = answer != null,
            minHeight = if (compact) 64.dp else 84.dp,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun summary(last: LastDrill): String {
    val inTime = stringResource(R.string.home_in_time, last.shotsInWindow, last.shotsExpected)
    val reaction = last.reactionMs ?: return inTime
    return stringResource(R.string.home_reaction, reaction / 1000) + ", " + inTime
}

@Composable
private fun Events(nav: NavHostController) {
    listOf(
        IssfEvent.RFPM to R.string.event_rfpm_sub,
        IssfEvent.STP to R.string.event_stp_sub,
        IssfEvent.CFP to R.string.event_cfp_sub,
        IssfEvent.SP to R.string.event_sp_sub,
        IssfEvent.DRY_FIRE to R.string.event_dry_fire_sub,
    ).forEach { (event, series) ->
        ListRow(onClick = { nav.open(Routes.scope(event.name)) }) {
            Text(eventTitle(event), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(stringResource(series), style = MaterialTheme.typography.headlineSmall, color = Ink.Dim)
        }
    }
}
