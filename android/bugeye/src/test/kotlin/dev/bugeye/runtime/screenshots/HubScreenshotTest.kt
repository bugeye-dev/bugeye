package dev.bugeye.runtime.screenshots

import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import dev.bugeye.BugeyeAppearance
import dev.bugeye.runtime.core.AppIdentity
import dev.bugeye.runtime.core.HOME_TOP_BAR_TAG
import dev.bugeye.runtime.core.HubScreen
import dev.bugeye.runtime.core.TOGGLE_TAG
import dev.bugeye.runtime.theme.BugeyeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal class HubScreenshotTest : ScreenshotTest() {

    private val identity = AppIdentity(name = "Fernway", version = "3.8.1 (412)", buildType = "Debug")

    @Test
    fun hub() {
        show(title = null) { HubScreen(identity) }
        capture("hub")
    }

    @Test
    fun hubWithFailures() {
        ScreenshotData.traffic().forEach(hub.traffic::add)
        ScreenshotData.crashes().forEach { hub.crashLog.record(it) }
        ScreenshotData.rules().forEach(hub.mockBook::upsert)
        show(title = null) { HubScreen(identity) }
        capture("hub-failures")
    }

    @Test
    fun hubDark() {
        useDark()
        show(title = null) { HubScreen(identity) }
        capture("hub")
    }

    @Test
    fun homeTopBar() {
        show(title = null) { HubScreen(identity) }
        rule.onNodeWithTag(TOGGLE_TAG).assertContentDescriptionEquals("Switch to dark appearance")
        captureNode(HOME_TOP_BAR_TAG, "home-top-bar")
    }

    @Test
    fun homeTopBarDark() {
        useDark()
        show(title = null) { HubScreen(identity) }
        rule.onNodeWithTag(TOGGLE_TAG).assertContentDescriptionEquals("Switch to light appearance")
        captureNode(HOME_TOP_BAR_TAG, "home-top-bar")
    }

    @Test
    fun tappingTheToggleSwitchesAndSaves() {
        show(title = null) { HubScreen(identity) }
        rule.onNodeWithTag(TOGGLE_TAG).performClick()
        rule.waitForIdle()
        assertTrue(BugeyeTheme.colors.night)
        assertEquals(BugeyeAppearance.Dark, BugeyeTheme.chosen)
        rule.onNodeWithTag(TOGGLE_TAG).assertContentDescriptionEquals("Switch to light appearance")
        BugeyeTheme.choose(BugeyeAppearance.Auto)
    }
}
