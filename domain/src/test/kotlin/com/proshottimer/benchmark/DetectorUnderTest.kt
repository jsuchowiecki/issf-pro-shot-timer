package com.proshottimer.benchmark

import com.proshottimer.domain.detection.Calibration
import com.proshottimer.domain.detection.CueToneBlanking
import com.proshottimer.domain.detection.DetectorConfig
import com.proshottimer.domain.detection.OnsetDetector
import com.proshottimer.domain.detection.ShotSelector

internal class Detection(val timeMs: Long, val uncertain: Boolean)

/** Runs a recording through detection exactly as the app wires it. The only file that follows API changes. */
internal object DetectorUnderTest {

    fun detect(r: Recording): List<Detection> {
        val floor = Calibration.noiseFloor(r.ambient, RATE)
        val config = if (r.dryFire) {
            DetectorConfig.dryFire(RATE, r.sensitivity, floor)
        } else {
            DetectorConfig.liveFire(RATE, r.sensitivity, floor)
        }
        val detector = OnsetDetector(config)
        val onsets = r.audio.asSequence().chunked(RATE / 10).flatMap { detector.process(it.toFloatArray()) }.toList()
        return ShotSelector.select(
            onsets,
            blanked = if (r.cuesOn) CueToneBlanking.ranges(r.windows) else emptyList(),
            refractoryMs = config.refractoryMs,
            expectedShots = r.expectedShots,
        ).map { Detection(it.timeMs, it.isUncertain) }
    }
}
