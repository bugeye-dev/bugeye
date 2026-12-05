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
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import okio.buffer

/**
 * OkHttp interceptor that records every call into the Bugeye traffic log and applies mock rules.
 *
 * Add it as the last application interceptor so it sees the fully formed request, including any
 * auth headers other interceptors attached:
 * `OkHttpClient.Builder().addInterceptor(BugeyeInterceptor()).build()`.
 *
 * The response body is never read by the interceptor. The app receives it untouched, as it
 * arrives, while a copy of up to 1 MiB of text, or of binary as base64, is kept on the side; the recorded call is updated
 * when the app finishes reading or closes the body. A text request body is copied while OkHttp
 * writes it, so it is written exactly once; binary bodies up to 1 MiB are copied the same way and
 * kept as base64; one-shot, duplex and multipart bodies are only described.
 *
 * Without the Bugeye runtime attached every request takes a single-branch fast path with no buffering.
 */
public class BugeyeInterceptor internal constructor(private val host: CaptureHost) : Interceptor {

    /** Creates an interceptor that records into the running Bugeye runtime, if there is one. */
    public constructor() : this(BugeyeCaptureHost)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!host.isInstalled) return chain.proceed(request)

        val startedAt = System.currentTimeMillis()
        val startNanos = System.nanoTime()
        // The body is copied while OkHttp writes it, so it is written exactly once.
        val plan = planRequestBody(request)
        val sent = SentRequest(request, plan)

        // A broken mock rule must never take down a real request. The rule sees the request as it
        // is sent from here, after the app's own interceptors have run.
        val outcome = runCatching {
            host.resolveMock(request.method, request.url.toString(), requestHeadersOf(request))
        }.getOrNull()
        val mock = outcome?.let {
            HttpExchange.MockRecord(it.ruleId, it.ruleName, it.action, it.delayMillis)
        }
        if (outcome != null) {
            sleepUnlessCanceled(chain.call(), outcome.delayMillis)?.let { interrupted ->
                recordFailure(startedAt, startNanos, sent, interrupted, mock)
                throw interrupted
            }
            if (outcome !is MockOutcome.Passthrough) {
                return serveMock(startedAt, startNanos, sent, outcome, mock)
            }
        }

        val outgoing = plan.tee?.let { request.newBuilder().method(request.method, it).build() } ?: request
        val response = try {
            chain.proceed(outgoing)
        } catch (e: IOException) {
            recordFailure(startedAt, startNanos, sent, e, mock)
            throw e
        }

        return recordResponse(startedAt, startNanos, sent, response, mock)
    }

    /** The request together with what was captured of its body. */
    private class SentRequest(val request: Request, private val plan: BodyPlan) {
        /** Read when the exchange is recorded, by which time the body has been written or not. */
        val body: BodyCapture get() = plan.tee?.capture() ?: plan.fixed
    }

    /** Either a fixed description of the request body, or a [tee] that captures it as it is sent. */
    private class BodyPlan(val fixed: BodyCapture, val tee: TeeRequestBody? = null)

    /**
     * Builds the canned result without touching the network. The configured latency has already
     * been served by the caller, as a sleep that gives up as soon as the call is canceled.
     */
    private fun serveMock(
        startedAt: Long,
        startNanos: Long,
        sent: SentRequest,
        outcome: MockOutcome,
        mock: HttpExchange.MockRecord?,
    ): Response = when (outcome) {
        is MockOutcome.Fail -> {
            val error = MockFailures.exception(outcome.kind, outcome.message)
            recordFailure(startedAt, startNanos, sent, error, mock)
            throw error
        }

        is MockOutcome.Respond -> {
            val bytes = outcome.bodyBase64.decodeBase64()?.toByteArray() ?: ByteArray(0)
            val builder = Response.Builder()
                .request(sent.request)
                .protocol(Protocol.HTTP_1_1)
                .code(outcome.code)
                .message("Mocked by Bugeye")
            // No implicit Content-Type: only the rule's own headers are sent.
            outcome.headers.forEach { (name, value) -> builder.addHeader(name, value) }
            val mediaType = outcome.headers.firstOrNull { it.first.equals("Content-Type", ignoreCase = true) }
                ?.second?.toMediaTypeOrNull()
            val mockResponse = builder.body(bytes.toResponseBody(mediaType)).build()
            val capture = when {
                bytes.isEmpty() -> BodyCapture.Captured("", 0)
                mediaType.bodyKind() == BodyKind.BINARY -> BodyCapture.Binary(
                    bytes.size.toLong(),
                    if (bytes.size <= MAX_CAPTURED_BODY_BYTES) bytes.toByteString().base64() else null,
                )
                else -> BodyCapture.Captured(String(bytes, mediaType.charsetOrUtf8()), bytes.size.toLong())
            }
            runCatching {
                host.record(
                    exchangeOf(
                        nextId(), startedAt, startNanos, sent, mockResponse, capture, null, mock, HttpExchange.State.COMPLETED,
                    )
                )
            }
            mockResponse
        }

        // Handled by the caller, which carries on to the network.
        is MockOutcome.Passthrough -> throw IllegalStateException("passthrough is not served")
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
        startedAt: Long,
        startNanos: Long,
        sent: SentRequest,
        error: IOException,
        mock: HttpExchange.MockRecord?,
    ) {
        // A capture failure must never take down a real request.
        runCatching {
            host.record(
                exchangeOf(
                    nextId(), startedAt, startNanos, sent, null, BodyCapture.Absent, error, mock, HttpExchange.State.FAILED,
                )
            )
        }
    }

    /**
     * Records the call as soon as its headers arrive and returns [response] with its body wrapped
     * so the capture completes while the app reads. The duration then covers the whole body: it is
     * updated when the body ends, fails or is closed, while the time to the headers is kept apart.
     * The call is [HttpExchange.State.IN_FLIGHT] until then.
     *
     * When OkHttp followed redirects, each earlier response is recorded first as a hop of its own
     * (see [recordHops]) and this exchange describes the last request made.
     */
    private fun recordResponse(
        startedAt: Long,
        startNanos: Long,
        sent: SentRequest,
        response: Response,
        mock: HttpExchange.MockRecord?,
    ): Response {
        val hops = recordHops(startedAt, sent, response, mock)
        // After a redirect this row starts where the last hop ended, not at the start of the whole call.
        val ownStart = if (hops.isEmpty()) startedAt else maxOf(startedAt, response.sentRequestAtMillis, hops.last())
        val ownNanos = startNanos + (ownStart - startedAt) * 1_000_000
        val request = if (hops.isEmpty()) sent.request else response.request
        val requestBody = if (hops.isNotEmpty() && request.body == null) BodyCapture.Absent else sent.body
        val id = nextId()

        val body = response.body ?: return response
        val tee = if (!response.hasBody()) {
            null
        } else {
            val kind = if (response.isEncoded()) BodyKind.BINARY else body.contentType().bodyKind()
            TeeResponseBody(body, kind) { capture, failure ->
                val total = elapsedMillis(ownNanos)
                host.update(id) {
                    it.copy(
                        responseBody = capture,
                        durationMillis = total,
                        error = failure?.let(::describe) ?: it.error,
                        state = if (failure != null) HttpExchange.State.FAILED else HttpExchange.State.COMPLETED,
                    )
                }
            }
        }
        runCatching {
            val initial = if (tee == null) BodyCapture.Captured("", 0) else BodyCapture.Pending
            val state = if (tee == null) HttpExchange.State.COMPLETED else HttpExchange.State.IN_FLIGHT
            host.record(
                exchangeOf(
                    request, requestBody, id, ownStart, elapsedMillis(ownNanos), response, initial, null, mock, state,
                )
            )
        }
        return if (tee == null) response else response.newBuilder().body(tee).build()
    }

    /**
     * Records every earlier response of a followed redirect chain, oldest first, each as a
     * completed [HttpExchange.redirectHop]. Returns the time each one was received, in order
     * (empty when there was no redirect).
     *
     * OkHttp hands an application interceptor only the final response and the earlier ones through
     * `priorResponse`, stripped of their bodies. So a hop has its request, status and headers, and
     * its own start and end from `sentRequestAtMillis` and `receivedResponseAtMillis`, but never a
     * body; and nothing is recorded for a redirect chain that ends in an exception.
     */
    private fun recordHops(
        callStartedAt: Long,
        sent: SentRequest,
        response: Response,
        mock: HttpExchange.MockRecord?,
    ): List<Long> {
        val prior = generateSequence(response.priorResponse) { it.priorResponse }.toList().asReversed()
        val received = ArrayList<Long>(prior.size)
        var previousEnd = callStartedAt
        for (hop in prior) {
            val start = if (hop.sentRequestAtMillis > 0) maxOf(hop.sentRequestAtMillis, previousEnd) else previousEnd
            val end = if (hop.receivedResponseAtMillis > 0) maxOf(hop.receivedResponseAtMillis, start) else start
            previousEnd = end
            received += end
            runCatching {
                val requestBody = if (hop.request.body == null) BodyCapture.Absent else sent.body
                host.record(
                    exchangeOf(
                        hop.request, requestBody, nextId(), start, end - start, hop, BodyCapture.Absent, null, mock,
                        HttpExchange.State.COMPLETED, redirectHop = true,
                    )
                )
            }
        }
        return received
    }

    /**
     * Whether bytes can follow the headers by HTTP rules: not for HEAD, 1xx, 204 and 304, nor for
     * `Content-Length: 0`. (OkHttp's own check is internal, so it is restated here.) Such a body
     * is never wrapped, so it cannot be left waiting for bytes that never come.
     */
    private fun Response.hasBody(): Boolean {
        if (request.method == "HEAD") return false
        if (code in 100..199 || code == 204 || code == 304) return false
        return body?.contentLength() != 0L
    }

    private fun elapsedMillis(startNanos: Long) = (System.nanoTime() - startNanos) / 1_000_000

    private fun describe(error: IOException) = "${error::class.java.simpleName}: ${error.message}"

    private fun exchangeOf(
        id: Long,
        startedAt: Long,
        startNanos: Long,
        sent: SentRequest,
        response: Response?,
        responseBody: BodyCapture,
        error: IOException?,
        mock: HttpExchange.MockRecord?,
        state: HttpExchange.State,
    ) = exchangeOf(
        sent.request, sent.body, id, startedAt, elapsedMillis(startNanos), response, responseBody, error, mock, state,
    )

    private fun exchangeOf(
        request: Request,
        requestBody: BodyCapture,
        id: Long,
        startedAt: Long,
        elapsedMillis: Long,
        response: Response?,
        responseBody: BodyCapture,
        error: IOException?,
        mock: HttpExchange.MockRecord?,
        state: HttpExchange.State,
        redirectHop: Boolean = false,
    ) = HttpExchange(
        id = id,
        startedAtMillis = startedAt,
        method = request.method,
        url = request.url.toString(),
        host = request.url.host,
        path = request.url.encodedPath,
        requestHeaders = requestHeadersOf(request),
        requestBody = requestBody,
        responseCode = response?.code,
        responseMessage = response?.message,
        responseHeaders = response?.headers?.toPairs().orEmpty(),
        responseBody = responseBody,
        durationMillis = elapsedMillis,
        error = error?.let(::describe),
        timeToHeadersMillis = elapsedMillis,
        mock = mock,
        redirectHop = redirectHop,
        state = state,
    )

    /**
     * The headers as seen here, plus the body's `Content-Type` and, when known, `Content-Length`,
     * which OkHttp adds only later.
     */
    private fun requestHeadersOf(request: Request): List<Pair<String, String>> {
        val headers = request.headers.toPairs().toMutableList()
        fun missing(name: String) = headers.none { it.first.equals(name, ignoreCase = true) }
        val body = request.body
        val contentType = body?.contentType()
        if (contentType != null && missing("Content-Type")) headers += "Content-Type" to contentType.toString()
        val length = body?.let { runCatching { it.contentLength() }.getOrDefault(-1L) } ?: -1L
        if (length >= 0 && missing("Content-Length")) headers += "Content-Length" to length.toString()
        return headers
    }

    /**
     * Decides how to record the request body. Bodies that must not be touched (one-shot, duplex),
     * multipart and binary ones are only described. Text is copied by a [TeeRequestBody] while
     * OkHttp writes it.
     */
    private fun planRequestBody(request: Request): BodyPlan {
        val body = request.body ?: return BodyPlan(BodyCapture.Absent)
        if (body.isDuplex() || body.isOneShot()) return BodyPlan(BodyCapture.NotReadable("streamed body"))
        val length = runCatching { body.contentLength() }.getOrDefault(-1L)
        if (body is MultipartBody) {
            return BodyPlan(BodyCapture.NotReadable("multipart, ${body.parts.size} parts, ${sizeLabel(length)}"))
        }
        if (body.contentType().bodyKind() == BodyKind.BINARY) {
            // Over the cap only the size is kept, so the body is not copied at all.
            if (length > MAX_CAPTURED_BODY_BYTES) return BodyPlan(BodyCapture.Binary(length))
            val unsent = if (length >= 0) BodyCapture.Binary(length) else BodyCapture.NotReadable("binary, unknown length")
            return BodyPlan(unsent, TeeRequestBody(body, BodyKind.BINARY, unsent))
        }
        if (length > MAX_CAPTURED_BODY_BYTES) return BodyPlan(BodyCapture.TooLarge(length))
        return BodyPlan(BodyCapture.NotReadable("not sent"), TeeRequestBody(body))
    }

    private fun sizeLabel(length: Long) = if (length >= 0) "$length bytes" else "unknown size"

    /** True when the body still carries a `Content-Encoding` OkHttp did not undo. */
    private fun Response.isEncoded(): Boolean {
        val encoding = header("Content-Encoding") ?: return false
        return !encoding.equals("identity", ignoreCase = true)
    }

    /**
     * Headers are captured verbatim, tokens included, in wire order and with duplicates kept — the
     * tools exist to reproduce a real call. Anything copied or shared out of the tools is masked
     * unless asked for otherwise. Only ever install Bugeye in debug or internal builds.
     */
    private fun Headers.toPairs(): List<Pair<String, String>> = List(size) { index -> name(index) to value(index) }

    private companion object {
        private val idGenerator = AtomicLong()
        private fun nextId() = idGenerator.incrementAndGet()
        private const val SLEEP_STEP_MILLIS = 50L
    }
}
