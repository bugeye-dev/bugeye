package dev.bugeye.runtime.tools

import dev.bugeye.tools.ActionTool
import dev.bugeye.tools.ChoiceTool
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
