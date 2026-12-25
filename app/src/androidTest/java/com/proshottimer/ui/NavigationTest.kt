package com.proshottimer.ui

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.proshottimer.App
import com.proshottimer.R
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.TrainingScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The whole app, screen to screen. */
@RunWith(AndroidJUnit4::class)
class NavigationTest {

    @get:Rule(order = 0) val microphone: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    private val programs get() = (rule.activity.application as App).container.programs
    private fun text(id: Int, vararg args: Any) = rule.activity.getString(id, *args)
    private fun open(id: Int) = rule.onNodeWithText(text(id)).performScrollTo().performClick()

    private fun waitForText(value: String) =
        rule.waitUntil(5_000) { rule.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }

    /** Both taps land before the screen has changed; the second one used to close Home and leave a blank app. */
    @Test
    fun aSecondTapOnBackDoesNotCloseHome() {
        rule.onNodeWithText(text(R.string.home_programs)).performClick()
        val back = rule.onNodeWithContentDescription(text(R.string.action_back))
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        back.performTouchInput { down(center); up(); advanceEventTime(60); down(center); up() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.home_repeat)).assertIsDisplayed()
    }

    @Test
    fun aCustomTimeOutsideTheRangeIsRefusedNotChanged() {
        open(R.string.event_rfpm)
        open(R.string.scope_custom)
        val start = rule.onNodeWithText(text(R.string.scope_start))
        val seconds = rule.onNodeWithText(text(R.string.scope_custom_seconds))
        start.assertIsEnabled()
        for (bad in listOf("0", "-3", "4000", "", "abc")) {
            seconds.performTextReplacement(bad)
            start.assertIsNotEnabled()
        }
        seconds.performTextReplacement("5,5")
        start.assertIsEnabled()
        rule.onNodeWithText(text(R.string.scope_custom_shots)).performTextReplacement("0")
        start.assertIsNotEnabled()
    }

    @Test
    fun deletingAProgramAsksFirst() {
        val block = ScopeParam(IssfEvent.RFPM, TrainingScope.IsolatedSeries(SeriesKind.RFPM_4, 3))
        val name = "Delete me"
        val id = runBlocking { programs.create(name, listOf(block to 60_000L)) }
        try {
            rule.onNodeWithText(text(R.string.home_programs)).performClick()
            waitForText(text(R.string.program_rfpm_ladder))
            rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(name))
            val delete = rule.onNodeWithContentDescription(text(R.string.program_delete_label, name))
            delete.performClick()
            rule.onNodeWithText(text(R.string.program_delete_keep)).performClick()
            assertTrue(runBlocking { programs.all().first() }.any { it.id == id })

            delete.performClick()
            rule.onNodeWithText(text(R.string.programs_delete)).performClick()
            rule.waitUntil(5_000) { runBlocking { programs.all().first() }.none { it.id == id } }
        } finally {
            runBlocking { programs.all().first().find { it.id == id }?.let { programs.delete(it) } }
        }
    }

    @Test
    fun aDraftedProgramIsNotLostByGoingBack() {
        val before = runBlocking { programs.all().first() }.size
        rule.onNodeWithText(text(R.string.home_programs)).performClick()
        rule.onNodeWithText(text(R.string.programs_new)).performClick()
        rule.onNodeWithText(text(R.string.builder_name)).performTextReplacement("Draft")
        rule.onNodeWithContentDescription(text(R.string.action_back)).performClick()
        rule.onNodeWithText(text(R.string.discard_confirm_keep)).performClick()
        rule.onNodeWithText("Draft").assertExists()
        rule.onNodeWithContentDescription(text(R.string.action_back)).performClick()
        rule.onNodeWithText(text(R.string.review_discard)).performClick()
        rule.onNodeWithText(text(R.string.programs_new)).assertExists()
        assertEquals(before, runBlocking { programs.all().first() }.size)
    }
}
