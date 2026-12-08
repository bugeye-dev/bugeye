package dev.bugeye.runtime.tools

import dev.bugeye.BugeyeIcon
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.tools.CustomTool
import dev.bugeye.tools.FormField
import dev.bugeye.tools.FormTool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** A section page: its title, optional icon and items, in registration order. */
internal class ToolSection(val title: String, val items: List<CustomTool>, val icon: BugeyeIcon? = null) {
    /** A section that is one screen opens it straight from Home. */
    val singleScreen: ScreenTool? get() = items.singleOrNull() as? ScreenTool
}

/** Everything registered, plus the sections in the order they first appeared. */
internal class ToolBoard(
    val tools: List<CustomTool> = emptyList(),
    val sectionOrder: List<String> = emptyList(),
    val icons: Map<String, BugeyeIcon> = emptyMap(),
) {
    val sections: List<ToolSection> by lazy {
        val byTitle = tools.filter { it.section != null }.groupBy { it.section!! }
        sectionOrder.mapNotNull { title -> byTitle[title]?.let { ToolSection(title, it, icons[title]) } }
    }

    fun find(id: String): CustomTool? = tools.firstOrNull { it.id == id }

    fun section(title: String): ToolSection? = sections.firstOrNull { it.title == title }

    inline fun <reified T : CustomTool> all(): List<T> = tools.filterIsInstance<T>()
}

/** The custom tools the app registered. Never throws: invalid input is dropped with a warning. */
internal class ToolRegistry(private val warn: (String) -> Unit = BugeyeStorage::warn) {

    private val _board = MutableStateFlow(ToolBoard())
    val board: StateFlow<ToolBoard> = _board

    fun register(tool: CustomTool) {
        if (!isValidId(tool.id)) {
            warn("Ignored tool \"${tool.id}\": an id matches ${ID_PATTERN.pattern}")
            return
        }
        val checked = if (tool is FormTool) checkedForm(tool) else tool
        _board.update { board ->
            val index = board.tools.indexOfFirst { it.id == checked.id }
            val tools = if (index <
                0
            ) {
                board.tools + checked
            } else {
                board.tools.toMutableList().apply { set(index, checked) }
            }
            val section = checked.section
            val order = if (section == null || section in board.sectionOrder) {
                board.sectionOrder
            } else {
                board.sectionOrder + section
            }
            ToolBoard(tools, order.pruned(tools), board.icons)
        }
    }

    fun unregister(id: String) {
        _board.update { board ->
            if (board.tools.none { it.id == id }) return@update board
            val tools = board.tools.filterNot { it.id == id }
            ToolBoard(tools, board.sectionOrder.pruned(tools), board.icons)
        }
    }

    /** Sets or, with null, clears the icon of the section titled [title]. It never creates a section. */
    fun setSectionIcon(title: String, icon: BugeyeIcon?) {
        if (title.isBlank()) {
            warn("Ignored section icon: the title is blank")
            return
        }
        _board.update { board ->
            val icons = if (icon == null) board.icons - title else board.icons + (title to icon)
            ToolBoard(board.tools, board.sectionOrder, icons)
        }
    }

    // A section whose last item left disappears, and comes back at the end if reused.
    private fun List<String>.pruned(tools: List<CustomTool>): List<String> {
        val used = tools.mapNotNullTo(HashSet()) { it.section }
        return filter { it in used }
    }

    private fun checkedForm(form: FormTool): FormTool {
        val keys = HashSet<String>()
        val fields = form.fields.filter { field ->
            val problem = when {
                !isValidId(field.key) -> "a key matches ${ID_PATTERN.pattern}"
                field.key in keys -> "the key is used twice"
                field.kind == FormField.Kind.CHOICE && field.options.isEmpty() -> "a choice needs options"
                else -> null
            }
            if (problem != null) warn("Ignored field \"${field.key}\" of form \"${form.id}\": $problem")
            keys += field.key
            problem == null
        }
        if (form.submit == null) warn("Form \"${form.id}\" has no onSubmit")
        if (fields.size == form.fields.size) return form
        return FormTool(form.id, form.title, form.section, form.submitLabel, fields, form.submit)
    }

    companion object {
        val ID_PATTERN = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")

        fun isValidId(id: String): Boolean = ID_PATTERN.matches(id)
    }
}
