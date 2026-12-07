package dev.bugeye.runtime.network

import dev.bugeye.network.HttpExchange.BodyCapture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotKeptBodyTest {

    @Test
    fun aMediaBodyKeptAsASizeNamesItsKind() {
        assertEquals("Image", BodyCapture.Binary(340_000, null, "not kept: image/png").notKeptKind())
        assertEquals("Video", BodyCapture.Binary(1, null, "not kept: video/mp4").notKeptKind())
    }

    @Test
    fun otherBinaryBodiesAreNotMedia() {
        assertNull(BodyCapture.Binary(10, "AA==", null).notKeptKind())
        assertNull(BodyCapture.Binary(10, null, "encoded: br").notKeptKind())
    }
}
