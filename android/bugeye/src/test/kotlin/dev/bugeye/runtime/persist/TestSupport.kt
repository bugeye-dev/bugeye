package dev.bugeye.runtime.persist

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals

/** Waits for everything the stores have queued on the I/O thread. */
internal fun settle() = BugeyeStorage.flush()

internal fun specDirectory(): File =
    File(System.getProperty("bugeye.spec.dir") ?: error("bugeye.spec.dir is not set"))

/** The fixtures of [folder] (`valid` or `invalid`) whose name starts with [prefix]. */
internal fun fixtures(folder: String, prefix: String): List<File> {
    val found = File(specDirectory(), "fixtures/$folder").listFiles { file -> file.name.startsWith(prefix) }.orEmpty().sortedBy { it.name }
    check(found.isNotEmpty()) { "no $folder fixtures with prefix $prefix: is the spec path right?" }
    return found
}

/** A private copy, because a reader renames files it cannot parse. */
internal fun copyInto(fixture: File, directory: File): File = File(directory, fixture.name).also { fixture.copyTo(it) }

private val DEFAULTS: Map<String, Any> = mapOf(
    "enabled" to true, "delayMs" to 0L, "caseSensitive" to false, "bodyEncoding" to "utf8", "prewarmed" to false,
)

/** Plain Kotlin values with nulls, spec defaults and empty optional lists/maps removed, numbers as Long. */
internal fun normalized(value: Any?, key: String? = null): Any? = when (value) {
    is JSONObject -> {
        val out = LinkedHashMap<String, Any?>()
        for (name in value.keys()) {
            val inner = value.get(name)
            if (inner === JSONObject.NULL) continue
            val normal = normalized(inner, name)
            if (DEFAULTS[name] == normal) continue
            val isRespondHeaders = name == "headers" && value.opt("type") == "respond"
            if (normal is List<*> && normal.isEmpty() && name in setOf("query", "headers", "details", "attributes") && !isRespondHeaders) continue
            if (normal is Map<*, *> && normal.isEmpty() && name in setOf("details", "attributes")) continue
            out[name] = normal
        }
        out
    }
    is JSONArray -> List(value.length()) { normalized(value.get(it)) }
    is Int -> value.toLong()
    else -> value
}

internal fun assertSameJson(expected: Any?, actual: Any?, name: String) =
    assertEquals("$name changed on round trip", normalized(expected), normalized(actual))
