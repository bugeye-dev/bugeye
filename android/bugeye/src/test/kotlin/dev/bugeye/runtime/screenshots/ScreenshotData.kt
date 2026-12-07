package dev.bugeye.runtime.screenshots

import dev.bugeye.events.EventDelivery
import dev.bugeye.mocking.FailKind
import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.connectivity.NetworkSnapshot
import dev.bugeye.runtime.connectivity.ProbeAttempt
import dev.bugeye.runtime.connectivity.ProbeKind
import dev.bugeye.runtime.connectivity.ProbeState
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashRecord
import dev.bugeye.runtime.events.EventEntry
import dev.bugeye.runtime.events.EventValues
import dev.bugeye.runtime.mocking.MockCondition
import dev.bugeye.runtime.mocking.MockHeader
import dev.bugeye.runtime.mocking.MockMatchType
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.startup.LaunchMetric
import dev.bugeye.runtime.startup.LaunchSample
import dev.bugeye.runtime.webview.WebVisit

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
        exchange(
            7, "GET", "/v1/cart", 200, "OK", 75, 88,
            responseBody = json("""{"items":2,"total":2598}"""),
            mock = HttpExchange.MockRecord("r-1", "Cart", dev.bugeye.mocking.MockAction.RESPOND, 0),
        ),
        exchange(8, "POST", "/v1/auth/refresh", 200, "OK", 140, 214, responseBody = json("""{"ok":true}""")),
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

    /** Long header names, so the names break after hyphens or sit above their values. */
    fun longHeadersCall(): HttpExchange = exchange(
        id = 23,
        method = "PUT",
        path = "/v1/uploads/avatar.png",
        code = 200,
        message = "OK",
        secondsAgo = 20,
        durationMillis = 212,
        responseHeaders = listOf(
            "etag" to "\"5d8c72a5\"",
            "access-control-allow-credentials" to "true",
            "x-amz-server-side-encryption-customer-algorithm" to "AES256",
            "x-amz-server-side-encryption-customer-key-md5" to "ZjQyNzFiYjU0ODQ2NmE4OQ==",
            "strict-transport-security" to "max-age=31536000; includeSubDomains",
        ),
    )

    /** Nested JSON with a long string, so guides and the hanging indent show. */
    fun nestedCall(): HttpExchange = exchange(
        id = 21,
        method = "GET",
        path = "/v1/orders/o-9921",
        code = 200,
        message = "OK",
        secondsAgo = 8,
        durationMillis = 212,
        responseBody = json(
            """{"orderId":"o-9921","status":"confirmed","total":2598.0,"paid":true,"coupon":null,""" +
                """"customer":{"id":"u-42","name":"Ann Lee","address":{"line1":"12 Lake View Road, """ +
                """Bandra West, near the old clock tower","city":"Mumbai","pin":"400050"}},""" +
                """"items":[{"id":"p-101","qty":2,"price":1299,"tags":["gift","fragile"]},""" +
                """{"id":"p-207","qty":1,"price":0,"tags":[]}],"notes":{}}""",
        ),
    )

    /** A body cut off mid-object, as a broken server might send it. */
    fun invalidCall(): HttpExchange = exchange(
        id = 22,
        method = "GET",
        path = "/v1/cart",
        code = 200,
        message = "OK",
        secondsAgo = 5,
        durationMillis = 97,
        responseBody = json("""{"cartId":"c-7","items":[{"id":"p-101","qty":2},{"id":"p-207" "qty":1}]}"""),
    )

    private const val RULE_ID = "0000000a-0000-4000-8000-00000000000a"

    private const val BROKEN_RULE_ID = "0000000b-0000-4000-8000-00000000000b"

    fun brokenRuleId() = BROKEN_RULE_ID

    /** A response whose body misses a comma, for the body editor's error line. */
    fun brokenRule() = MockRule(
        id = BROKEN_RULE_ID,
        name = "Order with a typo",
        match = MockRule.Match(method = "GET", url = MockRule.UrlMatch(MockMatchType.CONTAINS, "/v1/orders")),
        action = MockRule.Action.Respond(
            status = 200,
            headers = listOf(MockHeader("Content-Type", "application/json")),
            body = "{\n  \"orderId\": \"o-9921\",\n  \"status\": \"confirmed\"\n  \"total\": 2598.0,\n" +
                "  \"paid\": true,\n  \"items\": [\n    {\"id\": \"p-101\", \"qty\": 2}\n  ]\n}",
        ),
    )

    /** A response with a delay, a failure that is switched off, and a pass-through. */
    fun rules(): List<MockRule> = listOf(
        MockRule(
            id = RULE_ID,
            name = "Checkout succeeds",
            match = MockRule.Match(
                method = "POST",
                url = MockRule.UrlMatch(MockMatchType.PREFIX, "https://$HOST/v1/checkout"),
                query = listOf(MockCondition("coupon", "WELCOME10")),
                headers = listOf(MockCondition("Accept-Language", "en-IN")),
            ),
            action = MockRule.Action.Respond(
                status = 200,
                headers = listOf(MockHeader("Content-Type", "application/json")),
                body = """{"orderId":"o-9921","status":"confirmed"}""",
            ),
            delayMs = 600,
        ),
        MockRule(
            name = "Offline profile",
            enabled = false,
            match = MockRule.Match(url = MockRule.UrlMatch(MockMatchType.CONTAINS, "/v1/profile")),
            action = MockRule.Action.Fail(FailKind.TIMEOUT),
        ),
        MockRule(
            name = "Watch recommendations",
            match = MockRule.Match(method = "GET", url = MockRule.UrlMatch(MockMatchType.REGEX, "/v1/recommend.*")),
            action = MockRule.Action.Passthrough,
        ),
    )

    fun ruleId() = RULE_ID

    private fun props(vararg pairs: Pair<String, Any?>) = EventValues.properties(mapOf(*pairs))

    fun events(): List<EventEntry> = listOf(
        EventEntry(
            name = "screen_view", properties = props("screen" to "home", "tab" to "for_you"),
            category = "navigation", id = 1, timestampMillis = BASE - 300_000,
        ),
        EventEntry(
            name = "add_to_cart", properties = props("product_id" to "p-101", "qty" to 2, "price" to 1299.0),
            category = "commerce", id = 2, timestampMillis = BASE - 120_000,
            deliveries = listOf(EventEntry.Delivery("analytics", EventDelivery.Status.SENT)),
        ),
        EventEntry(
            name = "purchase",
            properties = props("order_id" to "o-9921", "total" to 2598, "email" to "ann@example.test"),
            category = "commerce", id = 3, timestampMillis = BASE - 30_000,
            deliveries = listOf(
                EventEntry.Delivery(
                    "analytics", EventDelivery.Status.SENT_WITH_CHANGES, sentName = "purchase_v2",
                    sentProperties = props("order_id" to "o-9921", "total" to 2598), droppedKeys = listOf("email"),
                ),
            ),
        ),
    )

    fun globalProperties() = props("app_version" to "4.2.0", "plan" to "plus")

    fun crashes(): List<CrashRecord> = listOf(
        CrashRecord(
            kind = CrashKind.UNCAUGHT, type = "java.lang.IllegalStateException",
            message = "Cart was cleared while checking out",
            stackTrace = "java.lang.IllegalStateException: Cart was cleared while checking out\n" +
                "\tat com.shopfront.cart.CartRepository.total(CartRepository.kt:84)\n" +
                "\tat com.shopfront.checkout.CheckoutViewModel.pay(CheckoutViewModel.kt:57)\n" +
                "\tat com.shopfront.checkout.CheckoutScreenKt.CheckoutScreen\$lambda\$3(CheckoutScreen.kt:41)",
            threadName = "main", id = "00000001-0000-4000-8000-000000000001", timestampMillis = BASE - 3_600_000,
        ),
        CrashRecord(
            kind = CrashKind.HANDLED_ERROR, type = "java.io.IOException", message = "Unable to resolve host",
            stackTrace = "java.io.IOException: Unable to resolve host\n\tat okhttp3.internal.connection.RealCall.execute(RealCall.kt:154)",
            threadName = "OkHttp Dispatcher", id = "00000002-0000-4000-8000-000000000002",
            timestampMillis = BASE - 1_800_000,
        ),
        CrashRecord(
            kind = CrashKind.BREADCRUMB, type = "navigation", message = "opened checkout", stackTrace = null,
            threadName = null, id = "00000003-0000-4000-8000-000000000003", timestampMillis = BASE - 1_790_000,
        ),
        CrashRecord(
            kind = CrashKind.ABNORMAL_EXIT, type = "Low memory kill", message = "Killed by the system while in the foreground",
            stackTrace = null, threadName = null, id = "00000004-0000-4000-8000-000000000004",
            timestampMillis = BASE - 900_000,
        ),
    )

    /** Two freezes that raise the badge and two short ones that fold away. */
    fun freezes(): List<CrashRecord> = listOf(
        freeze(1, 2_400, BASE - 600_000, "com.shopfront.feed.FeedAdapter.bind(FeedAdapter.kt:112)"),
        freeze(2, 1_150, BASE - 420_000, "com.shopfront.image.Decoder.decode(Decoder.kt:48)"),
        freeze(3, 310, BASE - 240_000, "com.shopfront.prefs.Store.read(Store.kt:21)"),
        freeze(4, 280, BASE - 60_000, "com.shopfront.prefs.Store.read(Store.kt:21)"),
    )

    private fun freeze(n: Int, ms: Long, at: Long, frame: String) = CrashRecord(
        kind = CrashKind.HANG, type = "Main thread blocked", message = "Blocked for $ms ms", stackTrace = "at $frame",
        threadName = "main", details = mapOf("duration-ms" to ms.toString()),
        id = "0000000$n-0000-4000-8000-00000000010$n", timestampMillis = at,
    )

    fun webVisits(): List<WebVisit> = listOf(
        WebVisit(
            title = "Help centre", requestedUrl = "https://help.shopfront.example/returns",
            loadedUrl = "https://help.shopfront.example/returns", id = 1, timestampMillis = BASE - 900_000,
        ),
        WebVisit(
            title = "Checkout", requestedUrl = "https://pay.shopfront.example/session?token=t-77",
            loadedUrl = "https://pay.shopfront.example/session/confirm", authToken = "tok-3f9a",
            localStorage = listOf(
                WebVisit.LocalStorageEntry("cart_id", "c-7", BASE - 120_000),
                WebVisit.LocalStorageEntry("locale", "en-IN", BASE - 119_000),
            ),
            id = 2, timestampMillis = BASE - 120_000,
        ),
        WebVisit(
            title = "", requestedUrl = "https://shopfront.example/offers",
            loadedUrl = "https://shopfront.example/offers/winter", id = 3, timestampMillis = BASE - 20_000,
        ),
    )

    /** Samples for each metric, newest last, so [LaunchStats.add] puts the newest first. */
    fun launches(count: Int): List<LaunchSample> = (0 until count).flatMap { i ->
        val at = BASE - (count - i) * 3_600_000L
        listOf(
            LaunchSample(LaunchMetric.COLD_START, 820L + (i * 37L) % 240, at),
            LaunchSample(LaunchMetric.WARM_START, 410L + (i * 23L) % 120, at + 1),
            LaunchSample(LaunchMetric.HOT_START, 150L + (i * 11L) % 60, at + 2),
            LaunchSample(LaunchMetric.PRIMARY_CONTENT, 1_350L + (i * 53L) % 400, at + 3),
        )
    }

    fun network() = NetworkSnapshot(
        connected = true, transports = listOf("Wi-Fi"), validated = true, ipv4 = true, ipv6 = true,
    )

    private fun attempt(
        index: Int, kind: ProbeKind, ip: String, ok: Boolean, millis: Long, error: String? = null,
    ) = ProbeAttempt(
        index = index, kind = kind, target = ip, remoteIp = ip, ok = ok,
        detail = if (ok) "HTTP 200" else "failed", error = error, millis = millis,
    )

    /** Every attempt succeeded. */
    fun probeClean() = ProbeState(
        host = "api.shopfront.example", status = "Done: 4 of 4 succeeded",
        resolvedIps = listOf("203.0.113.10"),
        attempts = listOf(
            attempt(1, ProbeKind.APP, "203.0.113.10", true, 142),
            attempt(2, ProbeKind.APP_TLS12, "203.0.113.10", true, 151),
            attempt(3, ProbeKind.IP, "203.0.113.10", true, 98),
            attempt(4, ProbeKind.IP_TLS12, "203.0.113.10", true, 104),
        ),
    )

    /** IPv6 addresses fail the same way, so they fold into one group. */
    fun probeFailures(): ProbeState {
        val v6 = listOf("2001:db8::10", "2001:db8::11", "2001:db8::12")
        val noRoute = "This network has no route to the server."
        val failed = v6.flatMapIndexed { i, ip ->
            listOf(
                attempt(5 + i * 2, ProbeKind.IP, ip, false, 3_000, noRoute),
                attempt(6 + i * 2, ProbeKind.IP_TLS12, ip, false, 3_000, noRoute),
            )
        }
        return ProbeState(
            host = "api.shopfront.example", status = "Done: 4 of 10 succeeded",
            resolvedIps = listOf("203.0.113.10") + v6,
            attempts = probeClean().attempts + failed,
        )
    }
}
