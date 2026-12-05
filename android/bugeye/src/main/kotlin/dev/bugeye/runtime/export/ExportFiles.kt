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
 * Where exported files are written before the share sheet takes them, and what they are called.
 *
 * Each export lives in a folder of its own (`<uuid>/<name>`), so one export never deletes the file
 * another share is still sending. Android has no reliable "share finished" callback, so leftovers
 * are swept by age: when Bugeye starts, when the tools open, when an activity of the app stops, and
 * a little after each share. Only files past their age go, so a file another app is still reading
 * survives a relaunch. An export with secrets in it is kept for a shorter time than a masked one.
 */
internal object ExportFiles {

    const val DIRECTORY_NAME = "bugeye-exports"

    /** A masked export older than this is deleted by the next sweep. */
    const val MAX_AGE_MS = 10L * 60 * 1000

    /** An export that carries secrets is deleted sooner: this long after it was shared. */
    const val UNMASKED_MAX_AGE_MS = 2L * 60 * 1000

    /** Folders of exports with secrets end in this, so a sweep after a restart still knows. */
    private const val UNMASKED_SUFFIX = "-secrets"

    /** The FileProvider authority for the host app: `<applicationId>.bugeye.exports`. */
    fun authority(context: Context): String = "${context.packageName}.bugeye.exports"

    fun directory(context: Context): File = File(context.cacheDir, DIRECTORY_NAME)

    /**
     * `<app-name>-<yyyyMMdd-HHmmss>.<ext>` in the device's time zone; characters that do not belong
     * in a file name become `-`.
     */
    fun name(appName: String?, appId: String, atMillis: Long, extension: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(atMillis))
        val raw = appName?.takeIf { it.isNotBlank() } ?: appId
        val cleaned = raw.map { if (it.isLetterOrDigit() || it == '.' || it == '_') it else '-' }
            .joinToString("")
            .trim('-')
        return "${cleaned.ifEmpty { "session" }}-$stamp.$extension"
    }

    /** How long the export in [folder] may stay: [UNMASKED_MAX_AGE_MS] when it carries secrets, else [MAX_AGE_MS]. */
    fun maxAgeMs(folder: File): Long = if (folder.name.endsWith(UNMASKED_SUFFIX)) UNMASKED_MAX_AGE_MS else MAX_AGE_MS

    /**
     * Creates the folder for one export and returns where its file goes (the file is not created).
     * [masked] false marks it as holding secrets, which shortens its life.
     */
    fun makeSlot(name: String, directory: File, masked: Boolean = true): File {
        val folder = File(directory, UUID.randomUUID().toString() + if (masked) "" else UNMASKED_SUFFIX)
        if (!folder.mkdirs() && !folder.isDirectory) throw java.io.IOException("could not create ${folder.name}")
        return File(folder, name)
    }

    /** Writes [bytes] as `<directory>/<uuid>/<name>`. */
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

    /**
     * Deletes the folder [file] was written to, and nothing else: a file that is not directly
     * inside a folder of [directory] is left alone.
     */
    fun discard(file: File, directory: File) {
        val folder = file.parentFile ?: return
        if (folder.parentFile?.canonicalPath != directory.canonicalPath) return
        folder.deleteRecursively()
    }

    /**
     * Deletes the export folders in [directory] that are past their age at [now]: two minutes for an
     * export with secrets, ten for a masked one. Newer ones stay, whoever is still reading them.
     */
    fun sweep(directory: File, now: Long = System.currentTimeMillis()) {
        directory.listFiles()?.forEach { folder ->
            if (now - folder.lastModified() > maxAgeMs(folder)) folder.deleteRecursively()
        }
    }

    /**
     * The chooser that sends [file], which lives under [directory(context)][directory]. The read
     * grant is on the intent and on its clip, so the chosen app can open the content URI.
     */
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
