package com.proshottimer.service

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.proshottimer.audio.AudioEngine
import com.proshottimer.audio.CueTones
import com.proshottimer.audio.BluetoothRoute
import com.proshottimer.audio.RangeVoice
import com.proshottimer.data.db.SettingsEntity
import com.proshottimer.data.repo.CorrectedShot
import com.proshottimer.data.repo.RawOnset
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.data.repo.SettingsRepository
import com.proshottimer.data.repo.TrainingRepository
import com.proshottimer.domain.analysis.FeedbackComputer
import com.proshottimer.domain.analysis.SeriesAnalyzer
import com.proshottimer.domain.analysis.SeriesFeedback
import com.proshottimer.domain.detection.CueToneBlanking
import com.proshottimer.domain.detection.DetectorConfig
import com.proshottimer.domain.detection.ShotSelector
import com.proshottimer.domain.engine.ScheduleBuilder
import com.proshottimer.domain.engine.SessionPlanner
import com.proshottimer.domain.engine.WindowInfo
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesSpec
import com.proshottimer.domain.model.ShotSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A finished series waiting for review/correction on the post-series screen. */
data class PendingSeries(
    val seriesIndex: Int,
    val spec: SeriesSpec,
    /** Windows on the schedule timeline. */
    val windows: List<WindowInfo>,
    /** Every sound detected, series-local ms (0 = first window open). Audit trail, never edited. */
    val rawOnsets: List<RawOnset>,
    /** Working corrected set, series-local ms. */
    val corrected: List<CorrectedShot>,
    /** Sounds that may have been shots. They count only once the shooter says they are. */
    val uncertain: List<CorrectedShot>,
    val feedback: SeriesFeedback,
    val micWasAvailable: Boolean,
    /** Audio that never arrived; a shot fired then cannot have been detected. */
    val audioLostMs: Long = 0,
)

/**
 * Owns the whole live training session: schedule, player, detection, audio
 * focus, persistence handoff. Lives in the AppContainer so it survives
 * activity recreation; ViewModels only observe and forward intents.
 */
class TrainingSessionManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val audioEngine: AudioEngine,
    private val trainingRepo: TrainingRepository,
    private val settingsRepo: SettingsRepository,
) {
    var player: SessionPlayer? = null
        private set
    private var detection: ShotDetectionController? = null
    private var detectorConfig: DetectorConfig? = null
    private var micWatch: Job? = null
    private var voice: RangeVoice? = null
    private var routeWatch: Job? = null
    private val bluetooth = BluetoothRoute(context)

    private val _pendingReview = MutableStateFlow<PendingSeries?>(null)
    val pendingReview: StateFlow<PendingSeries?> = _pendingReview.asStateFlow()

    private val _bluetoothWarning = MutableStateFlow(false)
    val bluetoothWarning: StateFlow<Boolean> = _bluetoothWarning.asStateFlow()

    private val _micAvailable = MutableStateFlow(true)
    val micAvailable: StateFlow<Boolean> = _micAvailable.asStateFlow()

    private val _abortReason = MutableStateFlow<String?>(null)
    val abortReason: StateFlow<String?> = _abortReason.asStateFlow()

    var sessionDbId: Long? = null
        private set
    private var settings: SettingsEntity = SettingsEntity()
    private var focusRequest: AudioFocusRequest? = null

    /** Per-series provenance so program sessions save with the right event/scope. */
    private var seriesEvents: List<IssfEvent> = emptyList()
    private var seriesScopeLabels: List<String> = emptyList()

    val isActive: Boolean get() = player != null

    /**
     * Goes up with every [stop], and with every start that gets going. A start spans several
     * database reads; one that was overtaken by a stop or by a newer start must not go on.
     */
    @Volatile
    private var stops = 0

    /** @param micPermitted RECORD_AUDIO granted; false = cues-only mode. */
    suspend fun start(param: ScopeParam, micPermitted: Boolean) {
        val stopsBefore = stops
        val timing = settingsRepo.timingConfig(settingsRepo.get(), param.event == IssfEvent.DRY_FIRE)
        val plan = SessionPlanner.plan(param.event, param.scope, timing.sightingSeries, timing.ruleset)
        startPlan(
            plan = plan.map { param.event to it },
            scopeLabel = param.encode(),
            dryFire = param.event == IssfEvent.DRY_FIRE,
            micPermitted = micPermitted,
            stopsBefore = stopsBefore,
        )
    }

    /**
     * Runs a program: block plans concatenated into ONE schedule, so the
     * inter-series rest doubles as the "next block" transition. Dry-fire
     * detector settings apply only when every block is dry-fire (mixed
     * programs use the live-fire preset; see docs/ARCHITECTURE.md).
     */
    suspend fun startProgram(blocks: List<ScopeParam>, micPermitted: Boolean) {
        val stopsBefore = stops
        // Programs are drills: no sighting series, but the rulebook edition still decides lengths.
        val ruleset = settingsRepo.timingConfig(settingsRepo.get(), forDryFire = false).ruleset
        val plans = blocks.map { b -> b to SessionPlanner.plan(b.event, b.scope, sighting = false, ruleset = ruleset) }
        val plan = plans.flatMap { (b, specs) -> specs.map { b.event to it } }
        val labels = plans.flatMap { (b, specs) -> specs.map { b.encode() } }
        startPlan(plan, scopeLabel = null, dryFire = blocks.all { it.event == IssfEvent.DRY_FIRE }, micPermitted, stopsBefore, labels)
    }

    private suspend fun startPlan(
        plan: List<Pair<IssfEvent, SeriesSpec>>,
        scopeLabel: String?,
        dryFire: Boolean,
        micPermitted: Boolean,
        stopsBefore: Int,
        labels: List<String>? = null,
    ) = withContext(NonCancellable + Dispatchers.Main.immediate) {
        // On the main thread, where stop() is called too, so that a stop falls between two reads and not into
        // the middle of opening the audio. Not cancellable: it ends at the checks below, never halfway.
        val stored = settingsRepo.get()
        if (stops != stopsBefore) return@withContext
        stop() // defensive: never two sessions at once
        val stopsNow = stops
        settings = stored
        _abortReason.value = null
        seriesEvents = plan.map { it.first }
        seriesScopeLabels = labels ?: List(plan.size) { scopeLabel ?: "" }

        val schedule = ScheduleBuilder.build(
            plan.map { it.second },
            settingsRepo.timingConfig(settings, dryFire),
            seed = System.nanoTime(), // jitter seed; determinism only matters in tests
        )

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        bluetooth.watch()
        val leadMs = settings.bluetoothLeadMs
        routeWatch = scope.launch {
            bluetooth.active.collect { _bluetoothWarning.value = it && settings.audioCues && leadMs == 0L }
        }
        requestAudioFocus(audioManager)
        applyMaxVolume(audioManager)

        audioEngine.openOutput()
        // Dry fire has nothing to load or unload.
        voice = if (settings.spokenCommands) RangeVoice(context, settings.language) else null
        val cueSink = AudioHapticCueSink(context, audioEngine, settings, voice, dryFire)
        // The phone's own speaker is never early: a tone before the close would pass for a shot in time.
        val p = SessionPlayer(schedule, scope, cueSink, audioLeadMs = { if (bluetooth.active.value) leadMs else 0 })
        player = p

        val det = ShotDetectionController(audioEngine, scope)
        detection = det

        val sessionId = trainingRepo.startSession(System.currentTimeMillis())
        if (stops != stopsNow) {
            trainingRepo.closeSession(sessionId, System.currentTimeMillis())
            return@withContext
        }
        sessionDbId = sessionId
        // A microphone-type foreground service without RECORD_AUDIO throws a
        // SecurityException on Android 14+; cues-only sessions use playback only.
        SessionForegroundService.start(context, withMicrophone = micPermitted)
        silenceInterruptions()

        scope.launch {
            p.events.collect { event ->
                when (event) {
                    is PlayerEvent.SeriesFinished -> onSeriesFinished(event)
                    is PlayerEvent.SessionFinished -> finishSession()
                    is PlayerEvent.Aborted -> _abortReason.value = event.reasonKey
                }
            }
        }

        p.start()
        val config = settingsRepo.detectorConfig(settings, dryFire, audioEngine.sampleRate)
        detectorConfig = config
        _micAvailable.value = micPermitted && det.start(config, p)
        // The microphone can also go away in the middle of a session.
        if (micPermitted) micWatch = scope.launch { det.micAvailable.collect { _micAvailable.value = it } }
    }

    private suspend fun onSeriesFinished(event: PlayerEvent.SeriesFinished) {
        val p = player ?: return
        val spec = p.schedule.series[event.seriesIndex].spec
        val zero = event.windows.first().openAtMs
        val completeAt = p.schedule.series[event.seriesIndex].completeAtMs
        // A shot at the very end of the series is still on its way from the microphone.
        detection?.awaitHeard(p.realElapsedMs())
        if (player !== p) return // stopped meanwhile
        val all = detection?.onsetsForSeries(event.windows, completeAt).orEmpty()

        // Every sound up to its exposure's registration end (close + 1 s) may be a
        // shot the shooter fired; the analyzer flags the post-close ones late,
        // which the UI shows as OT. Anything past that belongs to no exposure.
        val inReach = all.filter { o ->
            val w = event.windows.lastOrNull { it.openAtMs <= o.timeMs } ?: event.windows.first()
            o.timeMs <= w.afterEndAtMs
        }
        val config = detectorConfig
        val shots = if (config == null) emptyList() else ShotSelector.select(
            inReach,
            // The mic hears our own cue tones/buzz at the window boundaries.
            blanked = if (settings.audioCues || settings.hapticCues) CueToneBlanking.ranges(event.windows) else emptyList(),
            refractoryMs = config.refractoryMs,
            expectedShots = spec.expectedShotsTotal,
            usualLevel = if (config.dryFire) settings.dryShotLevel else settings.shotLevel,
        )
        val (uncertain, counted) = shots.partition { it.isUncertain }

        val analysis = SeriesAnalyzer.analyze(spec, event.windows, counted.map { it.timeMs })
        val corrected = analysis.shots.zip(counted) { shot, heard ->
            CorrectedShot(shot.timeMs - zero, ShotSource.DETECTED, shot.isLate, heard.level, heard.confidence)
        }
        val confidences = shots.associate { it.timeMs to it.confidence }
        _pendingReview.value = PendingSeries(
            seriesIndex = event.seriesIndex,
            spec = spec,
            windows = event.windows,
            rawOnsets = all.map { RawOnset(it.timeMs - zero, it.level, confidences[it.timeMs]) },
            corrected = corrected,
            uncertain = uncertain.map {
                CorrectedShot(it.timeMs - zero, ShotSource.DETECTED, isLate = false, it.level, it.confidence)
            },
            feedback = FeedbackComputer.compute(spec, analysis),
            micWasAvailable = _micAvailable.value,
            audioLostMs = detection?.audioLostMs(event.windows, completeAt) ?: 0,
        )
    }

    /** Recomputes feedback for an edited shot set (series-local offsets). */
    fun recompute(pending: PendingSeries, shots: List<CorrectedShot>): PendingSeries {
        val zero = pending.windows.first().openAtMs
        val analysis = SeriesAnalyzer.analyze(pending.spec, pending.windows, shots.map { it.offsetMs + zero })
        // Re-derive late flags from the analyzer, preserving everything else about each shot.
        val relabelled = shots.sortedBy { it.offsetMs }.zip(analysis.shots) { shot, analyzed ->
            shot.copy(isLate = analyzed.isLate)
        }
        return pending.copy(corrected = relabelled, feedback = FeedbackComputer.compute(pending.spec, analysis))
    }

    suspend fun saveReviewed(pending: PendingSeries, verdictText: String) {
        val sessionId = sessionDbId ?: return
        trainingRepo.saveSeries(
            sessionId = sessionId,
            recordedAtEpochMs = System.currentTimeMillis(),
            event = seriesEvents.getOrElse(pending.seriesIndex) { IssfEvent.RFPM },
            kind = pending.spec.kind,
            scopeLabel = seriesScopeLabels.getOrElse(pending.seriesIndex) { "" },
            repIndex = pending.seriesIndex,
            repCount = player?.schedule?.series?.size ?: 1,
            windowDurationMs = pending.spec.windowMs,
            windows = pending.windows,
            rawOnsets = pending.rawOnsets,
            corrected = pending.corrected,
            firstShotReactionMs = pending.feedback.analysis.firstShotReactionMs,
            verdictText = verdictText,
            actualElapsedMs = pending.windows.firstNotNullOfOrNull { it.actualElapsedMs },
            sighting = pending.spec.sighting,
        )
        closeReview()
    }

    /** Discard = keep nothing, continue the session. */
    fun closeReview() {
        _pendingReview.value = null
        player?.continueAfterReview()
    }

    private suspend fun finishSession() {
        sessionDbId?.let { trainingRepo.closeSession(it, System.currentTimeMillis()) }
    }

    /**
     * App went to background (or a call took over). Mid-window this aborts the
     * series loudly - a window timed while invisible is a corrupted result.
     * Anywhere else it just pauses.
     */
    fun onAppBackgrounded() {
        val p = player ?: return
        when (p.state.value.phase) {
            RangePhase.OPEN, RangePhase.TAIL, RangePhase.READY ->
                p.abort("abort_backgrounded")
            RangePhase.LOAD, RangePhase.REST -> p.pause()
            else -> Unit
        }
    }

    /** The shooter chose to fire an aborted series again: rewind to it and forget what the mic heard. */
    fun repeatAbortedSeries() {
        val p = player ?: return
        val startAtMs = p.repeatAbortedSeries() ?: return
        detection?.discardOnsetsFrom(startAtMs, p.realElapsedMs())
        // A call that took audio focus for good does not hand it back by itself.
        requestAudioFocus(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        _abortReason.value = null
    }

    /** Ends the session, if there is one, and any start still under way. */
    fun stop() {
        stops++
        tearDown()
    }

    private fun tearDown() {
        if (player == null) return
        player?.stop()
        micWatch?.cancel()
        micWatch = null
        routeWatch?.cancel()
        routeWatch = null
        bluetooth.unwatch()
        voice?.close()
        voice = null
        detection?.stop()
        audioEngine.closeOutput()
        abandonAudioFocus()
        restoreVolume()
        restoreInterruptions()
        // Close the DB session on ANY exit (Stop button, leaving range mode),
        // not only on full completion - otherwise History shows "in progress"
        // forever and abandoned starts pile up as empty rows.
        sessionDbId?.let { sid ->
            scope.launch { trainingRepo.closeSession(sid, System.currentTimeMillis()) }
        }
        player = null
        detection = null
        detectorConfig = null
        _pendingReview.value = null
        seriesEvents = emptyList()
        seriesScopeLabels = emptyList()
        sessionDbId = null
        SessionForegroundService.stop(context)
    }

    /* ----------------------------------------------------- volume override */

    private var savedVolume: Int? = null

    private fun applyMaxVolume(audioManager: AudioManager) {
        if (!(settings.audioCues || settings.spokenCommands) || !settings.maxVolumeOverride) return
        savedVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        audioManager.setStreamVolume(
            AudioManager.STREAM_MUSIC,
            audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
            0,
        )
    }

    private fun restoreVolume() {
        savedVolume?.let {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0)
        }
        savedVolume = null
    }

    /* ------------------------------------------------------ do not disturb */

    private var savedInterruptionFilter: Int? = null

    /**
     * Do Not Disturb (alarms only) for the session, when the shooter opted in and
     * Android granted access: a call would otherwise take audio focus and abort
     * the series. Without access the range screen shows a warning instead.
     */
    private fun silenceInterruptions() {
        if (!settings.silenceDuringSession) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) return
        savedInterruptionFilter = nm.currentInterruptionFilter
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
    }

    private fun restoreInterruptions() {
        val saved = savedInterruptionFilter ?: return
        savedInterruptionFilter = null
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.isNotificationPolicyAccessGranted) nm.setInterruptionFilter(saved)
    }

    /* ----------------------------------------------------------- audio focus */

    private fun requestAudioFocus(audioManager: AudioManager) {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                // A phone call (or another app) took audio. Cues keep firing
                // visually; if a window is open we abort rather than let an
                // inaudible/interrupted series produce a wrong result.
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    onAppBackgrounded()
                }
            }
            .build()
        focusRequest = request
        audioManager.requestAudioFocus(request)
    }

    private fun abandonAudioFocus() {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }
}

/** Secondary cue channels: tones, vibration and spoken commands, gated by settings toggles. */
class AudioHapticCueSink(
    context: Context,
    private val engine: AudioEngine,
    private val settings: SettingsEntity,
    private val voice: RangeVoice?,
    private val dryFire: Boolean,
) : CueSink {
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    override fun onTone(tone: WindowTone) {
        if (!settings.audioCues) return
        when (tone) {
            WindowTone.OPEN -> engine.playTone(CueTones.OPEN)
            WindowTone.CLOSE -> engine.playTone(CueTones.CLOSE)
        }
    }

    override fun onWindowOpen() {
        if (settings.hapticCues) buzz(120)
        // A phone slow to speak must not talk into the window: the microphone is listening for shots.
        voice?.hush()
    }

    override fun onWindowClose() {
        // Short buzz for the same reason as the short close tone: the vibration
        // motor is mic-audible and blanks OT detection while it runs.
        if (settings.hapticCues) buzz(120)
    }

    override fun onPrep() {
        if (settings.audioCues) engine.playTone(CueTones.PREP)
    }

    override fun onCommand(command: RangeCommand) {
        if (dryFire && command != RangeCommand.ATTENTION) return
        val spoken = voice?.say(command) ?: false
        if (!spoken && command == RangeCommand.ATTENTION) onPrep()
    }

    private fun buzz(ms: Long) {
        vibrator?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}
