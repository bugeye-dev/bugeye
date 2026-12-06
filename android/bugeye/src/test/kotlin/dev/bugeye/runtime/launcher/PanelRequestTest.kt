package dev.bugeye.runtime.launcher

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class PanelRequestTest {

    @After
    fun reset() {
        PanelRequest.pending = null
    }

    @Test
    fun aRequestIsTakenOnce() {
        PanelRequest.pending = FailureTarget.Call(4)
        assertEquals(FailureTarget.Call(4), PanelRequest.take())
        assertNull(PanelRequest.take())
    }
}
