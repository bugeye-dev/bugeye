package dev.bugeye.runtime.events

import dev.bugeye.events.EventEntry
import dev.bugeye.runtime.privacy.Redactor
import java.io.File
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

    /** Structural equality on parsed values; raw text differs (escaping, key order). */
    private fun similar(a: Any?, b: Any?): Boolean = when {
        a is JSONObject && b is JSONObject ->
            a.length() == b.length() && a.keys().asSequence().all { b.has(it) && similar(a.get(it), b.get(it)) }
        a is JSONArray && b is JSONArray ->
            a.length() == b.length() && (0 until a.length()).all { similar(a.get(it), b.get(it)) }
        else -> a.toString() == b.toString()
    }

    private fun JSONObject.keyNames(): Set<String> = keys().asSequence().toSet()

    private fun strings(array: JSONArray) = (0 until array.length()).map { array.getString(it) }

    private fun entry(
        id: Long = 60,
        name: String = "purchase",
        sentName: String = name,
        declared: Map<String, String> = emptyMap(),
        sent: Map<String, String> = declared,
        destinations: List<String> = emptyList(),
        category: String? = null,
    ) = EventEntry(
        declaredName = name,
        sentName = sentName,
        declaredProperties = declared,
        sentProperties = sent,
        destinations = destinations,
        category = category,
        id = id,
        timestampMillis = 1764900000000,
    )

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
    fun twoEventsDocumentMatchesTheFixtureWhereTheModelCanExpressIt() {
        // The Android model has string-only properties and always reports source "app", so the
        // fixture's number `n: 1` becomes "1" and a `source` is added. Everything else must match.
        val expected = fixture("events.two-events")
        val doc = parsedDocument(
            listOf(
                entry(id = 60, name = "open", declared = mapOf("n" to "1")),
                entry(id = 61, name = "close").let { it.copy(timestampMillis = 1764900000005) },
            ),
            masked = true,
        )
        assertEquals(expected.getString("format"), doc.getString("format"))
        assertEquals(expected.getInt("version"), doc.getInt("version"))
        val want = expected.getJSONArray("events")
        val got = doc.getJSONArray("events")
        assertEquals(want.length(), got.length())
        for (i in 0 until want.length()) {
            val w = want.getJSONObject(i)
            val g = got.getJSONObject(i)
            assertEquals(w.getString("id"), g.getString("id"))
            assertEquals(w.getLong("timestamp"), g.getLong("timestamp"))
            assertEquals(w.getString("name"), g.getString("name"))
            assertEquals(w.getJSONObject("properties").keyNames(), g.getJSONObject("properties").keyNames())
            assertEquals("app", g.getString("source"))
            assertFalse(g.has("deliveries"))
        }
        assertEquals("1", got.getJSONObject(0).getJSONObject("properties").getString("n"))
    }

    @Test
    fun appEventWithDeliveriesMatchesTheFixtureWhereTheModelCanExpressIt() {
        // analytics-b of the fixture: renamed, one property kept, two dropped.
        val want = fixture("event.app-with-deliveries")
        val event = entry(
            id = 60,
            name = "purchase",
            sentName = "Purchase",
            declared = linkedMapOf("amount" to "19.99", "currency" to "EUR", "items" to "a,b", "gift" to "false", "coupon" to "null", "note" to "Café ☕"),
            // The fixture lists only items and note as dropped, so the others are kept (its
            // sentProperties shows just amount, which the mapper cannot also say).
            sent = mapOf("amount" to "19.99", "currency" to "EUR", "gift" to "false", "coupon" to "null"),
            destinations = listOf("analytics-b"),
            category = "commerce",
        ).toSpecJson(masked = true)

        assertEquals(want.getString("id"), event.getString("id"))
        assertEquals(want.getLong("timestamp"), event.getLong("timestamp"))
        assertEquals(want.getString("name"), event.getString("name"))
        assertEquals(want.getString("source"), event.getString("source"))
        assertEquals(want.getString("category"), event.getString("category"))
        assertEquals(want.getJSONObject("properties").keyNames(), event.getJSONObject("properties").keyNames())
        assertEquals("Café ☕", event.getJSONObject("properties").getString("note"))

        val wantDelivery = want.getJSONArray("deliveries").getJSONObject(1)
        val delivery = event.getJSONArray("deliveries").getJSONObject(0)
        assertEquals(wantDelivery.getString("destination"), delivery.getString("destination"))
        assertEquals(wantDelivery.getString("status"), delivery.getString("status"))
        assertEquals(wantDelivery.getString("sentName"), delivery.getString("sentName"))
        assertEquals("19.99", delivery.getJSONObject("sentProperties").getString("amount"))
        assertEquals(strings(wantDelivery.getJSONArray("droppedKeys")), strings(delivery.getJSONArray("droppedKeys")))
        // The model has no per-delivery notes.
        assertFalse(delivery.has("notes"))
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
        val d = entry(declared = mapOf("a" to "1"), sent = mapOf("a" to "2"), destinations = listOf("x")).toSpecJson()
            .getJSONArray("deliveries").getJSONObject(0)
        assertEquals("sentWithChanges", d.getString("status"))
        assertEquals("2", d.getJSONObject("sentProperties").getString("a"))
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

    @Test
    fun theModelNeverProducesNotSentOrNotes() {
        // Documented limit: Android records only destinations an event went to, so `notSent` and
        // delivery `notes` (in the spec) are not emitted.
        val json = entry(name = "a", sentName = "b", declared = mapOf("k" to "v"), sent = emptyMap(), destinations = listOf("x")).toSpecJson()
        val d = json.getJSONArray("deliveries").getJSONObject(0)
        assertTrue(d.getString("status") in setOf("sent", "sentWithChanges"))
        assertFalse(d.has("notes"))
        assertFalse(json.has("meta"))
    }

    // ---- source and category ----

    @Test
    fun sourceIsAppAndCategoryOnlyWhenPresent() {
        val without = entry().toSpecJson()
        assertEquals("app", without.getString("source"))
        assertFalse(without.has("category"))
        assertEquals("commerce", entry(category = "commerce").toSpecJson().getString("category"))
    }

    // ---- masking ----

    private val secrets = mapOf("token" to "abc123", "password" to "hunter2", "sessionId" to "s-1", "plan" to "free", "screen" to "home")

    @Test
    fun maskedOutputReplacesSensitiveNamesOnly() {
        val props = entry(declared = secrets).toSpecJson(masked = true).getJSONObject("properties")
        for (key in listOf("token", "password", "sessionId")) {
            assertTrue(key, Redactor.isSensitiveName(key))
            assertEquals(key, Redactor.MASK, props.getString(key))
        }
        assertEquals("free", props.getString("plan"))
        assertEquals("home", props.getString("screen"))
    }

    @Test
    fun unmaskedOutputKeepsEverything() {
        val props = entry(declared = secrets).toSpecJson(masked = false).getJSONObject("properties")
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
        val masked = parsedDocument(entries, true).getJSONArray("events").getJSONObject(0).getJSONObject("properties")
        val raw = parsedDocument(entries, false).getJSONArray("events").getJSONObject(0).getJSONObject("properties")
        assertEquals(Redactor.MASK, masked.getString("token"))
        assertEquals("abc123", raw.getString("token"))
    }

    // ---- types and nesting ----

    @Test
    fun propertyValuesAreAlwaysJsonStringsAndNeverNested() {
        // The Android model is Map<String, String>: numbers, booleans and null arrive as text, and
        // a value that looks like JSON stays one string (so there is no nested masking to do).
        val props = EventEntry.plain("e", mapOf("n" to 1, "b" to true, "z" to null, "obj" to """{"token":"t"}""")).toSpecJson(masked = true)
            .getJSONObject("properties")
        assertEquals("1", props.get("n"))
        assertEquals("true", props.get("b"))
        assertEquals("null", props.get("z"))
        assertTrue(props.get("obj") is String)
        assertEquals("""{"token":"t"}""", props.getString("obj"))
    }

    @Test
    fun unicodeSurvivesTheDocumentRoundTrip() {
        val doc = parsedDocument(listOf(entry(declared = mapOf("note" to "Café ☕ • done"))), masked = true)
        assertEquals("Café ☕ • done", doc.getJSONArray("events").getJSONObject(0).getJSONObject("properties").getString("note"))
    }
}
