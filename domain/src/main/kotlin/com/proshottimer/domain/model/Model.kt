package com.proshottimer.domain.model

/**
 * ISSF ground truth (rulebook 2023 edition). These values must not be altered;
 * see the spec table in the README. All durations are milliseconds.
 */
object IssfRules {
    const val RFPM_WINDOW_8_MS = 8_000L
    const val RFPM_WINDOW_6_MS = 6_000L
    const val RFPM_WINDOW_4_MS = 4_000L
    const val STP_WINDOW_150_MS = 150_000L
    const val STP_WINDOW_20_MS = 20_000L
    const val STP_WINDOW_10_MS = 10_000L
    const val PRECISION_WINDOW_MS = 300_000L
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
 * The distinct series types a shooter can isolate. CFP and SP share types
 * (identical course of fire, different caliber).
 */
enum class SeriesKind {
    RFPM_8, RFPM_6, RFPM_4,
    STP_150, STP_20, STP_10,
    PRECISION_300,
    DUEL,
    DRY_FIRE,
    CUSTOM,
}

/** One exposure inside a series: an open window followed by an away/closed interval. */
data class ExposureSpec(
    val openMs: Long,
    val expectedShots: Int,
    /** Closed time after this exposure before the next one opens (Duel: 7 s). 0 for single-exposure series. */
    val awayMs: Long,
)

/**
 * Full timing description of one series. Everything the schedule builder needs.
 */
data class SeriesSpec(
    val kind: SeriesKind,
    val exposures: List<ExposureSpec>,
    /** True when the series starts from the READY (45 degree) position with a ready interval before facing. */
    val startFromReady: Boolean,
) {
    val expectedShotsTotal: Int get() = exposures.sumOf { it.expectedShots }
    val windowMs: Long get() = exposures.first().openMs

    companion object {
        private fun single(kind: SeriesKind, openMs: Long, shots: Int, fromReady: Boolean) =
            SeriesSpec(kind, listOf(ExposureSpec(openMs, shots, awayMs = 0)), fromReady)

        fun rfpm(windowMs: Long): SeriesSpec {
            val kind = when (windowMs) {
                IssfRules.RFPM_WINDOW_8_MS -> SeriesKind.RFPM_8
                IssfRules.RFPM_WINDOW_6_MS -> SeriesKind.RFPM_6
                IssfRules.RFPM_WINDOW_4_MS -> SeriesKind.RFPM_4
                else -> throw IllegalArgumentException("Not an RFPM window: $windowMs ms")
            }
            return single(kind, windowMs, IssfRules.SHOTS_PER_SERIES, fromReady = true)
        }

        fun stp(windowMs: Long): SeriesSpec {
            val kind = when (windowMs) {
                IssfRules.STP_WINDOW_150_MS -> SeriesKind.STP_150
                IssfRules.STP_WINDOW_20_MS -> SeriesKind.STP_20
                IssfRules.STP_WINDOW_10_MS -> SeriesKind.STP_10
                else -> throw IllegalArgumentException("Not an STP window: $windowMs ms")
            }
            // The 150 s series is a free start; 20 s and 10 s start from READY.
            return single(kind, windowMs, IssfRules.SHOTS_PER_SERIES, fromReady = windowMs != IssfRules.STP_WINDOW_150_MS)
        }

        fun precision(): SeriesSpec =
            single(SeriesKind.PRECISION_300, IssfRules.PRECISION_WINDOW_MS, IssfRules.SHOTS_PER_SERIES, fromReady = false)

        fun duel(): SeriesSpec = SeriesSpec(
            kind = SeriesKind.DUEL,
            exposures = List(IssfRules.DUEL_EXPOSURES_PER_SERIES) {
                ExposureSpec(IssfRules.DUEL_FACE_MS, expectedShots = 1, awayMs = IssfRules.DUEL_AWAY_MS)
            },
            startFromReady = true,
        )

        /** Dry-fire is always exactly one expected shot per series, any window duration. */
        fun dryFire(windowMs: Long): SeriesSpec =
            single(SeriesKind.DRY_FIRE, windowMs, shots = 1, fromReady = true)

        fun custom(windowMs: Long, expectedShots: Int): SeriesSpec =
            single(SeriesKind.CUSTOM, windowMs, expectedShots, fromReady = true)
    }
}

/** Provenance of a shot timestamp. Auto-detected shots are editable, never authoritative. */
enum class ShotSource { DETECTED, ADDED, ADJUSTED }

/** A stage that can be trained in isolation. */
enum class StageType {
    RFPM_STAGE,        // 6 series: 8,8,6,6,4,4
    STP_STAGE_150, STP_STAGE_20, STP_STAGE_10, // 4 series each
    PRECISION_STAGE,   // 6 x 300 s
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
    val readyIntervalMs: Long = 7_000,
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
    val interSeriesRestMs: Long = 30_000,
    val sightingSeries: Boolean = false,
)
