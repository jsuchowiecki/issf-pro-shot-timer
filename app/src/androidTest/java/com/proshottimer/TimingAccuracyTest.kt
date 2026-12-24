package com.proshottimer

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proshottimer.domain.engine.Cue
import com.proshottimer.domain.engine.ScheduleBuilder
import com.proshottimer.domain.engine.SessionPlanner
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.TimingConfig
import com.proshottimer.domain.model.TrainingScope
import com.proshottimer.service.CueSink
import com.proshottimer.service.RangeCommand
import com.proshottimer.service.SessionPlayer
import com.proshottimer.service.WindowTone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Section 18 "Timing accuracy": the actual open-to-close duration of a window,
 * measured on the device against elapsedRealtimeNanos, must be within +/-50 ms
 * of nominal. Uses a 4 s RFPM window (the tightest ISSF live window) with the
 * load phase disabled to keep the test fast.
 *
 * For the full matrix (cold start, thermal throttling, background-resume) run
 * this test three times: right after boot, after a 15-minute 3D-benchmark
 * warm-up, and with a background/foreground cycle between start() and the
 * window - see docs/DEVICE_TEST_PLAN.md.
 */
@RunWith(AndroidJUnit4::class)
class TimingAccuracyTest {

    private class RecordingSink : CueSink {
        var openAtNanos = 0L
        var closeAtNanos = 0L
        override fun onWindowOpen() { openAtNanos = SystemClock.elapsedRealtimeNanos() }
        override fun onWindowClose() { closeAtNanos = SystemClock.elapsedRealtimeNanos() }
        override fun onPrep() {}
        override fun onTone(tone: WindowTone) {}
        override fun onCommand(command: RangeCommand) {}
    }

    @Test
    fun windowDurationWithin50msOfNominal() = runBlocking {
        val config = TimingConfig(loadPhaseEnabled = false, readyIntervalMs = 1_000)
        val schedule = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 1)),
            config,
        )
        val sink = RecordingSink()
        val scope = CoroutineScope(Dispatchers.Default)
        val player = SessionPlayer(schedule, scope, sink)
        player.start()

        // 1 s ready + 4 s window + margin
        var waited = 0
        while (sink.closeAtNanos == 0L && waited < 8_000) {
            // Each series parks ARMED until the shooter releases it; a no-op otherwise.
            player.beginSeries()
            delay(50); waited += 50
        }
        player.stop()
        scope.cancel()

        assertTrue("Window close cue never fired", sink.closeAtNanos > 0)
        val actualMs = (sink.closeAtNanos - sink.openAtNanos) / 1_000_000
        // Recorded so the device test plan can quote the measured value, not only pass/fail.
        Log.i("TimingAccuracy", "window measured ${actualMs}ms, nominal 4000ms")
        assertTrue(
            "Window was ${actualMs}ms, nominal 4000ms - drift over budget",
            abs(actualMs - 4_000) <= 50,
        )
    }

    @Test
    fun bluetoothAudioLeadDoesNotMoveWindowBoundaries() = runBlocking {
        // Spec 4.2: audio compensation must never shift the schedule. The lead
        // fires the tone early; the visual open/close instants stay put.
        val config = TimingConfig(loadPhaseEnabled = false, readyIntervalMs = 1_000)
        val schedule = ScheduleBuilder.build(
            SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 1)),
            config,
        )
        // The schedule object is the boundary authority: identical regardless of sink latency.
        val openCue = schedule.cues.first { it.cue is Cue.WindowOpen }
        val closeCue = schedule.cues.first { it.cue is Cue.WindowClose }
        assertEquals(4_000, closeCue.atMs - openCue.atMs)

        val sink = RecordingSink()
        val scope = CoroutineScope(Dispatchers.Default)
        val player = SessionPlayer(schedule, scope, sink, audioLeadMs = { 200 })
        player.start()
        var waited = 0
        while (sink.closeAtNanos == 0L && waited < 8_000) {
            // Each series parks ARMED until the shooter releases it; a no-op otherwise.
            player.beginSeries()
            delay(50); waited += 50
        }
        player.stop()
        scope.cancel()

        // The tones go out 200 ms early; the boundaries the screen follows do not move.
        assertTrue(sink.closeAtNanos > 0)
        assertTrue(abs((sink.closeAtNanos - sink.openAtNanos) / 1_000_000 - 4_000) <= 50)
        assertEquals(4_000, player.schedule.windows.single().nominalDurationMs)
    }
}
