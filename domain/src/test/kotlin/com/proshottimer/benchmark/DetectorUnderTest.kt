package com.proshottimer.benchmark

import com.proshottimer.domain.detection.Calibration
import com.proshottimer.domain.detection.CueToneBlanking
import com.proshottimer.domain.detection.DetectorConfig
import com.proshottimer.domain.detection.OnsetDetector
import kotlin.math.sqrt

internal class Detection(val timeMs: Long, val uncertain: Boolean)

/** Runs a recording through detection exactly as the app wires it. The only file that follows API changes. */
internal object DetectorUnderTest {

    fun detect(r: Recording): List<Detection> {
        val floor = Calibration.noiseFloor(frameRms(r.ambient))
        val config = if (r.dryFire) {
            DetectorConfig.dryFire(RATE, r.sensitivity, floor)
        } else {
            DetectorConfig.liveFire(RATE, r.sensitivity, floor)
        }
        val detector = OnsetDetector(config)
        val onsets = r.audio.asSequence().chunked(RATE / 10).flatMap { detector.process(it.toFloatArray()) }.toList()
        val audible = if (r.cuesOn) CueToneBlanking.filter(onsets, CueToneBlanking.ranges(r.windows)) else onsets
        return audible.map { Detection(it, uncertain = false) }
    }

    /** As SettingsScreen.calibrate() does it: 5 ms RMS of the unfiltered microphone signal. */
    private fun frameRms(samples: FloatArray): List<Float> {
        val frame = RATE * 5 / 1000
        return (0 until samples.size / frame).map { f ->
            var sum = 0.0
            for (i in 0 until frame) sum += samples[f * frame + i] * samples[f * frame + i]
            sqrt(sum / frame).toFloat()
        }
    }
}
