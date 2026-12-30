package com.proshottimer.domain

import com.proshottimer.domain.detection.Calibration
import com.proshottimer.domain.detection.DetectorConfig
import com.proshottimer.domain.detection.OnsetDetector
import com.proshottimer.domain.detection.Sensitivity
import com.proshottimer.domain.detection.ShotSelector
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

    private fun calibratedFloor(noiseAmplitude: Float = 0.01f): Float =
        Calibration.noiseFloor(waveform(1_000, emptyList(), 0f, noiseAmplitude = noiseAmplitude, seed = 11), rate)

    /** Detection as the app runs it with cues off: every sound, then the ones that count as shots. */
    private class Detector(private val config: DetectorConfig) {
        private val onsets = OnsetDetector(config)
        fun shots(samples: FloatArray): List<Long> = ShotSelector
            .select(onsets.process(samples), emptyList(), config.refractoryMs, expectedShots = 5)
            .map { it.timeMs }
        fun reset() = onsets.reset()
    }

    @Test
    fun `detects shots at the right times`() {
        val floor = calibratedFloor()
        val detector = Detector(DetectorConfig.liveFire(rate, sensitivity = 0.5f, noiseFloorRms = floor))
        val onsets = detector.shots(waveform(3_000, burstsAtMs = listOf(500, 1_500, 2_400), burstAmplitude = 0.5f))

        assertEquals(3, onsets.size, "Expected 3 shots, got $onsets")
        listOf(500L, 1_500L, 2_400L).zip(onsets).forEach { (expected, actual) ->
            assertTrue(abs(actual - expected) <= 15, "Onset $actual too far from $expected")
        }
    }

    @Test
    fun `refractory period suppresses the echo but not the next shot`() {
        val floor = calibratedFloor()
        val detector = Detector(DetectorConfig.liveFire(rate, 0.5f, floor))
        // Shot at 500 ms, reverb echo at 600 ms (inside refractory), next real shot at 1_000 ms.
        val onsets = detector.shots(waveform(2_000, listOf(500, 600, 1_000), burstAmplitude = 0.5f))

        assertEquals(2, onsets.size, "Echo must not double-count: $onsets")
        assertTrue(abs(onsets[0] - 500) <= 15)
        assertTrue(abs(onsets[1] - 1_000) <= 15)
    }

    /**
     * Muzzle blast at 500 ms and the quieter target impact heard back [impactAfterMs] later.
     * The impact is above the detection threshold at sensitivity 0.5, so the detector
     * reports it and only the refractory period can keep it from counting as a shot.
     */
    private fun shotWithImpact(impactAfterMs: Int): FloatArray {
        val wave = waveform(2_000, burstsAtMs = listOf(500), burstAmplitude = 0.5f)
        val impact = waveform(2_000, burstsAtMs = listOf(500 + impactAfterMs), burstAmplitude = 0.3f, noiseAmplitude = 0f)
        for (i in wave.indices) wave[i] += impact[i]
        return wave
    }

    /**
     * Regression test for the range bug observed 2026-07: on a 25 m range the
     * bullet hitting the target is heard back at the line 145-166 ms after the
     * shot, depending on the ammunition (see DetectorConfig.LIVE_FIRE_REFRACTORY_MS).
     * Both ends of that range must count as one shot.
     */
    @Test
    fun `target-impact report after the shot does not double-count`() {
        val floor = calibratedFloor()
        for (impactAfterMs in listOf(149, 166)) {
            val detector = Detector(DetectorConfig.liveFire(rate, sensitivity = 0.5f, noiseFloorRms = floor))

            val onsets = detector.shots(shotWithImpact(impactAfterMs))

            assertEquals(1, onsets.size, "Shot + impact $impactAfterMs ms later must count once, got $onsets")
            assertTrue(abs(onsets[0] - 500) <= 15)
        }
    }

    /**
     * The same sound with the original 150 ms refractory is counted twice. This
     * keeps the test above honest: the impact is loud enough to be detected, so
     * only the refractory period suppresses it.
     */
    @Test
    fun `the original 150ms refractory counts the centre-fire impact as a second shot`() {
        val floor = calibratedFloor()
        val old = DetectorConfig.liveFire(rate, sensitivity = 0.5f, noiseFloorRms = floor).copy(refractoryMs = 150)

        val onsets = Detector(old).shots(shotWithImpact(impactAfterMs = 166))

        assertEquals(2, onsets.size, "Expected the impact to escape a 150 ms refractory, got $onsets")
    }

    @Test
    fun `genuine RFPM-pace shots 800ms apart are all detected`() {
        // The tightest real ISSF split (RFPM 4 s: 5 shots in 4 s) must survive the
        // 300 ms refractory with room to spare.
        val floor = calibratedFloor()
        val detector = Detector(DetectorConfig.liveFire(rate, 0.5f, floor))
        val fireTimes = listOf(500, 1_300, 2_100, 2_900, 3_700)
        val onsets = detector.shots(waveform(4_500, fireTimes, burstAmplitude = 0.5f))

        assertEquals(5, onsets.size, "All five shots must register, got $onsets")
        fireTimes.map { it.toLong() }.zip(onsets).forEach { (expected, actual) ->
            assertTrue(abs(actual - expected) <= 15, "Onset $actual too far from $expected")
        }
    }

    @Test
    fun `higher sensitivity lowers the threshold monotonically in both ranges`() {
        val floor = 0.003f // low enough that no setting reaches MAX_THRESHOLD_RMS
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

        val live = Detector(DetectorConfig.liveFire(rate, sensitivity = 0.5f, noiseFloorRms = floor))
        assertEquals(0, live.shots(click.copyOf()).size, "Live-fire range should ignore a striker click")

        val dry = Detector(DetectorConfig.dryFire(rate, sensitivity = 0.8f, noiseFloorRms = floor))
        val onsets = dry.shots(click.copyOf())
        assertEquals(1, onsets.size, "Dry-fire range must hear the click: $onsets")
        assertTrue(abs(onsets[0] - 700) <= 15)
    }

    @Test
    fun `changing the sensitivity slider changes what the detector reports`() {
        val floor = calibratedFloor()
        val medium = waveform(1_500, listOf(600), burstAmplitude = 0.08f)

        val insensitive = Detector(DetectorConfig.liveFire(rate, sensitivity = 0.0f, noiseFloorRms = floor))
        val sensitive = Detector(DetectorConfig.liveFire(rate, sensitivity = 1.0f, noiseFloorRms = floor))
        assertEquals(0, insensitive.shots(medium.copyOf()).size)
        assertEquals(1, sensitive.shots(medium.copyOf()).size)
    }

    @Test
    fun `reset clears detector state between series`() {
        val floor = calibratedFloor()
        val detector = Detector(DetectorConfig.liveFire(rate, 0.5f, floor))
        assertEquals(1, detector.shots(waveform(1_000, listOf(500), 0.5f)).size)
        detector.reset()
        // Same waveform again: without reset the refractory/stream clock would misalign.
        assertEquals(1, detector.shots(waveform(1_000, listOf(500), 0.5f)).size)
    }

    @Test
    fun `shots are still heard after the room becomes much louder`() {
        // Given: calibration in a quiet room, and noise 25 times louder from 2 s on
        val floor = calibratedFloor(noiseAmplitude = 0.004f)
        val quiet = waveform(12_000, listOf(1_000, 6_000, 7_000, 8_000), burstAmplitude = 0.9f, noiseAmplitude = 0.004f)
        val loud = waveform(12_000, emptyList(), 0f, noiseAmplitude = 0.1f, seed = 3)
        for (i in rate * 2 until quiet.size) quiet[i] += loud[i]

        // When: the stream runs through one detector
        val shots = Detector(DetectorConfig.liveFire(rate, 0.55f, floor)).shots(quiet)

        // Then: the shots in the loud part are all there, and only they
        assertEquals(4, shots.filter { it !in 1_900..2_100 }.size, "Got $shots")
    }

    @Test
    fun `calibration ignores mains hum that the detector filters out`() {
        val calm = waveform(2_000, emptyList(), 0f, noiseAmplitude = 0.005f)
        val humming = FloatArray(calm.size) { calm[it] + 0.05f * sin(2.0 * PI * 50.0 * it / rate).toFloat() }
        val ratio = Calibration.noiseFloor(humming, rate) / Calibration.noiseFloor(calm, rate)
        assertTrue(ratio < 4, "Hum raised the floor $ratio times")
    }

    @Test
    fun `the threshold never asks for more than a clipped shot delivers`() {
        for (dry in listOf(false, true)) {
            assertTrue(Sensitivity.threshold(0f, 0.3f, dry) <= Sensitivity.MAX_THRESHOLD_RMS)
        }
    }

    @Test
    fun `chunk size does not change the result`() {
        val floor = calibratedFloor()
        val wave = waveform(3_000, listOf(500, 1_500, 2_400), burstAmplitude = 0.5f)
        val config = DetectorConfig.liveFire(rate, 0.5f, floor)
        val whole = OnsetDetector(config).process(wave)
        val pieces = OnsetDetector(config).let { d -> wave.asList().chunked(337).flatMap { d.process(it.toFloatArray()) } }
        assertEquals(whole, pieces)
    }

    @Test
    fun `silence and an empty chunk produce nothing`() {
        val detector = OnsetDetector(DetectorConfig.dryFire(rate, 1f, 0f))
        assertTrue(detector.process(FloatArray(0)).isEmpty())
        assertTrue(detector.process(FloatArray(rate * 5)).isEmpty())
    }
}
