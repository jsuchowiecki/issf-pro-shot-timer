package com.proshottimer.benchmark

import com.proshottimer.domain.engine.WindowInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * The microphone hears the app's own start tone. It must not become a shot, or hide a fast first one.
 * The speaker here plays the second note much louder than the first, so that both sound like an onset.
 */
class StartToneTest {

    private fun detect(toneLevel: Double, lateMs: Double, room: Room, dryFire: Boolean, firstShotMs: Double?): List<Long> {
        val range = SyntheticRange(4_000, seed = 7)
        range.ambient(0.003)
        range.startTone(OPEN_MS + lateMs, toneLevel, room, firstNote = 0.2)
        if (firstShotMs != null) range.shot(OPEN_MS + firstShotMs, 1.4, Gun.RIMFIRE_22, room)
        val calm = SyntheticRange(2_000, seed = 8).apply { ambient(0.003) }
        return DetectorUnderTest.detect(
            Recording(
                calm.recorded(), range.recorded(), listOfNotNull(firstShotMs), listOf(WINDOW), 1, dryFire,
                sensitivity = if (dryFire) 0.8f else 0.55f, cuesOn = true,
            ),
        ).map { it.timeMs - OPEN_MS }
    }

    /** From a quiet phone across the bench to one that drives its own microphone into clipping. */
    private val levels = listOf(0.05, 0.2, 0.5, 1.0, 1.5)
    private val delaysMs = listOf(0.0, 20.0, 60.0, 120.0)

    @Test
    fun `the start tone alone is never a shot`() {
        val wrong = buildList {
            for (level in levels) for (late in delaysMs) for (room in Room.entries) for (dry in listOf(false, true)) {
                detect(level, late, room, dry, firstShotMs = null).forEach { add("$level $late $room dry=$dry: $it") }
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `a first shot 400 ms after the start is still found`() {
        val wrong = buildList {
            for (level in levels) for (late in delaysMs) for (room in Room.entries) {
                val found = detect(level, late, room, dryFire = false, firstShotMs = 400.0)
                if (found.size != 1 || abs(found[0] - 400) > 10) add("$level $late $room: $found")
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    private companion object {
        const val OPEN_MS = 1_000L
        val WINDOW = WindowInfo(0, 0, 0, OPEN_MS, OPEN_MS + 2_500, OPEN_MS + 3_500, 1)
    }
}
