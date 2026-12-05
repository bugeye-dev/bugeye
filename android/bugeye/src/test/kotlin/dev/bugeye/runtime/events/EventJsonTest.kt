package dev.bugeye.runtime.events

import dev.bugeye.events.EventDelivery
import dev.bugeye.runtime.privacy.Redactor
import java.io.File
import java.math.BigInteger
import java.time.Instant
import java.util.Date
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventJsonTest {

    private fun fixture(name: String): JSONObject {
        val dir = System.getProperty("bugeye.spec.dir") ?: error("bugeye.spec.dir is not set")
        return JSONObject(File(dir, "fixtures/valid/$name.json").readText())
    }

    private fun similar(a: Any?, b: Any?): Boolean = when {
        a is JSONObject && b is JSONObject ->
            a.length() == b.length() && a.keys().asSequence().all { b.has(it) && similar(a.get(it), b.get(it)) }

        a is JSONArray && b is JSONArray ->
            a.length() == b.length() && (0 until a.length()).all { similar(a.get(it), b.get(it)) }

        else -> a.toString() == b.toString()
    }

    private fun JSONObject.keyNames(): Set<String> = keys().asSequence().toSet()

    private fun strings(array: JSONArray) = (0 until array.length()).map { array.getString(it) }

    private fun toKotlin(value: Any?): Any? = when (value) {
        JSONObject.NULL -> null
        is JSONObject -> value.keys().asSequence().associateWith { toKotlin(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { toKotlin(value.get(it)) }
        else -> value
    }

    @Suppress("UNCHECKED_CAST")
    private fun propertiesOf(json: JSONObject) = toKotlin(json) as Map<String, Any?>

    private fun entry(
        id: Long = 60,
        name: String = "purchase",
        declared: Map<String, Any?> = emptyMap(),
        category: String? = null,
        source: String = "app",
        meta: Map<String, Any?> = emptyMap(),
        deliveries: List<EventDelivery> = emptyList(),
    ) = EventEntry.from(
        name,
        declared,
        category,
        source,
        meta,
        deliveries,
    ).copy(id = id, timestampMillis = 1764900000000)

    private fun delivery(json: JSONObject) = EventDelivery(
        destination = json.getString("destination"),
        status = when (json.getString("status")) {
            "sent" -> EventDelivery.Status.SENT
            "sentWithChanges" -> EventDelivery.Status.SENT_WITH_CHANGES
            else -> EventDelivery.Status.NOT_SENT
        },
        sentName = json.optString("sentName").takeIf { json.has("sentName") },
        sentProperties = json.optJSONObject("sentProperties")?.let(::propertiesOf),
        droppedKeys = json.optJSONArray("droppedKeys")?.let(::strings).orEmpty(),
        notes = json.optJSONArray("notes")?.let(::strings).orEmpty(),
    )

    private fun entryOf(json: JSONObject) = EventEntry.from(
        name = json.getString("name"),
        properties = propertiesOf(properties(json)),
        category = json.optString("category").takeIf { json.has("category") },
        source = json.optString("source", "app"),
        meta = json.optJSONObject("meta")?.let(::propertiesOf).orEmpty(),
        deliveries = json.optJSONArray("deliveries")?.let { array ->
            (0 until array.length()).map { delivery(array.getJSONObject(it)) }
        }.orEmpty(),
    ).copy(id = java.lang.Long.parseLong(json.getString("id").take(8), 16), timestampMillis = json.getLong("timestamp"))

    private fun normalised(event: JSONObject): JSONObject = JSONObject(event.toString()).also {
        if (!it.has("source")) it.put("source", "app")
        if (it.optJSONArray("deliveries")?.length() == 0) it.remove("deliveries")
    }

    private fun properties(json: JSONObject) = json.getJSONObject("properties")

    private fun parsedDocument(entries: List<EventEntry>, masked: Boolean) =
        JSONObject(EventJson.document(entries, masked))

    @Test
    fun emptyDocumentEqualsTheFixture() {
        val doc = parsedDocument(emptyList(), masked = true)
        assertTrue(doc.toString(), similar(fixture("events.empty"), doc))
    }

    @Test
    fun idsFollowTheFixtureShape() {
        assertEquals("0000003c-0000-4000-8000-00000000003c", EventJson.id(60))
        assertEquals("0000003d-0000-4000-8000-00000000003d", EventJson.id(61))
        assertEquals("00000041-0000-4000-8000-000000000041", EventJson.id(65))
    }

    @Test
    fun everyEventFixtureRoundTripsExactly() {
        for (name in listOf("event.app-with-deliveries", "event.minimal-sdk", "event.sdk-with-meta")) {
            val want = normalised(fixture(name))
            val got = EventJson.event(entryOf(fixture(name)), masked = false)
            assertTrue("$name: $got", similar(want, got))
        }
    }

    @Test
    fun theEventsDocumentFixtureRoundTripsExactly() {
        val want = fixture("events.two-events")
        val events = want.getJSONArray("events")
        val entries = (0 until events.length()).map { entryOf(events.getJSONObject(it)) }
        val got = parsedDocument(entries, masked = false)
        val wantNormalised = JSONObject(want.toString()).put(
            "events",
            JSONArray().also { array ->
                for (i in 0 until events.length()) array.put(normalised(events.getJSONObject(i)))
            },
        )
        assertTrue(got.toString(), similar(wantNormalised, got))
    }

    @Test
    fun noDeliveriesMeansNoDeliveriesKey() {
        assertFalse(entry(declared = mapOf("a" to "1")).toSpecJson().has("deliveries"))
    }

    @Test
    fun deliveryFieldsAreWrittenAsGiven() {
        val json = entry(
            name = "purchase",
            declared = mapOf("a" to 1, "b" to 2),
            deliveries = listOf(
                EventDelivery("x"),
                EventDelivery(
                    "y",
                    EventDelivery.Status.SENT_WITH_CHANGES,
                    "Purchase",
                    mapOf("a" to 1),
                    listOf("b"),
                    listOf("renamed"),
                ),
                EventDelivery("z", EventDelivery.Status.NOT_SENT, notes = listOf("consent denied")),
            ),
        ).toSpecJson()
        val deliveries = json.getJSONArray("deliveries")
        assertEquals(3, deliveries.length())
        val x = deliveries.getJSONObject(0)
        assertEquals("sent", x.getString("status"))
        assertEquals(setOf("destination", "status"), x.keyNames())
        val y = deliveries.getJSONObject(1)
        assertEquals("sentWithChanges", y.getString("status"))
        assertEquals("Purchase", y.getString("sentName"))
        assertEquals(1, y.getJSONObject("sentProperties").getInt("a"))
        assertEquals(listOf("b"), strings(y.getJSONArray("droppedKeys")))
        assertEquals(listOf("renamed"), strings(y.getJSONArray("notes")))
        val z = deliveries.getJSONObject(2)
        assertEquals("notSent", z.getString("status"))
        assertEquals(listOf("consent denied"), strings(z.getJSONArray("notes")))
    }

    @Test
    fun metaIsWrittenOnlyWhenPresentAndKeepsTypes() {
        assertFalse(entry().toSpecJson().has("meta"))
        val meta = entry(source = "sdk", meta = mapOf("distinctId" to "u-1", "isAutomatic" to false)).toSpecJson()
        assertEquals("sdk", meta.getString("source"))
        assertEquals(false, meta.getJSONObject("meta").get("isAutomatic"))
    }

    @Test
    fun sourceIsAppAndCategoryOnlyWhenPresent() {
        val without = entry().toSpecJson()
        assertEquals("app", without.getString("source"))
        assertFalse(without.has("category"))
        assertEquals("commerce", entry(category = "commerce").toSpecJson().getString("category"))
    }

    @Test
    fun scalarsKeepTheirJsonType() {
        val props = properties(
            entry(
                declared = mapOf(
                    "n" to 1,
                    "d" to 19.99,
                    "b" to true,
                    "z" to null,
                    "s" to "x",
                    "big" to BigInteger("9007199254740993"),
                ),
            ).toSpecJson(),
        )
        assertEquals(1, props.get("n"))
        assertEquals(19.99, props.getDouble("d"), 0.0)
        assertEquals(true, props.get("b"))
        assertTrue(props.isNull("z"))
        assertEquals("x", props.get("s"))
        assertEquals("9007199254740993", props.get("big").toString())
    }

    @Test
    fun aFloatKeepsItsDecimalText() {
        assertEquals(0.1, properties(entry(declared = mapOf("f" to 0.1f)).toSpecJson()).getDouble("f"), 0.0)
    }

    @Test
    fun nonFiniteNumbersBecomeStrings() {
        val props = properties(
            entry(
                declared = mapOf(
                    "a" to Double.NaN,
                    "b" to Double.POSITIVE_INFINITY,
                    "c" to Double.NEGATIVE_INFINITY,
                    "d" to Float.NaN,
                ),
            ).toSpecJson(),
        )
        assertEquals("NaN", props.get("a"))
        assertEquals("Infinity", props.get("b"))
        assertEquals("-Infinity", props.get("c"))
        assertEquals("NaN", props.get("d"))
    }

    @Test
    fun datesAndInstantsAreIsoUtcWithMilliseconds() {
        val props = properties(
            entry(
                declared = mapOf(
                    "date" to Date(1764928800123),
                    "instant" to Instant.ofEpochMilli(1764928800000),
                ),
            ).toSpecJson(),
        )
        assertEquals("2025-12-05T10:00:00.123Z", props.get("date"))
        assertEquals("2025-12-05T10:00:00.000Z", props.get("instant"))
    }

    @Test
    fun collectionsAndArraysNest() {
        val props = properties(
            entry(
                declared = mapOf(
                    "list" to listOf(1, "a", null),
                    "map" to mapOf("k" to arrayOf(true)),
                    "ints" to intArrayOf(1, 2),
                ),
            ).toSpecJson(),
        )
        assertEquals("[1,\"a\",null]", props.getJSONArray("list").toString())
        assertEquals("""{"k":[true]}""", props.getJSONObject("map").toString())
        assertEquals("[1,2]", props.getJSONArray("ints").toString())
    }

    @Test
    fun anyOtherValueIsItsStringDescription() {
        val props = properties(entry(declared = mapOf("thing" to StringBuilder("sb"), "c" to 'c')).toSpecJson())
        assertEquals("sb", props.get("thing"))
        assertEquals("c", props.get("c"))
    }

    @Test
    fun nestingStopsAtFourLevelsAndTheRestIsJsonText() {
        val level4 = mapOf("a" to mapOf("b" to mapOf("c" to mapOf("d" to 1))))
        val kept = properties(entry(declared = mapOf("p" to level4)).toSpecJson())
        assertEquals("""{"a":{"b":{"c":{"d":1}}}}""", kept.getJSONObject("p").toString())

        val level5 = mapOf("a" to mapOf("b" to mapOf("c" to mapOf("d" to mapOf("e" to listOf(1, 2))))))
        val cut = properties(entry(declared = mapOf("p" to level5)).toSpecJson())
        val text = cut.getJSONObject("p").getJSONObject("a").getJSONObject("b").getJSONObject("c").get("d")
        assertEquals("""{"e":[1,2]}""", text)
    }

    @Test
    fun nestedJsonTextKeepsSlashesPlain() {
        val deep = mapOf("a" to mapOf("b" to mapOf("c" to mapOf("d" to mapOf("html" to "</b>")))))
        val kept = properties(entry(declared = mapOf("p" to deep)).toSpecJson())
        val text = kept.getJSONObject("p").getJSONObject("a").getJSONObject("b").getJSONObject("c").getString("d")
        assertEquals("""{"html":"</b>"}""", text)
    }

    @Test
    fun aCyclicStructureDoesNotRecurseForever() {
        val loop = mutableMapOf<String, Any?>()
        loop["self"] = loop
        val props = properties(entry(declared = mapOf("loop" to loop)).toSpecJson())
        assertTrue(props.has("loop"))
    }

    @Test
    fun unicodeSurvivesTheDocumentRoundTrip() {
        val doc = parsedDocument(listOf(entry(declared = mapOf("note" to "Café ☕ • done"))), masked = true)
        assertEquals("Café ☕ • done", properties(doc.getJSONArray("events").getJSONObject(0)).getString("note"))
    }

    private val secrets = mapOf(
        "token" to "abc123",
        "password" to "hunter2",
        "sessionId" to "s-1",
        "plan" to "free",
        "screen" to "home",
    )

    @Test
    fun maskedOutputReplacesSensitiveNamesOnly() {
        val props = properties(entry(declared = secrets).toSpecJson(masked = true))
        for (key in listOf("token", "password", "sessionId")) {
            assertTrue(key, Redactor.isSensitiveName(key))
            assertEquals(key, Redactor.MASK, props.getString(key))
        }
        assertEquals("free", props.getString("plan"))
        assertEquals("home", props.getString("screen"))
    }

    @Test
    fun unmaskedOutputKeepsEverything() {
        val props = properties(entry(declared = secrets).toSpecJson(masked = false))
        secrets.forEach { (k, v) -> assertEquals(k, v, props.getString(k)) }
    }

    @Test
    fun sentPropertiesAndMetaAreMaskedToo() {
        val event = entry(
            declared = secrets,
            meta = mapOf("apiKey" to "k-1", "uuid" to "u-1"),
            deliveries = listOf(
                EventDelivery(
                    "x",
                    EventDelivery.Status.SENT_WITH_CHANGES,
                    sentProperties = mapOf("token" to "abc123", "plan" to "paid"),
                ),
            ),
        )
        val masked = event.toSpecJson(masked = true)
        val sent = masked.getJSONArray("deliveries").getJSONObject(0).getJSONObject("sentProperties")
        assertEquals(Redactor.MASK, sent.getString("token"))
        assertEquals("paid", sent.getString("plan"))
        assertEquals(Redactor.MASK, masked.getJSONObject("meta").getString("apiKey"))
        assertEquals("u-1", masked.getJSONObject("meta").getString("uuid"))
        val raw = event.toSpecJson(masked = false)
        assertEquals(
            "abc123",
            raw.getJSONArray("deliveries").getJSONObject(0).getJSONObject("sentProperties").getString("token"),
        )
    }

    @Test
    fun documentHonoursTheMaskFlag() {
        val entries = listOf(entry(declared = mapOf("token" to "abc123")))
        val masked = properties(parsedDocument(entries, true).getJSONArray("events").getJSONObject(0))
        val raw = properties(parsedDocument(entries, false).getJSONArray("events").getJSONObject(0))
        assertEquals(Redactor.MASK, masked.getString("token"))
        assertEquals("abc123", raw.getString("token"))
    }

    @Test
    fun sensitiveKeysAreMaskedAtAnyDepth() {
        val nested = mapOf(
            "user" to mapOf("name" to "Ann", "credentials" to mapOf("password" to "hunter2")),
            "items" to listOf(mapOf("api_key" to "k-1", "sku" to "s")),
        )
        val props = properties(entry(declared = nested).toSpecJson(masked = true))
        val user = props.getJSONObject("user")
        assertEquals("Ann", user.getString("name"))
        // "credentials" is a sensitive name too, so the whole object goes.
        assertEquals(Redactor.MASK, user.getString("credentials"))
        val item = props.getJSONArray("items").getJSONObject(0)
        assertEquals(Redactor.MASK, item.getString("api_key"))
        assertEquals("s", item.getString("sku"))
    }

    @Test
    fun aContainerUnderASensitiveKeyIsReplacedWhole() {
        val props =
            properties(
                entry(
                    declared = mapOf("token" to mapOf("a" to 1), "authorization" to listOf("x", "y")),
                ).toSpecJson(masked = true),
            )
        assertEquals(Redactor.MASK, props.get("token"))
        assertEquals(Redactor.MASK, props.get("authorization"))
    }

    @Test
    fun aStringHoldingJsonGoesThroughTheBodyRule() {
        val props = properties(
            entry(
                declared = mapOf(
                    "payload" to """{"password":"hunter2","ok":true}""",
                    "list" to listOf("""[{"token":"t"}]"""),
                ),
            ).toSpecJson(masked = true),
        )
        val payload = JSONObject(props.getString("payload"))
        assertEquals(Redactor.MASK, payload.getString("password"))
        assertTrue(payload.getBoolean("ok"))
        val inner = JSONArray(props.getJSONArray("list").getString(0)).getJSONObject(0)
        assertEquals(Redactor.MASK, inner.getString("token"))
    }

    @Test
    fun aDeepCollapsedContainerIsMaskedThroughItsJsonText() {
        val deep = mapOf("a" to mapOf("b" to mapOf("c" to mapOf("d" to mapOf("password" to "hunter2")))))
        val props = properties(entry(declared = mapOf("p" to deep)).toSpecJson(masked = true))
        assertFalse(props.toString().contains("hunter2"))
    }

    @Test
    fun aPlainStringThatIsNotJsonIsLeftAlone() {
        val props = properties(entry(declared = mapOf("note" to "token is {not json")).toSpecJson(masked = true))
        assertEquals("token is {not json", props.getString("note"))
    }

    @Test
    fun searchMatchesStringifiedValuesAndKeys() {
        val event = entry(declared = mapOf("count" to 42, "tags" to listOf("alpha", "beta"), "ok" to true))
        assertTrue(event.matches("42"))
        assertTrue(event.matches("BETA"))
        assertTrue(event.matches("true"))
        assertTrue(event.matches("tags"))
        assertFalse(event.matches("gamma"))
    }
}
