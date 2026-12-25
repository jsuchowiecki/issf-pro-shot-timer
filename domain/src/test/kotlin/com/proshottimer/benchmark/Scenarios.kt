package com.proshottimer.benchmark

import com.proshottimer.domain.engine.WindowInfo

/** One stretch of labelled audio, with everything the app would know about it. */
internal class Recording(
    /** What the app hears during the 2 s ambient calibration. */
    val ambient: FloatArray,
    val audio: FloatArray,
    /** When the shooter's own shots were fired, ms from the start of [audio]. */
    val ownShotsMs: List<Double>,
    val windows: List<WindowInfo>,
    val expectedShots: Int,
    val dryFire: Boolean,
    val sensitivity: Float,
    val cuesOn: Boolean = false,
)

internal class Scenario(val name: String, val recordings: () -> Sequence<Recording>)

private const val OPEN_MS = 1_500L
private const val SERIES = 20

/** The app's own defaults: caliber presets for live fire, the settings default for dry fire. */
private const val SENS_22 = 0.55f
private const val SENS_CF = 0.35f
private const val SENS_DRY = 0.8f

private fun window(openMs: Long, lengthMs: Long, shots: Int, index: Int = 0) =
    WindowInfo(index, 0, index, openMs, openMs + lengthMs, openMs + lengthMs + 1_000, shots)

private class LiveSetup(
    val gun: Gun,
    val room: Room,
    val level: Double,
    val noise: Double = 0.003,
    val humRms: Double = 0.0,
    val micGain: Double = 1.0,
    val neighbourShots: Int = 0,
    val neighbourLevel: ClosedFloatingPointRange<Double> = 0.12..0.40,
    val impact: ClosedFloatingPointRange<Double> = 0.05..0.20,
    val cues: Boolean = false,
    /** Fire the last shot after the close instead of inside the window. */
    val lateShot: Boolean = false,
)

private fun live(name: String, seed: Int, s: LiveSetup) = Scenario(name) {
    (0 until SERIES).asSequence().map { n ->
        val range = SyntheticRange(9_000, seed * 1_000 + n)
        range.ambient(s.noise)
        if (s.humRms > 0) range.hum(s.humRms)
        val w = window(OPEN_MS, 6_000, 5)

        val shots = mutableListOf(OPEN_MS + range.between(900.0, 1_500.0))
        while (shots.size < 5) shots += shots.last() + range.between(850.0, 1_150.0)
        if (s.lateShot) shots[4] = w.closeAtMs + range.between(40.0, 700.0)
        val gunLevel = s.level * range.vary(2.0)
        for (t in shots) {
            val level = gunLevel * range.vary(1.5)
            range.shot(t, level, s.gun, s.room)
            range.impact(t, level * range.between(s.impact.start, s.impact.endInclusive))
        }
        repeat(s.neighbourShots) {
            val t = range.between(OPEN_MS + 200.0, w.closeAtMs + 600.0)
            val level = gunLevel * range.between(s.neighbourLevel.start, s.neighbourLevel.endInclusive)
            range.shot(t, level, s.gun, s.room)
        }
        if (s.cues) {
            val delay = range.between(10.0, 60.0)
            val tone = range.between(0.10, 0.35)
            range.tone(w.openAtMs + delay, 2_400.0, 80, tone, s.room)
            range.tone(w.closeAtMs + delay, 1_000.0, 120, tone, s.room)
        }
        val calm = SyntheticRange(2_000, seed * 1_000 + n + 500)
        calm.ambient(s.noise)
        if (s.humRms > 0) calm.hum(s.humRms)
        Recording(
            calm.recorded(s.micGain), range.recorded(s.micGain), shots, listOf(w), 5,
            dryFire = false,
            sensitivity = if (s.gun == Gun.RIMFIRE_22) SENS_22 else SENS_CF,
            cuesOn = s.cues,
        )
    }
}

private fun dry(name: String, seed: Int, noise: Double, level: ClosedFloatingPointRange<Double>, murmurs: Int, riseTo: Double = 1.0) =
    Scenario(name) {
        (0 until SERIES).asSequence().map { n ->
            // Five single-click repetitions in one stream, as in a dry-fire drill.
            val rep = 5_000
            val range = SyntheticRange(rep * 5, seed * 1_000 + n)
            range.ambient(noise) { ms -> 1 + (riseTo - 1) * ((ms - 6_000) / 2_000).coerceIn(0.0, 1.0) }
            val windows = (0 until 5).map { window(it * rep + OPEN_MS, 2_500, 1, it) }
            val shots = windows.map { it.openAtMs + range.between(700.0, 1_900.0) }
            for (t in shots) range.click(t, range.between(level.start, level.endInclusive), Room.LIVING_ROOM)
            repeat(murmurs) {
                range.murmur(range.between(0.0, rep * 5 - 800.0), range.between(120.0, 600.0), noise * range.between(1.0, 4.0))
            }
            val calm = SyntheticRange(2_000, seed * 1_000 + n + 500)
            calm.ambient(noise)
            Recording(calm.recorded(), range.recorded(), shots, windows, 5, dryFire = true, sensitivity = SENS_DRY)
        }
    }

/** Three series in one stream; the room gets [riseTo] times louder after the first. */
private fun risingNoise(name: String, seed: Int, riseTo: Double) = Scenario(name) {
    (0 until SERIES / 2).asSequence().map { n ->
        val seriesMs = 9_000
        val range = SyntheticRange(seriesMs * 3, seed * 1_000 + n)
        range.ambient(0.003) { ms -> 1 + (riseTo - 1) * ((ms - 8_500) / 700).coerceIn(0.0, 1.0) }
        val windows = (0 until 3).map { window(it * seriesMs + OPEN_MS, 6_000, 5, it) }
        val shots = windows.flatMap { w ->
            val ts = mutableListOf(w.openAtMs + range.between(900.0, 1_500.0))
            while (ts.size < 5) ts += ts.last() + range.between(850.0, 1_150.0)
            ts
        }
        for (t in shots) {
            val level = 1.4 * range.vary(2.5)
            range.shot(t, level, Gun.RIMFIRE_22, Room.DRY_INDOOR)
            range.impact(t, level * range.between(0.05, 0.20))
        }
        val calm = SyntheticRange(2_000, seed * 1_000 + n + 500)
        calm.ambient(0.003)
        Recording(calm.recorded(), range.recorded(), shots, windows, 15, dryFire = false, sensitivity = SENS_22)
    }
}

/** Fixed before tuning; add scenarios rather than changing these, or record the baseline again. */
internal val SCENARIOS: List<Scenario> = listOf(
    live("22_dry_indoor", 1, LiveSetup(Gun.RIMFIRE_22, Room.DRY_INDOOR, 1.4)),
    live("22_reverberant", 2, LiveSetup(Gun.RIMFIRE_22, Room.REVERBERANT, 1.4)),
    live("22_outdoor", 3, LiveSetup(Gun.RIMFIRE_22, Room.OUTDOOR, 1.0)),
    live("cf_dry_indoor", 4, LiveSetup(Gun.CENTRE_FIRE, Room.DRY_INDOOR, 4.0)),
    live("cf_reverberant", 5, LiveSetup(Gun.CENTRE_FIRE, Room.REVERBERANT, 4.0)),
    live("cf_outdoor", 6, LiveSetup(Gun.CENTRE_FIRE, Room.OUTDOOR, 3.0)),
    live("22_adjacent_lane", 7, LiveSetup(Gun.RIMFIRE_22, Room.DRY_INDOOR, 1.4, neighbourShots = 4)),
    live("cf_adjacent_lane", 8, LiveSetup(Gun.CENTRE_FIRE, Room.DRY_INDOOR, 4.0, neighbourShots = 4)),
    live("22_loud_impact", 9, LiveSetup(Gun.RIMFIRE_22, Room.DRY_INDOOR, 1.4, impact = 0.4..0.9)),
    live("22_clipped_mic", 10, LiveSetup(Gun.RIMFIRE_22, Room.DRY_INDOOR, 1.4, micGain = 8.0)),
    live("22_quiet_mic", 11, LiveSetup(Gun.RIMFIRE_22, Room.DRY_INDOOR, 1.4, micGain = 0.12)),
    live("22_mains_hum", 12, LiveSetup(Gun.RIMFIRE_22, Room.DRY_INDOOR, 1.4, humRms = 0.04)),
    live("22_cue_tones", 13, LiveSetup(Gun.RIMFIRE_22, Room.DRY_INDOOR, 1.4, cues = true)),
    live("22_late_under_tone", 14, LiveSetup(Gun.RIMFIRE_22, Room.DRY_INDOOR, 1.4, cues = true, lateShot = true)),
    risingNoise("22_noise_rises_x5", 15, 5.0),
    risingNoise("22_noise_rises_x25", 16, 25.0),
    dry("dry_quiet_room", 17, noise = 0.001, level = 0.03..0.10, murmurs = 0),
    dry("dry_noisy_room", 18, noise = 0.004, level = 0.05..0.15, murmurs = 12),
    dry("dry_noise_rises_x3", 19, noise = 0.001, level = 0.03..0.10, murmurs = 0, riseTo = 3.0),
)
