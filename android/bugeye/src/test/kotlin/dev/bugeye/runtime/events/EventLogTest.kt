package dev.bugeye.runtime.events

import dev.bugeye.events.EventEntry
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Test

class EventLogTest {

    private fun event(name: String) = EventEntry.plain(name, emptyMap(), emptyList())

    @Test
    fun keepsTheNewestFirstUpToTheCapacity() {
        val log = EventLog(capacity = 3)
        (1..5).forEach { log.add(event("e$it")) }
        assertEquals(listOf("e5", "e4", "e3"), log.events.value.map { it.declaredName })
    }

    @Test
    fun theLastPublishedListIsAlwaysTheNewestState() {
        // Many threads adding at once: whatever order they finish in, the published list has to
        // end up holding everything (a stale snapshot published late would lose entries).
        repeat(50) {
            val log = EventLog(capacity = 1_000)
            val go = CountDownLatch(1)
            val threads = (0 until 8).map { t ->
                thread {
                    go.await()
                    repeat(25) { n -> log.add(event("t$t-$n")) }
                }
            }
            go.countDown()
            threads.forEach { it.join() }
            assertEquals(200, log.events.value.size)
        }
    }

    @Test
    fun clearEmptiesThePublishedList() {
        val log = EventLog()
        log.add(event("a"))
        log.clear()
        assertEquals(0, log.events.value.size)
    }
}
