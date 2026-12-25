package com.proshottimer.service

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * An aborted series (call or backgrounding mid-window) can be fired again
 * instead of ending the session, and the repeat runs on the series' original
 * timing.
 */
@RunWith(AndroidJUnit4::class)
class RepeatAbortedSeriesTest {

    private class RecordingSink : CueSink {
        val opensAtNanos = mutableListOf<Long>()
        val closesAtNanos = mutableListOf<Long>()
        override fun onWindowOpen() { opensAtNanos += SystemClock.elapsedRealtimeNanos() }
        override fun onWindowClose() { closesAtNanos += SystemClock.elapsedRealtimeNanos() }
        override fun onPrep() {}
        override fun onTone(tone: WindowTone) {}
        override fun onCommand(command: RangeCommand) {}
    }

    private val schedule = ScheduleBuilder.build(
        SessionPlanner.plan(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 2)),
        TimingConfig(loadPhaseEnabled = false, readyIntervalMs = 1_000),
    )

    private suspend fun SessionPlayer.waitFor(phase: RangePhase, timeoutMs: Int = 8_000) {
        var waited = 0
        while (state.value.phase != phase && waited < timeoutMs) {
            delay(10); waited += 10
        }
        assertEquals("Timed out waiting for $phase", phase, state.value.phase)
    }

    @Test
    fun anAbortedSeriesParksArmedAgainAndRepeatsWithItsNominalWindow() = runBlocking {
        // Given: the first series is running and its window is open
        val sink = RecordingSink()
        val scope = CoroutineScope(Dispatchers.Default)
        val player = SessionPlayer(schedule, scope, sink)
        player.start()
        player.waitFor(RangePhase.ARMED)
        player.beginSeries()
        player.waitFor(RangePhase.OPEN)
        delay(1_500)

        // When: the series aborts mid-window and the shooter repeats it
        player.abort("abort_backgrounded")
        val startAtMs = player.repeatAbortedSeries()

        // Then: the same series is armed again, from its own start
        assertEquals(schedule.series[0].startAtMs, startAtMs)
        player.waitFor(RangePhase.ARMED)
        assertEquals(0, player.state.value.seriesIndex)

        // Then: the repeated window lasts its nominal 4 s and the series reaches review
        player.beginSeries()
        player.waitFor(RangePhase.REVIEW)
        player.stop()
        scope.cancel()
        assertEquals(2, sink.opensAtNanos.size)
        assertEquals(1, sink.closesAtNanos.size)
        val repeatedMs = (sink.closesAtNanos.single() - sink.opensAtNanos.last()) / 1_000_000
        assertTrue("Repeated window was ${repeatedMs}ms, nominal 4000ms", abs(repeatedMs - 4_000) <= 50)
    }

    @Test
    fun repeatDoesNothingUnlessASeriesWasAborted() = runBlocking {
        // Given: a session parked before its first series
        val scope = CoroutineScope(Dispatchers.Default)
        val player = SessionPlayer(schedule, scope, RecordingSink())
        player.start()
        player.waitFor(RangePhase.ARMED)

        // When: repeat is requested without an abort
        val startAtMs = player.repeatAbortedSeries()

        // Then: nothing is rewound
        assertNull(startAtMs)
        assertEquals(RangePhase.ARMED, player.state.value.phase)
        player.stop()
        scope.cancel()
    }
}
