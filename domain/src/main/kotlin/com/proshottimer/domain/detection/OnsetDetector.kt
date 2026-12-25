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
 * One sudden loud sound: a shot, or something that sounds like one.
 *
 * @property timeMs start of the sound, on whichever timeline the owner uses.
 * @property level RMS over the first [OnsetDetector.LEVEL_MS], 0..1 of full scale. It keeps
 *   growing with loudness after the microphone clips, because a louder blast also stays
 *   loud for longer, so it can still tell the shooter's own shot from the next lane.
 * @property overThreshold loudest frame divided by the threshold it had to pass (1 = only just heard).
 */
data class Onset(val timeMs: Long, val level: Float, val overThreshold: Float)

/**
 * Streaming onset detector. Pure Kotlin, fed by the platform audio capture in
 * chunks of any size; tested with synthetic waveforms.
 *
 * A sound is reported when a 5 ms frame is both
 *  1. louder than the threshold (see [Sensitivity], over the tracked noise floor), and
 *  2. at least [MIN_RISE] times louder than the 20 ms before it.
 *
 * The second test is what separates a shot from noise that is merely loud. It
 * also lets the next shot be heard while the echo of the previous one, or a
 * noisy room, is still above the threshold.
 *
 * The detector reports every such sound, echoes and cue tones included. Which
 * of them are shots depends on their neighbours and on the schedule, and is
 * decided by [ShotSelector].
 */
class OnsetDetector(private val config: DetectorConfig) {

    private val energy = FrameEnergy(config.sampleRateHz, config.frameMs, config.highPassHz)
    private val noise = NoiseFloorTracker(config.noiseFloorRms, config.frameMs)
    private val levelFrames = LEVEL_MS / config.frameMs

    private val before = FloatArray(BEFORE_MS / config.frameMs)
    private var framesSeen = 0L

    // The onset being measured, if any.
    private var startFrame = -1L
    private var measuredFrames = 0
    private var measuredEnergy = 0.0
    private var loudestFrame = 0f
    private var thresholdAtStart = 0f

    /** Feeds mono samples; returns the sounds whose measurement completed, timed from the start of the stream. */
    fun process(samples: FloatArray): List<Onset> {
        val onsets = mutableListOf<Onset>()
        energy.process(samples) { rms -> onFrame(rms)?.let { onsets += it } }
        return onsets
    }

    private fun onFrame(rms: Float): Onset? {
        val frame = framesSeen++
        var done: Onset? = null
        if (startFrame < 0) {
            val threshold = Sensitivity.threshold(config.sensitivity, noise.floor, config.dryFire)
            val preceding = before.average().toFloat()
            if (frame >= before.size && rms > threshold && rms > MIN_RISE * preceding) {
                startFrame = frame
                measuredFrames = 0
                measuredEnergy = 0.0
                loudestFrame = 0f
                thresholdAtStart = threshold
            }
        }
        if (startFrame >= 0) {
            measuredFrames++
            measuredEnergy += rms.toDouble() * rms
            loudestFrame = maxOf(loudestFrame, rms)
            if (measuredFrames == levelFrames) {
                done = Onset(
                    timeMs = startFrame * config.frameMs,
                    level = sqrt(measuredEnergy / levelFrames).toFloat(),
                    overThreshold = loudestFrame / thresholdAtStart,
                )
                startFrame = -1
            }
        }
        before[(frame % before.size).toInt()] = rms
        noise.add(rms)
        return done
    }

    fun reset() {
        energy.reset()
        noise.reset()
        before.fill(0f)
        framesSeen = 0
        startFrame = -1
    }

    companion object {
        /** A sound is measured for this long, so it is reported this much after it starts. */
        const val LEVEL_MS = 40
        private const val BEFORE_MS = 20

        /** Steady noise varies by a few percent from frame to frame; speech swells over tens of ms. */
        const val MIN_RISE = 2.0f
    }
}
