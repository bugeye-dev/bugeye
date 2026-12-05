package dev.bugeye.runtime.persist

import dev.bugeye.runtime.mocking.MockBook
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Spec "Reader and writer rules" 5 and 6, and the file hygiene sentence. */
class ReaderRulesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val format = "bugeye/test"

    private fun spec(name: String = "data.json", ops: FileOps = LiveFileOps, clock: () -> Long = { 5_000L }) =
        SpecFile(File(folder.root, name), format, ops, clock)

    private fun write(name: String, text: String) = File(folder.root, name).also { it.writeText(text) }
    private val valid = """{"format":"$format","version":1,"n":5}"""

    // ---- Rule 5: content not understood ----

    private val rule = """{"id":"00000001-0000-4000-8000-000000000001","name":"a","match":{"url":{"type":"contains","value":"/a"}},"action":{"type":"passthrough"}}"""

    private fun mocks(vararg rules: String, root: String = "") =
        """{"format":"bugeye/mock-rules","version":1$root,"rules":[${rules.joinToString(",")}]}"""

    @Test
    fun anUnknownKeyAnywhereMakesTheDocumentReadOnlyButIsStillRead() {
        val withKey = rule.replace("\"name\":\"a\"", "\"name\":\"a\",\"description\":\"new\"")
        for (text in listOf(mocks(withKey), mocks(rule, root = ",\"extra\":1"), mocks(rule.replace("\"value\":\"/a\"", "\"value\":\"/a\",\"glob\":true")))) {
            val target = write("mock-rules.json", text)
            val spec = SpecFile(target, "bugeye/mock-rules")
            val read = spec.readDocument { root, notes -> MockBook.parse(root, notes) } as SpecFile.DocumentRead.Loaded
            assertEquals(1, read.value.size)
            assertEquals(ReadOnlyReason.UNKNOWN_CONTENT, spec.readOnlyReason)
            assertFalse(spec.writeDocument(MockBook.documentOf(read.value)))
            assertEquals(text, target.readText())
        }
    }

    @Test
    fun aRuleSkippedForAnUnknownTypeMakesTheDocumentReadOnly() {
        val unknownAction = rule.replace("\"type\":\"passthrough\"", "\"type\":\"record\"")
        val unknownMatch = rule.replace("\"type\":\"contains\"", "\"type\":\"glob\"")
        for (text in listOf(mocks(rule, unknownAction), mocks(unknownMatch, rule))) {
            val target = write("mock-rules.json", text)
            val spec = SpecFile(target, "bugeye/mock-rules")
            val read = spec.readDocument { root, notes -> MockBook.parse(root, notes) } as SpecFile.DocumentRead.Loaded
            assertEquals(1, read.value.size)
            assertEquals(ReadOnlyReason.UNKNOWN_CONTENT, spec.readOnlyReason)
            assertFalse(spec.writeDocument(MockBook.documentOf(read.value)))
            assertEquals(text, target.readText())
        }
    }

    @Test
    fun aCorruptRuleIsSkippedWithoutMakingTheDocumentReadOnly() {
        val noAction = rule.replace(",\"action\":{\"type\":\"passthrough\"}", "")
        val target = write("mock-rules.json", mocks(rule, noAction))
        val spec = SpecFile(target, "bugeye/mock-rules")
        val read = spec.readDocument { root, notes -> MockBook.parse(root, notes) } as SpecFile.DocumentRead.Loaded
        assertEquals(1, read.value.size)
        assertNull(spec.readOnlyReason)
        assertTrue(spec.writeDocument(MockBook.documentOf(read.value)))
    }
}
