package com.proshottimer.domain.detection

/**
 * Sensitivity model shared by live fire and dry fire.
 *
 * The user moves a 0..1 slider; we map it to a threshold multiplier over the
 * calibrated ambient noise floor. Higher sensitivity => lower multiplier =>
 * lower threshold => quieter onsets detected (and more false positives - the
 * UI says so and the correction screen exists for exactly this reason).
 */
enum class CaliberPreset(val defaultSensitivity: Float) {
    /** .22 LR muzzle blast: quieter, needs a bit more sensitivity. */
    RIMFIRE_22(0.55f),
    /** Centre fire: loud; low sensitivity avoids adjacent-lane pickup. */
    CENTRE_FIRE(0.35f),
    /** Dry-fire striker click: faint mechanical sound; dedicated high range. */
    DRY_FIRE(0.85f),
}

object Sensitivity {
    /** Live-fire threshold multipliers over the noise floor at slider extremes. */
    const val LIVE_MULT_MIN = 2.0f   // sensitivity = 1.0 -> threshold barely above noise
    const val LIVE_MULT_MAX = 40.0f  // sensitivity = 0.0 -> only very loud blasts

    /**
     * Dry fire uses a deliberately wider, lower-multiplier range: a striker
     * click can be only a few dB above room tone, so the whole slider sits
     * below the live-fire range.
     */
    const val DRY_MULT_MIN = 1.2f
    const val DRY_MULT_MAX = 6.0f

    /** Absolute RMS floor so a silent room cannot produce a near-zero threshold. */
    const val MIN_THRESHOLD_RMS = 1e-4f

    /**
     * The threshold never goes above this. Full scale is 1.0 and a shot that clips the
     * microphone still measures only 0.15 to 0.3 over its first 5 ms (phone recordings), so a multiple of
     * a loud noise floor could otherwise miss the blast and time the shot on its echo. Above
     * this level [OnsetDetector.MIN_RISE] alone keeps the noise out.
     */
    const val MAX_THRESHOLD_RMS = 0.12f

    /**
     * @param sensitivity 0..1 slider position.
     * @param noiseFloorRms calibrated ambient RMS (see [Calibration]).
     * @param dryFire selects the dedicated dry-fire range.
     * @return detection threshold in RMS units; strictly decreasing in sensitivity between
     *   [MIN_THRESHOLD_RMS] and [MAX_THRESHOLD_RMS].
     */
    fun threshold(sensitivity: Float, noiseFloorRms: Float, dryFire: Boolean): Float {
        val s = sensitivity.coerceIn(0f, 1f)
        val (lo, hi) = if (dryFire) DRY_MULT_MIN to DRY_MULT_MAX else LIVE_MULT_MIN to LIVE_MULT_MAX
        val mult = hi - s * (hi - lo)
        return (noiseFloorRms * mult).coerceIn(MIN_THRESHOLD_RMS, MAX_THRESHOLD_RMS)
    }

    /** The slider position whose threshold is [multiplier] times the noise floor, or the nearest end. */
    fun forMultiplier(multiplier: Float, dryFire: Boolean): Float {
        val (lo, hi) = if (dryFire) DRY_MULT_MIN to DRY_MULT_MAX else LIVE_MULT_MIN to LIVE_MULT_MAX
        return ((hi - multiplier) / (hi - lo)).coerceIn(0f, 1f)
    }
}

object Calibration {
    /** Noise floor of an ambient recording, measured through the detector's own filter. */
    fun noiseFloor(ambient: FloatArray, sampleRateHz: Int): Float {
        val frames = mutableListOf<Float>()
        FrameEnergy(sampleRateHz).process(ambient) { frames += it }
        return noiseFloor(frames)
    }

    /**
     * Computes the working noise floor from an ambient sample: RMS of the
     * sample, using the 90th-percentile frame so a single door slam during
     * calibration does not inflate the floor.
     *
     * @param frameRms per-frame RMS values captured over the calibration period.
     */
    fun noiseFloor(frameRms: List<Float>): Float {
        require(frameRms.isNotEmpty()) { "Calibration needs at least one frame" }
        val sorted = frameRms.sorted()
        val idx = ((sorted.size - 1) * 0.9).toInt()
        return sorted[idx].coerceAtLeast(Sensitivity.MIN_THRESHOLD_RMS / 2f)
    }
}
