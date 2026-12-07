package com.proshottimer.domain.engine

import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.SeriesSpec
import com.proshottimer.domain.model.TimingConfig
import kotlin.random.Random

/**
 * Builds the deterministic cue schedule for a planned session.
 *
 * The schedule is fully determined by (seriesList, config, seed). The seed
 * drives only the ready-interval jitter; with jitter disabled the seed is
 * irrelevant. The builder never touches a clock - the playback layer maps
 * offset 0 to SystemClock.elapsedRealtimeNanos() at start.
 */
object ScheduleBuilder {

    fun build(seriesList: List<SeriesSpec>, config: TimingConfig = TimingConfig(), seed: Long = 0L): CueSchedule {
        require(seriesList.isNotEmpty()) { "Cannot schedule an empty session" }
        val rng = Random(seed)
        val cues = mutableListOf<ScheduledCue>()
        val windows = mutableListOf<WindowInfo>()
        val seriesInfos = mutableListOf<SeriesInfo>()
        var t = 0L
        var windowIndex = 0

        seriesList.forEachIndexed { s, spec ->
            val seriesStart = t
            cues += ScheduledCue(t, Cue.SeriesStart(s, spec.sighting))

            if (config.loadPhaseEnabled) {
                cues += ScheduledCue(t, Cue.LoadStart(s))
                t += config.loadPhaseMs
            }

            var lastCloseAt = t
            spec.exposures.forEachIndexed { e, exp ->
                // Pre-exposure wait. Duel uses the ISSF-fixed away time before every
                // exposure (7 s); every other ATTENTION start uses the configurable
                // ready interval (default 7 s, rules 8.7.6.3-8.7.6.5) with optional
                // seeded jitter.
                val preWait = when {
                    // Duel: the ISSF-fixed away time (7 s) precedes every exposure,
                    // including the first one of the series.
                    spec.kind == SeriesKind.DUEL ->
                        if (e == 0) exp.awayMs else spec.exposures[e - 1].awayMs
                    e == 0 && spec.attention -> readyInterval(config, rng)
                    else -> 0L
                }
                if (preWait > 0) {
                    cues += ScheduledCue(t, Cue.Attention(s, e, spec.readyPosition))
                    t += preWait
                }

                val openAt = t
                cues += ScheduledCue(openAt, Cue.WindowOpen(s, e, exp.expectedShots))
                t += exp.openMs
                val closeAt = t
                cues += ScheduledCue(closeAt, Cue.WindowClose(s, e))
                val afterEnd = closeAt + config.afterWindowMs
                cues += ScheduledCue(afterEnd, Cue.AfterWindowEnd(s, e))
                lastCloseAt = closeAt
                windows += WindowInfo(windowIndex++, s, e, openAt, closeAt, afterEnd, exp.expectedShots)
                // Note: the away interval AFTER the last duel exposure is not waited
                // out; the series ends once the late-shot tail has elapsed.
            }

            // The series ends when the post-close registration tail elapses, so
            // OT shots are still heard and reviewable.
            t = lastCloseAt + config.afterWindowMs
            cues += ScheduledCue(t, Cue.SeriesComplete(s))
            seriesInfos += SeriesInfo(s, spec, seriesStart, t)

            if (s < seriesList.lastIndex) {
                cues += ScheduledCue(t, Cue.InterSeriesRest(s))
                t += config.interSeriesRestMs
            }
        }

        cues += ScheduledCue(t, Cue.SessionComplete)
        // A duel exposure's late-shot tail extends past the next exposure's ready
        // prompt, so cues are not emitted in time order; a stable sort fixes that
        // while keeping same-instant cues in emission order.
        return CueSchedule(cues.sortedBy { it.atMs }, windows, seriesInfos)
    }

    private fun readyInterval(config: TimingConfig, rng: Random): Long {
        if (!config.readyJitterEnabled) return config.readyIntervalMs
        val jitter = rng.nextLong(-config.readyJitterRangeMs, config.readyJitterRangeMs + 1)
        return (config.readyIntervalMs + jitter).coerceAtLeast(0)
    }
}
