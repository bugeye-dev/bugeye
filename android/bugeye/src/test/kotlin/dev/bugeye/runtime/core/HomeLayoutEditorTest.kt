package dev.bugeye.runtime.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutEditorTest {

    private val builtin = listOf("network", "mocks", "activity", "prefs", "links")
    private val sections = listOf("section:Account", "section:Debug")

    private fun editor(layout: HomeLayout = HomeLayout()) =
        HomeLayoutEditor(layout.arrange(builtin), layout.arrange(sections))

    @Test
    fun movingKeepsTheListWhole() {
        val e = editor()
        e.moveTo("links", 0)
        assertEquals(listOf("links", "network", "mocks", "activity", "prefs"), e.builtinShown)
        e.moveBy("links", 2)
        assertEquals(listOf("network", "mocks", "links", "activity", "prefs"), e.builtinShown)
    }

    @Test
    fun movingPastTheEndsStopsThere() {
        val e = editor()
        e.moveBy("network", -3)
        assertEquals(builtin, e.builtinShown)
        e.moveBy("links", 9)
        assertEquals(builtin, e.builtinShown)
    }

    @Test
    fun aBoxCrossesFromMoreToTheMainTiles() {
        val e = editor()
        e.moveTo("prefs", 0)
        e.moveTo("links", 1)
        assertEquals(listOf("prefs", "links", "network", "mocks"), e.builtinShown.take(4))
    }

    @Test
    fun hideAndRestoreKeepEachGroupApart() {
        val e = editor()
        e.hide("mocks")
        e.hide("section:Account")
        assertEquals(listOf("mocks"), e.builtinHidden)
        assertEquals(listOf("section:Account"), e.sectionHidden)
        assertEquals(listOf("section:Debug"), e.sectionShown)
        e.restore("mocks")
        assertEquals(listOf("network", "activity", "prefs", "links", "mocks"), e.builtinShown)
        assertTrue(e.builtinHidden.isEmpty())
    }

    @Test
    fun theSavedLayoutReadsBackTheSame() {
        val e = editor()
        e.moveTo("links", 0)
        e.hide("mocks")
        e.hide("section:Debug")
        val layout = e.toLayout()
        assertEquals(setOf("mocks", "section:Debug"), layout.hidden)
        val again = editor(layout)
        assertEquals(e.builtinShown, again.builtinShown)
        assertEquals(e.builtinHidden, again.builtinHidden)
        assertEquals(e.sectionShown, again.sectionShown)
        assertEquals(e.sectionHidden, again.sectionHidden)
    }

    @Test
    fun unchangedEditsStillSaveAFullOrder() {
        assertEquals(builtin + sections, editor().toLayout().order)
    }
}
