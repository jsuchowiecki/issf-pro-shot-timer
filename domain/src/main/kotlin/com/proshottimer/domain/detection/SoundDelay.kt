package com.proshottimer.domain.detection

import kotlin.math.abs

/**
 * How long a tone takes from being asked for to being heard: tones are played
 * through the headphones and the phone's own microphone listens for them.
 */
object SoundDelay {
    const val TONES = 6

    /** Headphones slower than this are not worth leading; whatever is heard later is something else. */
    const val MAX_MS = 500L

    /** Tones that agree this closely with the middle one count as the same delay. */
    private const val AGREE_MS = 40L

    /**
     * @param playedAtMs when each tone was asked for.
     * @param heardAtMs every sound the microphone picked up, on the same clock.
     * @return the delay in ms, or null when the tones were not heard clearly enough to tell.
     */
    fun measure(playedAtMs: List<Long>, heardAtMs: List<Long>): Long? {
        val delays = playedAtMs
            .mapNotNull { played -> heardAtMs.filter { it - played in 0..MAX_MS }.minOrNull()?.minus(played) }
            .sorted()
        if (delays.isEmpty()) return null
        val middle = delays[delays.size / 2]
        val agreeing = delays.count { abs(it - middle) <= AGREE_MS }
        return middle.takeIf { agreeing * 3 >= playedAtMs.size * 2 }
    }
}
