package com.proshottimer.data.db

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/* --------------------------------------------------------------- entities -- */

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long? = null,
    val note: String? = null,
)

/**
 * One fired series. Scheduled window boundaries are stored per exposure in
 * [windowsPacked] ("openMs:closeMs;..." on the series-local timeline, 0 = first
 * open minus reaction context) so duel series stay fully auditable.
 */
@Entity(
    tableName = "series_results",
    foreignKeys = [ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class SeriesResultEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val recordedAtEpochMs: Long,
    val event: String,          // IssfEvent name
    val seriesKind: String,     // SeriesKind name
    /** The scope in ScopeParam encoding, e.g. "RFPM~SERIES~RFPM_6~5"; screens derive the localized label. */
    val scopeLabel: String,
    val repIndex: Int,
    val repCount: Int,
    val windowDurationMs: Long,
    /** "open:close;open:close" - ms offsets from series start; audit trail. */
    val windowsPacked: String,
    /** Set when the shooter manually advanced: real open-to-close time. */
    val actualElapsedMs: Long? = null,
    val expectedShots: Int,
    val firstShotReactionMs: Long? = null,
    /** The verdict as worded at the time. Screens judge the series again, in the language of today. */
    val verdictText: String,
    val programBlockId: Long? = null,
    /** A sighting series: kept in History, left out of Statistics. */
    @ColumnInfo(defaultValue = "0")
    val sighting: Boolean = false,
)

/**
 * Shot timestamps, ms from the series' first window open. Raw detections
 * (corrected = false) are immutable audit data; the corrected set
 * (corrected = true) is what feedback and statistics use.
 */
@Entity(
    tableName = "shots",
    foreignKeys = [ForeignKey(SeriesResultEntity::class, ["id"], ["seriesId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("seriesId")],
)
data class ShotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val seriesId: Long,
    val offsetMs: Long,
    val source: String, // ShotSource name
    val isLate: Boolean,
    val corrected: Boolean,
    /** Loudness, 0..1 of full scale (Onset.level). Null for shots added by hand and before v5. */
    val level: Float? = null,
    /**
     * DetectedShot.confidence. A raw row with a level but no confidence is a sound
     * the app set aside itself: a cue tone, an echo or the target impact.
     */
    val confidence: Float? = null,
)

@Entity(tableName = "programs")
data class ProgramEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val isBuiltIn: Boolean,
)

@Entity(
    tableName = "program_blocks",
    foreignKeys = [ForeignKey(ProgramEntity::class, ["id"], ["programId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("programId")],
)
data class ProgramBlockEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val programId: Long,
    val orderIndex: Int,
    /** Compact scope encoding, same format the nav layer uses (ScopeParam). */
    val scopeCode: String,
    val restMs: Long,
    val note: String? = null,
)

/** Single-row settings table (id fixed to 1). */
@Entity(tableName = "settings")
data class SettingsEntity(
    @PrimaryKey val id: Int = 1,
    val micSensitivity: Float = 0.5f,
    val dryFireSensitivity: Float = 0.8f,
    /** Set once the user has ever run the dry-fire ambient calibration; gates the first-run nudge. */
    @ColumnInfo(defaultValue = "0")
    val dryCalibrated: Boolean = false,
    val noiseFloorRms: Float = 0.002f,
    val dryNoiseFloorRms: Float = 0.002f,
    val caliberPreset: String = "RIMFIRE_22",
    val audioCues: Boolean = true,
    val hapticCues: Boolean = true,
    val maxVolumeOverride: Boolean = false,
    val readyIntervalMs: Long = 7_000,
    val readyJitterEnabled: Boolean = false,
    /** Post-close registration window; onsets in it are OT shots. */
    val afterWindowMs: Long = 1_000,
    /** See DetectorConfig.LIVE_FIRE_REFRACTORY_MS for why 300. */
    val refractoryMs: Int = 300,
    /** At least one minute before the next LOAD, rules 8.7.6.4 and 8.7.6.5. */
    val interSeriesRestMs: Long = 60_000,
    val loadPhaseEnabled: Boolean = true,
    val loadPhaseMs: Long = 60_000,
    /** "system", "en" or "pl". */
    val language: String = "system",
    /** IssfRuleset name. The 2025 edition is in force since 1 January 2026. */
    @ColumnInfo(defaultValue = "ISSF_2025")
    val issfRuleset: String = "ISSF_2025",
    /** Add the ISSF sighting series before each stage (see SessionPlanner). */
    @ColumnInfo(defaultValue = "0")
    val sightingSeries: Boolean = false,
    /** Blue/orange range colours instead of red/green, for red-green colour blindness. */
    @ColumnInfo(defaultValue = "0")
    val colorBlindPalette: Boolean = false,
    /** Force full screen brightness while range mode is showing (sunlit benches). */
    @ColumnInfo(defaultValue = "1")
    val maxBrightness: Boolean = true,
    /** Switch on Do Not Disturb (alarms only) for the session, so a call cannot abort a series. */
    @ColumnInfo(defaultValue = "0")
    val silenceDuringSession: Boolean = false,
    /** How loud the shooter's own shots are here, from guided calibration; null until that has run. */
    val shotLevel: Float? = null,
    val dryShotLevel: Float? = null,
    /** Speak LOAD, ATTENTION and UNLOAD. */
    @ColumnInfo(defaultValue = "0")
    val spokenCommands: Boolean = false,
    /** How early the open and close tones are sent to Bluetooth headphones, to be heard on time. */
    @ColumnInfo(defaultValue = "0")
    val bluetoothLeadMs: Long = 0,
)

/* ------------------------------------------------------------------- DAOs -- */

/** A session row plus how many series were saved into it (History list display). */
data class SessionWithCount(
    @Embedded val session: SessionEntity,
    val seriesCount: Int,
)

@Dao
interface SessionDao {
    @Insert suspend fun insert(session: SessionEntity): Long
    @Update suspend fun update(session: SessionEntity)
    @Query("SELECT * FROM sessions ORDER BY startedAtEpochMs DESC") fun all(): Flow<List<SessionEntity>>
    @Query(
        "SELECT sessions.*, (SELECT COUNT(*) FROM series_results WHERE series_results.sessionId = sessions.id) " +
            "AS seriesCount FROM sessions ORDER BY startedAtEpochMs DESC",
    )
    fun allWithCounts(): Flow<List<SessionWithCount>>
    @Query("SELECT * FROM sessions WHERE id = :id") suspend fun byId(id: Long): SessionEntity?
    @Query("DELETE FROM sessions WHERE id = :id") suspend fun delete(id: Long)
    @Query(
        "DELETE FROM sessions WHERE endedAtEpochMs IS NULL AND startedAtEpochMs < :beforeEpochMs " +
            "AND id NOT IN (SELECT sessionId FROM series_results)",
    )
    suspend fun deleteEmptyOpen(beforeEpochMs: Long)
    @Query(
        "UPDATE sessions SET endedAtEpochMs = " +
            "(SELECT MAX(recordedAtEpochMs) FROM series_results WHERE sessionId = sessions.id) " +
            "WHERE endedAtEpochMs IS NULL AND startedAtEpochMs < :beforeEpochMs",
    )
    suspend fun endOpenAtLastSeries(beforeEpochMs: Long)

    /** Ends what a killed process left open. */
    @Transaction
    suspend fun closeInterrupted(beforeEpochMs: Long) {
        deleteEmptyOpen(beforeEpochMs)
        endOpenAtLastSeries(beforeEpochMs)
    }
}

@Dao
interface SeriesDao {
    @Insert suspend fun insertSeries(series: SeriesResultEntity): Long
    @Insert suspend fun insertShots(shots: List<ShotEntity>)
    @Query("SELECT * FROM series_results WHERE sessionId = :sessionId ORDER BY id")
    fun bySession(sessionId: Long): Flow<List<SeriesResultEntity>>
    @Query("SELECT * FROM series_results ORDER BY recordedAtEpochMs") suspend fun all(): List<SeriesResultEntity>
    @Query("SELECT * FROM series_results WHERE sighting = 0 ORDER BY recordedAtEpochMs")
    suspend fun allMatchSeries(): List<SeriesResultEntity>
    @Query("SELECT * FROM series_results WHERE sighting = 0 ORDER BY id DESC LIMIT 1")
    fun latest(): Flow<SeriesResultEntity?>
    @Query("SELECT * FROM series_results WHERE sessionId = :sessionId AND scopeLabel = :scopeLabel AND sighting = 0")
    suspend fun ofDrill(sessionId: Long, scopeLabel: String): List<SeriesResultEntity>
    @Query("SELECT * FROM shots WHERE seriesId = :seriesId AND corrected = :corrected ORDER BY offsetMs")
    suspend fun shots(seriesId: Long, corrected: Boolean): List<ShotEntity>
    @Query("DELETE FROM shots WHERE seriesId = :seriesId AND corrected = 1") suspend fun deleteCorrected(seriesId: Long)
    @Query("SELECT * FROM series_results WHERE id = :id") suspend fun seriesById(id: Long): SeriesResultEntity?
    @Query("SELECT COUNT(*) FROM series_results WHERE sessionId = :sessionId") suspend fun countForSession(sessionId: Long): Int
    @Update suspend fun updateSeries(series: SeriesResultEntity)

    /** Replaces the corrected shot set after a re-edit; raw rows are never touched. */
    @Transaction
    suspend fun replaceCorrected(seriesId: Long, corrected: List<ShotEntity>) {
        deleteCorrected(seriesId)
        insertShots(corrected)
    }
}

@Dao
interface ProgramDao {
    @Insert suspend fun insertProgram(program: ProgramEntity): Long
    @Insert suspend fun insertBlocks(blocks: List<ProgramBlockEntity>)
    @Delete suspend fun deleteProgram(program: ProgramEntity)
    @Query("SELECT * FROM programs ORDER BY isBuiltIn DESC, name") fun all(): Flow<List<ProgramEntity>>
    @Query("SELECT * FROM program_blocks WHERE programId = :programId ORDER BY orderIndex")
    suspend fun blocks(programId: Long): List<ProgramBlockEntity>
    @Query("SELECT COUNT(*) FROM programs WHERE isBuiltIn = 1") suspend fun builtInCount(): Int
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM settings WHERE id = 1") fun flow(): Flow<SettingsEntity?>
    @Query("SELECT * FROM settings WHERE id = 1") suspend fun get(): SettingsEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(settings: SettingsEntity)
}

/* -------------------------------------------------------------- database -- */

@Database(
    entities = [
        SessionEntity::class, SeriesResultEntity::class, ShotEntity::class,
        ProgramEntity::class, ProgramBlockEntity::class, SettingsEntity::class,
    ],
    version = 6,
    exportSchema = true, // to app/schemas, reviewed and committed with every version,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao
    abstract fun series(): SeriesDao
    abstract fun programs(): ProgramDao
    abstract fun settings(): SettingsDao

    companion object {
        /** v2: settings.dryCalibrated flag for the first-run calibration nudge. */
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE settings ADD COLUMN dryCalibrated INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v3: range-test corrections. The post-close registration window grows
         * to 1 s (OT shots) and the refractory to 300 ms (25 m target-impact
         * echo). Both are persisted, so existing rows need updating - but only
         * where they still hold the old default, so a deliberately tuned value
         * is never overwritten.
         */
        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE settings SET afterWindowMs = 1000 WHERE afterWindowMs = 300")
                db.execSQL("UPDATE settings SET refractoryMs = 300 WHERE refractoryMs = 150")
            }
        }

        /**
         * v4: ISSF 2025 rulebook. Settings gain the ruleset and the range-safety
         * options; series gain the sighting flag. The precision kind was renamed
         * from PRECISION_300 (its length now depends on the ruleset), so stored
         * series and program blocks are rewritten to the new name.
         */
        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE settings ADD COLUMN issfRuleset TEXT NOT NULL DEFAULT 'ISSF_2025'")
                db.execSQL("ALTER TABLE settings ADD COLUMN sightingSeries INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE settings ADD COLUMN colorBlindPalette INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE settings ADD COLUMN maxBrightness INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE settings ADD COLUMN silenceDuringSession INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE series_results ADD COLUMN sighting INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE series_results SET seriesKind = 'PRECISION' WHERE seriesKind = 'PRECISION_300'")
                db.execSQL(
                    "UPDATE program_blocks SET scopeCode = REPLACE(scopeCode, '~PRECISION_300~', '~PRECISION~') " +
                        "WHERE scopeCode LIKE '%~PRECISION_300~%'",
                )
            }
        }

        /**
         * v5: loudness and confidence of each shot, and the shooter's usual level.
         * All nullable: nobody measured these for existing rows, so they stay unknown.
         */
        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE shots ADD COLUMN level REAL")
                db.execSQL("ALTER TABLE shots ADD COLUMN confidence REAL")
                db.execSQL("ALTER TABLE settings ADD COLUMN shotLevel REAL")
                db.execSQL("ALTER TABLE settings ADD COLUMN dryShotLevel REAL")
            }
        }

        /**
         * v6: spoken commands, early Bluetooth sound, and the rulebook's one-minute
         * rest. As in v3, the rest changes only where it still holds the old default.
         */
        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE settings ADD COLUMN spokenCommands INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE settings ADD COLUMN bluetoothLeadMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE settings SET interSeriesRestMs = 60000 WHERE interSeriesRestMs = 30000")
            }
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "proshottimer.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .build()
    }
}
