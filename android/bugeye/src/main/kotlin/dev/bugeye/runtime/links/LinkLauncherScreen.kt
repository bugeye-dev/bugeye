package dev.bugeye.runtime.links

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.bugeye.Bugeye
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeField
import dev.bugeye.runtime.theme.BugeyeSelect
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.Card
import dev.bugeye.runtime.theme.CodeBlock
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.Link
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.VGap
import java.net.URL

@Composable
internal fun LinkLauncherScreen() {
    val context = LocalContext.current
    val hub = BugeyeHub.instance
    if (hub == null) {
        EmptyState(Symbol.Error, "Bugeye not running", "The controller did not register.", tone = ToneKind.Danger)
        return
    }
    val links by hub.links.collectAsState()
    if (links.isEmpty()) {
        EmptyState(Symbol.Link, "No links registered", "Call Bugeye.setLinks(...) from your app to list links here.")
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
        modifier = Modifier.fillMaxSize().verticalScroll(
            rememberScrollState(),
        ).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BugeyeText(
            "Pick a link and hit Trigger. It opens exactly as a real link would.",
            BugeyeType.supporting,
            color = BugeyeTheme.colors.textSecondary,
            overflow = TextOverflow.Visible,
        )
        Card {
            BugeyeSelect(options = links.map { it.title }, selectedIndex = selectedIndex, onSelect = {
                selectedIndex =
                    it
            }, label = "Link")
            VGap.H12()
            BugeyeField(value = query, onValueChange = {
                query = it
            }, label = "Query params (optional)", placeholder = "id=123&…", mono = true)
        }
        CodeBlock(text = AnnotatedString(url), title = "URL")
        BugeyeButton(
            label = "Trigger",
            trailing = Symbol.ArrowForward,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val fired = runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                            // Target our own package to skip the chooser, and use a fresh task since Bugeye has its own.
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
            },
        )
    }
}
