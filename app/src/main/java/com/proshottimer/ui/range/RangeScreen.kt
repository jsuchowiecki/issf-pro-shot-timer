package com.proshottimer.ui.range

import android.Manifest
import android.content.pm.PackageManager
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.navigation.NavHostController
import com.proshottimer.R
import com.proshottimer.data.db.SettingsEntity
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.service.RangePhase
import com.proshottimer.ui.Routes
import com.proshottimer.ui.appContainer
import com.proshottimer.ui.common.ConfirmDialog
import com.proshottimer.ui.leave
import com.proshottimer.ui.review.ReviewSheet
import com.proshottimer.ui.theme.LocalRangePalette
import com.proshottimer.ui.theme.RangeColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The glanceable full-screen cue view. The color field IS the authoritative
 * timing signal: red = closed, green = open. See [RangeField] for how it is drawn.
 */
@Composable
fun RangeScreen(nav: NavHostController, scopeCode: String) {
    val container = appContainer()
    val manager = container.sessionManager
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()

    var started by remember { mutableStateOf(manager.isActive) }
    // Android closed the app during the session and now restores this screen, but the session is gone.
    // Starting a new one unasked would look like the old one, so go Home, where Progress has what was saved.
    var ranBefore by rememberSaveable { mutableStateOf(false) }
    val sessionLost = remember { ranBefore && !manager.isActive }
    LaunchedEffect(started) { if (started) ranBefore = true }
    LaunchedEffect(Unit) { if (sessionLost) nav.popBackStack(Routes.HOME, inclusive = false) }

    var permissionAsked by remember { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf(false) }
    var calibrationNudge by remember { mutableStateOf(false) }

    // A screen that was left at once stays composed while it fades out, and must not start a session then.
    fun inFront() = nav.currentDestination?.route == Routes.RANGE

    // "PROGRAM~<id>" runs a saved program; anything else is a ScopeParam code.
    suspend fun startSession(micPermitted: Boolean) {
        if (scopeCode.startsWith("PROGRAM~")) {
            val programId = scopeCode.removePrefix("PROGRAM~").toLongOrNull() ?: return
            val blocks = container.programs.blocks(programId).map { ScopeParam.decode(it.scopeCode) }
            if (blocks.isNotEmpty() && inFront()) manager.startProgram(blocks, micPermitted)
        } else if (inFront()) {
            manager.start(ScopeParam.decode(scopeCode), micPermitted)
        }
        started = true
    }

    // Mic denial degrades to cues-only, never blocks.
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        uiScope.launch { startSession(micPermitted = granted) }
    }

    fun requestPermissionsAndStart() {
        val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            uiScope.launch { startSession(micPermitted = true) }
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(scopeCode) {
        if (!started && !permissionAsked && !sessionLost) {
            permissionAsked = true
            // Dry-fire without a calibrated ambient floor floods the review with
            // false onsets - nudge once per uncalibrated state.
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

    // Screen must stay awake for the whole session (150 s / 240 s windows). A lit screen in front
    // also keeps the CPU and the microphone going; without it onAppBackgrounded ends or pauses the timing.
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
            Text(stringResource(R.string.range_preparing), style = MaterialTheme.typography.titleLarge)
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
            delay(1_200)
            nav.leave(Routes.RANGE)
        }
    }

    // A stray (gloved) tap must not kill a session: Stop and system back both
    // go through the same confirmation while the session is live.
    val sessionLive = state.phase != RangePhase.DONE && state.phase != RangePhase.ABORTED
    BackHandler(enabled = sessionLive) { confirmStop = true }
    if (confirmStop) {
        ConfirmDialog(
            title = stringResource(R.string.stop_confirm_title),
            // The series under review is not among the saved ones yet.
            text = stringResource(if (pending != null) R.string.stop_confirm_text_review else R.string.stop_confirm_text),
            confirm = stringResource(R.string.stop_confirm_end),
            dismiss = stringResource(R.string.stop_confirm_keep),
            onConfirm = {
                confirmStop = false
                nav.leave(Routes.RANGE)
            },
            onDismiss = { confirmStop = false },
        )
    }

    val palette = if (settings.colorBlindPalette) RangeColors.ColorBlind else RangeColors.Standard
    val longWindow = (player.openWindow?.nominalDurationMs ?: 0L) >= ADVANCE_MIN_WINDOW_MS

    CompositionLocalProvider(LocalRangePalette provides palette) {
    Box(Modifier.fillMaxSize()) {
        RangeField(
            state = state,
            warnings = buildList {
                if (btWarning) add(stringResource(R.string.range_bt_warning))
                if (!micAvailable) add(stringResource(R.string.range_cues_only))
                if (dndMissing) add(stringResource(R.string.range_dnd_missing))
                if (batteryPercent in 1..19) add(stringResource(R.string.range_low_battery, batteryPercent))
            },
            canAdvanceWindow = longWindow,
            onBegin = { player.beginSeries() },
            onPause = { player.pause() },
            onResume = { player.resume() },
            onAdvance = { player.advance() },
            onAskStop = { if (sessionLive) confirmStop = true else nav.leave(Routes.RANGE) },
            onStop = { nav.leave(Routes.RANGE) },
        )

        // Post-series feedback + correction, sharing the screen.
        pending?.let { p ->
            ReviewSheet(
                pending = p,
                manager = manager,
                onClosed = {
                    if (state.phase == RangePhase.DONE) nav.leave(Routes.RANGE)
                },
            )
        }
        AfterReviewGuard(reviewing = pending != null)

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
                    TextButton(onClick = { nav.leave(Routes.RANGE) }) { Text(stringResource(R.string.abort_end_session)) }
                },
            )
        }
    }
    }
}

/**
 * Swallows touches for a moment after the review has closed. Its buttons sit where Advance and
 * Stop appear next, and the second tap of a double tap on Save used to skip the whole rest.
 */
@Composable
internal fun AfterReviewGuard(reviewing: Boolean) {
    var guarding by remember { mutableStateOf(false) }
    LaunchedEffect(reviewing) {
        if (reviewing) {
            guarding = true
        } else if (guarding) {
            delay(AFTER_REVIEW_GUARD_MS)
            guarding = false
        }
    }
    if (guarding && !reviewing) {
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
            },
        )
    }
}

internal const val AFTER_REVIEW_GUARD_MS = 700L

/** Windows at least this long show Advance while open (STP 150 s, precision). */
private const val ADVANCE_MIN_WINDOW_MS = 20_000L

@Composable
private fun abortText(reason: String): String = stringResource(
    when (reason) {
        "abort_backgrounded" -> R.string.abort_backgrounded
        else -> R.string.abort_generic
    },
)
