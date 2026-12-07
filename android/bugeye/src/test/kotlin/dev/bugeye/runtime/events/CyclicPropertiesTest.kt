package dev.bugeye.runtime.events

import org.junit.Assert.assertTrue
import org.junit.Test

class CyclicPropertiesTest {

    @Test
    fun anIndirectCycleOfMapsEndsInAMarker() {
        val a = HashMap<String, Any?>()
        val b = HashMap<String, Any?>()
        a["b"] = b
        b["list"] = listOf(a)
        val converted = EventValues.properties(mapOf("a" to a))
        assertTrue(converted.getValue("a").toJson().toString().contains("<nested too deep>"))
    }
}
