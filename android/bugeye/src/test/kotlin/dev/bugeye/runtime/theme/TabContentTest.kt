package dev.bugeye.runtime.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class TabContentTest {

    @get:Rule
    val rule = createComposeRule()

    private var tab by mutableIntStateOf(0)

    @Test
    fun bothTabsShowWhileSwappingAndOnlyTheNewOneAfter() {
        rule.mainClock.autoAdvance = false
        rule.setContent { TabContent(tab) { shown -> BugeyeText("tab $shown", BugeyeType.body) } }
        rule.mainClock.advanceTimeByFrame()
        rule.onAllNodesWithText("tab 0").assertCountEquals(1)

        rule.runOnUiThread {
            tab = 1
            Snapshot.sendApplyNotifications()
        }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(40)
        rule.onAllNodesWithText("tab 0").assertCountEquals(1)
        rule.onAllNodesWithText("tab 1").assertCountEquals(1)

        rule.mainClock.advanceTimeBy(1_000)
        rule.onAllNodesWithText("tab 0").assertCountEquals(0)
        rule.onAllNodesWithText("tab 1").assertCountEquals(1)
    }
}
