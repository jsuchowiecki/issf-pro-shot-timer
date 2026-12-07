package com.proshottimer.domain.analysis

import com.proshottimer.domain.engine.WindowInfo

/** Where the review screen drops a shot the shooter adds by hand. */
object ShotPlacement {

    /**
     * The schedule time for a manually added shot: inside the first exposure
     * that has no shot yet, else inside the exposure with the most room, always
     * in the middle of the widest free gap between the window edges and the
     * shots already there. A new shot therefore never lands on top of an
     * existing one, where it could not be seen, selected or dragged.
     */
    fun nextAddedShotMs(windows: List<WindowInfo>, shotTimesMs: List<Long>): Long {
        require(windows.isNotEmpty()) { "A series has at least one window" }
        val gapsByWindow = windows.map { w -> w to widestGap(w, shotTimesMs.filter { it in w.openAtMs..w.closeAtMs }) }
        val empty = gapsByWindow.firstOrNull { (w, _) -> shotTimesMs.none { it in w.openAtMs..w.closeAtMs } }
        val (_, gap) = empty ?: gapsByWindow.maxBy { (_, gap) -> gap.last - gap.first }
        return (gap.first + gap.last) / 2
    }

    private fun widestGap(window: WindowInfo, shotsInWindow: List<Long>): LongRange {
        val edges = (listOf(window.openAtMs, window.closeAtMs) + shotsInWindow).sorted()
        return edges.zipWithNext { a, b -> a..b }.maxBy { it.last - it.first }
    }
}
