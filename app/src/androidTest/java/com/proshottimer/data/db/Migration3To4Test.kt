package com.proshottimer.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proshottimer.domain.model.SeriesKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The v3 to v4 upgrade (ISSF 2025 rulebook). The schema was not exported then, so the
 * v3 database is built from the DDL a real v3 install holds (taken from a phone
 * running the 0.1.0 build), filled with rows, and opened through Room with the
 * production migration. Room's own schema validation then fails the open if the
 * migrated tables differ from the current entities, defaults included.
 */
@RunWith(AndroidJUnit4::class)
class Migration3To4Test {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun createV3Database() {
        context.deleteDatabase(TEST_DB)
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(TEST_DB), null)
        V3_SCHEMA.forEach(db::execSQL)
        db.execSQL("INSERT INTO sessions (id, startedAtEpochMs, endedAtEpochMs, note) VALUES (1, 1000, 2000, NULL)")
        db.execSQL(seriesRow(id = 1, kind = "PRECISION_300", windowMs = 300_000))
        db.execSQL(seriesRow(id = 2, kind = "RFPM_4", windowMs = 4_000))
        db.execSQL("INSERT INTO shots (seriesId, offsetMs, source, isLate, corrected) VALUES (1, 41000, 'DETECTED', 0, 0)")
        db.execSQL("INSERT INTO shots (seriesId, offsetMs, source, isLate, corrected) VALUES (1, 41000, 'DETECTED', 0, 1)")
        db.execSQL("INSERT INTO programs (id, name, isBuiltIn) VALUES (1, 'CFP precision', 0)")
        db.execSQL(blockRow(id = 1, order = 0, code = "CFP~SERIES~PRECISION_300~3"))
        db.execSQL(blockRow(id = 2, order = 1, code = "RFPM~SERIES~RFPM_8~2"))
        db.execSQL(
            "INSERT INTO settings VALUES (1, 0.56, 0.8, 0.002, 0.002, 'RIMFIRE_22', 1, 1, 0, 6000, 1, " +
                "1000, 350, 30000, 1, 60000, 'pl', 1)",
        )
        db.version = 3
        db.close()
    }

    @After
    fun deleteDatabase() {
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun upgradeKeepsHistoryAndRenamesThePrecisionKind() = runBlocking {
        // When: Room opens the v3 file with the production migrations
        val room = openMigrated()

        // Then: every row survives and the old precision name is gone
        val series = room.series().all()
        assertEquals(2, series.size)
        assertEquals("PRECISION", series.single { it.id == 1L }.seriesKind)
        assertEquals("RFPM_4", series.single { it.id == 2L }.seriesKind)
        assertTrue(series.none { it.sighting })
        assertEquals(1, room.series().shots(1, corrected = false).size)
        assertEquals(1, room.series().shots(1, corrected = true).size)

        // Then: the stored name is the new enum name, without the legacy fallback
        assertEquals(SeriesKind.PRECISION, SeriesKind.valueOf(series.single { it.id == 1L }.seriesKind))

        // Then: only the precision block is rewritten
        val blocks = room.programs().blocks(1)
        assertEquals(listOf("CFP~SERIES~PRECISION~3", "RFPM~SERIES~RFPM_8~2"), blocks.map { it.scopeCode })
        room.close()
    }

    @Test
    fun upgradeKeepsTunedSettingsAndAddsTheNewDefaults() = runBlocking {
        // When: Room opens the v3 file with the production migrations
        val room = openMigrated()

        // Then: values the shooter set are untouched
        val settings = room.settings().get()!!
        assertEquals(6_000, settings.readyIntervalMs)
        assertTrue(settings.readyJitterEnabled)
        assertEquals(350, settings.refractoryMs)
        assertEquals("pl", settings.language)
        assertTrue(settings.dryCalibrated)

        // Then: the new columns take the v4 defaults
        assertEquals("ISSF_2025", settings.issfRuleset)
        assertFalse(settings.sightingSeries)
        assertFalse(settings.colorBlindPalette)
        assertTrue(settings.maxBrightness)
        assertFalse(settings.silenceDuringSession)
        room.close()
    }

    private fun openMigrated(): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6)
            .build()
            .also { it.openHelper.writableDatabase } // runs the migration and Room's schema validation

    private fun seriesRow(id: Long, kind: String, windowMs: Long) =
        "INSERT INTO series_results (id, sessionId, recordedAtEpochMs, event, seriesKind, scopeLabel, repIndex, " +
            "repCount, windowDurationMs, windowsPacked, actualElapsedMs, expectedShots, firstShotReactionMs, " +
            "verdictText, programBlockId) VALUES ($id, 1, ${1000 + id}, 'CFP', '$kind', '$kind x1', 0, 1, " +
            "$windowMs, '0:$windowMs', NULL, 5, 900, 'ok', NULL)"

    private fun blockRow(id: Long, order: Int, code: String) =
        "INSERT INTO program_blocks (id, programId, orderIndex, scopeCode, restMs, note) " +
            "VALUES ($id, 1, $order, '$code', 30000, NULL)"

    internal companion object {
        private const val TEST_DB = "migration-3-4-test.db"

        /** The tables of a v3 install, as sqlite_master shows them (1->2 added dryCalibrated by ALTER). */
        val V3_SCHEMA = listOf(
            "CREATE TABLE `sessions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`startedAtEpochMs` INTEGER NOT NULL, `endedAtEpochMs` INTEGER, `note` TEXT)",
            "CREATE TABLE `series_results` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`sessionId` INTEGER NOT NULL, `recordedAtEpochMs` INTEGER NOT NULL, `event` TEXT NOT NULL, " +
                "`seriesKind` TEXT NOT NULL, `scopeLabel` TEXT NOT NULL, `repIndex` INTEGER NOT NULL, " +
                "`repCount` INTEGER NOT NULL, `windowDurationMs` INTEGER NOT NULL, `windowsPacked` TEXT NOT NULL, " +
                "`actualElapsedMs` INTEGER, `expectedShots` INTEGER NOT NULL, `firstShotReactionMs` INTEGER, " +
                "`verdictText` TEXT NOT NULL, `programBlockId` INTEGER, FOREIGN KEY(`sessionId`) " +
                "REFERENCES `sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX `index_series_results_sessionId` ON `series_results` (`sessionId`)",
            "CREATE TABLE `shots` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `seriesId` INTEGER NOT NULL, " +
                "`offsetMs` INTEGER NOT NULL, `source` TEXT NOT NULL, `isLate` INTEGER NOT NULL, " +
                "`corrected` INTEGER NOT NULL, FOREIGN KEY(`seriesId`) REFERENCES `series_results`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX `index_shots_seriesId` ON `shots` (`seriesId`)",
            "CREATE TABLE `programs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                "`isBuiltIn` INTEGER NOT NULL)",
            "CREATE TABLE `program_blocks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`programId` INTEGER NOT NULL, `orderIndex` INTEGER NOT NULL, `scopeCode` TEXT NOT NULL, " +
                "`restMs` INTEGER NOT NULL, `note` TEXT, FOREIGN KEY(`programId`) REFERENCES `programs`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX `index_program_blocks_programId` ON `program_blocks` (`programId`)",
            "CREATE TABLE `settings` (`id` INTEGER NOT NULL, `micSensitivity` REAL NOT NULL, " +
                "`dryFireSensitivity` REAL NOT NULL, `noiseFloorRms` REAL NOT NULL, `dryNoiseFloorRms` REAL NOT NULL, " +
                "`caliberPreset` TEXT NOT NULL, `audioCues` INTEGER NOT NULL, `hapticCues` INTEGER NOT NULL, " +
                "`maxVolumeOverride` INTEGER NOT NULL, `readyIntervalMs` INTEGER NOT NULL, " +
                "`readyJitterEnabled` INTEGER NOT NULL, `afterWindowMs` INTEGER NOT NULL, " +
                "`refractoryMs` INTEGER NOT NULL, `interSeriesRestMs` INTEGER NOT NULL, " +
                "`loadPhaseEnabled` INTEGER NOT NULL, `loadPhaseMs` INTEGER NOT NULL, `language` TEXT NOT NULL, " +
                "dryCalibrated INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))",
            "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
            "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'eb98b370f1866dd761e08b9354c3ca01')",
        )
    }
}
