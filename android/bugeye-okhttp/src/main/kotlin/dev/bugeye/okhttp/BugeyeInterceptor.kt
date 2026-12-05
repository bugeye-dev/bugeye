package dev.bugeye.okhttp

import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicLong
import okhttp3.Call
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer

/**
 * OkHttp interceptor that records every call into the Bugeye traffic log and applies mock rules.
 *
 * Add it as the last application interceptor so it sees the fully formed request, including any
 * auth headers other interceptors attached:
 * `OkHttpClient.Builder().addInterceptor(BugeyeInterceptor()).build()`.
 *
 * The response body is never read by the interceptor. The app receives it untouched, as it
 * arrives, while a copy of up to 1 MB of text is kept on the side; the recorded call is updated
 * when the app finishes reading or closes the body.
 *
 * Without the Bugeye runtime attached every request takes a single-branch fast path with no buffering.
 */
public class BugeyeInterceptor internal constructor(private val host: CaptureHost) : Interceptor {

    /** Creates an interceptor that records into the running Bugeye runtime, if there is one. */
    public constructor() : this(BugeyeCaptureHost)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!host.isInstalled) return chain.proceed(request)

        val id = idGenerator.incrementAndGet()
        val startedAt = System.currentTimeMillis()
        val startNanos = System.nanoTime()

        // A broken mock rule must never take down a real request.
        runCatching { host.resolveMock(request.method, request.url.toString()) }.getOrNull()?.let { outcome ->
            return serveMock(chain.call(), id, startedAt, startNanos, request, outcome)
        }

        val response = try {
            chain.proceed(request)
        } catch (e: IOException) {
            recordFailure(id, startedAt, startNanos, request, e, mocked = false)
            throw e
        }

        return recordResponse(id, startedAt, startNanos, request, response)
    }

    /**
     * Builds the canned result without touching the network. Runs on an OkHttp worker thread, so
     * the configured latency is a sleep that gives up as soon as the call is canceled.
     */
    private fun serveMock(
        call: Call,
        id: Long,
        startedAt: Long,
        startNanos: Long,
        request: Request,
        outcome: MockOutcome,
    ): Response {
        sleepUnlessCanceled(call, outcome.delayMillis)?.let { interrupted ->
            recordFailure(id, startedAt, startNanos, request, interrupted, mocked = true)
            throw interrupted
        }

        return when (outcome) {
            is MockOutcome.Fail -> {
                val error = IOException(outcome.message)
                recordFailure(id, startedAt, startNanos, request, error, mocked = true)
                throw error
            }

            is MockOutcome.Respond -> {
                val mockResponse = Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(outcome.code)
                    .message("Mocked by Bugeye")
                    .header("Content-Type", outcome.contentType)
                    .body(outcome.body.toResponseBody(outcome.contentType.toMediaTypeOrNull()))
                    .build()
                val body = BodyCapture.Captured(outcome.body, outcome.body.toByteArray().size.toLong())
                runCatching {
                    host.record(
                        exchangeOf(id, startedAt, startNanos, request, mockResponse, body, null, mocked = true)
                    )
                }
                mockResponse
            }
        }
    }

    /** Sleeps in short steps; returns the reason to abort, or null once [millis] have passed. */
    private fun sleepUnlessCanceled(call: Call, millis: Long): IOException? {
        val deadline = System.nanoTime() + millis * 1_000_000
        while (true) {
            if (call.isCanceled()) return IOException("Canceled")
            val remainingMillis = (deadline - System.nanoTime()) / 1_000_000
            if (remainingMillis <= 0) return null
            try {
                Thread.sleep(minOf(remainingMillis, SLEEP_STEP_MILLIS))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return InterruptedIOException("Interrupted while delaying a mocked response")
            }
        }
    }

    private fun recordFailure(
        id: Long,
        startedAt: Long,
        startNanos: Long,
        request: Request,
        error: IOException,
        mocked: Boolean,
    ) {
        // A capture failure must never take down a real request.
        runCatching {
            host.record(
                exchangeOf(id, startedAt, startNanos, request, null, BodyCapture.Absent, error, mocked)
            )
        }
    }

    /**
     * Records the call as soon as its headers arrive and returns [response] with its body wrapped
     * so the capture completes while the app reads.
     */
    private fun recordResponse(
        id: Long,
        startedAt: Long,
        startNanos: Long,
        request: Request,
        response: Response,
    ): Response {
        val body = response.body ?: return response
        val tee = if (body.contentLength() == 0L) {
            null
        } else {
            val kind = if (response.isEncoded()) BodyKind.BINARY else body.contentType().bodyKind()
            TeeResponseBody(body, kind) { capture ->
                host.update(id) { it.copy(responseBody = capture) }
            }
        }
        runCatching {
            val initial = if (tee == null) BodyCapture.Captured("", 0) else BodyCapture.Pending
            host.record(exchangeOf(id, startedAt, startNanos, request, response, initial, null, mocked = false))
        }
        return if (tee == null) response else response.newBuilder().body(tee).build()
    }

    private fun exchangeOf(
        id: Long,
        startedAt: Long,
        startNanos: Long,
        request: Request,
        response: Response?,
        responseBody: BodyCapture,
        error: IOException?,
        mocked: Boolean,
    ) = HttpExchange(
        id = id,
        startedAtMillis = startedAt,
        method = request.method,
        url = request.url.toString(),
        host = request.url.host,
        path = request.url.encodedPath,
        requestHeaders = requestHeadersOf(request),
        requestBody = captureRequestBody(request),
        responseCode = response?.code,
        responseMessage = response?.message,
        responseHeaders = response?.headers?.toMap().orEmpty(),
        responseBody = responseBody,
        durationMillis = (System.nanoTime() - startNanos) / 1_000_000,
        error = error?.let { "${it::class.java.simpleName}: ${it.message}" },
        mocked = mocked,
    )

    /** The headers as seen here plus the body's `Content-Type`, which OkHttp adds only later. */
    private fun requestHeadersOf(request: Request): Map<String, String> {
        val headers = request.headers.toMap().toMutableMap()
        val contentType = request.body?.contentType()
        if (contentType != null && headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
            headers["Content-Type"] = contentType.toString()
        }
        return headers
    }

    private fun captureRequestBody(request: Request): BodyCapture {
        val body = request.body ?: return BodyCapture.Absent
        if (body.isDuplex() || body.isOneShot()) {
            return BodyCapture.NotReadable("streamed body")
        }
        val length = runCatching { body.contentLength() }.getOrDefault(-1L)
        if (body is MultipartBody) {
            return BodyCapture.NotReadable("multipart, ${body.parts.size} parts, ${sizeLabel(length)}")
        }
        if (body.contentType().bodyKind() == BodyKind.BINARY) {
            return if (length >= 0) BodyCapture.Binary(length) else BodyCapture.NotReadable("binary, unknown length")
        }
        if (length > MAX_CAPTURED_BODY_BYTES) return BodyCapture.TooLarge(length)

        return runCatching {
            val sink = CappedSink(MAX_CAPTURED_BODY_BYTES)
            val buffered = sink.buffer()
            body.writeTo(buffered)
            buffered.flush()
            if (sink.totalBytes > MAX_CAPTURED_BODY_BYTES) {
                BodyCapture.TooLarge(sink.totalBytes)
            } else {
                BodyCapture.Captured(
                    content = sink.kept.readString(body.contentType().charsetOrUtf8()),
                    byteCount = sink.totalBytes,
                )
            }
        }.getOrElse { BodyCapture.NotReadable(it::class.java.simpleName) }
    }

    private fun sizeLabel(length: Long) = if (length >= 0) "$length bytes" else "unknown size"

    /** True when the body still carries a `Content-Encoding` OkHttp did not undo. */
    private fun Response.isEncoded(): Boolean {
        val encoding = header("Content-Encoding") ?: return false
        return !encoding.equals("identity", ignoreCase = true)
    }

    /**
     * Headers are captured verbatim, tokens included — the tools exist to reproduce a real call.
     * Anything copied or shared out of the tools is masked unless asked for otherwise. Only ever
     * install Bugeye in debug or internal builds.
     *
     * Note the explicit `headers` alias: inside `buildMap` the receiver is the MutableMap being
     * built, so an unqualified `size` / `name(i)` would resolve against the map rather than these
     * headers — which silently yields an empty result instead of a compile error.
     */
    private fun Headers.toMap(): Map<String, String> {
        val headers = this
        return buildMap {
            for (i in 0 until headers.size) {
                put(headers.name(i), headers.value(i))
            }
        }
    }

    private companion object {
        private val idGenerator = AtomicLong()
        private const val SLEEP_STEP_MILLIS = 50L
    }
}
