package dev.bugeye.runtime.tools

import dev.bugeye.tools.ActionTool
import dev.bugeye.tools.CustomTool
import dev.bugeye.tools.FormField
import dev.bugeye.tools.FormResult
import dev.bugeye.tools.FormTool
import dev.bugeye.tools.InfoTool
import dev.bugeye.tools.SessionDataTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRegistryTest {

    private val warnings = mutableListOf<String>()
    private val registry = ToolRegistry(warnings::add)

    private fun info(id: String, section: String = "App", title: String = id) =
        InfoTool(id, title, section, secret = false) { "v" }

    private fun ids(): List<String> = registry.board.value.tools.map(CustomTool::id)

    private fun sections(): List<Pair<String, List<String>>> =
        registry.board.value.sections.map { section -> section.title to section.items.map { it.id } }

    @Test
    fun idsFollowTheSpecPattern() {
        listOf("user-id", "a", "env.base_url", "0", "a".repeat(64)).forEach {
            assertTrue(it, ToolRegistry.isValidId(it))
        }
        listOf("", "User", "-x", ".x", "_x", "a b", "a/b", "a".repeat(65), "ü").forEach {
            assertFalse(it, ToolRegistry.isValidId(it))
        }
    }

    @Test
    fun anInvalidIdIsIgnoredWithAWarning() {
        registry.register(info("User ID"))
        assertTrue(ids().isEmpty())
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().contains("User ID"))
    }

    @Test
    fun registeringAnIdAgainReplacesItInPlace() {
        registry.register(info("a"))
        registry.register(info("b"))
        registry.register(info("c"))
        registry.register(info("b", title = "B again"))
        assertEquals(listOf("a", "b", "c"), ids())
        assertEquals("B again", registry.board.value.find("b")!!.title)
    }

    @Test
    fun unregisterRemovesAndAnUnknownIdIsANoOp() {
        registry.register(info("a"))
        registry.register(info("b"))
        val before = registry.board.value
        registry.unregister("missing")
        assertTrue(before === registry.board.value)
        registry.unregister("a")
        assertEquals(listOf("b"), ids())
        assertNull(registry.board.value.find("a"))
    }

    @Test
    fun sectionsKeepTheOrderOfTheirFirstRegistration() {
        registry.register(info("a", "Account"))
        registry.register(info("b", "App"))
        registry.register(info("c", "Account"))
        assertEquals(listOf("Account" to listOf("a", "c"), "App" to listOf("b")), sections())

        // Account keeps its place while it still has an item.
        registry.unregister("a")
        assertEquals(listOf("Account" to listOf("c"), "App" to listOf("b")), sections())

        // Its last item gone, it disappears; reused, it comes back at the end.
        registry.unregister("c")
        assertEquals(listOf("App" to listOf("b")), sections())
        registry.register(info("d", "Account"))
        assertEquals(listOf("App" to listOf("b"), "Account" to listOf("d")), sections())
    }

    @Test
    fun movingAnItemToAnotherSectionKeepsItsPositionInTheList() {
        registry.register(info("a", "One"))
        registry.register(info("b", "Two"))
        registry.register(info("a", "Two"))
        assertEquals(listOf("Two" to listOf("a", "b")), sections())
    }

    @Test
    fun toolsWithoutASectionHaveNoPage() {
        registry.register(SessionDataTool("cart", "Cart", "application/json") { "{}" })
        registry.register(ActionTool("run", "Run", "App", confirm = null, destructive = false) { null })
        assertEquals(listOf("cart", "run"), ids())
        assertEquals(listOf("App" to listOf("run")), sections())
    }

    @Test
    fun badFormFieldsAreDroppedWithAWarning() {
        val fields = listOf(
            FormField(FormField.Kind.TEXT, "order-id", "Order"),
            FormField(FormField.Kind.TEXT, "Order ID", "Bad key"),
            FormField(FormField.Kind.NUMBER, "order-id", "Twice"),
            FormField(FormField.Kind.CHOICE, "type", "No options"),
            FormField(FormField.Kind.TOGGLE, "rush", "Rush", default = "false"),
        )
        registry.register(FormTool("move", "Move", "App", "Submit", fields) { FormResult.success() })
        val form = registry.board.value.find("move") as FormTool
        assertEquals(listOf("order-id", "rush"), form.fields.map { it.key })
        assertEquals(3, warnings.size)
    }
}
