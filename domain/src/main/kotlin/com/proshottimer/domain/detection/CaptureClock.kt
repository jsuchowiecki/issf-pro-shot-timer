package com.proshottimer.domain.detection

import kotlin.math.abs

/**
 * Converts positions in the captured audio into real time.
 *
 * Counting samples from the moment capture started goes wrong in two ways: the
 * sound card's clock runs slightly fast or slow, and audio the system loses
 * makes everything after it appear early. The audio system reports now and then
 * which frame was captured at what time; the latest such report corrects both.
 *
 * @param startedAtMs real time when capture started; used until the first usable report.
 */
class CaptureClock(private val startedAtMs: Long, private val sampleRateHz: Int) {
    private var reportFrame = 0L
    private var reportMs = startedAtMs.toDouble()
    private var reported = false
    private var surprise: Pair<Long, Double>? = null

    /** Audio the system lost without saying so, seen as a jump between two reports. */
    var lostMs = 0L
        private set

    /** The audio system says [frame] was captured at real time [atMs]. */
    fun onReport(frame: Long, atMs: Double) {
        if (reported && frame <= reportFrame) return
        val expected = realMs(frame)
        if (abs(atMs - expected) > PLAUSIBLE_MS && !confirmed(frame, atMs)) return
        surprise = null
        if (reported && atMs - expected > LOSS_MS) lostMs += (atMs - expected).toLong()
        reportFrame = frame
        reportMs = atMs
        reported = true
    }

    /**
     * Some devices report nonsense while a stream starts or changes route, so a
     * big correction is believed only when the next report agrees with it.
     */
    private fun confirmed(frame: Long, atMs: Double): Boolean {
        val agrees = surprise?.let { (f, ms) ->
            frame > f && abs(ms + (frame - f) * 1000.0 / sampleRateHz - atMs) < LOSS_MS
        } ?: false
        if (!agrees) surprise = frame to atMs
        return agrees
    }

    /** Real time at which [frame] was captured. */
    fun realMs(frame: Long): Double = reportMs + (frame - reportFrame) * 1000.0 / sampleRateHz

    private companion object {
        const val PLAUSIBLE_MS = 500.0

        /** Timestamps jitter by a few ms; a jump this large is missing audio. */
        const val LOSS_MS = 20.0
    }
}
