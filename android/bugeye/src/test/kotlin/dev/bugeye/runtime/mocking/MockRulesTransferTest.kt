package dev.bugeye.runtime.mocking

import dev.bugeye.runtime.export.ExportFixtures
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.settle
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MockRulesTransferTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun book() = MockBook(StorageDir { folder.newFolder() })

    private fun data(rules: List<MockRule>, masked: Boolean = false) = MockRulesTransfer.exportText(rules, masked).toByteArray()

    private fun errorOf(bytes: ByteArray): MockImportError? = try {
        MockRulesTransfer.parse(bytes)
        null
    } catch (error: MockImportError) {
        error
    }

    @Test
    fun exportThenImportRoundTripsEveryRule() {
        val source = ExportFixtures.rules()
        val target = book()
        settle()
        val summary = target.importDocument(data(source))
        settle()
        assertEquals(MockImportSummary(added = 3, renumbered = 0, names = listOf("login", "down", "b64")), summary)
        assertEquals(source, target.rules.value)
    }

    @Test
    fun theExportedDocumentIsTheSpecEnvelope() {
        val json = JSONObject(MockRulesTransfer.exportText(ExportFixtures.rules(), masked = false))
        assertEquals("bugeye/mock-rules", json.getString("format"))
        assertEquals(1, json.getInt("version"))
        assertEquals(3, json.getJSONArray("rules").length())
    }

    @Test
    fun maskedExportHidesSecretsAndUnmaskedKeepsThem() {
        val masked = MockRulesTransfer.exportText(ExportFixtures.rules(), masked = true)
        assertFalse(masked.contains("eyJabc"))
        assertFalse(masked.contains("k-123"))
        assertFalse(masked.contains("Bearer abc.def"))
        val first = JSONObject(masked).getJSONArray("rules").getJSONObject(0)
        assertEquals("••••", first.getJSONObject("match").getJSONArray("headers").getJSONObject(0).getString("value"))
        assertTrue(MockRulesTransfer.exportText(ExportFixtures.rules(), masked = false).contains("eyJabc"))
    }

    @Test
    fun aNewerVersionIsRejectedWithAClearErrorAndNothingIsTouched() {
        val target = book()
        target.upsert(ExportFixtures.rules()[0])
        settle()
        val newer = """{"format":"bugeye/mock-rules","version":2,"rules":[]}""".toByteArray()
        try {
            target.importDocument(newer)
            fail("should be rejected")
        } catch (error: MockImportError.NewerVersion) {
            assertEquals(2, error.version)
            assertTrue(error.message, error.message.contains("newer Bugeye"))
        }
        settle()
        assertEquals(listOf("login"), target.rules.value.map { it.name })
    }

    @Test
    fun anotherFormatOrGarbageIsRejected() {
        for (text in listOf(
            "not json", "[]", """{"format":"bugeye/flags","version":1,"overrides":{}}""",
            """{"format":"bugeye/mock-rules","version":1}""", """{"format":"bugeye/mock-rules","version":true,"rules":[]}""",
            """{"format":"bugeye/mock-rules","version":0,"rules":[]}""",
        )) {
            assertEquals(text, MockImportError.Unreadable, errorOf(text.toByteArray()))
        }
    }

    @Test
    fun aBadRuleIsSkippedWithItsReasonAndTheRestImports() {
        val good = MockRulesTransfer.exportText(listOf(ExportFixtures.rules()[1]), masked = false)
        val badId = """{"id":"not-a-uuid","name":"bad","match":{"url":{"type":"contains","value":"/x"}},"action":{"type":"passthrough"}}"""
        val noAction = """{"id":"6a1f9f0e-0000-4000-8000-000000000011","name":"half","match":{"url":{"type":"contains","value":"/x"}}}"""
        val badBase64 = """{"id":"6a1f9f0e-0000-4000-8000-000000000012","name":"b64","match":{"url":{"type":"contains","value":"/x"}},"action":{"type":"respond","status":200,"headers":[],"body":"%%%","bodyEncoding":"base64"}}"""
        val mixed = good.replace("\"rules\":[", "\"rules\":[$badId,$noAction,$badBase64,7,")
        val target = book()
        settle()
        val summary = target.importDocument(mixed.toByteArray())
        settle()
        assertEquals(1, summary.added)
        assertEquals(4, summary.skipped)
        assertEquals("Imported 1 rule, skipped 4 invalid", summary.message)
        assertEquals(listOf(1, 2, 3, 4), summary.skips.map { it.position })
        assertEquals(listOf("bad", "half", "b64", null), summary.skips.map { it.name })
        assertTrue(summary.skips[0].reason, summary.skips[0].reason.contains("UUID"))
        assertTrue(summary.skips[1].reason, summary.skips[1].reason.contains("action"))
        assertTrue(summary.skips[2].reason, summary.skips[2].reason.contains("base64"))
        assertEquals("not an object", summary.skips[3].reason)
        assertTrue(summary.detail.contains("#2 “half”: "))
        assertEquals(listOf("down"), target.rules.value.map { it.name })
    }

    @Test
    fun collidingIdsGetNewOnesAndNothingIsWiped() {
        val shared = ExportFixtures.rules()[0]
        val target = book()
        target.upsert(shared)
        settle()
        // One incoming rule reuses the existing id; two others share an id between themselves.
        val twinA = ExportFixtures.rules()[1].copy(name = "a")
        val twinB = ExportFixtures.rules()[1].copy(name = "b")
        val summary = target.importDocument(data(listOf(shared.copy(name = "clash"), twinA, twinB)))
        settle()
        assertEquals(2, summary.renumbered)
        assertEquals(listOf("login", "clash", "a", "b"), target.rules.value.map { it.name })
        assertEquals(4, target.rules.value.map { it.id }.toSet().size)
        assertEquals(shared.id, target.rules.value[0].id)
        assertEquals("the first twin keeps its id", twinA.id, target.rules.value[2].id)
        assertTrue(summary.detail.contains("2 rules got new ids"))
        // And it was persisted.
        val reloaded = MockBook(StorageDir { folder.root.listFiles()!!.first { it.isDirectory && it.listFiles()!!.isNotEmpty() } })
        settle()
        assertEquals(listOf("login", "clash", "a", "b"), reloaded.rules.value.map { it.name })
    }

    @Test
    fun importedRulesKeepTheirOwnEnabledState() {
        val target = book()
        settle()
        target.importDocument(data(ExportFixtures.rules()))
        assertEquals(listOf(true, false, true), target.rules.value.map { it.enabled })
    }

    @Test
    fun importingTheSameDocumentTwiceAppendsACopy() {
        val target = book()
        settle()
        val bytes = data(ExportFixtures.rules())
        target.importDocument(bytes)
        val second = target.importDocument(bytes)
        assertEquals(3, second.renumbered)
        assertEquals(6, target.rules.value.size)
    }

    @Test
    fun theSizeLimitIsEnforcedWhileReadingAndWhileParsing() {
        val limit = MockRulesTransfer.MAX_IMPORT_BYTES
        assertEquals(limit, MockRulesTransfer.read(ByteArrayInputStream(ByteArray(limit))).size)
        try {
            MockRulesTransfer.read(ByteArrayInputStream(ByteArray(limit + 1)))
            fail("should be too large")
        } catch (error: MockImportError) {
            assertEquals(MockImportError.TooLarge, error)
        }
        assertEquals(MockImportError.TooLarge, errorOf(ByteArray(limit + 1)))
        assertTrue(MockImportError.TooLarge.message.contains("5 MiB"))
    }

    @Test
    fun anUnreadableSourceSaysSo() {
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException("gone")
        }
        try {
            MockRulesTransfer.read(broken)
            fail("should fail")
        } catch (error: MockImportError) {
            assertEquals(MockImportError.UnreadableSource, error)
        }
    }

    @Test
    fun theSummaryListsNamesAndCapsLongLists() {
        val summary = MockImportSummary(added = 10, names = (1..10).map { "r$it" })
        assertTrue(summary.detail.contains("• r1"))
        assertTrue(summary.detail.contains("…and 2 more"))
        assertEquals("Imported 10 rules", summary.message)
    }

    @Test
    fun onlyASingleCleanImportSkipsTheDialog() {
        assertFalse(MockImportSummary(added = 1, names = listOf("a")).needsDialog)
        assertTrue(MockImportSummary(added = 2, names = listOf("a", "b")).needsDialog)
        assertTrue(MockImportSummary(added = 1, renumbered = 1).needsDialog)
        assertTrue(MockImportSummary(added = 1, skips = listOf(MockImportSkip(2, null, "bad"))).needsDialog)
    }
}
