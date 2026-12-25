package com.proshottimer.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proshottimer.R
import com.proshottimer.ui.common.Stepper
import com.proshottimer.ui.theme.ProShotTimerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StepperTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var value by mutableIntStateOf(5)

    private fun show() = rule.setContent {
        ProShotTimerTheme {
            Stepper("Reps", "$value", onLess = { value-- }, onMore = { value++ }, canLess = value > 1, canMore = value < 50)
        }
    }

    private val more get() = rule.onNodeWithContentDescription(rule.activity.getString(R.string.action_more, "Reps"))
    private val less get() = rule.onNodeWithContentDescription(rule.activity.getString(R.string.action_less, "Reps"))

    @Test
    fun aTapIsOneStepAndAHoldIsMany() {
        show()
        more.performClick()
        rule.runOnIdle { assertEquals(6, value) }

        more.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(1_450) // between two repeats
        val held = value
        more.performTouchInput { up() }
        rule.runOnIdle {
            assertTrue("Only $held after a hold", held >= 12)
            assertEquals("Lifting the finger is not another step", held, value)
        }
        more.performClick()
        rule.runOnIdle { assertEquals(held + 1, value) }
    }

    @Test
    fun aHoldStopsAtTheLimit() {
        show()
        less.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(3_000)
        less.performTouchInput { up() }
        rule.runOnIdle { assertEquals(1, value) }
        less.assertIsNotEnabled()
    }
}
