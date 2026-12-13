package dev.bugeye.runtime.core

import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.fixtures
import dev.bugeye.runtime.persist.settle
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HomeLayoutTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val defaults = listOf("network", "mocks", "activity", "prefs", "links")

    private fun store() = HomeLayoutStore(StorageDir { folder.root })

    private val saved get() = File(folder.root, "home-layout.json")

    @Test
    fun noFileKeepsTheDefaultOrder() {
        val arranged = store().current().arrange(defaults)
        assertEquals(defaults, arranged.shown)
        assertTrue(arranged.hidden.isEmpty())
    }

    @Test
    fun savedOrderWins() {
        val arranged = HomeLayout(listOf("links", "network"), emptySet()).arrange(defaults)
        assertEquals(listOf("links", "network", "mocks", "activity", "prefs"), arranged.shown)
    }

    @Test
    fun hiddenBoxesLeaveTheOrderAndKeepTheirPlaceInTheTray() {
        val arranged = HomeLayout(listOf("mocks", "network"), setOf("network")).arrange(defaults)
        assertEquals(listOf("mocks", "activity", "prefs", "links"), arranged.shown)
        assertEquals(listOf("network"), arranged.hidden)
    }

    @Test
    fun hidingAMainTilePromotesTheNextBox() {
        val arranged = HomeLayout(emptyList(), setOf("network")).arrange(defaults)
        assertEquals(listOf("mocks", "activity", "prefs", "links"), arranged.shown.take(4))
    }

    @Test
    fun unknownAndRepeatedIdsAreIgnored() {
        val layout = HomeLayout(listOf("gone", "prefs", "prefs", "section:Account"), setOf("also-gone"))
        val arranged = layout.arrange(defaults)
        assertEquals(listOf("prefs", "network", "mocks", "activity", "links"), arranged.shown)
        assertTrue(arranged.hidden.isEmpty())
    }

    @Test
    fun newToolsAreAppendedInDefaultOrder() {
        val arranged = HomeLayout(listOf("links", "network")).arrange(defaults + listOf("flags", "perf"))
        assertEquals(listOf("links", "network", "mocks", "activity", "prefs", "flags", "perf"), arranged.shown)
    }

    @Test
    fun sectionsAreTheirOwnList() {
        val sections = listOf("section:Account", "section:Debug", "section:Payments")
        val layout = HomeLayout(listOf("section:Payments", "network"), setOf("section:Debug"))
        val arranged = layout.arrange(sections)
        assertEquals(listOf("section:Payments", "section:Account"), arranged.shown)
        assertEquals(listOf("section:Debug"), arranged.hidden)
    }

    @Test
    fun aSavedLayoutSurvivesARelaunch() {
        val first = store()
        first.save(HomeLayout(listOf("links", "network"), linkedSetOf("prefs")))
        settle()
        val second = store().current()
        assertEquals(listOf("links", "network"), second.order)
        assertEquals(setOf("prefs"), second.hidden)
        val doc = JSONObject(saved.readText())
        assertEquals(1, doc.getInt("version"))
        assertFalse(doc.has("format"))
    }

    @Test
    fun resetRemovesTheFile() {
        val s = store()
        s.save(HomeLayout(listOf("links")))
        settle()
        assertTrue(saved.exists())
        s.reset()
        settle()
        assertFalse(saved.exists())
        assertTrue(store().current().isDefault)
    }

    @Test
    fun aCorruptFileGivesTheDefaultAndIsSetAside() {
        saved.writeText("{ not json")
        assertTrue(store().current().isDefault)
        settle()
        assertFalse(saved.exists())
        assertTrue(folder.root.listFiles()!!.any { it.name.startsWith("home-layout.json.unreadable-") })
    }

    @Test
    fun aNewerFileIsLeftAloneUntilTheUserSaves() {
        val newer = """{"version":2,"order":["links"],"hidden":[]}"""
        saved.writeText(newer)
        val s = store()
        assertTrue(s.current().isDefault)
        settle()
        assertEquals(newer, saved.readText())
        s.save(HomeLayout(listOf("mocks")))
        settle()
        assertEquals(1, JSONObject(saved.readText()).getInt("version"))
        assertEquals(listOf("mocks"), store().current().order)
    }

    @Test
    fun unknownKeysAreIgnored() {
        saved.writeText("""{"version":1,"order":["links"],"hidden":[],"extra":true}""")
        assertEquals(listOf("links"), store().current().order)
    }

    @Test
    fun specFixtures() {
        for (fixture in fixtures("valid", "home-layout.")) {
            val read = SpecFile(fixture, "", enveloped = false).readDocument { root, _ -> HomeLayout.parse(root) }
            assertTrue("${fixture.name} was rejected", read is SpecFile.DocumentRead.Loaded)
        }
        for (fixture in fixtures("invalid", "home-layout.")) {
            val copy = File(folder.newFolder(), fixture.name).also { fixture.copyTo(it) }
            val read = SpecFile(copy, "", enveloped = false).readDocument { root, _ -> HomeLayout.parse(root) }
            assertFalse("${fixture.name} was accepted", read is SpecFile.DocumentRead.Loaded)
        }
    }
}
