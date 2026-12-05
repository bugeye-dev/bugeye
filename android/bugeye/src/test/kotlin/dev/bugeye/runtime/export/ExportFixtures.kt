package dev.bugeye.runtime.export

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture

/** Realistic data for the export tests. */
internal object ExportFixtures {
    /** 2026-12-05T10:40:00.000Z */
    const val BASE = 1_796_467_200_000L

    fun exchange(
        id: Long,
        method: String = "GET",
        url: String = "https://api.example.test/v1/items?page=2&q=a%20b+c",
        at: Long = BASE,
        requestHeaders: List<Pair<String, String>> = emptyList(),
        requestBody: BodyCapture = BodyCapture.Absent,
        code: Int? = 200,
        message: String? = "OK",
        responseHeaders: List<Pair<String, String>> = listOf("Content-Type" to "application/json"),
        responseBody: BodyCapture = BodyCapture.Captured("{}", 2),
        durationMillis: Long = 120,
        timeToHeadersMillis: Long = durationMillis,
        error: String? = null,
    ) = HttpExchange(
        id = id, startedAtMillis = at, method = method, url = url,
        host = "api.example.test", path = "/v1/items",
        requestHeaders = requestHeaders, requestBody = requestBody,
        responseCode = code, responseMessage = message, responseHeaders = responseHeaders, responseBody = responseBody,
        durationMillis = durationMillis, error = error, timeToHeadersMillis = timeToHeadersMillis,
    )

    /** Newest first, like the log; eight different shapes of call. */
    fun exchanges(): List<HttpExchange> = listOf(
        exchange(
            8, "GET", "https://api.example.test/v1/final", BASE + 7_000,
            responseHeaders = listOf("Content-Type" to "image/png"), responseBody = BodyCapture.Binary(3),
        ),
        exchange(
            7, "POST", "https://api.example.test/v1/start", BASE + 6_000, code = 301, message = "Moved Permanently",
            requestHeaders = listOf("Content-Type" to "application/octet-stream"), requestBody = BodyCapture.Binary(3),
            responseHeaders = listOf("Location" to "https://api.example.test/v1/final"), responseBody = BodyCapture.Absent,
        ),
        exchange(
            6, "GET", "https://cdn.example.test/logo.png", BASE + 5_000,
            responseHeaders = listOf("Content-Type" to "image/png"), responseBody = BodyCapture.Binary(2_048), durationMillis = 80,
        ),
        exchange(5, "GET", "https://api.example.test/v1/slow", BASE + 4_000, message = null,
            responseHeaders = emptyList(), responseBody = BodyCapture.Pending),
        exchange(
            4, "GET", "https://api.example.test/v1/mocked", BASE + 3_000,
            message = "Mocked by Bugeye",
            responseBody = BodyCapture.Captured("{\"ok\":true}", 11),
        ),
        exchange(
            3, "POST", "https://api.example.test/v1/upload", BASE + 2_000, code = null, message = null,
            requestHeaders = listOf("Content-Type" to "text/plain"), requestBody = BodyCapture.TooLarge(3_000_000),
            responseHeaders = emptyList(), responseBody = BodyCapture.Absent, error = "SocketTimeoutException: timeout",
            durationMillis = 10_000,
        ),
        exchange(
            2, "POST", "https://api.example.test/v1/login?api_key=k-123&lang=en", BASE + 1_000,
            requestHeaders = listOf(
                "Content-Type" to "application/json", "Authorization" to "Bearer abc.def",
                "Cookie" to "sid=s1; theme=dark",
            ),
            requestBody = BodyCapture.Captured("{\"user\":\"ann\",\"password\":\"hunter2\"}", 34),
            responseHeaders = listOf(
                "Content-Type" to "application/json; charset=utf-8",
                "Set-Cookie" to "session=abc123; Path=/; Secure; HttpOnly; Expires=Wed, 21 Oct 2026 07:28:00 GMT",
                "Set-Cookie" to "pref=1; Domain=example.test",
                "Location" to "https://api.example.test/next?token=zzz",
            ),
            responseBody = BodyCapture.Captured("{\"access_token\":\"eyJabc\",\"name\":\"Ann\"}", 38),
            durationMillis = 300, timeToHeadersMillis = 200,
        ),
        exchange(1, "GET", "https://api.example.test/v1/items?page=2&q=a%20b+c&flag", BASE, durationMillis = 120, timeToHeadersMillis = 90),
    )
}
