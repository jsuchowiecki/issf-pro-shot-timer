package com.proshottimer.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proshottimer.R
import com.proshottimer.ui.progress.TrendChart
import com.proshottimer.ui.theme.ProShotTimerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrendChartTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(values: List<Double?>) {
        var selected by mutableIntStateOf(values.lastIndex)
        rule.setContent {
            ProShotTimerTheme {
                TrendChart("Split", values, values.indices.map { "day $it" }, selected, onSelect = { selected = it })
            }
        }
    }

    private fun seconds(ms: Int) = "%.3f".format(ms / 1000.0)

    @Test
    fun aTapReadsASessionAndAMissingOneSaysSo() {
        show(listOf(1_200.0, null, 1_000.0))
        rule.onNodeWithText("day 2").assertExists()
        rule.onNodeWithText(seconds(1_000) + " s").assertExists()
        rule.onNodeWithTag("trend_chart").performTouchInput { click(Offset(1f, centerY)) }
        rule.onNodeWithText("day 0").assertExists()
        rule.onNodeWithText(seconds(1_200) + " s").assertExists()
        rule.onNodeWithTag("trend_chart").performTouchInput { click(Offset(width * 0.56f, centerY)) }
        rule.onNodeWithText("day 1").assertExists()
        rule.onNodeWithText("\u2013").assertExists()
        rule.onNodeWithContentDescription(
            rule.activity.resources.getQuantityString(R.plurals.chart_description, 2, "Split", 2, seconds(1_200), seconds(1_000), seconds(1_000)),
        ).assertExists()
    }

    @Test
    fun oneSessionIsEnoughToDraw() {
        show(listOf(1_200.0))
        rule.onNodeWithTag("trend_chart").performTouchInput { click() }
        rule.onNodeWithText("day 0").assertExists()
    }
}
