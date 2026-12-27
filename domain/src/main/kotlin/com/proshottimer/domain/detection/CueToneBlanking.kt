package com.proshottimer.domain.detection

import com.proshottimer.domain.engine.WindowInfo

/**
 * The phone's own cue tones (and haptic buzz) fire exactly at window open and
 * close, and the microphone hears them as onsets - an energy detector cannot
 * tell a beep from a shot. Since the tones fire at SCHEDULED instants,
 * we blank short intervals right after each boundary and drop onsets inside
 * them.
 *
 * Trade-offs, stated honestly:
 *  - A real first shot inside [OPEN_BLANK_MS] of the open is masked. Humanly
 *    impossible from the READY position (fastest RFPM first shots are ~0.4 s),
 *    so nothing real is lost.
 *  - A real OT shot inside [CLOSE_BLANK_MS] of the close is masked by the close
 *    cue - the beep and the shot overlap acoustically, so no energy detector
 *    could separate them anyway. It can be added manually in review; with
 *    audio and haptic cues disabled there is no blanking at all and the whole
 *    OT window resolves. On the range that is the better setting: hearing
 *    protection makes the tones inaudible and the screen is the real signal.
 */
object CueToneBlanking {
    /**
     * Open tone is 160 ms. Its jump in pitch, 60 ms in, can sound like a second
     * onset on a speaker that plays the higher note louder. The margin covers
     * that on slow audio paths, plus ring-out and room echo.
     */
    const val OPEN_BLANK_MS = 230L

    /**
     * Close tone is 120 ms and the close buzz 120 ms, + margin. Kept as short as
     * the cues allow because this interval overlaps the start of the OT zone,
     * where genuinely late shots land.
     */
    const val CLOSE_BLANK_MS = 180L

    /** Blanked intervals for every exposure boundary of the given windows. */
    fun ranges(windows: List<WindowInfo>): List<LongRange> = windows.flatMap { w ->
        listOf(
            w.openAtMs..(w.openAtMs + OPEN_BLANK_MS),
            w.closeAtMs..(w.closeAtMs + CLOSE_BLANK_MS),
        )
    }
}
