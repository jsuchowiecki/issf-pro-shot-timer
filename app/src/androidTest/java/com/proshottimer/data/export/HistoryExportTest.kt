package com.proshottimer.data.export

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proshottimer.data.db.AppDatabase
import com.proshottimer.data.repo.CorrectedShot
import com.proshottimer.data.repo.RawOnset
import com.proshottimer.data.repo.TrainingRepository
import com.proshottimer.domain.engine.WindowInfo
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.ShotSource
import java.io.File
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val training = TrainingRepository(db)
    private val file = File(context.cacheDir, "export-test.csv")

    @After
    fun cleanUp() {
        db.close()
        file.delete()
    }

    private suspend fun saveOneSeries(): Long {
        val session = training.startSession(1_000)
        return training.saveSeries(
            sessionId = session, recordedAtEpochMs = 2_000, event = IssfEvent.RFPM, kind = SeriesKind.RFPM_4,
            scopeLabel = "RFPM~SERIES~RFPM_4~1", repIndex = 0, repCount = 1, windowDurationMs = 4_000,
            windows = listOf(WindowInfo(0, 0, 0, 10_000, 14_000, 15_000, 5)),
            rawOnsets = listOf(RawOnset(900, 0.5f, 1f), RawOnset(1_050, 0.2f, null)),
            corrected = listOf(CorrectedShot(900, ShotSource.DETECTED, false, 0.5f, 1f)),
            firstShotReactionMs = 900, verdictText = "x", actualElapsedMs = null,
        )
    }

    @Test
    fun aLongerOldFileIsReplacedAndTheHistoryIsNotChanged() = runBlocking {
        val series = saveOneSeries()
        val rawBefore = training.shots(series, corrected = false)
        file.writeText("old\n".repeat(1_000))

        assertTrue(HistoryExport(context, training).save(Uri.fromFile(file), Locale.ENGLISH))

        val lines = file.readLines()
        assertEquals(4, lines.size) // columns, one final shot, two raw sounds
        assertEquals(listOf("final", "raw", "raw"), lines.drop(1).map { it.split(",")[7] })
        assertEquals(rawBefore, training.shots(series, corrected = false))
    }

    @Test
    fun polishSpreadsheetsGetSemicolons() = runBlocking {
        saveOneSeries()
        assertTrue(HistoryExport(context, training).save(Uri.fromFile(file), Locale.forLanguageTag("pl")))
        assertEquals(19, file.readLines().first().split(";").size)
    }

    @Test
    fun aPlaceThatCannotBeWrittenIsReported() = runBlocking {
        val nowhere = Uri.fromFile(File(context.cacheDir, "missing/folder/x.csv"))
        assertFalse(HistoryExport(context, training).save(nowhere, Locale.ENGLISH))
    }
}
