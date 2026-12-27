package com.proshottimer.service

import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proshottimer.App
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.TrainingScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Leaving the range screen at once: the stop comes while the start is still reading the database. */
@RunWith(AndroidJUnit4::class)
class StopDuringStartTest {

    private val container = ApplicationProvider.getApplicationContext<App>().container
    private val manager = container.sessionManager
    private val drill = ScopeParam(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 2))

    private fun onMain(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)

    private val waitsMs = listOf(0L, 1L, 2L, 4L, 8L, 15L, 30L)

    private fun start(): Job {
        lateinit var start: Job
        onMain { start = CoroutineScope(Dispatchers.Main).launch { manager.start(drill, micPermitted = false) } }
        return start
    }

    private fun finish(start: Job) {
        val giveUpAt = SystemClock.elapsedRealtime() + 5_000
        while (!start.isCompleted && SystemClock.elapsedRealtime() < giveUpAt) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            Thread.sleep(5)
        }
        assertTrue("The start hangs", start.isCompleted)
    }

    /** A rotation while the range screen opens makes the new screen start again. */
    @Test
    fun twoStartsLeaveOneSession() {
        val before = runBlocking { container.training.sessions().first() }.size
        for (waitMs in waitsMs) {
            val first = start()
            Thread.sleep(waitMs)
            val second = start()
            finish(first)
            finish(second)
            onMain { assertTrue("No session after two starts $waitMs ms apart", manager.isActive) }
            runBlocking { withTimeout(5_000) { container.training.sessions().first { it.size == before + 1 } } }
            onMain { manager.stop() }
            runBlocking { withTimeout(5_000) { container.training.sessions().first { it.size == before } } }
        }
    }

    @Test
    fun aStopEndsAStartThatIsStillUnderWay() {
        val before = runBlocking { container.training.sessions().first() }.size
        for (waitMs in waitsMs) {
            val start = start()
            Thread.sleep(waitMs)
            onMain { manager.stop() }
            finish(start)
            onMain {
                assertFalse("Running after a stop at $waitMs ms", manager.isActive)
                assertNull(manager.sessionDbId)
            }
        }
        // No abandoned start is left in the history.
        runBlocking { withTimeout(5_000) { container.training.sessions().first { it.size == before } } }
        assertEquals(before, runBlocking { container.training.sessions().first() }.size)
    }
}
