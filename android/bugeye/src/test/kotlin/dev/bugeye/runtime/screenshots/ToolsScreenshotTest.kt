package dev.bugeye.runtime.screenshots

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.DialogInterface
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.util.TimeZone
import dev.bugeye.BugeyeIcon
import dev.bugeye.runtime.core.AppIdentity
import dev.bugeye.runtime.core.YOUR_TOOLS_TAG
import dev.bugeye.runtime.core.HubScreen
import androidx.compose.ui.test.onAllNodesWithText
import dev.bugeye.runtime.network.ExchangeDetailScreen
import dev.bugeye.runtime.tools.CallActions
import dev.bugeye.runtime.tools.FormValues
import dev.bugeye.runtime.tools.PrefillRequest
import dev.bugeye.runtime.tools.ToolFormScreen
import dev.bugeye.runtime.tools.ToolResult
import dev.bugeye.runtime.tools.ToolRunner
import dev.bugeye.runtime.tools.ToolSectionScreen
import dev.bugeye.runtime.tools.ToolSession
import dev.bugeye.tools.ActionTool
import dev.bugeye.tools.CallActionTool
import dev.bugeye.tools.ChoiceTool
import dev.bugeye.tools.FormField
import dev.bugeye.tools.FormResult
import dev.bugeye.tools.FormTool
import dev.bugeye.tools.InfoTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test

internal class ToolsScreenshotTest : ScreenshotTest() {

    // Unconfined, so values and runs finish before the frame is captured.
    private val runner = ToolRunner(Dispatchers.Unconfined)
    private val session = ToolSession(runner, CoroutineScope(Dispatchers.Unconfined))

    private val identity = AppIdentity(
        name = "Fernway",
        version = "3.8.1 (412)",
        buildType = "Debug",
        packageName = "com.example.fernway",
        device = "Pixel 8",
        system = "Android 15",
    )

    private fun registerAccount() {
        hub.tools.register(InfoTool("user-id", "User ID", "Account", secret = false) { "u_48213" })
        hub.tools.register(InfoTool("push-token", "Push token", "Account", secret = true) { "fcm:APA91bG-9f3a" })
        hub.tools.register(
            ActionTool("log-out", "Log out test user", "Account", "Signs the test user out.", destructive = true) {
                "Signed out"
            },
        )
        hub.tools.register(
            ActionTool("clear-cache", "Clear image cache", "Account", confirm = null, destructive = false) {
                error("Cache is locked")
            },
        )
        hub.tools.register(
            ChoiceTool("region", "Region", "Account", listOf("EU", "US"), "Applies on the next request", { "EU" }) { },
        )
        hub.tools.register(
            ChoiceTool("env", "Environment", "App", listOf("Prod", "Staging", "Local"), "Restart the app to apply", {
                "Staging"
            }) { },
        )
    }

    private fun showSection() {
        registerAccount()
        session.run(hub.tools.board.value.find("log-out") as ActionTool)
        session.run(hub.tools.board.value.find("clear-cache") as ActionTool)
        val account = hub.tools.board.value.section("Account")!!
        show(title = null) { ToolSectionScreen(account, session, runner, onBack = {}, onOpen = {}) }
    }

    private val reschedule = FormTool(
        "reschedule",
        "Reschedule order",
        "Orders",
        "Reschedule",
        listOf(
            FormField(FormField.Kind.TEXT, "orderId", "Order ID", required = true),
            FormField(FormField.Kind.DATE_TIME, "at", "New time", required = true),
            FormField(FormField.Kind.DATE, "deliverBy", "Deliver by"),
            FormField(FormField.Kind.DATE_TIME, "followUp", "Follow up at"),
            FormField(FormField.Kind.CHOICE, "reason", "Reason", options = listOf("Customer", "Courier", "Stock")),
            FormField(FormField.Kind.NUMBER, "fee", "Fee"),
            FormField(FormField.Kind.TOGGLE, "notify", "Notify the customer", default = "true"),
        ),
    ) { values ->
        FormResult.success(
            "Moved to ${values["at"]}",
            body = "{\"orderId\":\"${values["orderId"]}\",\"status\":\"rescheduled\",\"slot\":{\"start\":\"${values["at"]}\",\"window\":30}}",
        )
    }

    private val rescheduleCall = CallActionTool("reschedule-call", "Reschedule order", "reschedule", { it.url.contains("/checkout") }) {
        mapOf("orderId" to "48213")
    }

    private fun showForm(submit: Boolean = true) {
        // Picked on a device in India, so the value and what QA sees agree.
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
        hub.tools.register(reschedule)
        hub.tools.register(rescheduleCall)
        val call = CallActions.callInfo(ScreenshotData.detailCall())
        val request = PrefillRequest(rescheduleCall, call)
        val values = session.values(reschedule, mapOf("orderId" to "48213", "at" to "2026-12-10T18:30:00+05:30", "deliverBy" to "2026-12-12"), reset = true)
        session.appliedPrefill = request
        if (submit) session.submit(reschedule, FormValues.submitted(reschedule, values))
        show(title = null) { ToolFormScreen(reschedule, session, runner, request, onBack = {}) }
    }

    private fun showCallDetail() {
        hub.tools.register(reschedule)
        hub.tools.register(rescheduleCall)
        hub.traffic.add(ScreenshotData.detailCall())
        show(title = null) { ExchangeDetailScreen(exchangeId = 20, onBack = {}, onMockThisCall = {}) }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Reschedule order").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun form() {
        showForm()
        capture("tools-form")
    }

    @Test
    fun formDark() {
        useDark()
        showForm()
        capture("tools-form")
    }

    @Test
    fun formFields() {
        showForm(submit = false)
        capture("tools-form-fields")
    }

    @Test
    fun formFieldsDark() {
        useDark()
        showForm(submit = false)
        capture("tools-form-fields")
    }

    @Test
    fun datesShowReadablyAndPickThroughThePlatformPickers() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
        var sent: Map<String, String>? = null
        val form = FormTool(
            "when",
            "When",
            "Orders",
            "Save",
            listOf(
                FormField(FormField.Kind.DATE_TIME, "at", "New time", required = true),
                FormField(FormField.Kind.DATE, "on", "Deliver by"),
            ),
        ) { values ->
            sent = values
            FormResult.success()
        }
        show(title = null) { ToolFormScreen(form, session, runner, null, onBack = {}) }
        rule.onNodeWithText("Pick a date and time").assertExists()

        rule.onNodeWithText("Pick a date and time").performClick()
        (ShadowDialog.getLatestDialog() as DatePickerDialog).run {
            updateDate(2026, 11, 10)
            getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        }
        ShadowLooper.idleMainLooper()
        (ShadowDialog.getLatestDialog() as TimePickerDialog).run {
            updateTime(18, 30)
            getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        }
        ShadowLooper.idleMainLooper()
        rule.onNodeWithText("Pick a date").performClick()
        (ShadowDialog.getLatestDialog() as DatePickerDialog).run {
            updateDate(2026, 11, 12)
            getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        }
        ShadowLooper.idleMainLooper()
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("Thu, Dec 10, 2026", substring = true).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithText("Sat, Dec 12, 2026").assertExists()

        rule.onNodeWithContentDescription("Clear Deliver by").performClick()
        rule.onNodeWithText("Pick a date").assertExists()
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(5_000) { sent != null }
        assertEquals(mapOf("at" to "2026-12-10T18:30:00+05:30", "on" to ""), sent)
    }

    @Test
    fun callDetail() {
        showCallDetail()
        capture("tools-call-detail")
    }

    @Test
    fun callDetailDark() {
        useDark()
        showCallDetail()
        capture("tools-call-detail")
    }

    @Test
    fun home() {
        registerAccount()
        hub.tools.setSectionIcon("Account", BugeyeIcon.Person)
        show(title = null) { HubScreen(identity) }
        scrollToEnd()
        capture("tools-home")
    }

    @Test
    fun homeAtDoubleFontScale() {
        registerAccount()
        hub.tools.setSectionIcon("Account", BugeyeIcon.Person)
        show(title = null, fontScale = 2f) { HubScreen(identity) }
        rule.onNodeWithTag(YOUR_TOOLS_TAG).performScrollTo()
        capture("tools-home", fontScale = 2f)
    }

    @Test
    fun homeDark() {
        useDark()
        registerAccount()
        hub.tools.setSectionIcon("Account", BugeyeIcon.Person)
        show(title = null) { HubScreen(identity) }
        scrollToEnd()
        capture("tools-home")
    }

    @Test
    fun homeShowsOneBoxPerSectionWithItsToolCount() {
        registerAccount()
        hub.tools.register(InfoTool("o1", "Order", "Orders", secret = false) { "1" })
        hub.tools.setSectionIcon("Orders", BugeyeIcon.Cart)
        show(title = null) { HubScreen(identity) }
        rule.onNodeWithTag(YOUR_TOOLS_TAG).assertExists()
        rule.onNodeWithContentDescription("Account, 5 tools").assertExists()
        rule.onNodeWithContentDescription("Orders, 1 tool").assertExists()
        rule.onNodeWithContentDescription("App, 1 tool").assertExists()
    }

    @Test
    fun section() {
        showSection()
        capture("tools-section")
    }

    @Test
    fun sectionDark() {
        useDark()
        showSection()
        capture("tools-section")
    }

    @Test
    fun resultsCarryTheirStyle() {
        showSection()
        check(session.results["log-out"] == ToolResult.Success("Signed out"))
        check(session.results["clear-cache"] == ToolResult.Failure("Cache is locked"))
    }
}
