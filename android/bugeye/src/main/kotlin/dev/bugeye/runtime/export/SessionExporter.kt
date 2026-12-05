package dev.bugeye.runtime.export

import dev.bugeye.runtime.events.EventJson
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.mocking.masked
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.startup.LaunchStats
import dev.bugeye.runtime.webview.WebTrail
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** What the tester chose in the Share session screen. */
internal data class SessionExportOptions(
    val notes: String? = null,
    /** PNG of the app as it looked before the tools opened; null leaves the screenshot out. */
    val screenshotPng: ByteArray? = null,
    /** True writes the network capture and events unmasked, and `masked: false` in the manifest. */
    val includeSecrets: Boolean = false,
)

/** Builds a `.bugeye` bundle: a zip of `manifest.json` and the session's spec documents. */
internal class SessionExporter(
    private val app: SessionManifest.App,
    private val device: SessionManifest.Device,
    private val outputDirectory: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /**
     * Writes the bundle and returns its file, `<app-name>-<yyyyMMdd-HHmmss>.bugeye` inside a folder of
     * its own. [isCancelled] is checked between entries; a cancelled export deletes what it wrote and
     * throws [CancellationException]. Any other failure deletes the file too, and is rethrown.
     */
    fun export(snapshot: SessionSnapshot, options: SessionExportOptions, isCancelled: () -> Boolean = { false }): File {
        val now = clock()
        val files = LinkedHashMap<String, ByteArray>()
        files.putAll(documents(snapshot, masked = !options.includeSecrets))
        options.screenshotPng?.let { files[SCREENSHOT] = it }
        if (isCancelled()) throw CancellationException("export cancelled")

        val manifest = SessionManifest(
            createdAtMillis = now,
            app = app,
            device = device,
            files = files.keys.sorted(),
            masked = !options.includeSecrets,
            notes = options.notes?.trim()?.takeIf { it.isNotEmpty() },
        )
        val manifestBytes = SpecFile.encodeDocument(SessionManifest.FORMAT, manifest.toJson()).toByteArray(Charsets.UTF_8)

        val target = ExportFiles.makeSlot(ExportFiles.name(app.name, app.id, now, "bugeye"), outputDirectory)
        try {
            ZipOutputStream(target.outputStream().buffered()).use { zip ->
                // The manifest first, so a reader that stops early still finds it.
                put(zip, SessionManifest.FILE_NAME, manifestBytes, now)
                for (name in files.keys.sorted()) {
                    if (isCancelled()) throw CancellationException("export cancelled")
                    put(zip, name, files.getValue(name), now)
                }
            }
            if (isCancelled()) throw CancellationException("export cancelled")
        } catch (error: Throwable) {
            ExportFiles.discard(target, outputDirectory)
            throw error
        }
        return target
    }

    private fun put(zip: ZipOutputStream, name: String, bytes: ByteArray, time: Long) {
        zip.putNextEntry(ZipEntry(name).apply { this.time = time })
        zip.write(bytes)
        zip.closeEntry()
    }

    /** The bundle's spec documents by file name (everything except the manifest and the screenshot). */
    fun documents(snapshot: SessionSnapshot, masked: Boolean): Map<String, ByteArray> {
        val files = LinkedHashMap<String, String>()
        files["network.har"] = HarExporter(masked).text(snapshot.exchanges)
        files["events.json"] = EventJson.document(snapshot.events.asReversed(), masked)
        // The raw stored lines, as they are on disk. Crash messages and stack traces are the host's
        // own text and are not masked in either mode (the share screen says so).
        files["crashes.jsonl"] = SpecFile.encodeLines("bugeye/crash-log", snapshot.crashLines)
        // The web trail is always written the way it is stored: masked, without the auth token and payload.
        files["web-trail.json"] = SpecFile.encodeDocument(
            WebTrail.FORMAT,
            WebTrail.documentOf(snapshot.webVisits.asReversed().map { it.persistable() }),
        )
        files["launch-stats.json"] = SpecFile.encodeDocument(LaunchStats.FORMAT, LaunchStats.documentOf(snapshot.launchRecords))
        files["flags.json"] = SpecFile.encodeDocument(FlagBoard.FORMAT, FlagBoard.documentOf(snapshot.flagOverrides))
        // A masked export masks the rules too: "Mock this call" copies real response bodies into them.
        files["mock-rules.json"] = SpecFile.encodeDocument(
            MockBook.FORMAT,
            MockBook.documentOf(if (masked) snapshot.mockRules.map { it.masked() } else snapshot.mockRules),
        )
        return files.mapValues { it.value.toByteArray(Charsets.UTF_8) }
    }

    companion object {
        const val SCREENSHOT = "screenshot.png"
    }
}

/** The reason shown to the tester when an export fails. */
internal fun Throwable.exportFailureText(): String {
    val reason = message?.trim().orEmpty().ifEmpty { this::class.java.simpleName }
    val sentence = if (this is IOException && message.isNullOrBlank()) "the file could not be written" else reason
    return "Could not build the session file: ${sentence.trimEnd('.')}."
}
