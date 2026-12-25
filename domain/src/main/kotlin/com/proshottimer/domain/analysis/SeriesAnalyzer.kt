package com.proshottimer.domain.analysis

import com.proshottimer.domain.engine.WindowInfo
import com.proshottimer.domain.model.SeriesSpec
import kotlin.math.sqrt

/**
 * One shot placed on the schedule timeline and resolved against its exposure window.
 *
 * Boundary rule (asserted by tests): a shot at exactly the close instant is
 * in-window; anything strictly after it is late. A shot before the open instant
 * is early. Both violations map to "miss" under ISSF rules.
 */
data class AnalyzedShot(
    val timeMs: Long,
    val exposure: Int,
    val offsetFromOpenMs: Long,
    val isLate: Boolean,
    val isEarly: Boolean,
    /**
     * Late, but within the EST tolerance after the nominal close (green + 0.1 s,
     * or the duel's 3.1 s + 0.2 s after-time, rule 8.7.6.4 i): an electronic
     * target would still have recorded it. Still OT on this timer.
     */
    val withinEstTolerance: Boolean = false,
    /**
     * How far past the close a late shot landed, 0 otherwise. Measured from the
     * close that really happened: the shooter can end a window early.
     */
    val lateByMs: Long = 0,
) {
    val inWindow: Boolean get() = !isLate && !isEarly
}

data class ExposureResult(
    val exposure: Int,
    /** Open-to-first-shot time for this exposure; null when no shot landed in it. */
    val reactionMs: Long?,
    val shotCount: Int,
    val inWindow: Boolean,
)

/**
 * Everything the feedback screen and the statistics layer derive from one fired
 * series. Computed from CORRECTED shot data; raw detections are stored separately
 * for audit only.
 */
data class SeriesAnalysis(
    val shots: List<AnalyzedShot>,
    val expectedShots: Int,
    /** Open of the first exposure to the first shot of the series. */
    val firstShotReactionMs: Long?,
    /** Deltas between consecutive shots. Meaningful for single-window multi-shot series. */
    val splits: List<Long>,
    /**
     * Population standard deviation of splits. Null when the series is incomplete
     * (detected < expected) or has fewer than 2 splits - never fabricated.
     */
    val splitStdDevMs: Double?,
    val inWindowCount: Int,
    /** Window close minus last in-window shot (single-window series). */
    val timeMarginMs: Long?,
    /** First open to last shot: pace metric for the long STP/Precision windows. */
    val totalTimeUsedMs: Long?,
    /** Per-exposure breakdown; the key Duel view (5 entries) but filled for all modes. */
    val perExposure: List<ExposureResult>,
) {
    val shotCount: Int get() = shots.size
    val lateCount: Int get() = shots.count { it.isLate }
    val countMismatch: Boolean get() = shotCount != expectedShots
    val isComplete: Boolean get() = shotCount == expectedShots
}

object SeriesAnalyzer {

    /**
     * @param windows the schedule windows belonging to this series, in exposure order.
     * @param shotTimesMs corrected shot timestamps on the same timeline as the windows.
     */
    fun analyze(spec: SeriesSpec, windows: List<WindowInfo>, shotTimesMs: List<Long>): SeriesAnalysis {
        require(windows.isNotEmpty()) { "A series has at least one window" }
        val sorted = shotTimesMs.sorted()

        val shots = sorted.map { t ->
            val w = windowFor(t, windows)
            val late = t > w.closeAtMs
            val tolerance = spec.exposures.getOrNull(w.exposure)?.estToleranceMs ?: 0L
            AnalyzedShot(
                timeMs = t,
                exposure = w.exposure,
                offsetFromOpenMs = t - w.openAtMs,
                isLate = late,
                isEarly = t < w.openAtMs,
                withinEstTolerance = late && t <= w.closeAtMs + tolerance,
                lateByMs = if (late) t - w.closeAtMs else 0,
            )
        }

        val firstOpen = windows.first().openAtMs
        val firstShotReaction = shots.firstOrNull()?.let { it.timeMs - firstOpen }?.takeIf { it >= 0 }

        val splits = sorted.zipWithNext { a, b -> b - a }
        val expected = spec.expectedShotsTotal
        // Consistency is only reported for a complete series: a rhythm computed
        // from 3 of 5 shots would be misleading coaching feedback.
        val splitStdDev = if (sorted.size == expected && splits.size >= 2) stdDev(splits) else null

        val inWindow = shots.count { it.inWindow }
        val lastWindow = windows.last()
        val lastInWindowShot = shots.lastOrNull { it.inWindow }
        val timeMargin = if (windows.size == 1 && lastInWindowShot != null) {
            lastWindow.closeAtMs - lastInWindowShot.timeMs
        } else null
        val totalTimeUsed = shots.lastOrNull()?.let { it.timeMs - firstOpen }

        val perExposure = windows.map { w ->
            val inExposure = shots.filter { it.exposure == w.exposure }
            val firstIn = inExposure.firstOrNull { it.inWindow }
            ExposureResult(
                exposure = w.exposure,
                reactionMs = firstIn?.offsetFromOpenMs,
                shotCount = inExposure.size,
                inWindow = firstIn != null,
            )
        }

        return SeriesAnalysis(
            shots = shots,
            expectedShots = expected,
            firstShotReactionMs = firstShotReaction,
            splits = splits,
            splitStdDevMs = splitStdDev,
            inWindowCount = inWindow,
            timeMarginMs = timeMargin,
            totalTimeUsedMs = totalTimeUsed,
            perExposure = perExposure,
        )
    }

    /**
     * Assigns a shot to an exposure: the last window whose open instant is at or
     * before the shot; shots before the first open belong to the first window
     * (early shots).
     */
    private fun windowFor(t: Long, windows: List<WindowInfo>): WindowInfo =
        windows.lastOrNull { it.openAtMs <= t } ?: windows.first()

    internal fun stdDev(values: List<Long>): Double {
        val mean = values.average()
        return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
    }
}
