package dev.bugeye.runtime.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The edits made in edit mode: two groups, each a shown list and a hidden tray, saved only on Done. */
internal class HomeLayoutEditor(builtin: HomeLayout.Arranged, sections: HomeLayout.Arranged) {

    var builtinShown by mutableStateOf(builtin.shown)
        private set
    var builtinHidden by mutableStateOf(builtin.hidden)
        private set
    var sectionShown by mutableStateOf(sections.shown)
        private set
    var sectionHidden by mutableStateOf(sections.hidden)
        private set

    private fun isSection(id: String) = id.startsWith(HomeLayout.SECTION_PREFIX)

    /** The list [id] is in, or null when it is hidden or unknown. */
    fun shownWith(id: String): List<String>? = (if (isSection(id)) sectionShown else builtinShown).takeIf { id in it }

    fun isHidden(id: String) = id in builtinHidden || id in sectionHidden

    fun moveTo(id: String, index: Int) {
        val list = shownWith(id) ?: return
        val moved = list.toMutableList().apply {
            remove(id)
            add(index.coerceIn(0, size), id)
        }
        setShown(id, moved)
    }

    fun moveBy(id: String, steps: Int) {
        val list = shownWith(id) ?: return
        moveTo(id, list.indexOf(id) + steps)
    }

    fun hide(id: String) {
        val list = shownWith(id) ?: return
        setShown(id, list - id)
        setHidden(id, (if (isSection(id)) sectionHidden else builtinHidden) + id)
    }

    /** A restored box goes to the end of its group. */
    fun restore(id: String) {
        if (!isHidden(id)) return
        setHidden(id, (if (isSection(id)) sectionHidden else builtinHidden) - id)
        setShown(id, (if (isSection(id)) sectionShown else builtinShown) + id)
    }

    fun toLayout(): HomeLayout = HomeLayout(
        order = builtinShown + builtinHidden + sectionShown + sectionHidden,
        hidden = (builtinHidden + sectionHidden).toCollection(LinkedHashSet()),
    )

    private fun setShown(id: String, list: List<String>) {
        if (isSection(id)) sectionShown = list else builtinShown = list
    }

    private fun setHidden(id: String, list: List<String>) {
        if (isSection(id)) sectionHidden = list else builtinHidden = list
    }
}
