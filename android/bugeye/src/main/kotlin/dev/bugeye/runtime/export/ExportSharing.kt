package dev.bugeye.runtime.export

import android.content.ActivityNotFoundException
import android.content.Context
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.mocking.MockRulesTransfer
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Shown when an export ran out of memory: nothing was shared and the partial file is gone. */
internal const val OUT_OF_MEMORY_TEXT = "Not enough memory to export. Clear the network log and try again."

/** Writes one export file and hands it to the system share sheet. */
internal object ExportSharing {

    /**
     * Writes [bytes] as [name] in an export folder of its own, then starts the chooser. Returns null
     * on success, or the sentence to show when it failed. The file stays until the age sweep;
     * [masked] false (secrets inside) makes that sooner.
     */
    suspend fun share(context: Context, name: String, bytes: ByteArray, mimeType: String, masked: Boolean = true): String? {
        val directory = ExportFiles.directory(context)
        val file: File = try {
            withContext(Dispatchers.IO) { ExportFiles.write(bytes, name, directory, masked) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: OutOfMemoryError) {
            return OUT_OF_MEMORY_TEXT
        } catch (error: Exception) {
            return "Could not write the file: ${error.message ?: error::class.java.simpleName}."
        }
        return start(context, file, mimeType)
    }

    /** Starts the chooser for [file]; the sentence to show on failure, else null. */
    fun start(context: Context, file: File, mimeType: String): String? = try {
        context.startActivity(ExportFiles.shareIntent(context, file, mimeType))
        ExportLifecycle.onShared(context, file)
        null
    } catch (_: ActivityNotFoundException) {
        "No app can receive the file."
    } catch (error: IllegalArgumentException) {
        "Could not share the file: ${error.message ?: "bad path"}."
    }
}

/** The two single-file exports that are not session bundles. */
internal object ExportActions {

    /** Shares a masked HAR of [exchanges]; the sentence to show on failure, else null. */
    suspend fun shareHar(context: Context, exchanges: List<HttpExchange>): String? {
        val app = SessionManifest.App.current(context)
        val directory = ExportFiles.directory(context)
        val name = ExportFiles.name(app.name, app.id, System.currentTimeMillis(), "har")
        val file = try {
            withContext(Dispatchers.IO) { writeHar(exchanges, name, directory) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: OutOfMemoryError) {
            return OUT_OF_MEMORY_TEXT
        } catch (error: Exception) {
            return "Could not build the HAR file: ${error.message ?: error::class.java.simpleName}."
        }
        return ExportSharing.start(context, file, "application/json")
    }

    /**
     * Streams a masked HAR of [exchanges] into a new export folder of [directory] and returns the
     * file. Whatever goes wrong, including running out of memory, deletes the partial file first.
     */
    internal fun writeHar(
        exchanges: List<HttpExchange>,
        name: String,
        directory: File,
        isCancelled: () -> Boolean = { false },
    ): File {
        val slot = ExportFiles.makeSlot(name, directory)
        try {
            slot.outputStream().buffered().writer(Charsets.UTF_8).use { HarExporter(masked = true).write(exchanges, it, isCancelled) }
        } catch (error: Throwable) {
            ExportFiles.discard(slot, directory)
            throw error
        }
        return slot
    }

    /** Shares the mock rules document, masked or not; the sentence to show on failure, else null. */
    suspend fun shareRules(context: Context, rules: List<MockRule>, masked: Boolean): String? {
        val bytes = try {
            withContext(Dispatchers.Default) {
                MockRulesTransfer.exportText(rules, masked).toByteArray(Charsets.UTF_8)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: OutOfMemoryError) {
            return OUT_OF_MEMORY_TEXT
        } catch (error: Exception) {
            return "Could not write the rules file: ${error.message ?: error::class.java.simpleName}."
        }
        return ExportSharing.share(context, "mock-rules.json", bytes, "application/json", masked)
    }
}
