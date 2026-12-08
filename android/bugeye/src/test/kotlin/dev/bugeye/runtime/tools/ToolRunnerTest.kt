package dev.bugeye.runtime.tools

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRunnerTest {

    private val runner = ToolRunner()

    @Test
    fun returnsTheValue() = runBlocking {
        assertEquals(Outcome.Done("u_48213"), runner.run(ToolRunner.VALUE_LIMIT_MS) { "u_48213" })
        assertEquals(Outcome.Done(null), runner.run { null })
    }

    @Test
    fun aThrownErrorBecomesItsMessageOrItsType() = runBlocking {
        assertEquals(Outcome.Failed("No session"), runner.run { error("No session") })
        assertEquals(Outcome.Failed("IllegalArgumentException"), runner.run { throw IllegalArgumentException() })
        assertEquals(Outcome.Failed("StackOverflowError"), runner.run { throw StackOverflowError() })
    }

    @Test
    fun runsOffTheCallingThread() = runBlocking {
        val caller = Thread.currentThread()
        val outcome = runner.run { Thread.currentThread() }
        assertTrue((outcome as Outcome.Done).value !== caller)
    }

    @Test
    fun aValueThatOverrunsItsLimitTimesOutWithoutWaitingForIt() = runBlocking {
        val release = CountDownLatch(1)
        val started = System.nanoTime()
        val outcome = runner.run(limitMillis = 100) { release.await(10, TimeUnit.SECONDS) }
        val waitedMillis = (System.nanoTime() - started) / 1_000_000
        release.countDown()
        assertEquals(Outcome.TimedOut, outcome)
        assertTrue("waited $waitedMillis ms", waitedMillis < 2_000)
    }

    @Test
    fun withoutALimitItWaits() = runBlocking {
        assertEquals(Outcome.Done(42), runner.run { Thread.sleep(150).let { 42 } })
    }
}
