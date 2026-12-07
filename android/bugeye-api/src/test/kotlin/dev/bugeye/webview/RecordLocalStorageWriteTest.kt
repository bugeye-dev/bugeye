package dev.bugeye.webview

import dev.bugeye.Bugeye
import dev.bugeye.BugeyeRuntime
import java.lang.reflect.Proxy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RecordLocalStorageWriteTest {

    private val writes = mutableListOf<Pair<String, String>>()

    private val runtime = Proxy.newProxyInstance(
        BugeyeRuntime::class.java.classLoader,
        arrayOf(BugeyeRuntime::class.java),
    ) { _, method, args ->
        if (method.name == "recordWebStorage") {
            synchronized(writes) { writes += (args[0] as String) to (args[1] as String) }
        }
        when (method.returnType) {
            Boolean::class.javaPrimitiveType -> false
            else -> null
        }
    } as BugeyeRuntime

    @Before
    fun attach() {
        Bugeye.resetForTest(runtimePresent = true)
        Bugeye.attachRuntime(runtime)
    }

    @After
    fun reset() = Bugeye.resetForTest(runtimePresent = true)

    @Test
    fun aJsonValueIsRecordedAsGiven() {
        WebViewTracker.trackStorageWrite(null, "settings", """{"theme":"dark"}""")
        assertEquals(listOf("settings" to """{"theme":"dark"}"""), writes)
    }

    @Test
    fun aNonJsonValueIsRecordedAsText() {
        WebViewTracker.trackStorageWrite(null, "token", "abc.def")
        assertEquals(listOf("token" to "abc.def"), writes)
    }

    @Test
    fun withoutTheRuntimeNothingIsRecorded() {
        Bugeye.resetForTest(runtimePresent = false)
        WebViewTracker.trackStorageWrite(null, "k", "v")
        Bugeye.attachRuntime(runtime)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun aCallOffTheMainThreadIsRecorded() {
        val thread = Thread { WebViewTracker.trackStorageWrite(null, "k", "v") }
        thread.start()
        thread.join()
        assertEquals(listOf("k" to "v"), writes)
    }
}
