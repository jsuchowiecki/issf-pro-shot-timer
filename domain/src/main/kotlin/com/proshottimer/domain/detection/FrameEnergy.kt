package com.proshottimer.domain.detection

import kotlin.math.sqrt

/**
 * The first stage of detection: first-order high-pass, then RMS over short
 * frames. Calibration uses the same class as [OnsetDetector], because a noise
 * floor measured any other way (mains hum included, say) does not describe the
 * signal that is later compared with it.
 */
class FrameEnergy(
    sampleRateHz: Int,
    frameMs: Int = DEFAULT_FRAME_MS,
    /** Rejects rumble, mains hum and handling noise. */
    highPassHz: Float = DEFAULT_HIGH_PASS_HZ,
) {
    val frameSize = sampleRateHz * frameMs / 1000

    // y[n] = a * (y[n-1] + x[n] - x[n-1])
    private val a = run {
        val rc = 1.0f / (2.0f * Math.PI.toFloat() * highPassHz)
        val dt = 1.0f / sampleRateHz
        rc / (rc + dt)
    }
    private var prevX = 0f
    private var prevY = 0f
    private var energy = 0.0
    private var fill = 0

    /** Calls [onFrame] with the RMS of every frame completed by [samples]. */
    fun process(samples: FloatArray, onFrame: (rms: Float) -> Unit) {
        for (x in samples) {
            val y = a * (prevY + x - prevX)
            prevX = x
            prevY = y
            energy += y.toDouble() * y
            if (++fill == frameSize) {
                onFrame(sqrt(energy / frameSize).toFloat())
                energy = 0.0
                fill = 0
            }
        }
    }

    fun reset() {
        prevX = 0f; prevY = 0f
        energy = 0.0
        fill = 0
    }

    companion object {
        /** 5 ms keeps onset timing well inside the 0.1 s ISSF tolerance. */
        const val DEFAULT_FRAME_MS = 5
        const val DEFAULT_HIGH_PASS_HZ = 300f
    }
}
