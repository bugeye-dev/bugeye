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

internal const val SNIFF_BYTES = 8 * 1024

/** Caps inflated bytes, against decompression bombs. */
private const val MAX_INFLATED_COUNT = 32L * MAX_CAPTURED_BODY_BYTES

/** A multi-byte character cut by the sniff window is not counted as invalid. */
internal fun looksLikeText(bytes: ByteArray, moreFollows: Boolean = false): Boolean {
    val length = minOf(bytes.size, SNIFF_BYTES)
    for (i in 0 until length) if (bytes[i].toInt() == 0) return false
    val endOfInput = !moreFollows && bytes.size <= SNIFF_BYTES
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    return !decoder.decode(ByteBuffer.wrap(bytes, 0, length), CharBuffer.allocate(length + 1), endOfInput).isError
}

private fun encodingsOf(header: String?): List<String> =
    header.orEmpty().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() && it != "identity" }

private class Inflated(val bytes: ByteArray, val total: Long, val complete: Boolean)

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

        // "deflate" is zlib-wrapped by the spec, but some servers send the raw stream.
        "deflate" -> attempt { InflaterInputStream(ByteArrayInputStream(raw)) }
            ?: attempt { InflaterInputStream(ByteArrayInputStream(raw), Inflater(true)) }

        else -> null
    }
}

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
    if (!text) return if (complete) binary(bytes, size, null, type) else BodyCapture.Incomplete("", size)
    val content = String(bytes, type.charsetOrUtf8())
    return when {
        !complete -> BodyCapture.Incomplete(content, size)
        !whole -> BodyCapture.Truncated(content, size)
        else -> BodyCapture.Captured(content, size)
    }
}

/** Media files are the bulk of an app's traffic and useless as text, so only their size is kept. */
private fun MediaType.isMedia(): Boolean = type.lowercase() in setOf("image", "video", "audio")

private fun binary(bytes: ByteArray, size: Long, reason: String?, type: MediaType? = null): BodyCapture.Binary {
    if (reason == null && type != null && type.isMedia()) {
        return BodyCapture.Binary(size, null, "not kept: ${type.type}/${type.subtype}")
    }
    // okio's encoder, because java.util.Base64 needs API 26.
    return BodyCapture.Binary(
        size,
        if (size <= MAX_CAPTURED_BODY_BYTES && bytes.size.toLong() == size) bytes.toByteString().base64() else null,
        reason,
    )
}
