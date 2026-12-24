package com.proshottimer.domain.model

/**
 * ISSF ground truth: ISSF Pistol Rules, Edition 2025 (first print 12/2025),
 * in force since 1 January 2026. Rule numbers are cited next to each value.
 * These values must not be altered; see the spec table in the README. All
 * durations are milliseconds. Values that changed between rulebook editions
 * live on [IssfRuleset] instead.
 */
object IssfRules {
    const val RFPM_WINDOW_8_MS = 8_000L
    const val RFPM_WINDOW_6_MS = 6_000L
    const val RFPM_WINDOW_4_MS = 4_000L
    const val STP_WINDOW_150_MS = 150_000L
    const val STP_WINDOW_20_MS = 20_000L
    const val STP_WINDOW_10_MS = 10_000L
    /** 25m Pistol / 25m Centre Fire Pistol precision series, rule 8.7.6.4 table (2025 edition). */
    const val PRECISION_WINDOW_MS = 240_000L
    /** The same series under the 2023 rulebook (five minutes). */
    const val PRECISION_WINDOW_2023_MS = 300_000L
    /**
     * ATTENTION to green: "after a delay of 7 sec. +/- 0.1 sec." Rules 8.7.6.3 f/h,
     * 8.7.6.4 g, 8.7.6.5 d. The configurable ready interval defaults to this.
     */
    const val ATTENTION_DELAY_MS = 7_000L
    /** EST green lights stay on "for the required time +0.1 sec", rule 8.7.6.3 table / 8.7.6.2 a. */
    const val EST_GREEN_EXTRA_MS = 100L
    /**
     * Rapid-fire (duel) stage on EST: green for 3.1 s plus 0.2 s "after time" in
     * which the target still records a valid shot, rule 8.7.6.4 i. 3.3 s - 3.0 s.
     */
    const val DUEL_EST_EXTRA_MS = 300L
    const val DUEL_FACE_MS = 3_000L
    const val DUEL_AWAY_MS = 7_000L
    const val DUEL_EXPOSURES_PER_SERIES = 5
    const val SHOTS_PER_SERIES = 5

    /** RFPM stage series order: 8, 8, 6, 6, 4, 4 seconds. */
    val RFPM_STAGE_ORDER = listOf(
        RFPM_WINDOW_8_MS, RFPM_WINDOW_8_MS,
        RFPM_WINDOW_6_MS, RFPM_WINDOW_6_MS,
        RFPM_WINDOW_4_MS, RFPM_WINDOW_4_MS,
    )

    const val STP_SERIES_PER_STAGE = 4
    const val PRECISION_SERIES_PER_STAGE = 6
    const val DUEL_SERIES_PER_STAGE = 6
    const val RFPM_STAGES_PER_MATCH = 2
}

enum class IssfEvent { RFPM, STP, CFP, SP, DRY_FIRE }

/**
 * The rulebook edition a session is timed by. Only the values that differ
 * between editions are here; everything else is in [IssfRules].
 */
enum class IssfRuleset(val precisionWindowMs: Long) {
    /** ISSF Rules 2023 edition (precision series five minutes). */
    ISSF_2023(IssfRules.PRECISION_WINDOW_2023_MS),

    /** ISSF Rules 2025 edition, in force since 1 January 2026 (precision series 240 s). */
    ISSF_2025(IssfRules.PRECISION_WINDOW_MS);

    companion object {
        val CURRENT = ISSF_2025

        /** Lenient parse for persisted values: unknown or missing falls back to [CURRENT]. */
        fun parse(name: String?): IssfRuleset = entries.firstOrNull { it.name == name } ?: CURRENT
    }
}

/**
 * The distinct series types a shooter can isolate. CFP and SP share types
 * (identical course of fire, different caliber).
 */
enum class SeriesKind {
    RFPM_8, RFPM_6, RFPM_4,
    STP_150, STP_20, STP_10,
    /** Precision series; its length comes from the [IssfRuleset] (240 s in 2025, 300 s in 2023). */
    PRECISION,
    DUEL,
    DRY_FIRE,
    CUSTOM,
    ;

    companion object {
        /**
         * Parses a stored or encoded kind name. Accepts the pre-2025 name
         * "PRECISION_300", which older databases and program blocks still hold.
         */
        fun fromName(name: String): SeriesKind =
            if (name == "PRECISION_300") PRECISION else valueOf(name)
    }
}

/** One exposure inside a series: an open window followed by an away/closed interval. */
data class ExposureSpec(
    val openMs: Long,
    val expectedShots: Int,
    /** Closed time after this exposure before the next one opens (Duel: 7 s). 0 for single-exposure series. */
    val awayMs: Long,
    /**
     * How long after the nominal close an electronic scoring target would still
     * record the shot (EST green extension and after-time). Shots in this band
     * are still OT here; the analyzer marks them so the shooter can tell them apart.
     */
    val estToleranceMs: Long = 0,
)

/**
 * Full timing description of one series. Everything the schedule builder needs.
 */
data class SeriesSpec(
    val kind: SeriesKind,
    val exposures: List<ExposureSpec>,
    /**
     * True when the series begins with the ISSF "ATTENTION" procedure: red light
     * (or targets edge-on) for the ready interval (7 s), then green. Every 25 m
     * series does (8.7.6.3 f, 8.7.6.4 g, 8.7.6.5 d). Duel series always wait
     * their 7 s away time before each exposure regardless.
     */
    val attention: Boolean,
    /**
     * True when the shooter must lower the arm to the READY position (45 degrees)
     * before the series (8.7.2): RFP, Duel, STP 20 s and 10 s. Not the STP 150 s
     * or the precision series.
     */
    val readyPosition: Boolean,
    /** A sighting series: fired under match timing but not counted in statistics. */
    val sighting: Boolean = false,
) {
    val expectedShotsTotal: Int get() = exposures.sumOf { it.expectedShots }
    val windowMs: Long get() = exposures.first().openMs

    companion object {
        private fun single(kind: SeriesKind, openMs: Long, shots: Int, readyPosition: Boolean, estToleranceMs: Long) =
            SeriesSpec(
                kind,
                listOf(ExposureSpec(openMs, shots, awayMs = 0, estToleranceMs = estToleranceMs)),
                attention = true,
                readyPosition = readyPosition,
            )

        fun rfpm(windowMs: Long): SeriesSpec {
            val kind = when (windowMs) {
                IssfRules.RFPM_WINDOW_8_MS -> SeriesKind.RFPM_8
                IssfRules.RFPM_WINDOW_6_MS -> SeriesKind.RFPM_6
                IssfRules.RFPM_WINDOW_4_MS -> SeriesKind.RFPM_4
                else -> throw IllegalArgumentException("Not an RFPM window: $windowMs ms")
            }
            return single(kind, windowMs, IssfRules.SHOTS_PER_SERIES, readyPosition = true, IssfRules.EST_GREEN_EXTRA_MS)
        }

        fun stp(windowMs: Long): SeriesSpec {
            val kind = when (windowMs) {
                IssfRules.STP_WINDOW_150_MS -> SeriesKind.STP_150
                IssfRules.STP_WINDOW_20_MS -> SeriesKind.STP_20
                IssfRules.STP_WINDOW_10_MS -> SeriesKind.STP_10
                else -> throw IllegalArgumentException("Not an STP window: $windowMs ms")
            }
            // Every series starts with ATTENTION + 7 s (8.7.6.5 d); the READY
            // position applies to 20 s and 10 s but not to 150 s (8.7.6.5 e).
            return single(
                kind, windowMs, IssfRules.SHOTS_PER_SERIES,
                readyPosition = windowMs != IssfRules.STP_WINDOW_150_MS,
                estToleranceMs = IssfRules.EST_GREEN_EXTRA_MS,
            )
        }

        /**
         * Precision series: ATTENTION + 7 s, then the series time (8.7.6.4 g), no
         * READY position. [windowMs] comes from the ruleset; stored series pass
         * their recorded length so history replays the rules they ran under.
         */
        fun precision(windowMs: Long = IssfRules.PRECISION_WINDOW_MS): SeriesSpec =
            single(SeriesKind.PRECISION, windowMs, IssfRules.SHOTS_PER_SERIES, readyPosition = false, IssfRules.EST_GREEN_EXTRA_MS)

        fun duel(): SeriesSpec = SeriesSpec(
            kind = SeriesKind.DUEL,
            exposures = List(IssfRules.DUEL_EXPOSURES_PER_SERIES) {
                ExposureSpec(
                    IssfRules.DUEL_FACE_MS, expectedShots = 1, awayMs = IssfRules.DUEL_AWAY_MS,
                    estToleranceMs = IssfRules.DUEL_EST_EXTRA_MS,
                )
            },
            attention = true,
            readyPosition = true,
        )

        /** Dry-fire is always exactly one expected shot per series, any window duration. */
        fun dryFire(windowMs: Long): SeriesSpec =
            single(SeriesKind.DRY_FIRE, windowMs, shots = 1, readyPosition = true, estToleranceMs = 0)

        fun custom(windowMs: Long, expectedShots: Int): SeriesSpec =
            single(SeriesKind.CUSTOM, windowMs, expectedShots, readyPosition = true, estToleranceMs = 0)
    }
}

/** Provenance of a shot timestamp. Auto-detected shots are editable, never authoritative. */
enum class ShotSource { DETECTED, ADDED, ADJUSTED }

/** A stage that can be trained in isolation. */
enum class StageType {
    RFPM_STAGE,        // 6 series: 8,8,6,6,4,4
    STP_STAGE_150, STP_STAGE_20, STP_STAGE_10, // 4 series each
    PRECISION_STAGE,   // 6 x 240 s (2025 rules; 300 s under 2023)
    DUEL_STAGE,        // 6 duel series
}

/** Training scope: what part of the event this session runs. */
sealed interface TrainingScope {
    data object FullMatch : TrainingScope
    data class SingleStage(val stage: StageType) : TrainingScope
    data class IsolatedSeries(val kind: SeriesKind, val reps: Int) : TrainingScope
    data class Custom(val windowMs: Long, val expectedShots: Int, val reps: Int) : TrainingScope
    /** Dry-fire: N single-shot reps at a chosen window duration. */
    data class DryFire(val windowMs: Long, val reps: Int) : TrainingScope
}

/**
 * Everything configurable about series timing that is not ISSF-fixed.
 * Defaults follow the spec; all fields surface in Settings.
 */
data class TimingConfig(
    val loadPhaseEnabled: Boolean = true,
    val loadPhaseMs: Long = 60_000,
    val readyIntervalMs: Long = IssfRules.ATTENTION_DELAY_MS,
    val readyJitterEnabled: Boolean = false,
    /** Jitter is uniform in [-readyJitterRangeMs, +readyJitterRangeMs]. */
    val readyJitterRangeMs: Long = 1_000,
    /**
     * How long after a window closes shots are still registered. Every onset in
     * this tail is a real shot the shooter fired, counted in the series and
     * flagged late - shown as OT (over time), which is a miss under ISSF rules.
     * 1 s comfortably covers a fumbled last shot; beyond it the detector stops.
     */
    val afterWindowMs: Long = 1_000,
    /**
     * Pause before the next LOAD. The app passes its own setting, one minute unless changed:
     * rules 8.7.6.4 and 8.7.6.5 ask for at least that. The golden schedules are recorded with 30 s.
     */
    val interSeriesRestMs: Long = 30_000,
    val sightingSeries: Boolean = false,
    /** Rulebook edition; decides the precision series length. */
    val ruleset: IssfRuleset = IssfRuleset.CURRENT,
)
