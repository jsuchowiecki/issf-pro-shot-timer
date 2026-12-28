package com.proshottimer.service

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proshottimer.audio.AudioEngine
import com.proshottimer.audio.Tone
import com.proshottimer.domain.detection.DetectorConfig
import com.proshottimer.domain.engine.CueSchedule
import com.proshottimer.domain.engine.ScheduleBuilder
import com.proshottimer.domain.engine.SessionPlanner
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.TimingConfig
import com.proshottimer.domain.model.TrainingScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.sin

/** Player and detection together, with a microphone whose sounds the test decides. */
@RunWith(AndroidJUnit4::class)
class ShotDetectionControllerTest {

    /** Delivers a bang for every time in [bangsAtNanos], as real time passes. */
    private class FakeMicrophone : AudioEngine {
        override val sampleRate = 48_000
        val bangsAtNanos = CopyOnWriteArrayList<Long>()
        @Volatile var failed = false
        @Volatile var canStart = true
        /** Audio that vanishes without a trace, except in the timestamps. */
        @Volatile var skipFrames = 0L
        private var startNanos = 0L
        private var delivered = 0L
        private var skipped = 0L

        fun bang(inMs: Long = 0) { bangsAtNanos += SystemClock.elapsedRealtimeNanos() + inMs * 1_000_000 }

        override fun startCapture(): Boolean {
            if (!canStart) return false
            failed = false
            startNanos = SystemClock.elapsedRealtimeNanos()
            delivered = 0
            skipped = 0
            return true
        }

        override fun readCaptured(out: FloatArray): Int {
            if (failed) return 0
            skipped += skipFrames
            skipFrames = 0
            val captured = (SystemClock.elapsedRealtimeNanos() - startNanos) * sampleRate / 1_000_000_000
            val n = (captured - skipped - delivered).coerceIn(0, out.size.toLong()).toInt()
            for (i in 0 until n) {
                val atNanos = startNanos + (delivered + skipped + i) * 1_000_000_000 / sampleRate
                val age = bangsAtNanos.map { atNanos - it }.filter { it in 0..20_000_000 }.minOrNull()
                out[i] = if (age == null) 0.001f * (i % 2) else 0.8f * sin(age * 1.3e-5).toFloat()
            }
            delivered += n
            return n
        }

        override fun captureStatus() = AudioEngine.CaptureStatus(
            frame = if (delivered == 0L) -1 else delivered,
            atNanos = startNanos + (delivered + skipped) * 1_000_000_000 / sampleRate,
            lostFrames = 0,
            failed = failed,
        )

        override fun openOutput() = true
        override fun closeOutput() {}
        override fun playTone(tone: Tone) {}
        override fun outputLatencyMs(): Double? = null
        override fun stopCapture() {}
    }

    private object NoCues : CueSink {
        override fun onWindowOpen() {}
        override fun onWindowClose() {}
        override fun onPrep() {}
        override fun onTone(tone: WindowTone) {}
        override fun onCommand(command: RangeCommand) {}
    }

    private val schedule: CueSchedule = ScheduleBuilder.build(
        SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 2)),
        TimingConfig(loadPhaseEnabled = false, readyIntervalMs = 1_000, interSeriesRestMs = 500),
    )
    private val scope = CoroutineScope(Dispatchers.Default)
    private val mic = FakeMicrophone()
    private val player = SessionPlayer(schedule, scope, NoCues)
    private val detection = ShotDetectionController(mic, scope)

    @After
    fun stop() {
        player.stop()
        detection.stop()
        scope.cancel()
    }

    private fun begin() {
        player.start()
        assertTrue(detection.start(DetectorConfig.liveFire(mic.sampleRate, 0.55f, 0.003f), player))
    }

    private suspend fun waitFor(phase: RangePhase) {
        var waited = 0
        while (player.state.value.phase != phase && waited < 8_000) {
            delay(5); waited += 5
        }
        assertEquals("Timed out waiting for $phase", phase, player.state.value.phase)
    }

    /**
     * A bang exactly [offsetMs] after the open of [series]. Computed from the schedule, not slept until: on a busy
     * machine a sleep overruns, and the test would then blame the detector for its own lateness.
     */
    private fun bangInWindow(series: Int, offsetMs: Long) {
        val nowMs = checkNotNull(player.toSessionMs(player.realElapsedMs())) { "The timeline is waiting" }
        mic.bang(inMs = schedule.windowsForSeries(series).first().openAtMs + offsetMs - nowMs)
    }

    /** Shots of [series], ms after its first window opened. */
    private suspend fun heardIn(series: Int): List<Long> {
        detection.awaitHeard(player.realElapsedMs())
        val windows = schedule.windowsForSeries(series)
        return detection.onsetsForSeries(windows, schedule.series[series].completeAtMs)
            .map { it.timeMs - windows.first().openAtMs }
    }

    private fun assertNear(expected: Long, actual: Long) =
        assertTrue("Expected about $expected ms, got $actual ms", abs(actual - expected) <= 60)

    @Test
    fun soundsMadeWhileWaitingForTheShooterNeverBecomeShots() = runBlocking {
        // Given: other people shoot while the first series waits for START
        begin()
        waitFor(RangePhase.ARMED)
        repeat(6) { mic.bang(); delay(500) }

        // When: the series runs and the shooter fires once, 1 s into the window
        player.beginSeries()
        waitFor(RangePhase.OPEN)
        bangInWindow(0, 1_000)
        waitFor(RangePhase.REVIEW)

        // Then: that shot is the only one heard
        assertNear(1_000, heardIn(0).single())

        // When: others shoot during the review and during a pause of the next series
        repeat(6) { mic.bang(); delay(500) }
        player.continueAfterReview()
        waitFor(RangePhase.ARMED)
        player.beginSeries()
        waitFor(RangePhase.READY)
        player.pause()
        repeat(4) { mic.bang(); delay(500) }
        player.resume()
        waitFor(RangePhase.OPEN)
        bangInWindow(1, 1_500)
        waitFor(RangePhase.REVIEW)

        // Then: again only the shooter's own shot counts
        assertNear(1_500, heardIn(1).single())
    }

    @Test
    fun lostAudioIsReportedAndDoesNotMoveLaterShots() = runBlocking {
        begin()
        waitFor(RangePhase.ARMED)
        player.beginSeries()
        waitFor(RangePhase.OPEN)
        bangInWindow(0, 2_000)
        delay(500)
        mic.skipFrames = 48_000 / 5 // 200 ms
        waitFor(RangePhase.REVIEW)

        assertNear(2_000, heardIn(0).single())
        val lost = detection.audioLostMs(schedule.windowsForSeries(0), schedule.series[0].completeAtMs)
        assertNear(200, lost)
    }

    @Test
    fun aBrokenMicrophoneStreamIsReopened() = runBlocking {
        begin()
        waitFor(RangePhase.ARMED)
        player.beginSeries()
        waitFor(RangePhase.OPEN)
        mic.failed = true
        bangInWindow(0, 1_500)
        waitFor(RangePhase.REVIEW)

        assertNear(1_500, heardIn(0).single())
        assertTrue(detection.micAvailable.value)
        assertTrue(detection.audioLostMs(schedule.windowsForSeries(0), schedule.series[0].completeAtMs) > 0)
    }

    @Test
    fun aMicrophoneThatStaysAwayIsReported() = runBlocking {
        begin()
        waitFor(RangePhase.ARMED)
        mic.canStart = false
        mic.failed = true
        var waited = 0
        while (detection.micAvailable.value && waited < 5_000) {
            delay(50); waited += 50
        }
        assertEquals(false, detection.micAvailable.value)
    }
}
