package dev.bugeye.runtime.screenshots

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.bugeye.runtime.mocking.MockEditorScreen
import dev.bugeye.runtime.mocking.MockListScreen
import dev.bugeye.runtime.persist.BugeyeStorage
import org.junit.Test

internal class MockScreenshotTest : ScreenshotTest() {

    private fun addRules() {
        ScreenshotData.rules().forEach(hub.mockBook::upsert)
        BugeyeStorage.flush()
    }

    private fun editor(ruleId: String?, fontScale: Float = 1f) = show(
        if (ruleId ==
            null
        ) {
            "New mock rule"
        } else {
            "Edit mock rule"
        },
        fontScale,
    ) {
        MockEditorScreen(
            ruleId = ruleId,
            prefillFromExchangeId = -1L,
            onDone = {},
            onCancel = {},
            onDirtyChange = {},
        )
    }

    @Test
    fun rulesEmpty() {
        show("Mock rules") { MockListScreen(onEdit = {}) }
        capture("mock-rules-empty")
    }

    @Test
    fun rulesList() {
        addRules()
        show("Mock rules") { MockListScreen(onEdit = {}) }
        capture("mock-rules")
    }

    @Test
    fun editorNewRule() {
        editor(null)
        capture("mock-editor-new")
    }

    private fun bodyEditor() {
        hub.mockBook.upsert(ScreenshotData.brokenRule())
        BugeyeStorage.flush()
        editor(ScreenshotData.brokenRuleId())
        rule.onNodeWithText("Edit").performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test
    fun bodyEditorError() {
        bodyEditor()
        capture("mock-body-editor")
    }

    @Test
    fun bodyEditorErrorDark() {
        useDark()
        bodyEditor()
        capture("mock-body-editor")
    }

    @Test
    fun editorWithValues() {
        addRules()
        editor(ScreenshotData.ruleId())
        capture("mock-editor-rule")
    }

    @Test
    fun editorNewRuleFont1_3() {
        editor(null, 1.3f)
        capture("mock-editor-new", 1.3f)
    }

    @Test
    fun editorNewRuleFont2_0() {
        editor(null, 2f)
        capture("mock-editor-new", 2f)
    }

    @Test
    fun editorWithValuesFont1_3() {
        addRules()
        editor(ScreenshotData.ruleId(), 1.3f)
        capture("mock-editor-rule", 1.3f)
    }

    @Test
    fun editorWithValuesFont2_0() {
        addRules()
        editor(ScreenshotData.ruleId(), 2f)
        capture("mock-editor-rule", 2f)
    }
}
