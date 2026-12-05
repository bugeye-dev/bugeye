package dev.bugeye.runtime.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Each export gets its own `<uuid>/<name>` folder, so one share never deletes another's file.
 * Android has no reliable share-finished callback, so leftovers are swept by age.
 * Exports with secrets are kept for a shorter time than masked ones.
 */
internal object ExportFiles {

    const val DIRECTORY_NAME = "bugeye-exports"

    const val MAX_AGE_MS = 10L * 60 * 1000

    const val UNMASKED_MAX_AGE_MS = 2L * 60 * 1000

    /** Folders of exports with secrets end in this, so a sweep after a restart still knows. */
    private const val UNMASKED_SUFFIX = "-secrets"

    /** The FileProvider authority: `<applicationId>.bugeye.exports`. */
    fun authority(context: Context): String = "${context.packageName}.bugeye.exports"

    fun directory(context: Context): File = File(context.cacheDir, DIRECTORY_NAME)

    fun name(appName: String?, appId: String, atMillis: Long, extension: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(atMillis))
        val raw = appName?.takeIf { it.isNotBlank() } ?: appId
        val cleaned = raw.map { if (it.isLetterOrDigit() || it == '.' || it == '_') it else '-' }
            .joinToString("")
            .trim('-')
        return "${cleaned.ifEmpty { "session" }}-$stamp.$extension"
    }

    fun maxAgeMs(folder: File): Long = if (folder.name.endsWith(UNMASKED_SUFFIX)) UNMASKED_MAX_AGE_MS else MAX_AGE_MS

    /** [masked] false marks the export as holding secrets, which shortens its life. */
    fun makeSlot(name: String, directory: File, masked: Boolean = true): File {
        val folder = File(directory, UUID.randomUUID().toString() + if (masked) "" else UNMASKED_SUFFIX)
        if (!folder.mkdirs() && !folder.isDirectory) throw java.io.IOException("could not create ${folder.name}")
        return File(folder, name)
    }

    fun write(bytes: ByteArray, name: String, directory: File, masked: Boolean = true): File {
        val file = makeSlot(name, directory, masked)
        try {
            file.writeBytes(bytes)
        } catch (error: java.io.IOException) {
            discard(file, directory)
            throw error
        }
        return file
    }

    fun discard(file: File, directory: File) {
        val folder = file.parentFile ?: return
        if (folder.parentFile?.canonicalPath != directory.canonicalPath) return
        folder.deleteRecursively()
    }

    fun sweep(directory: File, now: Long = System.currentTimeMillis()) {
        directory.listFiles()?.forEach { folder ->
            if (now - folder.lastModified() > maxAgeMs(folder)) folder.deleteRecursively()
        }
    }

    /** The read grant is on the intent and on its clip, so the chosen app can open the content URI. */
    fun shareIntent(context: Context, file: File, mimeType: String, subject: String? = null): Intent {
        val uri = FileProvider.getUriForFile(context, authority(context), file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(mimeType)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .apply { subject?.let { putExtra(Intent.EXTRA_SUBJECT, it) } }
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(file.name, uri)
        return Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
