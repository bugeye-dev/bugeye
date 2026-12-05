package dev.bugeye.runtime.events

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
        sentName: String = name,
        declared: Map<String, Any?> = emptyMap(),
        sent: Map<String, Any?> = declared,
        destinations: List<String> = emptyList(),
        category: String? = null,
    ) = EventEntry(
        declaredName = name,
        sentName = sentName,
        declaredProperties = EventValues.properties(declared),
        sentProperties = EventValues.properties(sent),
        destinations = destinations,
        category = category,
        id = id,
        timestampMillis = 1764900000000,
    )

    private fun properties(json: JSONObject) = json.getJSONObject("properties")

    private fun parsedDocument(entries: List<EventEntry>, masked: Boolean) = JSONObject(EventJson.document(entries, masked))

    // ---- spec fixtures ----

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
    fun twoEventsFixtureRoundTripsExceptForTheImpliedSource() {
        val expected = fixture("events.two-events")
        val events = expected.getJSONArray("events")
        val entries = (0 until events.length()).map { index ->
            val event = events.getJSONObject(index)
            entry(
                id = index + 60L,
                name = event.getString("name"),
                declared = propertiesOf(properties(event)),
            ).copy(timestampMillis = event.getLong("timestamp"))
        }
        val doc = parsedDocument(entries, masked = true)
        val got = doc.getJSONArray("events")
        for (i in 0 until got.length()) {
            // An absent source means "app"; the writer states it.
            assertEquals("app", got.getJSONObject(i).remove("source"))
        }
        assertTrue(doc.toString(), similar(expected, doc))
    }

    @Test
    fun appEventFixtureDeliveryToTheRenamingDestinationRoundTrips() {
        val want = fixture("event.app-with-deliveries")
        val renamed = want.getJSONArray("deliveries").getJSONObject(1)
        val sent = propertiesOf(renamed.getJSONObject("sentProperties"))
        val event = entry(
            name = want.getString("name"),
            sentName = renamed.getString("sentName"),
            declared = propertiesOf(properties(want)),
            sent = sent,
            destinations = listOf(renamed.getString("destination")),
            category = want.getString("category"),
        ).toSpecJson(masked = true)

        assertTrue(event.toString(), similar(properties(want), properties(event)))
        assertEquals(want.getString("source"), event.getString("source"))
        assertEquals(want.getString("category"), event.getString("category"))
        val delivery = event.getJSONArray("deliveries").getJSONObject(0)
        assertEquals(renamed.getString("status"), delivery.getString("status"))
        assertEquals(renamed.getString("sentName"), delivery.getString("sentName"))
        assertTrue(similar(renamed.getJSONObject("sentProperties"), delivery.getJSONObject("sentProperties")))
        assertEquals(strings(renamed.getJSONArray("droppedKeys")).toSet(), strings(delivery.getJSONArray("droppedKeys")).toSet())
    }

    // ---- deliveries ----

    @Test
    fun noDestinationsMeansNoDeliveriesKey() {
        assertFalse(entry(declared = mapOf("a" to "1")).toSpecJson().has("deliveries"))
        assertFalse(entry(destinations = listOf("", "")).toSpecJson().has("deliveries"))
    }

    @Test
    fun unchangedEventIsSentToEveryDestination() {
        val json = entry(declared = mapOf("a" to "1"), destinations = listOf("x", "y")).toSpecJson()
        val deliveries = json.getJSONArray("deliveries")
        assertEquals(2, deliveries.length())
        for (i in 0 until 2) {
            val d = deliveries.getJSONObject(i)
            assertEquals("sent", d.getString("status"))
            assertFalse(d.has("sentName"))
            assertFalse(d.has("sentProperties"))
            assertFalse(d.has("droppedKeys"))
        }
        assertEquals("x", deliveries.getJSONObject(0).getString("destination"))
        assertEquals("y", deliveries.getJSONObject(1).getString("destination"))
    }

    @Test
    fun renameAloneIsSentWithChanges() {
        val d = entry(name = "a", sentName = "b", destinations = listOf("x")).toSpecJson()
            .getJSONArray("deliveries").getJSONObject(0)
        assertEquals("sentWithChanges", d.getString("status"))
        assertEquals("b", d.getString("sentName"))
        assertFalse(d.has("sentProperties"))
        assertFalse(d.has("droppedKeys"))
    }

    @Test
    fun changedValueIsSentWithChangesAndListsSentProperties() {
        val d = entry(declared = mapOf("a" to 1), sent = mapOf("a" to 2), destinations = listOf("x")).toSpecJson()
            .getJSONArray("deliveries").getJSONObject(0)
        assertEquals("sentWithChanges", d.getString("status"))
        assertEquals(2, d.getJSONObject("sentProperties").getInt("a"))
        assertFalse(d.has("droppedKeys"))
        assertFalse(d.has("sentName"))
    }

    @Test
    fun droppedKeysAreListed() {
        val d = entry(declared = mapOf("a" to "1", "b" to "2"), sent = mapOf("a" to "1"), destinations = listOf("x")).toSpecJson()
            .getJSONArray("deliveries").getJSONObject(0)
        assertEquals("sentWithChanges", d.getString("status"))
        assertEquals(listOf("b"), strings(d.getJSONArray("droppedKeys")))
        assertEquals(setOf("a"), d.getJSONObject("sentProperties").keyNames())
    }

    // ---- source and category ----

    @Test
    fun sourceIsAppAndCategoryOnlyWhenPresent() {
        val without = entry().toSpecJson()
        assertEquals("app", without.getString("source"))
        assertFalse(without.has("category"))
        assertEquals("commerce", entry(category = "commerce").toSpecJson().getString("category"))
    }

    // ---- types and nesting ----

    @Test
    fun scalarsKeepTheirJsonType() {
        val props = properties(entry(declared = mapOf("n" to 1, "d" to 19.99, "b" to true, "z" to null, "s" to "x", "big" to BigInteger("9007199254740993"))).toSpecJson())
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
        val props = properties(entry(declared = mapOf("a" to Double.NaN, "b" to Double.POSITIVE_INFINITY, "c" to Double.NEGATIVE_INFINITY, "d" to Float.NaN)).toSpecJson())
        assertEquals("NaN", props.get("a"))
        assertEquals("Infinity", props.get("b"))
        assertEquals("-Infinity", props.get("c"))
        assertEquals("NaN", props.get("d"))
    }

    @Test
    fun datesAndInstantsAreIsoUtcWithMilliseconds() {
        val props = properties(entry(declared = mapOf("date" to Date(1764928800123), "instant" to Instant.ofEpochMilli(1764928800000))).toSpecJson())
        assertEquals("2025-12-05T10:00:00.123Z", props.get("date"))
        assertEquals("2025-12-05T10:00:00.000Z", props.get("instant"))
    }

    @Test
    fun collectionsAndArraysNest() {
        val props = properties(entry(declared = mapOf("list" to listOf(1, "a", null), "map" to mapOf("k" to arrayOf(true)), "ints" to intArrayOf(1, 2))).toSpecJson())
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
        // Level 1 is the property value itself.
        val level4 = mapOf("a" to mapOf("b" to mapOf("c" to mapOf("d" to 1))))
        val kept = properties(entry(declared = mapOf("p" to level4)).toSpecJson())
        assertEquals("""{"a":{"b":{"c":{"d":1}}}}""", kept.getJSONObject("p").toString())

        val level5 = mapOf("a" to mapOf("b" to mapOf("c" to mapOf("d" to mapOf("e" to listOf(1, 2))))))
        val cut = properties(entry(declared = mapOf("p" to level5)).toSpecJson())
        val text = cut.getJSONObject("p").getJSONObject("a").getJSONObject("b").getJSONObject("c").get("d")
        assertEquals("""{"e":[1,2]}""", text)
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

    // ---- masking ----

    private val secrets = mapOf("token" to "abc123", "password" to "hunter2", "sessionId" to "s-1", "plan" to "free", "screen" to "home")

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
    fun sentPropertiesAreMaskedToo() {
        val event = entry(declared = secrets, sent = mapOf("token" to "abc123", "plan" to "paid"), destinations = listOf("x"))
        val masked = event.toSpecJson(masked = true).getJSONArray("deliveries").getJSONObject(0)
        assertEquals(Redactor.MASK, masked.getJSONObject("sentProperties").getString("token"))
        assertEquals("paid", masked.getJSONObject("sentProperties").getString("plan"))
        val raw = event.toSpecJson(masked = false).getJSONArray("deliveries").getJSONObject(0)
        assertEquals("abc123", raw.getJSONObject("sentProperties").getString("token"))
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
        val nested = mapOf("user" to mapOf("name" to "Ann", "credentials" to mapOf("password" to "hunter2")), "items" to listOf(mapOf("api_key" to "k-1", "sku" to "s")))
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
        val props = properties(entry(declared = mapOf("token" to mapOf("a" to 1), "authorization" to listOf("x", "y"))).toSpecJson(masked = true))
        assertEquals(Redactor.MASK, props.get("token"))
        assertEquals(Redactor.MASK, props.get("authorization"))
    }

    @Test
    fun aStringHoldingJsonGoesThroughTheBodyRule() {
        val props = properties(entry(declared = mapOf("payload" to """{"password":"hunter2","ok":true}""", "list" to listOf("""[{"token":"t"}]"""))).toSpecJson(masked = true))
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

    // ---- search ----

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
