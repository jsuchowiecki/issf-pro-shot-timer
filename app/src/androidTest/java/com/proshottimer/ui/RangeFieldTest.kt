package com.proshottimer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proshottimer.service.RangePhase
import com.proshottimer.service.RangeState
import com.proshottimer.ui.range.RangeField
import com.proshottimer.ui.theme.ProShotTimerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RangeFieldTest {

    @get:Rule val rule = createComposeRule()

    private var state by mutableStateOf(RangeState(seriesCount = 5))
    private var longWindow by mutableStateOf(false)
    private var stops = 0

    private fun show() = rule.setContent {
        ProShotTimerTheme {
            RangeField(
                state, warnings = emptyList(), canAdvanceWindow = longWindow,
                onBegin = {}, onPause = {}, onResume = {}, onAdvance = {}, onAskStop = {}, onStop = { stops++ },
            )
        }
    }

    /** Closed has a frame and fire has none, so the state does not rest on colour. */
    @Test
    fun onlyAClosedTargetIsFramed() {
        show()
        for ((phase, framed) in listOf(
            RangePhase.ARMED to false, RangePhase.READY to true, RangePhase.OPEN to false,
            RangePhase.TAIL to true, RangePhase.REST to false, RangePhase.PAUSED to false,
        )) {
            state = state.copy(phase = phase, phaseRemainingMs = 3_000)
            if (framed) rule.onNodeWithTag("range_frame").assertExists() else rule.onNodeWithTag("range_frame").assertDoesNotExist()
        }
    }

    @Test
    fun aTapDuringTheSeriesDoesNothingAndAHoldStops() {
        state = state.copy(phase = RangePhase.OPEN, phaseRemainingMs = 3_000)
        show()
        val stop = rule.onNodeWithTag("hold_stop").assertHeightIsAtLeast(64.dp)
        stop.performTouchInput { click() }
        rule.runOnIdle { assertEquals(0, stops) }
        stop.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(1_200)
        stop.performTouchInput { up() }
        rule.runOnIdle { assertEquals(1, stops) }
    }

    @Test
    fun endingAWindowEarlyIsOfferedOnlyInLongOnes() {
        state = state.copy(phase = RangePhase.OPEN, phaseRemainingMs = 3_000)
        show()
        rule.onNodeWithTag("hold_advance").assertDoesNotExist()
        longWindow = true
        rule.onNodeWithTag("hold_advance").assertExists()
        state = state.copy(phase = RangePhase.READY)
        rule.onNodeWithTag("hold_advance").assertDoesNotExist()
    }
}
