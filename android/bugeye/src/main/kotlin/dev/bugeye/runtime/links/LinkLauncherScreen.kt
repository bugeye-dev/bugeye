package dev.bugeye.runtime.links

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.theme.BodyText
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.EmptyPane
import dev.bugeye.runtime.theme.SearchBarShape
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap

/**
 * Fires any link the host registered through `Bugeye.setLinks` into the running app, so testers can
 * exercise them without hand-crafting URLs or waiting on a push.
 */
@Composable
internal fun LinkLauncherScreen() {
    val context = LocalContext.current
    val hub = BugeyeHub.instance
    if (hub == null) {
        EmptyPane(title = "Bugeye not running", detail = "The controller did not register.")
        return
    }
    val links by hub.links.collectAsState()
    if (links.isEmpty()) {
        EmptyPane(
            title = "No links registered",
            detail = "Call Bugeye.setLinks(...) from your app to list links here.",
        )
        return
    }

    var selectedIndex by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    val selected = links[selectedIndex.coerceIn(links.indices)]

    val url = remember(selected, query) {
        val trimmed = query.trim().trimStart('?', '&')
        selected.url + if (trimmed.isBlank()) "" else (if ('?' in selected.url) "&" else "?") + trimmed
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        TitleText(text = "Links", color = DlOnSurface)
        VGap.H4()
        CaptionText(
            text = "Pick a link and hit Trigger — it opens exactly as a real link would.",
            color = DlOnSurfaceMuted,
        )
        VGap.H16()

        CaptionText(text = "Link", color = DlOnSurfaceMuted)
        VGap.H4()
        LinkDropdown(
            options = links.map { it.title },
            selectedIndex = selectedIndex,
            onSelect = { selectedIndex = it },
        )
        VGap.H12()

        CaptionText(text = "Query params (optional)", color = DlOnSurfaceMuted)
        VGap.H4()
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            shape = SearchBarShape,
            placeholder = { CaptionText(text = "id=123&…", color = DlOnSurfaceMuted) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = DlOnSurface,
                unfocusedTextColor = DlOnSurface,
                cursorColor = BugeyeTheme.accent,
                focusedBorderColor = BugeyeTheme.accent,
                unfocusedBorderColor = BugeyeTheme.accent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        VGap.H16()

        // Resolved URL preview so testers can see exactly what will be fired before triggering.
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = DlCard,
        ) {
            CaptionText(
                text = url,
                color = DlAccent,
                modifier = Modifier.padding(12.dp),
            )
        }
        VGap.H16()

        TriggerButton {
            val fired = runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                        // Target our own package so it routes straight into the app instead of a
                        // chooser, and start a fresh task since Bugeye runs in its own.
                        setPackage(context.packageName)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            }.isSuccess
            Toast.makeText(
                context,
                if (fired) "Link fired: ${selected.title}" else "No handler for this link",
                Toast.LENGTH_SHORT,
            ).show()
        }
        VGap.H24()
    }
}

@Composable
private fun LinkDropdown(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth().clickable { expanded = true },
            shape = RoundedCornerShape(10.dp),
            color = DlCard,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BodyText(
                    text = options.getOrElse(selectedIndex) { "" },
                    color = DlOnSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                BodyText(text = if (expanded) "▴" else "▾", color = DlOnSurfaceMuted)
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .background(DlCard)
                .heightIn(max = 360.dp),
        ) {
            options.forEachIndexed { index, label ->
                DropdownMenuItem(
                    text = {
                        BodyText(
                            text = label,
                            color = if (index == selectedIndex) DlAccent else DlOnSurface,
                        )
                    },
                    onClick = {
                        onSelect(index)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun TriggerButton(onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = BugeyeTheme.accent,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            SubtitleText(text = "Trigger", color = BugeyeTheme.onAccent)
        }
    }
}

private val DlCard: Color get() = BugeyeTheme.surfaceRaised
private val DlOnSurface: Color get() = BugeyeTheme.textPrimary
private val DlOnSurfaceMuted: Color get() = BugeyeTheme.textSecondary
private val DlAccent: Color get() = BugeyeTheme.accent