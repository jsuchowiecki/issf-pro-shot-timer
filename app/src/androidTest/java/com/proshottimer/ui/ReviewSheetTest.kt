package com.proshottimer.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proshottimer.App
import com.proshottimer.R
import com.proshottimer.data.repo.CorrectedShot
import com.proshottimer.domain.analysis.FeedbackComputer
import com.proshottimer.domain.analysis.SeriesAnalyzer
import com.proshottimer.domain.engine.WindowInfo
import com.proshottimer.domain.model.SeriesSpec
import com.proshottimer.domain.model.ShotSource
import com.proshottimer.service.PendingSeries
import com.proshottimer.ui.common.ButtonRow
import com.proshottimer.ui.common.SecondaryButton
import com.proshottimer.ui.review.ReviewSheet
import com.proshottimer.ui.theme.ProShotTimerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewSheetTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var closed = 0

    private fun text(id: Int, vararg args: Any) = rule.activity.getString(id, *args)

    private fun show(
        shots: List<Long>,
        uncertain: List<Long> = emptyList(),
        setContent: (@Composable () -> Unit) -> Unit = { rule.setContent(it) },
    ) {
        val spec = SeriesSpec.rfpm(6_000)
        val windows = listOf(WindowInfo(0, 0, 0, openAtMs = 0, closeAtMs = 6_000, afterEndAtMs = 7_000, expectedShots = 5))
        val analysis = SeriesAnalyzer.analyze(spec, windows, shots)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val pending = PendingSeries(
            seriesIndex = 0, spec = spec, windows = windows, rawOnsets = emptyList(),
            corrected = analysis.shots.map { CorrectedShot(it.timeMs, ShotSource.DETECTED, it.isLate) },
            uncertain = uncertain.map { CorrectedShot(it, ShotSource.DETECTED, isLate = false) },
            feedback = FeedbackComputer.compute(spec, analysis), micWasAvailable = true,
        )
        setContent { ProShotTimerTheme { ReviewSheet(pending, app.container.sessionManager) { closed++ } } }
    }

    private fun shot(number: Int) = rule.onNodeWithTag("shot_$number", useUnmergedTree = false).performScrollTo()

    @Test
    fun aShotCanBeCorrectedWithoutDragging() {
        show(listOf(1_000, 2_000, 3_000, 4_000, 5_000))
        shot(2).performClick()
        rule.onNodeWithContentDescription(text(R.string.review_later, "%.2f".format(0.01))).performScrollTo()
            .assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithText("%.3f".format(2.010)).assertExists()

        rule.onNodeWithText(text(R.string.review_delete_shot)).performScrollTo().performClick()
        rule.onNodeWithTag("shot_5").assertDoesNotExist()

        rule.onNodeWithText(text(R.string.review_undo)).performClick()
        rule.onNodeWithText("%.3f".format(2.010)).assertExists()
        rule.onNodeWithText(text(R.string.review_undo)).performClick()
        rule.onNodeWithText("%.3f".format(2.000)).assertExists()
        rule.onNodeWithText(text(R.string.review_undo)).assertIsNotEnabled()
    }

    /** Dark mode or another text size recreates the screen in the middle of a review. */
    @Test
    fun correctionsSurviveARecreatedScreen() {
        val restoration = StateRestorationTester(rule)
        show(listOf(1_000, 2_100, 3_300, 4_600), uncertain = listOf(5_900), setContent = { restoration.setContent(it) })
        rule.onNodeWithText(text(R.string.review_uncertain_mine)).performScrollTo().performClick()
        shot(3).performClick()
        rule.onNodeWithText(text(R.string.review_delete_shot)).performScrollTo().performClick()

        restoration.emulateSavedInstanceStateRestore()

        rule.onNodeWithText("%.3f".format(3.300)).assertDoesNotExist()
        rule.onNodeWithText("%.3f".format(5.900)).assertExists()
        rule.onNodeWithText(text(R.string.review_undo)).performClick()
        rule.onNodeWithText("%.3f".format(3.300)).assertExists()
        rule.onNodeWithText(text(R.string.review_undo)).performClick()
        rule.onNodeWithText(text(R.string.review_uncertain_mine)).assertExists()
    }

    /** The gesture used to end at the first edit it made, and to take over the neighbour it passed. */
    @Test
    fun aDragFollowsTheFingerPastAnotherShot() {
        show(listOf(1_000, 2_000, 3_000, 4_000, 5_000))
        rule.onNodeWithTag("shot_timeline").performTouchInput {
            // The timeline runs from 0.5 s before the window to 1.1 s after it.
            fun x(ms: Long) = width * (ms + 500) / 7_600f
            down(Offset(x(2_000), centerY))
            for (ms in 2_100L..3_500L step 100) moveTo(Offset(x(ms), centerY))
            up()
        }
        rule.onNodeWithText("%.3f".format(2.000)).assertDoesNotExist()
        rule.onNodeWithText("%.3f".format(3.000)).assertExists()
        rule.onNodeWithTag("shot_3").assertExists()
        // One undo takes back the whole drag.
        rule.onNodeWithText(text(R.string.review_undo)).performClick()
        rule.onNodeWithText("%.3f".format(2.000)).assertExists()
        rule.onNodeWithText(text(R.string.review_undo)).assertIsNotEnabled()
    }

    @Test
    fun uncertainSoundsCountOnlyOnceAnswered() {
        show(listOf(1_000, 2_000, 3_000, 4_000), uncertain = listOf(5_000))
        rule.onNodeWithTag("shot_5").assertDoesNotExist()
        rule.onNodeWithText(text(R.string.review_uncertain_mine)).performScrollTo().performClick()
        shot(5).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.verdict_clean_consistent)).assertExists()
        rule.onAllNodesWithText(text(R.string.review_uncertain_mine)).assertCountEquals(0)
    }

    @Test
    fun shotsAddedByHandAreNotCalledDetected() {
        show(listOf(1_000, 2_000))
        rule.onNodeWithText(text(R.string.verdict_shortfall, 2, 5)).assertExists()
        rule.onNodeWithText(text(R.string.review_add_shot)).performClick()
        rule.onNodeWithText(text(R.string.verdict_shortfall_manual, 3, 5)).assertExists()
    }

    @Test
    fun discardingShotsAsksFirst() {
        show(listOf(1_000, 2_000))
        rule.onNodeWithText(text(R.string.review_discard)).performClick()
        rule.onNodeWithText(text(R.string.discard_confirm_keep)).performClick()
        rule.runOnIdle { assertEquals(0, closed) }
        shot(2).assertIsDisplayed()

        rule.onNodeWithText(text(R.string.review_discard)).performClick()
        rule.onNode(hasText(text(R.string.review_discard)) and hasAnyAncestor(isDialog())).performClick()
        rule.runOnIdle { assertEquals(1, closed) }
    }

    @Test
    fun anEmptySeriesIsDiscardedAtOnce() {
        show(emptyList())
        rule.onNodeWithText(text(R.string.review_discard)).performClick()
        rule.runOnIdle { assertEquals(1, closed) }
    }

    /** Two taps used to store the series twice. */
    @Test
    fun aSeriesIsSavedOnce() {
        show(listOf(1_000, 2_000, 3_000, 4_000, 5_000))
        rule.onNodeWithText(text(R.string.review_save)).performTouchInput {
            down(center); up(); advanceEventTime(60); down(center); up()
        }
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.review_save)).assertIsNotEnabled()
        assertEquals(1, closed)
    }

    @Test
    fun theTimelineIsDescribedForScreenReaders() {
        show(listOf(1_000, 2_000, 3_000, 4_000, 6_200), uncertain = listOf(2_500))
        val expected = rule.activity.resources.getQuantityString(R.plurals.timeline_shots, 5, 5) + ", " +
            text(R.string.timeline_missed, 1) + ", " + text(R.string.timeline_uncertain, 1)
        rule.onNodeWithContentDescription(expected).assertExists()
        rule.onNodeWithText(text(R.string.review_ot, "%.3f".format(0.2))).assertExists()
    }

    /** "Dodaj strzał" broke into two lines while its neighbours had room to spare. */
    @Test
    fun aLongButtonLabelTakesTheRoomItsNeighboursDoNotNeed() {
        rule.setContent {
            Box(Modifier.width(328.dp)) {
                ButtonRow { listOf("Dodaj strzał", "Cofnij", "Odrzuć").forEach { SecondaryButton(it, onClick = {}) } }
            }
        }
        val bounds = listOf("Dodaj strzał", "Cofnij", "Odrzuć").map { rule.onNodeWithText(it).getUnclippedBoundsInRoot() }
        val (long, short, last) = bounds
        assertEquals(short.height.value, long.height.value, 0.5f)
        assertTrue(long.width > short.width)
        assertTrue(last.right <= 329.dp)
        assertTrue(bounds.all { it.width >= 48.dp && it.height >= 48.dp })
    }

    /** The largest text on a narrow phone used to break inside a word: "Advan / ce". */
    @Test
    fun buttonsThatDoNotFitSideBySideAreStacked() {
        val labels = listOf("Pause", "Advance", "Stop")
        rule.setContent { Box(Modifier.width(150.dp)) { ButtonRow { labels.forEach { SecondaryButton(it, onClick = {}) } } } }
        val (pause, advance, stop) = labels.map { rule.onNodeWithText(it).getUnclippedBoundsInRoot() }
        assertTrue(pause.bottom < advance.top && advance.bottom < stop.top)
        assertEquals(pause.width.value, stop.width.value, 0.5f)
    }
}
