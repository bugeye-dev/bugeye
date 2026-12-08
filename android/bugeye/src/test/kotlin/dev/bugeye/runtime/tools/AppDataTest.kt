package dev.bugeye.runtime.tools

import dev.bugeye.tools.ActionTool
import dev.bugeye.tools.ChoiceTool
import dev.bugeye.tools.CustomTool
import dev.bugeye.tools.InfoTool
import dev.bugeye.tools.SessionDataTool
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDataTest {

    private val runner = ToolRunner()
    private val secretReads = AtomicInteger()

    private fun board(vararg tools: CustomTool) = ToolRegistry { }.apply { tools.forEach(::register) }.board.value

    private fun collect(masked: Boolean, vararg tools: CustomTool) = runBlocking {
        AppData.collect(board(*tools), runner, masked)
    }

    private val all = arrayOf<CustomTool>(
        InfoTool("user-id", "User ID", "Account", secret = false) { "u_48213" },
        InfoTool("push", "Push token", "Account", secret = false) { "fcm-raw" },
        InfoTool("device", "Device key", "Account", secret = true) {
            secretReads.incrementAndGet()
            "k-raw"
        },
        InfoTool("region", "Region", "App", secret = false) { Thread.sleep(2_500).let { "late" } },
        InfoTool("plan", "Plan", "App", secret = false) { error("not signed in") },
        InfoTool("nothing", "Nothing", "App", secret = false) { null },
        ChoiceTool("env", "Environment", "App", listOf("Prod", "Staging"), null, { "Staging" }) { },
        SessionDataTool("cart", "Cart", "application/json") { "{\"items\":2,\"accessToken\":\"abc\"}" },
        SessionDataTool("empty", "Empty", "application/json") { null },
        SessionDataTool("feed", "Feed", "application/json") { "x".repeat(AppData.MAX_DATA_BYTES + 1) },
        SessionDataTool("broken", "Broken", "text/plain") { throw IllegalStateException() },
        ActionTool("log-out", "Log out", "Account", null, false) { null },
    )

    @Test
    fun nothingExportableMeansNoFile() {
        assertNull(collect(true, ActionTool("log-out", "Log out", "Account", null, false) { null }))
        assertNull(collect(true))
    }

    @Test
    fun aMaskedExportMasksSecretsAndSensitiveNamesAndBodies() {
        val data = collect(true, *all)!!
        val info = data.info.associateBy { it.id }
        assertEquals("u_48213", info.getValue("user-id").value)
        assertFalse(info.getValue("user-id").masked)
        assertEquals("••••", info.getValue("push").value)
        assertTrue(info.getValue("push").masked)
        assertEquals("••••", info.getValue("device").value)
        assertTrue(info.getValue("device").masked)
        assertEquals(0, secretReads.get())
        val cart = data.data.single { it.id == "cart" }
        assertEquals("{\"items\":2,\"accessToken\":\"••••\"}", cart.body)
    }

    @Test
    fun anUnmaskedExportStillNeverCarriesASecret() {
        val data = collect(false, *all)!!
        val info = data.info.associateBy { it.id }
        assertEquals("fcm-raw", info.getValue("push").value)
        assertFalse(info.getValue("push").masked)
        assertEquals("••••", info.getValue("device").value)
        assertTrue(info.getValue("device").masked)
        assertEquals(0, secretReads.get())
        assertTrue(data.data.single { it.id == "cart" }.body!!.contains("abc"))
    }

    @Test
    fun failuresAreNullWithTheirReason() {
        val data = collect(true, *all)!!
        val info = data.info.associateBy { it.id }
        assertNull(info.getValue("region").value)
        assertEquals("timeout", info.getValue("region").error)
        assertEquals("failed", info.getValue("plan").error)
        assertNull(info.getValue("nothing").value)
        assertNull(info.getValue("nothing").error)
        val bodies = data.data.associateBy { it.id }
        assertFalse("empty" in bodies)
        assertNull(bodies.getValue("feed").body)
        assertEquals("too-large", bodies.getValue("feed").error)
        assertEquals("failed", bodies.getValue("broken").error)
        assertEquals("Staging", data.choices.single().value)
    }

    @Test
    fun theDocumentKeepsEveryArrayAndWritesNullValues() {
        val json =
            JSONObject(
                AppDataSnapshot(
                    listOf(AppDataSnapshot.Entry("a", "App", "A", null)),
                    emptyList(),
                    emptyList(),
                ).document().toString(),
            )
        assertEquals(0, json.getJSONArray("choices").length())
        assertEquals(0, json.getJSONArray("data").length())
        val entry = json.getJSONArray("info").getJSONObject(0)
        assertTrue(entry.has("value"))
        assertTrue(entry.isNull("value"))
        assertFalse(entry.has("masked"))
        assertFalse(entry.has("error"))
    }

    @Test
    fun sizeIsCountedInUtf8() {
        assertEquals(3, AppData.utf8Length("abc"))
        assertEquals(2, AppData.utf8Length("é"))
        assertEquals(3, AppData.utf8Length("•"))
        assertEquals(4, AppData.utf8Length("🔑"))
        assertEquals("a🔑é•".toByteArray().size, AppData.utf8Length("a🔑é•"))
    }
}
