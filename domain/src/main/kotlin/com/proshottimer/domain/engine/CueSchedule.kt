package com.proshottimer.domain.engine

import com.proshottimer.domain.model.SeriesSpec

/**
 * Cue events. Every cue carries the indices it belongs to so the playback layer
 * and the UI never have to infer position from ordering alone.
 */
sealed class Cue {
    /** Marks the beginning of a series segment (before load/ready). */
    data class SeriesStart(val series: Int, val sighting: Boolean = false) : Cue()

    /** Loading phase begins (skippable in playback). */
    data class LoadStart(val series: Int) : Cue()

    /**
     * ATTENTION: red until the window opens (7 s, or the duel away time).
     * [readyPosition]: the arm must be down at max 45 degrees (rule 8.7.2).
     */
    data class Attention(val series: Int, val exposure: Int, val readyPosition: Boolean) : Cue()

    /** Green. The authoritative window-open instant. */
    data class WindowOpen(val series: Int, val exposure: Int, val expectedShots: Int) : Cue()

    /** Red. The authoritative window-close instant. */
    data class WindowClose(val series: Int, val exposure: Int) : Cue()

    /** End of the late-shot listening tail after a close. */
    data class AfterWindowEnd(val series: Int, val exposure: Int) : Cue()

    data class SeriesComplete(val series: Int) : Cue()

    /** Rest between series/reps. */
    data class InterSeriesRest(val series: Int) : Cue()

    data object SessionComplete : Cue()
}

data class ScheduledCue(val atMs: Long, val cue: Cue)

/**
 * One exposure window with its authoritative boundaries, all offsets from session start.
 * [actualElapsedMs] is set only when the shooter manually advanced (closed early).
 */
data class WindowInfo(
    val index: Int,
    val series: Int,
    val exposure: Int,
    val openAtMs: Long,
    val closeAtMs: Long,
    val afterEndAtMs: Long,
    val expectedShots: Int,
    val actualElapsedMs: Long? = null,
) {
    val nominalDurationMs: Long get() = closeAtMs - openAtMs
}

/** Metadata for one series segment of the schedule. */
data class SeriesInfo(
    val index: Int,
    val spec: SeriesSpec,
    val startAtMs: Long,
    val completeAtMs: Long,
)

/**
 * The complete deterministic timeline of a scoped session. Offsets are ms from
 * session start (t = 0). Identical inputs to the builder produce an identical
 * schedule, which is what makes golden-file testing possible.
 */
data class CueSchedule(
    val cues: List<ScheduledCue>,
    val windows: List<WindowInfo>,
    val series: List<SeriesInfo>,
) {
    val totalDurationMs: Long get() = cues.last().atMs

    fun windowsForSeries(seriesIndex: Int): List<WindowInfo> = windows.filter { it.series == seriesIndex }

    /**
     * Manual advance: the shooter closed window [windowIndex] after
     * [actualElapsedMs] instead of waiting out the nominal duration. Every cue
     * at or after the nominal close instant moves earlier by the unused time.
     * Pure - returns a new schedule; the original is untouched.
     */
    fun collapseWindow(windowIndex: Int, actualElapsedMs: Long): CueSchedule {
        val w = windows[windowIndex]
        require(actualElapsedMs in 0..w.nominalDurationMs) {
            "actualElapsedMs $actualElapsedMs outside window duration ${w.nominalDurationMs}"
        }
        val delta = w.nominalDurationMs - actualElapsedMs
        if (delta == 0L) return this

        fun shift(at: Long) = if (at >= w.closeAtMs) at - delta else at

        val newCues = cues.map { it.copy(atMs = shift(it.atMs)) }
        val newWindows = windows.map { win ->
            if (win.index == windowIndex) {
                win.copy(closeAtMs = shift(win.closeAtMs), afterEndAtMs = shift(win.afterEndAtMs), actualElapsedMs = actualElapsedMs)
            } else {
                win.copy(openAtMs = shift(win.openAtMs), closeAtMs = shift(win.closeAtMs), afterEndAtMs = shift(win.afterEndAtMs))
            }
        }
        val newSeries = series.map { s -> s.copy(startAtMs = shift(s.startAtMs), completeAtMs = shift(s.completeAtMs)) }
        return CueSchedule(newCues, newWindows, newSeries)
    }

    /** Stable text rendering used by the golden-file tests and the audit log. */
    fun toGoldenText(): String = buildString {
        for (sc in cues) {
            append(sc.atMs.toString().padStart(8))
            append("  ")
            appendLine(
                when (val c = sc.cue) {
                    is Cue.SeriesStart -> "SeriesStart series=${c.series}" + if (c.sighting) " sighting" else ""
                    is Cue.LoadStart -> "LoadStart series=${c.series}"
                    is Cue.Attention -> "Attention series=${c.series} exposure=${c.exposure} readyPosition=${c.readyPosition}"
                    is Cue.WindowOpen -> "WindowOpen series=${c.series} exposure=${c.exposure} expectedShots=${c.expectedShots}"
                    is Cue.WindowClose -> "WindowClose series=${c.series} exposure=${c.exposure}"
                    is Cue.AfterWindowEnd -> "AfterWindowEnd series=${c.series} exposure=${c.exposure}"
                    is Cue.SeriesComplete -> "SeriesComplete series=${c.series}"
                    is Cue.InterSeriesRest -> "InterSeriesRest series=${c.series}"
                    is Cue.SessionComplete -> "SessionComplete"
                }
            )
        }
    }
}
