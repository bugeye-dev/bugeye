package dev.bugeye.runtime.export

import dev.bugeye.events.EventDelivery
import dev.bugeye.mocking.FailKind
import dev.bugeye.mocking.MockAction
import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashRecord
import dev.bugeye.runtime.events.EventEntry
import dev.bugeye.runtime.events.EventValues
import dev.bugeye.runtime.mocking.MockCondition
import dev.bugeye.runtime.mocking.MockHeader
import dev.bugeye.runtime.mocking.MockMatchType
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.startup.LaunchRecord
import dev.bugeye.runtime.webview.StorageOp
import dev.bugeye.runtime.webview.WebPhase
import dev.bugeye.runtime.webview.WebSession
import dev.bugeye.runtime.tools.AppData
import dev.bugeye.runtime.tools.ToolRegistry
import dev.bugeye.runtime.tools.ToolRunner
import dev.bugeye.tools.ActionTool
import dev.bugeye.tools.ChoiceTool
import dev.bugeye.tools.InfoTool
import dev.bugeye.tools.SessionDataTool
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Builds the web viewer's sample session: `BUGEYE_SAMPLE_DIR=<dir> ./gradlew :bugeye:testDebugUnitTest --tests '*SampleSessionTest'`. */
class SampleSessionTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun buildsTheSampleSession() {
        val dir = System.getProperty("bugeye.sample.dir")?.takeIf { it.isNotEmpty() }?.let(::File)
        val screenshot = dir?.let { File(it, "screenshot.png") }?.takeIf { it.exists() }?.readBytes()
        val exporter = SessionExporter(APP, DEVICE, File(folder.root, "out"), clock = { CREATED })
        val bundle = exporter.export(
            SessionSnapshot(
                exchanges = exchanges(), events = events(), crashLines = crashLines(), webVisits = webVisits(),
                launchRecords = launches(), flagOverrides = mapOf("newCheckout" to true, "couponStacking" to false),
                mockRules = rules(), appData = appData(),
            ),
            SessionExportOptions(
                notes = "Checkout fails with coupon WINTER24, then the app crashes on retry.",
                screenshotPng = screenshot,
            ),
        )
        val (names, contents) = ExportFixtures.entries(bundle)

        assertEquals("manifest.json", names.first())
        assertEquals(17, ExportFixtures.json(contents.getValue("network.har")).getJSONObject("log").getJSONArray("entries").length())
        assertEquals(9, ExportFixtures.json(contents.getValue("events.json")).getJSONArray("events").length())
        val appData = ExportFixtures.json(contents.getValue("app-data.json"))
        assertEquals(listOf("user-id", "push-token"), (0 until 2).map { appData.getJSONArray("info").getJSONObject(it).getString("id") })
        assertEquals("••••", appData.getJSONArray("info").getJSONObject(1).getString("value"))

        if (dir == null) return
        dir.mkdirs()
        bundle.copyTo(File(dir, "sample.bugeye"), overwrite = true)
        assertTrue(File(dir, "sample.bugeye").length() < 300_000)
    }

    private companion object {
        const val CREATED = 1_796_636_460_000L
        const val START = CREATED - 150_000L
        const val HOST = "https://api.fernway.example"
        const val INVENTORY_RULE = "5d1c2a10-7b3e-4c55-9a21-3f0e8a6b1c01"
        const val TIMEOUT_RULE = "5d1c2a10-7b3e-4c55-9a21-3f0e8a6b1c02"
        const val SLOW_RULE = "5d1c2a10-7b3e-4c55-9a21-3f0e8a6b1c03"
        const val JWT = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiJ1LTIwNDgiLCJleHAiOjE3OTY2NDAwNjB9.c2lnbmF0dXJlLWZvci1zYW1wbGU"

        val APP = SessionManifest.App(id = "com.example.fernway", name = "Fernway", version = "2.4.0", build = "412")
        val DEVICE = SessionManifest.Device(osVersion = "15", model = "Pixel 8", locale = "en-US", timeZone = "Europe/Lisbon")

        /** Registered like the sample app's tools, and read the way an export reads them. */
        fun appData() = runBlocking {
            val tools = ToolRegistry { }
            tools.register(InfoTool("user-id", "User ID", "Account", secret = false) { "u-2048" })
            tools.register(InfoTool("push-token", "Push token", "Account", secret = true) { "fcm:APA91bG-sample-9f3a" })
            tools.register(ActionTool("log-out", "Log out test user", "Account", "Signs the test user out.", true) { null })
            tools.register(ChoiceTool("env", "Environment", "App", listOf("Prod", "Staging", "Local"), null, { "Staging" }) { })
            tools.register(
                SessionDataTool("cart", "Cart", "application/json") {
                    "{\"cartId\":\"c-3317\",\"items\":[{\"sku\":\"tea-sampler\",\"qty\":2,\"price\":1299}],\"coupon\":\"WINTER24\",\"total\":2598}"
                },
            )
            AppData.collect(tools.board.value, ToolRunner(), masked = true)!!
        }

        fun at(seconds: Double) = START + (seconds * 1000).toLong()

        fun json(text: String) = BodyCapture.Captured(text, text.toByteArray().size.toLong())

        fun headers(authed: Boolean, rid: String, body: Boolean = false) = buildList {
            add("User-Agent" to "Fernway/2.4.0 Android")
            add("Accept" to "application/json")
            if (authed) add("Authorization" to "Bearer $JWT")
            if (body) add("Content-Type" to "application/json; charset=utf-8")
            add("X-Request-Id" to rid)
        }

        fun reply(vararg extra: Pair<String, String>) = listOf(
            "Content-Type" to "application/json; charset=utf-8", "Cache-Control" to "no-store",
        ) + extra

        fun call(
            id: Long,
            method: String,
            url: String,
            seconds: Double,
            durationMillis: Long,
            timeToHeadersMillis: Long = durationMillis * 3 / 4,
            code: Int? = 200,
            message: String? = "OK",
            authed: Boolean = true,
            requestBody: BodyCapture = BodyCapture.Absent,
            responseHeaders: List<Pair<String, String>> = reply(),
            responseBody: BodyCapture = BodyCapture.Absent,
            error: String? = null,
            mock: HttpExchange.MockRecord? = null,
            redirectHop: Boolean = false,
            state: HttpExchange.State = if (error != null) HttpExchange.State.FAILED else HttpExchange.State.COMPLETED,
        ): HttpExchange {
            val rest = url.substringAfter("://")
            return HttpExchange(
                id = id, startedAtMillis = at(seconds), method = method, url = url,
                host = rest.substringBefore('/'), path = "/" + rest.substringAfter('/').substringBefore('?'),
                requestHeaders = headers(authed, "req-%04d".format(id), requestBody !is BodyCapture.Absent),
                requestBody = requestBody, responseCode = code, responseMessage = message,
                responseHeaders = responseHeaders, responseBody = responseBody,
                durationMillis = durationMillis, error = error, timeToHeadersMillis = timeToHeadersMillis,
                mock = mock, redirectHop = redirectHop, state = state,
            )
        }

        fun catalog(): String {
            val colours = listOf("sand", "slate", "ember", "moss", "ink", "clay")
            val tags = listOf("winter", "outdoor", "waterproof", "wool", "recycled", "limited")
            val sb = StringBuilder("{\"season\":\"winter\",\"generatedAt\":\"2026-12-07T09:38:31Z\",\"currency\":\"USD\",\"categories\":[")
            val cats = listOf("Outerwear", "Packs", "Camp", "Knitwear")
            sb.append(cats.indices.joinToString(",") { "{\"id\":\"c-${it + 1}\",\"name\":\"${cats[it]}\",\"featured\":${it % 2 == 0}}" })
            sb.append("],\"items\":[")
            sb.append(
                (0 until 64).joinToString(",") { i ->
                    val colour = colours[i % colours.size]
                    val price = 24.0 + (i * 7) % 140
                    "{\"id\":\"p-${100 + i * 3}\",\"sku\":\"FW-${1000 + i}\",\"name\":\"${if (i % 9 == 0) "Caf\\u00e9 apron" else "Trail layer ${i + 1}"}\"," +
                        "\"category\":\"c-${i % 4 + 1}\",\"price\":$price,\"discount\":${if (i % 5 == 0) "0.10" else "null"}," +
                        "\"weightGrams\":${if (i % 7 == 0) "1e3" else (180 + i * 11).toString()},\"inStock\":${i % 6 != 5},\"rating\":${3.5 + (i % 15) / 10.0}," +
                        "\"colours\":[\"$colour\",\"${colours[(i + 2) % colours.size]}\"],\"tags\":[\"${tags[i % tags.size]}\",\"${tags[(i + 3) % tags.size]}\"]," +
                        "\"dimensions\":{\"w\":${20 + i % 30},\"h\":${30 + i % 40},\"unit\":\"cm\"}," +
                        "\"description\":\"Built for short days and long walks: brushed lining, taped seams and a hood that stays put. Model ${i + 1}.\"," +
                        "\"images\":[\"https://cdn.fernway.example/img/p-${100 + i * 3}.webp\",\"https://cdn.fernway.example/img/p-${100 + i * 3}-b.webp\"]," +
                        "\"shipping\":{\"free\":${price > 90},\"regions\":[\"eu-west\",\"eu-central\",\"uk\"],\"eta\":{\"min\":2,\"max\":${3 + i % 4}}}," +
                        "\"reviews\":{\"count\":${12 + i * 3},\"average\":${4.0 + (i % 10) / 10.0},\"latest\":null}}"
                },
            )
            sb.append("],\"promos\":{\"banner\":\"Warm layers for short days\",\"stackable\":false,\"ends\":null}}")
            return sb.toString()
        }

        fun exchanges(): List<HttpExchange> = listOf(
            call(
                16, "GET", "$HOST/v1/reviews?product=p-204", 140.0, 800, 800, message = null,
                responseHeaders = emptyList(), responseBody = BodyCapture.Pending, state = HttpExchange.State.IN_FLIGHT,
            ),
            call(
                15, "POST", "$HOST/v1/checkout", 135.0, 2_000, 2_000, code = null, message = null,
                requestBody = json("{\"cartId\":\"c-3317\",\"paymentMethod\":\"card\",\"coupon\":\"WINTER24\"}"),
                responseHeaders = emptyList(), error = "SocketTimeoutException: timeout",
                mock = HttpExchange.MockRecord(TIMEOUT_RULE, "Checkout timeout", MockAction.FAIL, 2_000),
            ),
            call(
                14, "POST", "$HOST/v1/checkout", 120.0, 1_240, 1_180, code = 500, message = "Internal Server Error",
                requestBody = json("{\"cartId\":\"c-3317\",\"paymentMethod\":\"card\",\"coupon\":\"WINTER24\"}"),
                responseBody = json("{\"error\":\"payment_declined_upstream\",\"traceId\":\"8f14e45f-ceea-467a-9575-6f1d2a6a1c0b\"}"),
            ),
            call(
                13, "GET", "$HOST/v2/coupons/WINTER24", 90.4, 140,
                responseBody = json("{\"code\":\"WINTER24\",\"percentOff\":15,\"minSubtotal\":150.0,\"expiresAt\":\"2026-12-31T23:59:59Z\"}"),
            ),
            call(
                12, "GET", "$HOST/v1/coupons/WINTER24", 90.0, 60, code = 302, message = "Found", redirectHop = true,
                responseHeaders = listOf("Location" to "$HOST/v2/coupons/WINTER24", "Cache-Control" to "no-store"),
            ),
            call(
                11, "GET", "$HOST/v1/promos/winter", 95.0, 85, code = 404, message = "Not Found",
                responseBody = json("{\"error\":\"promo_not_found\",\"promo\":\"winter\"}"),
            ),
            call(
                10, "POST", "$HOST/v1/auth/refresh", 60.0, 210, 190, authed = false,
                requestBody = json("{\"refreshToken\":\"rt-9c1f4e7a2b5d8031\"}"),
                responseHeaders = reply("Set-Cookie" to "session=7f3a9c01d2e84b56; Path=/; Secure; HttpOnly; SameSite=Lax"),
                responseBody = json("{\"accessToken\":\"$JWT\",\"expiresIn\":3600,\"tokenType\":\"Bearer\"}"),
            ),
            call(
                9, "GET", "$HOST/v1/cart", 40.0, 95,
                responseBody = json("{\"cartId\":\"c-3317\",\"items\":[{\"id\":\"p-101\",\"qty\":1},{\"id\":\"p-204\",\"qty\":1}],\"subtotal\":177.0,\"currency\":\"USD\"}"),
            ),
            call(
                8, "POST", "$HOST/v1/wishlist", 20.0, 130, code = 201, message = "Created",
                requestBody = json("{\"productId\":\"p-412\"}"), responseBody = json("{\"saved\":true,\"count\":4}"),
            ),
            call(
                7, "GET", "$HOST/v1/inventory?ids=p-101,p-204,p-412,p-518", 9.0, 6, 5, message = "Mocked by Bugeye",
                responseBody = json("{\"p-101\":24,\"p-204\":3,\"p-412\":11,\"p-518\":5}"),
                mock = HttpExchange.MockRecord(INVENTORY_RULE, "Inventory: all in stock", MockAction.RESPOND, 0),
            ),
            call(
                6, "GET", "$HOST/v1/recommendations?for=u-2048", 2.6, 6_500, 6_420,
                responseBody = json("{\"items\":[\"p-412\",\"p-518\"],\"reason\":\"recently_viewed\"}"),
            ),
            call(
                5, "POST", "$HOST/v1/events", 5.0, 120, code = 202, message = "Accepted",
                requestBody = json("{\"events\":[\"app_open\",\"home_view\",\"cart_view\"]}"),
                responseBody = json("{\"accepted\":3}"),
            ),
            call(
                4, "GET", "$HOST/v1/stores/nearby?lat=38.72&lng=-9.14", 2.4, 175,
                responseBody = json("{\"stores\":[{\"id\":\"s-14\",\"city\":\"Lisbon\",\"open\":true}]}"),
            ),
            call(
                3, "GET", "https://cdn.fernway.example/img/hero-winter.webp", 2.0, 640, 90, authed = false,
                responseHeaders = listOf("Content-Type" to "image/webp", "Cache-Control" to "public, max-age=86400"),
                responseBody = BodyCapture.Binary(1_480_000),
            ),
            call(
                2, "GET", "$HOST/v1/catalog?season=winter", 1.5, 480, 210,
                responseBody = catalog().let { BodyCapture.Captured(it, it.toByteArray().size.toLong()) },
            ),
            call(
                1, "GET", "$HOST/v1/products?page=1&limit=20", 1.2, 160,
                responseBody = json(
                    "{\"page\":1,\"total\":4,\"items\":[" +
                        "{\"id\":\"p-101\",\"name\":\"Canvas tote\",\"price\":48.0,\"currency\":\"USD\",\"colour\":\"sand\",\"inStock\":true}," +
                        "{\"id\":\"p-204\",\"name\":\"Rain jacket\",\"price\":129.0,\"currency\":\"USD\",\"colour\":\"slate\",\"inStock\":true}," +
                        "{\"id\":\"p-412\",\"name\":\"Camp stove\",\"price\":64.0,\"currency\":\"USD\",\"colour\":\"ember\",\"inStock\":true}," +
                        "{\"id\":\"p-518\",\"name\":\"Trail pack\",\"price\":89.0,\"currency\":\"USD\",\"colour\":\"moss\",\"inStock\":false}]}",
                ),
            ),
            call(
                0, "GET", "$HOST/v1/session", 0.6, 110,
                responseBody = json("{\"userId\":\"u-2048\",\"tier\":\"member\",\"region\":\"eu-west\"}"),
            ),
        )

        fun props(vararg pairs: Pair<String, Any?>) = EventValues.properties(mapOf(*pairs))

        fun sent(vararg destinations: String) = destinations.map { EventEntry.Delivery(it, EventDelivery.Status.SENT) }

        val adsOff = EventEntry.Delivery("ads", EventDelivery.Status.NOT_SENT, notes = listOf("consent off"))

        fun events(): List<EventEntry> = listOf(
            EventEntry(
                "checkout_failed", props("status" to 500, "reason" to "payment_declined_upstream"),
                category = "commerce", id = 9, timestampMillis = at(120.9), deliveries = sent("analytics"),
            ),
            EventEntry(
                "checkout_started",
                props(
                    "cartId" to "c-3317", "items" to 2, "total" to 177.0, "coupon" to "WINTER24",
                    "lines" to listOf(mapOf("id" to "p-101", "qty" to 1), mapOf("id" to "p-204", "qty" to 1)),
                    "shipping" to mapOf("method" to "standard", "express" to false),
                ),
                category = "commerce", id = 8, timestampMillis = at(119.8), deliveries = sent("analytics") + adsOff,
            ),
            EventEntry(
                "coupon_applied", props("code" to "WINTER24", "percentOff" to 15),
                category = "commerce", id = 7, timestampMillis = at(91.0), deliveries = sent("analytics"),
            ),
            EventEntry(
                "screen_view", props("screen" to "cart"), category = "screen", id = 6, timestampMillis = at(39.8),
                deliveries = sent("analytics"),
            ),
            EventEntry(
                "add_to_cart", props("productId" to "p-204", "qty" to 1, "price" to 129.0),
                category = "commerce", id = 5, timestampMillis = at(30.0), deliveries = sent("analytics") + adsOff,
            ),
            EventEntry(
                "product_viewed", props("productId" to "p-204", "name" to "Rain jacket", "price" to 129.0, "currency" to "USD"),
                category = "commerce", id = 4, timestampMillis = at(24.0), deliveries = sent("analytics"),
            ),
            EventEntry(
                "screen_view", props("screen" to "product"), category = "screen", id = 3, timestampMillis = at(23.5),
                deliveries = sent("analytics"),
            ),
            EventEntry(
                "screen_view", props("screen" to "home"), category = "screen", id = 2, timestampMillis = at(1.0),
                deliveries = sent("analytics"),
            ),
            EventEntry(
                "app_open", props("push_token" to "fcm-9a8b7c6d5e4f3a2b1c0d", "coldStart" to true),
                category = "lifecycle", id = 1, timestampMillis = at(0.2),
                deliveries = listOf(
                    EventEntry.Delivery(
                        "analytics", EventDelivery.Status.SENT_WITH_CHANGES, sentName = "App Open",
                        sentProperties = props("coldStart" to true), droppedKeys = listOf("push_token"),
                    ),
                    adsOff,
                ),
            ),
        )

        const val FATAL_STACK = """java.lang.IllegalStateException: Coupon WINTER24 applied to an empty cart (c-3317)
	at com.example.fernway.cart.CartStore.discountedTotal(CartStore.kt:42)
	at com.example.fernway.cart.CartViewModel.recalculate(CartViewModel.kt:88)
	at com.example.fernway.cart.CartViewModel.access${'$'}recalculate(CartViewModel.kt:21)
	at com.example.fernway.cart.CartViewModel${'$'}retryCheckout${'$'}1.invokeSuspend(CartViewModel.kt:64)
	at kotlin.coroutines.jvm.internal.BaseContinuationImpl.resumeWith(ContinuationImpl.kt:33)
	at kotlinx.coroutines.DispatchedTask.run(DispatchedTask.kt:108)
	at androidx.compose.ui.platform.AndroidUiDispatcher.performTrampolineDispatch(AndroidUiDispatcher.android.kt:81)
	at androidx.compose.ui.platform.AndroidUiDispatcher.access${'$'}performTrampolineDispatch(AndroidUiDispatcher.android.kt:41)
	at androidx.compose.ui.platform.AndroidUiDispatcher${'$'}dispatchCallback${'$'}1.run(AndroidUiDispatcher.android.kt:57)
	at android.view.Choreographer${'$'}CallbackRecord.run(Choreographer.java:1899)
	at android.view.Choreographer.doCallbacks(Choreographer.java:1388)
	at android.view.Choreographer.doFrame(Choreographer.java:1317)
	at android.view.Choreographer${'$'}FrameDisplayEventReceiver.run(Choreographer.java:1881)
	at android.os.Handler.handleCallback(Handler.java:958)
	at android.os.Handler.dispatchMessage(Handler.java:99)
	at android.os.Looper.loopOnce(Looper.java:222)
	at android.os.Looper.loop(Looper.java:314)
	at android.app.ActivityThread.main(ActivityThread.java:8663)
	at java.lang.reflect.Method.invoke(Native Method)
	at com.android.internal.os.RuntimeInit${'$'}MethodAndArgsCaller.run(RuntimeInit.java:565)
	at com.android.internal.os.ZygoteInit.main(ZygoteInit.java:1135)
Caused by: java.util.NoSuchElementException: List is empty.
	at kotlin.collections.CollectionsKt___CollectionsKt.first(_Collections.kt:197)
	at com.example.fernway.cart.CartStore.lineTotal(CartStore.kt:57)
	at com.example.fernway.cart.CartStore.discountedTotal(CartStore.kt:40)
	... 19 more"""

        fun crashLines(): List<String> {
            fun record(kind: CrashKind, type: String, message: String?, seconds: Double, n: Int, stack: String? = null, thread: String? = null, details: Map<String, String> = emptyMap()) =
                CrashRecord(
                    kind, type, message, stack, thread, details, "c0ffee00-0000-4000-8000-%012d".format(n), at(seconds),
                ).toJson().toString()
            return listOf(
                record(CrashKind.BREADCRUMB, "nav", "Opened Home", 1.0, 1),
                record(CrashKind.BREADCRUMB, "nav", "Opened product p-204", 23.5, 2),
                record(CrashKind.BREADCRUMB, "cart", "Added p-204 to cart", 30.0, 3),
                record(CrashKind.BREADCRUMB, "nav", "Opened Cart", 39.8, 4),
                record(CrashKind.BREADCRUMB, "cart", "Applied coupon WINTER24", 91.0, 5),
                record(
                    CrashKind.HANDLED_ERROR, "HttpException", "HTTP 500 on POST /v1/checkout", 121.5, 6,
                    "HttpException: HTTP 500 on POST /v1/checkout\n\tat com.example.fernway.net.CheckoutApi.place(CheckoutApi.kt:31)\n" +
                        "\tat com.example.fernway.cart.CartViewModel.placeOrder(CartViewModel.kt:52)",
                    "main",
                ),
                record(
                    CrashKind.HANG, "AnrWatchdog", "Main thread unresponsive for 820 ms", 128.0, 7,
                    "\tat com.example.fernway.cart.CartStore.discountedTotal(CartStore.kt:38)\n" +
                        "\tat com.example.fernway.cart.CartViewModel.recalculate(CartViewModel.kt:88)\n" +
                        "\tat android.os.Handler.dispatchMessage(Handler.java:99)\n\tat android.os.Looper.loop(Looper.java:314)",
                    "main", mapOf("duration-ms" to "820", "top-app-frame" to "com.example.fernway.cart.CartStore.discountedTotal(CartStore.kt:38)"),
                ),
                record(
                    CrashKind.UNCAUGHT, "java.lang.IllegalStateException", "Coupon WINTER24 applied to an empty cart (c-3317)",
                    141.0, 8, FATAL_STACK, "main",
                ),
            )
        }

        fun webVisits(): List<WebSession> = listOf(
            WebSession(
                title = "Payment", requestedUrl = "https://pay.fernway.example/checkout?cart=c-3317&session=st-91",
                loadedUrl = "https://pay.fernway.example/checkout?cart=c-3317&session=st-91",
                attributes = mapOf("flow" to "checkout"), authToken = "NOT-EXPORTED-TOKEN", payload = "{\"card\":\"4111111111111111\"}",
                localStorage = listOf(
                    WebSession.StorageWrite(StorageOp.SET, "cartId", "c-3317", at(112.4)),
                    WebSession.StorageWrite(StorageOp.SET, "authToken", JWT, at(112.6)),
                    WebSession.StorageWrite(StorageOp.REMOVE, "promoBanner", null, at(113.1)),
                ),
                navigations = listOf(
                    WebSession.Navigation("https://pay.fernway.example/checkout?cart=c-3317&session=st-91", WebPhase.STARTED, at(112.0)),
                    WebSession.Navigation("https://pay.fernway.example/checkout?cart=c-3317&session=st-91", WebPhase.COMMITTED, at(112.5)),
                    WebSession.Navigation("https://pay.fernway.example/checkout", WebPhase.HISTORY_UPDATED, at(113.0)),
                    WebSession.Navigation("https://pay.fernway.example/checkout?cart=c-3317&session=st-91", WebPhase.FINISHED, at(113.5)),
                ),
                id = "7e57ab1e-0000-4000-8000-000000000001", timestampMillis = at(112.0),
            ),
        )

        fun launches(): List<LaunchRecord> {
            val day = 86_400_000L
            return listOf(
                LaunchRecord("coldStart", null, 820, CREATED - 150_000 - 100),
                LaunchRecord("fullyDrawn", null, 1_240, CREATED - 150_000 + 900),
                LaunchRecord("milestone", "secondaryContent", 1_610, CREATED - 150_000 + 1_300),
                LaunchRecord("hotStart", null, 140, CREATED - 3_600_000),
                LaunchRecord("warmStart", null, 410, CREATED - day / 2),
                LaunchRecord("coldStart", null, 760, CREATED - day),
                LaunchRecord("fullyDrawn", null, 1_120, CREATED - day + 800),
                LaunchRecord("warmStart", null, 380, CREATED - 2 * day),
                LaunchRecord("coldStart", null, 905, CREATED - 3 * day),
            )
        }

        fun rules(): List<MockRule> = listOf(
            MockRule(
                id = INVENTORY_RULE, name = "Inventory: all in stock",
                match = MockRule.Match(method = "GET", url = MockRule.UrlMatch(MockMatchType.CONTAINS, "/v1/inventory")),
                action = MockRule.Action.Respond(
                    200, listOf(MockHeader("Content-Type", "application/json")),
                    "{\"p-101\":24,\"p-204\":3,\"p-412\":11,\"p-518\":5}",
                ),
            ),
            MockRule(
                id = TIMEOUT_RULE, name = "Checkout timeout",
                match = MockRule.Match(
                    method = "POST", url = MockRule.UrlMatch(MockMatchType.PREFIX, "$HOST/v1/checkout"),
                ),
                action = MockRule.Action.Fail(FailKind.TIMEOUT),
                delayMs = 2_000,
            ),
            MockRule(
                id = SLOW_RULE, name = "Slow recommendations", enabled = false,
                match = MockRule.Match(url = MockRule.UrlMatch(MockMatchType.CONTAINS, "/v1/recommendations")),
                action = MockRule.Action.Passthrough,
                delayMs = 3_000,
            ),
        )
    }
}
