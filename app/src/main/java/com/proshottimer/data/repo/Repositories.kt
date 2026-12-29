package com.proshottimer.data.repo

import com.proshottimer.data.db.AppDatabase
import com.proshottimer.data.db.ProgramBlockEntity
import com.proshottimer.data.db.ProgramEntity
import com.proshottimer.data.db.SeriesResultEntity
import com.proshottimer.data.db.SessionEntity
import com.proshottimer.data.db.SessionWithCount
import com.proshottimer.data.db.SettingsEntity
import com.proshottimer.data.db.ShotEntity
import com.proshottimer.domain.analysis.FeedbackComputer
import com.proshottimer.domain.analysis.SeriesAnalysis
import com.proshottimer.domain.analysis.SeriesAnalyzer
import com.proshottimer.domain.analysis.Verdict
import com.proshottimer.domain.detection.DetectorConfig
import com.proshottimer.domain.engine.WindowInfo
import com.proshottimer.domain.export.ExportSeries
import com.proshottimer.domain.export.ExportShot
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.IssfRules
import com.proshottimer.domain.model.IssfRuleset
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.SeriesSpec
import com.proshottimer.domain.model.ShotSource
import com.proshottimer.domain.model.StageType
import com.proshottimer.domain.model.TimingConfig
import com.proshottimer.domain.model.TrainingScope
import com.proshottimer.domain.stats.SeriesStatsPoint
import com.proshottimer.domain.stats.Statistics
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/* ------------------------------------------------------------ scope codec -- */

/**
 * Compact, route-safe scope encoding shared by navigation and program blocks:
 * "EVENT~MODE~detail~reps", e.g. "RFPM~SERIES~RFPM_6~5", "SP~STAGE~DUEL_STAGE~1",
 * "RFPM~CUSTOM~5500x3~2", "DRY_FIRE~DRY~4000~10". '~' because it is legal and
 * unambiguous inside a Navigation route path segment (':' and '/' are not).
 */
data class ScopeParam(
    val event: IssfEvent,
    val scope: TrainingScope,
) {
    fun encode(): String = when (val s = scope) {
        is TrainingScope.FullMatch -> "${event.name}~MATCH~-~1"
        is TrainingScope.SingleStage -> "${event.name}~STAGE~${s.stage.name}~1"
        is TrainingScope.IsolatedSeries -> "${event.name}~SERIES~${s.kind.name}~${s.reps}"
        is TrainingScope.Custom -> "${event.name}~CUSTOM~${s.windowMs}x${s.expectedShots}~${s.reps}"
        is TrainingScope.DryFire -> "${event.name}~DRY~${s.windowMs}~${s.reps}"
    }

    companion object {
        fun decode(code: String): ScopeParam {
            val (event, mode, detail, reps) = code.split("~", limit = 4)
            val e = IssfEvent.valueOf(event)
            val n = reps.toInt()
            val scope = when (mode) {
                "MATCH" -> TrainingScope.FullMatch
                "STAGE" -> TrainingScope.SingleStage(StageType.valueOf(detail))
                "SERIES" -> TrainingScope.IsolatedSeries(SeriesKind.fromName(detail), n)
                "CUSTOM" -> detail.split("x").let { (w, shots) ->
                    TrainingScope.Custom(w.toLong(), shots.toInt(), n)
                }
                "DRY" -> TrainingScope.DryFire(detail.toLong(), n)
                else -> throw IllegalArgumentException("Bad scope code: $code")
            }
            return ScopeParam(e, scope)
        }
    }
}

/**
 * Rebuilds the SeriesSpec a stored series was fired under. Where the kind fixes the
 * window, [windowMs] is not looked at: earlier versions stored the time a window was
 * really open, which is shorter when the shooter ended it with Advance.
 */
fun specForKind(kind: SeriesKind, windowMs: Long, expectedShots: Int): SeriesSpec = when (kind) {
    SeriesKind.RFPM_8 -> SeriesSpec.rfpm(IssfRules.RFPM_WINDOW_8_MS)
    SeriesKind.RFPM_6 -> SeriesSpec.rfpm(IssfRules.RFPM_WINDOW_6_MS)
    SeriesKind.RFPM_4 -> SeriesSpec.rfpm(IssfRules.RFPM_WINDOW_4_MS)
    SeriesKind.STP_150 -> SeriesSpec.stp(IssfRules.STP_WINDOW_150_MS)
    SeriesKind.STP_20 -> SeriesSpec.stp(IssfRules.STP_WINDOW_20_MS)
    SeriesKind.STP_10 -> SeriesSpec.stp(IssfRules.STP_WINDOW_10_MS)
    // The stored length, not today's rule: a 2023-era 300 s series replays as 300 s.
    SeriesKind.PRECISION -> SeriesSpec.precision(windowMs)
    SeriesKind.DUEL -> SeriesSpec.duel()
    SeriesKind.DRY_FIRE -> SeriesSpec.dryFire(windowMs)
    SeriesKind.CUSTOM -> SeriesSpec.custom(windowMs, expectedShots)
}

/** "open:close;open:close" codec for the per-exposure audit trail. */
object WindowsCodec {
    fun pack(windows: List<WindowInfo>, seriesZeroMs: Long): String =
        windows.joinToString(";") { "${it.openAtMs - seriesZeroMs}:${it.closeAtMs - seriesZeroMs}" }

    fun unpack(packed: String, afterWindowMs: Long = 300): List<WindowInfo> =
        packed.split(";").mapIndexed { i, pair ->
            val (open, close) = pair.split(":").map { it.toLong() }
            WindowInfo(
                index = i, series = 0, exposure = i,
                openAtMs = open, closeAtMs = close, afterEndAtMs = close + afterWindowMs,
                expectedShots = 1, // not used by analysis reconstruction
            )
        }
}

/* --------------------------------------------------------------- training -- */

data class CorrectedShot(
    val offsetMs: Long,
    val source: ShotSource,
    val isLate: Boolean,
    /** What the microphone measured; null for a shot added by hand. */
    val level: Float? = null,
    val confidence: Float? = null,
)

/** One sound as detected, never edited. [confidence] is null when the app itself set the sound aside. */
data class RawOnset(val offsetMs: Long, val level: Float, val confidence: Float?)

/** A stored series, judged again. [detected]: its shots were heard, not entered by hand. */
data class JudgedSeries(val analysis: SeriesAnalysis, val verdict: Verdict, val detected: Boolean)

/** The drill Home offers to repeat, with its result in the session it was last fired in. */
data class LastDrill(val param: ScopeParam, val reactionMs: Double?, val shotsInWindow: Int, val shotsExpected: Int)

class TrainingRepository(private val db: AppDatabase) {

    suspend fun startSession(nowEpochMs: Long): Long =
        db.sessions().insert(SessionEntity(startedAtEpochMs = nowEpochMs))

    /**
     * Closes a session: stamps the end time, or deletes the row entirely when
     * nothing was saved into it - abandoned starts must not litter History.
     */
    suspend fun closeSession(sessionId: Long, nowEpochMs: Long) {
        if (db.series().countForSession(sessionId) == 0) {
            db.sessions().delete(sessionId)
        } else {
            db.sessions().byId(sessionId)?.let { db.sessions().update(it.copy(endedAtEpochMs = nowEpochMs)) }
        }
    }

    /**
     * Android can kill the app in the middle of a session, which then stays "in progress" for ever.
     * Such a session ends with its last saved series, or goes away if it has none.
     */
    suspend fun closeInterruptedSessions(processStartEpochMs: Long) = db.sessions().closeInterrupted(processStartEpochMs)

    /**
     * Persists one fired series. All offsets are series-local: 0 = first window
     * open. Raw detections and the corrected set are stored as distinct rows so
     * audits can diff them.
     */
    suspend fun saveSeries(
        sessionId: Long,
        recordedAtEpochMs: Long,
        event: IssfEvent,
        kind: SeriesKind,
        scopeLabel: String,
        repIndex: Int,
        repCount: Int,
        /** The window as planned; how long it was really open is in [windows] and [actualElapsedMs]. */
        windowDurationMs: Long,
        windows: List<WindowInfo>,
        rawOnsets: List<RawOnset>,
        corrected: List<CorrectedShot>,
        firstShotReactionMs: Long?,
        verdictText: String,
        actualElapsedMs: Long?,
        programBlockId: Long? = null,
        sighting: Boolean = false,
    ): Long {
        val zero = windows.first().openAtMs
        val seriesId = db.series().insertSeries(
            SeriesResultEntity(
                sessionId = sessionId,
                recordedAtEpochMs = recordedAtEpochMs,
                event = event.name,
                seriesKind = kind.name,
                scopeLabel = scopeLabel,
                repIndex = repIndex,
                repCount = repCount,
                windowDurationMs = windowDurationMs,
                windowsPacked = WindowsCodec.pack(windows, zero),
                actualElapsedMs = actualElapsedMs,
                expectedShots = windows.sumOf { it.expectedShots },
                firstShotReactionMs = firstShotReactionMs,
                verdictText = verdictText,
                programBlockId = programBlockId,
                sighting = sighting,
            ),
        )
        db.series().insertShots(
            rawOnsets.map {
                ShotEntity(
                    seriesId = seriesId, offsetMs = it.offsetMs, source = ShotSource.DETECTED.name,
                    isLate = false, corrected = false, level = it.level, confidence = it.confidence,
                )
            } + corrected.map { it.toEntity(seriesId) },
        )
        return seriesId
    }

    /** Re-edit after the fact: replaces the corrected set and refreshes caches. */
    suspend fun updateCorrected(
        seriesId: Long,
        corrected: List<CorrectedShot>,
        firstShotReactionMs: Long?,
        verdictText: String,
    ) {
        db.series().replaceCorrected(
            seriesId,
            corrected.map { it.toEntity(seriesId) },
        )
        db.series().seriesById(seriesId)?.let {
            db.series().updateSeries(it.copy(firstShotReactionMs = firstShotReactionMs, verdictText = verdictText))
        }
    }

    private fun CorrectedShot.toEntity(seriesId: Long) = ShotEntity(
        seriesId = seriesId, offsetMs = offsetMs, source = source.name,
        isLate = isLate, corrected = true, level = level, confidence = confidence,
    )

    fun sessions(): Flow<List<SessionEntity>> = db.sessions().all()
    fun sessionsWithCounts(): Flow<List<SessionWithCount>> = db.sessions().allWithCounts()
    fun seriesForSession(sessionId: Long): Flow<List<SeriesResultEntity>> = db.series().bySession(sessionId)
    suspend fun shots(seriesId: Long, corrected: Boolean): List<ShotEntity> = db.series().shots(seriesId, corrected)
    suspend fun sessionById(id: Long): SessionEntity? = db.sessions().byId(id)
    suspend fun seriesById(id: Long): SeriesResultEntity? = db.series().seriesById(id)

    /**
     * Statistics are always REBUILT from corrected shots via the same domain
     * analyzer that produced the on-the-spot feedback - one code path, no drift.
     */
    suspend fun statsPoints(): List<SeriesStatsPoint> = db.series().allMatchSeries().map { statsPoint(it) }

    private suspend fun statsPoint(s: SeriesResultEntity): SeriesStatsPoint {
        val spec = specOf(s)
        return Statistics.point(s.recordedAtEpochMs, spec.kind, spec.windowMs, analysisOf(s), s.sessionId)
    }

    /** A stored series judged again from its corrected shots. */
    suspend fun analysisOf(s: SeriesResultEntity): SeriesAnalysis =
        SeriesAnalyzer.analyze(
            specOf(s), WindowsCodec.unpack(s.windowsPacked), db.series().shots(s.id, corrected = true).map { it.offsetMs },
        )

    /** The verdict of a stored series, from the same data as the one in its review. */
    suspend fun judge(s: SeriesResultEntity): JudgedSeries {
        val analysis = analysisOf(s)
        val sources = db.series().shots(s.id, corrected = true).map { it.source }
        val heard = ShotSource.DETECTED.name in sources || db.series().shots(s.id, corrected = false).isNotEmpty()
        return JudgedSeries(
            analysis,
            FeedbackComputer.compute(specOf(s), analysis).verdict,
            // Whether the microphone was on is not stored; without a single sound on record, "recorded" is always true.
            detected = heard && ShotSource.ADDED.name !in sources,
        )
    }

    private fun specOf(s: SeriesResultEntity) = specForKind(SeriesKind.fromName(s.seriesKind), s.windowDurationMs, s.expectedShots)

    /** The whole history, oldest first, for the CSV file. Reads only. */
    suspend fun exportSeries(): List<ExportSeries> {
        val sessionStart = mutableMapOf<Long, Long>()
        return db.series().all().map { s ->
            ExportSeries(
                sessionStartedAtEpochMs = sessionStart.getOrPut(s.sessionId) {
                    db.sessions().byId(s.sessionId)?.startedAtEpochMs ?: s.recordedAtEpochMs
                },
                recordedAtEpochMs = s.recordedAtEpochMs,
                event = s.event,
                series = s.seriesKind,
                repIndex = s.repIndex,
                sighting = s.sighting,
                // Not the stored length: earlier versions put the real open time there.
                windowMs = specOf(s).windowMs,
                windows = WindowsCodec.unpack(s.windowsPacked),
                expectedShots = s.expectedShots,
                finalShots = db.series().shots(s.id, corrected = true).map { it.toExport() },
                rawShots = db.series().shots(s.id, corrected = false).map { it.toExport() },
            )
        }
    }

    private fun ShotEntity.toExport() = ExportShot(offsetMs, source, level, confidence)

    /** What was fired last and how it went, or null before the first saved series. */
    fun lastDrill(): Flow<LastDrill?> = db.series().latest().map { latest ->
        latest ?: return@map null
        // Rows from before scope codes, or from a newer app, can't be repeated; Home then offers its default.
        val param = runCatching { ScopeParam.decode(latest.scopeLabel) }.getOrNull() ?: return@map null
        val points = db.series().ofDrill(latest.sessionId, latest.scopeLabel).map { statsPoint(it) }
        LastDrill(
            param,
            reactionMs = Statistics.aggregate(points).avgReactionMs,
            shotsInWindow = points.sumOf { it.inWindowOfExpected },
            shotsExpected = points.sumOf { it.expectedShots },
        )
    }
}

/* --------------------------------------------------------------- settings -- */

class SettingsRepository(private val db: AppDatabase) {

    fun flow(): Flow<SettingsEntity> = db.settings().flow().map { it ?: SettingsEntity() }

    suspend fun get(): SettingsEntity = db.settings().get() ?: SettingsEntity()

    /** One change at a time: a held stepper sends them faster than a slow phone stores them. */
    suspend fun update(transform: (SettingsEntity) -> SettingsEntity) = updates.withLock {
        db.settings().upsert(transform(get()))
    }

    private val updates = Mutex()

    fun timingConfig(s: SettingsEntity, forDryFire: Boolean): TimingConfig = TimingConfig(
        // Dry fire has nothing to load; default the load phase away there.
        loadPhaseEnabled = s.loadPhaseEnabled && !forDryFire,
        loadPhaseMs = s.loadPhaseMs,
        readyIntervalMs = s.readyIntervalMs,
        readyJitterEnabled = s.readyJitterEnabled,
        afterWindowMs = s.afterWindowMs,
        interSeriesRestMs = if (forDryFire) DRY_FIRE_REST_MS else s.interSeriesRestMs,
        sightingSeries = s.sightingSeries && !forDryFire,
        ruleset = IssfRuleset.parse(s.issfRuleset),
    )

    fun detectorConfig(s: SettingsEntity, forDryFire: Boolean, sampleRate: Int): DetectorConfig =
        if (forDryFire) {
            DetectorConfig.dryFire(sampleRate, s.dryFireSensitivity, s.dryNoiseFloorRms)
        } else {
            DetectorConfig.liveFire(sampleRate, s.micSensitivity, s.noiseFloorRms)
                .copy(refractoryMs = s.refractoryMs)
        }

    private companion object {
        const val DRY_FIRE_REST_MS = 10_000L
    }
}

/* --------------------------------------------------------------- programs -- */

class ProgramRepository(private val db: AppDatabase) {

    fun all(): Flow<List<ProgramEntity>> = db.programs().all()
    suspend fun blocks(programId: Long): List<ProgramBlockEntity> = db.programs().blocks(programId)
    suspend fun delete(program: ProgramEntity) = db.programs().deleteProgram(program)

    suspend fun create(name: String, blocks: List<Pair<ScopeParam, Long>>): Long {
        val id = db.programs().insertProgram(ProgramEntity(name = name, isBuiltIn = false))
        db.programs().insertBlocks(
            blocks.mapIndexed { i, (scope, restMs) ->
                ProgramBlockEntity(programId = id, orderIndex = i, scopeCode = scope.encode(), restMs = restMs)
            },
        )
        return id
    }

    /** Built-in presets, seeded once. Names are resource keys resolved in the UI. */
    suspend fun seedBuiltInsIfNeeded() {
        if (db.programs().builtInCount() > 0) return
        fun series(event: IssfEvent, kind: SeriesKind, reps: Int) =
            ScopeParam(event, TrainingScope.IsolatedSeries(kind, reps)).encode()
        fun dry(windowMs: Long, reps: Int) =
            ScopeParam(IssfEvent.DRY_FIRE, TrainingScope.DryFire(windowMs, reps)).encode()

        suspend fun seed(nameKey: String, blocks: List<String>) {
            val id = db.programs().insertProgram(ProgramEntity(name = nameKey, isBuiltIn = true))
            db.programs().insertBlocks(
                blocks.mapIndexed { i, code ->
                    ProgramBlockEntity(programId = id, orderIndex = i, scopeCode = code, restMs = 60_000)
                },
            )
        }
        seed(
            "program_rfpm_ladder",
            listOf(
                series(IssfEvent.RFPM, SeriesKind.RFPM_8, 2),
                series(IssfEvent.RFPM, SeriesKind.RFPM_6, 2),
                series(IssfEvent.RFPM, SeriesKind.RFPM_4, 2),
            ),
        )
        seed("program_rfpm_4s_isolation", listOf(series(IssfEvent.RFPM, SeriesKind.RFPM_4, 6)))
        seed("program_duel_endurance", listOf(series(IssfEvent.SP, SeriesKind.DUEL, 10)))
        seed("program_stp_match_sim", listOf(ScopeParam(IssfEvent.STP, TrainingScope.FullMatch).encode()))
        seed("program_warmup", listOf(dry(IssfRules.RFPM_WINDOW_8_MS, 5), series(IssfEvent.RFPM, SeriesKind.RFPM_8, 2)))
        seed("program_dryfire_release", listOf(dry(IssfRules.DUEL_FACE_MS, 20)))
    }
}
