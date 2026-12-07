package dev.bugeye.runtime.json

import org.junit.Assert.assertTrue
import org.junit.Test

/** A coarse guard on the hot paths: a generated 1 MB body, formatted and searched on the JVM. */
class JsonBudgetTest {

    private val body: String = buildString {
        append("{\"items\":[")
        var index = 0
        while (length < ONE_MB) {
            if (index > 0) append(',')
            append("{\"id\":").append(index)
                .append(",\"name\":\"Item ").append(index).append(" \\u00e9\"")
                .append(",\"price\":").append(index % 997).append('.').append(index % 89)
                .append(",\"tags\":[\"a\",\"b\",null,true],\"nested\":{\"deep\":{\"value\":-1.5e3}}}")
            index++
        }
        append("]}")
    }

    private fun millis(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }

    @Test
    fun formatsAndTokenizesOneMegabyteWellInsideTheBudget() {
        repeat(WARM_UPS) { JsonDocument.make(body) }
        val best = List(RUNS) { millis { JsonDocument.make(body) } }.min()
        assertTrue("1 MB formatted in $best ms", best < BUDGET_MS)
        assertTrue(JsonDocument.make(body).isJson)
    }

    @Test
    fun searchesOneMegabyteWellInsideTheBudget() {
        val document = JsonDocument.make(body)
        document.folded
        repeat(WARM_UPS) { JsonSearch.find(document, "Item 4") }
        val best = List(RUNS) { millis { JsonSearch.find(document, "ITEM 4") } }.min()
        assertTrue("1 MB searched in $best ms", best < BUDGET_MS / 3)
    }

    @Test
    fun tokenizesOneMegabyteWhileTypingWellInsideTheBudget() {
        repeat(WARM_UPS) { JsonTokenizer.scan(body) }
        val best = List(RUNS) { millis { JsonTokenizer.scan(body) } }.min()
        assertTrue("1 MB tokenized in $best ms", best < BUDGET_MS)
    }

    private companion object {
        const val ONE_MB = 1_048_576
        const val WARM_UPS = 3
        const val RUNS = 3

        /** Generous: CI machines vary, and the device budget (about 300 ms) is checked by hand. */
        const val BUDGET_MS = 1_500L
    }
}
