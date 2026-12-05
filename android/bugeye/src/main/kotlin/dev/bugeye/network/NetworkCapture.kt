package dev.bugeye.network

import dev.bugeye.core.Bugeye
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange.BodyCapture
import java.io.IOException
import java.nio.charset.Charset
import java.util.concurrent.atomic.AtomicLong
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

/**
 * OkHttp interceptor that records every call into the Bugeye traffic log and applies mock rules.
 *
 * Add it as the last application interceptor so it sees the fully formed request, including any
 * auth headers other interceptors attached:
 * `OkHttpClient.Builder().addInterceptor(NetworkCapture()).build()`.
 *
 * When Bugeye is not installed every request takes a single-branch fast path with no buffering.
 */
class NetworkCapture : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!Bugeye.isInstalled) return chain.proceed(request)

        val id = idGenerator.incrementAndGet()
        val startedAt = System.currentTimeMillis()
        val startNanos = System.nanoTime()

        Bugeye.resolveMock(request.method, request.url.toString())?.let { outcome ->
            return serveMock(id, startedAt, startNanos, request, outcome)
        }

        val response = try {
            chain.proceed(request)
        } catch (e: IOException) {
            capture(id, startedAt, startNanos, request, response = null, error = e)
            throw e
        }

        return capture(id, startedAt, startNanos, request, response, error = null)
    }

    /**
     * Builds the canned result without touching the network. Runs on an OkHttp worker thread, so
     * the configured latency is a plain sleep rather than anything scheduler-based.
     */
    private fun serveMock(
        id: Long,
        startedAt: Long,
        startNanos: Long,
        request: Request,
        outcome: MockOutcome,
    ): Response {
        if (outcome.delayMillis > 0) {
            runCatching { Thread.sleep(outcome.delayMillis) }
        }

        return when (outcome) {
            is MockOutcome.Fail -> {
                val error = IOException(outcome.message)
                capture(id, startedAt, startNanos, request, response = null, error = error, mocked = true)
                throw error
            }

            is MockOutcome.Respond -> {
                val mediaType = outcome.contentType.toMediaTypeOrNull()
                val mockResponse = Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(outcome.code)
                    .message("Mocked by Bugeye")
                    .header("Content-Type", outcome.contentType)
                    .body(outcome.body.toResponseBody(mediaType))
                    .build()
                capture(id, startedAt, startNanos, request, mockResponse, error = null, mocked = true)
            }
        }
    }

    private fun capture(
        id: Long,
        startedAt: Long,
        startNanos: Long,
        request: Request,
        response: Response?,
        error: IOException?,
        mocked: Boolean = false,
    ): Response {
        // A capture failure must never take down a real request.
        val readableResponse = runCatching {
            val responseCapture = response?.let(::captureResponseBody)
            Bugeye.recordExchange(
                HttpExchange(
                    id = id,
                    startedAtMillis = startedAt,
                    method = request.method,
                    url = request.url.toString(),
                    host = request.url.host,
                    path = request.url.encodedPath,
                    requestHeaders = request.headers.toMap(),
                    requestBody = captureRequestBody(request),
                    responseCode = response?.code,
                    responseMessage = response?.message,
                    responseHeaders = response?.headers?.toMap().orEmpty(),
                    responseBody = responseCapture?.capture ?: BodyCapture.Absent,
                    durationMillis = (System.nanoTime() - startNanos) / 1_000_000,
                    error = error?.let { "${it::class.java.simpleName}: ${it.message}" },
                    mocked = mocked,
                )
            )
            responseCapture?.response
        }.getOrNull()

        return readableResponse ?: response ?: throw (error ?: IOException("no response"))
    }

    private fun captureRequestBody(request: Request): BodyCapture {
        val body = request.body ?: return BodyCapture.Absent
        if (body.isDuplex() || body.isOneShot()) {
            return BodyCapture.NotReadable("streamed body")
        }
        val length = runCatching { body.contentLength() }.getOrDefault(-1L)
        if (length < 0L) return BodyCapture.NotReadable("unknown length")
        if (length > MAX_CAPTURED_BODY_BYTES) return BodyCapture.TooLarge(length)

        return runCatching {
            val buffer = Buffer()
            body.writeTo(buffer)
            BodyCapture.Captured(
                content = buffer.readString(body.contentType()?.charset() ?: Charsets.UTF_8),
                byteCount = length,
            )
        }.getOrElse { BodyCapture.NotReadable(it::class.java.simpleName) }
    }

    /**
     * Reads the response body without consuming it. [okhttp3.ResponseBody] is single-shot, so the
     * bytes are re-wrapped into a fresh response for the caller.
     */
    private fun captureResponseBody(response: Response): CapturedResponse {
        val body = response.body ?: return CapturedResponse(response, BodyCapture.Absent)
        val length = body.contentLength()
        if (length > MAX_CAPTURED_BODY_BYTES) {
            return CapturedResponse(response, BodyCapture.TooLarge(length))
        }

        return runCatching {
            val source = body.source()
            // Pull at most one byte beyond the cap. Chunked responses report contentLength -1, so
            // requesting Long.MAX_VALUE here would buffer the whole body into memory before the
            // size check could reject it — the cap has to be enforced by how much we read.
            val exceedsCap = source.request(MAX_CAPTURED_BODY_BYTES + 1)
            if (exceedsCap) {
                CapturedResponse(
                    response,
                    BodyCapture.TooLarge(if (length >= 0) length else MAX_CAPTURED_BODY_BYTES + 1),
                )
            } else {
                // request() returned false, so the stream hit EOF within the cap and the whole
                // body now sits in okio's buffer, still re-readable by the caller.
                val snapshot = source.buffer.clone()
                val charset: Charset = body.contentType()?.charset() ?: Charsets.UTF_8
                CapturedResponse(
                    response,
                    BodyCapture.Captured(snapshot.readString(charset), snapshot.size),
                )
            }
        }.getOrElse {
            CapturedResponse(response, BodyCapture.NotReadable(it::class.java.simpleName))
        }
    }

    private data class CapturedResponse(val response: Response, val capture: BodyCapture)

    /**
     * Headers are captured verbatim, tokens included — the tools exist to reproduce a real call,
     * and a redacted Authorization makes the cURL export useless. Only ever install Bugeye in
     * debug or internal builds.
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
        val idGenerator = AtomicLong()

        /**
         * Bodies above this are never buffered — they are reported by size only. Large
         * uploads sent through the same client would otherwise be read entirely into memory.
         */
        const val MAX_CAPTURED_BODY_BYTES = 1L * 1024 * 1024 // 1 MB
    }
}

