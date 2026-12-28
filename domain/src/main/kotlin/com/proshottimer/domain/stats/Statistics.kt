package com.proshottimer.domain.stats

import com.proshottimer.domain.analysis.SeriesAnalyzer
import com.proshottimer.domain.analysis.SeriesAnalysis
import com.proshottimer.domain.model.SeriesKind

/**
 * The per-series values the statistics layer stores and aggregates. Built from
 * the same [SeriesAnalysis] the feedback screen shows, so the immediate
 * feedback and the long-term trends can never diverge.
 *
 * Averages are null for incomplete series - the "no fabricated rhythm" rule
 * applies to trends exactly as it does to the post-series screen.
 */
data class SeriesStatsPoint(
    val recordedAtEpochMs: Long,
    val kind: SeriesKind,
    val windowMs: Long,
    val expectedShots: Int,
    val shotCount: Int,
    val inWindowCount: Int,
    val lateCount: Int,
    val avgSplitMs: Double?,
    val splitStdDevMs: Double?,
    val firstShotReactionMs: Long?,
    /** Duel: one reaction per exposure; dry-fire: the single release time. */
    val exposureReactionsMs: List<Long>,
    /** The session the series was fired in; trends compare one session with the next. */
    val sessionId: Long = 0,
) {
    /**
     * In-window shots out of the expected ones. Surplus shots in one series, saved
     * echoes or a longer string, must not make up for shots missing in another.
     */
    val inWindowOfExpected: Int get() = minOf(inWindowCount, expectedShots)
}

data class AggregateStats(
    val seriesCount: Int,
    val avgSplitMs: Double?,
    /** Mean of per-series split standard deviations: the split-consistency trend. */
    val avgSplitStdDevMs: Double?,
    val avgFirstShotReactionMs: Double?,
    /** Mean over every exposure: in a duel each of the five counts, not only the first. */
    val avgReactionMs: Double?,
    /** Share of expected shots that landed in-window. */
    val inWindowRate: Double?,
    /** Spread of single-shot reactions across reps: dry-fire consistency metric. */
    val reactionStdDevMs: Double?,
)

object Statistics {

    fun point(
        recordedAtEpochMs: Long,
        kind: SeriesKind,
        windowMs: Long,
        analysis: SeriesAnalysis,
        sessionId: Long = 0,
    ): SeriesStatsPoint = SeriesStatsPoint(
        recordedAtEpochMs = recordedAtEpochMs,
        kind = kind,
        windowMs = windowMs,
        expectedShots = analysis.expectedShots,
        shotCount = analysis.shotCount,
        inWindowCount = analysis.inWindowCount,
        lateCount = analysis.lateCount,
        avgSplitMs = if (analysis.isComplete && analysis.splits.isNotEmpty()) analysis.splits.average() else null,
        splitStdDevMs = analysis.splitStdDevMs,
        firstShotReactionMs = analysis.firstShotReactionMs,
        // With one window there is one reaction, the one the review shows. After an early first shot it is
        // undefined there, and the second shot must not stand in for it here.
        exposureReactionsMs = if (analysis.perExposure.size == 1) {
            listOfNotNull(analysis.firstShotReactionMs)
        } else {
            analysis.perExposure.mapNotNull { it.reactionMs }
        },
        sessionId = sessionId,
    )

    fun aggregate(points: List<SeriesStatsPoint>): AggregateStats {
        val splits = points.mapNotNull { it.avgSplitMs }
        val stdDevs = points.mapNotNull { it.splitStdDevMs }
        val reactions = points.mapNotNull { it.firstShotReactionMs?.toDouble() }
        val expected = points.sumOf { it.expectedShots }
        val inWindow = points.sumOf { it.inWindowOfExpected }
        val allReactions = points.flatMap { it.exposureReactionsMs }
        return AggregateStats(
            seriesCount = points.size,
            avgSplitMs = splits.ifEmpty { null }?.average(),
            avgSplitStdDevMs = stdDevs.ifEmpty { null }?.average(),
            avgFirstShotReactionMs = reactions.ifEmpty { null }?.average(),
            avgReactionMs = allReactions.ifEmpty { null }?.average(),
            inWindowRate = if (expected > 0) inWindow.toDouble() / expected else null,
            reactionStdDevMs = if (allReactions.size >= 2) SeriesAnalyzer.stdDev(allReactions) else null,
        )
    }

    /** Breakdown by series type - the RFPM 4 s vs 6 s vs 8 s style views. */
    fun byKind(points: List<SeriesStatsPoint>): Map<SeriesKind, AggregateStats> =
        points.groupBy { it.kind }.mapValues { (_, p) -> aggregate(p) }

    /** One entry per session, oldest first: what a progress chart plots for one series type. */
    fun bySession(points: List<SeriesStatsPoint>): List<SessionStats> =
        points.groupBy { it.sessionId }
            .map { (_, p) -> SessionStats(p.minOf { it.recordedAtEpochMs }, aggregate(p)) }
            .sortedBy { it.startedAtEpochMs }
}

/** The series of one type fired in one session. */
data class SessionStats(val startedAtEpochMs: Long, val stats: AggregateStats)
