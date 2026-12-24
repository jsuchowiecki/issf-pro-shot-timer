package com.proshottimer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.proshottimer.ui.theme.Ink
import com.proshottimer.ui.theme.RangeColors
import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG contrast of every pair the screens use: 4.5 for text, 3 for large type, borders and markers. */
class ContrastTest {

    private fun ratio(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance() + 0.05, b.luminance() + 0.05).sortedDescending()
        return hi / lo
    }

    private fun check(name: String, a: Color, b: Color, atLeast: Double) =
        assertTrue("$name is only ${ratio(a, b)}", ratio(a, b) >= atLeast)

    @Test
    fun textIsReadable() {
        for (field in listOf(Ink.Background, Ink.Panel)) {
            for (text in listOf(Ink.Text, Ink.Dim, Ink.Miss, Ink.Caution)) check("$text on $field", text, field, 4.5)
            check("control border on $field", Ink.Outline, field, 3.0)
        }
        for (text in listOf(Ink.Text, Ink.Caution)) check("$text on caution", text, Ink.CautionPanel, 4.5)
    }

    @Test
    fun rangeStatesAreReadableAndDifferInBrightness() {
        for (p in listOf(RangeColors.Standard, RangeColors.ColorBlind)) {
            check("open", p.onOpen, p.open, 7.0)
            check("closed", p.onCue, p.closed, 7.0)
            check("neutral", p.onCue, p.neutral, 7.0)
            // Told apart without any colour vision at all.
            check("open against closed", p.open, p.closed, 3.0)
        }
    }

    @Test
    fun shotsStandOutOnTheTimeline() {
        for (p in listOf(RangeColors.Standard, RangeColors.ColorBlind)) {
            for (track in listOf(p.openTrack, p.closedTrack)) {
                check("shot", Ink.Text, track, 4.5)
                check("uncertain", Ink.Caution, track, 3.0)
            }
            check("shot outside the window", Ink.Miss, p.closedTrack, 3.0)
        }
    }
}
