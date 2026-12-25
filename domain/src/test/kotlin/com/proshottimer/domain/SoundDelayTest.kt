package com.proshottimer.domain

import com.proshottimer.domain.detection.SoundDelay
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SoundDelayTest {
    private val played = List(6) { 1_500L + it * 900 }

    @Test
    fun `the middle delay wins over one odd tone and other noises`() {
        val heard = played.mapIndexed { i, at -> at + if (i == 0) 410 else 220 + i } + 1_000L
        assertEquals(224, SoundDelay.measure(played, heard.sorted()))
    }

    @Test
    fun `two missed tones are fine, three are not`() {
        val heard = played.map { it + 180 }
        assertEquals(180, SoundDelay.measure(played, heard.drop(2)))
        assertNull(SoundDelay.measure(played, heard.drop(3)))
    }

    @Test
    fun `sounds that do not follow the tones give no result`() {
        assertNull(SoundDelay.measure(played, listOf(1_510, 2_700, 3_350, 4_600, 5_110, 6_490)))
        assertNull(SoundDelay.measure(played, emptyList()))
    }
}
