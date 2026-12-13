package dev.bugeye.runtime.screenshots

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.bugeye.runtime.bridge.AuditEntry
import dev.bugeye.runtime.bridge.BridgeApprovalPrompt
import dev.bugeye.runtime.bridge.SettingsContent
import dev.bugeye.runtime.bridge.Undo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class BridgeScreenshotTest : ScreenshotTest() {

    private fun change(detail: String, client: String, at: Long, reverted: Boolean = false) = AuditEntry(
        id = detail,
        timestamp = at,
        client = client,
        action = AuditEntry.Action.SET_FLAG,
        target = "k",
        detail = detail,
        undo = Undo.Flag("k", null),
        reverted = reverted,
    )

    private val token = "k3Qw9xZ1aBcDeFgHiJkLmNoPqRsTuVwXyZ0123456789"

    @Test
    fun settingsOff() {
        show("Settings") { SettingsContent(false, null, null, false, emptyList(), {}, {}, {}) }
        capture("settings-off")
    }

    @Test
    fun settingsOn() {
        val changes = listOf(
            change("Added rule \"slow login\"", "Claude Code", 1_796_470_800_000),
            change("Checkout on", "Claude Code", 1_796_470_500_000),
            change("Banner off", "Claude Code", 1_796_470_200_000, reverted = true),
        )
        show("Settings") { SettingsContent(true, 47831, token, true, changes, {}, {}, {}) }
        capture("settings-on")
    }

    @Test
    fun settingsOffStillListsAiChanges() {
        val changes = listOf(change("Checkout on", "Claude Code", 1_796_470_500_000))
        show("Settings") { SettingsContent(false, null, null, false, changes, {}, {}, {}) }
        capture("settings-off-changes")
    }

    @Test
    fun settingsOnDark() {
        useDark()
        show("Settings") { SettingsContent(true, 47831, token, false, emptyList(), {}, {}, {}) }
        capture("settings-on")
    }

    @Test
    fun approvalPromptAllowsTheWrite() {
        val approval = hub.bridge.approval
        approval.check("Claude Code")
        show(title = null) { BridgeApprovalPrompt() }
        rule.onNodeWithText("Allow Claude Code to change mock rules and flags?").assertIsDisplayed()
        capture("bridge-approval")
        rule.onNodeWithText("Allow").performClick()
        rule.waitForIdle()
        assertTrue(approval.isApproved())
        assertNull(approval.pending.value)
    }

    @Test
    fun approvalPromptCanBeRefused() {
        val approval = hub.bridge.approval
        approval.check("Claude Code")
        show(title = null) { BridgeApprovalPrompt() }
        rule.onNodeWithText("Don't allow").performClick()
        rule.waitForIdle()
        assertFalse(approval.isApproved())
        assertNull(approval.pending.value)
    }
}
