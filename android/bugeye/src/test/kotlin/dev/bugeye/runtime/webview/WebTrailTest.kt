package dev.bugeye.runtime.webview

import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.settle
import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.webview.WebVisit
import java.io.File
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
    private fun trail() = WebTrail(StorageDir { folder.root })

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
}
