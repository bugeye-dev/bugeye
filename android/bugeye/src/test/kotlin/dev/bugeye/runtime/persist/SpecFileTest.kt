package dev.bugeye.runtime.persist

import java.io.File
import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpecFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val format = "bugeye/test"
    private fun file(name: String = "data.json", ops: FileOps = LiveFileOps, clock: () -> Long = { 1234L }) =
        SpecFile(File(folder.root, name), format, ops, clock)

    private fun body(vararg pairs: Pair<String, Any>) = JSONObject().also { o -> pairs.forEach { o.put(it.first, it.second) } }

    private fun write(name: String, text: String) = File(folder.root, name).also { it.writeText(text) }

    @Test
    fun aNewerVersionLoadsNothingAndIsNeverOverwritten() {
        val target = write("data.json", """{"format":"$format","version":2,"items":[1]}""")
        val before = target.readText()
        val spec = file()
        assertEquals(SpecFile.DocumentRead.NewerVersion, spec.readDocument { root, _ -> root })
        assertFalse(spec.writeDocument(body("items" to 0)))
        spec.remove()
        assertEquals(before, target.readText())
        assertTrue(spec.isReadOnly)
    }

    @Test
    fun aWriterThatNeverReadStillRefusesToOverwriteANewerFile() {
        val target = write("data.json", """{"format":"$format","version":9}""")
        val before = target.readText()
        assertFalse(file().writeDocument(body("x" to 1)))
        assertEquals(before, target.readText())
    }

    @Test
    fun aNewerJsonLinesFileIsNotAppendedToOrRewritten() {
        val target = write("data.jsonl", "{\"format\":\"$format\",\"version\":3}\n{\"a\":1}\n")
        val before = target.readText()
        val spec = file("data.jsonl")
        assertEquals(SpecFile.LinesRead.NewerVersion, spec.readLines())
        assertFalse(spec.append("""{"b":2}"""))
        assertFalse(spec.rewrite(emptyList()))
        assertEquals(before, target.readText())
    }

    @Test
    fun anOlderOrCurrentVersionReads() {
        write("data.json", """{"format":"$format","version":1,"n":5}""")
        val read = file().readDocument { root, _ -> root.getInt("n") }
        assertEquals(SpecFile.DocumentRead.Loaded(5), read)
    }

    @Test
    fun anUnparseableDocumentIsRenamedWithATimestampAndTheStoreStartsEmpty() {
        write("data.json", "not json {")
        val spec = file(clock = { 777L })
        assertEquals(SpecFile.DocumentRead.Unreadable, spec.readDocument { root, _ -> root })
        assertFalse(File(folder.root, "data.json").exists())
        assertEquals("not json {", File(folder.root, "data.json.unreadable-777").readText())
        // The next write is free to create the file again.
        assertTrue(spec.writeDocument(body("n" to 1)))
    }

    @Test
    fun theWrongFormatIsUnreadable() {
        write("data.json", """{"format":"bugeye/events","version":1}""")
        assertEquals(SpecFile.DocumentRead.Unreadable, file().readDocument { root, _ -> root })
        assertNotNull(folder.root.list()!!.firstOrNull { it.startsWith("data.json.unreadable-") })
    }

    @Test
    fun aBodyTheParserRejectsMakesTheFileUnreadable() {
        write("data.json", """{"format":"$format","version":1}""")
        assertEquals(SpecFile.DocumentRead.Unreadable, file().readDocument { root, _ -> root.getJSONArray("missing") })
    }

    @Test
    fun aJsonLinesFileWithoutAHeaderIsUnreadable() {
        write("data.jsonl", "{\"id\":1}\n")
        assertEquals(SpecFile.LinesRead.Unreadable, file("data.jsonl").readLines())
        assertFalse(File(folder.root, "data.jsonl").exists())
    }

    @Test
    fun theLinesAfterTheHeaderAreHandedBackRaw() {
        write("data.jsonl", "{\"format\":\"$format\",\"version\":1}\n{\"a\":1}\nnot json\n\n{\"b\":2}\n")
        val read = file("data.jsonl").readLines() as SpecFile.LinesRead.Loaded
        assertEquals(listOf("""{"a":1}""", "not json", """{"b":2}"""), read.lines)
    }

    @Test
    fun appendAfterATornLastLineStartsANewLine() {
        write("data.jsonl", "{\"format\":\"$format\",\"version\":1}\n{\"a\":1}\n{\"b\":")
        val spec = file("data.jsonl")
        assertTrue(spec.append("""{"c":3}"""))
        val lines = (spec.readLines() as SpecFile.LinesRead.Loaded).lines
        assertEquals(listOf("""{"a":1}""", """{"b":""", """{"c":3}"""), lines)
    }

    @Test
    fun theFirstAppendWritesTheHeaderFirst() {
        val spec = file("data.jsonl")
        assertTrue(spec.append("""{"a":1}"""))
        val lines = File(folder.root, "data.jsonl").readText().split('\n')
        val header = JSONObject(lines[0])
        assertEquals(format, header.getString("format"))
        assertEquals(1, header.getInt("version"))
        assertEquals(listOf("""{"a":1}""", ""), lines.drop(1))
    }

    private class RecordingOps : FileOps {
        val steps = mutableListOf<String>()
        override fun writeTemp(data: ByteArray, temp: File) {
            steps += "write ${temp.name}"
            LiveFileOps.writeTemp(data, temp)
        }

        override fun replace(temp: File, target: File) {
            steps += "replace ${temp.name} -> ${target.name}"
            LiveFileOps.replace(temp, target)
        }
    }

    @Test
    fun everyWriteGoesThroughATempFileInTheSameDirectoryAndARename() {
        val ops = RecordingOps()
        val spec = file(ops = ops)
        assertTrue(spec.writeDocument(body("a" to 1)))
        assertTrue(spec.writeDocument(body("a" to 2)))
        val jsonl = file("data.jsonl", ops = ops)
        assertTrue(jsonl.rewrite(listOf("""{"x":1}""")))
        assertEquals(6, ops.steps.size)
        ops.steps.chunked(2).forEach { (write, replace) ->
            val temp = write.removePrefix("write ")
            assertTrue(temp, temp.startsWith(".data.json") && ".tmp-" in temp)
            assertTrue(replace.startsWith("replace $temp -> data.json"))
        }
        // No temp file is left behind.
        assertEquals(setOf("data.json", "data.jsonl"), folder.root.list()!!.toSet())
    }

    @Test
    fun aFailedWriteKeepsTheOldFileAndCleansUp() {
        write("data.json", """{"format":"$format","version":1,"n":1}""")
        val failing = object : FileOps {
            override fun writeTemp(data: ByteArray, temp: File) = LiveFileOps.writeTemp(data, temp)
            override fun replace(temp: File, target: File) = throw IOException("disk full")
        }
        assertFalse(file(ops = failing).writeDocument(body("n" to 2)))
        assertEquals(1, JSONObject(File(folder.root, "data.json").readText()).getInt("n"))
        assertEquals(listOf("data.json"), folder.root.list()!!.toList())
    }

    @Test
    fun aFailedTempWriteIsReportedAndLeavesNothing() {
        val failing = object : FileOps {
            override fun writeTemp(data: ByteArray, temp: File) {
                temp.writeText("partial")
                throw IOException("no space")
            }

            override fun replace(temp: File, target: File) = error("never reached")
        }
        assertFalse(file(ops = failing).writeDocument(body("n" to 2)))
        assertTrue(folder.root.list()!!.isEmpty())
    }

    @Test
    fun theDirectoryIsCreatedOnDemand() {
        val nested = SpecFile(File(folder.root, "a/b/data.json"), format)
        assertTrue(nested.writeDocument(body("n" to 1)))
        assertTrue(File(folder.root, "a/b/data.json").exists())
    }

    @Test
    fun theEnvelopeCarriesFormatAndVersion() {
        val text = SpecFile.encodeDocument(format, body("n" to 1))
        val json = JSONObject(text)
        assertEquals(format, json.getString("format"))
        assertEquals(1, json.getInt("version"))
        assertEquals(1, json.getInt("n"))
    }
}
