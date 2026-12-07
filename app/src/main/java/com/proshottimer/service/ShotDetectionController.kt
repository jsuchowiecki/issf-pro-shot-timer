package com.proshottimer.service

import com.proshottimer.audio.AudioEngine
import com.proshottimer.domain.detection.DetectorConfig
import com.proshottimer.domain.detection.OnsetDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Runs microphone capture for the whole session and feeds the domain-layer
 * [OnsetDetector]. Onsets are stamped on the schedule timeline via the player's
 * time mapping, so they are directly comparable to window open/close offsets.
 *
 * Capture runs continuously (not only inside windows): the after-window tail
 * and early shots must be heard too, and a permanently-open stream avoids
 * open/close latency right at the window boundary. Filtering to the relevant
 * range happens in [onsetsForSeries].
 */
class ShotDetectionController(
    private val engine: AudioEngine,
    private val scope: CoroutineScope,
) {
    /** All onsets so far, in schedule-timeline ms. */
    private val onsets = mutableListOf<Long>()
    private val lock = Any()

    private val _onsetCount = MutableStateFlow(0)
    val onsetCount: StateFlow<Int> = _onsetCount.asStateFlow()

    private val _micAvailable = MutableStateFlow(true)
    val micAvailable: StateFlow<Boolean> = _micAvailable.asStateFlow()

    private var job: Job? = null
    private var detector: OnsetDetector? = null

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
        val det = OnsetDetector(config)
        detector = det
        val captureStartRealMs = player.realElapsedMs()
        synchronized(lock) { onsets.clear() }
        _onsetCount.value = 0

        job = scope.launch(Dispatchers.Default) {
            val buf = FloatArray(engine.sampleRate / 10) // 100 ms chunks
            while (isActive) {
                val n = engine.readCaptured(buf)
                if (n > 0) {
                    val found = det.process(if (n == buf.size) buf else buf.copyOf(n))
                    if (found.isNotEmpty()) {
                        synchronized(lock) {
                            for (streamMs in found) {
                                onsets += player.toSessionMs(captureStartRealMs + streamMs)
                            }
                            _onsetCount.value = onsets.size
                        }
                    }
                }
                delay(25)
            }
        }
        return true
    }

    /**
     * Onsets belonging to one series: anything from just before its first open
     * (early-shot margin) to its completion. The analyzer classifies early/late.
     */
    fun onsetsForSeries(windows: List<com.proshottimer.domain.engine.WindowInfo>, seriesCompleteMs: Long): List<Long> {
        val from = windows.first().openAtMs - EARLY_MARGIN_MS
        return synchronized(lock) { onsets.filter { it in from..seriesCompleteMs } }
    }

    /**
     * Drops every onset at or after [sessionMs]. Used when an aborted series is
     * repeated: the timeline is rewound, so the aborted attempt's onsets would
     * otherwise be counted as shots of the repeat.
     */
    fun discardOnsetsFrom(sessionMs: Long) {
        synchronized(lock) {
            onsets.removeAll { it >= sessionMs }
            _onsetCount.value = onsets.size
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        detector = null
        engine.stopCapture()
    }

    private companion object {
        const val EARLY_MARGIN_MS = 500L
    }
}
