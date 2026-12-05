package dev.bugeye.runtime.export

import android.content.ActivityNotFoundException
import android.content.Context
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.mocking.MockRulesTransfer
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Writes one export file and hands it to the system share sheet. */
internal object ExportSharing {

    /**
     * Writes [bytes] as [name] in an export folder of its own, then starts the chooser. Returns null
     * on success, or the sentence to show when it failed. The file stays until the age sweep.
     */
    suspend fun share(context: Context, name: String, bytes: ByteArray, mimeType: String): String? {
        val directory = ExportFiles.directory(context)
        val file: File = try {
            withContext(Dispatchers.IO) { ExportFiles.write(bytes, name, directory) }
        } catch (error: Exception) {
            return "Could not write the file: ${error.message ?: error::class.java.simpleName}."
        }
        return start(context, file, mimeType)
    }

    /** Starts the chooser for [file]; the sentence to show on failure, else null. */
    fun start(context: Context, file: File, mimeType: String): String? = try {
        context.startActivity(ExportFiles.shareIntent(context, file, mimeType))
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
        val bytes = try {
            withContext(Dispatchers.Default) { HarExporter(masked = true).text(exchanges).toByteArray(Charsets.UTF_8) }
        } catch (error: Exception) {
            return "Could not build the HAR file: ${error.message ?: error::class.java.simpleName}."
        }
        val name = ExportFiles.name(app.name, app.id, System.currentTimeMillis(), "har")
        return ExportSharing.share(context, name, bytes, "application/json")
    }

    /** Shares the mock rules document, masked or not; the sentence to show on failure, else null. */
    suspend fun shareRules(context: Context, rules: List<MockRule>, masked: Boolean): String? {
        val bytes = try {
            withContext(Dispatchers.Default) {
                MockRulesTransfer.exportText(rules, masked).toByteArray(Charsets.UTF_8)
            }
        } catch (error: Exception) {
            return "Could not write the rules file: ${error.message ?: error::class.java.simpleName}."
        }
        return ExportSharing.share(context, "mock-rules.json", bytes, "application/json")
    }
}
