package com.proshottimer.domain.analysis

import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.SeriesSpec

/**
 * The one-line verdict shown after a series. Structured data, not a string:
 * the UI layer maps each case to a localized resource (EN/PL).
 */
sealed class Verdict {
    /** Every expected shot in the window, but too few of them (1 or 2) to speak of a rhythm. */
    data class CleanNoRhythm(val shots: Int) : Verdict()

    /** All expected shots in the window with consistent splits. */
    data class CleanConsistent(val splitStdDevMs: Double) : Verdict()

    /** All expected shots in the window; split spread is wide. */
    data class CleanButUneven(val splitStdDevMs: Double) : Verdict()

    /**
     * Slow-fire series (STP 150 s, precision): all shots in the window. Split
     * rhythm is not a quality measure there, so the verdict reports pace instead.
     */
    data class CleanSlowFire(val totalTimeUsedMs: Long?) : Verdict()

    /**
     * All shots present, at least one after the close. [withinEstTolerance]: an EST
     * would still have recorded the shot (see AnalyzedShot).
     */
    data class LateShot(val shotNumber: Int, val lateByMs: Long, val withinEstTolerance: Boolean = false) : Verdict()

    /** All shots present, at least one before the open. */
    data class EarlyShot(val shotNumber: Int, val earlyByMs: Long) : Verdict()

    /** Fewer shots than expected. Reported plainly; no rhythm/average is computed. */
    data class Shortfall(val detected: Int, val expected: Int) : Verdict()

    /** More shots than expected: almost certainly noise/echo; must be resolved in correction. */
    data class Surplus(val detected: Int, val expected: Int) : Verdict()

    /** Dry-fire: more than one onset - flagged, never averaged. */
    data class DryFireMultipleOnsets(val detected: Int) : Verdict()

    /** Dry-fire/duel exposure: no shot detected at all. */
    data object NoShotDetected : Verdict()

    /** Duel: not every exposure got its shot inside the 3 s face. */
    data class DuelMissedExposures(val missed: Int, val outOf: Int) : Verdict()

    /** Duel: all 5 exposures hit; reports reaction spread. */
    data class DuelClean(val reactionSpreadMs: Long) : Verdict()
}

/**
 * Mode-aware per-series feedback. All numbers come straight from [SeriesAnalysis],
 * which is also what the statistics layer persists - the two can never disagree.
 */
data class SeriesFeedback(
    val kind: SeriesKind,
    val analysis: SeriesAnalysis,
    val verdict: Verdict,
    val fastestSplitMs: Long?,
    val slowestSplitMs: Long?,
    /** Max minus min per-exposure reaction (Duel consistency metric). */
    val duelReactionSpreadMs: Long?,
)

object FeedbackComputer {

    /** Splits tighter than this stddev read as "consistent" in the verdict. */
    const val CONSISTENT_SPLIT_STDDEV_MS = 150.0

    /** Series where each shot is aimed on its own; split consistency means nothing there. */
    private val SLOW_FIRE_KINDS = setOf(SeriesKind.STP_150, SeriesKind.PRECISION)

    fun compute(spec: SeriesSpec, analysis: SeriesAnalysis): SeriesFeedback {
        val splitsComplete = analysis.isComplete
        val fastest = if (splitsComplete) analysis.splits.minOrNull() else null
        val slowest = if (splitsComplete) analysis.splits.maxOrNull() else null

        val reactions = analysis.perExposure.mapNotNull { it.reactionMs }
        val duelSpread = if (spec.kind == SeriesKind.DUEL && reactions.size == analysis.perExposure.size) {
            (reactions.max() - reactions.min())
        } else null

        return SeriesFeedback(
            kind = spec.kind,
            analysis = analysis,
            verdict = verdictFor(spec, analysis, duelSpread),
            fastestSplitMs = fastest,
            slowestSplitMs = slowest,
            duelReactionSpreadMs = duelSpread,
        )
    }

    private fun verdictFor(spec: SeriesSpec, a: SeriesAnalysis, duelSpread: Long?): Verdict {
        // Order matters: count problems first (they invalidate everything else),
        // then timing violations, then quality.
        if (spec.kind == SeriesKind.DRY_FIRE) {
            return when {
                a.shotCount == 0 -> Verdict.NoShotDetected
                a.shotCount > 1 -> Verdict.DryFireMultipleOnsets(a.shotCount)
                a.shots[0].isLate -> Verdict.LateShot(1, a.shots[0].lateByMs, a.shots[0].withinEstTolerance)
                a.shots[0].isEarly -> Verdict.EarlyShot(1, -a.shots[0].offsetFromOpenMs)
                else -> Verdict.CleanNoRhythm(1)
            }
        }
        if (a.shotCount < a.expectedShots) {
            return if (a.shotCount == 0) Verdict.NoShotDetected else Verdict.Shortfall(a.shotCount, a.expectedShots)
        }
        if (a.shotCount > a.expectedShots) return Verdict.Surplus(a.shotCount, a.expectedShots)

        val firstLate = a.shots.withIndex().firstOrNull { it.value.isLate }
        if (firstLate != null) {
            return Verdict.LateShot(firstLate.index + 1, firstLate.value.lateByMs, firstLate.value.withinEstTolerance)
        }
        val firstEarly = a.shots.withIndex().firstOrNull { it.value.isEarly }
        if (firstEarly != null) {
            return Verdict.EarlyShot(firstEarly.index + 1, -firstEarly.value.offsetFromOpenMs)
        }

        if (spec.kind == SeriesKind.DUEL) {
            val missed = a.perExposure.count { !it.inWindow }
            return if (missed > 0) Verdict.DuelMissedExposures(missed, a.perExposure.size)
            else Verdict.DuelClean(duelSpread ?: 0)
        }

        if (spec.kind in SLOW_FIRE_KINDS) return Verdict.CleanSlowFire(a.totalTimeUsedMs)

        val sd = a.splitStdDevMs
        return when {
            sd == null -> Verdict.CleanNoRhythm(a.shotCount) // custom windows of one or two shots
            sd <= CONSISTENT_SPLIT_STDDEV_MS -> Verdict.CleanConsistent(sd)
            else -> Verdict.CleanButUneven(sd)
        }
    }
}
