package dev.bugeye.runtime.webview

import dev.bugeye.runtime.persist.FileOps
import dev.bugeye.runtime.persist.LiveFileOps
import dev.bugeye.runtime.persist.ReadOnlyReason
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.settle
import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.webview.WebVisit
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebTrailTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val file get() = File(folder.root, "web-trail.json")
    private fun trail() = WebTrail(StorageDir { folder.root }, coalesceMs = 0)

    private fun visit(url: String = "https://x.test/", loaded: String = url, token: String = "", attributes: Map<String, String> = emptyMap()) =
        WebVisit(title = "t", requestedUrl = url, loadedUrl = loaded, authToken = token, attributes = attributes)

    @Test
    fun newVisitsAreWrittenMaskedAndKeptRawInMemory() {
        val trail = trail()
        trail.open(
            WebVisit(
                title = "t",
                requestedUrl = "https://x.test/?token=T1",
                loadedUrl = "https://x.test/#id_token=T2&x=1",
                authToken = "A",
                payload = "PAYLOAD",
                attributes = mapOf("secretMode" to "S1", "mode" to "m"),
            )
        )
        trail.addNavigation("https://x.test/p?session=T3", WebVisit.Phase.STARTED)
        trail.addLocalStorage("auth", "S2")
        trail.addLocalStorage("theme", "dark")
        trail.addLocalStorage(WebVisit.CLEAR_KEY, "")
        settle()

        val onDisk = file.readText()
        listOf("T1", "T2", "T3", "S1", "S2", "PAYLOAD").forEach { assertFalse(it, onDisk.contains(it)) }
        assertFalse(onDisk.contains("authToken"))
        assertEquals(1, JSONObject(onDisk).getJSONArray("visits").length())
        val storage = JSONObject(onDisk).getJSONArray("visits").getJSONObject(0).getJSONArray("storage")
        assertEquals(listOf("set", "set", "clear"), (0 until 3).map { storage.getJSONObject(it).getString("op") })
        assertEquals("dark", storage.getJSONObject(1).getString("value"))
        assertEquals(Redactor.MASK, storage.getJSONObject(0).getString("value"))

        val session = trail.sessions.value.single()
        assertEquals("https://x.test/?token=T1", session.requestedUrl)
        assertEquals("A", session.authToken)
        assertEquals("S2", session.localStorage.first().text)
    }

    @Test
    fun visitsSurviveARelaunchWithTheSameIdAndNoToken() {
        val first = trail()
        first.open(visit(token = "A"))
        first.addNavigation("https://x.test/a", WebVisit.Phase.FINISHED)
        settle()
        val id = first.sessions.value.single().id

        val second = trail()
        settle()
        val back = second.sessions.value.single()
        assertEquals(id, back.id)
        assertEquals("", back.authToken)
        assertEquals("https://x.test/a", back.loadedUrl)
        assertEquals(WebPhase.FINISHED, back.navigations.single().phase)
    }

    @Test
    fun onlyTheLastTwentyVisitsAreKept() {
        val trail = trail()
        repeat(25) { trail.open(visit("https://x.test/$it")) }
        settle()
        assertEquals(20, trail.sessions.value.size)
        assertEquals("https://x.test/24", trail.sessions.value.first().requestedUrl)
        assertEquals(20, JSONObject(file.readText()).getJSONArray("visits").length())
    }

    @Test
    fun repeatedNavigationsAreCollapsedAndEachListIsCapped() {
        val trail = trail()
        trail.open(visit())
        trail.addNavigation("https://x.test/a", WebVisit.Phase.STARTED)
        trail.addNavigation("https://x.test/a", WebVisit.Phase.STARTED)
        assertEquals(1, trail.sessions.value.single().navigations.size)
        repeat(300) { trail.addNavigation("https://x.test/$it", WebVisit.Phase.HISTORY) }
        repeat(300) { trail.addLocalStorage("k$it", "v") }
        settle()
        assertEquals(200, trail.sessions.value.single().navigations.size)
        assertEquals(200, trail.sessions.value.single().localStorage.size)
    }

    @Test
    fun writesWithNoSessionAreDropped() {
        val trail = trail()
        trail.addLocalStorage("k", "v")
        trail.addNavigation("https://x.test", WebVisit.Phase.STARTED)
        settle()
        assertTrue(trail.sessions.value.isEmpty())
        assertFalse(file.exists())
    }

    @Test
    fun clearDeletesTheFile() {
        val trail = trail()
        trail.open(visit())
        settle()
        assertTrue(file.exists())
        trail.clear()
        settle()
        assertFalse(file.exists())
        assertTrue(trail.sessions.value.isEmpty())
    }

    @Test
    fun aNewerFileIsNeverOverwritten() {
        val text = """{"format":"bugeye/web-trail","version":2,"visits":[]}"""
        file.writeText(text)
        val trail = trail()
        trail.open(visit())
        settle()
        assertEquals(text, file.readText())
    }

    // ---- Write load, not understood ----

    /** Counts the renames a store makes: one per file replacement. */
    private class CountingOps : FileOps {
        val replaces = AtomicInteger()
        override fun writeTemp(data: ByteArray, temp: File) = LiveFileOps.writeTemp(data, temp)
        override fun replace(temp: File, target: File) {
            replaces.incrementAndGet()
            LiveFileOps.replace(temp, target)
        }
    }

    @Test
    fun aThousandStorageChangesAreAHandfulOfWrites() {
        val ops = CountingOps()
        val trail = WebTrail(StorageDir { folder.root }, newFile = { SpecFile(it, WebTrail.FORMAT, ops) })
        trail.open(visit())
        repeat(1_000) { trail.addLocalStorage("k$it", "v$it") }
        trail.flush()
        settle()
        assertTrue("${ops.replaces.get()} writes", ops.replaces.get() in 1..3)
        val storage = JSONObject(file.readText()).getJSONArray("visits").getJSONObject(0).getJSONArray("storage")
        assertEquals(WebTrail.MAX_ENTRIES_PER_SESSION, storage.length())
        assertEquals("v999", storage.getJSONObject(storage.length() - 1).getString("value"))
    }

    @Test
    fun theTimerWritesWithoutAFlush() {
        val trail = WebTrail(StorageDir { folder.root }, coalesceMs = 50)
        trail.open(visit())
        Thread.sleep(400)
        settle()
        assertTrue(file.exists())
        trail.flush()
    }

    @Test
    fun nothingIsWrittenUntilTheWindowEndsOrTheAppGoesToTheBackground() {
        val ops = CountingOps()
        val trail = WebTrail(StorageDir { folder.root }, newFile = { SpecFile(it, WebTrail.FORMAT, ops) })
        trail.open(visit())
        settle()
        assertEquals(0, ops.replaces.get())
        trail.flush()
        settle()
        assertEquals(1, ops.replaces.get())
        trail.flush()
        settle()
        assertEquals("a flush with nothing pending writes nothing", 1, ops.replaces.get())
    }

    @Test
    fun aVisitWithAnUnknownPhaseKeepsTheFileAsItIsAndShowsTheNotice() {
        val future = """{"id":"00000009-0000-4000-8000-000000000009","startedAt":1,"title":"t","requestedUrl":"https://a.test/","attributes":{},"navigations":[{"url":"https://a.test/","phase":"prerendered","timestamp":1}],"storage":[]}"""
        val known = """{"id":"00000008-0000-4000-8000-000000000008","startedAt":2,"title":"t","requestedUrl":"https://b.test/","attributes":{},"navigations":[],"storage":[]}"""
        val text = """{"format":"bugeye/web-trail","version":1,"visits":[$future,$known]}"""
        file.writeText(text)
        val trail = trail()
        settle()
        assertEquals(1, trail.sessions.value.size)
        assertEquals(ReadOnlyReason.UNKNOWN_CONTENT, trail.readOnlyReason.value)
        trail.open(visit())
        trail.flush()
        settle()
        assertEquals(text, file.readText())
        assertEquals(2, trail.sessions.value.size)
    }
}
