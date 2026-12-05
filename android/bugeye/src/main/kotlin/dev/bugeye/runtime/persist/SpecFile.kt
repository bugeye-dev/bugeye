package dev.bugeye.runtime.persist

import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import org.json.JSONObject

internal enum class ReadOnlyReason(val notice: String) {
    NEWER_VERSION("Saved with a newer Bugeye. Changes are not saved."),

    UNKNOWN_CONTENT("Saved with a newer Bugeye. Changes are not saved."),

    READ_ERROR("Could not read saved data. Changes are not saved."),

    /** Not kept: the next change retries, and the notice clears once a write succeeds. */
    WRITE_FAILED("Changes could not be saved."),
}

/** Unknown content is not corruption: a newer build may have written it, so the file must never be rewritten. */
internal class ReadNotes {
    @Volatile
    var unknownContent: Boolean = false
}

internal class UnknownContentException(message: String) : SpecFormatException(message)

/** Injectable so tests can see every write go through temp-and-rename and make either step fail. */
internal interface FileOps {
    fun writeTemp(data: ByteArray, temp: File)

    fun replace(temp: File, target: File)

    fun read(file: File): ByteArray = file.readBytes()
}

internal object LiveFileOps : FileOps {
    override fun writeTemp(data: ByteArray, temp: File) {
        FileOutputStream(temp).use { out ->
            out.write(data)
            // fsync before the rename, so a power loss cannot keep the rename without the data.
            out.fd.sync()
        }
    }

    override fun replace(temp: File, target: File) {
        // rename(2) over an existing file is atomic on every Android file system.
        if (!temp.renameTo(target)) throw IOException("rename failed: ${temp.name} to ${target.name}")
    }
}

/** Follows the reader and writer rules in spec/README.md; not thread-safe, use it from [BugeyeStorage]'s I/O thread. */
internal class SpecFile(
    val file: File,
    val format: String,
    private val ops: FileOps = LiveFileOps,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    sealed interface DocumentRead<out T> {
        data object Missing : DocumentRead<Nothing>
        data object NewerVersion : DocumentRead<Nothing>
        data object Unreadable : DocumentRead<Nothing>

        data object ReadError : DocumentRead<Nothing>
        data class Loaded<T>(val value: T) : DocumentRead<T>
    }

    sealed interface LinesRead {
        data object Missing : LinesRead
        data object NewerVersion : LinesRead
        data object Unreadable : LinesRead
        data object ReadError : LinesRead
        data class Loaded(val lines: List<String>) : LinesRead
    }

    @Volatile
    var readOnlyReason: ReadOnlyReason? = null
        private set

    /** A write refused because the file is read-only is not a failure; see [readOnlyReason]. */
    @Volatile
    var writeFailed: Boolean = false
        private set

    val noticeReason: ReadOnlyReason? get() = readOnlyReason ?: ReadOnlyReason.WRITE_FAILED.takeIf { writeFailed }

    val isReadOnly: Boolean get() = readOnlyReason != null

    private var versionChecked = false
    private var swept = false

    private fun markReadOnly(reason: ReadOnlyReason) {
        if (readOnlyReason == null) readOnlyReason = reason
    }

    val exists: Boolean get() = file.exists()

    /** A [parse] that throws makes the whole file unreadable; dropping single bad records is the parser's job. */
    fun <T> readDocument(parse: (JSONObject, ReadNotes) -> T): DocumentRead<T> {
        val result = readDocumentOnce(parse)
        sweepOnce()
        return result
    }

    private fun <T> readDocumentOnce(parse: (JSONObject, ReadNotes) -> T): DocumentRead<T> = try {
        readDocumentUnguarded(parse)
    } catch (error: Throwable) {
        // An Error (OOM, stack overflow) is not a bad file; read and write nothing, or the next edit replaces what could not be read.
        loadFailed(error)
        DocumentRead.ReadError
    }

    private fun <T> readDocumentUnguarded(parse: (JSONObject, ReadNotes) -> T): DocumentRead<T> {
        val text = when (val raw = readRaw()) {
            Raw.Missing -> return DocumentRead.Missing
            Raw.Failed -> return DocumentRead.ReadError
            is Raw.Text -> raw.text
        }
        versionChecked = true
        val root = parseObject(text)
        val version = root?.let { versionOf(it) }
        if (root == null || root.opt("format") != format || version == null) return setAside()
        if (version > SUPPORTED_VERSION) {
            markReadOnly(ReadOnlyReason.NEWER_VERSION)
            return DocumentRead.NewerVersion
        }
        val notes = ReadNotes()
        val value = try {
            parse(root, notes)
        } catch (_: Exception) {
            return setAside()
        }
        // Leave the file as is so a build that knows more can still read all of it.
        if (notes.unknownContent) markReadOnly(ReadOnlyReason.UNKNOWN_CONTENT)
        return DocumentRead.Loaded(value)
    }

    fun writeDocument(body: JSONObject): Boolean = replaceContents(encodeDocument(format, body).toByteArray(Charsets.UTF_8))

    fun readLines(): LinesRead {
        val result = readLinesOnce()
        sweepOnce()
        return result
    }

    private fun readLinesOnce(): LinesRead = try {
        readLinesUnguarded()
    } catch (error: Throwable) {
        loadFailed(error)
        LinesRead.ReadError
    }

    private fun readLinesUnguarded(): LinesRead {
        val text = when (val raw = readRaw()) {
            Raw.Missing -> return LinesRead.Missing
            Raw.Failed -> return LinesRead.ReadError
            is Raw.Text -> raw.text
        }
        versionChecked = true
        // Lines are kept as on disk, untrimmed, so a rewrite can copy them byte for byte.
        val lines = text.split('\n').filter { it.isNotBlank() }
        val header = lines.firstOrNull()?.let { parseObject(it) }
        val version = header?.let { versionOf(it) }
        if (header == null || header.opt("format") != format || version == null) return setAsideLines()
        if (version > SUPPORTED_VERSION) {
            markReadOnly(ReadOnlyReason.NEWER_VERSION)
            return LinesRead.NewerVersion
        }
        return LinesRead.Loaded(lines.drop(1))
    }

    fun rewrite(lines: List<String>): Boolean = replaceContents(encodeLines(format, lines).toByteArray(Charsets.UTF_8))

    /** A torn last line from a crash is ended first so the new record starts on its own line. */
    fun append(line: String): Boolean {
        if (!prepareToWrite()) return false
        if (!file.exists()) return rewrite(listOf(line))
        return try {
            RandomAccessFile(file, "rw").use { out ->
                val end = out.length()
                val chunk = StringBuilder()
                if (end > 0) {
                    out.seek(end - 1)
                    if (out.read() != NEWLINE) chunk.append('\n')
                }
                chunk.append(line).append('\n')
                out.seek(end)
                out.write(chunk.toString().toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            writeFailed = false
            true
        } catch (_: IOException) {
            writeFailed = true
            false
        }
    }

    fun remove() {
        if (!prepareToWrite()) return
        file.delete()
    }

    private sealed interface Raw {
        data object Missing : Raw
        data object Failed : Raw
        class Text(val text: String) : Raw
    }

    /** Only "does not exist" is Missing; Java reports "permission denied" as FileNotFoundException too, so the message and exists() are checked. */
    private fun readRaw(): Raw = try {
        Raw.Text(String(ops.read(file), Charsets.UTF_8))
    } catch (error: FileNotFoundException) {
        if (!file.exists() && !permissionDenied(error)) Raw.Missing else failedRead(error)
    } catch (error: IOException) {
        failedRead(error)
    } catch (error: SecurityException) {
        failedRead(error)
    } catch (error: Throwable) {
        failedRead(error)
    }

    private fun failedRead(error: Throwable): Raw {
        loadFailed(error)
        return Raw.Failed
    }

    private fun loadFailed(error: Throwable) {
        markReadOnly(ReadOnlyReason.READ_ERROR)
        BugeyeStorage.warn("could not read ${file.name}: $error")
    }

    /** An Error too makes the store read-only (reader rule 6) and is not rethrown. */
    fun <T> guardedLoad(work: () -> T): T? = try {
        work()
    } catch (error: Throwable) {
        loadFailed(error)
        null
    }

    private fun permissionDenied(error: Exception): Boolean {
        val message = error.message.orEmpty()
        return message.contains("EACCES") || message.contains("EPERM") || message.contains("Permission denied")
    }

    private fun replaceContents(data: ByteArray): Boolean {
        if (!prepareToWrite()) return false
        val temp = File(file.parentFile, ".${file.name}.tmp-${UUID.randomUUID()}")
        return try {
            ops.writeTemp(data, temp)
            ops.replace(temp, file)
            writeFailed = false
            true
        } catch (_: IOException) {
            temp.delete()
            writeFailed = true
            false
        } catch (_: RuntimeException) {
            temp.delete()
            writeFailed = true
            false
        }
    }

    private fun prepareToWrite(): Boolean {
        if (!versionChecked) checkVersionOnDisk()
        if (isReadOnly) return false
        file.parentFile?.mkdirs()
        return true
    }

    private fun checkVersionOnDisk() {
        versionChecked = true
        val text = (readRaw() as? Raw.Text)?.text ?: return
        val first = text.substringBefore('\n')
        val root = parseObject(first) ?: parseObject(text)
        val version = root?.let { versionOf(it) }
        if (version != null && version > SUPPORTED_VERSION) markReadOnly(ReadOnlyReason.NEWER_VERSION)
    }

    private fun sweepOnce() {
        if (swept) return
        swept = true
        try {
            val siblings = file.parentFile?.listFiles().orEmpty()
            val cutoff = clock() - DAY_MS
            siblings
                .filter { it.name.startsWith(".${file.name}.tmp") && it.lastModified() < cutoff }
                .forEach { it.delete() }
            val prefix = "${file.name}.unreadable-"
            siblings
                .filter { it.name.startsWith(prefix) }
                .sortedByDescending { it.name.removePrefix(prefix).toLongOrNull() ?: it.lastModified() }
                .drop(KEEP_UNREADABLE)
                .forEach { it.delete() }
        } catch (_: Exception) {
            // Housekeeping only, so a failure is ignored.
        }
    }

    /** Renames an unparseable file out of the way so the next write can't destroy it. */
    private fun moveAside() {
        val aside = File(file.parentFile, "${file.name}.unreadable-${clock()}")
        aside.delete()
        file.renameTo(aside)
    }

    private fun <T> setAside(): DocumentRead<T> {
        moveAside()
        return DocumentRead.Unreadable
    }

    private fun setAsideLines(): LinesRead {
        moveAside()
        return LinesRead.Unreadable
    }

    companion object {
        const val SUPPORTED_VERSION = 1
        const val KEEP_UNREADABLE = 3
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private const val NEWLINE = '\n'.code

        fun encodeDocument(format: String, body: JSONObject): String {
            val out = JSONObject()
            out.put("format", format)
            out.put("version", SUPPORTED_VERSION)
            for (key in body.keys()) out.put(key, body.get(key))
            return out.toString()
        }

        fun encodeLines(format: String, lines: List<String>): String = buildString {
            append(JSONObject().put("format", format).put("version", SUPPORTED_VERSION).toString()).append('\n')
            lines.forEach { append(it).append('\n') }
        }

        private fun parseObject(text: String): JSONObject? = try {
            JSONObject(text)
        } catch (_: Exception) {
            null
        }

        private fun versionOf(root: JSONObject): Int? {
            val value = root.opt("version")
            val number = when (value) {
                is Int -> value.toLong()
                is Long -> value
                is Double -> if (value == Math.rint(value)) value.toLong() else return null
                else -> return null
            }
            return if (number >= 1 && number <= Int.MAX_VALUE) number.toInt() else null
        }
    }
}
