package dev.bugeye.runtime.tools

import dev.bugeye.tools.ActionTool
import dev.bugeye.tools.ChoiceTool
import dev.bugeye.tools.FormField
import dev.bugeye.tools.FormResult
import dev.bugeye.tools.FormSubmit
import dev.bugeye.tools.FormTool
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSessionTest {

    private val now = ToolSession(ToolRunner(Dispatchers.Unconfined), CoroutineScope(Dispatchers.Unconfined))

    private fun action(id: String = "log-out", run: () -> String?) =
        ActionTool(id, "Log out", "Account", confirm = null, destructive = false, run = run)

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out" }
            Thread.sleep(5)
        }
    }

    @Test
    fun anActionShowsWhatItReturnsOrDone() {
        now.run(action { "Logged out" })
        assertEquals(ToolResult.Success("Logged out"), now.results["log-out"])
        now.run(action { null })
        assertEquals(ToolResult.Success("Done"), now.results["log-out"])
    }

    @Test
    fun aThrowingActionShowsItsErrorOnTheItem() {
        now.run(action { throw IllegalStateException("No session") })
        assertEquals(ToolResult.Failure("No session"), now.results["log-out"])
        assertTrue(now.runs.isEmpty())
    }

    @Test
    fun aRunningActionIgnoresFurtherTapsAndIsMarkedSlowAfterAWhile() {
        val session = ToolSession(ToolRunner(), CoroutineScope(Dispatchers.Default), slowAfterMillis = 50)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val slow = action {
            calls.incrementAndGet()
            release.await(5, TimeUnit.SECONDS)
            "ok"
        }
        session.run(slow)
        session.run(slow)
        waitFor { session.runs["log-out"]?.slow == true }
        session.run(slow)
        release.countDown()
        waitFor { session.results["log-out"] != null }
        assertEquals(1, calls.get())
        assertTrue(session.runs.isEmpty())
    }

    @Test
    fun aResultThatLandsAfterItsSectionClosedIsDropped() {
        val session = ToolSession(ToolRunner(), CoroutineScope(Dispatchers.Default))
        val release = CountDownLatch(1)
        session.run(action { release.await(5, TimeUnit.SECONDS).let { "late" } })
        session.clearResults()
        release.countDown()
        waitFor { session.runs.isEmpty() }
        assertNull(session.results["log-out"])
    }

    private fun form(submit: FormSubmit?) = FormTool(
        "reschedule",
        "Reschedule",
        "Orders",
        "Submit",
        listOf(FormField(FormField.Kind.TEXT, "orderId", "Order", default = "1")),
        submit,
    )

    @Test
    fun aFormShowsItsResultWithItsBody() {
        val form = form { values -> FormResult.success("Moved ${values["orderId"]}", body = "{\"ok\":true}") }
        now.submit(form, mapOf("orderId" to "42"))
        assertEquals(ToolResult.Success("Moved 42", "{\"ok\":true}"), now.results["reschedule"])
        now.submit(form { FormResult.error("Not found", body = "{}") }, emptyMap())
        assertEquals(ToolResult.Failure("Not found", "{}"), now.results["reschedule"])
        now.submit(form { FormResult.success() }, emptyMap())
        assertEquals(ToolResult.Success("Done"), now.results["reschedule"])
    }

    @Test
    fun aThrowingNullOrMissingSubmitIsAnErrorWithNoBody() {
        now.submit(form { throw IllegalStateException("Order is locked") }, emptyMap())
        assertEquals(ToolResult.Failure("Order is locked"), now.results["reschedule"])
        now.submit(form(JavaNulls.submit()), emptyMap())
        assertEquals(ToolResult.Failure("onSubmit returned null"), now.results["reschedule"])
        now.submit(form(null), emptyMap())
        assertEquals(ToolResult.Failure("This form has no onSubmit"), now.results["reschedule"])
    }

    @Test
    fun formValuesStayUntilAPrefillResetsThem() {
        val form = form { FormResult.success() }
        val first = now.values(form)
        assertEquals("1", first["orderId"])
        first["orderId"] = "7"
        assertEquals("7", now.values(form)["orderId"])
        assertEquals("42", now.values(form, mapOf("orderId" to "42"), reset = true)["orderId"])
        assertEquals("1", now.values(form, emptyMap(), reset = true)["orderId"])
    }

    @Test
    fun aThrowingSelectShowsItsErrorAndALaterPickClearsIt() {
        var fail = true
        val env = ChoiceTool("env", "Environment", "App", listOf("Prod", "Staging"), null, { "Prod" }) {
            if (fail) throw UnsupportedOperationException()
        }
        now.select(env, "Staging")
        assertEquals(ToolResult.Failure("UnsupportedOperationException"), now.results["env"])
        fail = false
        now.select(env, "Prod")
        assertFalse("env" in now.results)
    }
}
