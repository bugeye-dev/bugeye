package dev.bugeye.runtime.core

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeConfirmDialog
import dev.bugeye.runtime.theme.BugeyeMotion
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.Icon
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.Tile
import dev.bugeye.runtime.theme.ToolSquare
import dev.bugeye.runtime.theme.rememberReducedMotion
import dev.bugeye.runtime.tools.ToolSection
import dev.bugeye.runtime.tools.sectionLetter
import dev.bugeye.runtime.tools.sectionTone
import dev.bugeye.runtime.tools.symbol
import kotlinx.coroutines.launch

internal const val EDIT_DONE_TAG = "bugeye.homeEditDone"
internal const val EDIT_RESET_TAG = "bugeye.homeEditReset"

internal fun homeBoxTag(id: String) = "bugeye.homeBox.$id"

internal fun homeHideTag(id: String) = "bugeye.homeHide.$id"

internal fun homeRestoreTag(id: String) = "bugeye.homeRestore.$id"

internal fun homeHandleTag(id: String) = "bugeye.homeHandle.$id"

private const val TILE_COLUMNS = 2
private const val SQUARE_COLUMNS = 3
private const val LIFT_SCALE = 1.04f

private sealed interface Cell {
    val key: String
}

private class HeaderCell(override val key: String, val text: String) : Cell

private class BoxCell(val id: String, val columns: Int, val hidden: Boolean) : Cell {
    override val key: String get() = id
}

/** Where each box sits, so a drag can tell which box the finger is over. Not state: it changes with layout. */
private class DragState {
    var id by mutableStateOf<String?>(null)
    var total by mutableStateOf(Offset.Zero)
    var current by mutableStateOf(Offset.Zero)
    var start = Offset.Zero
    var waiting = false
    var container: LayoutCoordinates? = null
    val bounds = HashMap<String, Rect>()

    fun begin(boxId: String) {
        id = boxId
        total = Offset.Zero
        start = bounds[boxId]?.topLeft ?: Offset.Zero
        current = start
        waiting = false
    }

    fun end() {
        id = null
    }

    /** Moves the finger by [delta]; swaps with the box under it once the last swap has been laid out. */
    fun drag(delta: Offset, editor: HomeLayoutEditor) {
        val boxId = id ?: return
        total += delta
        if (waiting) return
        val own = bounds[boxId] ?: return
        val center = start + total + Offset(own.width / 2f, own.height / 2f)
        val list = editor.shownWith(boxId) ?: return
        val over = list.firstOrNull { it != boxId && bounds[it]?.contains(center) == true } ?: return
        waiting = true
        editor.moveTo(boxId, list.indexOf(over))
    }
}

/** Edit mode: the same boxes as Home, with a handle and a hide badge each, and the hidden ones in a tray. */
@Composable
internal fun HomeEditScreen(
    tools: List<Tool>,
    sections: List<ToolSection>,
    layout: HomeLayout,
    facts: ToolFacts,
    onDone: (HomeLayout) -> Unit,
    onReset: () -> Unit,
    onCancel: () -> Unit,
) {
    val toolIds = remember(tools) { tools.map { it.id } }
    val sectionIds = remember(sections) { sections.map { HomeLayout.sectionId(it.title) } }
    var editor by remember { mutableStateOf(HomeLayoutEditor(layout.arrange(toolIds), layout.arrange(sectionIds))) }
    var askReset by remember { mutableStateOf(false) }
    BackHandler(onBack = onCancel)

    val drag = remember { DragState() }
    val reduced = rememberReducedMotion()
    val colors = BugeyeTheme.colors
    val titles = remember(tools, sections) {
        tools.associate { it.id to it.title } + sections.associate { HomeLayout.sectionId(it.title) to it.title }
    }
    val cells = buildList {
        editor.builtinShown.forEachIndexed { i, id -> if (i < ToolRanking.TILES) add(BoxCell(id, TILE_COLUMNS, false)) }
        if (editor.sectionShown.isNotEmpty()) {
            add(HeaderCell("header:sections", "Your tools"))
            editor.sectionShown.forEach { add(BoxCell(it, SQUARE_COLUMNS, false)) }
        }
        add(HeaderCell("header:more", "More tools"))
        editor.builtinShown.drop(ToolRanking.TILES).forEach { add(BoxCell(it, SQUARE_COLUMNS, false)) }
        val tray = editor.builtinHidden + editor.sectionHidden
        if (tray.isNotEmpty()) {
            add(HeaderCell("header:hidden", "Hidden"))
            tray.forEach { add(BoxCell(it, SQUARE_COLUMNS, true)) }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BugeyeText("Edit layout", BugeyeType.topBarTitle, modifier = Modifier.weight(1f), maxLines = 1)
            BugeyeButton(
                "Reset",
                onClick = { askReset = true },
                style = ButtonStyle.Outline,
                size = ButtonSize.Small,
                modifier = Modifier.testTag(EDIT_RESET_TAG),
            )
            BugeyeButton(
                "Done",
                onClick = { onDone(editor.toLayout()) },
                size = ButtonSize.Small,
                modifier = Modifier.testTag(EDIT_DONE_TAG),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BugeyeText(
                "Drag the handle to reorder. Hide what you don't use; hidden boxes wait in the tray.",
                BugeyeType.supporting,
                color = colors.textSecondary,
                overflow = TextOverflow.Visible,
            )
            EditGrid(
                cells = cells,
                modifier = Modifier.onGloballyPositioned { drag.container = it },
            ) { cell ->
                when (cell) {
                    is HeaderCell -> BugeyeText(cell.text, BugeyeType.supportingStrong, color = colors.textSecondary)

                    is BoxCell -> {
                        val id = cell.id
                        val section = sections.firstOrNull { HomeLayout.sectionId(it.title) == id }
                        val tool = Tool.byId(id)
                        val title = titles[id] ?: id
                        EditBox(
                            id = id,
                            title = title,
                            editor = editor,
                            drag = drag,
                            reduced = reduced,
                        ) {
                            if (tool != null && cell.columns == TILE_COLUMNS) {
                                Tile(
                                    symbol = tool.symbol,
                                    tone = tool.tone,
                                    title = tool.title,
                                    subtitle = facts.of(tool).line,
                                    modifier = Modifier.fillMaxSize(),
                                    onClick = null,
                                )
                            } else if (tool != null) {
                                ToolSquare(tool.symbol, tool.tone, tool.title, Modifier.fillMaxSize(), onClick = null)
                            } else if (section != null) {
                                val tone = sectionTone((editor.sectionShown + editor.sectionHidden).indexOf(id))
                                ToolSquare(
                                    symbol = section.icon?.symbol(),
                                    tone = tone,
                                    title = section.title,
                                    modifier = Modifier.fillMaxSize(),
                                    letter = sectionLetter(section.title),
                                    onClick = null,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (askReset) {
        BugeyeConfirmDialog(
            title = "Reset layout?",
            message = "Boxes go back to the default order and hidden boxes return.",
            confirmLabel = "Reset",
            onConfirm = {
                askReset = false
                editor = HomeLayoutEditor(HomeLayout().arrange(toolIds), HomeLayout().arrange(sectionIds))
                onReset()
            },
            onDismiss = { askReset = false },
        )
    }
}

/** One box in edit mode: the content, a hide or restore badge, a drag handle, and screen reader actions. */
@Composable
private fun EditBox(
    id: String,
    title: String,
    editor: HomeLayoutEditor,
    drag: DragState,
    reduced: Boolean,
    content: @Composable () -> Unit,
) {
    val colors = BugeyeTheme.colors
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val glide = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var last by remember { mutableStateOf<Offset?>(null) }
    val hidden = editor.isHidden(id)
    val list = editor.shownWith(id)
    val dragging = drag.id == id

    val lift = remember { Animatable(1f) }
    LaunchedEffect(dragging, reduced) {
        val target = if (dragging && !reduced) LIFT_SCALE else 1f
        if (reduced) lift.snapTo(target) else lift.animateTo(target, BugeyeMotion.snappy())
    }

    val actions = buildList {
        if (hidden) {
            add(
                CustomAccessibilityAction("Restore") {
                    editor.restore(id)
                    true
                },
            )
        } else if (list != null) {
            val at = list.indexOf(id)
            if (at > 0) {
                add(
                    CustomAccessibilityAction("Move up") {
                        editor.moveBy(id, -1)
                        true
                    },
                )
            }
            if (at < list.lastIndex) {
                add(
                    CustomAccessibilityAction("Move down") {
                        editor.moveBy(id, 1)
                        true
                    },
                )
            }
            add(
                CustomAccessibilityAction("Hide") {
                    editor.hide(id)
                    true
                },
            )
        }
    }

    Box(
        modifier = Modifier
            .onGloballyPositioned { coords ->
                val container = drag.container ?: return@onGloballyPositioned
                if (!container.isAttached || !coords.isAttached) return@onGloballyPositioned
                val spot = container.localPositionOf(coords, Offset.Zero)
                drag.bounds[id] = Rect(spot, Size(coords.size.width.toFloat(), coords.size.height.toFloat()))
                if (drag.id == id) {
                    drag.current = spot
                    drag.waiting = false
                } else {
                    val before = last
                    if (before != null && before != spot && !reduced) {
                        scope.launch {
                            glide.snapTo(glide.value + before - spot)
                            glide.animateTo(Offset.Zero, BugeyeMotion.spatial())
                        }
                    }
                }
                last = spot
            }
            .zIndex(if (dragging) 1f else 0f)
            .graphicsLayer {
                val shift = if (dragging) drag.total - (drag.current - drag.start) else glide.value
                translationX = shift.x
                translationY = shift.y
                scaleX = lift.value
                scaleY = lift.value
            }
            .testTag(homeBoxTag(id))
            .clearAndSetSemantics {
                contentDescription = if (hidden) "$title, hidden" else title
                if (list != null) stateDescription = "Position ${list.indexOf(id) + 1} of ${list.size}"
                customActions = actions
            },
    ) {
        content()
        if (hidden) {
            Badge(
                Symbol.Add,
                colors.accentSubtle,
                colors.accentText,
                Modifier.align(Alignment.TopStart).testTag(homeRestoreTag(id)),
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                editor.restore(id)
            }
        } else {
            Badge(
                Symbol.Close,
                colors.dangerSubtle,
                colors.dangerText,
                Modifier.align(Alignment.TopStart).testTag(homeHideTag(id)),
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                editor.hide(id)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(40.dp)
                    .testTag(homeHandleTag(id))
                    .pointerInput(id) {
                        detectDragGestures(
                            onDragStart = {
                                drag.begin(id)
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                            onDragEnd = {
                                drag.end()
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            onDragCancel = { drag.end() },
                            onDrag = { change, amount ->
                                change.consume()
                                drag.drag(amount, editor)
                            },
                        )
                    },
                contentAlignment = Alignment.TopEnd,
            ) {
                Icon(Symbol.DragHandle, colors.textTertiary, Modifier.padding(top = 8.dp, end = 8.dp), size = 20.dp)
            }
        }
    }
}

/** A small round badge, with a 40 dp touch area around it. */
@Composable
private fun Badge(symbol: Symbol, fill: Color, ink: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier.size(40.dp).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.TopStart,
    ) {
        Box(
            modifier = Modifier.padding(6.dp).size(22.dp).clip(CircleShape).background(fill),
            contentAlignment = Alignment.Center,
        ) { Icon(symbol, ink, size = 14.dp) }
    }
}

/** Lays boxes out in rows of their own column count, with headers between groups. One child per cell. */
@Composable
private fun EditGrid(cells: List<Cell>, modifier: Modifier, content: @Composable (Cell) -> Unit) {
    Layout(
        modifier = modifier,
        content = { cells.forEach { cell -> key(cell.key) { content(cell) } } },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = 12.dp.roundToPx()
        val section = 24.dp.roundToPx()
        val placed = ArrayList<Pair<Placeable, IntOffset>>()
        var y = 0
        var previous: Cell? = null
        var i = 0
        while (i < cells.size) {
            val cell = cells[i]
            if (cell is HeaderCell) {
                if (previous != null) y += section
                val p = measurables[i].measure(Constraints(maxWidth = width))
                placed += p to IntOffset(0, y)
                y += p.height
                i++
            } else {
                cell as BoxCell
                var end = i
                while (end < cells.size && end - i < cell.columns &&
                    (cells[end] as? BoxCell)?.columns == cell.columns
                ) {
                    end++
                }
                val w = (width - gap * (cell.columns - 1)) / cell.columns
                val h = (i until end).maxOf { measurables[it].minIntrinsicHeight(w) }
                if (previous != null) y += gap
                for (k in i until end) {
                    placed += measurables[k].measure(Constraints.fixed(w, h)) to IntOffset((k - i) * (w + gap), y)
                }
                y += h
                i = end
            }
            previous = cells[i - 1]
        }
        layout(width, y) { placed.forEach { (p, at) -> p.place(at) } }
    }
}
