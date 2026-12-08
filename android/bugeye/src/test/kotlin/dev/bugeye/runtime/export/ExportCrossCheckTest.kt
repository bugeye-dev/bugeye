package dev.bugeye.runtime.export

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Writes an export for `spec/tools/validate.py --documents` when `bugeye.export.dir` is set. */
class ExportCrossCheckTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun writesTheDocumentsForTheSpecValidator() {
        val exporter =
            SessionExporter(ExportFixtures.app, ExportFixtures.device, File(folder.root, "out"), clock = {
                ExportFixtures.BASE
            })
        val bundle = exporter.export(
            ExportFixtures.snapshot().copy(appData = ExportFixtures.appData()),
            SessionExportOptions(notes = "cross-check", screenshotPng = byteArrayOf(0x89.toByte(), 0x50)),
        )
        val (names, contents) = ExportFixtures.entries(bundle)

        assertEquals("manifest.json", names.first())
        val har = ExportFixtures.json(contents.getValue("network.har")).getJSONObject("log")
        assertEquals(8, har.getJSONArray("entries").length())
        assertEquals("bugeye/session", ExportFixtures.json(contents.getValue("manifest.json")).getString("format"))
        assertEquals("bugeye/events", ExportFixtures.json(contents.getValue("events.json")).getString("format"))
        assertEquals("bugeye/mock-rules", ExportFixtures.json(contents.getValue("mock-rules.json")).getString("format"))
        assertEquals("bugeye/app-data", ExportFixtures.json(contents.getValue("app-data.json")).getString("format"))

        val path = System.getProperty("bugeye.export.dir")
        if (path.isNullOrEmpty()) return
        val directory = File(path)
        directory.deleteRecursively()
        assertTrue(directory.mkdirs())
        for ((name, bytes) in contents) if (name != "screenshot.png") File(directory, name).writeBytes(bytes)
        File(directory, "network-unmasked.har").writeText(HarExporter(masked = false).text(ExportFixtures.exchanges()))
        File(directory, "mock-rules-unmasked.json").writeText(
            dev.bugeye.runtime.mocking.MockRulesTransfer.exportText(ExportFixtures.rules(), masked = false),
        )
        bundle.copyTo(File(directory, bundle.name))
    }
}
