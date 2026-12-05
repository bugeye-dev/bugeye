package dev.bugeye.runtime.persist

import dev.bugeye.flags.Flag
import dev.bugeye.mocking.FailKind
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.mocking.MockHeader
import dev.bugeye.runtime.mocking.MockMatchType
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.startup.LaunchStats
import dev.bugeye.runtime.webview.StorageOp
import dev.bugeye.runtime.webview.WebPhase
import dev.bugeye.runtime.webview.WebTrail
import dev.bugeye.startup.LaunchMetric
import java.io.File
import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** `spec/MIGRATION.md`: each legacy shape converts once, atomically, and the old store goes. */
class MigrationTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val bugeyeDir get() = File(folder.root, "no-backup/bugeye")
    private val legacyDir get() = File(folder.root, "files").also { it.mkdirs() }
    private val dir get() = StorageDir { bugeyeDir }

    private class FakePrefs(initial: Map<String, Any> = emptyMap()) : LegacyPrefs {
        val values = initial.toMutableMap()
        var cleared = false
        override fun string(key: String) = values[key] as? String

        @Suppress("UNCHECKED_CAST")
        override fun stringSet(key: String) = values[key] as? Set<String>

        override fun clear() {
            values.clear()
            cleared = true
        }
    }

    /** Fails the atomic replace, as a full disk would. */
    private object FailingOps : FileOps {
        override fun writeTemp(data: ByteArray, temp: File) = LiveFileOps.writeTemp(data, temp)
        override fun replace(temp: File, target: File) = throw IOException("disk full")
    }

    private fun specFile(name: String, format: String, ops: FileOps = LiveFileOps) = SpecFile(File(bugeyeDir, name), format, ops)

    // ---- Crash log ----

    private val legacyCrashes = listOf(
        """{"id":1,"timestampMillis":100,"kind":"UNCAUGHT","type":"IllegalStateException","message":"boom","stackTrace":"at A","threadName":"main","outcome":"SUPPRESSED"}""",
        """{"id":1,"timestampMillis":200,"kind":"HANDLED","type":"IOException","message":null,"stackTrace":null,"threadName":"io","outcome":"REPORTED"}""",
        "this line is torn",
        """{"id":2,"timestampMillis":300,"kind":"BREADCRUMB","type":"Breadcrumb","message":"tapped","stackTrace":null,"threadName":"main","outcome":"NONE"}""",
        """{"id":3,"timestampMillis":400,"kind":"MYSTERY","type":"X","outcome":"FATAL"}""",
    ).joinToString("\n") + "\n"

    @Test
    fun crashLogMigratesWithHeaderOldestFirstAndMappedKinds() {
        val legacy = File(legacyDir, "bugeye_crashes.jsonl").apply { writeText(legacyCrashes) }
        val log = CrashLog(dir, legacyFile = { legacy })
        settle()

        assertFalse(legacy.exists())
        val lines = File(bugeyeDir, "crashes.jsonl").readLines()
        assertEquals("bugeye/crash-log", JSONObject(lines[0]).getString("format"))
        val records = lines.drop(1).map { JSONObject(it) }
        assertEquals(listOf("uncaught", "handledError", "breadcrumb", "handledError"), records.map { it.getString("kind") })
        assertEquals(listOf(100L, 200L, 300L, 400L), records.map { it.getLong("timestamp") })
        // The old outcome SUPPRESSED survives as a detail; the others are derived from the kind.
        assertEquals("suppressed", records[0].getJSONObject("details").getString("outcome"))
        assertFalse(records[1].has("details"))
        assertEquals("main", records[0].getString("thread"))
        // Old ids were per-process counters: every record gets its own UUID.
        assertEquals(4, records.map { it.getString("id") }.toSet().size)
        assertTrue(records.all { it.getString("id").length == 36 })
        // Newest first in memory.
        assertEquals(listOf(CrashKind.HANDLED_ERROR, CrashKind.BREADCRUMB, CrashKind.HANDLED_ERROR, CrashKind.UNCAUGHT), log.records.value.map { it.kind })
        assertTrue(log.records.value.last().isSuppressed)
    }

    @Test
    fun crashMigrationIsIdempotent() {
        val legacy = File(legacyDir, "bugeye_crashes.jsonl").apply { writeText(legacyCrashes) }
        CrashLog(dir, legacyFile = { legacy })
        settle()
        val first = File(bugeyeDir, "crashes.jsonl").readText()

        // A second start finds no legacy file; and even one that reappears is not converted again.
        legacy.writeText(legacyCrashes)
        val again = CrashLog(dir, legacyFile = { legacy })
        settle()
        assertEquals(first, File(bugeyeDir, "crashes.jsonl").readText())
        assertEquals(4, again.records.value.size)
    }

    @Test
    fun anUnconvertibleCrashFileStaysInPlace() {
        val legacy = File(legacyDir, "bugeye_crashes.jsonl").apply { writeText("garbage\nmore garbage\n") }
        val log = CrashLog(dir, legacyFile = { legacy })
        settle()
        assertTrue(legacy.exists())
        assertTrue(log.records.value.isEmpty())
    }

    @Test
    fun aLegacyCrashFileLeftBesideTheNewFileMovesOutOfBackupScopeUndeleted() {
        val legacy = File(legacyDir, "bugeye_crashes.jsonl").apply { writeText("garbage\n") }
        // First start: unconvertible, so it stays. The store then writes its own file.
        val log = CrashLog(dir, legacyFile = { legacy })
        settle()
        assertTrue(legacy.exists())
        log.record(dev.bugeye.runtime.crashes.CrashRecord(CrashKind.HANDLED_ERROR, "T", "m", null, "main"))
        settle()
        assertTrue(File(bugeyeDir, "crashes.jsonl").exists())

        // Next start: the file is not converted, deleted or read again. It is moved, content intact.
        CrashLog(dir, legacyFile = { legacy })
        settle()
        assertFalse(legacy.exists())
        assertEquals("garbage\n", File(bugeyeDir, "legacy-bugeye_crashes.jsonl").readText())
    }

    @Test
    fun aLegacyCrashFileThatReappearsIsMovedNotConvertedAgain() {
        val legacy = File(legacyDir, "bugeye_crashes.jsonl").apply { writeText(legacyCrashes) }
        CrashLog(dir, legacyFile = { legacy })
        settle()
        legacy.writeText(legacyCrashes)
        CrashLog(dir, legacyFile = { legacy })
        settle()
        assertFalse(legacy.exists())
        assertEquals(legacyCrashes, File(bugeyeDir, "legacy-bugeye_crashes.jsonl").readText())
        // A third one does not overwrite the second.
        legacy.writeText("again\n")
        CrashLog(dir, legacyFile = { legacy })
        settle()
        assertEquals(legacyCrashes, File(bugeyeDir, "legacy-bugeye_crashes.jsonl").readText())
        assertEquals("again\n", File(bugeyeDir, "legacy-bugeye_crashes.jsonl.1").readText())
    }

    @Test
    fun aFailedWriteLeavesTheLegacyCrashFile() {
        val legacy = File(legacyDir, "bugeye_crashes.jsonl").apply { writeText(legacyCrashes) }
        CrashLog(dir, legacyFile = { legacy }, newFile = { SpecFile(it, CrashLog.FORMAT, FailingOps) })
        settle()
        assertTrue(legacy.exists())
        assertEquals(legacyCrashes, legacy.readText())
        assertFalse(File(bugeyeDir, "crashes.jsonl").exists())
        assertEquals(listOf("bugeye"), File(folder.root, "no-backup").list()!!.toList())
        assertTrue(bugeyeDir.list()!!.none { it.contains(".tmp-") })
    }

    // ---- Mock rules ----

    private val legacyRules = """[
        {"id":"rule_1700000000000","label":"Config 500","enabled":true,"method":"get","matchType":"CONTAINS","pattern":"/config","responseCode":500,"responseBody":"{\"e\":1}","contentType":"application/problem+json","delayMillis":250,"failWithError":null},
        {"id":"0000002a-0000-4000-8000-00000000002A","label":"Offline","enabled":false,"method":null,"matchType":"REGEX","pattern":"/feed/\\d+","responseCode":200,"responseBody":"","contentType":"application/json","delayMillis":0,"failWithError":"Timeout"},
        {"id":"rule_3","label":"Boom","enabled":true,"method":null,"matchType":"CONTAINS","pattern":"/boom","responseCode":200,"responseBody":"","contentType":"application/json","delayMillis":0,"failWithError":"Simulated outage"}
    ]"""

    @Test
    fun mockRulesMigrateFromSharedPreferencesToTheSpecShape() {
        val prefs = FakePrefs(mapOf("rules" to legacyRules))
        val book = MockBook(dir, legacyPrefs = { prefs })
        settle()

        assertTrue(prefs.cleared)
        val rules = book.rules.value
        assertEquals(3, rules.size)

        val respond = rules[0]
        assertEquals("Config 500", respond.name)
        assertEquals("GET", respond.match.method)
        assertEquals(MockMatchType.CONTAINS, respond.match.url.type)
        assertEquals(250L, respond.delayMs)
        assertEquals(36, respond.id.length)
        // The old contentType field becomes an explicit header.
        assertEquals(
            MockRule.Action.Respond(500, listOf(MockHeader("Content-Type", "application/problem+json")), "{\"e\":1}"),
            respond.action,
        )

        val timeout = rules[1]
        assertEquals("0000002a-0000-4000-8000-00000000002a", timeout.id)
        assertFalse(timeout.enabled)
        assertEquals(MockMatchType.REGEX, timeout.match.url.type)
        assertEquals(MockRule.Action.Fail(FailKind.TIMEOUT), timeout.action)

        assertEquals(MockRule.Action.Fail(FailKind.CUSTOM, "Simulated outage"), rules[2].action)

        // On disk it is spec JSON, and a relaunch reads the same rules with the same ids.
        assertEquals("bugeye/mock-rules", JSONObject(File(bugeyeDir, "mock-rules.json").readText()).getString("format"))
        val relaunched = MockBook(dir, legacyPrefs = { FakePrefs() })
        settle()
        assertEquals(rules.map { it.id }, relaunched.rules.value.map { it.id })
    }

    @Test
    fun mockMigrationIsIdempotent() {
        val prefs = FakePrefs(mapOf("rules" to legacyRules))
        MockBook(dir, legacyPrefs = { prefs })
        settle()
        val first = File(bugeyeDir, "mock-rules.json").readText()
        // The preferences come back (a restored backup, say): the new file wins and is untouched.
        val restored = FakePrefs(mapOf("rules" to """[{"id":"x","label":"other","pattern":"/other"}]"""))
        val book = MockBook(dir, legacyPrefs = { restored })
        settle()
        assertEquals(first, File(bugeyeDir, "mock-rules.json").readText())
        assertEquals(3, book.rules.value.size)
        // Not converted, not lost either: kept beside the new files, and gone from the backed-up preferences.
        assertTrue(restored.cleared)
        assertEquals("""[{"id":"x","label":"other","pattern":"/other"}]""", File(bugeyeDir, "mock-rules.unconverted.json").readText())
    }

    private val goodRule = """{"id":"rule_9","label":"ok","pattern":"/ok","responseCode":200,"responseBody":"","contentType":"application/json"}"""

    @Test
    fun rulesThatCouldNotBeConvertedAreKeptInAFileBeforeThePreferencesAreCleared() {
        val prefs = FakePrefs(mapOf("rules" to "[$goodRule, 42, \"odd\"]"))
        val book = MockBook(dir, legacyPrefs = { prefs })
        settle()
        assertEquals(1, book.rules.value.size)
        assertTrue(prefs.cleared)
        assertEquals("""[42,"odd"]""", File(bugeyeDir, "mock-rules.unconverted.json").readText())
    }

    @Test
    fun cleanlyConvertedRulesLeaveNoUnconvertedFile() {
        val prefs = FakePrefs(mapOf("rules" to "[$goodRule]"))
        MockBook(dir, legacyPrefs = { prefs })
        settle()
        assertTrue(prefs.cleared)
        assertFalse(File(bugeyeDir, "mock-rules.unconverted.json").exists())
    }

    @Test
    fun theLegacyRulesStayInPreferencesWhenTheyCannotBeSavedElsewhere() {
        // A directory where the file should go: saving fails, so nothing may be cleared.
        File(bugeyeDir, "mock-rules.unconverted.json").mkdirs()
        val prefs = FakePrefs(mapOf("rules" to "[$goodRule, 42]"))
        MockBook(dir, legacyPrefs = { prefs })
        settle()
        assertFalse(prefs.cleared)
        assertTrue(prefs.values["rules"] != null)
    }

    @Test
    fun anExistingUnconvertedFileIsNeverOverwrittenWithDifferentRules() {
        File(bugeyeDir, "mock-rules.unconverted.json").apply { parentFile.mkdirs(); writeText("[1]") }
        val prefs = FakePrefs(mapOf("rules" to "[$goodRule, 42]"))
        MockBook(dir, legacyPrefs = { prefs })
        settle()
        assertEquals("[1]", File(bugeyeDir, "mock-rules.unconverted.json").readText())
        assertEquals("[42]", File(bugeyeDir, "mock-rules.unconverted-1.json").readText())
        assertTrue(prefs.cleared)
    }

    @Test
    fun unparseableLegacyRulesStayInPreferences() {
        val prefs = FakePrefs(mapOf("rules" to "not json"))
        MockBook(dir, legacyPrefs = { prefs })
        settle()
        assertFalse(prefs.cleared)
        assertEquals("not json", prefs.values["rules"])
        assertFalse(File(bugeyeDir, "mock-rules.json").exists())
    }

    @Test
    fun aFailedMockWriteKeepsTheLegacyRules() {
        val prefs = FakePrefs(mapOf("rules" to legacyRules))
        MockBook(dir, legacyPrefs = { prefs }, newFile = { SpecFile(it, MockBook.FORMAT, FailingOps) })
        settle()
        assertFalse(prefs.cleared)
        assertEquals(legacyRules, prefs.values["rules"])
    }

    @Test
    fun freeTextFailuresMapToKnownErrorsOrCustom() {
        assertEquals(MockRule.Action.Fail(FailKind.TIMEOUT), LegacyMigration.failureOf("timeout"))
        assertEquals(MockRule.Action.Fail(FailKind.OFFLINE), LegacyMigration.failureOf(" Offline "))
        assertEquals(MockRule.Action.Fail(FailKind.CONNECTION_LOST), LegacyMigration.failureOf("connection lost"))
        assertEquals(MockRule.Action.Fail(FailKind.DNS_FAILURE), LegacyMigration.failureOf("DNS failure"))
        assertEquals(MockRule.Action.Fail(FailKind.CANCELLED), LegacyMigration.failureOf("canceled"))
        assertEquals(MockRule.Action.Fail(FailKind.CUSTOM, "HTTP 500 from CDN"), LegacyMigration.failureOf("HTTP 500 from CDN"))
    }

    // ---- Flags ----

    @Test
    fun flagsMigrateFromSharedPreferences() {
        val prefs = FakePrefs(mapOf("enabled" to setOf("checkout"), "disabled" to setOf("banner")))
        val board = FlagBoard(dir, legacyPrefs = { prefs })
        settle()
        assertTrue(prefs.cleared)
        assertEquals(mapOf("checkout" to true, "banner" to false), board.overrides.value)
        board.register(listOf(Flag("checkout", "c"), Flag("banner", "b", defaultEnabled = true)))
        assertTrue(board.isEnabled("checkout"))
        assertFalse(board.isEnabled("banner"))
        val overrides = JSONObject(File(bugeyeDir, "flags.json").readText()).getJSONObject("overrides")
        assertTrue(overrides.getBoolean("checkout"))
        assertFalse(overrides.getBoolean("banner"))
    }

    @Test
    fun flagMigrationIsIdempotentAndASecondStartFindsNothing() {
        FlagBoard(dir, legacyPrefs = { FakePrefs(mapOf("enabled" to setOf("a"))) })
        settle()
        val first = File(bugeyeDir, "flags.json").readText()
        val other = FakePrefs(mapOf("enabled" to setOf("z")))
        val board = FlagBoard(dir, legacyPrefs = { other })
        settle()
        assertEquals(first, File(bugeyeDir, "flags.json").readText())
        assertEquals(mapOf("a" to true), board.overrides.value)
    }

    @Test
    fun noLegacyFlagsMeansNoFile() {
        FlagBoard(dir, legacyPrefs = { FakePrefs() })
        settle()
        assertFalse(File(bugeyeDir, "flags.json").exists())
    }

    // ---- Web trail ----

    private val legacyTrail = """
        [{"id":1,"timestampMillis":5,"title":"Pay",
          "requestedUrl":"https://u:hunter2@x.test/cb?code=c1&token=T-REQ",
          "loadedUrl":"https://x.test/cb#access_token=T-FRAG&state=s",
          "authToken":"AUTH-SECRET","payload":"PAYLOAD-SECRET",
          "attributes":{"embedded":"true","apiKey":"K-SECRET"},
          "localStorage":[{"key":"session","value":"S-SECRET","timestampMillis":1},
                          {"key":"profile","value":"{\"name\":\"n\",\"refreshToken\":\"R-SECRET\"}","timestampMillis":2},
                          {"key":"localStorage.clear()","value":"","timestampMillis":3}],
          "navigations":[{"url":"https://x.test/n?sid=N-SECRET&q=1","phase":"STARTED","timestampMillis":3},
                         {"url":"https://x.test/n","phase":"REDIRECT","timestampMillis":4},
                         {"url":"https://x.test/h","phase":"HISTORY","timestampMillis":5}]},
         {"id":2,"timestampMillis":9,"title":"","requestedUrl":"https://x.test/2","loadedUrl":"https://x.test/2",
          "attributes":{},"localStorage":[],"navigations":[]}]
    """.trimIndent()

    @Test
    fun webTrailMigratesScrubbedAndInSpecShape() {
        val legacy = File(legacyDir, "bugeye_web_trail.json").apply { writeText(legacyTrail) }
        val trail = WebTrail(dir, legacyFile = { legacy })
        settle()

        assertFalse(legacy.exists())
        val onDisk = File(bugeyeDir, "web-trail.json").readText()
        listOf("AUTH-SECRET", "PAYLOAD-SECRET", "hunter2", "T-REQ", "T-FRAG", "K-SECRET", "S-SECRET", "R-SECRET", "N-SECRET")
            .forEach { assertFalse("$it still on disk", onDisk.contains(it)) }
        assertFalse(onDisk.contains("authToken"))
        assertFalse(onDisk.contains("\"payload\""))
        assertFalse(onDisk.contains("loadedUrl"))
        // What is not secret is kept.
        assertTrue(onDisk.contains("code=c1"))

        val document = JSONObject(onDisk)
        assertEquals("bugeye/web-trail", document.getString("format"))
        val visits = document.getJSONArray("visits")
        assertEquals(2, visits.length())
        val first = visits.getJSONObject(0)
        assertEquals(5L, first.getLong("startedAt"))
        assertEquals(listOf("started", "redirected", "historyUpdated"), (0 until 3).map { first.getJSONArray("navigations").getJSONObject(it).getString("phase") })
        val storage = first.getJSONArray("storage")
        assertEquals("clear", storage.getJSONObject(2).getString("op"))
        assertFalse(storage.getJSONObject(2).has("key"))
        assertFalse(storage.getJSONObject(2).has("value"))
        assertFalse(visits.getJSONObject(1).has("title"))

        // In memory: newest first, masked, with the same ids as the file.
        val sessions = trail.sessions.value
        assertEquals(2, sessions.size)
        assertEquals("https://u:${dev.bugeye.runtime.privacy.Redactor.MASK}@x.test/cb?code=c1&token=${dev.bugeye.runtime.privacy.Redactor.MASK}", sessions[1].requestedUrl)
        assertEquals(StorageOp.CLEAR, sessions[1].localStorage[2].op)
        assertEquals(WebPhase.HISTORY_UPDATED, sessions[1].navigations[2].phase)
        assertEquals(visits.getJSONObject(0).getString("id"), sessions[1].id)
    }

    @Test
    fun theLegacyWebTrailIsDeletedOnEveryStartOnceTheNewFileExists() {
        val legacy = File(legacyDir, "bugeye_web_trail.json").apply { writeText(legacyTrail) }
        WebTrail(dir, legacyFile = { legacy })
        settle()
        val first = File(bugeyeDir, "web-trail.json").readText()

        // An earlier delete failed, or a restored file came back: it still goes, unread.
        legacy.writeText(legacyTrail)
        WebTrail(dir, legacyFile = { legacy })
        settle()
        assertFalse(legacy.exists())
        assertEquals(first, File(bugeyeDir, "web-trail.json").readText())
    }

    @Test
    fun anUnconvertibleWebTrailStaysInPlace() {
        val legacy = File(legacyDir, "bugeye_web_trail.json").apply { writeText("{not an array") }
        val trail = WebTrail(dir, legacyFile = { legacy })
        settle()
        assertTrue(legacy.exists())
        assertTrue(trail.sessions.value.isEmpty())
    }

    @Test
    fun aFailedWebTrailWriteKeepsTheLegacyFile() {
        val legacy = File(legacyDir, "bugeye_web_trail.json").apply { writeText(legacyTrail) }
        WebTrail(dir, legacyFile = { legacy }, newFile = { SpecFile(it, WebTrail.FORMAT, FailingOps) })
        settle()
        assertTrue(legacy.exists())
    }

    // ---- Launch stats ----

    @Test
    fun launchStatsMigrateToAFlatOldestFirstList() {
        val newestFirst = (12 downTo 1).joinToString(",") { """{"durationMillis":${it * 10},"timestampMillis":${1000 + it}}""" }
        val legacy = File(legacyDir, "bugeye_launch_stats.json").apply {
            writeText(
                """{"COLD_START":[$newestFirst],"WARM_START":[],
                    "HOT_START":[{"durationMillis":50,"timestampMillis":2000}],
                    "PRIMARY_CONTENT":[{"durationMillis":900,"timestampMillis":1500}],
                    "SECONDARY_CONTENT":[{"durationMillis":1200,"timestampMillis":1600}]}""",
            )
        }
        val stats = LaunchStats(dir, legacyFile = { legacy })
        settle()

        assertFalse(legacy.exists())
        val samples = JSONObject(File(bugeyeDir, "launch-stats.json").readText()).getJSONArray("samples")
        val list = (0 until samples.length()).map { samples.getJSONObject(it) }
        // 11 cold starts kept (the newest), then the others, all oldest first.
        assertEquals(11 + 3, list.size)
        assertEquals(list.map { it.getLong("timestamp") }.sorted(), list.map { it.getLong("timestamp") })
        assertEquals(listOf("coldStart"), list.filter { it.getString("metric") == "coldStart" }.map { it.getString("metric") }.distinct())
        assertEquals(1002L, list.first { it.getString("metric") == "coldStart" }.getLong("timestamp"))
        assertEquals("secondaryContent", list.single { it.getString("metric") == "milestone" }.getString("name"))
        assertEquals(900L, list.single { it.getString("metric") == "fullyDrawn" }.getLong("durationMs"))

        val view = stats.samples.value
        assertEquals(11, view.getValue(LaunchMetric.COLD_START).size)
        assertEquals(120L, view.getValue(LaunchMetric.COLD_START).first().durationMillis)
        assertEquals(1, view.getValue(LaunchMetric.SECONDARY_CONTENT).size)
        assertEquals(1, view.getValue(LaunchMetric.PRIMARY_CONTENT).size)
        assertTrue(view.getValue(LaunchMetric.WARM_START).isEmpty())
    }

    @Test
    fun launchMigrationIsIdempotentAndAnUnconvertibleFileStays() {
        val legacy = File(legacyDir, "bugeye_launch_stats.json").apply { writeText("""{"COLD_START":[{"durationMillis":1,"timestampMillis":1}]}""") }
        LaunchStats(dir, legacyFile = { legacy })
        settle()
        val first = File(bugeyeDir, "launch-stats.json").readText()
        legacy.writeText("""{"COLD_START":[{"durationMillis":2,"timestampMillis":2}]}""")
        LaunchStats(dir, legacyFile = { legacy })
        settle()
        assertEquals(first, File(bugeyeDir, "launch-stats.json").readText())

        // The one that came back is moved, not deleted and not converted.
        assertFalse(legacy.exists())
        assertTrue(File(bugeyeDir, "legacy-bugeye_launch_stats.json").exists())

        val broken = File(legacyDir, "other.json").apply { writeText("[1,2") }
        val fresh = StorageDir { File(folder.root, "other/bugeye") }
        LaunchStats(fresh, legacyFile = { broken })
        settle()
        assertTrue(broken.exists())
        assertNull(File(folder.root, "other/bugeye/launch-stats.json").takeIf { it.exists() })
    }
}
