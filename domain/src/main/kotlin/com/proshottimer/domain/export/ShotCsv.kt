package com.proshottimer.domain.export

import com.proshottimer.domain.engine.WindowInfo
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.log10
import kotlin.math.roundToInt

/** One stored series, everything on its own timeline: 0 = first window open. */
data class ExportSeries(
    val sessionStartedAtEpochMs: Long,
    val recordedAtEpochMs: Long,
    val event: String,
    val series: String,
    val repIndex: Int,
    val sighting: Boolean,
    /** The window as planned; [windows] hold how long each was really open. */
    val windowMs: Long,
    val windows: List<WindowInfo>,
    val expectedShots: Int,
    /** What the shooter confirmed in the review. */
    val finalShots: List<ExportShot>,
    /** What the microphone heard, before any correction. */
    val rawShots: List<ExportShot>,
)

data class ExportShot(val offsetMs: Long, val source: String, val level: Float?, val confidence: Float?)

/**
 * Writes the history as a spreadsheet file, one line per shot.
 *
 * Every number is a whole number, so the file reads the same whether the
 * spreadsheet expects a decimal point or a comma. Column names and values are
 * fixed English codes: they are for formulas and scripts, and must not change
 * with the app's language.
 */
object ShotCsv {
    val COLUMNS = listOf(
        "session_start", "series_saved", "event", "series", "series_no", "sighting", "expected_shots",
        "record", "shot_no", "exposure", "window_ms", "open_ms", "time_ms", "since_green_ms", "split_ms", "late",
        "source", "level_dbfs", "confidence_percent",
    )

    /** @param separator ';' where the decimal separator is a comma, as spreadsheets there expect; ',' elsewhere. */
    fun write(series: List<ExportSeries>, separator: Char, zone: ZoneId, out: Appendable) {
        out.line(COLUMNS, separator)
        for (s in series) {
            val head = listOf(
                time(s.sessionStartedAtEpochMs, zone), time(s.recordedAtEpochMs, zone), s.event, s.series,
                "${s.repIndex + 1}", if (s.sighting) "1" else "0", "${s.expectedShots}",
            )
            // A series without a single shot was still fired.
            if (s.finalShots.isEmpty()) {
                out.line(head + "final" + List(COLUMNS.size - head.size - 1) { "" }, separator)
            }
            for ((record, shots) in listOf("final" to s.finalShots, "raw" to s.rawShots)) {
                var previous: Long? = null
                shots.sortedBy { it.offsetMs }.forEachIndexed { i, shot ->
                    val window = s.windows.lastOrNull { it.openAtMs <= shot.offsetMs } ?: s.windows.first()
                    out.line(
                        head + listOf(
                            record,
                            "${i + 1}",
                            "${window.exposure + 1}",
                            "${s.windowMs}",
                            "${window.nominalDurationMs}",
                            "${shot.offsetMs}",
                            "${shot.offsetMs - window.openAtMs}",
                            previous?.let { "${shot.offsetMs - it}" }.orEmpty(),
                            if (shot.offsetMs > window.closeAtMs) "1" else "0",
                            shot.source,
                            shot.level?.takeIf { it > 0 }?.let { "${(20 * log10(it)).roundToInt()}" }.orEmpty(),
                            shot.confidence?.let { "${(it * 100).roundToInt()}" }.orEmpty(),
                        ),
                        separator,
                    )
                    previous = shot.offsetMs
                }
            }
        }
    }

    private fun time(epochMs: Long, zone: ZoneId): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
            Instant.ofEpochMilli(epochMs).truncatedTo(ChronoUnit.SECONDS).atZone(zone),
        )

    private fun Appendable.line(fields: List<String>, separator: Char) {
        fields.joinTo(this, separator.toString()) { field ->
            if (field.any { it == separator || it == '"' || it == '\n' || it == '\r' }) {
                "\"" + field.replace("\"", "\"\"") + "\""
            } else {
                field
            }
        }
        append("\r\n")
    }
}
