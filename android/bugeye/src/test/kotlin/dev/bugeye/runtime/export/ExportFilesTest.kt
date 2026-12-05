package dev.bugeye.runtime.export

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExportFilesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dir get() = File(folder.root, "bugeye-exports")

    @Test
    fun eachExportGetsItsOwnFolderAndDiscardRemovesOnlyThatOne() {
        val a = ExportFiles.write(byteArrayOf(1), "a.bugeye", dir)
        val b = ExportFiles.write(byteArrayOf(2), "b.bugeye", dir)
        assertTrue(a.parentFile != b.parentFile)
        assertEquals(dir.canonicalPath, a.parentFile!!.parentFile!!.canonicalPath)
        ExportFiles.discard(a, dir)
        assertFalse(a.exists())
        assertFalse(a.parentFile!!.exists())
        assertTrue(b.exists())
    }

    @Test
    fun discardLeavesFilesOutsideTheExportFolderAlone() {
        val outside = folder.newFile("keep.txt")
        ExportFiles.discard(outside, dir)
        assertTrue(outside.exists())
        val deeper = File(dir, "x/y").also { it.mkdirs() }.let { File(it, "f").also { f -> f.writeText("1") } }
        ExportFiles.discard(deeper, dir)
        assertTrue("two levels down is not an export folder", deeper.exists())
    }

    @Test
    fun sweepAllRemovesEverythingLeftBehind() {
        ExportFiles.write(byteArrayOf(1), "a", dir)
        ExportFiles.write(byteArrayOf(1), "b", dir)
        ExportFiles.sweepAll(dir)
        assertTrue(dir.listFiles().isNullOrEmpty())
        ExportFiles.sweepAll(File(folder.root, "missing")) // no crash
    }

    @Test
    fun sweepOlderRemovesOnlyExportsPastTheAge() {
        val old = ExportFiles.write(byteArrayOf(1), "old", dir)
        val fresh = ExportFiles.write(byteArrayOf(1), "fresh", dir)
        val now = 1_000_000_000_000L
        old.parentFile!!.setLastModified(now - ExportFiles.MAX_AGE_MS - 1)
        fresh.parentFile!!.setLastModified(now - ExportFiles.MAX_AGE_MS + 5_000)
        ExportFiles.sweepOlder(dir, now)
        assertFalse(old.parentFile!!.exists())
        assertTrue(fresh.exists())
        assertEquals(10L * 60 * 1000, ExportFiles.MAX_AGE_MS)
    }
}
