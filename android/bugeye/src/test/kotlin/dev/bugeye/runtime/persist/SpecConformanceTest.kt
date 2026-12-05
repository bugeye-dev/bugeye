package dev.bugeye.runtime.persist

import dev.bugeye.runtime.crashes.CrashRecord
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.mocking.MockMatchType
import dev.bugeye.runtime.startup.LaunchStats
import dev.bugeye.runtime.webview.WebTrail
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Every fixture in `spec/fixtures` that belongs to a persisted type goes through the Android reader
 * and writer. Valid files must survive read and write; invalid ones must be rejected whole or have
 * their bad record skipped.
 */
class SpecConformanceTest {

    @get:Rule
    val folder = TemporaryFolder()

    private class DocumentCase(
        val prefix: String,
        val format: String,
        /** Reads the document and returns the body to write back, with the number of records read. */
        val roundTrip: (JSONObject) -> Pair<JSONObject, Int>,
    )

    private val cases = listOf(
        DocumentCase("mock-rules.", MockBook.FORMAT) { root -> MockBook.parse(root).let { MockBook.documentOf(it) to it.size } },
        DocumentCase("web-trail.", WebTrail.FORMAT) { root -> WebTrail.parse(root).let { WebTrail.documentOf(it) to it.size } },
        DocumentCase("launch-stats.", LaunchStats.FORMAT) { root -> LaunchStats.parse(root).let { LaunchStats.documentOf(it) to it.size } },
        DocumentCase("flags.", FlagBoard.FORMAT) { root -> FlagBoard.parse(root).let { FlagBoard.documentOf(it) to it.size } },
    )

    /** The number of records read, or null when the reader rejected the whole file. */
    private fun roundTrip(case: DocumentCase, source: File, target: File): Int? {
        val read = SpecFile(source, case.format).readDocument { root, _ -> case.roundTrip(root) }
        val (body, count) = (read as? SpecFile.DocumentRead.Loaded)?.value ?: return null
        assertTrue(SpecFile(target, case.format).writeDocument(body))
        return count
    }

    @Test
    fun validDocumentFixturesRoundTrip() {
        for (case in cases) {
            for (fixture in fixtures("valid", case.prefix)) {
                val directory = folder.newFolder()
                val target = File(directory, "out.json")
                val kept = roundTrip(case, copyInto(fixture, directory), target)
                assertTrue("${fixture.name} was rejected", kept != null)
                assertSameJson(JSONObject(fixture.readText()), JSONObject(target.readText()), fixture.name)
            }
        }
    }

    @Test
    fun invalidDocumentFixturesAreRejectedOrSkipped() {
        for (case in cases) {
            for (fixture in fixtures("invalid", case.prefix)) {
                val directory = folder.newFolder()
                val kept = roundTrip(case, copyInto(fixture, directory), File(directory, "out.json"))
                assertTrue("${fixture.name} was accepted with $kept records", kept == null || kept == 0)
            }
        }
    }

    @Test
    fun theNonBooleanFlagOverrideFixtureIsSkippedNotRejected() {
        val case = cases.single { it.prefix == "flags." }
        val fixture = fixtures("invalid", "flags.non-bool-override").single()
        val directory = folder.newFolder()
        // Reader rule 3: the file still loads, with the bad record counted out.
        assertEquals(0, roundTrip(case, copyInto(fixture, directory), File(directory, "out.json")))
        assertEquals(0, JSONObject(File(directory, "out.json").readText()).getJSONObject("overrides").length())
    }

    private fun readCrashes(file: File): List<CrashRecord>? {
        val read = SpecFile(file, "bugeye/crash-log").readLines() as? SpecFile.LinesRead.Loaded ?: return null
        return read.lines.mapNotNull { runCatching { CrashRecord.fromJson(JSONObject(it)) }.getOrNull() }
    }

    @Test
    fun validCrashFixturesRoundTrip() {
        for (fixture in fixtures("valid", "crash-log.")) {
            val directory = folder.newFolder()
            val records = readCrashes(copyInto(fixture, directory))
            assertTrue("${fixture.name} was rejected", records != null)
            val target = File(directory, "out.jsonl")
            assertTrue(SpecFile(target, "bugeye/crash-log").rewrite(records!!.map { it.toJson().toString() }))
            fun objects(file: File) = file.readLines().filter { it.isNotBlank() }.map { JSONObject(it) }
            assertEquals(objects(fixture).size, objects(target).size)
            objects(fixture).zip(objects(target)).forEach { (a, b) -> assertSameJson(a, b, fixture.name) }
        }
    }

    @Test
    fun invalidCrashFixturesAreRejectedOrSkipped() {
        for (fixture in fixtures("invalid", "crash-log.")) {
            val kept = readCrashes(copyInto(fixture, folder.newFolder()))
            assertTrue("${fixture.name} was accepted", kept == null || kept.isEmpty())
        }
    }

    @Test
    fun caseAndPrecisionSurviveAFixtureRoundTrip() {
        val fixture = fixtures("valid", "mock-rules.respond-and-regex").single()
        val read = SpecFile(copyInto(fixture, folder.newFolder()), MockBook.FORMAT).readDocument { root, notes -> MockBook.parse(root, notes) }
        val rules = (read as SpecFile.DocumentRead.Loaded).value
        assertEquals(2, rules.size)
        assertEquals(MockMatchType.REGEX, rules[1].match.url.type)
        assertTrue(rules[1].match.url.caseSensitive)
        assertEquals(false, rules[1].enabled)
        assertEquals(300L, rules[0].delayMs)
        assertEquals("00000028-0000-4000-8000-000000000028", rules[0].id)
    }

    @Test
    fun theLaunchFixtureMapsToTheScreensMetrics() {
        val fixture = fixtures("valid", "launch-stats.all-metrics").single()
        val read = SpecFile(copyInto(fixture, folder.newFolder()), LaunchStats.FORMAT).readDocument { root, notes -> LaunchStats.parse(root, notes) }
        val view = LaunchStats.viewOf((read as SpecFile.DocumentRead.Loaded).value)
        assertEquals(dev.bugeye.startup.LaunchMetric.entries.toSet(), view.filterValues { it.size == 1 }.keys)
    }
}
