package dev.bugeye.okhttp

import dev.bugeye.network.HttpExchange.BodyCapture
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import okhttp3.MediaType
import okio.ByteString.Companion.toByteString

/** How many leading bytes decide whether a body of an unnamed type is text. */
internal const val SNIFF_BYTES = 8 * 1024

/** Inflating stops counting here, so a decompression bomb costs little. */
private const val MAX_INFLATED_COUNT = 32L * MAX_CAPTURED_BODY_BYTES

/**
 * True when the first [SNIFF_BYTES] of [bytes] are valid UTF-8 with no NUL byte. A multi-byte
 * character cut off by the end of that window does not count against the body. [moreFollows] says
 * that [bytes] is itself only the start of a longer body.
 */
internal fun looksLikeText(bytes: ByteArray, moreFollows: Boolean = false): Boolean {
    val length = minOf(bytes.size, SNIFF_BYTES)
    for (i in 0 until length) if (bytes[i].toInt() == 0) return false
    val endOfInput = !moreFollows && bytes.size <= SNIFF_BYTES
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    return !decoder.decode(ByteBuffer.wrap(bytes, 0, length), CharBuffer.allocate(length + 1), endOfInput).isError
}

/** The encodings listed in a `Content-Encoding` header value, lowercase, without `identity`. */
private fun encodingsOf(header: String?): List<String> =
    header.orEmpty().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() && it != "identity" }

private class Inflated(val bytes: ByteArray, val total: Long, val complete: Boolean)

/**
 * [raw] undone from [encoding], keeping the first [MAX_CAPTURED_BODY_BYTES]; null when it is not in
 * that encoding at all. A stream that ends early gives what came out, with `complete` false.
 */
private fun inflate(encoding: String, raw: ByteArray): Inflated? {
    fun attempt(open: () -> InputStream): Inflated? {
        val out = ByteArrayOutputStream()
        var total = 0L
        var complete = true
        try {
            open().use { input ->
                val chunk = ByteArray(8192)
                while (true) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    val room = MAX_CAPTURED_BODY_BYTES - out.size()
                    if (room > 0) out.write(chunk, 0, minOf(read.toLong(), room).toInt())
                    total += read
                    if (total > MAX_INFLATED_COUNT) break
                }
            }
        } catch (_: IOException) {
            complete = false
        }
        if (!complete && total == 0L) return null
        return Inflated(out.toByteArray(), total, complete)
    }
    return when (encoding) {
        "gzip", "x-gzip" -> attempt { GZIPInputStream(ByteArrayInputStream(raw)) }
        // "deflate" is zlib-wrapped by the standard, but some servers send the bare stream.
        "deflate" -> attempt { InflaterInputStream(ByteArrayInputStream(raw)) }
            ?: attempt { InflaterInputStream(ByteArrayInputStream(raw), Inflater(true)) }
        else -> null
    }
}

/**
 * The capture of a body whose first bytes are [copied] and whose full size is [totalBytes].
 *
 * `gzip` and `deflate` are undone first; a body in any other encoding is binary with the reason
 * `encoded: <name>`. Text is then decided by the type name, or for any other type by looking at the
 * bytes ([looksLikeText]). [complete] is false when the body was cut short.
 */
internal fun captureBody(
    copied: ByteArray,
    totalBytes: Long,
    complete: Boolean,
    type: MediaType?,
    contentEncoding: String?,
): BodyCapture {
    var bytes = copied
    var size = totalBytes
    var whole = complete && totalBytes <= MAX_CAPTURED_BODY_BYTES
    val encodings = encodingsOf(contentEncoding)
    if (encodings.isNotEmpty()) {
        val name = encodings.singleOrNull()
        val inflated = name?.let { inflate(it, copied) }
        if (inflated == null) {
            val reason = "encoded: ${encodings.joinToString(", ")}"
            return if (complete) binary(copied, totalBytes, reason) else BodyCapture.Incomplete("", totalBytes)
        }
        bytes = inflated.bytes
        size = inflated.total
        whole = complete && whole && inflated.complete && size <= MAX_CAPTURED_BODY_BYTES
    }
    val text = type.isTextType() || looksLikeText(bytes, moreFollows = size > bytes.size)
    if (!text) return if (complete) binary(bytes, size, null) else BodyCapture.Incomplete("", size)
    val content = String(bytes, type.charsetOrUtf8())
    return when {
        !complete -> BodyCapture.Incomplete(content, size)
        !whole -> BodyCapture.Truncated(content, size)
        else -> BodyCapture.Captured(content, size)
    }
}

/** A non-text body of [size] bytes of which [bytes] holds the first part; kept as base64 only when all of it fits. */
private fun binary(bytes: ByteArray, size: Long, reason: String?): BodyCapture.Binary =
    // okio's encoder works on every API level; java.util.Base64 would need API 26.
    BodyCapture.Binary(
        size,
        if (size <= MAX_CAPTURED_BODY_BYTES && bytes.size.toLong() == size) bytes.toByteString().base64() else null,
        reason,
    )
