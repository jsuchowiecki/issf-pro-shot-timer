package com.proshottimer.ui.settings

import android.app.NotificationManager
import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.RadioButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.proshottimer.domain.model.IssfRuleset

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.proshottimer.R
import com.proshottimer.data.db.SettingsEntity
import com.proshottimer.domain.detection.CaliberPreset
import com.proshottimer.domain.detection.ShotCalibration
import com.proshottimer.service.GuidedCalibration
import com.proshottimer.ui.appContainer
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen() {
    val container = appContainer()
    val settings by container.settings.flow().collectAsState(initial = SettingsEntity())
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val calibration = remember { GuidedCalibration(container.audioEngine) }
    var calibrating by remember { mutableStateOf(false) }
    var shotMessage by remember { mutableStateOf<String?>(null) }

    fun update(transform: (SettingsEntity) -> SettingsEntity) {
        scope.launch { container.settings.update(transform) }
    }

    fun calibrateAmbient(dryFire: Boolean) {
        calibrating = true
        scope.launch {
            calibration.ambientFloor()?.let { f ->
                container.settings.update {
                    if (dryFire) it.copy(dryNoiseFloorRms = f, dryCalibrated = true) else it.copy(noiseFloorRms = f)
                }
            }
            calibrating = false
        }
    }

    fun calibrateShots(dryFire: Boolean) {
        calibrating = true
        scope.launch {
            shotMessage = context.getString(R.string.settings_shots_quiet)
            val outcome = calibration.fromShots(dryFire) { heard ->
                shotMessage = context.getString(R.string.settings_shots_fire, heard, ShotCalibration.SHOTS)
            }
            if (outcome is GuidedCalibration.Outcome.Ready) {
                container.settings.update {
                    if (dryFire) {
                        it.copy(
                            dryNoiseFloorRms = outcome.noiseFloor, dryCalibrated = true,
                            dryFireSensitivity = outcome.sensitivity, dryShotLevel = outcome.usualLevel,
                        )
                    } else {
                        it.copy(
                            noiseFloorRms = outcome.noiseFloor,
                            micSensitivity = outcome.sensitivity, shotLevel = outcome.usualLevel,
                        )
                    }
                }
            }
            shotMessage = context.getString(
                when (outcome) {
                    is GuidedCalibration.Outcome.Ready -> R.string.settings_shots_done
                    GuidedCalibration.Outcome.NoMicrophone -> R.string.settings_shots_no_mic
                    GuidedCalibration.Outcome.TooFew -> R.string.settings_shots_too_few
                    GuidedCalibration.Outcome.TooQuiet -> R.string.settings_shots_too_quiet
                    GuidedCalibration.Outcome.Uneven -> R.string.settings_shots_uneven
                },
            )
            calibrating = false
        }
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineMedium)

        /* ------------------------------------------------ detection ------ */
        Text(stringResource(R.string.settings_detection), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.settings_sensitivity_hint), style = MaterialTheme.typography.bodySmall)

        // Local slider state, committed on release: writing to Room on every
        // drag event floods the DB and the thumb fights the flow's latency.
        var liveSens by remember(settings.micSensitivity) { mutableStateOf(settings.micSensitivity) }
        Text(stringResource(R.string.settings_mic_sensitivity, (liveSens * 100).toInt()))
        Slider(
            value = liveSens,
            onValueChange = { liveSens = it },
            onValueChangeFinished = { update { it.copy(micSensitivity = liveSens) } },
        )
        var drySens by remember(settings.dryFireSensitivity) { mutableStateOf(settings.dryFireSensitivity) }
        Text(stringResource(R.string.settings_dry_sensitivity, (drySens * 100).toInt()))
        Slider(
            value = drySens,
            onValueChange = { drySens = it },
            onValueChangeFinished = { update { it.copy(dryFireSensitivity = drySens) } },
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CaliberPreset.entries.forEach { preset ->
                FilterChip(
                    selected = settings.caliberPreset == preset.name,
                    onClick = {
                        update {
                            if (preset == CaliberPreset.DRY_FIRE) {
                                it.copy(caliberPreset = preset.name, dryFireSensitivity = preset.defaultSensitivity)
                            } else {
                                it.copy(caliberPreset = preset.name, micSensitivity = preset.defaultSensitivity)
                            }
                        }
                    },
                    label = { Text(caliberLabel(preset)) },
                )
            }
        }

        // Stacked full-width: the labels are long in both languages and the
        // side-by-side layout wrapped awkwardly.
        OutlinedButton(
            onClick = { calibrateAmbient(dryFire = false) },
            enabled = !calibrating,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(if (calibrating) R.string.settings_calibrating else R.string.settings_calibrate_live))
        }
        OutlinedButton(
            onClick = { calibrateAmbient(dryFire = true) },
            enabled = !calibrating,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(if (calibrating) R.string.settings_calibrating else R.string.settings_calibrate_dry))
        }
        Text(stringResource(R.string.settings_shots_hint), style = MaterialTheme.typography.bodySmall)
        listOf(
            Triple(false, R.string.settings_shots_live, settings.shotLevel),
            Triple(true, R.string.settings_shots_dry, settings.dryShotLevel),
        ).forEach { (dryFire, label, level) ->
            OutlinedButton(
                onClick = { calibrateShots(dryFire) },
                enabled = !calibrating,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(label)) }
            if (level != null) {
                TextButton(
                    onClick = { update { if (dryFire) it.copy(dryShotLevel = null) else it.copy(shotLevel = null) } },
                    enabled = !calibrating,
                ) { Text(stringResource(R.string.settings_shots_forget)) }
            }
        }
        shotMessage?.let {
            Text(
                it,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        StepperRow(
            label = stringResource(R.string.settings_refractory, settings.refractoryMs),
            onDec = { update { it.copy(refractoryMs = (it.refractoryMs - 25).coerceAtLeast(50)) } },
            onInc = { update { it.copy(refractoryMs = (it.refractoryMs + 25).coerceAtMost(600)) } },
        )
        Text(stringResource(R.string.settings_refractory_hint), style = MaterialTheme.typography.bodySmall)

        HorizontalDivider()

        /* ----------------------------------------------------- cues ------ */
        Text(stringResource(R.string.settings_cues), style = MaterialTheme.typography.titleLarge)
        ToggleRow(stringResource(R.string.settings_audio_cues), settings.audioCues) { v ->
            update { it.copy(audioCues = v) }
        }
        ToggleRow(stringResource(R.string.settings_haptic_cues), settings.hapticCues) { v ->
            update { it.copy(hapticCues = v) }
        }
        ToggleRow(stringResource(R.string.settings_max_volume), settings.maxVolumeOverride) { v ->
            update { it.copy(maxVolumeOverride = v) }
        }
        Text(stringResource(R.string.settings_cues_hint), style = MaterialTheme.typography.bodySmall)

        HorizontalDivider()

        /* ---------------------------------------------------- rules ------ */
        Text(stringResource(R.string.settings_rules), style = MaterialTheme.typography.titleLarge)
        listOf(
            IssfRuleset.ISSF_2025 to R.string.settings_ruleset_2025,
            IssfRuleset.ISSF_2023 to R.string.settings_ruleset_2023,
        ).forEach { (ruleset, labelRes) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().testTag("ruleset_${ruleset.name}"),
            ) {
                RadioButton(
                    selected = IssfRuleset.parse(settings.issfRuleset) == ruleset,
                    onClick = { update { it.copy(issfRuleset = ruleset.name) } },
                )
                Text(stringResource(labelRes), style = MaterialTheme.typography.bodyLarge)
            }
        }
        ToggleRow(stringResource(R.string.settings_sighting), settings.sightingSeries) { v ->
            update { it.copy(sightingSeries = v) }
        }
        Text(stringResource(R.string.settings_rules_hint), style = MaterialTheme.typography.bodySmall)

        HorizontalDivider()

        /* ---------------------------------------------- range screen ------ */
        Text(stringResource(R.string.settings_range_screen), style = MaterialTheme.typography.titleLarge)
        ToggleRow(stringResource(R.string.settings_color_blind), settings.colorBlindPalette) { v ->
            update { it.copy(colorBlindPalette = v) }
        }
        ToggleRow(stringResource(R.string.settings_max_brightness), settings.maxBrightness) { v ->
            update { it.copy(maxBrightness = v) }
        }
        ToggleRow(stringResource(R.string.settings_silence), settings.silenceDuringSession) { v ->
            update { it.copy(silenceDuringSession = v) }
            val nm = context.getSystemService(NotificationManager::class.java)
            if (v && !nm.isNotificationPolicyAccessGranted) {
                // Android grants Do Not Disturb control only from its own settings page.
                context.startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        Text(stringResource(R.string.settings_silence_hint), style = MaterialTheme.typography.bodySmall)

        HorizontalDivider()

        /* --------------------------------------------------- timing ------ */
        Text(stringResource(R.string.settings_timing), style = MaterialTheme.typography.titleLarge)
        StepperRow(
            label = stringResource(R.string.settings_ready_interval, settings.readyIntervalMs / 1000.0),
            onDec = { update { it.copy(readyIntervalMs = (it.readyIntervalMs - 500).coerceAtLeast(3_000)) } },
            onInc = { update { it.copy(readyIntervalMs = (it.readyIntervalMs + 500).coerceAtMost(15_000)) } },
        )
        ToggleRow(stringResource(R.string.settings_ready_jitter), settings.readyJitterEnabled) { v ->
            update { it.copy(readyJitterEnabled = v) }
        }
        ToggleRow(stringResource(R.string.settings_load_phase), settings.loadPhaseEnabled) { v ->
            update { it.copy(loadPhaseEnabled = v) }
        }
        if (settings.loadPhaseEnabled) {
            StepperRow(
                label = stringResource(R.string.settings_load_phase_length, settings.loadPhaseMs / 1000),
                onDec = { update { it.copy(loadPhaseMs = (it.loadPhaseMs - 10_000).coerceAtLeast(10_000)) } },
                onInc = { update { it.copy(loadPhaseMs = (it.loadPhaseMs + 10_000).coerceAtMost(300_000)) } },
            )
        }
        StepperRow(
            label = stringResource(R.string.settings_rest, settings.interSeriesRestMs / 1000),
            onDec = { update { it.copy(interSeriesRestMs = (it.interSeriesRestMs - 10_000).coerceAtLeast(5_000)) } },
            onInc = { update { it.copy(interSeriesRestMs = (it.interSeriesRestMs + 10_000).coerceAtMost(300_000)) } },
        )

        HorizontalDivider()

        /* ------------------------------------------------- language ------ */
        Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to R.string.lang_system, "en" to R.string.lang_en, "pl" to R.string.lang_pl)
                .forEach { (code, labelRes) ->
                    FilterChip(
                        selected = settings.language == code,
                        onClick = {
                            update { it.copy(language = code) }
                            AppCompatDelegate.setApplicationLocales(
                                if (code == "system") LocaleListCompat.getEmptyLocaleList()
                                else LocaleListCompat.forLanguageTags(code),
                            )
                        },
                        label = { Text(stringResource(labelRes)) },
                    )
                }
        }
    }
}

@Composable
private fun caliberLabel(preset: CaliberPreset): String = stringResource(
    when (preset) {
        CaliberPreset.RIMFIRE_22 -> R.string.caliber_22
        CaliberPreset.CENTRE_FIRE -> R.string.caliber_centre
        CaliberPreset.DRY_FIRE -> R.string.caliber_dry
    },
)

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    // The whole row toggles, label included: the switch alone is a small target.
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun StepperRow(label: String, onDec: () -> Unit, onInc: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onDec) { Text("-") }
            OutlinedButton(onClick = onInc) { Text("+") }
        }
    }
}
