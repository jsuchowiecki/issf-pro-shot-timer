package com.proshottimer.service

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proshottimer.domain.engine.ScheduleBuilder
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.SeriesSpec
import com.proshottimer.domain.model.TimingConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** During a rest the screen speaks of the series to come, in every respect. */
@RunWith(AndroidJUnit4::class)
class NextSeriesTest {

    private object Silent : CueSink {
        override fun onTone(tone: WindowTone) {}
        override fun onWindowOpen() {}
        override fun onWindowClose() {}
        override fun onPrep() {}
        override fun onCommand(command: RangeCommand) {}
    }

    @Test
    fun aRestDescribesTheNextSeries() = runBlocking {
        val schedule = ScheduleBuilder.build(
            listOf(SeriesSpec.rfpm(4_000), SeriesSpec.duel()),
            TimingConfig(loadPhaseEnabled = false, readyIntervalMs = 500, interSeriesRestMs = 5_000),
        )
        val scope = CoroutineScope(Dispatchers.Default)
        val player = SessionPlayer(schedule, scope, Silent)
        suspend fun at(phase: RangePhase) = withTimeout(15_000) { player.state.first { it.phase == phase } }
        try {
            player.start()
            at(RangePhase.ARMED).let {
                assertEquals(SeriesKind.RFPM_4, it.kind)
                assertEquals(4_000L, it.windowMs)
            }
            player.beginSeries()
            at(RangePhase.REVIEW)
            // Every state the screen could draw in the first moments of the rest.
            val counted = async(start = CoroutineStart.UNDISPATCHED) {
                player.state.filter { it.phase == RangePhase.REST }.take(3).map { it.phaseRemainingMs }.toList()
            }.also { player.continueAfterReview() }.await()
            at(RangePhase.REST).let {
                assertEquals(1, it.seriesIndex)
                assertEquals(SeriesKind.DUEL, it.kind)
                assertEquals(5, it.exposureCount)
                assertEquals(0, it.exposureIndex)
            }
            assertTrue("The countdown starts at ${counted.first()} ms", counted.all { it > 4_000 })
        } finally {
            player.stop()
            scope.cancel()
        }
    }
}
