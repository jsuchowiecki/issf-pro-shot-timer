package com.proshottimer.domain.detection

import kotlin.math.log10

/**
 * A sound that may have been a shot.
 *
 * @property confidence 0..1. From [CERTAIN_FROM] up it counts as the shooter's
 *   shot. Below that the review asks, and it counts only once the shooter says so.
 */
data class DetectedShot(val timeMs: Long, val level: Float, val confidence: Float) {
    val isUncertain: Boolean get() = confidence < CERTAIN_FROM

    companion object {
        const val CERTAIN_FROM = 0.5f
    }
}

/**
 * Decides which of the sounds heard during a series were shots.
 *
 *  1. The app's own cue tones go first, so a tone can never hide a shot that follows it.
 *  2. A sound within the refractory period of a louder or similar one is its echo or the
 *     bullet striking the target. A clearly louder sound takes over instead: the quiet
 *     one was another lane, and the shooter's own shot came right after it.
 *  3. Each remaining sound gets a confidence from how loud it was compared with the
 *     shooter's other shots. One pistol from one spot is always about equally loud; the
 *     next lane is quieter. A sound with nothing to compare it with is judged by how far
 *     it stood above the threshold.
 *
 * Uncertain sounds are returned too. A quiet shot of the shooter's own must not
 * disappear without a trace, so the decision stays with the shooter.
 */
object ShotSelector {
    /** 4 dB: more than shots from one pistol differ by, less than the next lane usually does. */
    const val TAKES_OVER = 1.6f

    /** Confidence falls from 1 to 0 between these distances below the shooter's usual level, so 8 dB asks. */
    private const val SAME_SHOOTER_DB = 4f
    private const val OTHER_SHOOTER_DB = 12f

    /** A lone sound this many times over the threshold is no longer in doubt. */
    private const val CLEARLY_HEARD = 1.5f

    /**
     * @param onsets everything [OnsetDetector] reported for the series, in time order.
     * @param blanked the app's own cue tones, from [CueToneBlanking.ranges]; empty when cues are off.
     * @param expectedShots shots in the series; the loudest that many set the shooter's usual level.
     * @param usualLevel the shooter's level from guided calibration, when there is one.
     */
    fun select(
        onsets: List<Onset>,
        blanked: List<LongRange>,
        refractoryMs: Int,
        expectedShots: Int,
        usualLevel: Float? = null,
    ): List<DetectedShot> {
        val kept = separate(onsets.filter { o -> blanked.none { o.timeMs in it } }, refractoryMs)
        if (kept.isEmpty()) return emptyList()

        val loudest = kept.map { it.level }.sortedDescending().take(expectedShots.coerceAtLeast(1))
        val reference = usualLevel ?: loudest[loudest.size / 2]
        val comparable = usualLevel != null || kept.size > 1
        return kept.map { o ->
            val confidence = if (comparable) {
                val dbBelow = 20 * log10(reference / o.level)
                1 - (dbBelow - SAME_SHOOTER_DB) / (OTHER_SHOOTER_DB - SAME_SHOOTER_DB)
            } else {
                (o.overThreshold - 1) / (CLEARLY_HEARD - 1)
            }
            DetectedShot(o.timeMs, o.level, confidence.coerceIn(0f, 1f))
        }
    }

    /** Folds echoes and target impacts into the sound they belong to. */
    fun separate(onsets: List<Onset>, refractoryMs: Int): List<Onset> {
        val kept = mutableListOf<Onset>()
        for (o in onsets) {
            val previous = kept.lastOrNull()
            when {
                previous == null || o.timeMs - previous.timeMs >= refractoryMs -> kept += o
                o.level > previous.level * TAKES_OVER -> kept[kept.lastIndex] = o
            }
        }
        return kept
    }
}
