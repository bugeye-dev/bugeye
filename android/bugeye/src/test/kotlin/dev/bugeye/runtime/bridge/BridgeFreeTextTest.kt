package dev.bugeye.runtime.bridge

import org.junit.Assert.assertEquals
import org.junit.Test

class BridgeFreeTextTest {

    @Test
    fun masksSensitivePairsAndBearerTokens() {
        assertEquals("failed token=••••", BridgeFreeText.mask("failed token=abc123"))
        assertEquals("password: ••••, user=ann", BridgeFreeText.mask("password: hunter2, user=ann"))
        assertEquals("sent Bearer ••••", BridgeFreeText.mask("sent Bearer abcdef123456"))
        assertEquals("call(api_key=••••)", BridgeFreeText.mask("call(api_key=zzz)"))
    }

    @Test
    fun leavesOrdinaryTextAlone() {
        val text = "NullPointerException at com.example.Foo.bar(Foo.kt:12) user=ann count=3"
        assertEquals(text, BridgeFreeText.mask(text))
    }

    @Test
    fun stillMasksJson() {
        assertEquals("{\"password\":\"••••\"}", BridgeFreeText.mask("{\"password\":\"x\"}"))
    }
}
