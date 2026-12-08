package dev.bugeye.runtime.export

import dev.bugeye.runtime.tools.AppData
import dev.bugeye.runtime.tools.AppDataSnapshot
import dev.bugeye.runtime.tools.ToolRegistry
import dev.bugeye.runtime.tools.ToolRunner
import dev.bugeye.tools.ChoiceTool
import dev.bugeye.tools.InfoTool
import dev.bugeye.tools.SessionDataTool
import kotlinx.coroutines.runBlocking

import dev.bugeye.events.EventDelivery
import dev.bugeye.mocking.FailKind
import dev.bugeye.mocking.MockAction
import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashRecord
import dev.bugeye.runtime.events.EventEntry
import dev.bugeye.runtime.events.EventValues
import dev.bugeye.runtime.mocking.MockBodyEncoding
import dev.bugeye.runtime.mocking.MockCondition
import dev.bugeye.runtime.mocking.MockHeader
import dev.bugeye.runtime.mocking.MockMatchType
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.persist.Base64Codec
import dev.bugeye.runtime.startup.LaunchRecord
import dev.bugeye.runtime.webview.StorageOp
import dev.bugeye.runtime.webview.WebPhase
import dev.bugeye.runtime.webview.WebSession
import java.io.File
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject

internal object ExportFixtures {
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
        mock: HttpExchange.MockRecord? = null,
        redirectHop: Boolean = false,
        state: HttpExchange.State = if (error != null) HttpExchange.State.FAILED else HttpExchange.State.COMPLETED,
    ) = HttpExchange(
        id = id, startedAtMillis = at, method = method, url = url,
        host = "api.example.test", path = "/v1/items",
        requestHeaders = requestHeaders, requestBody = requestBody,
        responseCode = code, responseMessage = message, responseHeaders = responseHeaders, responseBody = responseBody,
        durationMillis = durationMillis, error = error, timeToHeadersMillis = timeToHeadersMillis,
        mock = mock, redirectHop = redirectHop, state = state,
    )

    fun exchanges(): List<HttpExchange> = listOf(
        exchange(
            8, "GET", "https://api.example.test/v1/final", BASE + 7_000,
            responseHeaders = listOf("Content-Type" to "image/png"), responseBody = BodyCapture.Binary(3, "AQID"),
        ),
        exchange(
            7, "POST", "https://api.example.test/v1/start", BASE + 6_000, code = 301, message = "Moved Permanently",
            requestHeaders = listOf("Content-Type" to "application/octet-stream"), requestBody = BodyCapture.Binary(3, "AQID"),
            responseHeaders = listOf("Location" to "https://api.example.test/v1/final"), responseBody = BodyCapture.Absent,
            redirectHop = true, mock = HttpExchange.MockRecord("22222222-3333-4444-8555-666666666666", "Watch", MockAction.PASSTHROUGH, 0),
        ),
        exchange(
            6, "GET", "https://cdn.example.test/logo.png", BASE + 5_000,
            responseHeaders = listOf("Content-Type" to "image/png"), responseBody = BodyCapture.Binary(2_048), durationMillis = 80,
        ),
        exchange(5, "GET", "https://api.example.test/v1/slow", BASE + 4_000, message = null,
            responseHeaders = emptyList(), responseBody = BodyCapture.Pending, state = HttpExchange.State.IN_FLIGHT),
        exchange(
            4, "GET", "https://api.example.test/v1/mocked", BASE + 3_000, mock = HttpExchange.MockRecord("11111111-2222-4333-8444-555555555555", "Mock items", MockAction.RESPOND, 250),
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

    private fun props(vararg pairs: Pair<String, Any?>) = EventValues.properties(mapOf(*pairs))

    fun events(): List<EventEntry> = listOf(
        EventEntry(
            name = "login", properties = props("method" to "password", "auth_token" to "tok-1"),
            category = "auth", id = 2, timestampMillis = BASE + 2_000,
            deliveries = listOf(
                EventEntry.Delivery(
                    "analytics", EventDelivery.Status.SENT_WITH_CHANGES, sentName = "login_v2",
                    sentProperties = props("method" to "password"), droppedKeys = listOf("auth_token"),
                ),
            ),
        ),
        EventEntry(name = "open", properties = props("screen" to "home"), id = 1, timestampMillis = BASE + 1_000),
    )

    fun crashLines(): List<String> = listOf(
        CrashRecord(
            kind = CrashKind.UNCAUGHT, type = "IllegalStateException", message = "boom", stackTrace = "at a.b(C.kt:1)",
            threadName = "main", id = "00000001-0000-4000-8000-000000000001", timestampMillis = BASE + 500,
        ).toJson().toString(),
        CrashRecord(
            kind = CrashKind.BREADCRUMB, type = "nav", message = "opened cart", stackTrace = null, threadName = null,
            details = mapOf("screen" to "cart"), id = "00000002-0000-4000-8000-000000000002", timestampMillis = BASE + 900,
        ).toJson().toString(),
    )

    fun webVisits(): List<WebSession> = listOf(
        WebSession(
            title = "Checkout", requestedUrl = "https://shop.example.test/pay?token=t1", loadedUrl = "https://shop.example.test/pay?token=t1&x=1",
            attributes = mapOf("campaign" to "spring"), authToken = "SECRET-TOKEN", payload = "{\"card\":\"4111\"}",
            localStorage = listOf(
                WebSession.StorageWrite(StorageOp.SET, "session_id", "s-1", BASE + 10),
                WebSession.StorageWrite(StorageOp.CLEAR, null, null, BASE + 20),
            ),
            navigations = listOf(WebSession.Navigation("https://shop.example.test/pay", WebPhase.STARTED, BASE + 5)),
            id = "00000003-0000-4000-8000-000000000003", timestampMillis = BASE + 1,
        ),
    )

    fun launchRecords(): List<LaunchRecord> = listOf(
        LaunchRecord("coldStart", null, 820, BASE + 1),
        LaunchRecord("milestone", "secondaryContent", 1_400, BASE + 2),
    )

    fun rules(): List<MockRule> = listOf(
        MockRule(
            id = "0000000a-0000-4000-8000-00000000000a", name = "login",
            match = MockRule.Match(
                method = "POST",
                url = MockRule.UrlMatch(MockMatchType.PREFIX, "https://api.example.test/v1/login?api_key=k-123"),
                query = listOf(MockCondition("api_key", "k-123"), MockCondition("lang", "en")),
                headers = listOf(MockCondition("Authorization", "Bearer abc.def")),
            ),
            action = MockRule.Action.Respond(
                200, listOf(MockHeader("Content-Type", "application/json"), MockHeader("Set-Cookie", "sid=zzz")),
                "{\"access_token\":\"eyJabc\",\"name\":\"Ann\"}",
            ),
            delayMs = 300,
        ),
        MockRule(
            id = "0000000b-0000-4000-8000-00000000000b", name = "down", enabled = false,
            match = MockRule.Match(url = MockRule.UrlMatch(MockMatchType.CONTAINS, "/down")),
            action = MockRule.Action.Fail(FailKind.CUSTOM, "boom"),
        ),
        MockRule(
            id = "0000000c-0000-4000-8000-00000000000c", name = "b64",
            match = MockRule.Match(url = MockRule.UrlMatch(MockMatchType.EXACT, "/b64")),
            action = MockRule.Action.Respond(
                200, listOf(MockHeader("Content-Type", "application/json")),
                Base64Codec.encode("{\"password\":\"p\",\"ok\":1}".toByteArray()), MockBodyEncoding.BASE64,
            ),
        ),
    )

    fun snapshot() = SessionSnapshot(
        exchanges = exchanges(), events = events(), crashLines = crashLines(), webVisits = webVisits(),
        launchRecords = launchRecords(), flagOverrides = mapOf("newCheckout" to true), mockRules = rules(),
    )

    /** App data as the sample registers it, read through the real collector. */
    fun appData(masked: Boolean = true): AppDataSnapshot = runBlocking {
        val registry = ToolRegistry { }
        registry.register(InfoTool("user-id", "User ID", "Account", secret = false) { "u_48213" })
        registry.register(InfoTool("push-token", "Push token", "Account", secret = true) { "fcm:APA91bG-9f3a" })
        registry.register(InfoTool("region", "Region", "App", secret = false) { error("offline") })
        registry.register(ChoiceTool("env", "Environment", "App", listOf("Prod", "Staging", "Local"), null, { "Staging" }) { })
        registry.register(
            SessionDataTool("cart", "Cart", "application/json") {
                "{\"items\":[{\"sku\":\"tea-01\",\"qty\":2}],\"couponToken\":\"WINTER24-7f3a\"}"
            },
        )
        AppData.collect(registry.board.value, ToolRunner(), masked)!!
    }

    val app = SessionManifest.App(id = "com.example.shop", name = "Shop", version = "2.1", build = "77")
    val device = SessionManifest.Device(osVersion = "15", model = "Pixel 9", locale = "en-IN", timeZone = "Asia/Kolkata")

    fun entries(bundle: File): Pair<List<String>, Map<String, ByteArray>> = ZipFile(bundle).use { zip ->
        val names = zip.entries().asSequence().map { it.name }.toList()
        names to names.associateWith { zip.getInputStream(zip.getEntry(it)).readBytes() }
    }

    fun json(bytes: ByteArray) = JSONObject(String(bytes, Charsets.UTF_8))
    fun array(json: JSONObject, key: String): JSONArray = json.getJSONArray(key)
}
