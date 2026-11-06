package com.proshottimer.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.proshottimer.R
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.ui.Routes

/** One-tap-to-range-ready: event tiles are the whole home screen (spec 4.4). */
@Composable
fun HomeScreen(nav: NavHostController) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        EventTile(stringResource(R.string.event_rfpm), stringResource(R.string.event_rfpm_sub)) {
            nav.navigate(Routes.scope(IssfEvent.RFPM.name))
        }
        EventTile(stringResource(R.string.event_stp), stringResource(R.string.event_stp_sub)) {
            nav.navigate(Routes.scope(IssfEvent.STP.name))
        }
        EventTile(stringResource(R.string.event_cfp), stringResource(R.string.event_cfp_sub)) {
            nav.navigate(Routes.scope(IssfEvent.CFP.name))
        }
        EventTile(stringResource(R.string.event_sp), stringResource(R.string.event_sp_sub)) {
            nav.navigate(Routes.scope(IssfEvent.SP.name))
        }
        EventTile(stringResource(R.string.event_dry_fire), stringResource(R.string.event_dry_fire_sub)) {
            nav.navigate(Routes.scope(IssfEvent.DRY_FIRE.name))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { nav.navigate(Routes.PROGRAMS) }, modifier = Modifier.weight(1f).height(56.dp)) {
                Text(stringResource(R.string.home_programs))
            }
            OutlinedButton(onClick = { nav.navigate(Routes.HISTORY) }, modifier = Modifier.weight(1f).height(56.dp)) {
                Text(stringResource(R.string.home_history))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { nav.navigate(Routes.STATS) }, modifier = Modifier.weight(1f).height(56.dp)) {
                Text(stringResource(R.string.home_stats))
            }
            OutlinedButton(onClick = { nav.navigate(Routes.SETTINGS) }, modifier = Modifier.weight(1f).height(56.dp)) {
                Text(stringResource(R.string.home_settings))
            }
        }
    }
}

@Composable
private fun EventTile(title: String, subtitle: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(88.dp), // glove-friendly target size
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
        }
    }
}
