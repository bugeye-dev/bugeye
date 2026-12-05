package dev.bugeye.runtime.persist

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import org.json.JSONObject

/**
 * The file operations [SpecFile] writes with. Injectable so a test can see that every write goes
 * through a temp file and a rename, and can make either step fail.
 */
internal interface FileOps {
    /** Writes [data] to the new file [temp]. */
    fun writeTemp(data: ByteArray, temp: File)

    /** Atomically replaces [target] with [temp]. */
    fun replace(temp: File, target: File)
}

internal object LiveFileOps : FileOps {
    override fun writeTemp(data: ByteArray, temp: File) {
        FileOutputStream(temp).use { out ->
            out.write(data)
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
 * - A file that does not parse is renamed to `<name>.unreadable-<epochMs>` and the store starts empty.
 * - Writes go to a temp file in the same directory, then an atomic rename.
 * - JSON Lines files may be appended to; any rewrite uses the temp-and-rename path.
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
        data class Loaded<T>(val value: T) : DocumentRead<T>
    }

    /** What reading a JSON Lines file found. `lines` are the raw record lines, header excluded. */
    sealed interface LinesRead {
        data object Missing : LinesRead
        data object NewerVersion : LinesRead
        data object Unreadable : LinesRead
        data class Loaded(val lines: List<String>) : LinesRead
    }

    /** True once the file's version is known to be newer than supported; every write is refused. */
    var isReadOnly: Boolean = false
        private set
    private var versionChecked = false

    val exists: Boolean get() = file.exists()

    // ---- JSON documents ----

    /**
     * Reads `{format, version, ...}` and hands the object to [parse]. A [parse] that throws makes
     * the whole file unreadable; dropping single bad records is the parser's job.
     */
    fun <T> readDocument(parse: (JSONObject) -> T): DocumentRead<T> {
        val text = readText() ?: return DocumentRead.Missing
        versionChecked = true
        val root = parseObject(text)
        val version = root?.let { versionOf(it) }
        if (root == null || root.opt("format") != format || version == null) return setAside()
        if (version > SUPPORTED_VERSION) {
            isReadOnly = true
            return DocumentRead.NewerVersion
        }
        val value = try {
            parse(root)
        } catch (_: Exception) {
            return setAside()
        }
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
        val text = readText() ?: return LinesRead.Missing
        versionChecked = true
        val lines = text.split('\n').map { it.trimEnd('\r') }.filter { it.isNotBlank() }
        val header = lines.firstOrNull()?.let { parseObject(it) }
        val version = header?.let { versionOf(it) }
        if (header == null || header.opt("format") != format || version == null) return setAsideLines()
        if (version > SUPPORTED_VERSION) {
            isReadOnly = true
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
            true
        } catch (_: IOException) {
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

    private fun readText(): String? = try {
        if (!file.exists()) null else file.readBytes().toString(Charsets.UTF_8)
    } catch (_: IOException) {
        null
    }

    /** Writes through a temp file in the same directory, then renames it over the target. */
    private fun replaceContents(data: ByteArray): Boolean {
        if (!prepareToWrite()) return false
        val temp = File(file.parentFile, ".${file.name}.tmp-${UUID.randomUUID()}")
        return try {
            ops.writeTemp(data, temp)
            ops.replace(temp, file)
            true
        } catch (_: IOException) {
            temp.delete()
            false
        } catch (_: RuntimeException) {
            temp.delete()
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
        val text = readText() ?: return
        val first = text.substringBefore('\n')
        val root = parseObject(first) ?: parseObject(text)
        val version = root?.let { versionOf(it) }
        if (version != null && version > SUPPORTED_VERSION) isReadOnly = true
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
