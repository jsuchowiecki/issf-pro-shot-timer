package com.proshottimer.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proshottimer.data.db.AppDatabase
import com.proshottimer.data.db.SeriesResultEntity
import com.proshottimer.data.repo.CorrectedShot
import com.proshottimer.data.repo.TrainingRepository
import com.proshottimer.data.repo.specForKind
import com.proshottimer.domain.engine.ScheduleBuilder
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.SeriesSpec
import com.proshottimer.domain.model.ShotSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Series the shooter ended early with Advance must not break Progress, Home or the CSV file. */
@RunWith(AndroidJUnit4::class)
class AdvancedSeriesTest {

    private val db = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java,
    ).build()
    private val repo = TrainingRepository(db)

    @After fun close() = db.close()

    @Test
    fun aRowFromAnEarlierVersionWithTheRealOpenTimeIsReadable() = runBlocking {
        // Given: an STP 150 s series ended after 147.575 s, as earlier versions stored it
        val session = repo.startSession(0)
        db.series().insertSeries(
            SeriesResultEntity(
                sessionId = session, recordedAtEpochMs = 1, event = "STP", seriesKind = "STP_150",
                scopeLabel = "STP~SERIES~STP_150~1", repIndex = 0, repCount = 1, windowDurationMs = 147_575,
                windowsPacked = "0:147575", actualElapsedMs = 147_575, expectedShots = 5, verdictText = "",
            ),
        )

        // Then: Progress and Home both load it as the 150 s series it was
        assertEquals(150_000, repo.statsPoints().single().windowMs)
        assertEquals(150_000, repo.exportSeries().single().windowMs)
        assertEquals(5, repo.lastDrill().first()!!.shotsExpected)
    }

    @Test
    fun endingAWindowEarlyStoresThePlannedLengthAndTheRealOne() = runBlocking {
        val spec = SeriesSpec.stp(150_000)
        val windows = ScheduleBuilder.build(listOf(spec)).collapseWindow(0, 90_000).windows
        val id = repo.saveSeries(
            repo.startSession(0), recordedAtEpochMs = 1, IssfEvent.STP, spec.kind, "STP~SERIES~STP_150~1",
            repIndex = 0, repCount = 1, windowDurationMs = spec.windowMs, windows = windows, rawOnsets = emptyList(),
            corrected = listOf(CorrectedShot(91_000, ShotSource.ADDED, isLate = true)),
            firstShotReactionMs = 91_000, verdictText = "", actualElapsedMs = 90_000,
        )
        val stored = db.series().seriesById(id)!!
        assertEquals(150_000, stored.windowDurationMs)
        assertEquals("0:90000", stored.windowsPacked)
        assertEquals(1, repo.statsPoints().single().lateCount)
    }

    @Test
    fun everyKindIsReadableWhateverLengthIsStored() {
        SeriesKind.entries.forEach { assertEquals(it, specForKind(it, windowMs = 1_234, expectedShots = 5).kind) }
    }
}
