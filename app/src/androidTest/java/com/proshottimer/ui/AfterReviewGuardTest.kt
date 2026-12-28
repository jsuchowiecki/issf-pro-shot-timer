package com.proshottimer.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proshottimer.ui.range.AFTER_REVIEW_GUARD_MS
import com.proshottimer.ui.range.AfterReviewGuard
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AfterReviewGuardTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** The second tap of a double tap on Save lands on Advance, which has just appeared in its place. */
    @Test
    fun aTapRightAfterTheReviewDoesNothingAndALaterOneWorks() {
        var reviewing by mutableStateOf(true)
        var advanced = 0
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                Button(onClick = { advanced++ }, Modifier.fillMaxSize()) { Text("Advance") }
                if (reviewing) Button(onClick = { reviewing = false }, Modifier.fillMaxSize()) { Text("Save") }
                AfterReviewGuard(reviewing)
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Save").performTouchInput { click() }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText("Save").assertDoesNotExist()
        rule.onNodeWithText("Advance").performTouchInput { click() }
        rule.mainClock.advanceTimeBy(200)
        rule.onNodeWithText("Advance").performTouchInput { click() }
        assertEquals(0, advanced)

        rule.mainClock.advanceTimeBy(AFTER_REVIEW_GUARD_MS)
        rule.onNodeWithText("Advance").performTouchInput { click() }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(1, advanced)
    }
}
