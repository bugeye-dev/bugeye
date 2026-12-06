package dev.bugeye.runtime.export

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.export.ExportFixtures.exchange
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs alone in a 192 MB heap (the `harStreamingHeapTest` task), so building the whole HAR would fail. */
class HarStreamingHeapTest {

    /** 2,000 calls with 512 KiB bodies pass a 192 MB test heap only if entries are written one by one. */
    @Test
    fun aGigabyteOfTrafficStreamsInASmallHeap() {
        val count = 2_000
        val body = "{\"data\":\"" + "x".repeat(512 * 1024 - 20) + "\"}"
        val calls = object : AbstractList<HttpExchange>() {
            override val size get() = count
            override fun get(index: Int) = exchange(
                index.toLong(),
                at = ExportFixtures.BASE + (count - index),
                responseBody = BodyCapture.Captured(String(body.toCharArray()), body.length.toLong()),
            )
        }
        var chars = 0L
        val sink = object : java.io.Writer() {
            override fun write(buffer: CharArray, offset: Int, length: Int) {
                chars += length
            }
            override fun flush() = Unit
            override fun close() = Unit
        }
        val maxHeap = Runtime.getRuntime().maxMemory()
        HarExporter(masked = false, "9.9").write(calls, sink)
        assertTrue("wrote only $chars chars", chars > count * 512L * 1024)
        assertTrue("heap $maxHeap is not smaller than the output $chars", maxHeap < chars / 4)
    }
}
