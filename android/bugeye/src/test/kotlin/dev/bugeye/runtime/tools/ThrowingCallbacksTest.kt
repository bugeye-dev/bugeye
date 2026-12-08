package dev.bugeye.runtime.tools

import dev.bugeye.tools.ActionTool
import dev.bugeye.tools.CallActionTool
import dev.bugeye.tools.ChoiceTool
import dev.bugeye.tools.FormField
import dev.bugeye.tools.FormTool
import dev.bugeye.tools.InfoTool
import dev.bugeye.tools.SessionDataTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every block's app code throws, an Error included; none of it may reach the caller. */
class ThrowingCallbacksTest {

    private val throwables = listOf<() -> Throwable>(
        { IllegalStateException("boom") },
        { StackOverflowError() },
        { OutOfMemoryError("app ran out") },
        { RuntimeException() },
    )

    private val runner = ToolRunner(Dispatchers.Unconfined)
    private val session = ToolSession(runner, CoroutineScope(Dispatchers.Unconfined))
    private val call = CallActions.callInfo(
        dev.bugeye.network.HttpExchange(
            1, 0, "GET", "https://example.com/get", "example.com", "/get", emptyList(),
            dev.bugeye.network.HttpExchange.BodyCapture.Absent, 200, "OK", emptyList(),
            dev.bugeye.network.HttpExchange.BodyCapture.Absent, 5,
        ),
    )

    @Test
    fun info() = runBlocking {
        for (make in throwables) {
            val value = runner.read(InfoTool("i", "I", "App", false) { throw make() }.value)
            assertTrue(value is ToolValue.Failed)
        }
    }

    @Test
    fun action() {
        for (make in throwables) {
            session.run(ActionTool("a", "A", "App", null, false) { throw make() })
            assertTrue(session.results["a"] is ToolResult.Failure)
        }
    }

    @Test
    fun choice() = runBlocking {
        for (make in throwables) {
            val choice = ChoiceTool("c", "C", "App", listOf("x"), null, { throw make() }) { throw make() }
            assertTrue(runner.read(choice.current) is ToolValue.Failed)
            session.select(choice, "x")
            assertTrue(session.results["c"] is ToolResult.Failure)
        }
    }

    @Test
    fun form() {
        for (make in throwables) {
            session.submit(
                FormTool("f", "F", "App", "Submit", listOf(FormField(FormField.Kind.TEXT, "k", "K"))) {
                    throw make()
                },
                emptyMap(),
            )
            assertTrue(session.results["f"] is ToolResult.Failure)
            assertEquals(null, session.results["f"]!!.body)
        }
    }

    @Test
    fun callAction() = runBlocking {
        val form = FormTool("f", "F", "App", "Submit", emptyList(), null)
        for (make in throwables) {
            val action = CallActionTool("ca", "CA", "f", { throw make() }) { throw make() }
            val board = ToolRegistry { }.apply {
                register(form)
                register(action)
            }.board.value
            assertTrue(CallActions.matching(board, call, runner).isEmpty())
            assertTrue(CallActions.prefill(PrefillRequest(action, call), runner).error != null)
        }
    }

    @Test
    fun sessionData() = runBlocking {
        for (make in throwables) {
            val board = ToolRegistry { }.apply {
                register(SessionDataTool("d", "D", "application/json") { throw make() })
                register(InfoTool("i", "I", "App", false) { throw make() })
                register(ChoiceTool("c", "C", "App", listOf("x"), null, { throw make() }) { })
            }.board.value
            val data = AppData.collect(board, runner, masked = true)!!
            assertEquals("failed", data.data.single().error)
            assertEquals("failed", data.info.single().error)
            assertEquals("failed", data.choices.single().error)
        }
    }
}
