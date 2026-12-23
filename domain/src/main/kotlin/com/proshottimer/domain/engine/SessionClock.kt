package com.proshottimer.domain.engine

/**
 * Converts real time since the session started into session time, the timeline
 * the schedule is written on. Session time is real time minus everything the
 * timeline waited for: the START button, the review, a pause.
 *
 * The clock remembers when each of those changes happened. The microphone
 * reports a sound some time after it was made, so a sound has to be placed with
 * the offset that applied when it was made, not the one in force when it is
 * read. Sounds made while the timeline waited belong to no series at all.
 * Without this, a neighbour's shot during a long wait for START landed inside
 * the window that opened later.
 *
 * Called from the player and from the audio reader, hence synchronized.
 */
class SessionClock {
    private class Stretch(val fromRealMs: Long, val offsetMs: Long, val waiting: Boolean)

    private val stretches = mutableListOf(Stretch(Long.MIN_VALUE, 0, waiting = false))

    /** Real time minus session time, as it stands now. */
    val offsetMs: Long @Synchronized get() = stretches.last().offsetMs

    /** Where the schedule stands at [realMs]; keeps counting while waiting. For playback. */
    @Synchronized
    fun now(realMs: Long): Long = realMs - stretches.last().offsetMs

    /** The timeline stops for the shooter at [realMs]. */
    @Synchronized
    fun startWaiting(realMs: Long) = add(realMs, stretches.last().offsetMs, waiting = true)

    /** From [realMs] on the timeline runs, [offsetMs] behind real time. */
    @Synchronized
    fun run(realMs: Long, offsetMs: Long) = add(realMs, offsetMs, waiting = false)

    /** Changes the offset without changing whether the timeline waits. */
    @Synchronized
    fun shift(realMs: Long, offsetMs: Long) = add(realMs, offsetMs, stretches.last().waiting)

    /** Session time of a sound made at [realMs], or null if the timeline was waiting then. */
    @Synchronized
    fun sessionTimeOf(realMs: Long): Long? =
        stretches.last { it.fromRealMs <= realMs }.let { if (it.waiting) null else realMs - it.offsetMs }

    private fun add(realMs: Long, offsetMs: Long, waiting: Boolean) {
        stretches += Stretch(realMs, offsetMs, waiting)
    }
}
