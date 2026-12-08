package dev.bugeye.tools

import android.content.Context
import dev.bugeye.Bugeye
import dev.bugeye.BugeyeConfig
import dev.bugeye.BugeyeIcon
import dev.bugeye.BugeyeRuntime
import dev.bugeye.FlagsListener
import dev.bugeye.crashes.ErrorOutcome
import dev.bugeye.events.EventDelivery
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.startup.LaunchMetric
import dev.bugeye.webview.NavigationPhase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRegistrationTest {

    @After
    fun reset() = Bugeye.resetForTest(runtimePresent = false)

    @Test
    fun withoutTheRuntimeNothingIsKeptAndTheFormIsNeverBuilt() {
        Bugeye.resetForTest(runtimePresent = false)
        var built = false
        Bugeye.registerForm("reschedule", "Reschedule") { built = true }
        Bugeye.registerInfo("user-id", "User ID") { "u_1" }
        val runtime = ToolsRuntime()
        Bugeye.attachRuntime(runtime)
        assertTrue(runtime.tools.isEmpty())
        assertEquals(false, built)
    }

    @Test
    fun registrationsQueueUntilTheRuntimeAttachesThenGoStraightThrough() {
        Bugeye.resetForTest(runtimePresent = true)
        Bugeye.registerInfo("user-id", "User ID", section = "Account") { "u_48213" }
        Bugeye.registerAction("log-out", "Log out", confirm = "Sure?", destructive = true) { null }
        Bugeye.registerChoice("env", "Environment", listOf("Prod", "Staging"), current = { "Prod" }) { }
        Bugeye.registerForm("reschedule", "Reschedule order", submitLabel = "Move") {
            text("orderId", "Order ID", required = true)
            toggle("rush", "Rush", default = true)
            onSubmit { values -> FormResult.success("Moved ${values["orderId"]}") }
        }
        Bugeye.registerCallAction("reschedule-call", "Reschedule", form = "reschedule", matches = { true }) {
            mapOf("orderId" to "42")
        }
        Bugeye.registerSessionData("cart", "Cart") { "{}" }
        Bugeye.unregisterTool("log-out")
        Bugeye.registerInfo("user-id", "User ID again", section = "Account") { "u_2" }

        val runtime = ToolsRuntime()
        Bugeye.attachRuntime(runtime)
        assertEquals(listOf("user-id", "env", "reschedule", "reschedule-call", "cart"), runtime.tools.map { it.id })
        assertEquals("User ID again", runtime.tools.first().title)
        val form = runtime.tools.filterIsInstance<FormTool>().single()
        assertEquals(listOf("orderId", "rush"), form.fields.map { it.key })
        assertEquals("true", form.fields[1].default)
        assertEquals("Move", form.submitLabel)
        assertEquals("Moved 42", form.submit!!.submit(mapOf("orderId" to "42")).message)

        Bugeye.registerSessionData("feed", "Feed", contentType = "text/plain") { null }
        Bugeye.unregisterTool("cart")
        assertEquals("feed", runtime.tools.last().id)
        assertEquals(listOf("cart"), runtime.removed)
    }

    @Test
    fun aFormWhoseFieldsThrowIsIgnoredAndNeverThrows() {
        Bugeye.resetForTest(runtimePresent = true)
        val runtime = ToolsRuntime()
        Bugeye.attachRuntime(runtime)
        Bugeye.registerForm("broken", "Broken") { error("no fields today") }
        assertTrue(runtime.tools.isEmpty())
    }

    @Test
    fun resultsCarryTheirKindMessageAndBody() {
        val ok = FormResult.success("Moved", body = "{}")
        assertEquals(false, ok.isError)
        assertEquals("Moved", ok.message)
        assertEquals("{}", ok.body)
        val bad = FormResult.error("Not found")
        assertEquals(true, bad.isError)
        assertEquals(null, bad.body)
        assertEquals(null, FormResult.success().message)
    }

    @Test
    fun sectionIconsQueueReplayAndThenGoStraightThrough() {
        Bugeye.resetForTest(runtimePresent = true)
        Bugeye.registerSection("Account", BugeyeIcon.Person)
        Bugeye.registerSection("Orders", BugeyeIcon.Cart)
        Bugeye.registerSection("Orders", BugeyeIcon.Bell)
        Bugeye.registerSection("Gone", BugeyeIcon.Bug)
        Bugeye.registerSection("Gone")
        Bugeye.registerSection(" ", BugeyeIcon.Bug)
        val runtime = ToolsRuntime()
        Bugeye.attachRuntime(runtime)
        assertEquals(listOf("Account" to BugeyeIcon.Person, "Orders" to BugeyeIcon.Bell), runtime.icons)

        Bugeye.registerSection("Account")
        assertEquals("Account" to null, runtime.icons.last())
    }

    @Test
    fun withoutTheRuntimeSectionIconsAreDropped() {
        Bugeye.resetForTest(runtimePresent = false)
        Bugeye.registerSection("Account", BugeyeIcon.Person)
        val runtime = ToolsRuntime()
        Bugeye.attachRuntime(runtime)
        assertTrue(runtime.icons.isEmpty())
    }

    private class ToolsRuntime : BugeyeRuntime {
        val tools = mutableListOf<CustomTool>()
        val icons = mutableListOf<Pair<String, BugeyeIcon?>>()

        override fun setSectionIcon(title: String, icon: BugeyeIcon?) {
            icons += title to icon
        }
        val removed = mutableListOf<String>()

        override fun registerTool(tool: CustomTool) {
            tools.removeAll { it.id == tool.id }
            tools += tool
        }

        override fun unregisterTool(id: String) {
            removed += id
        }

        override fun configure(config: BugeyeConfig) = Unit
        override fun open(context: Context?) = Unit
        override fun close() = Unit
        override fun recordExchange(exchange: HttpExchange) = Unit
        override fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange) = Unit
        override fun resolveMock(method: String, url: String, headers: List<Pair<String, String>>): MockOutcome? = null
        override fun logEvent(
            name: String,
            properties: Map<String, Any?>,
            category: String?,
            source: String,
            meta: Map<String, Any?>,
            deliveries: List<EventDelivery>,
        ) = Unit
        override fun setGlobalProperties(properties: Map<String, Any?>) = Unit
        override fun logError(throwable: Throwable, outcome: ErrorOutcome, message: String?) = Unit
        override fun leaveBreadcrumb(message: String) = Unit
        override fun registerFlags(flags: List<Flag>) = Unit
        override fun isEnabled(key: String): Boolean = false
        override fun setFlag(key: String, enabled: Boolean) = Unit
        override fun addFlagsListener(listener: FlagsListener): AutoCloseable = AutoCloseable { }
        override fun setLinks(links: List<DevLink>) = Unit
        override fun recordWebVisit(
            title: String,
            requestedUrl: String,
            loadedUrl: String,
            authToken: String,
            payload: String?,
            attributes: Map<String, String>,
        ) = Unit
        override fun recordWebStorage(key: String, value: String, owner: Any?) = Unit
        override fun recordWebStorageCleared(owner: Any?) = Unit
        override fun recordWebNavigation(url: String, phase: NavigationPhase, owner: Any?) = Unit
        override fun recordLaunchSample(metric: LaunchMetric, durationMillis: Long) = Unit
    }
}
