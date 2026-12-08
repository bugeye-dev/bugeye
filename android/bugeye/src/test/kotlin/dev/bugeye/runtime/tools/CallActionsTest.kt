package dev.bugeye.runtime.tools

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.tools.CallActionTool
import dev.bugeye.tools.CallInfo
import dev.bugeye.tools.FormField
import dev.bugeye.tools.FormTool
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallActionsTest {

    private val runner = ToolRunner()

    private fun exchange(
        responseCode: Int? = 200,
        requestBody: BodyCapture = BodyCapture.Absent,
        responseBody: BodyCapture = BodyCapture.Captured("{\"id\":42}", 9),
    ) = HttpExchange(
        id = 1,
        startedAtMillis = 0,
        method = "GET",
        url = "https://api.example.com/orders/42?x=1",
        host = "api.example.com",
        path = "/orders/42",
        requestHeaders = listOf("Accept" to "application/json", "X-Trace" to "a", "x-trace" to "b"),
        requestBody = requestBody,
        responseCode = responseCode,
        responseMessage = null,
        responseHeaders = listOf("set-cookie" to "a=1", "Set-Cookie" to "b=2", "Content-Type" to "application/json"),
        responseBody = responseBody,
        durationMillis = 10,
    )

    private val form =
        FormTool(
            "reschedule",
            "Reschedule",
            "Orders",
            "Submit",
            listOf(FormField(FormField.Kind.TEXT, "orderId", "Order")),
            null,
        )

    private fun action(id: String, form: String = "reschedule", matches: (CallInfo) -> Boolean) =
        CallActionTool(id, id, form, matches) { mapOf("orderId" to "42") }

    private fun board(vararg tools: dev.bugeye.tools.CustomTool) =
        ToolRegistry { }.apply { tools.forEach(::register) }.board.value

    @Test
    fun aCallReadsAsTheAppSentAndReceivedIt() {
        val call = CallActions.callInfo(exchange())
        assertEquals("GET", call.method)
        assertEquals("https://api.example.com/orders/42?x=1", call.url)
        assertEquals(200, call.status)
        assertEquals("a, b", call.requestHeaders["X-TRACE"])
        assertEquals("a=1, b=2", call.responseHeaders["set-cookie"])
        assertEquals("application/json", call.responseHeaders["content-type"])
        assertNull(call.requestBody)
        assertEquals("{\"id\":42}", call.responseBody)
        assertFalse(call.bodyTruncated)
    }

    @Test
    fun noResponseHasNoStatusAndBinaryOrCutBodiesSaySo() {
        val call = CallActions.callInfo(
            exchange(
                responseCode = null,
                requestBody = BodyCapture.Binary(4, "AAAA"),
                responseBody = BodyCapture.Truncated("{\"items\":[", 2_000_000),
            ),
        )
        assertNull(call.status)
        assertNull(call.requestBody)
        assertEquals("{\"items\":[", call.responseBody)
        assertTrue(call.bodyTruncated)
        assertTrue(CallActions.callInfo(exchange(responseBody = BodyCapture.TooLarge(9_000_000))).bodyTruncated)
    }

    @Test
    fun onlyMatchingActionsWhoseFormExistsShow() = runBlocking {
        val board = board(
            form,
            action("yes") { it.url.contains("/orders/") },
            action("no") { false },
            action("no-form", form = "missing") { true },
            action("throws") { error("bad matcher") },
            action("slow") { Thread.sleep(800).let { true } },
        )
        val shown = CallActions.matching(board, CallActions.callInfo(exchange()), runner)
        assertEquals(listOf("yes"), shown.map { it.id })
    }

    @Test
    fun prefillValuesOrTheErrorToShow() = runBlocking {
        val call = CallActions.callInfo(exchange())
        val ok = CallActions.prefill(PrefillRequest(action("a") { true }, call), runner)
        assertEquals(mapOf("orderId" to "42"), ok.values)
        assertNull(ok.error)

        val throwing = CallActionTool("b", "B", "reschedule", { true }) { error("No order id in the body") }
        val failed = CallActions.prefill(PrefillRequest(throwing, call), runner)
        assertTrue(failed.values.isEmpty())
        assertEquals("No order id in the body", failed.error)
    }

    @Test
    fun aNullPrefillFromJavaIsEmpty() = runBlocking {
        val nullish = JavaNulls.prefill()
        val result = CallActions.prefill(
            PrefillRequest(
                CallActionTool("c", "C", "reschedule", {
                    true
                }, nullish),
                CallActions.callInfo(exchange()),
            ),
            runner,
        )
        assertEquals(emptyMap<String, String>(), result.values)
    }
}
