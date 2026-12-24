package com.proshottimer.domain

import com.proshottimer.domain.engine.WindowInfo
import com.proshottimer.domain.export.ExportSeries
import com.proshottimer.domain.export.ExportShot
import com.proshottimer.domain.export.ShotCsv
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ShotCsvTest {

    private fun window(i: Int, open: Long, close: Long) = WindowInfo(i, 0, i, open, close, close + 300, 1)

    private val rapid = ExportSeries(
        sessionStartedAtEpochMs = 1_790_000_000_000, recordedAtEpochMs = 1_790_000_065_432,
        event = "RFPM", series = "RFPM_4", repIndex = 1, sighting = false,
        windowMs = 4_000, windows = listOf(window(0, 0, 4_000)), expectedShots = 5,
        finalShots = listOf(ExportShot(4_060, "ADDED", null, null), ExportShot(900, "DETECTED", 0.5f, 0.876f)),
        rawShots = listOf(ExportShot(900, "DETECTED", 0.5f, 0.876f)),
    )

    private fun write(vararg series: ExportSeries, separator: Char = ',') =
        StringBuilder().also { ShotCsv.write(series.toList(), separator, ZoneId.of("Europe/Warsaw"), it) }
            .toString().removeSuffix("\r\n").split("\r\n")

    @Test
    fun `one line per shot, in time order, what was kept before what was heard`() {
        val head = "2026-09-21T16:13:20+02:00,2026-09-21T16:14:25+02:00,RFPM,RFPM_4,2,0,5"
        assertEquals(
            listOf(
                ShotCsv.COLUMNS.joinToString(","),
                "$head,final,1,1,4000,4000,900,900,,0,DETECTED,-6,88",
                "$head,final,2,1,4000,4000,4060,4060,3160,1,ADDED,,",
                "$head,raw,1,1,4000,4000,900,900,,0,DETECTED,-6,88",
            ),
            write(rapid),
        )
    }

    @Test
    fun `a duel shot is timed from its own green`() {
        val duel = rapid.copy(
            windowMs = 3_000, windows = listOf(window(0, 0, 3_000), window(1, 10_000, 13_000)),
            finalShots = listOf(ExportShot(1_500, "DETECTED", null, null), ExportShot(13_150, "DETECTED", null, null)),
            rawShots = emptyList(),
        )
        val second = write(duel, separator = ';').last().split(";")
        fun column(name: String) = second[ShotCsv.COLUMNS.indexOf(name)]
        assertEquals("2", column("exposure"))
        assertEquals("3150", column("since_green_ms"))
        assertEquals("1", column("late"))
    }

    @Test
    fun `a series ended early shows the planned window and how long it was open`() {
        val line = write(rapid.copy(windowMs = 150_000, windows = listOf(window(0, 0, 147_575))))[1].split(",")
        assertEquals("150000", line[ShotCsv.COLUMNS.indexOf("window_ms")])
        assertEquals("147575", line[ShotCsv.COLUMNS.indexOf("open_ms")])
    }

    @Test
    fun `a series without shots still has a line, and every line has every column`() {
        val lines = write(rapid.copy(finalShots = emptyList()), rapid)
        assertEquals(setOf(ShotCsv.COLUMNS.size), lines.map { it.split(",").size }.toSet())
        assertEquals("final", lines[1].split(",")[7])
    }

    @Test
    fun `a value holding the separator or a quote is quoted`() {
        val line = write(rapid.copy(event = "a,\"b\""))[1]
        assertEquals(true, line.contains(",\"a,\"\"b\"\"\","))
    }
}
