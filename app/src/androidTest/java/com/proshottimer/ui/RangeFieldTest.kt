package com.proshottimer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proshottimer.R
import com.proshottimer.domain.model.SeriesKind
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

    private fun text(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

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

    /** In a stage the time limit changes; the shooter has to know it before loading, and nothing else while firing. */
    @Test
    fun theNextSeriesIsNamedUntilItStarts() {
        state = state.copy(phase = RangePhase.ARMED, seriesIndex = 2, seriesCount = 6, kind = SeriesKind.RFPM_6, windowMs = 6_000)
        show()
        val name = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.kind_rfpm_6)
        for ((phase, named) in listOf(
            RangePhase.ARMED to true, RangePhase.LOAD to true, RangePhase.READY to false,
            RangePhase.OPEN to false, RangePhase.TAIL to false, RangePhase.REST to true,
        )) {
            state = state.copy(phase = phase, phaseRemainingMs = 3_000)
            rule.onNodeWithText(name).run { if (named) assertExists() else assertDoesNotExist() }
        }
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

    /** The review closes a few frames before the rest begins; "REVIEW 0.0" used to flash up in between. */
    @Test
    fun nothingIsDrawnBehindTheReview() {
        state = state.copy(phase = RangePhase.REVIEW, phaseRemainingMs = 0)
        show()
        rule.onNodeWithTag("range_countdown").assertDoesNotExist()
        rule.onNodeWithText(text(R.string.phase_review)).assertDoesNotExist()
        state = state.copy(phase = RangePhase.REST, phaseRemainingMs = 60_000)
        rule.onNodeWithTag("range_countdown").assertExists()
    }

    @Test
    fun advanceIsNotOfferedWhilePaused() {
        state = state.copy(phase = RangePhase.REST, phaseRemainingMs = 60_000)
        show()
        rule.onNodeWithText(text(R.string.range_advance)).assertExists()
        state = state.copy(phase = RangePhase.PAUSED, pausedFrom = RangePhase.REST)
        rule.onNodeWithText(text(R.string.range_advance)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.range_resume)).assertExists()
        rule.onNodeWithText(text(R.string.range_stop)).assertExists()
    }
}
