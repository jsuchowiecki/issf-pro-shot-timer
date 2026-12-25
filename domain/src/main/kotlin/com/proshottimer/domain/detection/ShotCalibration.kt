package com.proshottimer.domain.detection

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Guided calibration: the shooter fires a few shots and the app sets the
 * sensitivity from them and remembers how loud they are.
 */
object ShotCalibration {
    const val SHOTS = 5

    sealed class Result {
        /** @property usualLevel compared with later shots to tell the shooter's own from the next lane's. */
        data class Ready(val sensitivity: Float, val usualLevel: Float) : Result()

        /** The shots barely stand out from the noise: move the phone closer. */
        data object TooQuiet : Result()

        /** The levels differ too much to come from one pistol. */
        data object Uneven : Result()
    }

    /** Sensitivity while listening for the calibration shots: low enough to hear a faint one. */
    const val LISTENING_SENSITIVITY = 0.9f

    /** Loudest against quietest accepted shot. */
    private const val MAX_SPREAD_DB = 10f

    /** The shots must reach this many times the noise floor. */
    private const val MIN_OVER_NOISE_LIVE = 4f
    private const val MIN_OVER_NOISE_DRY = 2f

    /**
     * @param shots the calibration shots, measured with [LISTENING_SENSITIVITY].
     * @param noiseFloorRms ambient floor from [Calibration], measured just before.
     */
    fun evaluate(shots: List<Onset>, noiseFloorRms: Float, dryFire: Boolean): Result {
        require(shots.isNotEmpty()) { "Calibration needs at least one shot" }
        val levels = shots.map { it.level }.sorted()
        if (20 * log10(levels.last() / levels.first()) > MAX_SPREAD_DB) return Result.Uneven

        // The quietest shot decides, and the threshold goes halfway (in dB) between it and the noise.
        val listening = Sensitivity.threshold(LISTENING_SENSITIVITY, noiseFloorRms, dryFire)
        val quietestPeak = shots.minOf { it.overThreshold } * listening
        val overNoise = quietestPeak / noiseFloorRms
        if (overNoise < if (dryFire) MIN_OVER_NOISE_DRY else MIN_OVER_NOISE_LIVE) return Result.TooQuiet
        return Result.Ready(
            sensitivity = Sensitivity.forMultiplier(sqrt(overNoise), dryFire),
            usualLevel = levels[levels.size / 2],
        )
    }
}
