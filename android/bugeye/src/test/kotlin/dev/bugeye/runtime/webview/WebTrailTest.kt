package dev.bugeye.runtime.webview

import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.webview.WebVisit
import java.io.File
import java.util.concurrent.Executor
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebTrailTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val inline = Executor { it.run() }

    private val legacyFile = """
        [{"id":1,"timestampMillis":5,"title":"Pay",
          "requestedUrl":"https://u:hunter2@x.test/cb?code=c1&token=T-REQ",
          "loadedUrl":"https://x.test/cb#access_token=T-FRAG&state=s",
          "authToken":"AUTH-SECRET","payload":"PAYLOAD-SECRET",
          "attributes":{"embedded":"true","apiKey":"K-SECRET"},
          "localStorage":[{"key":"session","value":"S-SECRET","timestampMillis":1},
                          {"key":"profile","value":"{\"name\":\"n\",\"refreshToken\":\"R-SECRET\"}","timestampMillis":2}],
          "navigations":[{"url":"https://x.test/n?sid=N-SECRET&q=1","phase":"STARTED","timestampMillis":3}]}]
    """.trimIndent()

    @Test
    fun legacySecretsAreScrubbedFromTheFileOnLoad() {
        val file = folder.newFile("trail.json").apply { writeText(legacyFile) }

        val trail = WebTrail(file, inline)

        val onDisk = file.readText()
        listOf(
            "AUTH-SECRET", "PAYLOAD-SECRET", "hunter2", "T-REQ", "T-FRAG", "K-SECRET", "S-SECRET",
            "R-SECRET", "N-SECRET",
        ).forEach { assertFalse("$it still on disk", onDisk.contains(it)) }
        assertFalse(onDisk.contains("authToken"))
        assertFalse(onDisk.contains("\"payload\""))
        // What is not secret is kept.
        assertTrue(onDisk.contains("code=c1"))
        assertTrue(onDisk.contains("state=s"))
        assertTrue(onDisk.contains("\"embedded\""))

        val visit = trail.sessions.value.single()
        assertEquals("https://u:${Redactor.MASK}@x.test/cb?code=c1&token=${Redactor.MASK}", visit.requestedUrl)
        assertEquals("true", visit.attributes["embedded"])
        assertEquals(Redactor.MASK, visit.attributes["apiKey"])
    }

    @Test
    fun aCleanFileIsLeftAlone() {
        val file = folder.newFile("trail.json")
        val trail = WebTrail(file, inline)
        trail.open(WebVisit(title = "t", requestedUrl = "https://x.test/", loadedUrl = "https://x.test/"))
        val before = file.readText()
        val modified = file.lastModified()

        WebTrail(file, inline)

        assertEquals(before, file.readText())
        assertEquals(modified, file.lastModified())
    }

    @Test
    fun newVisitsAreWrittenMaskedAndKeptRawInMemory() {
        val file = folder.newFile("trail.json")
        val trail = WebTrail(file, inline)
        trail.open(
            WebVisit(
                title = "t",
                requestedUrl = "https://x.test/?token=T1",
                loadedUrl = "https://x.test/#id_token=T2&x=1",
                authToken = "A",
                attributes = mapOf("secretMode" to "S1", "mode" to "m"),
            )
        )
        trail.addNavigation("https://x.test/p?session=T3", WebVisit.Phase.STARTED)
        trail.addLocalStorage("auth", "S2")

        val onDisk = file.readText()
        listOf("T1", "T2", "T3", "S1", "S2").forEach { assertFalse(it, onDisk.contains(it)) }
        assertEquals(1, JSONArray(onDisk).length())
        assertEquals("https://x.test/?token=T1", trail.sessions.value.single().requestedUrl)
    }
}
