package com.proshottimer.ui

import android.Manifest
import android.content.pm.ActivityInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.proshottimer.App
import com.proshottimer.R
import com.proshottimer.data.db.SeriesResultEntity
import com.proshottimer.data.db.SessionEntity
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.TrainingScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The whole app, screen to screen. */
@RunWith(AndroidJUnit4::class)
class NavigationTest {

    /** All the range screen asks for, so that no system dialog covers it. */
    @get:Rule(order = 0) val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    private val programs get() = (rule.activity.application as App).container.programs
    private fun text(id: Int, vararg args: Any) = rule.activity.getString(id, *args)
    private fun open(id: Int) = rule.onNodeWithText(text(id)).performScrollTo().performClick()

    private fun waitForText(value: String) =
        rule.waitUntil(5_000) { rule.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }

    /** A screen takes no taps until it has fully arrived, so the first one may have to be repeated. */
    private fun tapUntilShown(tap: SemanticsMatcher, expected: SemanticsMatcher) = rule.waitUntil(5_000) {
        fun shown(what: SemanticsMatcher) = rule.onAllNodes(what).fetchSemanticsNodes().isNotEmpty()
        if (!shown(expected) && shown(tap)) rule.onNode(tap).performClick()
        shown(expected)
    }

    /** Both taps land before the screen has changed; the second one used to close Home and leave a blank app. */
    @Test
    fun aSecondTapOnBackDoesNotCloseHome() {
        tapUntilShown(hasText(text(R.string.home_programs)), hasContentDescription(text(R.string.action_back)))
        val back = rule.onNodeWithContentDescription(text(R.string.action_back))
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        back.performTouchInput { down(center); up(); advanceEventTime(60); down(center); up() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.home_repeat)).assertIsDisplayed()
    }

    /** What Android does after closing the app in the background: the screens come back, the session does not. */
    @Test
    fun aSessionLostInTheBackgroundLeadsHomeAndNotToANewOne() {
        val manager = (rule.activity.application as App).container.sessionManager
        goToTheLine()
        rule.runOnUiThread { manager.stop() }
        rule.activityRule.scenario.recreate()
        waitForText(text(R.string.home_programs))
        rule.waitForIdle()
        assertFalse("A new session started by itself", manager.isActive)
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
            tapUntilShown(hasText(text(R.string.home_programs)), hasText(text(R.string.program_rfpm_ladder)))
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
        tapUntilShown(hasText(text(R.string.home_programs)), hasText(text(R.string.programs_new)))
        tapUntilShown(hasText(text(R.string.programs_new)), hasText(text(R.string.builder_name)))
        rule.onNodeWithText(text(R.string.builder_name)).performTextReplacement("Draft")
        rule.onNodeWithContentDescription(text(R.string.action_back)).performClick()
        rule.onNodeWithText(text(R.string.discard_confirm_keep)).performClick()
        rule.onNodeWithText("Draft").assertExists()
        rule.onNodeWithContentDescription(text(R.string.action_back)).performClick()
        rule.onNodeWithText(text(R.string.review_discard)).performClick()
        rule.onNodeWithText(text(R.string.programs_new)).assertExists()
        assertEquals(before, runBlocking { programs.all().first() }.size)
    }

    private fun shown(id: Int) = rule.onAllNodesWithText(text(id)).fetchSemanticsNodes().isNotEmpty()

    /** Home takes no taps until it has fully arrived, so the first one may have to be repeated. */
    private fun goToTheLine() = rule.waitUntil(5_000) {
        if (shown(R.string.home_repeat)) rule.onNodeWithText(text(R.string.home_repeat)).performClick()
        shown(R.string.range_begin_series)
    }

    private fun leaveTheLine() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        if (shown(R.string.stop_confirm_end)) rule.onNodeWithText(text(R.string.stop_confirm_end)).performClick()
        waitForText(text(R.string.home_repeat))
    }

    /** Between two drills of a training session the shooter should not have to choose the same one again. */
    @Test
    fun theChosenDrillIsStillChosenAfterTheRange() {
        open(R.string.event_rfpm)
        open(R.string.scope_4s)
        tapUntilShown(hasText(text(R.string.scope_start)), hasText(text(R.string.range_begin_series)))
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        if (shown(R.string.stop_confirm_end)) rule.onNodeWithText(text(R.string.stop_confirm_end)).performClick()
        waitForText(text(R.string.scope_start))
        rule.onNodeWithText(text(R.string.scope_4s)).assertIsSelected()
    }

    @Test
    fun theSensitivitySlidersHaveNames() {
        tapUntilShown(hasContentDescription(text(R.string.home_settings)), hasContentDescription(text(R.string.action_back)))
        for (name in listOf(R.string.settings_mic_sensitivity_name, R.string.settings_dry_sensitivity_name)) {
            rule.onNode(hasContentDescription(text(name)) and SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).assertExists()
        }
    }

    /** The chart of one drill, a look at a session, and back to the same chart. */
    @Test
    fun theChosenChartIsStillChosenAfterASession() {
        val db = (rule.activity.application as App).container.db
        val now = System.currentTimeMillis()
        val id = runBlocking {
            db.sessions().insert(SessionEntity(startedAtEpochMs = now, endedAtEpochMs = now)).also { id ->
                listOf("RFPM_4", "RFPM_6").forEachIndexed { i, kind ->
                    db.series().insertSeries(
                        SeriesResultEntity(
                            sessionId = id, recordedAtEpochMs = now + i, event = "RFPM", seriesKind = kind, scopeLabel = "",
                            repIndex = i, repCount = 2, windowDurationMs = 6_000, windowsPacked = "0:6000",
                            expectedShots = 5, verdictText = "",
                        ),
                    )
                }
            }
        }
        try {
            tapUntilShown(hasText(text(R.string.home_progress)), hasText(text(R.string.kind_rfpm_4)))
            rule.onNodeWithText(text(R.string.kind_rfpm_4)).performClick()
            val both = text(R.string.kind_rfpm_4) + ", " + text(R.string.kind_rfpm_6)
            rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(both))
            tapUntilShown(hasText(both), hasText(text(R.string.series_rep, 1, 2), substring = true))
            rule.onNodeWithContentDescription(text(R.string.action_back)).performClick()
            waitForText(both)
            rule.onNode(hasScrollToNodeAction()).performScrollToIndex(0)
            rule.onNodeWithText(text(R.string.kind_rfpm_4)).assertIsSelected()
        } finally {
            runBlocking { db.sessions().delete(id) }
        }
    }

    /** The list used to come back a few rows further down. The verdict follows the language, whatever was stored. */
    @Test
    fun theSessionListIsWhereItWasLeft() {
        val db = (rule.activity.application as App).container.db
        val now = System.currentTimeMillis()
        val ids = runBlocking {
            (1..25).map { n ->
                val id = db.sessions().insert(SessionEntity(startedAtEpochMs = now - n, endedAtEpochMs = now))
                repeat(if (n == 12) 7 else 1) { i ->
                    db.series().insertSeries(
                        SeriesResultEntity(
                            sessionId = id, recordedAtEpochMs = now - n, event = "RFPM", seriesKind = "RFPM_6", scopeLabel = "",
                            repIndex = i, repCount = 7, windowDurationMs = 6_000, windowsPacked = "0:6000",
                            expectedShots = 5, verdictText = "stored wording",
                        ),
                    )
                }
                id
            }
        }
        try {
            val marked = hasText(rule.activity.resources.getQuantityString(R.plurals.series_count, 7, 7))
            tapUntilShown(hasText(text(R.string.home_progress)), hasText(text(R.string.kind_rfpm_6)))
            rule.onNode(hasScrollToNodeAction()).performScrollToNode(marked)
            val before = rule.onNode(marked).fetchSemanticsNode().positionInRoot.y
            tapUntilShown(marked, hasText(text(R.string.verdict_no_shot_manual)))
            rule.onNodeWithText("stored wording").assertDoesNotExist()
            rule.onNodeWithContentDescription(text(R.string.action_back)).performClick()
            rule.waitUntil(5_000) { rule.onAllNodes(marked).fetchSemanticsNodes().isNotEmpty() && !shown(R.string.verdict_no_shot_manual) }
            rule.waitForIdle()
            assertEquals(before, rule.onNode(marked).fetchSemanticsNode().positionInRoot.y, 1f)
        } finally {
            runBlocking { ids.forEach { db.sessions().delete(it) } }
        }
    }

    /** The app is always dark. Rebuilding the screen for the phone's dark mode lost the tap that was under way. */
    @Test
    fun darkModeDoesNotRebuildTheScreen() {
        val info = rule.activity.packageManager.getActivityInfo(rule.activity.componentName, 0)
        assertTrue(info.configChanges and ActivityInfo.CONFIG_UI_MODE != 0)
    }

    /** Each try leaves at another moment of the start: before, during and after the session is made. */
    @Test
    fun aSessionNeverOutlivesTheRangeScreen() {
        val app = rule.activity.application as App
        val manager = app.container.sessionManager
        fun rows() = runBlocking { app.container.training.sessions().first() }.size
        val before = rows()
        goToTheLine()
        leaveTheLine()
        for (frames in 1..14) {
            rule.mainClock.autoAdvance = false
            rule.onNodeWithText(text(R.string.home_repeat)).performClick()
            repeat(frames) { rule.mainClock.advanceTimeByFrame() }
            rule.mainClock.autoAdvance = true
            leaveTheLine()
            Thread.sleep(100)
            rule.waitForIdle()
            assertFalse("Still running after leaving at frame $frames", manager.isActive)
        }
        rule.waitUntil(5_000) { rows() == before }
    }

    @Test
    fun aSessionSurvivesARotation() {
        val manager = (rule.activity.application as App).container.sessionManager
        goToTheLine()
        val player = manager.player
        rule.activityRule.scenario.recreate()
        waitForText(text(R.string.range_begin_series))
        assertSame(player, manager.player)
        rule.runOnUiThread { manager.stop() }
    }
}
