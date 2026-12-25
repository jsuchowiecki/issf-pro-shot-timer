package com.proshottimer.benchmark

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Detection quality on labelled audio, per scenario. Compares the current
 * detector with the numbers recorded for the detector it replaced, so a change
 * that helps one range and hurts another cannot pass unnoticed.
 *
 *   ./gradlew :domain:test --tests '*DetectionBenchmarkTest*'
 *
 * writes domain/build/reports/detection-benchmark.txt. Add
 * -Dbenchmark.record=true to replace the recorded baseline.
 */
class DetectionBenchmarkTest {

    @Test
    fun `no scenario is worse than the recorded baseline`() {
        val results = SCENARIOS.map(::score)
        File("build/reports").mkdirs()
        File("build/reports/detection-benchmark.txt").writeText(results.joinToString("\n", HEADER + "\n", "\n") { it.toRow() })

        if (System.getProperty("benchmark.record") == "true") {
            File(BASELINE_SOURCE).apply { parentFile.mkdirs() }
                .writeText(results.joinToString("\n", HEADER + "\n", "\n") { it.toRow() })
            return
        }

        val baseline = checkNotNull(javaClass.getResource("/benchmark/baseline.txt")) { "No recorded baseline" }
            .readText().lines().drop(1).filter { it.isNotBlank() }.map(Score::fromRow).associateBy { it.scenario }
        val worse = results.mapNotNull { now ->
            val before = baseline.getValue(now.scenario)
            val reasons = listOfNotNull(
                "recall ${before.recall} -> ${now.recall}".takeIf { now.recall < before.recall - ROUNDING },
                "precision ${before.precision} -> ${now.precision}".takeIf { now.precision < before.precision - ROUNDING },
            )
            if (reasons.isEmpty()) null else "${now.scenario}: ${reasons.joinToString()}"
        }
        assertTrue(worse.isEmpty(), "Worse than the baseline:\n" + worse.joinToString("\n"))
    }

    private fun score(s: Scenario): Score {
        var own = 0
        var hits = 0
        var all = 0
        var counted = 0
        var countedHits = 0
        val errors = mutableListOf<Double>()
        for (r in s.recordings()) {
            val free = DetectorUnderTest.detect(r).toMutableList()
            own += r.ownShotsMs.size
            all += free.size
            counted += free.count { !it.uncertain }
            for (t in r.ownShotsMs) {
                val best = free.minByOrNull { abs(it.timeMs - t) } ?: continue
                val error = abs(best.timeMs - t)
                if (error > MATCH_MS) continue
                free -= best
                hits++
                if (!best.uncertain) countedHits++
                errors += error
            }
        }
        errors.sort()
        return Score(
            s.name, own,
            asked = all - counted,
            recall = ratio(countedHits, own),
            precision = ratio(countedHits, counted),
            heard = ratio(hits, own),
            medianMs = percentile(errors, 0.5),
            p95Ms = percentile(errors, 0.95),
        )
    }

    private fun ratio(a: Int, b: Int) = if (b == 0) 0.0 else a.toDouble() / b
    private fun percentile(sorted: List<Double>, p: Double) =
        if (sorted.isEmpty()) Double.NaN else sorted[(ceil(sorted.size * p).toInt() - 1).coerceAtLeast(0)]

    private data class Score(
        val scenario: String,
        val shots: Int,
        /** Uncertain sounds the review would ask about. They count neither for nor against. */
        val asked: Int,
        val recall: Double,
        val precision: Double,
        /** Recall if the shooter answers every question correctly. */
        val heard: Double,
        val medianMs: Double,
        val p95Ms: Double,
    ) {
        fun toRow(): String = String.format(
            Locale.ROOT, "%-22s %6d %7.3f %9.3f %7.3f %6d %9.1f %7.1f",
            scenario, shots, recall, precision, heard, asked, medianMs, p95Ms,
        )

        companion object {
            fun fromRow(row: String): Score {
                val c = row.trim().split(Regex("\\s+"))
                return Score(
                    c[0], c[1].toInt(), recall = c[2].toDouble(), precision = c[3].toDouble(),
                    heard = c[4].toDouble(), asked = c[5].toInt(),
                    medianMs = c[6].toDouble(), p95Ms = c[7].toDouble(),
                )
            }
        }
    }

    private companion object {
        /** A detection further than this from a shot is a different sound. */
        const val MATCH_MS = 100.0

        /** The baseline file keeps three decimals. */
        const val ROUNDING = 0.0006
        const val BASELINE_SOURCE = "src/test/resources/benchmark/baseline.txt"
        val HEADER = String.format(
            Locale.ROOT, "%-22s %6s %7s %9s %7s %6s %9s %7s",
            "scenario", "shots", "recall", "precision", "heard", "asked", "median_ms", "p95_ms",
        )
    }
}
