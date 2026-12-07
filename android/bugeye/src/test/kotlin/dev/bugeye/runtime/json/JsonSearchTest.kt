package dev.bugeye.runtime.json

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonSearchTest {

    private val document = JsonDocument.make("""{"Id":1,"items":[{"id":"ID-7"},{"name":"Widget"}],"total":12}""")

    @Test
    fun matchesIgnoreCase() {
        val matches = JsonSearch.find(document, "id")
        assertEquals(4, matches.count)
        assertEquals(2, matches.length)
        assertEquals(matches.count, JsonSearch.find(document, "ID").count)
        assertEquals(1, JsonSearch.find(document, "WIDGET").count)
    }

    @Test
    fun aBlankQueryFindsNothing() {
        assertEquals(0, JsonSearch.find(document, "").count)
        assertEquals(0, JsonSearch.find(document, "   ").count)
        assertEquals(0, JsonSearch.find(document, "absent").count)
    }

    @Test
    fun countsStopAtTheCap() {
        val big = JsonDocument.make("[" + List(JsonSearch.MAX_MATCHES + 5) { "1" }.joinToString(",") + "]")
        val matches = JsonSearch.find(big, "1")
        assertEquals(JsonSearch.MAX_MATCHES, matches.count)
        assertTrue(matches.capped)
        assertFalse(JsonSearch.find(document, "id").capped)
    }

    @Test
    fun marksLandOnTheRowsThatHoldThem() {
        val matches = JsonSearch.find(document, "id")
        val rows = (0 until document.rowCount).filter { !JsonSearch.marks(document, it, matches, 0).isEmpty }
        val texts = rows.map { document.text.substring(document.rowStart(it), document.rowEnd(it)) }
        assertEquals(listOf("\"Id\": 1,", "\"id\": \"ID-7\"", "\"name\": \"Widget\""), texts)

        val second = JsonSearch.marks(document, rows[1], matches, current = 2)
        assertEquals(listOf(1, 3, 7, 9), second.ranges.toList())
        assertEquals(1, second.current)
        assertEquals(-1, JsonSearch.marks(document, rows[0], matches, current = 2).current)
    }

    @Test
    fun theCurrentMatchKeepsItsPlaceAsTheQueryGrows() {
        val find = FindState()
        find.publish(JsonSearch.find(document, "i"), "i")
        find.next()
        find.next()
        val before = find.matches.start(find.current)
        find.publish(JsonSearch.find(document, "id"), "id")
        assertTrue(find.matches.start(find.current) >= before)
    }

    @Test
    fun stepsWrapAround() {
        val find = FindState()
        find.publish(JsonSearch.find(document, "id"), "id")
        assertEquals(0, find.current)
        find.previous()
        assertEquals(3, find.current)
        find.next()
        assertEquals(0, find.current)
    }

    @Test
    fun theCounterReadsLikeTheSpecAndHoldsWhileTyping() {
        val find = FindState()
        find.query = "id"
        assertEquals(null, findCounter(find))
        find.publish(JsonSearch.find(document, "id"), "id")
        assertEquals("1 of 4" to false, findCounter(find))
        find.query = "zz"
        assertEquals("1 of 4" to false, findCounter(find))
        find.publish(JsonSearch.find(document, "zz"), "zz")
        assertEquals("No matches" to true, findCounter(find))

        val big = JsonDocument.make("[" + List(JsonSearch.MAX_MATCHES + 1) { "1" }.joinToString(",") + "]")
        find.query = "1"
        find.publish(JsonSearch.find(big, "1"), "1")
        assertEquals("1 of 10,000+" to false, findCounter(find))
    }
}
