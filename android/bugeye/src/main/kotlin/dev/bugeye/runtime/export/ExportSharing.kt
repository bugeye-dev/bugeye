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

internal const val OUT_OF_MEMORY_TEXT = "Not enough memory to export. Clear the network log and try again."

internal const val OPEN_TO_FINISH_TEXT = "Open the tools to finish sharing"

internal sealed interface FinishResult {
    data object Launched : FinishResult

    /** The tools were not visible, so nothing was started and the export is kept. */
    data object WaitingForScreen : FinishResult

    data class Failed(val text: String) : FinishResult
}

/** Android blocks an activity start from the background without a word, so check [visible]. */
internal fun finishSharing(visible: Boolean, launch: () -> String?): FinishResult {
    if (!visible) return FinishResult.WaitingForScreen
    val failure = launch()
    return if (failure == null) FinishResult.Launched else FinishResult.Failed(failure)
}

internal object ExportSharing {

    /** Returns null on success or the sentence to show. The file stays until the age sweep. */
    suspend fun share(
        context: Context,
        name: String,
        bytes: ByteArray,
        mimeType: String,
        masked: Boolean = true,
    ): String? {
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

    fun start(context: Context, file: File, mimeType: String): String? = try {
        context.startActivity(ExportFiles.shareIntent(context, file, mimeType))
        ExportLifecycle.onShared(context, file)
        null
    } catch (_: ActivityNotFoundException) {
        "No app can receive the file."
    } catch (error: IllegalArgumentException) {
        "Could not share the file: ${error.message ?: "bad path"}."
    } catch (error: RuntimeException) {
        "Could not share the file: ${error::class.java.simpleName}."
    }
}

internal object ExportActions {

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

    /** Deletes the partial file on any failure, including running out of memory. */
    internal fun writeHar(
        exchanges: List<HttpExchange>,
        name: String,
        directory: File,
        isCancelled: () -> Boolean = { false },
    ): File {
        val slot = ExportFiles.makeSlot(name, directory)
        try {
            slot.outputStream().buffered().writer(Charsets.UTF_8).use {
                HarExporter(masked = true).write(exchanges, it, isCancelled)
            }
        } catch (error: Throwable) {
            ExportFiles.discard(slot, directory)
            throw error
        }
        return slot
    }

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
