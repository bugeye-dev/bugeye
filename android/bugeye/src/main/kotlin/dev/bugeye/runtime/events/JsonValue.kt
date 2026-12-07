package dev.bugeye.runtime.events

import android.annotation.SuppressLint
import dev.bugeye.runtime.persist.SpecJson
import java.math.BigDecimal
import java.math.BigInteger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONArray
import org.json.JSONObject

internal sealed class JsonValue {
    object Null : JsonValue()
    class Str(val text: String) : JsonValue()
    class Bool(val value: Boolean) : JsonValue()
    class Num(val number: Number) : JsonValue()
    class Arr(val items: List<JsonValue>) : JsonValue()
    class Obj(val fields: Map<String, JsonValue>) : JsonValue()

    /** The label shown next to a value, as on iOS. */
    val typeName: String
        get() = when (this) {
            is Null -> "null"

            is Bool -> "bool"

            is Num -> if (number is Int || number is Long || number is Short || number is Byte ||
                number is BigInteger
            ) {
                "int"
            } else {
                "number"
            }

            is Str -> "string"

            is Arr -> "array"

            is Obj -> "object"
        }

    val isContainer: Boolean get() = this is Arr || this is Obj

    fun toJson(): Any = when (this) {
        is Null -> JSONObject.NULL
        is Str -> text
        is Bool -> value
        is Num -> number
        is Arr -> JSONArray().also { array -> items.forEach { array.put(it.toJson()) } }
        is Obj -> JSONObject().also { obj -> fields.forEach { (key, value) -> obj.put(key, value.toJson()) } }
    }

    fun searchText(): String = when (this) {
        is Null -> "null"
        is Str -> text
        is Bool -> value.toString()
        is Num -> number.toString()
        is Arr, is Obj -> toJson().toString()
    }

    /** Containers as compact JSON with sorted keys, since a property map has no order of its own. */
    fun displayText(): String = when (this) {
        is Arr, is Obj -> StringBuilder().also { writeSorted(it) }.toString()
        else -> searchText()
    }

    private fun writeSorted(out: StringBuilder) {
        when (this) {
            is Null -> out.append("null")

            is Str -> quote(text, out)

            is Bool -> out.append(value)

            is Num -> out.append(runCatching { JSONObject.numberToString(number) }.getOrDefault(number.toString()))

            is Arr -> {
                out.append('[')
                items.forEachIndexed { index, item ->
                    if (index > 0) out.append(',')
                    item.writeSorted(out)
                }
                out.append(']')
            }

            is Obj -> {
                out.append('{')
                fields.toSortedMap().entries.forEachIndexed { index, (key, value) ->
                    if (index > 0) out.append(',')
                    quote(key, out)
                    out.append(':')
                    value.writeSorted(out)
                }
                out.append('}')
            }
        }
    }

    override fun equals(other: Any?): Boolean = other is JsonValue && toJson().toString() == other.toJson().toString()

    override fun hashCode(): Int = toJson().toString().hashCode()

    override fun toString(): String = searchText()
}

/** Follows `spec/README.md` for what becomes a [JsonValue]. */
internal object EventValues {

    /** Containers below this depth are written as JSON text. */
    const val MAX_DEPTH = 4

    /** Stops cyclic structures once they are being written as text. */
    private const val MAX_TEXT_DEPTH = 64

    fun properties(raw: Map<String, Any?>): Map<String, JsonValue> {
        val out = LinkedHashMap<String, JsonValue>(raw.size)
        raw.forEach { (key, value) -> out[key] = convert(value, 1, collapsed = false) }
        return out
    }

    fun iso(millis: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date(millis))

    private fun convert(raw: Any?, level: Int, collapsed: Boolean): JsonValue {
        val value = when (raw) {
            null -> JsonValue.Null

            is JsonValue -> raw

            is String -> JsonValue.Str(raw)

            is Char -> JsonValue.Str(raw.toString())

            is Boolean -> JsonValue.Bool(raw)

            is Byte, is Short, is Int, is Long, is BigInteger, is BigDecimal -> JsonValue.Num(raw as Number)

            is AtomicInteger -> JsonValue.Num(raw.get())

            is AtomicLong -> JsonValue.Num(raw.get())

            // Via the text so 0.1f stays 0.1 instead of 0.10000000149011612.
            is Float -> finite(raw.toDouble()) { raw.toString().toDouble() }

            is Number -> finite(raw.toDouble()) { raw.toDouble() }

            is Date -> JsonValue.Str(iso(raw.time))

            is Map<*, *> -> container(raw, level, collapsed) { descend ->
                JsonValue.Obj(
                    LinkedHashMap<String, JsonValue>().also { out ->
                        raw.forEach { (k, v) -> out[k.toString()] = descend(v) }
                    },
                )
            }

            is Iterable<*> -> container(raw, level, collapsed) { descend -> JsonValue.Arr(raw.map(descend)) }

            is Array<*> -> container(raw, level, collapsed) { descend -> JsonValue.Arr(raw.map(descend)) }

            else -> when {
                raw.javaClass.isArray -> container(raw, level, collapsed) { descend ->
                    JsonValue.Arr(
                        (0 until java.lang.reflect.Array.getLength(raw)).map {
                            descend(java.lang.reflect.Array.get(raw, it))
                        },
                    )
                }

                instantMillis(raw) != null -> JsonValue.Str(iso(instantMillis(raw)!!))

                else -> JsonValue.Str(raw.toString())
            }
        }
        return value
    }

    private inline fun container(
        raw: Any,
        level: Int,
        collapsed: Boolean,
        build: ((Any?) -> JsonValue) -> JsonValue,
    ): JsonValue {
        if (level > MAX_TEXT_DEPTH) return JsonValue.Str("<nested too deep>")
        val deep = collapsed || level > MAX_DEPTH
        val built = build { child -> convert(child, level + 1, deep) }
        return if (level > MAX_DEPTH && !collapsed) JsonValue.Str(jsonText(built.toJson())) else built
    }

    private fun jsonText(json: Any): String = when (json) {
        is JSONObject -> SpecJson.text(json)
        is JSONArray -> SpecJson.text(json)
        else -> json.toString()
    }

    private inline fun finite(value: Double, number: () -> Double): JsonValue = when {
        value.isNaN() -> JsonValue.Str("NaN")
        value == Double.POSITIVE_INFINITY -> JsonValue.Str("Infinity")
        value == Double.NEGATIVE_INFINITY -> JsonValue.Str("-Infinity")
        else -> JsonValue.Num(number())
    }

    // java.time needs API 26; below that the class is missing and the cast throws.
    @SuppressLint("NewApi")
    private fun instantMillis(raw: Any): Long? = try {
        (raw as? java.time.Instant)?.toEpochMilli()
    } catch (_: LinkageError) {
        null
    }
}

private fun quote(text: String, out: StringBuilder) {
    out.append('"')
    for (c in text) {
        when {
            c == '"' -> out.append("\\\"")
            c == '\\' -> out.append("\\\\")
            c == '\n' -> out.append("\\n")
            c == '\r' -> out.append("\\r")
            c == '\t' -> out.append("\\t")
            c < ' ' -> out.append(String.format(Locale.ROOT, "\\u%04x", c.code))
            else -> out.append(c)
        }
    }
    out.append('"')
}
