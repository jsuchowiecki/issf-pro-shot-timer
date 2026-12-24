package com.proshottimer.service

import android.os.SystemClock
import com.proshottimer.audio.AudioEngine
import com.proshottimer.audio.CueTones
import com.proshottimer.domain.detection.CaptureClock
import com.proshottimer.domain.detection.DetectorConfig
import com.proshottimer.domain.detection.OnsetDetector
import com.proshottimer.domain.detection.SoundDelay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Measures how late connected headphones play a tone. The shooter holds an
 * earpiece against the phone's microphone while a few tones play. Audio is
 * measured as it arrives and never stored.
 */
class SoundDelayCheck(private val engine: AudioEngine) {

    /** @return the delay in ms, or null when the tones could not be heard. */
    suspend fun measure(): Long? = withContext(Dispatchers.Default) {
        if (!engine.openOutput()) return@withContext null
        try {
            if (!engine.startCapture()) return@withContext null
            listen()
        } finally {
            engine.stopCapture()
            engine.closeOutput()
        }
    }

    private suspend fun listen(): Long? {
        val rate = engine.sampleRate
        val startNanos = SystemClock.elapsedRealtimeNanos()
        fun nowMs() = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000
        val clock = CaptureClock(0, rate)
        val detector = OnsetDetector(DetectorConfig.dryFire(rate, SENSITIVITY, NOISE_FLOOR))
        val buf = FloatArray(rate / 10)
        val played = mutableListOf<Long>()
        val heard = mutableListOf<Long>()
        val endMs = WARM_UP_MS + SoundDelay.TONES * TONE_EVERY_MS
        while (nowMs() < endMs) {
            if (played.size < SoundDelay.TONES && nowMs() >= WARM_UP_MS + played.size * TONE_EVERY_MS) {
                played += nowMs()
                engine.playTone(CueTones.OPEN_FREQ_HZ, CueTones.OPEN_MS, CueTones.AMPLITUDE)
            }
            val status = engine.captureStatus()
            if (status.failed) return null
            if (status.frame >= 0) clock.onReport(status.frame, (status.atNanos - startNanos) / 1e6)
            val n = engine.readCaptured(buf)
            if (n > 0) detector.process(buf.copyOf(n)).mapTo(heard) { clock.realMs(it.timeMs * rate / 1000).toLong() }
            if (n < buf.size) delay(10)
        }
        return SoundDelay.measure(played, heard)
    }

    private companion object {
        /** Bluetooth headphones sleep between sounds and swallow the first moment. */
        const val WARM_UP_MS = 1_500L
        const val TONE_EVERY_MS = 900L
        const val SENSITIVITY = 0.6f
        const val NOISE_FLOOR = 0.002f
    }
}
