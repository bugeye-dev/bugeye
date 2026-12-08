package dev.bugeye.runtime.screenshots

import dev.bugeye.runtime.core.AppIdentity
import dev.bugeye.runtime.core.HubScreen
import dev.bugeye.runtime.tools.ToolResult
import dev.bugeye.runtime.tools.ToolRunner
import dev.bugeye.runtime.tools.ToolSectionScreen
import dev.bugeye.runtime.tools.ToolSession
import dev.bugeye.tools.ActionTool
import dev.bugeye.tools.ChoiceTool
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

    @Test
    fun home() {
        registerAccount()
        show(title = null) { HubScreen(identity) }
        scrollToEnd()
        capture("tools-home")
    }

    @Test
    fun homeDark() {
        useDark()
        registerAccount()
        show(title = null) { HubScreen(identity) }
        scrollToEnd()
        capture("tools-home")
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
