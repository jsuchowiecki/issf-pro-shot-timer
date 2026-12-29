package com.proshottimer.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proshottimer.data.db.AppDatabase
import com.proshottimer.data.repo.CorrectedShot
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.data.repo.TrainingRepository
import com.proshottimer.domain.analysis.Verdict
import com.proshottimer.domain.engine.WindowInfo
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.ShotSource
import com.proshottimer.domain.model.TrainingScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What Home offers to repeat. */
@RunWith(AndroidJUnit4::class)
class LastDrillTest {

    private val db = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java,
    ).build()
    private val repo = TrainingRepository(db)

    @After fun close() = db.close()

    private suspend fun save(session: Long, scope: String, shots: List<Long>, sighting: Boolean = false) = repo.saveSeries(
        session, recordedAtEpochMs = 1, IssfEvent.RFPM, SeriesKind.RFPM_6, scope, repIndex = 0, repCount = 5,
        windowDurationMs = 6_000,
        windows = listOf(WindowInfo(0, 0, 0, 0, 6_000, 7_000, 5)), rawOnsets = emptyList(),
        corrected = shots.map { CorrectedShot(it, ShotSource.DETECTED, it > 6_000) },
        firstShotReactionMs = shots.first(), verdictText = "", actualElapsedMs = null, sighting = sighting,
    )

    @Test
    fun theLastDrillIsSummedOverItsSessionWithoutSighting() = runBlocking {
        assertNull(repo.lastDrill().first())
        val scope = "RFPM~SERIES~RFPM_6~5"
        val earlier = repo.startSession(0)
        save(earlier, scope, listOf(900, 2_000, 3_000, 4_000, 5_000))
        val session = repo.startSession(1)
        save(session, scope, listOf(1_000, 2_000, 3_000, 4_000, 5_000))
        save(session, scope, listOf(2_000, 3_000, 4_000, 5_000, 6_500))
        save(session, "STP~SERIES~STP_10~4", listOf(100), sighting = true)

        val last = repo.lastDrill().first()!!
        assertEquals(ScopeParam(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_6, 5)), last.param)
        assertEquals(1_500.0, last.reactionMs!!, 0.01)
        assertEquals(9, last.shotsInWindow)
        assertEquals(10, last.shotsExpected)
    }

    /** What a session's page shows: the kept shots, judged as in the review. */
    @Test
    fun aStoredSeriesIsJudgedAgainFromItsShots() = runBlocking {
        val id = save(repo.startSession(0), "RFPM~SERIES~RFPM_6~5", listOf(1_000, 2_000, 6_500))
        val shots = repo.analysisOf(repo.seriesById(id)!!).shots
        assertEquals(listOf(1_000L, 2_000L, 6_500L), shots.map { it.offsetFromOpenMs })
        assertEquals(listOf(false, false, true), shots.map { it.isLate })
    }

    @Test
    fun aDrillThisVersionCannotReadIsNotOffered() = runBlocking {
        save(repo.startSession(0), "from another version", listOf(1_000))
        assertNull(repo.lastDrill().first())
    }

    /** A session's page words the verdict again, so it must come out as it did in the review. */
    @Test
    fun aStoredSeriesGetsTheVerdictOfItsReview() = runBlocking {
        val session = repo.startSession(0)
        suspend fun judge(vararg shots: Long) = repo.judge(repo.seriesById(save(session, "RFPM~SERIES~RFPM_6~5", shots.toList()))!!)
        assertEquals(Verdict.CleanConsistent(0.0), judge(1_000, 2_000, 3_000, 4_000, 5_000).verdict)
        assertEquals(Verdict.LateShot(5, 500), judge(1_000, 2_000, 3_000, 4_000, 6_500).verdict)
        assertEquals(Verdict.EarlyShot(1, 200), judge(-200, 2_000, 3_000, 4_000, 5_000).verdict)
        judge(1_000, 2_000).let {
            assertEquals(Verdict.Shortfall(2, 5), it.verdict)
            assertTrue(it.detected)
        }
    }

    @Test
    fun shotsEnteredByHandAreNotCalledDetectedLater() = runBlocking {
        val id = save(repo.startSession(0), "RFPM~SERIES~RFPM_6~5", listOf(1_000, 2_000))
        repo.updateCorrected(id, listOf(CorrectedShot(1_000, ShotSource.ADDED, isLate = false)), null, "")
        assertFalse(repo.judge(repo.seriesById(id)!!).detected)
    }
}
