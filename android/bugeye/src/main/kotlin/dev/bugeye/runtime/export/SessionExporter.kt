package dev.bugeye.runtime.export

import dev.bugeye.runtime.events.EventJson
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.mocking.masked
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.privacy.FreeText
import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.runtime.startup.LaunchStats
import dev.bugeye.runtime.tools.AppData
import dev.bugeye.runtime.webview.WebTrail
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONException
import org.json.JSONObject

internal data class SessionExportOptions(
    val notes: String? = null,
    val screenshotPng: ByteArray? = null,
    val includeSecrets: Boolean = false,
    /** Also masks crash text and HAR error text by the free-text rule, which the Share screen leaves as written. */
    val maskFreeText: Boolean = false,
)

internal class SessionExporter(
    private val app: SessionManifest.App,
    private val device: SessionManifest.Device,
    private val outputDirectory: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** A cancelled or failed export deletes what it wrote. [isCancelled] is checked between entries. */
    fun export(snapshot: SessionSnapshot, options: SessionExportOptions, isCancelled: () -> Boolean = { false }): File {
        val now = clock()
        val masked = !options.includeSecrets
        val names = (
            DOCUMENTS +
                listOfNotNull(options.screenshotPng?.let { SCREENSHOT }, snapshot.appData?.let { AppData.FILE_NAME })
            ).sorted()
        if (isCancelled()) throw CancellationException("export cancelled")

        val manifest = SessionManifest(
            createdAtMillis = now,
            app = app,
            device = device,
            files = names,
            masked = masked,
            notes = options.notes?.trim()?.takeIf { it.isNotEmpty() },
        )
        val manifestBytes = SpecFile.encodeDocument(
            SessionManifest.FORMAT,
            manifest.toJson(),
        ).toByteArray(Charsets.UTF_8)

        val target = ExportFiles.makeSlot(ExportFiles.name(app.name, app.id, now, "bugeye"), outputDirectory, masked)
        try {
            ZipOutputStream(target.outputStream().buffered()).use { zip ->
                // The manifest first, so a reader that stops early still finds it.
                put(zip, SessionManifest.FILE_NAME, now) { it.write(manifestBytes) }
                // One entry at a time, straight into the zip: only the entry being written is in memory.
                for (name in names) {
                    if (isCancelled()) throw CancellationException("export cancelled")
                    put(zip, name, now) { out ->
                        if (name ==
                            SCREENSHOT
                        ) {
                            out.write(options.screenshotPng!!)
                        } else {
                            writeDocument(name, snapshot, masked, out, isCancelled, options.maskFreeText)
                        }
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

    fun writeDocument(
        name: String,
        snapshot: SessionSnapshot,
        masked: Boolean,
        out: OutputStream,
        isCancelled: () -> Boolean = {
            false
        },
        freeText: Boolean = false,
    ) {
        if (name == "network.har") {
            // The HAR can be the biggest document by far: it goes out entry by entry.
            val writer = OutputStreamWriter(out, Charsets.UTF_8).buffered()
            HarExporter(masked, freeText = freeText).write(snapshot.exchanges, writer, isCancelled)
            writer.flush()
            return
        }
        val text = when (name) {
            "events.json" -> EventJson.document(snapshot.events.asReversed(), masked)

            // Raw stored lines. Crash messages and stack traces are the host's own text, so never masked.
            "crashes.jsonl" -> SpecFile.encodeLines(
                "bugeye/crash-log",
                if (freeText) snapshot.crashLines.map(::maskCrashLine) else snapshot.crashLines,
            )

            // The web trail is always written the way it is stored: masked, without the auth token and payload.
            "web-trail.json" -> SpecFile.encodeDocument(
                WebTrail.FORMAT,
                WebTrail.documentOf(snapshot.webVisits.asReversed().map { it.persistable() }),
            )

            "launch-stats.json" -> SpecFile.encodeDocument(
                LaunchStats.FORMAT,
                LaunchStats.documentOf(snapshot.launchRecords),
            )

            "flags.json" -> SpecFile.encodeDocument(FlagBoard.FORMAT, FlagBoard.documentOf(snapshot.flagOverrides))

            // A masked export masks the rules too: "Mock this call" copies real response bodies into them.
            "mock-rules.json" -> SpecFile.encodeDocument(
                MockBook.FORMAT,
                MockBook.documentOf(if (masked) snapshot.mockRules.map { it.masked() } else snapshot.mockRules),
            )

            // Masked as it was read: secrets were never read at all.
            AppData.FILE_NAME -> SpecFile.encodeDocument(
                AppData.FORMAT,
                checkNotNull(snapshot.appData) { "no app data" }.document(),
            )

            else -> throw IllegalArgumentException("unknown document $name")
        }
        out.write(text.toByteArray(Charsets.UTF_8))
    }

    /** A line that cannot be read is kept out rather than passed on unmasked. */
    private fun maskCrashLine(line: String): String = try {
        val json = JSONObject(line)
        for (key in listOf("message", "stackTrace")) {
            if (json.has(key)) json.put(key, FreeText.mask(json.getString(key)))
        }
        json.optJSONObject("details")?.let { details ->
            for (key in details.keys().asSequence().toList()) {
                details.put(
                    key,
                    if (Redactor.isSensitiveName(key)) Redactor.MASK else FreeText.mask(details.getString(key)),
                )
            }
        }
        SpecJson.text(json)
    } catch (_: JSONException) {
        "{}"
    }

    companion object {
        const val SCREENSHOT = "screenshot.png"

        val DOCUMENTS =
            listOf(
                "network.har",
                "events.json",
                "crashes.jsonl",
                "web-trail.json",
                "launch-stats.json",
                "flags.json",
                "mock-rules.json",
            )
    }
}

internal fun Throwable.exportFailureText(): String {
    if (this is OutOfMemoryError) return OUT_OF_MEMORY_TEXT
    val reason = message?.trim().orEmpty().ifEmpty { this::class.java.simpleName }
    val sentence = if (this is IOException && message.isNullOrBlank()) "the file could not be written" else reason
    return "Could not build the session file: ${sentence.trimEnd('.')}."
}
