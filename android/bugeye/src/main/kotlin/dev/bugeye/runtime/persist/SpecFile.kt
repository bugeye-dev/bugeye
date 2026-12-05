package dev.bugeye.runtime.persist

import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import org.json.JSONObject

/** Why a store refuses to write for the rest of the run. [notice] is the line the screens show. */
internal enum class ReadOnlyReason(val notice: String) {
    /** The file's `version` is newer than this build understands (reader rule 1). */
    NEWER_VERSION("Saved with a newer Bugeye. Changes are not saved."),

    /** The file holds content this build does not understand (reader rule 5). */
    UNKNOWN_CONTENT("Saved with a newer Bugeye. Changes are not saved."),

    /** The file exists but could not be read (reader rule 6). */
    READ_ERROR("Could not read saved data. Changes are not saved."),

    /**
     * The last write failed (a full disk, a failed rename). Unlike the others this is not kept: the next
     * change tries again, and the notice goes once a write succeeds. See [SpecFile.writeFailed].
     */
    WRITE_FAILED("Changes could not be saved."),
}

/**
 * What a document parser noticed besides the records it kept. Content the parser did not
 * understand (an unknown key, or a record skipped for an unknown enum value or `type`) is not
 * corruption: the file may have been written by a newer build, so it must never be rewritten.
 */
internal class ReadNotes {
    /** True once anything not understood was seen (reader rule 5). */
    @Volatile
    var unknownContent: Boolean = false
}

/** A record that is well formed but uses an enum value or `type` this build does not know. */
internal class UnknownContentException(message: String) : SpecFormatException(message)

/**
 * The file operations [SpecFile] writes with. Injectable so a test can see that every write goes
 * through a temp file and a rename, and can make either step fail.
 */
internal interface FileOps {
    /** Writes [data] to the new file [temp]. */
    fun writeTemp(data: ByteArray, temp: File)

    /** Atomically replaces [target] with [temp]. */
    fun replace(temp: File, target: File)

    /** The bytes of [file]. A [FileNotFoundException] means "missing"; any other failure is a read error. */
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

/**
 * One spec data file: reads and writes by the rules in `spec/README.md`.
 *
 * - A `version` newer than supported is read-only: nothing loads and the file is never overwritten.
 * - A read that fails for any reason except "file does not exist" is read-only too (rule 6).
 * - A document whose parser reports content it does not understand is read-only (rule 5).
 * - A file that does not parse is renamed to `<name>.unreadable-<epochMs>` and the store starts empty.
 * - Writes go to a temp file in the same directory, then an atomic rename.
 * - JSON Lines files may be appended to; any rewrite uses the temp-and-rename path.
 * - At the first read, leftover temp files older than a day go and only the newest
 *   [KEEP_UNREADABLE] `.unreadable-*` files stay.
 *
 * Not thread-safe: use it from [BugeyeStorage]'s single I/O thread.
 */
internal class SpecFile(
    val file: File,
    val format: String,
    private val ops: FileOps = LiveFileOps,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** What reading a JSON document found. */
    sealed interface DocumentRead<out T> {
        data object Missing : DocumentRead<Nothing>
        data object NewerVersion : DocumentRead<Nothing>
        data object Unreadable : DocumentRead<Nothing>

        /** The file exists but could not be read; the store is read-only for this run. */
        data object ReadError : DocumentRead<Nothing>
        data class Loaded<T>(val value: T) : DocumentRead<T>
    }

    /** What reading a JSON Lines file found. `lines` are the raw record lines, header excluded. */
    sealed interface LinesRead {
        data object Missing : LinesRead
        data object NewerVersion : LinesRead
        data object Unreadable : LinesRead
        data object ReadError : LinesRead
        data class Loaded(val lines: List<String>) : LinesRead
    }

    /** Why every write is refused, or null while writing is allowed. Set once and kept for the run. */
    @Volatile
    var readOnlyReason: ReadOnlyReason? = null
        private set

    /**
     * True while the latest write attempt failed. Cleared by the next write that succeeds. A write that
     * is refused because the file is read-only is not a failure: [readOnlyReason] says that.
     */
    @Volatile
    var writeFailed: Boolean = false
        private set

    /** What a screen should say about saving: the read-only reason if there is one, else a failed write. */
    val noticeReason: ReadOnlyReason? get() = readOnlyReason ?: ReadOnlyReason.WRITE_FAILED.takeIf { writeFailed }

    /** True once the file is known to be newer, unreadable or not understood; every write is refused. */
    val isReadOnly: Boolean get() = readOnlyReason != null

    private var versionChecked = false
    private var swept = false

    private fun markReadOnly(reason: ReadOnlyReason) {
        if (readOnlyReason == null) readOnlyReason = reason
    }

    val exists: Boolean get() = file.exists()

    // ---- JSON documents ----

    /**
     * Reads `{format, version, ...}` and hands the object to [parse]. A [parse] that throws makes
     * the whole file unreadable; dropping single bad records is the parser's job.
     */
    fun <T> readDocument(parse: (JSONObject, ReadNotes) -> T): DocumentRead<T> {
        val result = readDocumentOnce(parse)
        sweepOnce()
        return result
    }

    private fun <T> readDocumentOnce(parse: (JSONObject, ReadNotes) -> T): DocumentRead<T> = try {
        readDocumentUnguarded(parse)
    } catch (error: Throwable) {
        // An Error (out of memory, a stack overflow in a recursive parser) is not a bad file. Read
        // nothing and write nothing, or the next edit would replace what could not be read.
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
        // The parser used what it understood. The file stays as it is, so a build that knows
        // more can still read all of it.
        if (notes.unknownContent) markReadOnly(ReadOnlyReason.UNKNOWN_CONTENT)
        return DocumentRead.Loaded(value)
    }

    /** Writes `{format, version, ...body}`. False when refused (newer file) or on failure. */
    fun writeDocument(body: JSONObject): Boolean = replaceContents(encodeDocument(format, body).toByteArray(Charsets.UTF_8))

    // ---- JSON Lines ----

    /**
     * Reads the header and the record lines. An unparseable header makes the whole file
     * unreadable; a bad record line is the caller's to skip.
     */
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
        // Lines are kept exactly as they are on disk (no trimming), so a rewrite can copy them byte for byte.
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

    /** Replaces the file with the header and [lines] (one record each, no newline), via temp and rename. */
    fun rewrite(lines: List<String>): Boolean = replaceContents(encodeLines(format, lines).toByteArray(Charsets.UTF_8))

    /**
     * Appends one record line. Creates the file, header first, when it is missing. A torn last
     * line left by a crash is ended first so the new record starts on its own line.
     */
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

    // ---- Removal ----

    /** Deletes the file. Refused for a newer-version file. */
    fun remove() {
        if (!prepareToWrite()) return
        file.delete()
    }

    // ---- Internals ----

    private sealed interface Raw {
        data object Missing : Raw
        data object Failed : Raw
        class Text(val text: String) : Raw
    }

    /**
     * Reads the file. Only "does not exist" is [Raw.Missing]; every other failure (permissions, I/O
     * error, a directory in the way) makes the store read-only, so the next write cannot replace a
     * file that merely could not be read. Java reports "permission denied" as a
     * [FileNotFoundException] too, so the message and `exists()` are checked.
     */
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

    /** A load that died: the store is read-only for this run, so nothing overwrites what could not be read. */
    private fun loadFailed(error: Throwable) {
        markReadOnly(ReadOnlyReason.READ_ERROR)
        BugeyeStorage.warn("could not read ${file.name}: $error")
    }

    /**
     * Runs the whole of a store's load, the steps around the read included. Anything thrown, an
     * [Error] too, makes the store read-only for this run (reader rule 6) and is not rethrown;
     * [work]'s result is null then.
     */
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

    /** Writes through a temp file in the same directory, then renames it over the target. */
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

    /** Creates the directory and refuses when the file on disk is a newer version than this build understands. */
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

    /**
     * Once per run, after the first read: removes temp files a crash left behind (older than a
     * day) and all but the newest [KEEP_UNREADABLE] `.unreadable-*` files.
     */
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
            // Housekeeping only.
        }
    }

    /** Renames an unparseable file out of the way, so the next write cannot destroy what was there. */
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

        /** The bytes [writeDocument] would write for [body], as text. */
        fun encodeDocument(format: String, body: JSONObject): String {
            val out = JSONObject()
            out.put("format", format)
            out.put("version", SUPPORTED_VERSION)
            for (key in body.keys()) out.put(key, body.get(key))
            return out.toString()
        }

        /** The bytes [rewrite] would write: the header line, then one record per line. */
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
