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

    private class FailingRead(private val error: () -> Exception) : FileOps by LiveFileOps {
        override fun read(file: File): ByteArray = throw error()
    }

    private fun spec(name: String = "data.json", ops: FileOps = LiveFileOps, clock: () -> Long = { 5_000L }) =
        SpecFile(File(folder.root, name), format, ops, clock)

    private fun write(name: String, text: String) = File(folder.root, name).also { it.writeText(text) }
    private val valid = """{"format":"$format","version":1,"n":5}"""

    // ---- Rule 6: read errors ----

    @Test
    fun anIoErrorMakesTheStoreReadOnlyAndTheFileIsNeverReplaced() {
        val target = write("data.json", valid)
        val spec = spec(ops = FailingRead { IOException("EIO") })
        assertEquals(SpecFile.DocumentRead.ReadError, spec.readDocument { root, _ -> root })
        assertEquals(ReadOnlyReason.READ_ERROR, spec.readOnlyReason)
        assertFalse(spec.writeDocument(org.json.JSONObject().put("n", 0)))
        spec.remove()
        assertEquals(valid, target.readText())
    }

    @Test
    fun aJsonLinesFileThatCannotBeReadIsNotAppendedToOrRewritten() {
        val text = "{\"format\":\"$format\",\"version\":1}\n{\"a\":1}\n"
        val target = write("data.jsonl", text)
        val spec = spec("data.jsonl", FailingRead { IOException("EIO") })
        assertEquals(SpecFile.LinesRead.ReadError, spec.readLines())
        assertFalse(spec.append("""{"b":2}"""))
        assertFalse(spec.rewrite(emptyList()))
        assertEquals(text, target.readText())
    }

    @Test
    fun permissionDeniedReportedAsFileNotFoundIsAReadErrorNotMissing() {
        val target = write("data.json", valid)
        // Java reports EACCES as a FileNotFoundException; the file is there, so it is not "missing".
        val spec = spec(ops = FailingRead { FileNotFoundException("data.json (Permission denied)") })
        assertEquals(SpecFile.DocumentRead.ReadError, spec.readDocument { root, _ -> root })
        assertEquals(ReadOnlyReason.READ_ERROR, spec.readOnlyReason)
        assertEquals(valid, target.readText())
    }

    @Test
    fun aFileThatDoesNotExistIsMissingAndWritable() {
        val spec = spec(ops = FailingRead { FileNotFoundException("data.json (No such file or directory)") })
        assertEquals(SpecFile.DocumentRead.Missing, spec.readDocument { root, _ -> root })
        assertNull(spec.readOnlyReason)
        // Reading is hooked to fail, but writing is not.
        assertTrue(spec.writeDocument(org.json.JSONObject().put("n", 1)))
    }

    @Test
    fun aDirectoryInThePlaceOfTheFileIsAReadError() {
        File(folder.root, "data.json").mkdirs()
        val spec = spec()
        assertEquals(SpecFile.DocumentRead.ReadError, spec.readDocument { root, _ -> root })
        assertEquals(ReadOnlyReason.READ_ERROR, spec.readOnlyReason)
    }

    @Test
    fun aWriterThatNeverReadStillRefusesWhenTheFileCannotBeRead() {
        val target = write("data.json", valid)
        val spec = spec(ops = FailingRead { IOException("EIO") })
        assertFalse(spec.writeDocument(org.json.JSONObject().put("n", 0)))
        assertEquals(valid, target.readText())
    }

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

    // ---- Hygiene ----

    @Test
    fun leftoverTempFilesOlderThanADayGoAndNewerOnesStay() {
        write("data.json", valid)
        val day = 24L * 60 * 60 * 1000
        val old = write(".data.json.tmp-old", "x").also { it.setLastModified(5_000L + day * 2) }
        // The clock below says "now" is 5_000 + 3 days, so `old` is a day and more behind it.
        val fresh = write(".data.json.tmp-fresh", "x").also { it.setLastModified(5_000L + day * 3 - 1_000) }
        val other = write(".other.json.tmp-old", "x").also { it.setLastModified(0L) }
        val spec = spec(clock = { 5_000L + day * 3 + 5_000 })
        spec.readDocument { root, _ -> root }
        assertFalse(old.exists())
        assertTrue(fresh.exists())
        assertTrue("another store's temp file is not ours to delete", other.exists())
    }

    @Test
    fun onlyTheNewestThreeUnreadableFilesAreKept() {
        write("data.json", "not json at all")
        (1L..5L).forEach { write("data.json.unreadable-${it * 100}", "old $it") }
        // Reading the broken file sets it aside as .unreadable-<clock>, the newest of all.
        spec(clock = { 9_000L }).readDocument { root, _ -> root }
        val left = folder.root.list().orEmpty().filter { it.startsWith("data.json.unreadable-") }.sorted()
        assertEquals(listOf("data.json.unreadable-400", "data.json.unreadable-500", "data.json.unreadable-9000"), left)
    }
}
