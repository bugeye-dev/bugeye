package dev.bugeye.runtime.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class StatusRollTest {

    @get:Rule
    val rule = createComposeRule()

    private var text by mutableStateOf("")

    @Test
    fun theCodeRollsOnlyWhenItChanges() {
        rule.mainClock.autoAdvance = false
        rule.setContent { StatusTile(text, StatusKind.Neutral, inFlight = text.isEmpty()) }
        rule.mainClock.advanceTimeByFrame()
        rule.onAllNodesWithContentDescription("In flight").assertCountEquals(1)

        rule.runOnUiThread {
            text = "200"
            Snapshot.sendApplyNotifications()
        }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(60)
        rule.onAllNodesWithText("200").assertCountEquals(1)

        rule.mainClock.advanceTimeBy(1_000)
        rule.onAllNodesWithContentDescription("In flight").assertCountEquals(0)
        rule.onAllNodesWithText("200").assertCountEquals(1)
    }

    @Test
    fun aTileShownFreshHasNoOutgoingCode() {
        text = "404"
        rule.mainClock.autoAdvance = false
        rule.setContent { StatusTile(text, StatusKind.Failed) }
        rule.mainClock.advanceTimeByFrame()
        rule.onAllNodesWithText("404").assertCountEquals(1)
    }
}
