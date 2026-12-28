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

/**
 * The oldest upgrades, v1 to v3, followed through to the current version. The v1
 * tables are those of v3 without `settings.dryCalibrated`, the one column that
 * 1 to 2 added; 2 to 3 changed values only.
 */
@RunWith(AndroidJUnit4::class)
class Migration1To3Test {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun createV1Database(afterWindowMs: Long, refractoryMs: Int) {
        context.deleteDatabase(TEST_DB)
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(TEST_DB), null)
        Migration3To4Test.V3_SCHEMA
            .filterNot { "room_master_table" in it } // Room writes the current identity itself after migrating
            .map { it.replace("dryCalibrated INTEGER NOT NULL DEFAULT 0, ", "") }
            .forEach(db::execSQL)
        db.execSQL("INSERT INTO sessions (id, startedAtEpochMs, endedAtEpochMs, note) VALUES (1, 1000, 2000, NULL)")
        db.execSQL(
            "INSERT INTO settings VALUES (1, 0.56, 0.8, 0.002, 0.002, 'RIMFIRE_22', 1, 1, 0, 7000, 0, " +
                "$afterWindowMs, $refractoryMs, 45000, 1, 60000, 'pl')",
        )
        db.version = 1
        db.close()
    }

    @After
    fun deleteDatabase() {
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun theOldDetectionDefaultsAreCorrected() = runBlocking {
        createV1Database(afterWindowMs = 300, refractoryMs = 150)
        val room = openMigrated()
        val settings = room.settings().get()!!
        assertEquals(1_000, settings.afterWindowMs)
        assertEquals(300, settings.refractoryMs)
        assertFalse(settings.dryCalibrated)
        assertEquals("pl", settings.language)
        assertEquals(1L, room.sessions().byId(1)?.id)
        room.close()
    }

    @Test
    fun valuesTheShooterTunedAreKept() = runBlocking {
        createV1Database(afterWindowMs = 500, refractoryMs = 220)
        val room = openMigrated()
        val settings = room.settings().get()!!
        assertEquals(500, settings.afterWindowMs)
        assertEquals(220, settings.refractoryMs)
        assertEquals(45_000, settings.interSeriesRestMs)
        room.close()
    }

    private fun openMigrated(): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(
                AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4,
                AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6,
            )
            .build()
            .also { it.openHelper.writableDatabase } // runs the migrations and Room's schema validation

    private companion object {
        const val TEST_DB = "migration-1-3-test.db"
    }
}
