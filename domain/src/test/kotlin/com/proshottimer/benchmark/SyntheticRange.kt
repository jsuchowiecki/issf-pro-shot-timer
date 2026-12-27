package com.proshottimer.benchmark

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/** Everything here runs at the app's capture rate. */
internal const val RATE = 48_000

/** How the space around the firing point answers a loud, short sound. */
internal enum class Room(
    /** Time for the reverberation to fall by 60 dB. */
    val rt60s: Double,
    /** Reverberation level right after the sound, relative to its peak. */
    val tail: Double,
    /** Separate echoes: delay in ms to level relative to the direct sound. */
    val echoes: List<Pair<Double, Double>>,
) {
    DRY_INDOOR(0.35, 0.12, listOf(9.0 to 0.25)),
    REVERBERANT(1.4, 0.30, listOf(11.0 to 0.45, 23.0 to 0.35, 41.0 to 0.25)),
    OUTDOOR(0.25, 0.03, listOf(38.0 to 0.06, 92.0 to 0.08)),
    LIVING_ROOM(0.45, 0.10, listOf(6.0 to 0.30)),
}

internal enum class Gun(val pulseMs: Double, val decayMs: Double) {
    RIMFIRE_22(0.30, 3.0),
    CENTRE_FIRE(0.80, 7.0),
}

/**
 * Builds labelled range audio. This is a model, not a recording: the levels and
 * decay times are plausible values for a phone on the shooting bench, chosen
 * before any detector was tuned against them. It is good for comparing two
 * detectors on equal terms and for finding failure modes. It does not predict
 * accuracy on a real range.
 */
internal class SyntheticRange(durationMs: Int, seed: Int) {
    val samples = FloatArray(RATE / 1000 * durationMs)
    private val rng = Random(seed)

    private fun gauss(): Double {
        // Sum of uniforms: close enough to normal and much faster than Box-Muller.
        var s = 0.0
        repeat(4) { s += rng.nextDouble() }
        return (s - 2.0) * 1.732
    }

    private fun add(at: Int, v: Double) {
        if (at in samples.indices) samples[at] += v.toFloat()
    }

    /** Broadband noise with RMS [rms]; [gain] scales it over time. */
    fun ambient(rms: Double, gain: (ms: Double) -> Double = { 1.0 }) {
        var low = 0.0
        for (i in samples.indices) {
            val white = gauss()
            low = 0.97 * low + 0.03 * white // some extra low end, as in any real room
            samples[i] += (rms * gain(i * 1000.0 / RATE) * (0.8 * white + 4.0 * low)).toFloat()
        }
    }

    /** Mains hum and ventilation rumble. */
    fun hum(rms: Double) {
        for (i in samples.indices) {
            val t = 2 * PI * 50.0 * i / RATE
            samples[i] += (rms * 1.3 * (sin(t) + 0.3 * sin(2 * t) + 0.1 * sin(3 * t))).toFloat()
        }
    }

    /** One muzzle blast with its room response; [level] is the peak before the microphone clips. */
    fun shot(atMs: Double, level: Double, gun: Gun, room: Room) {
        blast(atMs, level, gun)
        for ((delay, rel) in room.echoes) blast(atMs + delay, level * rel * vary(1.5), gun)
        tail(atMs + 2.0, level * room.tail, room.rt60s)
    }

    /** The bullet striking the backstop 25 m away, heard back at the line. */
    fun impact(shotAtMs: Double, level: Double) {
        decayingNoise(shotAtMs + 149.0 + rng.nextDouble(-4.0, 6.0), level, 6.0)
    }

    private fun blast(atMs: Double, level: Double, gun: Gun) {
        val start = (atMs * RATE / 1000).toInt()
        val pulse = gun.pulseMs * RATE / 1000
        // Friedlander wave: the standard model of a blast overpressure pulse.
        for (i in 0 until (pulse * 6).toInt()) {
            val x = i / pulse
            add(start + i, level * (1 - x) * exp(-x))
        }
        decayingNoise(atMs, level * 0.6, gun.decayMs)
    }

    private fun decayingNoise(atMs: Double, level: Double, tauMs: Double) {
        val start = (atMs * RATE / 1000).toInt()
        val tau = tauMs * RATE / 1000
        for (i in 0 until (tau * 7).toInt()) add(start + i, level * gauss() * 0.5 * exp(-i / tau))
    }

    private fun tail(atMs: Double, level: Double, rt60s: Double) {
        val start = (atMs * RATE / 1000).toInt()
        val k = ln(1000.0) / (rt60s * RATE)
        var env = level * 0.5
        val step = exp(-k)
        for (i in 0 until (rt60s * RATE).toInt()) {
            add(start + i, env * gauss())
            env *= step
        }
    }

    /** Striker falling on a snap cap: a short metallic ring with a smaller bounce after it. */
    fun click(atMs: Double, level: Double, room: Room) {
        fun ring(at: Double, a: Double) {
            val start = (at * RATE / 1000).toInt()
            val f1 = 2 * PI * 3_400 / RATE
            val f2 = 2 * PI * 5_900 / RATE
            for (i in 0 until RATE / 50) {
                add(start + i, a * exp(-i / (0.0025 * RATE)) * (0.6 * sin(f1 * i) + 0.4 * sin(f2 * i)))
            }
        }
        ring(atMs, level)
        ring(atMs + rng.nextDouble(12.0, 35.0), level * 0.3)
        tail(atMs, level * room.tail, room.rt60s)
    }

    /** Talking or shuffling: noise that swells over tens of ms instead of starting at once. */
    fun murmur(atMs: Double, lengthMs: Double, level: Double) {
        val start = (atMs * RATE / 1000).toInt()
        val n = (lengthMs * RATE / 1000).toInt()
        var low = 0.0
        for (i in 0 until n) {
            low = 0.85 * low + 0.15 * gauss()
            add(start + i, level * 2.0 * low * sin(PI * i / n).pow(2))
        }
    }

    /** The app's own cue tone as its microphone hears it. */
    fun tone(atMs: Double, freqHz: Double, lengthMs: Int, level: Double, room: Room) {
        val start = (atMs * RATE / 1000).toInt()
        val n = lengthMs * RATE / 1000
        val fade = RATE / 500
        for (i in 0 until n) {
            val env = minOf(1.0, i.toDouble() / fade, (n - i).toDouble() / fade)
            add(start + i, level * env * sin(2 * PI * freqHz * i / RATE))
        }
        tail(atMs + lengthMs, level * room.tail, room.rt60s)
    }

    /**
     * The start tone, shaped as CueTones.OPEN in the app: 60 ms at 2.1 kHz, 100 ms at 3.15 kHz, nearly square.
     * [firstNote] is the level of the first note next to the second: small speakers favour some pitches.
     */
    fun startTone(atMs: Double, level: Double, room: Room, firstNote: Double = 1.0) {
        val start = (atMs * RATE / 1000).toInt()
        val change = RATE * 60 / 1000
        val n = RATE * 160 / 1000
        val fade = RATE / 500
        var phase = 0.0
        for (i in 0 until n) {
            val env = minOf(1.0, i.toDouble() / fade, (n - i).toDouble() / fade)
            add(start + i, level * (if (i < change) firstNote else 1.0) * env * tanh(3 * sin(phase)) / tanh(3.0))
            phase += 2 * PI * (if (i < change) 2_100.0 else 3_150.0) / RATE
        }
        tail(atMs + 160, level * room.tail, room.rt60s)
    }

    /** What the microphone delivers: gain, then a hard limit at full scale. */
    fun recorded(gain: Double = 1.0): FloatArray =
        FloatArray(samples.size) { (samples[it] * gain).coerceIn(-1.0, 1.0).toFloat() }

    /** A random factor of up to +/- [db]. */
    fun vary(db: Double): Double = 10.0.pow(rng.nextDouble(-db, db) / 20.0)
    fun between(a: Double, b: Double): Double = rng.nextDouble(a, b)
}
