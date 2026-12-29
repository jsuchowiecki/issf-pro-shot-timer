package com.proshottimer.service

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proshottimer.domain.engine.CueSchedule
import com.proshottimer.domain.engine.ScheduleBuilder
import com.proshottimer.domain.model.ExposureSpec
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.SeriesSpec
import com.proshottimer.domain.model.TimingConfig
import java.util.concurrent.CopyOnWriteArrayList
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

/** What is heard and when: tones sent ahead to Bluetooth headphones, and the spoken commands. */
@RunWith(AndroidJUnit4::class)
class SessionCuesTest {

    private class Log : CueSink {
        val events = CopyOnWriteArrayList<Pair<String, Long>>()
        private fun note(what: String) { events += what to SystemClock.elapsedRealtimeNanos() / 1_000_000 }
        override fun onTone(tone: WindowTone) = note("tone $tone")
        override fun onWindowOpen() = note("open")
        override fun onWindowClose() = note("close")
        override fun onPrep() = note("prep")
        override fun onCommand(command: RangeCommand) = note(command.name)

        fun names() = events.map { it.first }
        fun at(what: String) = events.single { it.first == what }.second
    }

    private val scope = CoroutineScope(Dispatchers.Default)
    private val log = Log()
    private lateinit var player: SessionPlayer

    @After
    fun stop() {
        player.stop()
        scope.cancel()
    }

    private fun schedule(exposures: Int, loadPhase: Boolean = false): CueSchedule = ScheduleBuilder.build(
        listOf(
            SeriesSpec(
                if (exposures == 1) SeriesKind.CUSTOM else SeriesKind.DUEL,
                List(exposures) { ExposureSpec(openMs = 1_000, expectedShots = 1, awayMs = 1_200) },
                attention = true, readyPosition = true,
            ),
        ),
        TimingConfig(loadPhaseEnabled = loadPhase, loadPhaseMs = 300, readyIntervalMs = 1_000, afterWindowMs = 300),
    )

    private suspend fun waitFor(phase: RangePhase) {
        var waited = 0
        while (player.state.value.phase != phase && waited < 10_000) {
            delay(5); waited += 5
        }
        assertEquals("Timed out waiting for $phase", phase, player.state.value.phase)
    }

    private suspend fun play(schedule: CueSchedule, leadMs: () -> Long) {
        player = SessionPlayer(schedule, scope, log, audioLeadMs = leadMs)
        player.start()
        waitFor(RangePhase.ARMED)
        player.beginSeries()
    }

    /**
     * Waits for the last cue of the series. The review is on screen a moment before
     * UNLOAD is spoken: the player changes the screen first and makes the sound next,
     * as it does for every cue, so seeing REVIEW does not mean the log is complete.
     */
    private suspend fun waitForUnload() {
        waitFor(RangePhase.REVIEW)
        var waited = 0
        while ("UNLOAD" !in log.names() && waited < 2_000) {
            delay(5); waited += 5
        }
        assertEquals("UNLOAD", log.names().last())
    }

    private fun assertNear(expected: Long, actual: Long) =
        assertTrue("Expected about $expected ms, got $actual ms", actual in expected - 60..expected + 60)

    @Test
    fun bothTonesGoOutEarlyOnceAndTheWindowKeepsItsLength() = runBlocking {
        play(schedule(exposures = 1)) { 200 }
        waitForUnload()

        assertEquals(
            listOf("ATTENTION", "tone OPEN", "open", "tone CLOSE", "close", "UNLOAD"),
            log.names(),
        )
        assertNear(200, log.at("open") - log.at("tone OPEN"))
        assertNear(200, log.at("close") - log.at("tone CLOSE"))
        assertNear(1_000, log.at("close") - log.at("open"))
    }

    @Test
    fun headphonesThatDropOutStopTheEarlyTones() = runBlocking {
        // Given: headphones that are gone once the window is open
        var lead = 200L
        play(schedule(exposures = 1)) { lead }
        waitFor(RangePhase.OPEN)
        lead = 0
        waitFor(RangePhase.REVIEW)

        // Then: the speaker's close tone comes on the close, where the microphone ignores it
        assertNear(200, log.at("open") - log.at("tone OPEN"))
        assertNear(0, log.at("close") - log.at("tone CLOSE"))
    }

    @Test
    fun aPauseBetweenTheToneAndTheGreenDoesNotRepeatTheTone() = runBlocking {
        play(schedule(exposures = 1)) { 400 }
        while ("tone OPEN" !in log.names()) delay(5)
        player.pause()
        delay(500)
        assertTrue("open" !in log.names())
        player.resume()
        waitFor(RangePhase.REVIEW)
        assertEquals(1, log.names().count { it == "tone OPEN" })
        assertEquals(1, log.names().count { it == "open" })
    }

    @Test
    fun closingAWindowByHandStillSoundsTheCloseTone() = runBlocking {
        play(schedule(exposures = 1)) { 200 }
        waitFor(RangePhase.OPEN)
        delay(300)
        player.advance()
        waitFor(RangePhase.REVIEW)
        assertEquals(1, log.names().count { it == "tone CLOSE" })
    }

    /** It used to show nothing and then open the window at once on Resume. */
    @Test
    fun advanceDuringAPauseSkipsNothing() = runBlocking {
        play(schedule(exposures = 1)) { 0 }
        waitFor(RangePhase.READY)
        player.pause()
        val left = player.state.value.phaseRemainingMs
        assertTrue("Nothing left to skip", left > 100)
        player.advance()
        player.resume()
        val resumedAt = System.nanoTime()
        waitFor(RangePhase.OPEN)
        val waited = (System.nanoTime() - resumedAt) / 1_000_000
        assertTrue("Opened $waited ms after Resume, with $left ms left", waited > left - 100)
    }

    @Test
    fun aDuelSeriesHasOneAttentionAndUnloadComesAfterTheLateShots() = runBlocking {
        play(schedule(exposures = 3, loadPhase = true)) { 0 }
        waitForUnload()

        val window = listOf("tone OPEN", "open", "tone CLOSE", "close")
        assertEquals(
            listOf("LOAD", "ATTENTION") + window + "prep" + window + "prep" + window + "UNLOAD",
            log.names(),
        )
        assertTrue(log.at("UNLOAD") - log.events.last { it.first == "close" }.second >= 290)
    }
}
