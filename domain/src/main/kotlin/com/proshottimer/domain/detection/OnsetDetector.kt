package com.proshottimer.domain.detection

import kotlin.math.sqrt

/**
 * Detector configuration. Factories give the two calibrated starting points;
 * every field is user-tunable through Settings.
 */
data class DetectorConfig(
    val sampleRateHz: Int,
    /** 0..1 slider; see [Sensitivity]. */
    val sensitivity: Float,
    /** Calibrated ambient RMS from [Calibration.noiseFloor]. */
    val noiseFloorRms: Float,
    val dryFire: Boolean,
    /** Energy frame length. 5 ms quantizes onset timing well inside the 0.1 s ISSF budget. */
    val frameMs: Int = 5,
    /** Muzzle blast + echo + target-impact suppression. See [liveFire]. */
    val refractoryMs: Int = LIVE_FIRE_REFRACTORY_MS,
    /** First-order high-pass cutoff to reject rumble/handling noise. */
    val highPassHz: Float = 300f,
) {
    companion object {
        /**
         * Live-fire refractory. Sized from measured range behaviour, not guessed:
         * on a 25 m range the loudest thing after the muzzle blast is the bullet
         * hitting the target, heard back at the firing line at
         *
         *   flight 25 m + sound back 25 m
         *     .22 LR (~330 m/s):  76 ms + 73 ms = ~149 ms
         *     centre fire:        70-93 ms + 73 ms = ~145-166 ms
         *
         * The original 150 ms default sat exactly on that boundary, so the impact
         * report was accepted roughly half the time and almost every shot was
         * registered twice ~0.15 s apart (observed on the range, 2026-07).
         *
         * 300 ms clears it with 2x margin. The tightest genuine ISSF split is the
         * RFPM 4 s series - 5 shots in 4 s, so ~0.8-0.9 s splits - leaving ~3x
         * headroom. Trade-off: two real shots closer than 300 ms would merge into
         * one, which is not achievable with a pistol in these events.
         */
        const val LIVE_FIRE_REFRACTORY_MS = 300

        /** No bullet and no muzzle blast in dry fire - only mechanical bounce. */
        const val DRY_FIRE_REFRACTORY_MS = 100

        fun liveFire(sampleRateHz: Int, sensitivity: Float, noiseFloorRms: Float) =
            DetectorConfig(
                sampleRateHz, sensitivity, noiseFloorRms,
                dryFire = false, refractoryMs = LIVE_FIRE_REFRACTORY_MS,
            )

        /**
         * Dry fire: a striker click is short and faint - dedicated sensitivity
         * range (see [Sensitivity]) and a shorter refractory, since there is no
         * muzzle blast echo or target impact to suppress, only mechanical bounce.
         */
        fun dryFire(sampleRateHz: Int, sensitivity: Float, noiseFloorRms: Float) =
            DetectorConfig(
                sampleRateHz, sensitivity, noiseFloorRms,
                dryFire = true, refractoryMs = DRY_FIRE_REFRACTORY_MS,
            )
    }
}

/**
 * Streaming energy-based onset detector. Pure Kotlin, fed by the platform audio
 * capture in arbitrary-size chunks; unit-tested with synthetic waveforms.
 *
 * Pipeline: first-order high-pass -> 5 ms RMS frames -> rising-edge crossing of
 * an adaptive threshold -> refractory period. The threshold is the calibrated
 * static threshold or an EMA-tracked ambient floor, whichever is higher, so a
 * range that gets noisier mid-session does not turn into a stream of false
 * positives.
 */
class OnsetDetector(private val config: DetectorConfig) {

    private val frameSize = (config.sampleRateHz * config.frameMs) / 1000
    private val refractorySamples = (config.sampleRateHz.toLong() * config.refractoryMs) / 1000

    // High-pass state (y[n] = a * (y[n-1] + x[n] - x[n-1]))
    private val hpA = run {
        val rc = 1.0f / (2.0f * Math.PI.toFloat() * config.highPassHz)
        val dt = 1.0f / config.sampleRateHz
        rc / (rc + dt)
    }
    private var hpPrevX = 0f
    private var hpPrevY = 0f

    // Frame accumulation
    private val frame = FloatArray(frameSize)
    private var frameFill = 0
    private var samplesConsumed = 0L

    // Detection state. lastOnsetSample starts one refractory period in the past
    // (not Long.MIN_VALUE - the subtraction below would overflow).
    private var prevFrameAbove = false
    private var lastOnsetSample = -refractorySamples
    private var emaNoiseRms = config.noiseFloorRms

    /** Current effective threshold (RMS units); exposed for the level-meter UI. */
    var effectiveThreshold: Float = Sensitivity.threshold(config.sensitivity, config.noiseFloorRms, config.dryFire)
        private set

    /**
     * Feeds a chunk of mono float samples; returns onset times in ms from the
     * start of the stream (frame-start resolution, +/- frameMs).
     */
    fun process(samples: FloatArray): List<Long> {
        val onsets = mutableListOf<Long>()
        for (x in samples) {
            val y = hpA * (hpPrevY + x - hpPrevX)
            hpPrevX = x
            hpPrevY = y
            frame[frameFill++] = y
            samplesConsumed++
            if (frameFill == frameSize) {
                processFrame(samplesConsumed - frameSize)?.let { onsets += it }
                frameFill = 0
            }
        }
        return onsets
    }

    private fun processFrame(frameStartSample: Long): Long? {
        var sum = 0.0
        for (v in frame) sum += v * v
        val rms = sqrt(sum / frameSize).toFloat()

        effectiveThreshold = Sensitivity.threshold(
            config.sensitivity,
            maxOf(config.noiseFloorRms, emaNoiseRms),
            config.dryFire,
        )

        val above = rms > effectiveThreshold
        var onset: Long? = null
        if (above && !prevFrameAbove && frameStartSample - lastOnsetSample >= refractorySamples) {
            lastOnsetSample = frameStartSample
            onset = frameStartSample * 1000 / config.sampleRateHz
        }
        if (!above) {
            // Slow ambient tracking; only quiet frames feed it so a shot doesn't raise the floor.
            emaNoiseRms += NOISE_EMA_ALPHA * (rms - emaNoiseRms)
        }
        prevFrameAbove = above
        return onset
    }

    fun reset() {
        hpPrevX = 0f; hpPrevY = 0f
        frameFill = 0
        samplesConsumed = 0
        prevFrameAbove = false
        lastOnsetSample = -refractorySamples
        emaNoiseRms = config.noiseFloorRms
    }

    private companion object {
        const val NOISE_EMA_ALPHA = 0.02f
    }
}
