package com.proshottimer.ui.settings

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.navigation.NavHostController
import com.proshottimer.R
import com.proshottimer.audio.BluetoothRoute
import com.proshottimer.audio.RangeVoice
import com.proshottimer.data.db.SettingsEntity
import com.proshottimer.domain.detection.CaliberPreset
import com.proshottimer.domain.detection.ShotCalibration
import com.proshottimer.domain.detection.SoundDelay
import com.proshottimer.domain.model.IssfRuleset
import com.proshottimer.service.GuidedCalibration
import com.proshottimer.service.RangeCommand
import com.proshottimer.service.SoundDelayCheck
import com.proshottimer.ui.appContainer
import com.proshottimer.ui.back
import com.proshottimer.ui.common.Choice
import com.proshottimer.ui.common.ScreenTitle
import com.proshottimer.ui.common.SecondaryButton
import com.proshottimer.ui.common.SectionTitle
import com.proshottimer.ui.common.Stepper
import com.proshottimer.ui.common.stepped
import com.proshottimer.ui.theme.Ink
import com.proshottimer.ui.theme.Space
import kotlinx.coroutines.launch

private val REFRACTORY_MS = 50L..600L
private val READY_MS = 3_000L..15_000L
private val LOAD_MS = 10_000L..300_000L
private val REST_MS = 5_000L..300_000L

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(nav: NavHostController) {
    val container = appContainer()
    val stored by remember { container.settings.flow() }.collectAsState(initial = null)
    // Nothing until they are read: switches must not flip from the defaults in front of the user.
    val settings = stored ?: return
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val calibration = remember { GuidedCalibration(container.audioEngine) }
    var calibrating by remember { mutableStateOf(false) }
    var ambientMessage by remember { mutableStateOf<Int?>(null) }
    var shotMessage by remember { mutableStateOf<String?>(null) }

    // The first calibration often comes before the first session, which is where the app used to ask.
    var whenAnswered by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val askForMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        whenAnswered?.invoke(granted)
        whenAnswered = null
    }

    fun withMicrophone(use: (allowed: Boolean) -> Unit) {
        val permission = Manifest.permission.RECORD_AUDIO
        if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) {
            use(true)
        } else {
            whenAnswered = use
            askForMicrophone.launch(permission)
        }
    }

    // Android mutes the microphone of an app once the screen goes dark, and five shots can take a minute.
    val view = LocalView.current
    DisposableEffect(calibrating) {
        view.keepScreenOn = calibrating
        onDispose { view.keepScreenOn = false }
    }

    fun update(transform: (SettingsEntity) -> SettingsEntity) {
        // Not tied to this screen: a change made just before leaving it must still be stored.
        container.appScope.launch { container.settings.update(transform) }
    }

    fun calibrateAmbient(dryFire: Boolean) = withMicrophone { allowed ->
        calibrating = true
        shotMessage = null
        scope.launch {
            ambientMessage = R.string.settings_shots_quiet
            val floor = if (allowed) calibration.ambientFloor() else null
            if (floor != null) {
                container.settings.update {
                    if (dryFire) it.copy(dryNoiseFloorRms = floor, dryCalibrated = true) else it.copy(noiseFloorRms = floor)
                }
            }
            ambientMessage = if (floor != null) R.string.settings_ambient_done else R.string.settings_shots_no_mic
            calibrating = false
        }
    }

    fun calibrateShots(dryFire: Boolean) = withMicrophone { allowed ->
        calibrating = true
        ambientMessage = null
        scope.launch {
            shotMessage = context.getString(R.string.settings_shots_quiet)
            val outcome = if (!allowed) GuidedCalibration.Outcome.NoMicrophone else calibration.fromShots(dryFire) { heard ->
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

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
    ScreenTitle(stringResource(R.string.settings_title), onBack = { nav.back() })
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = Space.l, end = Space.l, bottom = Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {

        /* ------------------------------------------------ detection ------ */
        SectionTitle(stringResource(R.string.settings_detection))
        Text(stringResource(R.string.settings_sensitivity_hint), style = MaterialTheme.typography.bodySmall, color = Ink.Dim)

        // Local slider state, committed on release: writing to Room on every
        // drag event floods the DB and the thumb fights the flow's latency.
        val liveSensName = stringResource(R.string.settings_mic_sensitivity_name)
        var liveSens by remember(settings.micSensitivity) { mutableStateOf(settings.micSensitivity) }
        Text(stringResource(R.string.settings_mic_sensitivity, (liveSens * 100).toInt()), style = MaterialTheme.typography.bodyLarge)
        Slider(
            value = liveSens,
            onValueChange = { liveSens = it },
            onValueChangeFinished = { update { it.copy(micSensitivity = liveSens) } },
            modifier = Modifier.semantics { contentDescription = liveSensName },
        )
        val drySensName = stringResource(R.string.settings_dry_sensitivity_name)
        var drySens by remember(settings.dryFireSensitivity) { mutableStateOf(settings.dryFireSensitivity) }
        Text(stringResource(R.string.settings_dry_sensitivity, (drySens * 100).toInt()), style = MaterialTheme.typography.bodyLarge)
        Slider(
            value = drySens,
            onValueChange = { drySens = it },
            onValueChangeFinished = { update { it.copy(dryFireSensitivity = drySens) } },
            modifier = Modifier.semantics { contentDescription = drySensName },
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            CaliberPreset.entries.forEach { preset ->
                Choice(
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
                    text = caliberLabel(preset),
                )
            }
        }

        // Stacked full-width: the labels are long in both languages and the
        // side-by-side layout wrapped awkwardly.
        listOf(false to R.string.settings_calibrate_live, true to R.string.settings_calibrate_dry).forEach { (dryFire, label) ->
            SecondaryButton(
                stringResource(label),
                onClick = { calibrateAmbient(dryFire) },
                enabled = !calibrating,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        ambientMessage?.let {
            Text(
                stringResource(it),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Text(stringResource(R.string.settings_shots_hint), style = MaterialTheme.typography.bodySmall, color = Ink.Dim)
        listOf(
            Triple(false, R.string.settings_shots_live, settings.shotLevel),
            Triple(true, R.string.settings_shots_dry, settings.dryShotLevel),
        ).forEach { (dryFire, label, level) ->
            SecondaryButton(
                stringResource(label),
                onClick = { calibrateShots(dryFire) },
                enabled = !calibrating,
                modifier = Modifier.fillMaxWidth(),
            )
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
        Stepper(
            stringResource(R.string.settings_refractory), "${settings.refractoryMs}",
            onLess = { update { it.copy(refractoryMs = stepped(it.refractoryMs.toLong(), -25, REFRACTORY_MS).toInt()) } },
            onMore = { update { it.copy(refractoryMs = stepped(it.refractoryMs.toLong(), 25, REFRACTORY_MS).toInt()) } },
            canLess = settings.refractoryMs > REFRACTORY_MS.first,
            canMore = settings.refractoryMs < REFRACTORY_MS.last,
        )
        Text(stringResource(R.string.settings_refractory_hint), style = MaterialTheme.typography.bodySmall, color = Ink.Dim)

        HorizontalDivider(color = Ink.Line)

        /* ----------------------------------------------------- cues ------ */
        SectionTitle(stringResource(R.string.settings_cues))
        ToggleRow(stringResource(R.string.settings_audio_cues), settings.audioCues) { v ->
            update { it.copy(audioCues = v) }
        }
        ToggleRow(stringResource(R.string.settings_haptic_cues), settings.hapticCues) { v ->
            update { it.copy(hapticCues = v) }
        }
        ToggleRow(stringResource(R.string.settings_max_volume), settings.maxVolumeOverride) { v ->
            update { it.copy(maxVolumeOverride = v) }
        }
        Text(stringResource(R.string.settings_cues_hint), style = MaterialTheme.typography.bodySmall, color = Ink.Dim)
        ToggleRow(stringResource(R.string.settings_spoken), settings.spokenCommands) { v ->
            update { it.copy(spokenCommands = v) }
        }
        Text(stringResource(R.string.settings_spoken_hint), style = MaterialTheme.typography.bodySmall, color = Ink.Dim)
        if (settings.spokenCommands) VoiceCheck(settings.language)
        BluetoothLead(settings.bluetoothLeadMs, enabled = !calibrating, ::withMicrophone, onBusy = { calibrating = it }) { lead ->
            update { it.copy(bluetoothLeadMs = lead(it.bluetoothLeadMs)) }
        }

        HorizontalDivider(color = Ink.Line)

        /* ---------------------------------------------------- rules ------ */
        SectionTitle(stringResource(R.string.settings_rules))
        listOf(
            IssfRuleset.ISSF_2025 to R.string.settings_ruleset_2025,
            IssfRuleset.ISSF_2023 to R.string.settings_ruleset_2023,
        ).forEach { (ruleset, labelRes) ->
            val chosen = IssfRuleset.parse(settings.issfRuleset) == ruleset
            // The whole row selects, label included.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.m),
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = chosen, role = Role.RadioButton) { update { it.copy(issfRuleset = ruleset.name) } }
                    .heightIn(min = Space.touch)
                    .testTag("ruleset_${ruleset.name}"),
            ) {
                RadioButton(selected = chosen, onClick = null)
                Text(stringResource(labelRes), style = MaterialTheme.typography.bodyLarge)
            }
        }
        ToggleRow(stringResource(R.string.settings_sighting), settings.sightingSeries) { v ->
            update { it.copy(sightingSeries = v) }
        }
        Text(stringResource(R.string.settings_rules_hint), style = MaterialTheme.typography.bodySmall, color = Ink.Dim)

        HorizontalDivider(color = Ink.Line)

        /* ---------------------------------------------- range screen ------ */
        SectionTitle(stringResource(R.string.settings_range_screen))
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
        Text(stringResource(R.string.settings_silence_hint), style = MaterialTheme.typography.bodySmall, color = Ink.Dim)

        HorizontalDivider(color = Ink.Line)

        /* --------------------------------------------------- timing ------ */
        SectionTitle(stringResource(R.string.settings_timing))
        Stepper(
            stringResource(R.string.settings_ready_interval), "%.1f".format(settings.readyIntervalMs / 1000.0),
            onLess = { update { it.copy(readyIntervalMs = stepped(it.readyIntervalMs, -500, READY_MS)) } },
            onMore = { update { it.copy(readyIntervalMs = stepped(it.readyIntervalMs, 500, READY_MS)) } },
            canLess = settings.readyIntervalMs > READY_MS.first,
            canMore = settings.readyIntervalMs < READY_MS.last,
        )
        ToggleRow(stringResource(R.string.settings_ready_jitter), settings.readyJitterEnabled) { v ->
            update { it.copy(readyJitterEnabled = v) }
        }
        ToggleRow(stringResource(R.string.settings_load_phase), settings.loadPhaseEnabled) { v ->
            update { it.copy(loadPhaseEnabled = v) }
        }
        if (settings.loadPhaseEnabled) {
            Stepper(
                stringResource(R.string.settings_load_phase_length), "${settings.loadPhaseMs / 1000}",
                onLess = { update { it.copy(loadPhaseMs = stepped(it.loadPhaseMs, -10_000, LOAD_MS)) } },
                onMore = { update { it.copy(loadPhaseMs = stepped(it.loadPhaseMs, 10_000, LOAD_MS)) } },
                canLess = settings.loadPhaseMs > LOAD_MS.first,
                canMore = settings.loadPhaseMs < LOAD_MS.last,
            )
        }
        Stepper(
            stringResource(R.string.settings_rest), "${settings.interSeriesRestMs / 1000}",
            onLess = { update { it.copy(interSeriesRestMs = stepped(it.interSeriesRestMs, -10_000, REST_MS)) } },
            onMore = { update { it.copy(interSeriesRestMs = stepped(it.interSeriesRestMs, 10_000, REST_MS)) } },
            canLess = settings.interSeriesRestMs > REST_MS.first,
            canMore = settings.interSeriesRestMs < REST_MS.last,
        )

        HorizontalDivider(color = Ink.Line)

        /* ------------------------------------------------- language ------ */
        SectionTitle(stringResource(R.string.settings_language))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            listOf("system" to R.string.lang_system, "en" to R.string.lang_en, "pl" to R.string.lang_pl)
                .forEach { (code, labelRes) ->
                    Choice(
                        selected = settings.language == code,
                        onClick = {
                            scope.launch {
                                // Stored first: the new language restarts the screen, which reads the setting again.
                                container.settings.update { it.copy(language = code) }
                                AppCompatDelegate.setApplicationLocales(
                                    if (code == "system") LocaleListCompat.getEmptyLocaleList()
                                    else LocaleListCompat.forLanguageTags(code),
                                )
                            }
                        },
                        text = stringResource(labelRes),
                    )
                }
        }

        HorizontalDivider(color = Ink.Line)

        // Google Play wants the policy inside the app too. As text it can be read on a range without signal.
        var showPrivacy by remember { mutableStateOf(false) }
        SecondaryButton(
            stringResource(R.string.privacy_title),
            onClick = { showPrivacy = true },
            modifier = Modifier.fillMaxWidth(),
        )
        if (showPrivacy) PrivacyPolicy(onClose = { showPrivacy = false })
    }
    }
}

@Composable
private fun PrivacyPolicy(onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(stringResource(R.string.privacy_title)) },
    text = {
        Text(
            stringResource(
                R.string.privacy_text,
                stringResource(R.string.publisher_name),
                stringResource(R.string.publisher_email),
            ),
            modifier = Modifier.verticalScroll(rememberScrollState()),
        )
    },
    confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.privacy_close)) } },
)

@Composable
private fun caliberLabel(preset: CaliberPreset): String = stringResource(
    when (preset) {
        CaliberPreset.RIMFIRE_22 -> R.string.caliber_22
        CaliberPreset.CENTRE_FIRE -> R.string.caliber_centre
        CaliberPreset.DRY_FIRE -> R.string.caliber_dry
    },
)

/** Whether the phone can speak the app's language, with a way to hear it or to add the voice. */
@Composable
private fun VoiceCheck(language: String) {
    val context = LocalContext.current
    val voice = remember(language) { RangeVoice(context, language) }
    DisposableEffect(voice) { onDispose { voice.close() } }
    val status by voice.status.collectAsState()
    if (status == RangeVoice.Status.MISSING) {
        Text(
            stringResource(R.string.settings_voice_missing),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        SecondaryButton(
            stringResource(R.string.settings_voice_install),
            onClick = {
                // Not every speech engine has this page; the system's own one then lists the engines.
                listOf(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA, "com.android.settings.TTS_SETTINGS").any { action ->
                    runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        SecondaryButton(
            stringResource(R.string.settings_voice_listen),
            onClick = { voice.say(RangeCommand.ATTENTION) },
            enabled = status == RangeVoice.Status.READY,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun BluetoothLead(
    leadMs: Long,
    enabled: Boolean,
    withMicrophone: ((Boolean) -> Unit) -> Unit,
    onBusy: (Boolean) -> Unit,
    onChange: ((Long) -> Long) -> Unit,
) {
    val container = appContainer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val route = remember { BluetoothRoute(context) }
    DisposableEffect(route) {
        route.watch()
        onDispose { route.unwatch() }
    }
    val connected by route.active.collectAsState()
    var message by remember { mutableStateOf<String?>(null) }

    Stepper(
        stringResource(R.string.settings_bt_lead), "$leadMs",
        onLess = { onChange { (it - 10).coerceAtLeast(0) } },
        onMore = { onChange { (it + 10).coerceAtMost(SoundDelay.MAX_MS) } },
        canLess = leadMs > 0,
        canMore = leadMs < SoundDelay.MAX_MS,
    )
    Text(stringResource(R.string.settings_bt_lead_hint), style = MaterialTheme.typography.bodySmall, color = Ink.Dim)
    SecondaryButton(
        stringResource(R.string.settings_bt_measure),
        onClick = {
            if (!connected) {
                message = context.getString(R.string.settings_bt_connect)
            } else withMicrophone { allowed ->
                if (!allowed) message = context.getString(R.string.settings_shots_no_mic) else scope.launch {
                    onBusy(true)
                    message = context.getString(R.string.settings_bt_measuring)
                    val delayMs = SoundDelayCheck(container.audioEngine).measure()
                    if (delayMs != null) onChange { delayMs }
                    message = delayMs?.let { context.getString(R.string.settings_bt_measured, it.toInt()) }
                        ?: context.getString(R.string.settings_bt_not_heard)
                    onBusy(false)
                }
            }
        },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    )
    message?.let {
        Text(
            it,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    // The whole row toggles, label included: the switch alone is a small target.
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Space.touch)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}
