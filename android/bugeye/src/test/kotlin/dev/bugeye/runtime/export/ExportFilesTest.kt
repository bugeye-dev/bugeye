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

    private val now = 1_000_000_000_000L

    private fun export(name: String, ageMs: Long, masked: Boolean): File =
        ExportFiles.write(byteArrayOf(1), name, dir, masked).also { it.parentFile!!.setLastModified(now - ageMs) }

    @Test
    fun maskedExportsGoAfterTenMinutesAndOnesWithSecretsAfterTwo() {
        assertEquals(10L * 60 * 1000, ExportFiles.MAX_AGE_MS)
        assertEquals(2L * 60 * 1000, ExportFiles.UNMASKED_MAX_AGE_MS)
        val maskedOld = export("a", ExportFiles.MAX_AGE_MS + 1, masked = true)
        val maskedFresh = export("b", ExportFiles.MAX_AGE_MS - 5_000, masked = true)
        val secretOld = export("c", ExportFiles.UNMASKED_MAX_AGE_MS + 1, masked = false)
        val secretFresh = export("d", ExportFiles.UNMASKED_MAX_AGE_MS - 5_000, masked = false)
        ExportFiles.sweep(dir, now)
        assertFalse(maskedOld.parentFile!!.exists())
        assertTrue(maskedFresh.exists())
        assertFalse(secretOld.parentFile!!.exists())
        assertTrue(secretFresh.exists())
    }

    @Test
    fun aSweepAfterARelaunchKeepsWhatIsStillYoung() {
        val reading = export("reading", 30_000, masked = false)
        val stale = export("stale", 5L * 60 * 1000, masked = false)
        ExportFiles.sweep(dir, now)
        assertTrue(reading.exists())
        assertFalse(stale.exists())
        ExportFiles.sweep(File(folder.root, "missing"), now)
    }

    @Test
    fun lifecycleSweepsUseTheInjectedClock() {
        val file = ExportFiles.write(byteArrayOf(1), "x", dir, masked = false)
        val written = file.parentFile!!.lastModified()
        val before = ExportLifecycle.clock
        try {
            ExportLifecycle.clock = { written + 60_000 }
            ExportLifecycle.sweepNow(dir)
            assertTrue(file.exists())
            ExportLifecycle.clock = { written + ExportFiles.UNMASKED_MAX_AGE_MS + 1 }
            ExportLifecycle.sweepNow(dir)
            assertFalse(file.exists())
        } finally {
            ExportLifecycle.clock = before
        }
    }

    @Test
    fun theChooserIsStartedOnlyWhileTheToolsAreVisible() {
        var launched = 0
        assertEquals(
            FinishResult.WaitingForScreen,
            finishSharing(visible = false) {
                launched++
                null
            },
        )
        assertEquals(0, launched)
        assertEquals(
            FinishResult.Launched,
            finishSharing(visible = true) {
                launched++
                null
            },
        )
        assertEquals(1, launched)
        assertEquals(
            FinishResult.Failed("No app can receive the file."),
            finishSharing(true) {
                "No app can receive the file."
            },
        )
        assertEquals("Open the tools to finish sharing", OPEN_TO_FINISH_TEXT)
    }
}
