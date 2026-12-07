package dev.bugeye.runtime.network

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import dev.bugeye.runtime.screenshots.ScreenshotData
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class TrafficRowsTest {

    @get:Rule
    val rule = createComposeRule()

    private var calls by mutableStateOf(listOf(ScreenshotData.exchange(1, "GET", "/a", 200, "OK", 5, 90)))

    @Test
    fun aCallArrivingAboveLeavesTheRowsBelowAlone() {
        rule.mainClock.autoAdvance = false
        rule.setContent { TrafficContent(calls, TrafficLog(), {}, {}, {}) }
        rule.mainClock.advanceTimeByFrame()

        rule.runOnUiThread {
            calls = listOf(ScreenshotData.exchange(2, "POST", "/b", 500, "Server Error", 4, 90)) + calls
            Snapshot.sendApplyNotifications()
        }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(60)

        // A row that slid down a slot would be rolling from its old code to its neighbour's.
        rule.onAllNodesWithText("200").assertCountEquals(1)
    }

    @Test
    fun openingSearchFocusesTheField() {
        rule.setContent { TrafficContent(calls, TrafficLog(), {}, {}, {}) }
        rule.onNodeWithContentDescription("Search").performClick()
        rule.waitForIdle()

        rule.onNode(hasSetTextAction()).assertIsFocused()
    }
}
