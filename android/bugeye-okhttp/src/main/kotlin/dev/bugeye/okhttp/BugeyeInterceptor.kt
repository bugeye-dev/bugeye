package dev.bugeye.okhttp

import dev.bugeye.mocking.MockHeaderRules
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import java.io.IOException
import java.io.InterruptedIOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Logger
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ByteString.Companion.decodeBase64
import okio.buffer

/** Add it last among application interceptors, so it sees the auth headers others add. */
public class BugeyeInterceptor internal constructor(private val host: CaptureHost) : Interceptor {

    public constructor() : this(BugeyeCaptureHost)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!host.isInstalled) return chain.proceed(request)

        val startedAt = System.currentTimeMillis()
        val startNanos = System.nanoTime()
        val plan = planRequestBody(request)
        val sent = SentRequest(request, plan)

        // A broken mock rule must never fail a real request.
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
                plan.tee?.captureWithoutSending()
                try {
                    return serveMock(startedAt, startNanos, sent, outcome, mock)
                } catch (e: IOException) {
                    throw e
                } catch (_: RuntimeException) {
                    log.warning("Could not serve the mock; sending the call to the network")
                }
            }
        }

        val outgoing = plan.tee?.let { request.newBuilder().method(request.method, it).build() } ?: request
        val followUps = FollowUpListener.attachTo(chain.call())
        val response = try {
            chain.proceed(outgoing)
        } catch (e: IOException) {
            recordFailure(startedAt, startNanos, sent, e, mock, followUps?.followed().orEmpty())
            throw e
        } finally {
            followUps?.stop()
        }

        return recordResponse(startedAt, startNanos, sent, response, mock)
    }

    private class SentRequest(val request: Request, private val plan: BodyPlan) {
        val body: BodyCapture get() = plan.tee?.capture() ?: plan.fixed

        fun bodyFor(leg: Request): BodyCapture = if (leg.body == null) BodyCapture.Absent else body
    }

    private class BodyPlan(val fixed: BodyCapture, val tee: TeeRequestBody? = null)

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
            outcome.headers.forEach { (name, value) ->
                if (MockHeaderRules.isValid(name, value)) {
                    builder.addHeader(name, value)
                } else if (warned.add(name)) {
                    log.warning("Dropped mock header \"$name\": the name or value is not valid HTTP")
                }
            }
            val mediaType = outcome.headers.firstOrNull { it.first.equals("Content-Type", ignoreCase = true) }
                ?.second?.toMediaTypeOrNull()
            val mockResponse = builder.body(bytes.toResponseBody(mediaType)).build()
            val capture = if (bytes.isEmpty()) {
                BodyCapture.Captured("", 0)
            } else {
                captureBody(bytes, bytes.size.toLong(), true, mediaType, mockResponse.header("Content-Encoding"))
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

        is MockOutcome.Passthrough -> throw IllegalStateException("passthrough is not served")
    }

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
        followed: List<FollowUp> = emptyList(),
    ) {
        if (followed.isEmpty()) {
            runCatching {
                host.record(
                    exchangeOf(
                        nextId(), startedAt, startNanos, sent, null, BodyCapture.Absent, error, mock, HttpExchange.State.FAILED,
                    )
                )
            }
            return
        }
        // The chain broke after a redirect, so the failed request is the last one sent.
        val ownStart = maxOf(startedAt, recordHops(startedAt, sent, followed.map { it.response }, mock))
        val request = followed.last().next
        runCatching {
            host.record(
                exchangeOf(
                    request, sent.bodyFor(request), nextId(), ownStart,
                    elapsedMillis(startNanos + (ownStart - startedAt) * 1_000_000), null, BodyCapture.Absent, error, null,
                    HttpExchange.State.FAILED,
                )
            )
        }
    }

    private fun recordResponse(
        startedAt: Long,
        startNanos: Long,
        sent: SentRequest,
        response: Response,
        mock: HttpExchange.MockRecord?,
    ): Response {
        val prior = generateSequence(response.priorResponse) { it.priorResponse }.toList().asReversed()
        val redirected = prior.isNotEmpty()
        val ownStart = if (redirected) {
            maxOf(startedAt, response.sentRequestAtMillis, recordHops(startedAt, sent, prior, mock))
        } else {
            startedAt
        }
        val ownNanos = startNanos + (ownStart - startedAt) * 1_000_000
        val request = if (redirected) response.request else sent.request
        val requestBody = sent.bodyFor(request)
        val ownMock = if (redirected) null else mock
        val id = nextId()

        val body = response.body ?: return response
        val tee = if (!response.hasBody()) {
            null
        } else {
            TeeResponseBody(body, response.header("Content-Encoding")) { capture, failure ->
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
                    request, requestBody, id, ownStart, elapsedMillis(ownNanos), response, initial, null, ownMock, state,
                )
            )
        }
        return if (tee == null) response else response.newBuilder().body(tee).build()
    }

    /** Records followed responses, oldest first, and returns when the last one arrived. */
    private fun recordHops(
        callStartedAt: Long,
        sent: SentRequest,
        hops: List<Response>,
        mock: HttpExchange.MockRecord?,
    ): Long {
        var previousEnd = callStartedAt
        hops.forEachIndexed { index, hop ->
            val start = if (hop.sentRequestAtMillis > 0) maxOf(hop.sentRequestAtMillis, previousEnd) else previousEnd
            val end = if (hop.receivedResponseAtMillis > 0) maxOf(hop.receivedResponseAtMillis, start) else start
            previousEnd = end
            runCatching {
                host.record(
                    exchangeOf(
                        hop.request, sent.bodyFor(hop.request), nextId(), start, end - start, hop, HOP_BODY, null,
                        mock.takeIf { index == 0 }, HttpExchange.State.COMPLETED, redirectHop = true,
                    )
                )
            }
        }
        return previousEnd
    }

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

    /** OkHttp adds Content-Type and Content-Length only later. */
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

    private fun planRequestBody(request: Request): BodyPlan {
        val body = request.body ?: return BodyPlan(BodyCapture.Absent)
        if (body.isDuplex() || body.isOneShot()) return BodyPlan(BodyCapture.NotReadable("streamed body"))
        val length = runCatching { body.contentLength() }.getOrDefault(-1L)
        if (body is MultipartBody) {
            return BodyPlan(BodyCapture.NotReadable("multipart, ${body.parts.size} parts, ${sizeLabel(length)}"))
        }
        // Signing interceptors downstream cast to FormBody, so the original goes out untouched.
        if (body is FormBody) {
            val bytes = Buffer().also { body.writeTo(it) }.readByteArray()
            return BodyPlan(captureBody(bytes, bytes.size.toLong(), true, body.contentType(), null))
        }
        if (length > MAX_CAPTURED_BODY_BYTES && body.contentType().isTextType()) return BodyPlan(BodyCapture.TooLarge(length))
        return BodyPlan(BodyCapture.NotReadable("not sent"), TeeRequestBody(body, request.header("Content-Encoding")))
    }

    private fun sizeLabel(length: Long) = if (length >= 0) "$length bytes" else "unknown size"

    /** Headers are stored as sent, tokens included, so ship Bugeye in debug builds only. */
    private fun Headers.toPairs(): List<Pair<String, String>> = List(size) { index -> name(index) to value(index) }

    private companion object {
        private val idGenerator = AtomicLong()
        private fun nextId() = idGenerator.incrementAndGet()
        private const val SLEEP_STEP_MILLIS = 50L
        private val log = Logger.getLogger("Bugeye")
        private val warned: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

        // OkHttp closes a followed response's body before any interceptor or listener could read it.
        private val HOP_BODY = BodyCapture.NotReadable("dropped by OkHttp")
    }
}
