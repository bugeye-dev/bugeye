package dev.bugeye.runtime.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeDialog
import dev.bugeye.runtime.theme.BugeyeRadius
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.CopyButton
import dev.bugeye.runtime.theme.Divider
import dev.bugeye.runtime.theme.Icon
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.Screen
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.TopBarAction
import dev.bugeye.runtime.theme.pressable
import dev.bugeye.runtime.theme.rememberCopier
import dev.bugeye.tools.ActionTool
import dev.bugeye.tools.ChoiceTool
import dev.bugeye.tools.CustomTool
import dev.bugeye.tools.FormTool
import dev.bugeye.tools.InfoTool
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** One section's items in registration order. Values are read as the page opens and on refresh. */
@Composable
internal fun ToolSectionScreen(
    section: ToolSection,
    session: ToolSession,
    runner: ToolRunner,
    onBack: () -> Unit,
    onOpen: (CustomTool) -> Unit,
) {
    val values = remember { mutableStateMapOf<String, ToolValue>() }
    var refreshes by remember { mutableIntStateOf(0) }
    val readable = section.items.filter { it is InfoTool || it is ChoiceTool }
    LaunchedEffect(refreshes, readable.map { it.id }) {
        coroutineScope {
            readable.map { tool ->
                async {
                    if (values[tool.id] !is ToolValue.Ready) values[tool.id] = ToolValue.Loading
                    values[tool.id] = when (tool) {
                        is InfoTool -> runner.read(tool.value)
                        is ChoiceTool -> runner.read(tool.current)
                        else -> ToolValue.Ready(null)
                    }
                }
            }.awaitAll()
        }
    }
    Screen(
        title = section.title,
        onBack = onBack,
        actions = {
            if (readable.isNotEmpty()) TopBarAction(Symbol.Refresh, "Refresh", onClick = { refreshes++ })
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 24.dp),
        ) {
            ListCard {
                section.items.forEachIndexed { index, tool ->
                    val divider = index < section.items.lastIndex
                    when (tool) {
                        is InfoTool -> InfoRow(tool, values[tool.id] ?: ToolValue.Loading, divider)

                        is ActionTool -> ActionRow(tool, session, divider)

                        is ChoiceTool -> ChoiceRow(tool, values[tool.id] ?: ToolValue.Loading, session, divider) {
                            values[tool.id] = ToolValue.Ready(it)
                            refreshes++
                        }

                        is FormTool -> OpenRow(tool, divider, counted(tool.fields.size, "field")) { onOpen(tool) }

                        else -> OpenRow(tool, divider) { onOpen(tool) }
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoRow(tool: InfoTool, value: ToolValue, divider: Boolean) {
    val copier = rememberCopier()
    val ready = value as? ToolValue.Ready
    ToolRow(
        title = tool.title,
        detail = detailOf(value) { InfoText.shown(it, tool.secret) },
        detailColor = detailColorOf(value),
        divider = divider,
        trailing = {
            val raw = ready?.text
            if (raw != null) CopyButton(copier.copied == tool.id, onCopy = { copier(tool.id, raw) })
        },
    )
}

@Composable
private fun ActionRow(tool: ActionTool, session: ToolSession, divider: Boolean) {
    val colors = BugeyeTheme.colors
    val run = session.runs[tool.id]
    val result = session.results[tool.id]
    var asking by remember { mutableStateOf(false) }
    val start = { if (tool.confirm != null) asking = true else session.run(tool) }
    ToolRow(
        title = tool.title,
        detail = when {
            run?.slow == true -> STILL_RUNNING
            run == null -> result?.text
            else -> null
        },
        detailColor = when {
            run != null -> colors.textSecondary
            result is ToolResult.Failure -> colors.dangerText
            else -> colors.successText
        },
        divider = divider,
        trailing = {
            Box(modifier = Modifier.heightIn(min = 32.dp), contentAlignment = Alignment.Center) {
                if (run != null) {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(horizontal = 16.dp).size(18.dp),
                        color = colors.accentText,
                        strokeWidth = 2.dp,
                    )
                } else {
                    BugeyeButton("Run", onClick = start, style = ButtonStyle.Ghost, size = ButtonSize.Small)
                }
            }
        },
    )
    if (asking) {
        BugeyeDialog(
            title = tool.title,
            confirmLabel = "Run",
            onConfirm = {
                asking = false
                session.run(tool)
            },
            onDismiss = { asking = false },
            destructive = tool.destructive,
        ) {
            BugeyeText(
                tool.confirm.orEmpty(),
                BugeyeType.body,
                color = colors.textSecondary,
                overflow = TextOverflow.Visible,
            )
        }
    }
}

@Composable
private fun ChoiceRow(
    tool: ChoiceTool,
    value: ToolValue,
    session: ToolSession,
    divider: Boolean,
    onPicked: (String) -> Unit,
) {
    val colors = BugeyeTheme.colors
    var open by remember { mutableStateOf(false) }
    val failure = session.results[tool.id] as? ToolResult.Failure
    val current = (value as? ToolValue.Ready)?.text
    ToolRow(
        title = tool.title,
        detail = failure?.text ?: (value as? ToolValue.Failed)?.message ?: tool.note,
        detailColor = if (failure != null || value is ToolValue.Failed) colors.dangerText else colors.textSecondary,
        divider = divider,
        onClick = { open = true },
        trailing = {
            Box {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BugeyeText(
                        if (value is ToolValue.Ready) current ?: InfoText.NONE else "",
                        BugeyeType.body,
                        color = colors.textSecondary,
                        maxLines = 1,
                        modifier = Modifier.widthIn(max = 140.dp),
                    )
                    Icon(Symbol.ExpandMore, colors.textTertiary, size = 18.dp)
                }
                DropdownMenu(
                    expanded = open,
                    onDismissRequest = { open = false },
                    containerColor = colors.surface,
                    shape = RoundedCornerShape(BugeyeRadius.md),
                    tonalElevation = 0.dp,
                    modifier = Modifier.heightIn(max = 360.dp),
                ) {
                    tool.options.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                BugeyeText(
                                    option,
                                    BugeyeType.bodyStrong,
                                    color = if (option == current) colors.accentText else colors.textPrimary,
                                )
                            },
                            trailingIcon = if (option == current) {
                                { Icon(Symbol.Check, colors.accentText, size = 18.dp) }
                            } else {
                                null
                            },
                            onClick = {
                                open = false
                                session.select(tool, option)
                                onPicked(option)
                            },
                        )
                    }
                }
            }
        },
    )
}

/** A form or a screen: a title that opens it. */
@Composable
internal fun OpenRow(tool: CustomTool, divider: Boolean, detail: String? = null, onClick: () -> Unit) {
    ToolRow(
        title = tool.title,
        detail = detail,
        detailColor = BugeyeTheme.colors.textSecondary,
        divider = divider,
        onClick = onClick,
        trailing = { Icon(Symbol.ChevronRight, BugeyeTheme.colors.textTertiary, size = 17.dp) },
    )
}

/** A list row whose second line can be a value, a result or an error, in its own colour. */
@Composable
private fun ToolRow(
    title: String,
    detail: String?,
    detailColor: Color,
    divider: Boolean,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.pressable(onClick, sink = 0.985f) else Modifier)
                .heightIn(min = 58.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BugeyeText(title, BugeyeType.bodyStrong, maxLines = 2)
                if (detail != null) {
                    BugeyeText(
                        detail,
                        BugeyeType.supporting,
                        color = detailColor,
                        maxLines = 4,
                    )
                }
            }
            trailing()
        }
        if (divider) Divider(modifier = Modifier.padding(start = 12.dp))
    }
}

private fun detailOf(value: ToolValue, shown: (String?) -> String): String = when (value) {
    // A blank line while reading keeps the row still; most values arrive within a frame.
    ToolValue.Loading -> " "

    is ToolValue.Ready -> shown(value.text)

    is ToolValue.Failed -> value.message
}

@Composable
private fun detailColorOf(value: ToolValue): Color =
    if (value is ToolValue.Failed) BugeyeTheme.colors.dangerText else BugeyeTheme.colors.textSecondary

private const val STILL_RUNNING = "Still running…"
