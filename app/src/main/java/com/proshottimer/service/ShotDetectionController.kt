package com.proshottimer.service

import com.proshottimer.audio.AudioEngine
import com.proshottimer.domain.detection.CaptureClock
import com.proshottimer.domain.detection.DetectorConfig
import com.proshottimer.domain.detection.Onset
import com.proshottimer.domain.detection.OnsetDetector
import com.proshottimer.domain.engine.WindowInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs microphone capture for the whole session and feeds the domain-layer
 * [OnsetDetector]. Sounds are stamped on the schedule timeline via the player's
 * time mapping, so they are directly comparable to window open/close offsets.
 *
 * Capture runs continuously (not only inside windows): the after-window tail
 * and early shots must be heard too, and a permanently-open stream avoids
 * open/close latency right at the window boundary. Sounds made while the
 * timeline waits for the shooter are dropped here; the rest are filtered to the
 * relevant range in [onsetsForSeries].
 */
class ShotDetectionController(
    private val engine: AudioEngine,
    private val scope: CoroutineScope,
) {
    private class Loss(val sessionMs: Long, val lengthMs: Long)

    /** Everything heard so far, timed on the schedule. */
    private val onsets = mutableListOf<Onset>()
    private val losses = mutableListOf<Loss>()

    /** Sounds made before this belong to an attempt that was thrown away. */
    private var ignoreBeforeRealMs = Long.MIN_VALUE
    private val lock = Any()

    private val _micAvailable = MutableStateFlow(true)
    val micAvailable: StateFlow<Boolean> = _micAvailable.asStateFlow()

    private var job: Job? = null

    /** Opening and closing the stream happens on two threads; once stopped it must not be opened again. */
    private val streamLock = Any()
    private var stopped = false

    /** Real session time up to which the audio has been examined. */
    @Volatile
    private var heardUpToRealMs = 0.0

    /**
     * @return false when capture could not start (mic busy / permission gone):
     *         the session continues cues-only and the UI says so.
     */
    fun start(config: DetectorConfig, player: SessionPlayer): Boolean {
        if (!engine.startCapture()) {
            _micAvailable.value = false
            return false
        }
        _micAvailable.value = true
        val startedAtMs = player.realElapsedMs()
        synchronized(lock) {
            onsets.clear()
            losses.clear()
        }
        job = scope.launch(Dispatchers.Default) {
            var from = startedAtMs
            while (isActive) {
                listen(config, player, from)
                // The stream is gone. Open a new one: plugging in a headset, say, moves the input to another device.
                val brokeAtMs = player.realElapsedMs()
                var attempts = 0
                while (isActive && !reopen()) {
                    if (++attempts == RESTART_ATTEMPTS) {
                        noteLoss(player, brokeAtMs, player.realElapsedMs() - brokeAtMs)
                        _micAvailable.value = false
                        return@launch
                    }
                    delay(RESTART_DELAY_MS)
                }
                from = player.realElapsedMs()
                noteLoss(player, brokeAtMs, (from - brokeAtMs).coerceAtLeast(1))
            }
        }
        return true
    }

    private fun reopen(): Boolean = synchronized(streamLock) {
        if (stopped) return false
        engine.stopCapture()
        engine.startCapture()
    }

    /** Examines one capture stream until it fails. */
    private suspend fun listen(config: DetectorConfig, player: SessionPlayer, startedAtMs: Long) {
        val rate = engine.sampleRate
        val detector = OnsetDetector(config)
        val captureClock = CaptureClock(startedAtMs, rate)
        val buf = FloatArray(rate / 10)
        var framesRead = 0L
        var lostMs = 0L
        while (currentCoroutineContext().isActive) {
            val status = engine.captureStatus()
            if (status.frame >= 0) captureClock.onReport(status.frame, player.realMsAt(status.atNanos))
            val n = engine.readCaptured(buf)
            if (n > 0) {
                framesRead += n
                for (o in detector.process(if (n == buf.size) buf else buf.copyOf(n))) {
                    val realMs = captureClock.realMs(o.timeMs * rate / 1000).toLong()
                    val sessionMs = player.toSessionMs(realMs) ?: continue
                    synchronized(lock) { if (realMs >= ignoreBeforeRealMs) onsets += o.copy(timeMs = sessionMs) }
                }
                heardUpToRealMs = captureClock.realMs(framesRead)
            }
            val lostNow = captureClock.lostMs + status.lostFrames * 1000 / rate
            if (lostNow > lostMs) {
                noteLoss(player, heardUpToRealMs.toLong(), lostNow - lostMs)
                lostMs = lostNow
            }
            if (status.failed) return
            if (n < buf.size) delay(25)
        }
    }

    private fun noteLoss(player: SessionPlayer, realMs: Long, lengthMs: Long) {
        val sessionMs = player.toSessionMs(realMs) ?: return
        synchronized(lock) { losses += Loss(sessionMs, lengthMs) }
    }

    /**
     * Waits until everything audible at [realMs] has been examined, which is a
     * fraction of a second later. Gives up when the microphone does not deliver.
     */
    suspend fun awaitHeard(realMs: Long) {
        withTimeoutOrNull(AWAIT_TIMEOUT_MS) {
            while (_micAvailable.value && heardUpToRealMs < realMs + OnsetDetector.LEVEL_MS) delay(10)
        }
    }

    /**
     * Sounds belonging to one series: anything from just before its first open
     * (early-shot margin) to its completion. The analyzer classifies early/late.
     */
    fun onsetsForSeries(windows: List<WindowInfo>, seriesCompleteMs: Long): List<Onset> {
        val from = windows.first().openAtMs - EARLY_MARGIN_MS
        return synchronized(lock) { onsets.filter { it.timeMs in from..seriesCompleteMs } }
    }

    /** Audio that never arrived during the series, in ms. Shots in it cannot have been detected. */
    fun audioLostMs(windows: List<WindowInfo>, seriesCompleteMs: Long): Long {
        val from = windows.first().openAtMs - EARLY_MARGIN_MS
        return synchronized(lock) { losses.filter { it.sessionMs in from..seriesCompleteMs }.sumOf { it.lengthMs } }
    }

    /**
     * Drops everything heard at or after [sessionMs]. Used when an aborted series
     * is repeated: the timeline is rewound, so the aborted attempt's sounds would
     * otherwise be counted as shots of the repeat. [realNowMs] keeps out the ones
     * still on their way from the microphone.
     */
    fun discardOnsetsFrom(sessionMs: Long, realNowMs: Long) {
        synchronized(lock) {
            onsets.removeAll { it.timeMs >= sessionMs }
            losses.removeAll { it.sessionMs >= sessionMs }
            ignoreBeforeRealMs = realNowMs
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        synchronized(streamLock) {
            stopped = true
            engine.stopCapture()
        }
    }

    private companion object {
        const val EARLY_MARGIN_MS = 500L
        const val AWAIT_TIMEOUT_MS = 500L
        const val RESTART_ATTEMPTS = 5
        const val RESTART_DELAY_MS = 400L
    }
}
