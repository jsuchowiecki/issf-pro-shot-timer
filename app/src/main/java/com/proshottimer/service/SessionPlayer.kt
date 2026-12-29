package com.proshottimer.service

import android.os.SystemClock
import com.proshottimer.domain.engine.Cue
import com.proshottimer.domain.engine.CueSchedule
import com.proshottimer.domain.engine.SessionClock
import com.proshottimer.domain.engine.WindowInfo
import com.proshottimer.domain.model.SeriesKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Monotonic clock abstraction; injectable for instrumented timing tests. */
interface MonotonicClock {
    fun nowNanos(): Long
    object System : MonotonicClock {
        override fun nowNanos(): Long = SystemClock.elapsedRealtimeNanos()
    }
}

/** Secondary cue channels. The visual state (in [RangeState]) is primary. */
interface CueSink {
    /** The tone for a window opening or closing. May come ahead of the boundary, see [SessionPlayer]. */
    fun onTone(tone: WindowTone)
    /** Exactly at the boundary, like the screen. */
    fun onWindowOpen()
    fun onWindowClose()
    /** Red before a later exposure of the same series. */
    fun onPrep()
    fun onCommand(command: RangeCommand)
}

enum class WindowTone { OPEN, CLOSE }

/** What the range officer says; one ATTENTION covers a whole duel series. */
enum class RangeCommand { LOAD, ATTENTION, UNLOAD }

enum class RangePhase { IDLE, ARMED, LOAD, READY, OPEN, TAIL, REST, REVIEW, PAUSED, DONE, ABORTED }

data class RangeState(
    val phase: RangePhase = RangePhase.IDLE,
    val seriesIndex: Int = 0,
    val seriesCount: Int = 0,
    val exposureIndex: Int = 0,
    val exposureCount: Int = 1,
    val expectedShots: Int = 0,
    /** Time remaining in the current phase, for the big countdown readout. */
    val phaseRemainingMs: Long = 0,
    /** The phase the player was in before pausing (to restore the color field). */
    val pausedFrom: RangePhase? = null,
    /** In READY: the shooter must lower the arm to 45 degrees (rule 8.7.2). */
    val readyPosition: Boolean = false,
    /** The current series is a sighting series. */
    val sighting: Boolean = false,
    /** What [seriesIndex] is; during a rest that is the next series. Null before the first one. */
    val kind: SeriesKind? = null,
    /** Its window as planned. */
    val windowMs: Long = 0,
)

sealed class PlayerEvent {
    /** A series finished; the UI should show feedback + correction for it. */
    data class SeriesFinished(val seriesIndex: Int, val windows: List<WindowInfo>) : PlayerEvent()
    data object SessionFinished : PlayerEvent()
    /** Loud, clean failure - never a silently corrupted result. */
    data class Aborted(val reasonKey: String) : PlayerEvent()
}

/**
 * Plays a [CueSchedule] against the monotonic clock.
 *
 * Timing model: `sessionMs = (now - startNanos)/1e6 - waiting time` ([SessionClock]). Cues fire
 * when sessionMs reaches their offset. Audio/haptics fire from the same instant
 * as the visual state change; nothing here ever moves a window boundary
 * (Bluetooth latency compensation happens by LEADING the audio, never by
 * shifting the schedule).
 *
 * After each SeriesComplete the player parks in REVIEW and waits for
 * [continueAfterReview] - correction/feedback must be unhurried, so the
 * inter-series rest starts counting only when the shooter continues.
 */
class SessionPlayer(
    initialSchedule: CueSchedule,
    private val scope: CoroutineScope,
    private val cueSink: CueSink,
    private val clock: MonotonicClock = MonotonicClock.System,
    /** Send window tones this many ms early. Asked every time: headphones come and go during a session. */
    private val audioLeadMs: () -> Long = { 0 },
) {
    @Volatile
    var schedule: CueSchedule = initialSchedule
        private set

    private val _state = MutableStateFlow(RangeState(seriesCount = initialSchedule.series.size))
    val state: StateFlow<RangeState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<PlayerEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<PlayerEvent> = _events.asSharedFlow()

    private var job: Job? = null
    private var startNanos = 0L
    private val timeline = SessionClock()
    private var pauseStartedNanos = 0L
    private var cueIndex = 0

    /** The cue whose tone has already been sent ahead of time. */
    private var tonedCue = -1
    private var awaitingReview = false
    private var awaitingArm = false

    /** The schedule as it stood when the current series started, before any advance collapsed its window. */
    private var scheduleAtSeriesStart: CueSchedule = initialSchedule

    /** The window currently open, if any. */
    @Volatile
    var openWindow: WindowInfo? = null
        private set

    private fun sessionNowMs(): Long = timeline.now(realElapsedMs())

    /** Real ms since start(), waiting included. */
    fun realElapsedMs(): Long = (clock.nowNanos() - startNanos) / 1_000_000

    /** [realElapsedMs] for a moment given on the monotonic clock, such as an audio timestamp. */
    fun realMsAt(nanos: Long): Double = (nanos - startNanos) / 1e6

    /** Schedule time of a sound made at [realMs], or null if the timeline was waiting for the shooter then. */
    fun toSessionMs(realMs: Long): Long? = timeline.sessionTimeOf(realMs)

    fun start() {
        if (job != null) return
        startNanos = clock.nowNanos()
        cueIndex = 0
        job = scope.launch { runLoop() }
    }

    private suspend fun runLoop() {
        while (scope.isActive && cueIndex < schedule.cues.size) {
            if (awaitingArm || awaitingReview || _state.value.phase == RangePhase.PAUSED) {
                delay(30)
                continue
            }
            val next = schedule.cues[cueIndex]
            val waitMs = next.atMs - sessionNowMs()
            if (waitMs > 0) {
                // Slow Bluetooth headphones get the tone early, so that it is
                // heard on the boundary. The boundary itself never moves.
                val untilToneMs = if (toneOf(next.cue) == null) waitMs else waitMs - audioLeadMs()
                if (untilToneMs <= 0) sendTone(next.cue)
                delay(minOf(waitMs, if (untilToneMs > 0) untilToneMs else waitMs, 50))
                updateCountdown()
                continue
            }
            dispatch(next.cue)
            cueIndex++
            updateCountdown()
        }
    }

    private fun toneOf(cue: Cue): WindowTone? = when (cue) {
        is Cue.WindowOpen -> WindowTone.OPEN
        is Cue.WindowClose -> WindowTone.CLOSE
        else -> null
    }

    /** Plays the tone of the cue at [cueIndex] unless it has been sent already. */
    private fun sendTone(cue: Cue) {
        if (tonedCue == cueIndex) return
        tonedCue = cueIndex
        toneOf(cue)?.let(cueSink::onTone)
    }

    private fun dispatch(cue: Cue) {
        when (cue) {
            is Cue.SeriesStart -> {
                scheduleAtSeriesStart = schedule
                val info = schedule.series[cue.series]
                _state.value = _state.value.copy(
                    seriesIndex = cue.series,
                    seriesCount = schedule.series.size,
                    exposureIndex = 0,
                    exposureCount = info.spec.exposures.size,
                    expectedShots = info.spec.expectedShotsTotal,
                    sighting = cue.sighting,
                    kind = info.spec.kind,
                    windowMs = info.spec.windowMs,
                )
                // Every series waits for the shooter to say they are on the line.
                // The timeline parks here until beginSeries(); the wait is then
                // subtracted, so arming never shifts a window boundary.
                awaitingArm = true
                timeline.startWaiting(realElapsedMs())
                setPhase(RangePhase.ARMED)
            }
            is Cue.LoadStart -> {
                setPhase(RangePhase.LOAD)
                cueSink.onCommand(RangeCommand.LOAD)
            }
            is Cue.Attention -> {
                _state.value = _state.value.copy(exposureIndex = cue.exposure, readyPosition = cue.readyPosition)
                setPhase(RangePhase.READY)
                if (cue.exposure == 0) cueSink.onCommand(RangeCommand.ATTENTION) else cueSink.onPrep()
            }
            is Cue.WindowOpen -> {
                openWindow = schedule.windows.first { it.series == cue.series && it.exposure == cue.exposure }
                _state.value = _state.value.copy(exposureIndex = cue.exposure, expectedShots = cue.expectedShots)
                setPhase(RangePhase.OPEN)
                sendTone(cue)
                cueSink.onWindowOpen()
            }
            is Cue.WindowClose -> {
                setPhase(RangePhase.TAIL)
                sendTone(cue)
                cueSink.onWindowClose()
            }
            is Cue.AfterWindowEnd -> {
                if (openWindow?.series == cue.series && openWindow?.exposure == cue.exposure) openWindow = null
            }
            is Cue.SeriesComplete -> {
                awaitingReview = true
                timeline.startWaiting(realElapsedMs())
                setPhase(RangePhase.REVIEW)
                _events.tryEmit(PlayerEvent.SeriesFinished(cue.series, schedule.windowsForSeries(cue.series)))
                // Only now: the microphone still listens for late shots until here.
                cueSink.onCommand(RangeCommand.UNLOAD)
            }
            is Cue.InterSeriesRest -> {
                // During the rest the shooter is preparing for the NEXT series;
                // label it accordingly instead of naming the one just finished.
                val next = (cue.series + 1).coerceAtMost(schedule.series.size - 1)
                val spec = schedule.series[next].spec
                _state.value = _state.value.copy(
                    seriesIndex = next,
                    exposureIndex = 0,
                    exposureCount = spec.exposures.size,
                    sighting = spec.sighting,
                    kind = spec.kind,
                    windowMs = spec.windowMs,
                )
                setPhase(RangePhase.REST)
            }
            is Cue.SessionComplete -> {
                setPhase(RangePhase.DONE)
                _events.tryEmit(PlayerEvent.SessionFinished)
            }
        }
    }

    /** Phase and countdown change together, or the screen could draw a new phase with the old 0.0. */
    private fun setPhase(phase: RangePhase) {
        // The cue being dispatched is at cueIndex; the phase it starts lasts until the one after it.
        _state.value = _state.value.copy(phase = phase, pausedFrom = null, phaseRemainingMs = msUntilCue(cueIndex + 1))
    }

    private fun updateCountdown() {
        _state.value = _state.value.copy(phaseRemainingMs = msUntilCue(cueIndex))
    }

    private fun msUntilCue(index: Int): Long {
        val now = sessionNowMs()
        return ((schedule.cues.getOrNull(index)?.atMs ?: now) - now).coerceAtLeast(0)
    }

    /**
     * Review acknowledged: resume the timeline. Because the shooter reviewed for
     * an arbitrary time, the paused duration is added to the offset so the next
     * cue (the rest) starts counting now.
     */
    fun continueAfterReview() {
        if (!awaitingReview) return
        endWait()
        awaitingReview = false
    }

    /**
     * The shooter is on the line and ready: release the series that is parked
     * in [RangePhase.ARMED]. Same compensation as [continueAfterReview] - the
     * time spent armed is taken out of the session clock, so the load/ready/window
     * offsets that follow are measured from this instant.
     */
    fun beginSeries() {
        if (!awaitingArm) return
        endWait()
        awaitingArm = false
    }

    /** Takes the time spent parked past the cue that triggered the park out of the session clock. */
    private fun endWait() {
        val realMs = realElapsedMs()
        val parkedForMs = (timeline.now(realMs) - (schedule.cues.getOrNull(cueIndex - 1)?.atMs ?: 0)).coerceAtLeast(0)
        timeline.run(realMs, timeline.offsetMs + parkedForMs)
    }

    fun pause() {
        val current = _state.value.phase
        if (current == RangePhase.PAUSED || current == RangePhase.DONE) return
        pauseStartedNanos = clock.nowNanos()
        timeline.startWaiting(realElapsedMs())
        _state.value = _state.value.copy(phase = RangePhase.PAUSED, pausedFrom = current)
    }

    fun resume() {
        if (_state.value.phase != RangePhase.PAUSED) return
        val offsetMs = timeline.offsetMs + (clock.nowNanos() - pauseStartedNanos) / 1_000_000
        // Paused while waiting for START or in review: that wait goes on.
        if (awaitingArm || awaitingReview) {
            timeline.shift(realElapsedMs(), offsetMs)
        } else {
            timeline.run(realElapsedMs(), offsetMs)
        }
        _state.value = _state.value.copy(phase = _state.value.pausedFrom ?: RangePhase.READY, pausedFrom = null)
    }

    /**
     * Manual advance: closes the currently open window early. The schedule is
     * collapsed (pure domain operation) so the recorded window carries the
     * actual elapsed time, not the nominal duration. Does nothing while paused:
     * a skip that shows only after Resume could open a window unannounced.
     */
    fun advance() {
        if (_state.value.phase == RangePhase.PAUSED) return
        val w = openWindow ?: return skipPhase()
        val elapsed = (sessionNowMs() - w.openAtMs).coerceIn(0, w.nominalDurationMs)
        schedule = schedule.collapseWindow(w.index, elapsed)
        openWindow = schedule.windows[w.index]
    }

    /** Skips a non-window phase (the load phase or a rest) by jumping the clock offset. */
    private fun skipPhase() {
        val next = schedule.cues.getOrNull(cueIndex) ?: return
        val remaining = next.atMs - sessionNowMs()
        if (remaining > 0) timeline.shift(realElapsedMs(), timeline.offsetMs - remaining)
    }

    fun abort(reasonKey: String) {
        job?.cancel()
        job = null
        timeline.startWaiting(realElapsedMs())
        setPhase(RangePhase.ABORTED)
        _events.tryEmit(PlayerEvent.Aborted(reasonKey))
    }

    /**
     * After an abort, rewinds to the start of the aborted series so it can be
     * fired again: the player parks in [RangePhase.ARMED] exactly as it did the
     * first time, with the series' original window lengths. Returns the series'
     * start offset (onsets heard from there on belong to the aborted attempt),
     * or null when nothing is aborted.
     */
    fun repeatAbortedSeries(): Long? {
        if (_state.value.phase != RangePhase.ABORTED) return null
        val seriesIndex = _state.value.seriesIndex
        schedule = scheduleAtSeriesStart
        val startCue = schedule.cues.indexOfFirst { (it.cue as? Cue.SeriesStart)?.series == seriesIndex }
        if (startCue < 0) return null
        val startAtMs = schedule.cues[startCue].atMs
        openWindow = null
        awaitingReview = false
        awaitingArm = false
        cueIndex = startCue
        tonedCue = -1
        // Rewind the session clock to the series start; the arm wait that follows is absorbed as usual.
        val realMs = realElapsedMs()
        timeline.run(realMs, realMs - startAtMs)
        job = scope.launch { runLoop() }
        return startAtMs
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}
