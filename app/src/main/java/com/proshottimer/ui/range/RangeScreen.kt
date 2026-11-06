package com.proshottimer.ui.range

import android.Manifest
import android.content.pm.PackageManager
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.navigation.NavHostController
import com.proshottimer.R
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.ui.Routes
import com.proshottimer.service.RangePhase
import com.proshottimer.ui.appContainer
import com.proshottimer.ui.review.ReviewSheet
import com.proshottimer.ui.theme.RangeColors
import kotlinx.coroutines.launch

/**
 * The glanceable full-screen cue view. The color field IS the authoritative
 * timing signal (spec 4.1): red = closed, green = open, red + amber = READY.
 */
@Composable
fun RangeScreen(nav: NavHostController, scopeCode: String) {
    val container = appContainer()
    val manager = container.sessionManager
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()

    var started by remember { mutableStateOf(manager.isActive) }
    var permissionAsked by remember { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf(false) }
    var calibrationNudge by remember { mutableStateOf(false) }

    // "PROGRAM~<id>" runs a saved program; anything else is a ScopeParam code.
    suspend fun startSession(micPermitted: Boolean) {
        if (scopeCode.startsWith("PROGRAM~")) {
            val programId = scopeCode.removePrefix("PROGRAM~").toLongOrNull() ?: return
            val blocks = container.programs.blocks(programId).map { ScopeParam.decode(it.scopeCode) }
            if (blocks.isNotEmpty()) manager.startProgram(blocks, micPermitted)
        } else {
            manager.start(ScopeParam.decode(scopeCode), micPermitted)
        }
        started = true
    }

    // Mic denial degrades to cues-only, never blocks (spec 7). Notification
    // permission (13+) rides along so the foreground-service chip is visible;
    // its result gates nothing.
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        uiScope.launch { startSession(grants[Manifest.permission.RECORD_AUDIO] == true) }
    }

    fun requestPermissionsAndStart() {
        val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val notifNeeded = android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (micGranted && !notifNeeded) {
            uiScope.launch { startSession(micPermitted = true) }
        } else {
            val perms = buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            permissionLauncher.launch(perms.toTypedArray())
        }
    }

    LaunchedEffect(scopeCode) {
        if (!started && !permissionAsked) {
            permissionAsked = true
            // Dry-fire without a calibrated ambient floor floods the review with
            // false onsets - nudge once per uncalibrated state (spec 7).
            val isDryFire = !scopeCode.startsWith("PROGRAM~") &&
                ScopeParam.decode(scopeCode).event == IssfEvent.DRY_FIRE
            if (isDryFire && !container.settings.get().dryCalibrated) {
                calibrationNudge = true
            } else {
                requestPermissionsAndStart()
            }
        }
    }

    if (calibrationNudge) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.calib_nudge_title)) },
            text = { Text(stringResource(R.string.calib_nudge_text)) },
            confirmButton = {
                TextButton(onClick = {
                    calibrationNudge = false
                    nav.navigate(Routes.SETTINGS)
                }) { Text(stringResource(R.string.calib_nudge_go)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    calibrationNudge = false
                    requestPermissionsAndStart()
                }) { Text(stringResource(R.string.calib_nudge_skip)) }
            },
        )
    }

    // Screen must stay awake for the whole session (150 s / 300 s windows).
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as android.app.Activity).window
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            manager.stop()
        }
    }

    val player = manager.player
    if (!started || player == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.range_preparing))
        }
        return
    }

    val state by player.state.collectAsState()
    val pending by manager.pendingReview.collectAsState()
    val btWarning by manager.bluetoothWarning.collectAsState()
    val micAvailable by manager.micAvailable.collectAsState()
    val abortReason by manager.abortReason.collectAsState()

    // Session over: leave range mode after a beat. (SessionComplete fires
    // shortly after the last review closes, so a check at close time misses.)
    LaunchedEffect(state.phase) {
        if (state.phase == RangePhase.DONE) {
            kotlinx.coroutines.delay(1_200)
            nav.popBackStack()
        }
    }

    // A stray (gloved) tap must not kill a session: Stop and system back both
    // go through the same confirmation while the session is live.
    val sessionLive = state.phase != RangePhase.DONE && state.phase != RangePhase.ABORTED
    BackHandler(enabled = sessionLive) { confirmStop = true }
    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text(stringResource(R.string.stop_confirm_title)) },
            text = { Text(stringResource(R.string.stop_confirm_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmStop = false
                    nav.popBackStack()
                }) { Text(stringResource(R.string.stop_confirm_end)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmStop = false }) {
                    Text(stringResource(R.string.stop_confirm_keep))
                }
            },
        )
    }

    val background = when (state.phase) {
        RangePhase.OPEN -> RangeColors.Open
        RangePhase.READY, RangePhase.TAIL -> RangeColors.Closed
        RangePhase.LOAD -> RangeColors.Load
        // Neutral, never confusable with the red/green signal states.
        RangePhase.REST, RangePhase.REVIEW, RangePhase.ARMED -> RangeColors.Rest
        RangePhase.PAUSED -> RangeColors.Paused
        else -> MaterialTheme.colorScheme.background
    }
    val armed = state.phase == RangePhase.ARMED

    // The color field itself stays full-bleed under the status/nav bars -
    // that's the authoritative EST-style signal and should fill the whole
    // screen. Only the readout/control Column needs safe-area padding.
    Box(Modifier.fillMaxSize().background(background)) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Progress: which series/rep of how many, and duel exposure count.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    stringResource(R.string.range_progress, state.seriesIndex + 1, state.seriesCount),
                    color = RangeColors.OnCue,
                    style = MaterialTheme.typography.titleLarge,
                )
                if (state.exposureCount > 1) {
                    Text(
                        stringResource(R.string.range_exposure, state.exposureIndex + 1, state.exposureCount),
                        color = RangeColors.OnCue,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                if (btWarning) WarningBanner(stringResource(R.string.range_bt_warning))
                if (!micAvailable) WarningBanner(stringResource(R.string.range_cues_only))
            }

            // The big readout: phase word + countdown, readable at arm's length.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = phaseLabel(state.phase),
                    color = if (state.phase == RangePhase.READY) RangeColors.ReadyAccent else RangeColors.OnCue,
                    style = MaterialTheme.typography.displaySmall,
                )
                // Nothing is counting while armed - showing a frozen number there
                // would read as a stalled timer.
                if (!armed) {
                    Text(
                        text = formatCountdown(state.phaseRemainingMs),
                        color = RangeColors.OnCue,
                        fontSize = 96.sp,
                    )
                }
                if (state.phase == RangePhase.READY) {
                    Text(
                        stringResource(R.string.range_ready_45),
                        color = RangeColors.ReadyAccent,
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            }

            // Controls: big, one-handed, glove-friendly.
            if (armed) {
                // Armed: one unmissable target for a gloved hand at arm's length,
                // with Stop still reachable but deliberately secondary.
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = { player.beginSeries() },
                        modifier = Modifier.fillMaxWidth().height(112.dp),
                    ) {
                        Text(
                            stringResource(R.string.range_begin_series),
                            style = MaterialTheme.typography.headlineMedium,
                        )
                    }
                    OutlinedButton(
                        onClick = { if (sessionLive) confirmStop = true else nav.popBackStack() },
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                    ) {
                        Text(stringResource(R.string.range_stop))
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { if (state.phase == RangePhase.PAUSED) player.resume() else player.pause() },
                        modifier = Modifier.weight(1f).height(64.dp),
                    ) {
                        Text(
                            stringResource(
                                if (state.phase == RangePhase.PAUSED) R.string.range_resume else R.string.range_pause,
                            ),
                        )
                    }
                    Button(
                        onClick = { player.advance() },
                        modifier = Modifier.weight(1f).height(64.dp),
                    ) {
                        Text(stringResource(R.string.range_advance))
                    }
                    OutlinedButton(
                        onClick = { if (sessionLive) confirmStop = true else nav.popBackStack() },
                        modifier = Modifier.weight(1f).height(64.dp),
                    ) {
                        Text(stringResource(R.string.range_stop))
                    }
                }
            }
        }

        // Post-series feedback + correction, sharing the screen (spec 11).
        pending?.let { p ->
            ReviewSheet(
                pending = p,
                manager = manager,
                onClosed = {
                    if (state.phase == RangePhase.DONE) nav.popBackStack()
                },
            )
        }

        abortReason?.let { reason ->
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.abort_title)) },
                text = { Text(abortText(reason)) },
                confirmButton = {
                    TextButton(onClick = { nav.popBackStack() }) { Text(stringResource(R.string.ok)) }
                },
            )
        }
    }
}

@Composable
private fun WarningBanner(text: String) {
    Surface(
        color = Color(0xCC000000),
        modifier = Modifier.padding(top = 8.dp),
    ) {
        Text(
            text,
            color = RangeColors.ReadyAccent,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun phaseLabel(phase: RangePhase): String = stringResource(
    when (phase) {
        RangePhase.ARMED -> R.string.phase_armed
        RangePhase.LOAD -> R.string.phase_load
        RangePhase.READY -> R.string.phase_ready
        RangePhase.OPEN -> R.string.phase_fire
        RangePhase.TAIL -> R.string.phase_closed
        RangePhase.REST -> R.string.phase_rest
        RangePhase.REVIEW -> R.string.phase_review
        RangePhase.PAUSED -> R.string.phase_paused
        RangePhase.DONE -> R.string.phase_done
        RangePhase.ABORTED -> R.string.phase_aborted
        RangePhase.IDLE -> R.string.phase_wait
    },
)

@Composable
private fun abortText(reason: String): String = stringResource(
    when (reason) {
        "abort_backgrounded" -> R.string.abort_backgrounded
        else -> R.string.abort_generic
    },
)

/** m:ss for long phases, s.t below one minute - always one glance. */
private fun formatCountdown(ms: Long): String {
    val totalSeconds = ms / 1000
    return if (totalSeconds >= 60) {
        "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
    } else {
        "%d.%d".format(totalSeconds, (ms % 1000) / 100)
    }
}
