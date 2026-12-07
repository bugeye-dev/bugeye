package dev.bugeye.runtime.theme

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipWriteTest {

    @Test
    fun aBigBodyIsCutAndTheUserIsTold() {
        var clip = ""
        val notes = mutableListOf<String>()
        writeClip("x".repeat(600_000), { clip = it }, { notes += it })
        assertEquals(CLIPBOARD_CHAR_LIMIT, clip.length)
        assertEquals(listOf(CLIPBOARD_CUT_NOTE), notes)
    }

    @Test
    fun aSmallBodyIsCopiedWhole() {
        var clip = ""
        val notes = mutableListOf<String>()
        writeClip("hello", { clip = it }, { notes += it })
        assertEquals("hello", clip)
        assertTrue(notes.isEmpty())
    }

    @Test
    fun aClipboardThatThrowsDoesNotReachTheHost() {
        val notes = mutableListOf<String>()
        writeClip("x".repeat(10), { throw RuntimeException(IOException("too large")) }, { notes += it })
        assertTrue(notes.isEmpty())
    }
}
