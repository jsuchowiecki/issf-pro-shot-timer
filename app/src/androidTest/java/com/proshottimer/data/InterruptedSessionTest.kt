package com.proshottimer.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proshottimer.data.db.AppDatabase
import com.proshottimer.data.db.SeriesResultEntity
import com.proshottimer.data.db.SessionEntity
import com.proshottimer.data.repo.TrainingRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Sessions Android cut off by killing the app. */
@RunWith(AndroidJUnit4::class)
class InterruptedSessionTest {

    private val db = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java,
    ).build()

    @After fun close() = db.close()

    private suspend fun session(startedAt: Long, endedAt: Long? = null, vararg seriesAt: Long): Long {
        val id = db.sessions().insert(SessionEntity(startedAtEpochMs = startedAt, endedAtEpochMs = endedAt))
        seriesAt.forEach {
            db.series().insertSeries(
                SeriesResultEntity(
                    sessionId = id, recordedAtEpochMs = it, event = "RFPM", seriesKind = "RFPM_6", scopeLabel = "",
                    repIndex = 0, repCount = 1, windowDurationMs = 6_000, windowsPacked = "0:6000", expectedShots = 5,
                    verdictText = "",
                ),
            )
        }
        return id
    }

    @Test
    fun theyEndWithTheirLastSeriesOrGoAwayWhenEmpty() = runBlocking {
        val cutOff = session(startedAt = 100, seriesAt = longArrayOf(150, 180))
        session(startedAt = 200)
        val finished = session(startedAt = 300, endedAt = 400, seriesAt = longArrayOf(350))
        val running = session(startedAt = 1_000) // started by this process, before the clean-up got its turn

        TrainingRepository(db).closeInterruptedSessions(processStartEpochMs = 1_000)

        assertEquals(
            mapOf(cutOff to 180L, finished to 400L, running to null),
            db.sessions().all().first().associate { it.id to it.endedAtEpochMs },
        )
    }
}
