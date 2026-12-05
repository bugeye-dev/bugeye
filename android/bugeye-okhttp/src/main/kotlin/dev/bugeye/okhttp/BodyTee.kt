package dev.bugeye.okhttp

import dev.bugeye.network.HttpExchange.BodyCapture
import java.io.IOException
import java.nio.charset.Charset
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit
import okhttp3.MediaType
import okhttp3.RequestBody
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.ForwardingSink
import okio.ForwardingSource
import okio.blackholeSink
import okio.buffer

/** Bodies above this are cut in the capture; the app still gets them whole. */
internal const val MAX_CAPTURED_BODY_BYTES = 1L * 1024 * 1024

internal fun MediaType?.isTextType(): Boolean {
    if (this == null) return false
    val subtype = subtype.lowercase()
    return type.equals("text", ignoreCase = true) ||
        subtype == "x-www-form-urlencoded" ||
        TEXT_SUBTYPE_WORDS.any { it in subtype }
}

private val TEXT_SUBTYPE_WORDS = listOf("json", "xml", "javascript", "graphql", "ndjson", "event-stream", "jwt")

internal fun MediaType?.charsetOrUtf8(): Charset = this?.charset() ?: Charsets.UTF_8

/** Passes bytes through untouched and copies a prefix aside, so streams like SSE get no added latency. */
internal class TeeResponseBody(
    private val delegate: ResponseBody,
    private val contentEncoding: String?,
    private val onFinished: (BodyCapture, IOException?) -> Unit,
) : ResponseBody() {

    private val lock = Any()
    private val copied = Buffer()
    private var totalBytes = 0L
    private val finished = AtomicBoolean(false)

    private val teeSource: BufferedSource by lazy {
        object : ForwardingSource(delegate.source()) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                val read = try {
                    super.read(sink, byteCount)
                } catch (e: IOException) {
                    finish(reachedEnd = false, failure = e)
                    throw e
                }
                if (read == -1L) finish(reachedEnd = true) else copy(sink, read)
                return read
            }

            override fun close() {
                // Readers like JSON may stop before EOF, so give the end a moment to show, as OkHttp's close does.
                val atEnd = !finished.get() && endsWithin(this@TeeResponseBody.delegate.source(), CLOSE_PROBE_MILLIS)
                try {
                    super.close()
                } finally {
                    finish(reachedEnd = atEnd)
                }
            }
        }.buffer()
    }

    override fun contentType(): MediaType? = delegate.contentType()

    override fun contentLength(): Long = delegate.contentLength()

    override fun source(): BufferedSource = teeSource

    private fun endsWithin(source: BufferedSource, millis: Long): Boolean {
        val timeout = source.timeout()
        val hadDeadline = timeout.hasDeadline()
        val originalRemaining = if (hadDeadline) timeout.deadlineNanoTime() - System.nanoTime() else Long.MAX_VALUE
        timeout.deadline(minOf(originalRemaining, TimeUnit.MILLISECONDS.toNanos(millis)), TimeUnit.NANOSECONDS)
        return try {
            source.exhausted()
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            false
        } finally {
            if (hadDeadline) timeout.deadlineNanoTime(System.nanoTime() + originalRemaining) else timeout.clearDeadline()
        }
    }

    private fun copy(sink: Buffer, read: Long) {
        synchronized(lock) {
            totalBytes += read
            val room = MAX_CAPTURED_BODY_BYTES - copied.size
            if (room > 0) {
                sink.copyTo(copied, sink.size - read, minOf(read, room))
            }
        }
    }

    private fun finish(reachedEnd: Boolean, failure: IOException? = null) {
        if (!finished.compareAndSet(false, true)) return
        val capture = runCatching {
            synchronized(lock) {
                val length = delegate.contentLength()
                // A failed read is never complete, even if every promised byte arrived.
                toCapture(complete = failure == null && (reachedEnd || (length >= 0 && totalBytes >= length)))
            }
        }.getOrElse { BodyCapture.NotReadable(it::class.java.simpleName) }
        runCatching { onFinished(capture, failure) }
    }

    private fun toCapture(complete: Boolean): BodyCapture =
        captureBody(copied.snapshot().toByteArray(), totalBytes, complete, delegate.contentType(), contentEncoding)
}

private const val CLOSE_PROBE_MILLIS = 100L

internal class TeeRequestBody(
    private val delegate: RequestBody,
    private val contentEncoding: String? = null,
    private val unsent: BodyCapture = BodyCapture.NotReadable("not sent"),
) : RequestBody() {

    private enum class Phase { NOT_STARTED, WRITING, DONE, FAILED, TOO_LARGE }

    private val lock = Any()
    private var phase = Phase.NOT_STARTED
    private var copied = Buffer()
    private var totalBytes = 0L

    override fun contentType(): MediaType? = delegate.contentType()

    override fun contentLength(): Long = delegate.contentLength()

    override fun isOneShot(): Boolean = delegate.isOneShot()

    override fun isDuplex(): Boolean = delegate.isDuplex()

    override fun writeTo(sink: BufferedSink) {
        // OkHttp may write again (redirect, retry); the last write wins.
        synchronized(lock) {
            phase = Phase.WRITING
            copied = Buffer()
            totalBytes = 0L
        }
        val tee = object : ForwardingSink(sink) {
            override fun write(source: Buffer, byteCount: Long) {
                synchronized(lock) {
                    totalBytes += byteCount
                    val room = MAX_CAPTURED_BODY_BYTES - copied.size
                    if (room > 0) source.copyTo(copied, 0, minOf(byteCount, room))
                }
                super.write(source, byteCount)
            }

            // OkHttp owns the sink, so don't close it.
            override fun close() = Unit
        }.buffer()
        try {
            delegate.writeTo(tee)
            tee.flush()
        } catch (e: Throwable) {
            synchronized(lock) { phase = Phase.FAILED }
            throw e
        }
        synchronized(lock) { phase = Phase.DONE }
    }

    /** Copies without sending, for mocked calls; stops once past the capture limit. */
    fun captureWithoutSending() {
        var seen = 0L
        val limited = object : ForwardingSink(blackholeSink()) {
            override fun write(source: Buffer, byteCount: Long) {
                seen += byteCount
                if (seen > MAX_CAPTURED_BODY_BYTES) throw BodyOverTheLimit()
                super.write(source, byteCount)
            }
        }.buffer()
        try {
            writeTo(limited)
        } catch (_: BodyOverTheLimit) {
            synchronized(lock) { phase = Phase.TOO_LARGE }
        } catch (_: Exception) {
            // The phase already records the failure.
        }
    }

    private class BodyOverTheLimit : IOException("body is over the capture limit")

    fun capture(): BodyCapture = synchronized(lock) {
        if (phase == Phase.NOT_STARTED) return unsent
        if (phase == Phase.TOO_LARGE) return BodyCapture.TooLarge(totalBytes)
        runCatching {
            captureBody(copied.snapshot().toByteArray(), totalBytes, phase == Phase.DONE, delegate.contentType(), contentEncoding)
        }.getOrElse { BodyCapture.NotReadable(it::class.java.simpleName) }
    }
}
