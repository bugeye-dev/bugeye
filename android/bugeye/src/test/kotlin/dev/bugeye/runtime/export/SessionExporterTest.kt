package dev.bugeye.runtime.export

import java.io.File
import java.util.concurrent.CancellationException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SessionExporterTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val out get() = File(folder.root, "out")

    private fun exporter() = SessionExporter(ExportFixtures.app, ExportFixtures.device, out, clock = {
        ExportFixtures.BASE
    })

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)

    @Test
    fun bundleHoldsTheManifestFirstThenEveryDocumentAtTheRoot() {
        val file = exporter().export(ExportFixtures.snapshot(), SessionExportOptions(screenshotPng = png))
        val (names, contents) = ExportFixtures.entries(file)
        assertEquals(
            listOf(
                "manifest.json", "crashes.jsonl", "events.json", "flags.json", "launch-stats.json", "mock-rules.json",
                "network.har", "screenshot.png", "web-trail.json",
            ),
            names,
        )
        assertEquals(png.toList(), contents.getValue("screenshot.png").toList())
        assertEquals("bugeye/session", ExportFixtures.json(contents.getValue("manifest.json")).getString("format"))
    }

    @Test
    fun appDataIsWrittenAndListedOnlyWhenTheAppRegisteredSome() {
        val file = exporter().export(
            ExportFixtures.snapshot().copy(appData = ExportFixtures.appData()),
            SessionExportOptions(),
        )
        val (names, contents) = ExportFixtures.entries(file)
        assertTrue("app-data.json" in names)
        val files = ExportFixtures.json(contents.getValue("manifest.json")).getJSONArray("files")
        assertTrue((0 until files.length()).any { files.getString(it) == "app-data.json" })
        val document = ExportFixtures.json(contents.getValue("app-data.json"))
        assertEquals("bugeye/app-data", document.getString("format"))
        assertEquals(1, document.getInt("version"))
        val info = document.getJSONArray("info")
        assertEquals("u_48213", info.getJSONObject(0).getString("value"))
        assertEquals("••••", info.getJSONObject(1).getString("value"))
        assertTrue(info.getJSONObject(1).getBoolean("masked"))
        assertTrue(info.getJSONObject(2).isNull("value"))
        assertEquals("failed", info.getJSONObject(2).getString("error"))
        assertEquals("Staging", document.getJSONArray("choices").getJSONObject(0).getString("value"))
        assertFalse(String(contents.getValue("app-data.json")).contains("WINTER24"))
        assertFalse(String(contents.getValue("app-data.json")).contains("APA91"))

        val without = ExportFixtures.entries(exporter().export(ExportFixtures.snapshot(), SessionExportOptions())).first
        assertFalse("app-data.json" in without)
    }

    @Test
    fun manifestFields() {
        val file = exporter().export(ExportFixtures.snapshot(), SessionExportOptions(notes = "  login hangs  "))
        val manifest = ExportFixtures.json(ExportFixtures.entries(file).second.getValue("manifest.json"))
        assertEquals(1, manifest.getInt("version"))
        assertEquals(ExportFixtures.BASE, manifest.getLong("createdAt"))
        assertEquals(BugeyeBuild.VERSION, manifest.getString("bugeyeVersion"))
        assertFalse(manifest.getString("bugeyeVersion").endsWith("-SNAPSHOT"))
        val app = manifest.getJSONObject("app")
        assertEquals("com.example.shop", app.getString("id"))
        assertEquals("Shop", app.getString("name"))
        assertEquals("2.1", app.getString("version"))
        assertEquals("77", app.getString("build"))
        val device = manifest.getJSONObject("device")
        assertEquals("android", device.getString("platform"))
        assertEquals("15", device.getString("osVersion"))
        assertEquals("Pixel 9", device.getString("model"))
        assertEquals("en-IN", device.getString("locale"))
        assertEquals("Asia/Kolkata", device.getString("timeZone"))
        assertEquals("login hangs", manifest.getString("notes"))
        val files = manifest.getJSONArray("files")
        assertEquals(
            listOf(
                "crashes.jsonl",
                "events.json",
                "flags.json",
                "launch-stats.json",
                "mock-rules.json",
                "network.har",
                "web-trail.json",
            ),
            (0 until files.length()).map { files.getString(it) },
        )
    }

    @Test
    fun notesAndScreenshotAreOptional() {
        val manifest = ExportFixtures.json(
            ExportFixtures.entries(
                exporter().export(ExportFixtures.snapshot(), SessionExportOptions(notes = "   ")),
            ).second.getValue("manifest.json"),
        )
        assertFalse(manifest.has("notes"))
        assertFalse(manifest.getJSONArray("files").toString().contains("screenshot"))
    }

    @Test
    fun maskedReflectsTheSecretsToggleAndMasksTheDocuments() {
        val masked = ExportFixtures.entries(exporter().export(ExportFixtures.snapshot(), SessionExportOptions())).second
        assertTrue(ExportFixtures.json(masked.getValue("manifest.json")).getBoolean("masked"))
        for (secret in listOf("hunter2", "eyJabc", "tok-1")) {
            assertFalse(secret, String(masked.getValue("network.har")).contains(secret))
            assertFalse(secret, String(masked.getValue("events.json")).contains(secret))
            assertFalse(secret, String(masked.getValue("mock-rules.json")).contains(secret))
        }
        val rules = ExportFixtures.json(masked.getValue("mock-rules.json")).getJSONArray("rules")
        assertTrue(
            rules.getJSONObject(0).getJSONObject("action").getString("body").contains("\"access_token\":\"••••\""),
        )

        val open = ExportFixtures.entries(
            exporter().export(ExportFixtures.snapshot(), SessionExportOptions(includeSecrets = true)),
        ).second
        assertFalse(ExportFixtures.json(open.getValue("manifest.json")).getBoolean("masked"))
        assertTrue(String(open.getValue("network.har")).contains("hunter2"))
        assertTrue(String(open.getValue("events.json")).contains("tok-1"))
        assertTrue(String(open.getValue("mock-rules.json")).contains("eyJabc"))
    }

    @Test
    fun theWebTrailNeverCarriesTokensEvenWithSecretsOn() {
        val open = ExportFixtures.entries(
            exporter().export(ExportFixtures.snapshot(), SessionExportOptions(includeSecrets = true)),
        ).second
        val trail = String(open.getValue("web-trail.json"))
        assertFalse(trail.contains("SECRET-TOKEN"))
        assertFalse(trail.contains("4111"))
        assertFalse(trail.contains("t1&"))
        assertFalse(trail.contains("s-1"))
    }

    @Test
    fun crashesAreTheRawStoredLinesOldestFirstWithAHeader() {
        val lines = String(
            ExportFixtures.entries(
                exporter().export(ExportFixtures.snapshot(), SessionExportOptions()),
            ).second.getValue("crashes.jsonl"),
        )
            .trim().split('\n')
        assertEquals(
            """{"format":"bugeye/crash-log","version":1}""",
            lines.first().let {
                JSONObject(it)
            }.let { """{"format":"${it.getString("format")}","version":${it.getInt("version")}}""" },
        )
        assertEquals(ExportFixtures.crashLines(), lines.drop(1))
    }

    @Test
    fun eventsAreOldestFirst() {
        val events = ExportFixtures.json(
            ExportFixtures.entries(
                exporter().export(ExportFixtures.snapshot(), SessionExportOptions()),
            ).second.getValue("events.json"),
        ).getJSONArray("events")
        assertEquals(
            listOf("open", "login"),
            (0 until events.length()).map {
                events.getJSONObject(it).getString("name")
            },
        )
    }

    @Test
    fun fileNameIsAppNameAndTimestamp() {
        val file = exporter().export(ExportFixtures.snapshot(), SessionExportOptions())
        assertTrue(file.name, file.name.matches(Regex("Shop-\\d{8}-\\d{6}\\.bugeye")))
        assertEquals(out.canonicalPath, file.parentFile!!.parentFile!!.canonicalPath)
        assertEquals("Shop-20261205-104000.bugeye".length, file.name.length)
        assertEquals(
            "my-app-20261205-104000.bugeye".length,
            ExportFiles.name("my app", "x", ExportFixtures.BASE, "bugeye").length,
        )
        assertTrue(ExportFiles.name(null, "com.example.shop", 0, "har").startsWith("com.example.shop-"))
        assertTrue(ExportFiles.name("///", "x", 0, "har").startsWith("session-"))
    }

    @Test
    fun aCancelledExportDeletesItsFileAndSaysSo() {
        var calls = 0
        try {
            exporter().export(ExportFixtures.snapshot(), SessionExportOptions()) { ++calls > 3 }
            fail("should be cancelled")
        } catch (_: CancellationException) {
        }
        assertTrue(out.listFiles().orEmpty().all { it.listFiles().isNullOrEmpty() })
    }

    @Test
    fun twoExportsDoNotShareAFolder() {
        val a = exporter().export(ExportFixtures.snapshot(), SessionExportOptions())
        val b = exporter().export(ExportFixtures.snapshot(), SessionExportOptions())
        assertTrue(a.parentFile != b.parentFile)
        assertTrue(a.exists() && b.exists())
    }

    @Test
    fun failureTextCarriesTheRealReason() {
        assertEquals(
            "Could not build the session file: disk full.",
            java.io.IOException("disk full").exportFailureText(),
        )
        assertEquals(
            "Could not build the session file: the file could not be written.",
            java.io.IOException().exportFailureText(),
        )
    }

    @Test
    fun runningOutOfMemoryLeavesNoFileBehindAndSaysWhy() {
        val error = OutOfMemoryError("heap")
        try {
            exporter().export(ExportFixtures.snapshot(), SessionExportOptions(), isCancelled = { throw error })
            fail("expected the error")
        } catch (caught: OutOfMemoryError) {
            assertEquals(
                "Not enough memory to export. Clear the network log and try again.",
                caught.exportFailureText(),
            )
        }
        assertEquals(0, out.walkTopDown().count { it.isFile })

        try {
            ExportActions.writeHar(ExportFixtures.exchanges(), "x.har", out) { throw error }
            fail("expected the error")
        } catch (_: OutOfMemoryError) {
        }
        assertEquals(0, out.walkTopDown().count { it.isFile })
    }
}
