package com.proshottimer.benchmark

import com.proshottimer.domain.detection.CaliberPreset
import com.proshottimer.domain.detection.Calibration
import com.proshottimer.domain.detection.DetectorConfig
import com.proshottimer.domain.detection.OnsetDetector
import com.proshottimer.domain.detection.ShotSelector
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import javax.sound.sampled.AudioSystem
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Detection on real handgun recordings, kept apart from the synthetic benchmark.
 *
 * Uses "Gunshot Audio Forensics / edge-collected gunshot audio" (Zenodo record 7004819,
 * CC BY 4.0), which is too big to keep here. Unzip it with its two CSV files and run
 *
 *     ./gradlew :domain:test --tests '*RealRecordingsTest*' -Dbenchmark.recordings=/path/to/folder
 *
 * What the numbers can't tell: the range was outdoors, there is no .22 LR, and not every
 * audible shot is labelled, so extra detections aren't necessarily wrong. The clips are
 * seconds long, so the quietest fifth of a second stands in for the ambient calibration.
 */
@EnabledIfSystemProperty(named = "benchmark.recordings", matches = ".+")
class RealRecordingsTest {

    private class Clip(val phone: Boolean, val audio: FloatArray, val rate: Int, val shotsMs: List<Double>)

    private class Tally(val name: String) {
        var shots = 0
        var heard = 0
        var counted = 0
        var extra = 0
        val errors = mutableListOf<Double>()

        override fun toString(): String {
            errors.sort()
            return String.format(
                Locale.ROOT, "%-14s %5d %7.3f %7.3f %6d %9.1f %7.1f",
                name, shots, counted.toDouble() / shots, heard.toDouble() / shots, extra,
                errors[errors.size / 2], errors[(errors.size * 95) / 100],
            )
        }
    }

    @Test
    fun `handgun shots are heard on time`() {
        val phones = Tally("phones")
        val others = Tally("other_devices")
        for (clip in clips(File(System.getProperty("benchmark.recordings")))) {
            // Shots closer together than the refractory period don't happen in ISSF events.
            if (clip.shotsMs.isEmpty() || clip.shotsMs.zipWithNext().any { (a, b) -> b - a < MIN_SPLIT_MS }) continue
            val tally = if (clip.phone) phones else others
            val ambient = quietest(clip)
            val config = DetectorConfig.liveFire(
                clip.rate, CaliberPreset.CENTRE_FIRE.defaultSensitivity, Calibration.noiseFloor(ambient, clip.rate),
            )
            val leadMs = ambient.size * 1000.0 / clip.rate
            val found = ShotSelector.select(
                OnsetDetector(config).process(ambient + clip.audio), emptyList(), config.refractoryMs, clip.shotsMs.size,
            ).filter { it.timeMs > leadMs + EDGE_MS }.toMutableList()
            tally.shots += clip.shotsMs.size
            for (t in clip.shotsMs) {
                val best = found.minByOrNull { abs(it.timeMs - leadMs - t) } ?: continue
                val error = abs(best.timeMs - leadMs - t)
                if (error > MATCH_MS) continue
                found -= best
                tally.heard++
                if (!best.isUncertain) tally.counted++
                tally.errors += error
            }
            tally.extra += found.count { !it.isUncertain }
        }
        val report = "group          shots  recall   heard  extra median_ms  p95_ms\n$phones\n$others\n"
        File("build/reports").mkdirs()
        File("build/reports/real-recordings.txt").writeText(report)

        assertTrue(phones.heard >= 0.93 * phones.shots, report)
        assertTrue(phones.errors[phones.errors.size / 2] <= 20.0, report)
    }

    private fun clips(root: File): Sequence<Clip> {
        val wavs = root.walk().filter { it.extension == "wav" }.associateBy { it.nameWithoutExtension }
        val rows = File(root, "gunshot-audio-all-metadata.csv").readText().trim().split(ROW_END)
        val header = rows.first().split(",").map { it.trim() }
        fun column(name: String) = header.indexOf(name).also { check(it >= 0) { "No column $name in $header" } }
        val name = column("filename")
        val caliber = column("caliber")
        val device = column("device_name")
        val times = column("gunshot_location_in_seconds")
        return rows.drop(1).asSequence().map { it.split(",") }
            .filter { it[caliber].trim() in HANDGUNS && "chan" !in it[name] }
            .mapNotNull { row ->
                val (audio, rate) = read(wavs[row[name]] ?: return@mapNotNull null)
                val lengthMs = audio.size * 1000.0 / rate
                if (lengthMs < 2 * QUIET_MS) return@mapNotNull null
                val shots = NUMBER.findAll(row[times]).map { it.value.toDouble() * 1000 }
                    .filter { it > EDGE_MS && it < lengthMs - EDGE_MS }.toList()
                Clip(row[device].startsWith("Galaxy"), audio, rate, shots)
            }
    }

    private fun read(file: File): Pair<FloatArray, Int> = AudioSystem.getAudioInputStream(file).use { stream ->
        val format = stream.format
        check(format.sampleSizeInBits == 32 && !format.isBigEndian) { "$file is $format" }
        val samples = ByteBuffer.wrap(stream.readAllBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val channels = format.channels
        FloatArray(samples.remaining() / channels) { samples.get(it * channels) } to format.sampleRate.toInt()
    }

    /** Two seconds of the clip's quietest moment, played back and forth so that it has no seams. */
    private fun quietest(clip: Clip): FloatArray {
        val n = clip.rate * QUIET_MS / 1000
        val start = (0..clip.audio.size - n step n / 4).minBy { from ->
            var sum = 0.0
            for (i in from until from + n) sum += clip.audio[i] * clip.audio[i]
            sqrt(sum)
        }
        return FloatArray(clip.rate * 2) {
            val offset = it % n
            clip.audio[start + if (it / n % 2 == 0) offset else n - 1 - offset]
        }
    }

    private companion object {
        val HANDGUNS = setOf("9mm", ".38 cal")
        val NUMBER = Regex("""\d+\.?\d*(e-?\d+)?""")

        /** Long lists of shot times are wrapped inside their brackets. */
        val ROW_END = Regex("""\r?\n(?![^\[]*])""")
        const val MATCH_MS = 60.0
        const val MIN_SPLIT_MS = 350.0
        const val EDGE_MS = 60.0
        const val QUIET_MS = 200
    }
}
