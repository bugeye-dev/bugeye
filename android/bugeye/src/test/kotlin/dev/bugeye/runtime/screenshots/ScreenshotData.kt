package dev.bugeye.runtime.screenshots

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture

/** Fake data for the screenshots. Times are fixed so the images never change from one run to the next. */
internal object ScreenshotData {
    /** 2026-12-04 09:41:00 UTC. */
    const val BASE = 1_796_377_260_000L

    private const val HOST = "api.shopfront.example"

    private val jsonHeaders = listOf("Content-Type" to "application/json; charset=utf-8")

    fun exchange(
        id: Long,
        method: String,
        path: String,
        code: Int?,
        message: String?,
        secondsAgo: Long,
        durationMillis: Long,
        query: String = "",
        requestHeaders: List<Pair<String, String>> = emptyList(),
        requestBody: BodyCapture = BodyCapture.Absent,
        responseHeaders: List<Pair<String, String>> = jsonHeaders,
        responseBody: BodyCapture = BodyCapture.Absent,
        error: String? = null,
        redirectHop: Boolean = false,
        mock: HttpExchange.MockRecord? = null,
        state: HttpExchange.State = if (error != null) HttpExchange.State.FAILED else HttpExchange.State.COMPLETED,
    ) = HttpExchange(
        id = id,
        startedAtMillis = BASE - secondsAgo * 1_000,
        method = method,
        url = "https://$HOST$path$query",
        host = HOST,
        path = path,
        requestHeaders = requestHeaders,
        requestBody = requestBody,
        responseCode = code,
        responseMessage = message,
        responseHeaders = responseHeaders,
        responseBody = responseBody,
        durationMillis = durationMillis,
        error = error,
        mock = mock,
        redirectHop = redirectHop,
        state = state,
    )

    private fun json(text: String) = BodyCapture.Captured(text, text.length.toLong())

    /** One call of each kind the list can show, oldest first. */
    fun traffic(): List<HttpExchange> = listOf(
        exchange(
            1, "GET", "/v1/offers", 301, "Moved Permanently", 62, 38,
            responseHeaders = listOf("Location" to "https://$HOST/v2/offers"), redirectHop = true,
        ),
        exchange(
            2,
            "GET",
            "/v1/orders/9921",
            404,
            "Not Found",
            48,
            77,
            responseBody = json("""{"error":"order_not_found"}"""),
        ),
        exchange(
            3, "POST", "/v1/checkout", 500, "Internal Server Error", 33, 1_208,
            requestBody = json("""{"cartId":"c-7","payment":"upi"}"""),
            responseBody = json("""{"error":"internal","requestId":"r-5521"}"""),
        ),
        exchange(
            4, "GET", "/v1/recommendations", null, null, 9, 650,
            responseHeaders = emptyList(), responseBody = BodyCapture.Pending, state = HttpExchange.State.IN_FLIGHT,
        ),
        exchange(
            5,
            "PUT",
            "/v1/profile/avatar",
            null,
            null,
            4,
            10_000,
            error = "SocketTimeoutException: timeout",
        ),
        exchange(
            6, "GET", "/v1/products", 200, "OK", 2, 142, "?page=1&limit=20",
            responseBody = json("""{"items":[{"id":"p-101","name":"Canvas tote","price":1299}],"total":48}"""),
        ),
    )

    /** A call with headers and a body worth reading on both tabs. */
    fun detailCall(): HttpExchange = exchange(
        id = 20,
        method = "POST",
        path = "/v1/checkout",
        code = 200,
        message = "OK",
        secondsAgo = 12,
        durationMillis = 418,
        requestHeaders = listOf(
            "Content-Type" to "application/json",
            "Authorization" to "Bearer eyJhbGciOiJIUzI1NiJ9.e30.abc",
            "Accept-Language" to "en-IN",
        ),
        requestBody = json(
            """{"cartId":"c-7","payment":{"method":"upi","vpa":"ann@bank"},"coupon":null,"gift":false}""",
        ),
        responseHeaders = listOf(
            "Content-Type" to "application/json; charset=utf-8",
            "Cache-Control" to "no-store",
            "X-Request-Id" to "r-5521",
        ),
        responseBody = json(
            """{"orderId":"o-9921","status":"confirmed","total":2598,"items":[{"id":"p-101","qty":2,"price":1299}],""" +
                """"eta":"2026-12-07"}""",
        ),
    )
}
