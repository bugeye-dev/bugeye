package dev.bugeye.runtime.export

import dev.bugeye.mocking.MockAction
import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.export.ExportFixtures.exchange
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HarExporterTest {

    private fun entries(calls: List<dev.bugeye.network.HttpExchange>, masked: Boolean = true) =
        HarExporter(masked, "9.9").document(calls).getJSONObject("log").getJSONArray("entries")
            .let { array -> (0 until array.length()).map { array.getJSONObject(it) } }

    private fun one(call: dev.bugeye.network.HttpExchange, masked: Boolean = true) = entries(listOf(call), masked).single()

    @Test
    fun everyRequiredHarFieldIsPresent() {
        val log = HarExporter(true, "9.9").document(ExportFixtures.exchanges()).getJSONObject("log")
        assertEquals("1.2", log.getString("version"))
        assertEquals("Bugeye", log.getJSONObject("creator").getString("name"))
        assertEquals("9.9", log.getJSONObject("creator").getString("version"))
        for (entry in entries(ExportFixtures.exchanges())) {
            for (key in listOf("startedDateTime", "time", "request", "response", "cache", "timings", "_bugeye")) assertTrue(key, entry.has(key))
            val request = entry.getJSONObject("request")
            for (key in listOf("method", "url", "httpVersion", "cookies", "headers", "queryString", "headersSize", "bodySize")) {
                assertTrue("request.$key", request.has(key))
            }
            val response = entry.getJSONObject("response")
            for (key in listOf("status", "statusText", "httpVersion", "cookies", "headers", "content", "redirectURL", "headersSize", "bodySize")) {
                assertTrue("response.$key", response.has(key))
            }
            assertTrue(response.getJSONObject("content").has("size"))
            assertTrue(response.getJSONObject("content").has("mimeType"))
            for (key in listOf("send", "wait", "receive")) assertTrue(entry.getJSONObject("timings").has(key))
        }
    }

    @Test
    fun entriesAreOrderedOldestFirstAndStartedDateTimeIsIsoUtcWithMilliseconds() {
        val all = entries(ExportFixtures.exchanges())
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L), all.map { it.getJSONObject("_bugeye").getString("id").substring(0, 8).toLong(16) })
        assertEquals("2026-12-05T10:40:00.000Z", all.first().getString("startedDateTime"))
        assertEquals("2026-12-05T10:40:01.000Z", all[1].getString("startedDateTime"))
    }

    @Test
    fun timingsFollowTheSpec() {
        val completed = one(exchange(1, durationMillis = 300, timeToHeadersMillis = 200)).getJSONObject("timings")
        assertEquals(200, completed.getInt("wait"))
        assertEquals(100, completed.getInt("receive"))
        assertEquals(0, completed.getInt("send"))
        assertEquals(-1, completed.getInt("blocked"))
        assertEquals(300, completed.getInt("send") + completed.getInt("wait") + completed.getInt("receive"))

        val noHeaders = one(exchange(2, durationMillis = 150)).getJSONObject("timings")
        assertEquals(150, noHeaders.getInt("wait"))
        assertEquals(0, noHeaders.getInt("receive"))

        val inFlight = one(exchange(3, responseBody = BodyCapture.Pending, durationMillis = 77, state = HttpExchange.State.IN_FLIGHT))
        assertEquals(0, inFlight.getInt("time"))
        val timings = inFlight.getJSONObject("timings")
        assertEquals(0, timings.getInt("wait") + timings.getInt("receive") + timings.getInt("send"))
        assertEquals("inFlight", inFlight.getJSONObject("_bugeye").getString("state"))
        assertEquals(0, inFlight.getJSONObject("response").getInt("status"))
        assertEquals("absent", inFlight.getJSONObject("_bugeye").getJSONObject("responseBodyState").getString("state"))
    }

    @Test
    fun aFailedCallHasStatusZeroAndTheError() {
        val entry = one(ExportFixtures.exchanges().first { it.id == 3L })
        val response = entry.getJSONObject("response")
        assertEquals(0, response.getInt("status"))
        assertEquals("SocketTimeoutException: timeout", response.getString("_error"))
        assertEquals(-1, response.getInt("bodySize"))
        assertEquals("failed", entry.getJSONObject("_bugeye").getString("state"))
        assertEquals(10_000, entry.getInt("time"))
    }

    @Test
    fun maskedExportHidesSecretsInHeadersUrlBodiesAndCookies() {
        val entry = one(ExportFixtures.exchanges().first { it.id == 2L })
        val text = entry.toString()
        for (secret in listOf("hunter2", "eyJabc", "abc.def", "k-123", "abc123", "s1", "zzz")) assertFalse(secret, text.contains(secret))
        val request = entry.getJSONObject("request")
        assertEquals("https://api.example.test/v1/login?api_key=••••&lang=en", request.getString("url"))
        assertTrue(request.getJSONObject("postData").getString("text").contains("\"password\":\"••••\""))
        assertEquals("••••", request.getJSONArray("cookies").getJSONObject(0).getString("value"))
        assertEquals("sid", request.getJSONArray("cookies").getJSONObject(0).getString("name"))
        val response = entry.getJSONObject("response")
        assertEquals("••••", response.getJSONArray("cookies").getJSONObject(0).getString("value"))
        assertEquals("https://api.example.test/next?token=••••", response.getString("redirectURL"))
    }

    @Test
    fun unmaskedExportKeepsEverything() {
        val entry = one(ExportFixtures.exchanges().first { it.id == 2L }, masked = false)
        val request = entry.getJSONObject("request")
        assertTrue(request.getString("url").contains("api_key=k-123"))
        assertTrue(request.getJSONObject("postData").getString("text").contains("hunter2"))
        assertEquals("s1", request.getJSONArray("cookies").getJSONObject(0).getString("value"))
        assertEquals("theme", request.getJSONArray("cookies").getJSONObject(1).getString("name"))
        assertEquals("dark", request.getJSONArray("cookies").getJSONObject(1).getString("value"))
        assertTrue(entry.getJSONObject("response").getJSONObject("content").getString("text").contains("eyJabc"))
        assertEquals("abc123", entry.getJSONObject("response").getJSONArray("cookies").getJSONObject(0).getString("value"))
    }

    @Test
    fun setCookieAttributesAreParsed() {
        val cookies = one(ExportFixtures.exchanges().first { it.id == 2L }, masked = false).getJSONObject("response").getJSONArray("cookies")
        assertEquals(2, cookies.length())
        val first = cookies.getJSONObject(0)
        assertEquals("/", first.getString("path"))
        assertTrue(first.getBoolean("secure"))
        assertTrue(first.getBoolean("httpOnly"))
        assertEquals("2026-10-21T07:28:00.000Z", first.getString("expires"))
        assertEquals("example.test", cookies.getJSONObject(1).getString("domain"))
    }

    @Test
    fun aBinaryBodyKeepsItsSizeButNoText() {
        // This one is over the capture limit: its size is kept, not its bytes.
        val entry = one(ExportFixtures.exchanges().first { it.id == 6L })
        val content = entry.getJSONObject("response").getJSONObject("content")
        assertEquals(2_048, content.getInt("size"))
        assertEquals("image/png", content.getString("mimeType"))
        assertFalse(content.has("text"))
        assertFalse(content.has("encoding"))
        val state = entry.getJSONObject("_bugeye").getJSONObject("responseBodyState")
        assertEquals("binary", state.getString("state"))
        assertEquals(2_048, state.getInt("byteCount"))
    }

    @Test
    fun aBodyThatWasNotCapturedKeepsItsSizeAndReason() {
        val entry = one(
            exchange(
                1, "POST", requestBody = BodyCapture.TooLarge(2_000_000),
                responseBody = BodyCapture.NotReadable("one-shot stream"), responseHeaders = emptyList(),
            ),
        )
        val request = entry.getJSONObject("request")
        assertFalse(request.has("postData"))
        assertEquals(2_000_000, request.getInt("bodySize"))
        val response = entry.getJSONObject("response")
        assertEquals("x-unknown", response.getJSONObject("content").getString("mimeType"))
        assertEquals(0, response.getJSONObject("content").getInt("size"))
        assertEquals(-1, response.getInt("bodySize"))
        val custom = entry.getJSONObject("_bugeye")
        assertEquals("tooLarge", custom.getJSONObject("requestBodyState").getString("state"))
        assertEquals(2_000_000, custom.getJSONObject("requestBodyState").getInt("byteCount"))
        assertTrue(custom.getJSONObject("requestBodyState").has("reason"))
        assertEquals("one-shot stream", custom.getJSONObject("responseBodyState").getString("reason"))
        assertFalse(custom.getJSONObject("responseBodyState").has("text"))
    }

    @Test
    fun truncatedAndIncompleteBodiesCarryTextByteCountAndReason() {
        val entry = one(
            exchange(
                1, requestBody = BodyCapture.Truncated("abc", 900_000),
                responseBody = BodyCapture.Incomplete("par", 3),
            ),
        )
        assertEquals(900_000, entry.getJSONObject("request").getInt("bodySize"))
        assertEquals("abc", entry.getJSONObject("request").getJSONObject("postData").getString("text"))
        val custom = entry.getJSONObject("_bugeye")
        assertEquals("truncated", custom.getJSONObject("requestBodyState").getString("state"))
        assertEquals(900_000, custom.getJSONObject("requestBodyState").getInt("byteCount"))
        assertEquals("incomplete", custom.getJSONObject("responseBodyState").getString("state"))
        assertTrue(custom.getJSONObject("responseBodyState").has("reason"))
    }

    @Test
    fun duplicateHeadersKeepTheirOrderAndRepeats() {
        val entry = one(
            exchange(
                1, requestHeaders = listOf("X-A" to "1", "Accept" to "a", "X-A" to "2"),
                responseHeaders = listOf("Set-Cookie" to "a=1", "Content-Type" to "text/plain", "Set-Cookie" to "b=2"),
            ),
            masked = false,
        )
        val request = entry.getJSONObject("request").getJSONArray("headers")
        assertEquals(listOf("X-A=1", "Accept=a", "X-A=2"), (0 until 3).map { request.getJSONObject(it).let { h -> "${h.getString("name")}=${h.getString("value")}" } })
        val response = entry.getJSONObject("response")
        assertEquals(3, response.getJSONArray("headers").length())
        assertEquals(listOf("a", "b"), (0 until 2).map { response.getJSONArray("cookies").getJSONObject(it).getString("name") })
    }

    @Test
    fun everyCookieHeaderContributesCookies() {
        val entry = one(exchange(1, requestHeaders = listOf("Cookie" to "a=1; b=2", "cookie" to "c=3;")), masked = false)
        val cookies = entry.getJSONObject("request").getJSONArray("cookies")
        assertEquals(listOf("a", "b", "c"), (0 until cookies.length()).map { cookies.getJSONObject(it).getString("name") })
    }

    @Test
    fun queryStringIsPercentDecodedInOrderWithPlusKept() {
        val request = one(ExportFixtures.exchanges().first { it.id == 1L }, masked = false).getJSONObject("request")
        val query = request.getJSONArray("queryString")
        assertEquals(
            listOf("page=2", "q=a b+c", "flag="),
            (0 until query.length()).map { query.getJSONObject(it).let { q -> "${q.getString("name")}=${q.getString("value")}" } },
        )
        val none = one(exchange(1, url = "https://a.test/#frag?x=1")).getJSONObject("request").getJSONArray("queryString")
        assertEquals(0, none.length())
    }

    @Test
    fun bodySizeIsMinusOneWhenUnknownAndZeroWhenThereIsNoBody() {
        val request = one(exchange(1, requestBody = BodyCapture.Absent)).getJSONObject("request")
        assertEquals(0, request.getInt("bodySize"))
        assertFalse(request.has("postData"))
        assertEquals(-1, HarExporter.bodySize(BodyCapture.Pending))
        assertEquals(-1, HarExporter.bodySize(BodyCapture.NotReadable("x")))
    }

    @Test
    fun bugeyeObjectCarriesIdStateAndMock() {
        val mocked = one(ExportFixtures.exchanges().first { it.id == 4L }).getJSONObject("_bugeye")
        assertEquals("completed", mocked.getString("state"))
        assertEquals("respond", mocked.getJSONObject("mock").getString("action"))
        assertEquals(250, mocked.getJSONObject("mock").getInt("delayMs"))
        assertEquals("11111111-2222-4333-8444-555555555555", mocked.getJSONObject("mock").getString("ruleId"))
        assertEquals("Mock items", mocked.getJSONObject("mock").getString("ruleName"))
        assertTrue(mocked.getString("id").matches(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")))
        assertNull(one(exchange(1)).getJSONObject("_bugeye").optJSONObject("mock"))
        val failedMock = one(exchange(2, code = null, message = null, error = "boom", mock = HttpExchange.MockRecord("r", "Boom", MockAction.FAIL, 0))).getJSONObject("_bugeye")
        assertEquals("fail", failedMock.getJSONObject("mock").getString("action"))
    }

    @Test
    fun theTextIsValidJson() {
        JSONObject(HarExporter(true, "1").text(ExportFixtures.exchanges()))
    }

    @Test
    fun aKeptBinaryResponseIsBase64InContent() {
        val entry = one(
            exchange(
                1, responseHeaders = listOf("Content-Type" to "image/png"),
                responseBody = BodyCapture.Binary(3, "AQID"),
            ),
        )
        val content = entry.getJSONObject("response").getJSONObject("content")
        assertEquals("AQID", content.getString("text"))
        assertEquals("base64", content.getString("encoding"))
        assertEquals(3, content.getInt("size"))
        val state = entry.getJSONObject("_bugeye").getJSONObject("responseBodyState")
        assertEquals("binary", state.getString("state"))
        assertFalse(state.has("reason"))
    }

    @Test
    fun aKeptBinaryRequestIsBase64InPostData() {
        val entry = one(
            exchange(
                1, method = "POST", requestHeaders = listOf("Content-Type" to "application/octet-stream"),
                requestBody = BodyCapture.Binary(3, "AQID"),
            ),
        )
        val post = entry.getJSONObject("request").getJSONObject("postData")
        assertEquals("AQID", post.getString("text"))
        assertEquals("base64", post.getString("_encoding"))
        assertEquals("application/octet-stream", post.getString("mimeType"))
    }

    @Test
    fun aBinaryBodyOverTheLimitHasNoTextAndSaysWhy() {
        val entry = one(
            exchange(
                1, method = "POST", requestBody = BodyCapture.Binary(2_000_000),
                responseBody = BodyCapture.Binary(2_000_000),
            ),
        )
        assertFalse(entry.getJSONObject("request").has("postData"))
        val content = entry.getJSONObject("response").getJSONObject("content")
        assertFalse(content.has("text"))
        assertFalse(content.has("encoding"))
        assertEquals(2_000_000, content.getInt("size"))
        assertTrue(entry.getJSONObject("_bugeye").getJSONObject("responseBodyState").has("reason"))
    }

    private fun base64(text: String) = dev.bugeye.runtime.persist.Base64Codec.encode(text.toByteArray())

    private fun decodedContent(entry: JSONObject): String =
        String(dev.bugeye.runtime.persist.Base64Codec.decode(entry.getJSONObject("response").getJSONObject("content").getString("text"))!!)

    @Test
    fun aMaskedExportMasksTextHeldInABinaryResponse() {
        val secret = """{"Result":{"AccessToken":"eyJsecret","Other":"keep"}}"""
        val call = exchange(
            1, responseHeaders = listOf("Content-Type" to "application/x-amz-json-1.1"),
            responseBody = BodyCapture.Binary(secret.length.toLong(), base64(secret)),
        )
        val masked = decodedContent(one(call))
        assertFalse(masked, "eyJsecret" in masked)
        assertTrue(masked, "keep" in masked)
        assertEquals("base64", one(call).getJSONObject("response").getJSONObject("content").getString("encoding"))
        assertEquals(secret, decodedContent(one(call, masked = false)))
    }

    @Test
    fun aMaskedExportMasksTextHeldInABinaryRequest() {
        val secret = """{"password":"hunter2"}"""
        val call = exchange(
            1, method = "POST", requestHeaders = listOf("Content-Type" to "application/octet-stream"),
            requestBody = BodyCapture.Binary(secret.length.toLong(), base64(secret)),
        )
        val post = one(call).getJSONObject("request").getJSONObject("postData")
        assertEquals("base64", post.getString("_encoding"))
        assertFalse("hunter2" in String(dev.bugeye.runtime.persist.Base64Codec.decode(post.getString("text"))!!))
    }

    @Test
    fun aBinaryBodyWithNoTextInItIsExportedAsItIs() {
        val bytes = dev.bugeye.runtime.persist.Base64Codec.encode(byteArrayOf(0x89.toByte(), 0x50, 0, -1))
        val call = exchange(1, responseHeaders = listOf("Content-Type" to "image/png"), responseBody = BodyCapture.Binary(4, bytes))
        assertEquals(bytes, one(call).getJSONObject("response").getJSONObject("content").getString("text"))
    }

    @Test
    fun aMaskedExportOfAnEncodedBodyKeepsOnlyItsSize() {
        val secret = """{"access_token":"x"}"""
        val call = exchange(
            1, responseHeaders = listOf("Content-Type" to "application/json"),
            responseBody = BodyCapture.Binary(20, base64(secret), "encoded: br"),
        )
        val entry = one(call)
        assertFalse(entry.getJSONObject("response").getJSONObject("content").has("text"))
        assertEquals(20, entry.getJSONObject("response").getJSONObject("content").getInt("size"))
        assertEquals("encoded: br", entry.getJSONObject("_bugeye").getJSONObject("responseBodyState").getString("reason"))
        // Unmasked, the encoded bytes are kept as they came.
        assertEquals(base64(secret), one(call, masked = false).getJSONObject("response").getJSONObject("content").getString("text"))
    }

    @Test
    fun anEncodedBinaryBodyCarriesItsReason() {
        val entry = one(
            exchange(1, responseHeaders = listOf("Content-Type" to "application/json"), responseBody = BodyCapture.Binary(3, "AQID", "encoded: br")),
            masked = false,
        )
        val state = entry.getJSONObject("_bugeye").getJSONObject("responseBodyState")
        assertEquals("binary", state.getString("state"))
        assertEquals("encoded: br", state.getString("reason"))
    }

    @Test
    fun aPassthroughRuleAndARedirectHopAreWrittenToBugeye() {
        val call = exchange(
            1, mock = HttpExchange.MockRecord("rule-1", "Slow login", MockAction.PASSTHROUGH, 400), redirectHop = true,
        )
        val custom = one(call).getJSONObject("_bugeye")
        assertEquals("passthrough", custom.getJSONObject("mock").getString("action"))
        assertEquals("rule-1", custom.getJSONObject("mock").getString("ruleId"))
        assertEquals(400, custom.getJSONObject("mock").getInt("delayMs"))
        assertTrue(custom.getBoolean("redirectHop"))
        assertFalse(one(exchange(2)).getJSONObject("_bugeye").has("redirectHop"))
    }

    @Test
    fun theStoredStateDecidesWhatTheHarSays() {
        // Headers and status are in, but the state says the body is still being read.
        val streaming = one(exchange(1, responseBody = BodyCapture.Captured("x", 1), state = HttpExchange.State.IN_FLIGHT))
        assertEquals("inFlight", streaming.getJSONObject("_bugeye").getString("state"))
        assertEquals(0, streaming.getInt("time"))
        // A mid-stream failure keeps its status in the exchange but is `failed` here.
        val failed = one(
            exchange(2, error = "IOException: reset", responseBody = BodyCapture.Incomplete("par", 3)),
        )
        assertEquals("failed", failed.getJSONObject("_bugeye").getString("state"))
        assertEquals("IOException: reset", failed.getJSONObject("response").getString("_error"))
    }

    @Test
    fun streamedHarIsByteIdenticalToTheTreeText() {
        for (masked in listOf(true, false)) {
            val exporter = HarExporter(masked, "9.9")
            // Not one call: the JVM test library prints a one-element array on one line, Android's does not.
            for (calls in listOf(ExportFixtures.exchanges(), listOf(exchange(1), exchange(2)), emptyList())) {
                val streamed = java.io.StringWriter().also { exporter.write(calls, it) }.toString()
                assertEquals(exporter.document(calls).toString(2), streamed)
                assertEquals(streamed, exporter.text(calls))
            }
        }
    }

    @Test
    fun cancellingStopsTheStream() {
        var checks = 0
        try {
            HarExporter(true, "9.9").write(ExportFixtures.exchanges(), java.io.StringWriter()) { ++checks > 2 }
            org.junit.Assert.fail("expected a cancellation")
        } catch (_: java.util.concurrent.CancellationException) {
        }
    }

    /**
     * 2,000 calls with 512 KiB response bodies (a gigabyte of text) pass through a test JVM whose
     * heap is 192 MB (see build.gradle.kts). Building the tree first would not fit; writing entry by
     * entry needs about one call plus buffers.
     */
    @Test
    fun aGigabyteOfTrafficStreamsInASmallHeap() {
        val count = 2_000
        val body = "{\"data\":\"" + "x".repeat(512 * 1024 - 20) + "\"}"
        val calls = object : AbstractList<HttpExchange>() {
            override val size get() = count
            // A new call every time, so nothing here keeps a body alive between entries.
            override fun get(index: Int) = exchange(
                index.toLong(), at = ExportFixtures.BASE + (count - index),
                responseBody = BodyCapture.Captured(String(body.toCharArray()), body.length.toLong()),
            )
        }
        var chars = 0L
        val sink = object : java.io.Writer() {
            override fun write(buffer: CharArray, offset: Int, length: Int) { chars += length }
            override fun flush() = Unit
            override fun close() = Unit
        }
        val maxHeap = Runtime.getRuntime().maxMemory()
        HarExporter(masked = false, "9.9").write(calls, sink)
        assertTrue("wrote only $chars chars", chars > count * 512L * 1024)
        assertTrue("heap $maxHeap is not smaller than the output $chars", maxHeap < chars / 4)
    }
}
