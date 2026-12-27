package com.proshottimer.audio

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.tanh

/** A cue tone, synthesized once and ready to play: mono samples at [CueTones.SAMPLE_RATE_HZ]. */
class Tone(val samples: FloatArray) {
    val durationMs: Int get() = samples.size * 1000 / CueTones.SAMPLE_RATE_HZ
}

/**
 * The app's own tones. They must be told apart without looking: the start of
 * the shooting time jumps up in pitch and has a hard, buzzer-like edge, the end
 * is one low, plain note, and the get-ready tone is short and quiet.
 */
object CueTones {
    const val SAMPLE_RATE_HZ = 48_000

    /**
     * The tone samples already reach full scale, so more loudness has to come
     * from a fuller waveform, a longer tone, and a pitch (about 3 kHz) where the
     * ear and small phone speakers are at their best.
     *
     * Its length is a compromise: a shot cannot be told from a tone that is
     * still sounding, so CueToneBlanking.OPEN_BLANK_MS has to grow with it and
     * must stay well below the fastest first shot (about 400 ms).
     */
    val OPEN = Tone(synthesize(listOf(Note(2_100f, 60), Note(3_150f, 100)), amplitude = 0.95f, drive = 3f))

    /**
     * Deliberately short: the close tone overlaps the start of the OT window,
     * and every millisecond of tone is a millisecond of shot detection blanked
     * out (see CueToneBlanking.CLOSE_BLANK_MS).
     */
    val CLOSE = Tone(synthesize(listOf(Note(1_000f, 120)), amplitude = 0.95f))

    val PREP = Tone(synthesize(listOf(Note(1_600f, 60)), amplitude = 0.57f))

    private class Note(val freqHz: Float, val durationMs: Int)

    /**
     * Notes follow each other without a gap or a click, with a 2 ms fade at both
     * ends of the tone. A [drive] above 0 pushes the sine towards a square wave:
     * the same peak, but more sound.
     */
    private fun synthesize(notes: List<Note>, amplitude: Float, drive: Float = 0f): FloatArray {
        val out = FloatArray(notes.sumOf { it.durationMs } * SAMPLE_RATE_HZ / 1000)
        val fade = SAMPLE_RATE_HZ * 2 / 1000
        var phase = 0.0
        var i = 0
        for (note in notes) {
            repeat(note.durationMs * SAMPLE_RATE_HZ / 1000) {
                val wave = if (drive > 0) tanh(drive * sin(phase)) / tanh(drive.toDouble()) else sin(phase)
                val envelope = minOf(1f, i.toFloat() / fade, (out.size - i).toFloat() / fade)
                out[i++] = (amplitude * envelope * wave).toFloat()
                phase += 2 * PI * note.freqHz / SAMPLE_RATE_HZ
            }
        }
        return out
    }
}
