package dev.bugeye.runtime.screenshots

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import dev.bugeye.BugeyeIcon
import dev.bugeye.runtime.core.AppIdentity
import dev.bugeye.runtime.core.EDIT_DONE_TAG
import dev.bugeye.runtime.core.EDIT_LAYOUT_TAG
import dev.bugeye.runtime.core.EDIT_RESET_TAG
import dev.bugeye.runtime.core.HOME_MENU_TAG
import dev.bugeye.runtime.core.HubScreen
import dev.bugeye.runtime.core.homeBoxTag
import dev.bugeye.runtime.core.homeHandleTag
import dev.bugeye.runtime.core.homeHideTag
import dev.bugeye.runtime.core.homeRestoreTag
import dev.bugeye.tools.InfoTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal class HomeEditScreenshotTest : ScreenshotTest() {

    private val identity = AppIdentity(
        name = "Fernway",
        version = "3.8.1 (412)",
        buildType = "Debug",
        packageName = "com.example.fernway",
        device = "Pixel 8",
        system = "Android 15",
    ).also { it.icon(120) }

    private fun registerSections() {
        hub.tools.register(InfoTool("user-id", "User ID", "Account", secret = false) { "u_48213" })
        hub.tools.register(InfoTool("env", "Environment", "Debug menu", secret = false) { "Staging" })
        hub.tools.setSectionIcon("Account", BugeyeIcon.Person)
    }

    private fun edit() {
        show(title = null) { HubScreen(identity) }
        rule.onNodeWithTag(HOME_MENU_TAG).performClick()
        rule.onNodeWithTag(EDIT_LAYOUT_TAG).performClick()
        rule.waitForIdle()
    }

    private fun hide(id: String) {
        rule.onNodeWithTag(homeHideTag(id), useUnmergedTree = true).performClick()
        rule.waitForIdle()
    }

    private fun position(id: String): String = rule.onNodeWithTag(homeBoxTag(id))
        .fetchSemanticsNode().config.getOrElse(SemanticsProperties.StateDescription) { "" }

    private fun act(id: String, label: String) {
        val node = rule.onNodeWithTag(homeBoxTag(id)).fetchSemanticsNode()
        val action = node.config[SemanticsActions.CustomActions].first { it.label == label }
        rule.runOnUiThread { action.action() }
        rule.waitForIdle()
    }

    @Test
    fun editMode() {
        registerSections()
        edit()
        capture("home-edit")
    }

    @Test
    fun editModeDark() {
        useDark()
        registerSections()
        edit()
        capture("home-edit")
    }

    @Test
    fun hiddenBoxesWaitInTheTray() {
        registerSections()
        edit()
        hide("links")
        hide("section:Account")
        rule.onNodeWithTag(homeRestoreTag("links"), useUnmergedTree = true).assertExists()
        scrollToEnd()
        capture("home-edit-hidden")
    }

    @Test
    fun restoreBringsTheBoxBack() {
        edit()
        hide("links")
        rule.onNodeWithTag(homeRestoreTag("links"), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(homeHideTag("links"), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun doneSavesAndHomeFollowsIt() {
        edit()
        hide("links")
        rule.onNodeWithTag(EDIT_DONE_TAG).performClick()
        rule.waitForIdle()
        assertEquals(setOf("links"), hub.homeLayout.layout.value.hidden)
        rule.onNodeWithText("Links").assertDoesNotExist()
        rule.onNodeWithText("Flags").assertExists()
    }

    @Test
    fun resetAsksFirstThenRestoresTheDefault() {
        edit()
        hide("links")
        rule.onNodeWithTag(EDIT_DONE_TAG).performClick()
        rule.onNodeWithTag(HOME_MENU_TAG).performClick()
        rule.onNodeWithTag(EDIT_LAYOUT_TAG).performClick()
        rule.onNodeWithTag(EDIT_RESET_TAG).performClick()
        rule.onNodeWithText("Reset layout?").assertIsDisplayed()
        capture("home-edit-reset")
        rule.onNode(hasText("Reset") and !hasTestTag(EDIT_RESET_TAG)).performClick()
        rule.waitForIdle()
        assertTrue(hub.homeLayout.layout.value.isDefault)
        rule.onNodeWithTag(homeHideTag("links"), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun screenReadersCanMoveAndHideWithoutDragging() {
        edit()
        assertEquals("Position 1 of 10", position("network"))
        act("network", "Move down")
        assertEquals("Position 2 of 10", position("network"))
        act("network", "Move up")
        assertEquals("Position 1 of 10", position("network"))
        act("links", "Hide")
        rule.onNodeWithTag(homeRestoreTag("links"), useUnmergedTree = true).assertExists()
        act("links", "Restore")
        assertEquals("Position 10 of 10", position("links"))
    }

    @Test
    fun draggingTheHandleReorders() {
        edit()
        val from = rule.onNodeWithTag(homeBoxTag("activity")).fetchSemanticsNode().boundsInRoot
        val to = rule.onNodeWithTag(homeBoxTag("network")).fetchSemanticsNode().boundsInRoot
        rule.onNodeWithTag(homeHandleTag("activity"), useUnmergedTree = true).performTouchInput {
            down(center)
            moveBy(Offset(0f, to.center.y - from.center.y), delayMillis = 100)
            up()
        }
        rule.waitForIdle()
        assertEquals("Position 1 of 10", position("activity"))
        assertEquals("Position 2 of 10", position("network"))
    }

    @Test
    fun hiddenBoxesStayOutOfHome() {
        edit()
        hide("network")
        rule.onNodeWithTag(EDIT_DONE_TAG).performClick()
        rule.waitForIdle()
        capture("home-hidden-network")
    }
}
