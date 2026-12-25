package com.proshottimer.domain.detection

/**
 * Follows the ambient level while the session runs: a low percentile of the
 * last few seconds of frames.
 *
 * All frames count, loud ones included. A tracker fed only with frames below
 * the detection threshold can never learn that the room itself has become
 * louder than the threshold, and detection then stays deaf. A percentile makes
 * that safe: shots and their echoes fill a small part of the history, so they
 * do not move it, while a fan or a rain shower does within a couple of seconds.
 */
internal class NoiseFloorTracker(private val calibratedFloor: Float, frameMs: Int) {

    private val history = FloatArray(HISTORY_MS / frameMs)
    private var size = 0
    private var next = 0

    /** The calibrated floor, or the tracked one while the surroundings are louder. */
    var floor: Float = calibratedFloor
        private set

    fun add(rms: Float) {
        history[next] = rms
        next = (next + 1) % history.size
        if (size < history.size) size++
        if (next % UPDATE_EVERY_FRAMES == 0 && size >= history.size / 4) {
            val sorted = history.copyOf(size).apply { sort() }
            floor = maxOf(calibratedFloor, sorted[((size - 1) * PERCENTILE).toInt()])
        }
    }

    fun reset() {
        size = 0
        next = 0
        floor = calibratedFloor
    }

    private companion object {
        const val HISTORY_MS = 3_000
        const val PERCENTILE = 0.25f
        const val UPDATE_EVERY_FRAMES = 20
    }
}
