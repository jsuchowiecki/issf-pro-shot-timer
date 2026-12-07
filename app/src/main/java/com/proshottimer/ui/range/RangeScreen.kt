package com.proshottimer.ui.range

import android.Manifest
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.proshottimer.data.db.SettingsEntity
import com.proshottimer.ui.theme.LocalRangePalette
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
import androidx.compose.ui.platform.LocalConfiguration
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

    val settings by container.settings.flow().collectAsState(initial = SettingsEntity())

    // Screen must stay awake for the whole session (150 s / 240 s windows).
    val view = LocalView.current
    DisposableEffect(Unit) {
        val activity = view.context as android.app.Activity
        val window = activity.window
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.attributes = window.attributes.apply {
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            // A configuration change (dark mode, font scale, resize) recreates the
            // activity and disposes this composition; the session lives in the
            // AppContainer and must survive it. Only leaving range mode stops it.
            if (!activity.isChangingConfigurations) manager.stop()
        }
    }

    // Full brightness on sunlit benches (Settings, on by default).
    LaunchedEffect(settings.maxBrightness) {
        val window = (view.context as android.app.Activity).window
        window.attributes = window.attributes.apply {
            screenBrightness = if (settings.maxBrightness) {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
            } else {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }
    }

    // Read once per screen: a warning, not a live gauge.
    val batteryPercent = remember {
        (context.getSystemService(android.content.Context.BATTERY_SERVICE) as android.os.BatteryManager)
            .getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
    }
    val dndMissing = settings.silenceDuringSession &&
        !(context.getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager)
            .isNotificationPolicyAccessGranted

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

    val palette = if (settings.colorBlindPalette) RangeColors.ColorBlind else RangeColors.Standard
    val background = when (state.phase) {
        RangePhase.OPEN -> palette.open
        RangePhase.READY, RangePhase.TAIL -> palette.closed
        RangePhase.LOAD -> palette.load
        // Neutral, never confusable with the red/green signal states.
        RangePhase.REST, RangePhase.REVIEW, RangePhase.ARMED -> palette.rest
        RangePhase.PAUSED -> palette.paused
        else -> MaterialTheme.colorScheme.background
    }
    val ink = if (state.phase == RangePhase.OPEN) palette.onOpen else palette.onCue
    val armed = state.phase == RangePhase.ARMED
    // ATTENTION to the end of the late-shot tail: the shooter holds a loaded
    // pistol and looks at the target. Nothing here may act on a single tap.
    val live = state.phase == RangePhase.READY || state.phase == RangePhase.OPEN || state.phase == RangePhase.TAIL
    // A phone on its side has about 340 dp of height under the status bar: the
    // portrait stack (glyph, word, 96 sp countdown, controls) does not fit, and
    // the controls at the bottom get squashed to a sliver. Compact layout puts
    // the glyph beside the word and shrinks the countdown and the arm button.
    val compact = LocalConfiguration.current.screenHeightDp < COMPACT_HEIGHT_DP

    CompositionLocalProvider(LocalRangePalette provides palette) {
    // The color field itself stays full-bleed under the status/nav bars -
    // that's the authoritative EST-style signal and should fill the whole
    // screen. Only the readout/control Column needs safe-area padding.
    Box(Modifier.fillMaxSize().background(background).testTag("range_field")) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(if (compact) 12.dp else 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Progress: which series/rep of how many, and duel exposure count.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    stringResource(R.string.range_progress, state.seriesIndex + 1, state.seriesCount),
                    color = ink,
                    style = MaterialTheme.typography.titleLarge,
                )
                if (state.sighting) {
                    Text(
                        stringResource(R.string.range_sighting),
                        color = ink,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (state.exposureCount > 1) {
                    Text(
                        stringResource(R.string.range_exposure, state.exposureIndex + 1, state.exposureCount),
                        color = ink,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                if (btWarning) WarningBanner(stringResource(R.string.range_bt_warning))
                if (!micAvailable) WarningBanner(stringResource(R.string.range_cues_only))
                if (dndMissing) WarningBanner(stringResource(R.string.range_dnd_missing))
                if (batteryPercent in 1..19) WarningBanner(stringResource(R.string.range_low_battery, batteryPercent))
            }

            // The big readout: a shape, the phase word and the countdown. The
            // shape and word carry the state without colour vision (or through
            // tinted shooting glasses); the colour field carries it at a glance.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val glyph = stateGlyph(state.phase)
                val label = @Composable {
                    Text(
                        text = phaseLabel(state.phase, state.exposureIndex),
                        color = if (state.phase == RangePhase.READY) palette.readyAccent else ink,
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (compact) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        glyph?.let {
                            Text(it, color = ink, fontSize = 40.sp, modifier = Modifier.testTag("range_glyph"))
                        }
                        label()
                    }
                } else {
                    glyph?.let { Text(it, color = ink, fontSize = 72.sp, modifier = Modifier.testTag("range_glyph")) }
                    label()
                }
                // Nothing is counting while armed - showing a frozen number there
                // would read as a stalled timer.
                if (!armed) {
                    Text(
                        text = formatCountdown(state.phaseRemainingMs),
                        color = ink,
                        fontSize = if (compact) 72.sp else 96.sp,
                    )
                }
                if (state.phase == RangePhase.READY && state.readyPosition) {
                    Text(
                        stringResource(R.string.range_ready_45),
                        color = palette.readyAccent,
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (compact) 72.dp else 112.dp)
                            .testTag("range_begin"),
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
            } else if (live) {
                // Live series: every control needs a 1 s hold. A brushed thumb or
                // sleeve must never close a window early or pause it. Advance is
                // offered only in long windows (STP 150 s, precision), where
                // finishing early is a real use.
                val longWindow = (player.openWindow?.nominalDurationMs ?: 0L) >= ADVANCE_MIN_WINDOW_MS
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    HoldButton(
                        label = stringResource(R.string.range_hold_pause),
                        color = ink,
                        tag = "hold_pause",
                        onHeld = { player.pause() },
                        modifier = Modifier.weight(1f).height(72.dp),
                    )
                    if (state.phase == RangePhase.OPEN && longWindow) {
                        HoldButton(
                            label = stringResource(R.string.range_hold_advance),
                            color = ink,
                            tag = "hold_advance",
                            onHeld = { player.advance() },
                            modifier = Modifier.weight(1f).height(72.dp),
                        )
                    }
                    HoldButton(
                        label = stringResource(R.string.range_hold_stop),
                        color = ink,
                        tag = "hold_stop",
                        onHeld = { nav.popBackStack() },
                        modifier = Modifier.weight(1f).height(72.dp),
                    )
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
                    // Outside a series Advance only skips the load phase or a rest.
                    OutlinedButton(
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
                // Nothing of the aborted series is kept; the shooter fires it again or ends here.
                confirmButton = {
                    TextButton(onClick = { manager.repeatAbortedSeries() }) {
                        Text(stringResource(R.string.abort_repeat_series))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { nav.popBackStack() }) { Text(stringResource(R.string.abort_end_session)) }
                },
            )
        }
    }
    }
}

/** Windows at least this long show Advance while open (STP 150 s, precision). */
private const val ADVANCE_MIN_WINDOW_MS = 20_000L

/** Below this height (any phone in landscape, about 340-430 dp) the range screen uses its compact layout. */
private const val COMPACT_HEIGHT_DP = 480

/** How long a live-series control must be held. */
private const val HOLD_MS = 1_000

/**
 * A control that acts only after a continuous [HOLD_MS] press, with a fill that
 * shows the progress. Lifting early, or the gesture being cancelled (palm
 * rejection, a second finger, sliding off), does nothing.
 */
@Composable
private fun HoldButton(
    label: String,
    color: Color,
    tag: String,
    onHeld: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val currentOnHeld by rememberUpdatedState(onHeld)
    val shape = RoundedCornerShape(36.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .border(2.dp, color, shape)
            .drawBehind {
                drawRect(color.copy(alpha = 0.35f), size = Size(size.width * progress.value, size.height))
            }
            .testTag(tag)
            .semantics {
                role = Role.Button
                // Screen readers cannot hold; their long-press action acts directly.
                onLongClick(label) { currentOnHeld(); true }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val hold = scope.launch {
                        progress.snapTo(0f)
                        progress.animateTo(1f, tween(HOLD_MS, easing = LinearEasing))
                        currentOnHeld()
                    }
                    waitForUpOrCancellation()
                    hold.cancel()
                    scope.launch { progress.snapTo(0f) }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Inset from the pill's rounded ends, which would otherwise clip a wrapped label.
        Text(
            label,
            color = color,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}

/** A shape per state, so the state reads without colour: play = fire, square = stop. */
private fun stateGlyph(phase: RangePhase): String? = when (phase) {
    RangePhase.OPEN -> "\u25B6"
    RangePhase.READY, RangePhase.TAIL -> "\u25A0"
    else -> null
}

@Composable
private fun WarningBanner(text: String) {
    Surface(
        color = Color(0xCC000000),
        modifier = Modifier.padding(top = 8.dp),
    ) {
        Text(
            text,
            color = LocalRangePalette.current.readyAccent,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** READY before the first exposure is the ISSF "ATTENTION"; later duel exposures say READY. */
@Composable
private fun phaseLabel(phase: RangePhase, exposure: Int): String = stringResource(
    when (phase) {
        RangePhase.ARMED -> R.string.phase_armed
        RangePhase.LOAD -> R.string.phase_load
        RangePhase.READY -> if (exposure == 0) R.string.phase_attention else R.string.phase_ready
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
