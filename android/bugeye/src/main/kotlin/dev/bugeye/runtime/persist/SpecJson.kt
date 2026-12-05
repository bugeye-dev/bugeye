package dev.bugeye.runtime.persist

import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Thrown by the strict readers when a value does not have the type the spec asks for. */
internal open class SpecFormatException(message: String) : Exception(message)

/**
 * Strict readers over `org.json`. Its own getters coerce (`getInt` turns `"200"` into 200), which
 * would let a record through that the spec says is invalid, so every field is type-checked here.
 * `null` counts as absent.
 */
internal object SpecJson {

    private val UUID_PATTERN = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    /** A new id as writers emit it: a lowercase UUID string. */
    fun newId(): String = UUID.randomUUID().toString().lowercase(Locale.ROOT)

    private fun raw(json: JSONObject, key: String): Any? {
        val value = json.opt(key)
        return if (value == null || value === JSONObject.NULL) null else value
    }

    fun string(json: JSONObject, key: String): String =
        optString(json, key) ?: throw SpecFormatException("$key missing or not a string")

    fun optString(json: JSONObject, key: String): String? = when (val value = raw(json, key)) {
        null -> null
        is String -> value
        else -> throw SpecFormatException("$key is not a string")
    }

    fun boolean(json: JSONObject, key: String, default: Boolean): Boolean = when (val value = raw(json, key)) {
        null -> default
        is Boolean -> value
        else -> throw SpecFormatException("$key is not a boolean")
    }

    fun optLong(json: JSONObject, key: String): Long? = when (val value = raw(json, key)) {
        null -> null
        is Int -> value.toLong()
        is Long -> value
        is Double -> if (value == Math.rint(value) && !value.isInfinite()) value.toLong() else throw SpecFormatException("$key is not an integer")
        else -> throw SpecFormatException("$key is not an integer")
    }

    fun long(json: JSONObject, key: String): Long = optLong(json, key) ?: throw SpecFormatException("$key missing")

    /** An instant: integer epoch milliseconds, not negative. */
    fun instant(json: JSONObject, key: String): Long = long(json, key).also { if (it < 0) throw SpecFormatException("$key is negative") }

    /** A duration: integer milliseconds, not negative; [default] when absent. */
    fun duration(json: JSONObject, key: String, default: Long? = null): Long {
        val value = optLong(json, key) ?: default ?: throw SpecFormatException("$key missing")
        if (value < 0) throw SpecFormatException("$key is negative")
        return value
    }

    /** A UUID string, any case; returned lowercase. */
    fun id(json: JSONObject, key: String): String {
        val text = string(json, key)
        if (!UUID_PATTERN.matches(text)) throw SpecFormatException("$key is not a UUID")
        return text.lowercase(Locale.ROOT)
    }

    fun array(json: JSONObject, key: String): JSONArray? = when (val value = raw(json, key)) {
        null -> null
        is JSONArray -> value
        else -> throw SpecFormatException("$key is not an array")
    }

    fun requiredArray(json: JSONObject, key: String): JSONArray = array(json, key) ?: throw SpecFormatException("$key missing")

    fun obj(json: JSONObject, key: String): JSONObject? = when (val value = raw(json, key)) {
        null -> null
        is JSONObject -> value
        else -> throw SpecFormatException("$key is not an object")
    }

    fun requiredObject(json: JSONObject, key: String): JSONObject = obj(json, key) ?: throw SpecFormatException("$key missing")

    /** `{string: string}`; any other value type is an error. */
    fun stringMap(json: JSONObject, key: String): Map<String, String> {
        val map = obj(json, key) ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (name in map.keys()) {
            out[name] = map.opt(name) as? String ?: throw SpecFormatException("$key.$name is not a string")
        }
        return out
    }

    /** The objects of [array]. An element that is not an object is an error. */
    fun objects(array: JSONArray): List<JSONObject> =
        List(array.length()) { array.opt(it) as? JSONObject ?: throw SpecFormatException("array element is not an object") }

    /**
     * Decodes each element on its own: a bad one is skipped and the rest are kept (reader rule 3).
     * An element skipped because it uses an enum value or `type` this build does not know is
     * recorded in [notes], so the file is not rewritten later (reader rule 5).
     */
    fun <T : Any> lossy(array: JSONArray, notes: ReadNotes, decode: (JSONObject) -> T): List<T> =
        (0 until array.length()).mapNotNull { index ->
            try {
                decode(array.opt(index) as? JSONObject ?: throw SpecFormatException("not an object"))
            } catch (_: UnknownContentException) {
                notes.unknownContent = true
                null
            } catch (_: Exception) {
                null
            }
        }

    /** Records in [notes] when [json] has a key outside [known]; the record itself is still read. */
    fun checkKeys(json: JSONObject, known: Set<String>, notes: ReadNotes) {
        for (key in json.keys()) {
            if (key !in known) {
                notes.unknownContent = true
                return
            }
        }
    }

    fun jsonStringMap(map: Map<String, String>): JSONObject = JSONObject().also { out -> map.forEach { (k, v) -> out.put(k, v) } }
}

/** Per-field size limits: one runaway field must not grow a record, or a file, without bound. */
internal object FieldCap {
    const val MESSAGE = 64 * 1024
    const val STACK_TRACE = 64 * 1024
    const val PROPERTY_MAP = 64 * 1024
    const val STORAGE_VALUE = 32 * 1024
    const val MARKER = " …[truncated]"

    /**
     * [text] as is when it fits [limit] UTF-8 bytes; otherwise cut on a character boundary so that
     * the result, ending in ` …[truncated]`, is at most [limit] bytes.
     */
    fun truncate(text: String, limit: Int): String {
        if (utf8Length(text) <= limit) return text
        val room = maxOf(0, limit - utf8Length(MARKER))
        var used = 0
        var end = 0
        while (end < text.length) {
            val codePoint = text.codePointAt(end)
            val size = utf8Length(codePoint)
            if (used + size > room) break
            used += size
            end += Character.charCount(codePoint)
        }
        return text.substring(0, end) + MARKER
    }

    fun truncateOrNull(text: String?, limit: Int): String? = text?.let { truncate(it, limit) }

    /**
     * A property map whose keys and values together fit [limit] bytes. Keys are kept in sorted
     * order until the budget is spent; the value that crosses it is cut, the rest are dropped.
     */
    fun capProperties(properties: Map<String, String>, limit: Int = PROPERTY_MAP): Map<String, String> {
        val total = properties.entries.sumOf { utf8Length(it.key) + utf8Length(it.value) }
        if (total <= limit) return properties
        val kept = LinkedHashMap<String, String>()
        var remaining = limit
        for (key in properties.keys.sorted()) {
            val keySize = utf8Length(key)
            if (remaining <= keySize) break
            remaining -= keySize
            val value = truncate(properties.getValue(key), remaining)
            kept[key] = value
            remaining -= utf8Length(value)
        }
        return kept
    }

    fun utf8Length(text: String): Int {
        var count = 0
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            count += utf8Length(codePoint)
            index += Character.charCount(codePoint)
        }
        return count
    }

    private fun utf8Length(codePoint: Int): Int = when {
        codePoint < 0x80 -> 1
        codePoint < 0x800 -> 2
        codePoint < 0x10000 -> 3
        else -> 4
    }
}

/** Base64 (RFC 4648, with padding) without `android.util.Base64`, so unit tests need no Android. */
internal object Base64Codec {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun encode(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size + 2) / 3 * 4)
        var index = 0
        while (index < bytes.size) {
            val b0 = bytes[index].toInt() and 0xFF
            val b1 = if (index + 1 < bytes.size) bytes[index + 1].toInt() and 0xFF else -1
            val b2 = if (index + 2 < bytes.size) bytes[index + 2].toInt() and 0xFF else -1
            out.append(ALPHABET[b0 shr 2])
            out.append(ALPHABET[((b0 and 0x03) shl 4) or (if (b1 >= 0) b1 shr 4 else 0)])
            out.append(if (b1 >= 0) ALPHABET[((b1 and 0x0F) shl 2) or (if (b2 >= 0) b2 shr 6 else 0)] else '=')
            out.append(if (b2 >= 0) ALPHABET[b2 and 0x3F] else '=')
            index += 3
        }
        return out.toString()
    }

    /** The bytes of [text], or null when it is not valid base64. Line breaks and spaces are ignored. */
    fun decode(text: String): ByteArray? {
        val clean = text.filterNot { it == '\n' || it == '\r' || it == ' ' || it == '\t' }
        if (clean.length % 4 != 0) return null
        val out = java.io.ByteArrayOutputStream(clean.length / 4 * 3)
        var index = 0
        while (index < clean.length) {
            val chunk = clean.substring(index, index + 4)
            val pad = chunk.count { it == '=' }
            if (pad > 2 || (pad > 0 && index + 4 != clean.length) || chunk.indexOf('=') in 0..1) return null
            if (pad == 1 && chunk[3] != '=') return null
            var bits = 0
            for (char in chunk) {
                val value = if (char == '=') 0 else ALPHABET.indexOf(char)
                if (value < 0) return null
                bits = (bits shl 6) or value
            }
            out.write(bits shr 16)
            if (pad < 2) out.write(bits shr 8)
            if (pad < 1) out.write(bits)
            index += 4
        }
        return out.toByteArray()
    }
}
