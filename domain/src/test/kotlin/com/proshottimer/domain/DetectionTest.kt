package com.proshottimer.domain

import com.proshottimer.domain.detection.Calibration
import com.proshottimer.domain.detection.DetectorConfig
import com.proshottimer.domain.detection.OnsetDetector
import com.proshottimer.domain.detection.Sensitivity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * Detector tests on synthetic waveforms: deterministic noise beds with sharp
 * high-frequency bursts standing in for muzzle blasts / striker clicks.
 */
class DetectionTest {

    private val rate = 48_000

    /** Uniform noise bed with 2 kHz bursts inserted at the given ms offsets. */
    private fun waveform(
        durationMs: Int,
        burstsAtMs: List<Int>,
        burstAmplitude: Float,
        burstMs: Int = 20,
        noiseAmplitude: Float = 0.01f,
        seed: Int = 7,
    ): FloatArray {
        val rng = Random(seed)
        val n = rate * durationMs / 1000
        val out = FloatArray(n) { noiseAmplitude * (rng.nextFloat() * 2f - 1f) }
        for (at in burstsAtMs) {
            val start = rate * at / 1000
            val len = rate * burstMs / 1000
            for (i in 0 until len) {
                if (start + i < n) out[start + i] += burstAmplitude * sin(2.0 * PI * 2000.0 * i / rate).toFloat()
            }
        }
        return out
    }

    private fun calibratedFloor(noiseAmplitude: Float = 0.01f): Float {
        // Ambient-only sample -> per-5ms-frame RMS -> calibration.
        val ambient = waveform(1_000, emptyList(), 0f, noiseAmplitude = noiseAmplitude, seed = 11)
        val frame = rate * 5 / 1000
        val frames = (0 until ambient.size / frame).map { f ->
            var sum = 0.0
            for (i in 0 until frame) sum += ambient[f * frame + i] * ambient[f * frame + i]
            kotlin.math.sqrt(sum / frame).toFloat()
        }
        return Calibration.noiseFloor(frames)
    }

    @Test
    fun `detects shots at the right times`() {
        val floor = calibratedFloor()
        val detector = OnsetDetector(DetectorConfig.liveFire(rate, sensitivity = 0.5f, noiseFloorRms = floor))
        val onsets = detector.process(waveform(3_000, burstsAtMs = listOf(500, 1_500, 2_400), burstAmplitude = 0.5f))

        assertEquals(3, onsets.size, "Expected 3 shots, got $onsets")
        listOf(500L, 1_500L, 2_400L).zip(onsets).forEach { (expected, actual) ->
            assertTrue(abs(actual - expected) <= 15, "Onset $actual too far from $expected")
        }
    }

    @Test
    fun `refractory period suppresses the echo but not the next shot`() {
        val floor = calibratedFloor()
        val detector = OnsetDetector(DetectorConfig.liveFire(rate, 0.5f, floor)) // 150 ms refractory
        // Shot at 500 ms, reverb echo at 600 ms (inside refractory), next real shot at 1_000 ms.
        val onsets = detector.process(waveform(2_000, listOf(500, 600, 1_000), burstAmplitude = 0.5f))

        assertEquals(2, onsets.size, "Echo must not double-count: $onsets")
        assertTrue(abs(onsets[0] - 500) <= 15)
        assertTrue(abs(onsets[1] - 1_000) <= 15)
    }

    /**
     * Regression test for the range bug observed 2026-07: on a 25 m range the
     * bullet hitting the target is heard back at the line ~149 ms after the shot
     * (flight ~76 ms + sound back ~73 ms for .22 LR). With the old 150 ms
     * refractory that impact report escaped suppression and almost every shot
     * was registered twice. See DetectorConfig.LIVE_FIRE_REFRACTORY_MS.
     */
    @Test
    fun `target-impact report 149ms after the shot does not double-count`() {
        val floor = calibratedFloor()
        val detector = OnsetDetector(DetectorConfig.liveFire(rate, sensitivity = 0.5f, noiseFloorRms = floor))
        // Muzzle blast at 500 ms; impact heard back at 649 ms, quieter than the blast.
        val wave = waveform(2_000, burstsAtMs = listOf(500), burstAmplitude = 0.5f)
        val impact = waveform(2_000, burstsAtMs = listOf(649), burstAmplitude = 0.15f, noiseAmplitude = 0f)
        for (i in wave.indices) wave[i] += impact[i]

        val onsets = detector.process(wave)
        assertEquals(1, onsets.size, "Shot + 25 m target impact must count once, got $onsets")
        assertTrue(abs(onsets[0] - 500) <= 15)
    }

    @Test
    fun `genuine RFPM-pace shots 800ms apart are all detected`() {
        // The tightest real ISSF split (RFPM 4 s: 5 shots in 4 s) must survive the
        // 300 ms refractory with room to spare.
        val floor = calibratedFloor()
        val detector = OnsetDetector(DetectorConfig.liveFire(rate, 0.5f, floor))
        val fireTimes = listOf(500, 1_300, 2_100, 2_900, 3_700)
        val onsets = detector.process(waveform(4_500, fireTimes, burstAmplitude = 0.5f))

        assertEquals(5, onsets.size, "All five shots must register, got $onsets")
        fireTimes.map { it.toLong() }.zip(onsets).forEach { (expected, actual) ->
            assertTrue(abs(actual - expected) <= 15, "Onset $actual too far from $expected")
        }
    }

    @Test
    fun `higher sensitivity lowers the threshold monotonically in both ranges`() {
        val floor = 0.01f
        for (dry in listOf(false, true)) {
            var prev = Float.MAX_VALUE
            for (s in listOf(0.0f, 0.2f, 0.4f, 0.6f, 0.8f, 1.0f)) {
                val t = Sensitivity.threshold(s, floor, dry)
                assertTrue(t < prev, "Threshold must strictly decrease as sensitivity rises (dry=$dry)")
                prev = t
            }
        }
    }

    @Test
    fun `calibration in a louder room raises the working threshold`() {
        val quiet = calibratedFloor(noiseAmplitude = 0.005f)
        val loud = calibratedFloor(noiseAmplitude = 0.05f)
        assertTrue(loud > quiet)
        assertTrue(
            Sensitivity.threshold(0.5f, loud, dryFire = false) > Sensitivity.threshold(0.5f, quiet, dryFire = false),
        )
    }

    @Test
    fun `a faint dry-fire click is heard by the dry preset and missed by the live preset`() {
        val floor = calibratedFloor()
        val click = waveform(1_500, listOf(700), burstAmplitude = 0.04f, burstMs = 8)

        val live = OnsetDetector(DetectorConfig.liveFire(rate, sensitivity = 0.5f, noiseFloorRms = floor))
        assertEquals(0, live.process(click.copyOf()).size, "Live-fire range should ignore a striker click")

        val dry = OnsetDetector(DetectorConfig.dryFire(rate, sensitivity = 0.8f, noiseFloorRms = floor))
        val onsets = dry.process(click.copyOf())
        assertEquals(1, onsets.size, "Dry-fire range must hear the click: $onsets")
        assertTrue(abs(onsets[0] - 700) <= 15)
    }

    @Test
    fun `changing the sensitivity slider changes what the detector reports`() {
        val floor = calibratedFloor()
        val medium = waveform(1_500, listOf(600), burstAmplitude = 0.08f)

        val insensitive = OnsetDetector(DetectorConfig.liveFire(rate, sensitivity = 0.0f, noiseFloorRms = floor))
        val sensitive = OnsetDetector(DetectorConfig.liveFire(rate, sensitivity = 1.0f, noiseFloorRms = floor))
        assertEquals(0, insensitive.process(medium.copyOf()).size)
        assertEquals(1, sensitive.process(medium.copyOf()).size)
    }

    @Test
    fun `reset clears detector state between series`() {
        val floor = calibratedFloor()
        val detector = OnsetDetector(DetectorConfig.liveFire(rate, 0.5f, floor))
        assertEquals(1, detector.process(waveform(1_000, listOf(500), 0.5f)).size)
        detector.reset()
        // Same waveform again: without reset the refractory/stream clock would misalign.
        assertEquals(1, detector.process(waveform(1_000, listOf(500), 0.5f)).size)
    }
}
