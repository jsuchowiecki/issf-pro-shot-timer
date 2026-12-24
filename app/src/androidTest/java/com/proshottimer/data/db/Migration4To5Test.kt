package com.proshottimer.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The v4 to v5 upgrade (loudness and confidence of shots). Same approach as
 * [Migration3To4Test], starting from a fresh v4 install; that test covers a
 * database that has already been upgraded from v3.
 */
@RunWith(AndroidJUnit4::class)
class Migration4To5Test {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun createV4Database() {
        context.deleteDatabase(TEST_DB)
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(TEST_DB), null)
        V4_SCHEMA.forEach(db::execSQL)
        db.execSQL("INSERT INTO sessions (id, startedAtEpochMs, endedAtEpochMs, note) VALUES (1, 1000, 2000, NULL)")
        db.execSQL(
            "INSERT INTO series_results (id, sessionId, recordedAtEpochMs, event, seriesKind, scopeLabel, repIndex, " +
                "repCount, windowDurationMs, windowsPacked, actualElapsedMs, expectedShots, firstShotReactionMs, " +
                "verdictText, programBlockId, sighting) VALUES (1, 1, 1001, 'RFPM', 'RFPM_6', 'x', 0, 1, 6000, " +
                "'0:6000', NULL, 5, 900, 'ok', NULL, 1)",
        )
        for ((offset, corrected) in listOf(900 to 0, 1_050 to 0, 900 to 1)) {
            db.execSQL(
                "INSERT INTO shots (seriesId, offsetMs, source, isLate, corrected) " +
                    "VALUES (1, $offset, 'DETECTED', 0, $corrected)",
            )
        }
        db.execSQL("INSERT INTO settings (id, micSensitivity, dryFireSensitivity, noiseFloorRms, dryNoiseFloorRms, " +
            "caliberPreset, audioCues, hapticCues, maxVolumeOverride, readyIntervalMs, readyJitterEnabled, " +
            "afterWindowMs, refractoryMs, interSeriesRestMs, loadPhaseEnabled, loadPhaseMs, language) " +
            "VALUES (1, 0.61, 0.8, 0.004, 0.002, 'RIMFIRE_22', 1, 1, 0, 7000, 0, 1000, 325, 30000, 1, 60000, 'pl')")
        db.version = 4
        db.close()
    }

    @After
    fun deleteDatabase() {
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun upgradeKeepsEveryShotAndLeavesItsLoudnessUnknown() = runBlocking {
        // When: Room opens the v4 file with the v4 to v5 migration
        val room = openMigrated()

        // Then: raw and corrected shots are as they were, with nothing made up for the new columns
        val raw = room.series().shots(1, corrected = false)
        assertEquals(listOf(900L, 1_050L), raw.map { it.offsetMs })
        assertEquals(listOf(900L), room.series().shots(1, corrected = true).map { it.offsetMs })
        raw.forEach {
            assertNull(it.level)
            assertNull(it.confidence)
        }
        assertEquals(true, room.series().seriesById(1)!!.sighting)
        room.close()
    }

    @Test
    fun upgradeKeepsTheSettings() = runBlocking {
        val room = openMigrated()
        val settings = room.settings().get()!!
        assertEquals(0.61f, settings.micSensitivity)
        assertEquals(325, settings.refractoryMs)
        assertEquals("pl", settings.language)
        assertNull(settings.shotLevel)
        assertNull(settings.dryShotLevel)
        room.close()
    }

    @Test
    fun correctingAnUpgradedSeriesLeavesTheRawDetectionsAlone() = runBlocking {
        // Given: an upgraded series
        val room = openMigrated()
        val rawBefore = room.series().shots(1, corrected = false)

        // When: its corrected shots are replaced by measured ones
        val shot = ShotEntity(
            seriesId = 1, offsetMs = 1_050, source = "ADJUSTED", isLate = false,
            corrected = true, level = 0.25f, confidence = 0.9f,
        )
        room.series().replaceCorrected(1, listOf(shot))

        // Then: the new values are stored and the raw rows have not changed
        val stored = room.series().shots(1, corrected = true).single()
        assertEquals(0.25f, stored.level)
        assertEquals(0.9f, stored.confidence)
        assertEquals(rawBefore, room.series().shots(1, corrected = false))
        room.close()
    }

    private fun openMigrated(): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6)
            .build()
            .also { it.openHelper.writableDatabase } // runs the migration and Room's schema validation

    private companion object {
        const val TEST_DB = "migration-4-5-test.db"

        /** The tables of a fresh v4 install, as Room creates them from the v4 entities. */
        val V4_SCHEMA = listOf(
            "CREATE TABLE `sessions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`startedAtEpochMs` INTEGER NOT NULL, `endedAtEpochMs` INTEGER, `note` TEXT)",
            "CREATE TABLE `series_results` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`sessionId` INTEGER NOT NULL, `recordedAtEpochMs` INTEGER NOT NULL, `event` TEXT NOT NULL, " +
                "`seriesKind` TEXT NOT NULL, `scopeLabel` TEXT NOT NULL, `repIndex` INTEGER NOT NULL, " +
                "`repCount` INTEGER NOT NULL, `windowDurationMs` INTEGER NOT NULL, `windowsPacked` TEXT NOT NULL, " +
                "`actualElapsedMs` INTEGER, `expectedShots` INTEGER NOT NULL, `firstShotReactionMs` INTEGER, " +
                "`verdictText` TEXT NOT NULL, `programBlockId` INTEGER, `sighting` INTEGER NOT NULL DEFAULT 0, " +
                "FOREIGN KEY(`sessionId`) REFERENCES `sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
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
                "`dryFireSensitivity` REAL NOT NULL, `dryCalibrated` INTEGER NOT NULL DEFAULT 0, " +
                "`noiseFloorRms` REAL NOT NULL, `dryNoiseFloorRms` REAL NOT NULL, " +
                "`caliberPreset` TEXT NOT NULL, `audioCues` INTEGER NOT NULL, `hapticCues` INTEGER NOT NULL, " +
                "`maxVolumeOverride` INTEGER NOT NULL, `readyIntervalMs` INTEGER NOT NULL, " +
                "`readyJitterEnabled` INTEGER NOT NULL, `afterWindowMs` INTEGER NOT NULL, " +
                "`refractoryMs` INTEGER NOT NULL, `interSeriesRestMs` INTEGER NOT NULL, " +
                "`loadPhaseEnabled` INTEGER NOT NULL, `loadPhaseMs` INTEGER NOT NULL, `language` TEXT NOT NULL, " +
                "`issfRuleset` TEXT NOT NULL DEFAULT 'ISSF_2025', `sightingSeries` INTEGER NOT NULL DEFAULT 0, " +
                "`colorBlindPalette` INTEGER NOT NULL DEFAULT 0, `maxBrightness` INTEGER NOT NULL DEFAULT 1, " +
                "`silenceDuringSession` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))",
        )
    }
}
