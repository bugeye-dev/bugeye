package dev.bugeye.runtime.persist

import dev.bugeye.events.EventEntry
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.crashes.CrashRecord
import dev.bugeye.runtime.events.EventLog
import dev.bugeye.runtime.webview.WebTrail
import dev.bugeye.webview.WebVisit
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Per-field size limits: messages and stack traces 64 KiB, property maps 64 KiB, storage values 32 KiB. */
class FieldCapTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dir get() = StorageDir { folder.root }

    @Test
    fun aTruncatedFieldEndsWithTheMarkerAndFitsTheLimit() {
        val text = "é".repeat(100) // 2 bytes each
        val cut = FieldCap.truncate(text, 51)
        assertTrue(cut.endsWith(" …[truncated]"))
        assertTrue(FieldCap.utf8Length(cut) <= 51)
        assertEquals("short", FieldCap.truncate("short", 51))
        assertEquals(" …[truncated]", FieldCap.MARKER)
    }

    @Test
    fun truncationNeverSplitsASurrogatePair() {
        val cut = FieldCap.truncate("😀".repeat(50), 40)
        assertTrue(FieldCap.utf8Length(cut) <= 40)
        assertTrue(cut.removeSuffix(FieldCap.MARKER).all { !it.isSurrogate() || cut.contains("😀") })
        assertEquals(cut.removeSuffix(FieldCap.MARKER), String(cut.removeSuffix(FieldCap.MARKER).toByteArray()))
    }

    @Test
    fun crashMessagesAndStackTracesAreCappedAt64KiB() {
        val big = "x".repeat(200_000)
        val record = CrashRecord(CrashKind.HANDLED_ERROR, "T", big, big, null).capped()
        assertTrue(FieldCap.utf8Length(record.message!!) <= 64 * 1024)
        assertTrue(FieldCap.utf8Length(record.stackTrace!!) <= 64 * 1024)
        assertTrue(record.message!!.endsWith(" …[truncated]"))
    }

    @Test
    fun theCrashLogCapsOnTheWayInAndOnDisk() {
        val log = CrashLog(dir)
        log.record(CrashRecord(CrashKind.HANDLED_ERROR, "T", "m".repeat(300_000), null, null))
        settle()
        assertTrue(FieldCap.utf8Length(log.records.value.first().message!!) <= 64 * 1024)
        assertTrue(File(folder.root, "crashes.jsonl").length() < 80 * 1024)
    }

    @Test
    fun storageValuesAreCappedAt32KiB() {
        val trail = WebTrail(dir)
        trail.open(WebVisit(title = "t", requestedUrl = "https://a.test", loadedUrl = "https://a.test"))
        trail.addLocalStorage("blob", "v".repeat(100_000))
        settle()
        val value = trail.sessions.value.first().localStorage.first().text
        assertTrue(FieldCap.utf8Length(value) <= 32 * 1024)
        assertTrue(value.endsWith(" …[truncated]"))
        assertTrue(File(folder.root, "web-trail.json").length() < 40 * 1024)
    }

    @Test
    fun eventPropertyMapsAreCappedAt64KiBInTotal() {
        val properties = (0 until 10).associate { "key$it" to "p".repeat(20_000) }
        val capped = FieldCap.capProperties(properties)
        assertTrue(capped.entries.sumOf { FieldCap.utf8Length(it.key) + FieldCap.utf8Length(it.value) } <= 64 * 1024)
        assertTrue(capped.values.any { it.endsWith(" …[truncated]") })

        val log = EventLog()
        log.add(EventEntry.plain("big", properties))
        val logged = log.events.value.first()
        assertTrue(logged.declaredProperties.entries.sumOf { FieldCap.utf8Length(it.key) + FieldCap.utf8Length(it.value) } <= 64 * 1024)
        assertTrue(logged.sentProperties.entries.sumOf { FieldCap.utf8Length(it.key) + FieldCap.utf8Length(it.value) } <= 64 * 1024)
    }

    @Test
    fun smallMapsAreUntouched() {
        assertEquals(mapOf("a" to "1"), FieldCap.capProperties(mapOf("a" to "1")))
    }
}
