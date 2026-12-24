package com.proshottimer.service

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proshottimer.audio.AudioEngine
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The delay measurement, with headphones as slow and as loud as the test wants. */
@RunWith(AndroidJUnit4::class)
class SoundDelayCheckTest {

    /** The microphone hears every tone again, [lateMs] after it was asked for. */
    private class Headphones(private val lateMs: Long, private val loudness: Float) : AudioEngine {
        private class Tone(val fromNanos: Long, val hz: Float, val ms: Int)

        override val sampleRate = 48_000
        private val tones = CopyOnWriteArrayList<Tone>()
        private var startNanos = 0L
        private var delivered = 0L
        var open = false

        override fun openOutput() = true.also { open = true }
        override fun closeOutput() { open = false }
        override fun playTone(freqHz: Float, durationMs: Int, amplitude: Float) {
            tones += Tone(SystemClock.elapsedRealtimeNanos() + lateMs * 1_000_000, freqHz, durationMs)
        }
        override fun outputLatencyMs(): Double? = null
        override fun startCapture(): Boolean {
            startNanos = SystemClock.elapsedRealtimeNanos()
            return true
        }
        override fun stopCapture() {}
        override fun readCaptured(out: FloatArray): Int {
            // 50 ms behind, as a real input stream is, so no tone is asked for too late to be mixed in.
            val captured = (SystemClock.elapsedRealtimeNanos() - startNanos - 50_000_000) * sampleRate / 1_000_000_000
            val n = (captured - delivered).coerceIn(0, out.size.toLong()).toInt()
            for (i in 0 until n) {
                val at = startNanos + (delivered + i) * 1_000_000_000 / sampleRate
                val tone = tones.firstOrNull { at - it.fromNanos in 0..it.ms * 1_000_000L }
                out[i] = 0.001f * (i % 2) +
                    if (tone == null) 0f else loudness * sin(2 * PI * tone.hz * (at - tone.fromNanos) / 1e9).toFloat()
            }
            delivered += n
            return n
        }
        override fun captureStatus() = AudioEngine.CaptureStatus(
            frame = if (delivered == 0L) -1 else delivered,
            atNanos = startNanos + delivered * 1_000_000_000 / sampleRate,
            lostFrames = 0,
            failed = false,
        )
    }

    @Test
    fun theDelayOfSlowHeadphonesIsMeasured() = runBlocking {
        val headphones = Headphones(lateMs = 230, loudness = 0.3f)
        val measured = SoundDelayCheck(headphones).measure()
        assertTrue("Measured $measured ms instead of 230", measured != null && abs(measured - 230) <= 15)
        assertFalse(headphones.open)
    }

    @Test
    fun tonesNobodyHearsGiveNoResult() = runBlocking {
        assertNull(SoundDelayCheck(Headphones(lateMs = 230, loudness = 0f)).measure())
    }
}
