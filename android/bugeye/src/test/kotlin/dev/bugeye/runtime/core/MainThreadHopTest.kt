package dev.bugeye.runtime.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MainThreadHopTest {

    /** A thread standing in for the main thread; everything posted to it runs there, in order. */
    private val main = Executors.newSingleThreadExecutor { task -> Thread(task, "fake-main").also { it.isDaemon = true } }
    private var mainThread: Thread? = null

    init {
        main.submit { mainThread = Thread.currentThread() }.get()
    }

    private val hop = MainThreadHop(
        isMainThread = { Thread.currentThread() === mainThread },
        post = { block -> main.execute(block) },
    )

    @Test
    fun aCallFromABackgroundThreadRunsOnTheMainThread() {
        val ranOn = arrayOfNulls<Thread>(1)
        val done = CountDownLatch(1)
        val caller = Thread {
            hop.run {
                ranOn[0] = Thread.currentThread()
                done.countDown()
            }
        }.also { it.start() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        caller.join()
        assertTrue(ranOn[0] === mainThread)
    }

    @Test
    fun aCallOnTheMainThreadRunsAtOnce() {
        val order = mutableListOf<String>()
        main.submit {
            hop.run { order += "inside" }
            order += "after"
        }.get(5, TimeUnit.SECONDS)
        assertEquals(listOf("inside", "after"), order)
    }
}
