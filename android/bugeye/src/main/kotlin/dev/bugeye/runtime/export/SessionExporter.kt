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
import java.io.OutputStream
import java.io.OutputStreamWriter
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
        val masked = !options.includeSecrets
        val names = (DOCUMENTS + listOfNotNull(options.screenshotPng?.let { SCREENSHOT })).sorted()
        if (isCancelled()) throw CancellationException("export cancelled")

        val manifest = SessionManifest(
            createdAtMillis = now,
            app = app,
            device = device,
            files = names,
            masked = masked,
            notes = options.notes?.trim()?.takeIf { it.isNotEmpty() },
        )
        val manifestBytes = SpecFile.encodeDocument(SessionManifest.FORMAT, manifest.toJson()).toByteArray(Charsets.UTF_8)

        val target = ExportFiles.makeSlot(ExportFiles.name(app.name, app.id, now, "bugeye"), outputDirectory, masked)
        try {
            ZipOutputStream(target.outputStream().buffered()).use { zip ->
                // The manifest first, so a reader that stops early still finds it.
                put(zip, SessionManifest.FILE_NAME, now) { it.write(manifestBytes) }
                // One entry at a time, straight into the zip: only the entry being written is in memory.
                for (name in names) {
                    if (isCancelled()) throw CancellationException("export cancelled")
                    put(zip, name, now) { out ->
                        if (name == SCREENSHOT) out.write(options.screenshotPng!!) else writeDocument(name, snapshot, masked, out, isCancelled)
                    }
                }
            }
            if (isCancelled()) throw CancellationException("export cancelled")
        } catch (error: Throwable) {
            ExportFiles.discard(target, outputDirectory)
            throw error
        }
        return target
    }

    private fun put(zip: ZipOutputStream, name: String, time: Long, write: (OutputStream) -> Unit) {
        zip.putNextEntry(ZipEntry(name).apply { this.time = time })
        write(zip)
        zip.closeEntry()
    }

    /** Writes the spec document called [name] (one of [DOCUMENTS]) to [out]. */
    fun writeDocument(name: String, snapshot: SessionSnapshot, masked: Boolean, out: OutputStream, isCancelled: () -> Boolean = { false }) {
        if (name == "network.har") {
            // The HAR can be the biggest document by far: it goes out entry by entry.
            val writer = OutputStreamWriter(out, Charsets.UTF_8).buffered()
            HarExporter(masked).write(snapshot.exchanges, writer, isCancelled)
            writer.flush()
            return
        }
        val text = when (name) {
            "events.json" -> EventJson.document(snapshot.events.asReversed(), masked)
            // The raw stored lines, as they are on disk. Crash messages and stack traces are the host's
            // own text and are not masked in either mode (the share screen says so).
            "crashes.jsonl" -> SpecFile.encodeLines("bugeye/crash-log", snapshot.crashLines)
            // The web trail is always written the way it is stored: masked, without the auth token and payload.
            "web-trail.json" -> SpecFile.encodeDocument(
                WebTrail.FORMAT,
                WebTrail.documentOf(snapshot.webVisits.asReversed().map { it.persistable() }),
            )
            "launch-stats.json" -> SpecFile.encodeDocument(LaunchStats.FORMAT, LaunchStats.documentOf(snapshot.launchRecords))
            "flags.json" -> SpecFile.encodeDocument(FlagBoard.FORMAT, FlagBoard.documentOf(snapshot.flagOverrides))
            // A masked export masks the rules too: "Mock this call" copies real response bodies into them.
            "mock-rules.json" -> SpecFile.encodeDocument(
                MockBook.FORMAT,
                MockBook.documentOf(if (masked) snapshot.mockRules.map { it.masked() } else snapshot.mockRules),
            )
            else -> throw IllegalArgumentException("unknown document $name")
        }
        out.write(text.toByteArray(Charsets.UTF_8))
    }

    companion object {
        const val SCREENSHOT = "screenshot.png"

        /** The spec documents in a bundle, besides the manifest and the screenshot. */
        val DOCUMENTS = listOf("network.har", "events.json", "crashes.jsonl", "web-trail.json", "launch-stats.json", "flags.json", "mock-rules.json")
    }
}

/** The reason shown to the tester when an export fails. */
internal fun Throwable.exportFailureText(): String {
    if (this is OutOfMemoryError) return OUT_OF_MEMORY_TEXT
    val reason = message?.trim().orEmpty().ifEmpty { this::class.java.simpleName }
    val sentence = if (this is IOException && message.isNullOrBlank()) "the file could not be written" else reason
    return "Could not build the session file: ${sentence.trimEnd('.')}."
}
