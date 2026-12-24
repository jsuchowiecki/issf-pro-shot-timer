package com.proshottimer.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** The v5 to v6 upgrade: one-minute rest, spoken commands and early Bluetooth sound. */
@RunWith(AndroidJUnit4::class)
class Migration5To6Test {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun createV5Database(restMs: Long) {
        context.deleteDatabase(TEST_DB)
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(TEST_DB), null)
        V5_SCHEMA.forEach(db::execSQL)
        db.execSQL("INSERT INTO sessions (id, startedAtEpochMs, endedAtEpochMs, note) VALUES (1, 1000, 2000, NULL)")
        db.execSQL(
            "INSERT INTO series_results (id, sessionId, recordedAtEpochMs, event, seriesKind, scopeLabel, repIndex, " +
                "repCount, windowDurationMs, windowsPacked, actualElapsedMs, expectedShots, firstShotReactionMs, " +
                "verdictText, programBlockId, sighting) VALUES (1, 1, 1001, 'RFPM', 'RFPM_6', 'x', 0, 1, 6000, " +
                "'0:6000', NULL, 5, 900, 'ok', NULL, 0)",
        )
        db.execSQL(
            "INSERT INTO shots (seriesId, offsetMs, source, isLate, corrected, level, confidence) " +
                "VALUES (1, 900, 'DETECTED', 0, 0, 0.5, 0.9), (1, 910, 'ADJUSTED', 0, 1, 0.5, 0.9)",
        )
        db.execSQL(
            "INSERT INTO settings (id, micSensitivity, dryFireSensitivity, noiseFloorRms, dryNoiseFloorRms, " +
                "caliberPreset, audioCues, hapticCues, maxVolumeOverride, readyIntervalMs, readyJitterEnabled, " +
                "afterWindowMs, refractoryMs, interSeriesRestMs, loadPhaseEnabled, loadPhaseMs, language, shotLevel) " +
                "VALUES (1, 0.61, 0.8, 0.004, 0.002, 'RIMFIRE_22', 1, 1, 0, 7000, 0, 1000, 325, $restMs, 1, 60000, " +
                "'pl', 0.25)",
        )
        db.version = 5
        db.close()
    }

    @After
    fun deleteDatabase() {
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun theOldDefaultRestBecomesOneMinuteAndTheRestOfTheSettingsStay() = runBlocking {
        createV5Database(restMs = 30_000)
        val room = openMigrated()
        val settings = room.settings().get()!!
        assertEquals(60_000, settings.interSeriesRestMs)
        assertEquals(0.61f, settings.micSensitivity)
        assertEquals(0.25f, settings.shotLevel)
        assertEquals("pl", settings.language)
        // Nothing new makes a sound until it is switched on.
        assertFalse(settings.spokenCommands)
        assertEquals(0, settings.bluetoothLeadMs)
        room.close()
    }

    @Test
    fun aRestTheShooterChoseIsKept() = runBlocking {
        createV5Database(restMs = 20_000)
        val room = openMigrated()
        assertEquals(20_000, room.settings().get()!!.interSeriesRestMs)
        room.close()
    }

    @Test
    fun savedShotsAreUntouched() = runBlocking {
        createV5Database(restMs = 30_000)
        val room = openMigrated()
        val raw = room.series().shots(1, corrected = false).single()
        assertEquals(900, raw.offsetMs)
        assertEquals(0.9f, raw.confidence)
        assertEquals(910, room.series().shots(1, corrected = true).single().offsetMs)
        room.close()
    }

    private fun openMigrated(): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_5_6)
            .build()
            .also { it.openHelper.writableDatabase } // runs the migration and Room's schema validation

    private companion object {
        const val TEST_DB = "migration-5-6-test.db"

        /** The tables of a fresh v5 install, as Room creates them from the v5 entities. */
        val V5_SCHEMA = listOf(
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
                "`corrected` INTEGER NOT NULL, `level` REAL, `confidence` REAL, FOREIGN KEY(`seriesId`) REFERENCES `series_results`(`id`) " +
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
                "`silenceDuringSession` INTEGER NOT NULL DEFAULT 0, `shotLevel` REAL, `dryShotLevel` REAL, " +
                "PRIMARY KEY(`id`))",
        )
    }
}
