package dev.bugeye.runtime.webview

import dev.bugeye.webview.NavigationPhase
import dev.bugeye.runtime.persist.FileOps
import dev.bugeye.runtime.persist.LiveFileOps
import dev.bugeye.runtime.persist.ReadOnlyReason
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.blockStorage
import dev.bugeye.runtime.persist.settle
import dev.bugeye.runtime.persist.waitUntil
import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.runtime.webview.WebVisit
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebTrailTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val blockers = mutableListOf<java.util.concurrent.CountDownLatch>()

    @After
    fun releaseBlockedStorage() = blockers.forEach { it.countDown() }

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
        trail.addNavigation("https://x.test/p?session=T3", NavigationPhase.STARTED)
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
        first.addNavigation("https://x.test/a", NavigationPhase.FINISHED)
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
        trail.addNavigation("https://x.test/a", NavigationPhase.STARTED)
        trail.addNavigation("https://x.test/a", NavigationPhase.STARTED)
        assertEquals(1, trail.sessions.value.single().navigations.size)
        repeat(300) { trail.addNavigation("https://x.test/$it", NavigationPhase.HISTORY_UPDATED) }
        repeat(300) { trail.addLocalStorage("k$it", "v") }
        settle()
        assertEquals(200, trail.sessions.value.single().navigations.size)
        assertEquals(200, trail.sessions.value.single().localStorage.size)
    }

    @Test
    fun aWebViewWithNoVisitOpensItsOwn() {
        val trail = trail()
        val view = Any()
        trail.addNavigation("https://x.test/a", NavigationPhase.STARTED, view)
        trail.addNavigation("https://x.test/a", NavigationPhase.FINISHED, view)
        trail.addLocalStorage("k", "v", view)

        val only = trail.sessions.value.single()
        assertEquals("https://x.test/a", only.requestedUrl)
        assertEquals(listOf(WebPhase.STARTED, WebPhase.FINISHED), only.navigations.map { it.phase })
        assertEquals(listOf("k"), only.localStorage.map { it.key })
    }

    @Test
    fun aSelfOpenedVisitNeverCarriesTheUrlAsATitle() {
        val trail = trail()
        // Not hex: a random visit id can contain "abc" and fail the check by chance.
        val url = "https://app.test/cb?access_token=zq-secret"
        trail.addNavigation(url, NavigationPhase.STARTED, Any())
        settle()

        val session = trail.sessions.value.single()
        assertEquals("", session.title)
        assertEquals("app.test", session.displayTitle)
        assertFalse(file.readText().contains("zq-secret"))
        assertFalse(JSONObject(file.readText()).getJSONArray("visits").getJSONObject(0).has("title"))
        assertFalse(session.persistable().toJson().toString().contains("zq-secret"))
        assertFalse(session.toShareableJson(masked = true).contains("zq-secret"))
        assertFalse(session.toShareableJson(masked = true).contains("\"title\""))
    }

    @Test
    fun aWebViewClaimsTheVisitOpenedForItAndNoSecondOneAppears() {
        val trail = trail()
        val view = Any()
        trail.open(visit("https://x.test/start"))
        trail.addNavigation("https://x.test/final", NavigationPhase.STARTED, view)
        trail.addNavigation("https://x.test/final", NavigationPhase.FINISHED, view)

        val only = trail.sessions.value.single()
        assertEquals("https://x.test/start", only.requestedUrl)
        assertEquals(2, only.navigations.size)
    }

    @Test
    fun twoWebViewsKeepTheirOwnVisits() {
        val trail = trail()
        val a = Any()
        val b = Any()
        trail.open(visit("https://x.test/a"))
        trail.addNavigation("https://x.test/a", NavigationPhase.STARTED, a)
        trail.open(visit("https://x.test/b"))
        trail.addNavigation("https://x.test/b", NavigationPhase.STARTED, b)
        trail.addNavigation("https://x.test/a2", NavigationPhase.FINISHED, a)
        trail.addLocalStorage("fromA", "1", a)
        trail.addLocalStorage("fromB", "2", b)

        val byUrl = trail.sessions.value.associateBy { it.requestedUrl }
        assertEquals(2, byUrl.size)
        assertEquals(listOf("https://x.test/a", "https://x.test/a2"), byUrl.getValue("https://x.test/a").navigations.map { it.url })
        assertEquals(listOf("fromA"), byUrl.getValue("https://x.test/a").localStorage.map { it.key })
        assertEquals(listOf("https://x.test/b"), byUrl.getValue("https://x.test/b").navigations.map { it.url })
        assertEquals(listOf("fromB"), byUrl.getValue("https://x.test/b").localStorage.map { it.key })
    }

    @Test
    fun aSecondWebViewDoesNotClaimAClaimedVisit() {
        val trail = trail()
        trail.open(visit("https://x.test/a"))
        trail.addNavigation("https://x.test/a", NavigationPhase.STARTED, Any())
        trail.addNavigation("https://x.test/other", NavigationPhase.STARTED, Any())

        val sessions = trail.sessions.value
        assertEquals(listOf("https://x.test/other", "https://x.test/a"), sessions.map { it.requestedUrl })
        assertEquals(1, sessions.last().navigations.size)
        assertEquals(1, sessions.first().navigations.size)
    }

    @Test
    fun visitsFromDiskAreNeverClaimed() {
        val first = trail()
        first.open(visit("https://x.test/old"))
        settle()

        val second = trail()
        settle()
        second.addNavigation("https://x.test/new", NavigationPhase.STARTED, Any())

        assertEquals(listOf("https://x.test/new", "https://x.test/old"), second.sessions.value.map { it.requestedUrl })
        assertTrue(second.sessions.value.last().navigations.isEmpty())
    }

    @Test
    fun aReusedWebViewMovesToTheVisitOpenedForTheNextLoad() {
        val trail = trail()
        val view = Any()
        trail.open(visit("https://x.test/a"))
        trail.addNavigation("https://x.test/a", NavigationPhase.STARTED, view)
        trail.open(visit("https://x.test/b"))
        trail.addNavigation("https://x.test/b", NavigationPhase.STARTED, view)
        trail.addNavigation("https://x.test/b", NavigationPhase.FINISHED, view)

        val byUrl = trail.sessions.value.associateBy { it.requestedUrl }
        assertEquals(2, byUrl.size)
        assertEquals(1, byUrl.getValue("https://x.test/a").navigations.size)
        assertEquals(2, byUrl.getValue("https://x.test/b").navigations.size)
    }

    @Test
    fun aLinkClickWithNoNewVisitKeepsTheCurrentOne() {
        val trail = trail()
        val view = Any()
        trail.open(visit("https://x.test/a"))
        trail.addNavigation("https://x.test/a", NavigationPhase.STARTED, view)
        trail.addNavigation("https://x.test/next", NavigationPhase.STARTED, view)

        val only = trail.sessions.value.single()
        assertEquals(listOf("https://x.test/a", "https://x.test/next"), only.navigations.map { it.url })
    }

    @Test
    fun aWebViewPrefersTheVisitOpenedForItsExactUrl() {
        val trail = trail()
        trail.open(visit("https://x.test/a"))
        trail.open(visit("https://x.test/b"))
        trail.addNavigation("https://x.test/a", NavigationPhase.STARTED, Any())

        val byUrl = trail.sessions.value.associateBy { it.requestedUrl }
        assertEquals(1, byUrl.getValue("https://x.test/a").navigations.size)
        assertTrue(byUrl.getValue("https://x.test/b").navigations.isEmpty())
    }

    @Test
    fun aWebViewClaimsAgainAfterItsVisitIsEvicted() {
        val trail = trail()
        val view = Any()
        trail.addNavigation("https://x.test/first", NavigationPhase.STARTED, view)
        repeat(WebTrail.MAX_SESSIONS) { trail.addNavigation("https://x.test/filler$it", NavigationPhase.STARTED, Any()) }
        assertTrue(trail.sessions.value.none { it.requestedUrl == "https://x.test/first" })

        trail.addNavigation("https://x.test/second", NavigationPhase.STARTED, view)
        trail.addNavigation("https://x.test/second", NavigationPhase.FINISHED, view)
        trail.addLocalStorage("k", "v", view)

        val second = trail.sessions.value.first { it.requestedUrl == "https://x.test/second" }
        assertEquals(2, second.navigations.size)
        assertEquals(listOf("k"), second.localStorage.map { it.key })
    }

    @Test
    fun aWebViewClaimsAgainAfterClear() {
        val trail = trail()
        val view = Any()
        trail.addNavigation("https://x.test/first", NavigationPhase.STARTED, view)
        trail.clear()
        trail.addNavigation("https://x.test/second", NavigationPhase.STARTED, view)
        trail.addNavigation("https://x.test/second", NavigationPhase.FINISHED, view)

        val only = trail.sessions.value.single()
        assertEquals("https://x.test/second", only.requestedUrl)
        assertEquals(2, only.navigations.size)
    }

    private fun visitFor(trail: WebTrail, url: String) = trail.sessions.value.first { it.requestedUrl == url }

    @Test
    fun aBoundVisitBelongsToItsWebViewWhateverTheUrl() {
        val trail = trail()
        val view = Any()
        trail.open(visit("https://x.test/other"))
        trail.open(visit("https://x.test/bound").copy(owner = view))
        trail.addNavigation("https://x.test/other", NavigationPhase.STARTED, view)
        trail.addLocalStorage("k", "v", view)

        assertEquals(listOf("https://x.test/other"), visitFor(trail, "https://x.test/other").navigations.map { it.url })
        assertTrue(visitFor(trail, "https://x.test/bound").navigations.isEmpty())
        assertTrue(visitFor(trail, "https://x.test/bound").localStorage.isEmpty())
    }

    @Test
    fun aBoundVisitWinsOverUrlMatching() {
        val trail = trail()
        val view = Any()
        trail.open(visit("https://x.test/a").copy(owner = view))
        trail.addNavigation("https://x.test/b", NavigationPhase.STARTED, view)
        trail.addLocalStorage("k", "v", view)

        val only = trail.sessions.value.single()
        assertEquals(listOf("https://x.test/b"), only.navigations.map { it.url })
        assertEquals(listOf("k"), only.localStorage.map { it.key })
    }

    @Test
    fun aBoundVisitIsNeverClaimedByAnotherWebView() {
        val trail = trail()
        val a = Any()
        val b = Any()
        trail.open(visit("https://x.test/a").copy(owner = a))
        trail.open(visit("https://x.test/b").copy(owner = b))
        trail.addNavigation("https://x.test/a", NavigationPhase.STARTED, a)
        trail.addNavigation("https://x.test/b", NavigationPhase.FINISHED, a)
        trail.addNavigation("https://x.test/b", NavigationPhase.STARTED, a)
        trail.addNavigation("https://x.test/b", NavigationPhase.FINISHED, b)

        assertEquals(2, trail.sessions.value.size)
        assertEquals(
            listOf("https://x.test/a", "https://x.test/b", "https://x.test/b"),
            visitFor(trail, "https://x.test/a").navigations.map { it.url },
        )
        assertEquals(listOf(WebPhase.FINISHED), visitFor(trail, "https://x.test/b").navigations.map { it.phase })
    }

    @Test
    fun aWebViewWithNoVisitDoesNotClaimAVisitBoundToAnother() {
        val trail = trail()
        trail.open(visit("https://x.test/a").copy(owner = Any()))
        trail.addNavigation("https://x.test/a", NavigationPhase.STARTED, Any())

        assertEquals(2, trail.sessions.value.size)
        assertTrue(trail.sessions.value.last().navigations.isEmpty())
    }

    @Test
    fun urlsMatchAfterNormalising() {
        val trail = trail()
        trail.open(visit("https://shop.test"))
        trail.addNavigation("https://shop.test/", NavigationPhase.STARTED, Any())
        trail.open(visit("HTTPS://Shop.Test:443/cart#top"))
        trail.addNavigation("https://shop.test/cart", NavigationPhase.STARTED, Any())

        assertEquals(2, trail.sessions.value.size)
        assertTrue(trail.sessions.value.all { it.navigations.size == 1 })
    }

    @Test
    fun normalisingKeepsWhatMatters() {
        assertEquals("https://shop.test/", WebTrail.normalizeUrl("https://shop.test"))
        assertEquals("https://shop.test/?a=B", WebTrail.normalizeUrl("HTTPS://SHOP.test:443?a=B#x"))
        assertEquals("http://shop.test:8080/P", WebTrail.normalizeUrl("http://shop.test:8080/P"))
        assertEquals("http://shop.test/", WebTrail.normalizeUrl("http://shop.test:80/"))
        assertEquals("https://shop.test:80/", WebTrail.normalizeUrl("https://shop.test:80/"))
        assertEquals("about:blank", WebTrail.normalizeUrl("about:blank"))
    }

    @Test
    fun aWebViewWithNoLoadYetDropsItsWrites() {
        val trail = trail()
        trail.open(visit())
        trail.addLocalStorage("k", "v", Any())
        assertTrue(trail.sessions.value.single().localStorage.isEmpty())
    }

    @Test
    fun writesWithNoSessionAreDropped() {
        val trail = trail()
        trail.addLocalStorage("k", "v")
        trail.addNavigation("https://x.test", NavigationPhase.STARTED)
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
    fun aVisitOpenedRightAfterClearingIsStillWritten() {
        val trail = trail()
        trail.open(visit("https://old.test/"))
        settle()
        assertTrue(file.exists())

        // Hold the I/O thread so the clear's job runs only after the new visit is opened.
        val release = blockStorage(blockers)
        trail.clear()
        trail.open(visit("https://new.test/"))
        release.countDown()
        settle()

        assertTrue(file.exists())
        val visits = JSONObject(file.readText()).getJSONArray("visits")
        assertEquals(1, visits.length())
        assertTrue(visits.getJSONObject(0).toString().contains("new.test"))
        assertEquals(1, trail.sessions.value.size)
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
        waitUntil(message = "the timer to write the file") { file.exists() }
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

    private fun session(n: Int, entries: Int = 0, valueSize: Int = 0, at: Long = n.toLong()) = WebSession(
        title = "v$n", requestedUrl = "https://v$n.test/", loadedUrl = "https://v$n.test/",
        localStorage = List(entries) { WebSession.StorageWrite(StorageOp.SET, "k$it", "x".repeat(valueSize), at * 1000 + it) },
        navigations = List(entries) { WebSession.Navigation("https://v$n.test/p$it", WebPhase.STARTED, at * 1000 + it) },
        id = "%08d-0000-4000-8000-%012d".format(n, n), timestampMillis = at,
    )

    private fun bytes(visits: List<WebSession>) =
        SpecFile.encodeDocument(WebTrail.FORMAT, WebTrail.documentOf(visits)).toByteArray().size

    @Test
    fun aTrailUnderTheCapIsWrittenAsItIs() {
        val visits = listOf(session(1, 3, 10), session(2, 3, 10))
        assertEquals(visits, WebTrail.capped(visits))
    }

    @Test
    fun theOldestVisitsAreEvictedFirstToFitTheCap() {
        val visits = (1..6).map { session(it, 10, 2_000) }
        val limit = bytes(visits.takeLast(3)) + 10
        val kept = WebTrail.capped(visits, limit)
        assertEquals(listOf(4, 5, 6).map { "v$it" }, kept.map { it.title })
        assertTrue(bytes(kept) <= limit)
    }

    @Test
    fun aNewestVisitThatIsAloneOverTheCapShedsItsOldestEntriesFirst() {
        val visits = listOf(session(1, 5, 100), session(2, 40, 1_000))
        val limit = bytes(listOf(session(2, 20, 1_000)))
        val kept = WebTrail.capped(visits, limit)
        assertEquals(listOf("v2"), kept.map { it.title })
        val newest = kept.single()
        assertTrue(bytes(kept) <= limit)
        assertTrue(newest.localStorage.size in 1..39)
        assertEquals("k39", newest.localStorage.last().key)
        assertEquals("https://v2.test/p39", newest.navigations.last().url)
        assertEquals(newest.localStorage.first().key, "k${40 - newest.localStorage.size}")
    }

    @Test
    fun theFileOnDiskStaysUnderEightMiBAndMemoryIsUntouched() {
        val trail = trail()
        repeat(3) { n ->
            trail.open(visit("https://big$n.test/"))
            repeat(190) { trail.addLocalStorage("k$n-$it", "y".repeat(32 * 1024 - 20)) }
        }
        trail.flush()
        settle()
        assertTrue(file.length() <= WebTrail.MAX_FILE_BYTES)
        val onDisk = JSONObject(file.readText()).getJSONArray("visits")
        assertTrue(onDisk.length() in 1..2)
        assertEquals(3, trail.sessions.value.size)
        assertEquals(190, trail.sessions.value.first().localStorage.size)
    }
}
