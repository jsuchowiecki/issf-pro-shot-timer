package com.proshottimer.ui

import com.proshottimer.ui.common.stepped
import com.proshottimer.ui.scope.customShotCount
import com.proshottimer.ui.scope.customWindowMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InputTest {

    @Test
    fun `a custom time is taken as typed or not at all`() {
        assertEquals(5_500L, customWindowMs("5,5"))
        assertEquals(5_500L, customWindowMs(" 5.5 "))
        assertEquals(500L, customWindowMs("0.5"))
        assertEquals(3_600_000L, customWindowMs("3600"))
        for (bad in listOf("", "0", "0.4", "-5", "3601", "abc", "NaN", "Infinity")) assertNull(bad, customWindowMs(bad))
    }

    @Test
    fun `a shot count is taken as typed or not at all`() {
        assertEquals(1, customShotCount("1"))
        assertEquals(20, customShotCount("20"))
        for (bad in listOf("", "0", "21", "-1", "2.5")) assertNull(bad, customShotCount(bad))
    }

    @Test
    fun `steps land on round values and stay inside the limits`() {
        val rest = 5_000L..300_000L
        assertEquals(5_000L, stepped(10_000, -10_000, rest))
        assertEquals(10_000L, stepped(5_000, 10_000, rest))
        assertEquals(20_000L, stepped(15_000, 10_000, rest))
        assertEquals(10_000L, stepped(15_000, -10_000, rest))
        assertEquals(60_000L, stepped(50_000, 10_000, rest))
        assertEquals(5_000L, stepped(5_000, -10_000, rest))
        assertEquals(300_000L, stepped(300_000, 10_000, rest))
    }
}
