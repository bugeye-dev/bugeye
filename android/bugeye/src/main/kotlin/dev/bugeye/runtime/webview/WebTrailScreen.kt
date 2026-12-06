package dev.bugeye.runtime.webview

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.Bugeye
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.mocking.masked
import dev.bugeye.runtime.network.highlightJson
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.runtime.storage.WipeDataButton
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.Card
import dev.bugeye.runtime.theme.Divider
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.IconTile
import dev.bugeye.runtime.theme.InfoRow
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.MenuItem
import dev.bugeye.runtime.theme.OverflowMenu
import dev.bugeye.runtime.theme.ReadOnlyNotice
import dev.bugeye.runtime.theme.SearchField
import dev.bugeye.runtime.theme.SectionHeader
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.Tag
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.VGap
import dev.bugeye.runtime.theme.tnum
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun WebTrailScreen(onSelect: (String) -> Unit) {
    val store = BugeyeHub.instance?.webTrail
    if (store == null) {
        WebEmptyState("Bugeye not running", "The controller did not register.")
        return
    }

    val sessions by store.sessions.collectAsState()
    val readOnlyReason by store.readOnlyReason.collectAsState()
    var query by remember { mutableStateOf("") }

    val filtered = remember(sessions, query) {
        if (query.isBlank()) {
            sessions
        } else {
            sessions.filter { session ->
                session.displayTitle.contains(query, true) ||
                    session.loadedUrl.contains(query, true) ||
                    session.localStorage.any {
                        it.label.contains(query, true) || it.text.contains(query, true)
                    }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ReadOnlyNotice(readOnlyReason)
        SearchField(
            value = query,
            onValueChange = { query = it },
            placeholder = "Search url, title or storage",
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BugeyeText(
                "${filtered.size} of ${counted(sessions.size, "visit")} · last 20 · persisted",
                BugeyeType.supporting.tnum,
                color = WebOnSurfaceMuted,
                modifier = Modifier.weight(1f),
            )
            WipeDataButton(
                dialogTitle = "Clear WebView history?",
                dialogText = "Discards all ${counted(sessions.size, "session")} and deletes the file they are " +
                    "persisted in.",
                onConfirm = { store.clear() },
            )
        }

        if (filtered.isEmpty()) {
            WebEmptyState(
                "No WebViews opened yet",
                "Open any web screen and it lands here.",
            )
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
        ) {
            item {
                ListCard {
                    filtered.forEachIndexed { index, session ->
                        WebSessionRow(session, divider = index < filtered.lastIndex) { onSelect(session.id) }
                    }
                }
            }
        }
    }
}

@Composable
private fun WebSessionRow(session: WebSession, divider: Boolean, onClick: () -> Unit) {
    val flagged = session.attributes.filterValues { it == "true" }.keys.firstOrNull()
    ListRow(
        title = session.displayTitle,
        subtitle = session.loadedUrl,
        leading = { IconTile(Symbol.Public, ToneKind.Blue) },
        trailing = {
            if (flagged != null) {
                Tag(flagged, BugeyeTheme.colors.tagYellow)
            } else {
                BugeyeText(
                    webTimeFormat.format(Date(session.timestampMillis)),
                    BugeyeType.supporting.tnum,
                    color = WebOnSurfaceMuted,
                )
            }
        },
        chevron = false,
        divider = divider,
        onClick = onClick,
    )
}

@Composable
internal fun WebVisitDetailScreen(sessionId: String) {
    val store = BugeyeHub.instance?.webTrail
    if (store == null) {
        WebEmptyState("Bugeye not running", "The controller did not register.")
        return
    }

    // Collected rather than read once: a session keeps filling up while its page is still open.
    val sessions by store.sessions.collectAsState()
    val session = sessions.firstOrNull { it.id == sessionId }
    if (session == null) {
        WebEmptyState("Visit no longer available", "It aged out of the last 20, or was cleared.")
        return
    }

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val copy: (String, String) -> Unit = { label, value ->
        clipboard.setText(AnnotatedString(value))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Card(padding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BugeyeText(session.displayTitle, BugeyeType.titleLarge)
                    BugeyeText(
                        webDateFormat.format(Date(session.timestampMillis)),
                        BugeyeType.supporting.tnum,
                        color = WebOnSurfaceMuted,
                    )
                }
                OverflowMenu(
                    items = listOf(
                        MenuItem("Copy JSON", {
                            copy("Session JSON", session.toShareableJson(masked = true))
                        }, Symbol.ContentCopy),
                        MenuItem(
                            "Copy unmasked",
                            { copy("Unmasked session JSON", session.toShareableJson(masked = false)) },
                            Symbol.ContentCopy,
                            destructive = true,
                        ),
                    ),
                    symbol = Symbol.IosShare,
                    description = "Copy session",
                )
            }
        }

        WebSection(
            title = "Loaded URL",
            action = { WebActionButton("Copy") { copy("URL", Redactor.maskUrl(session.loadedUrl)) } },
        ) {
            BugeyeText(session.loadedUrl, BugeyeType.mono, overflow = TextOverflow.Visible)
            if (session.requestedUrl != session.loadedUrl) {
                VGap.H12()
                BugeyeText("Before the host appended its own params:", BugeyeType.supporting, color = WebOnSurfaceMuted)
                VGap.H4()
                BugeyeText(
                    session.requestedUrl,
                    BugeyeType.mono,
                    color = WebOnSurfaceMuted,
                    overflow = TextOverflow.Visible,
                )
            }
        }

        val queryParams = remember(session.loadedUrl) { session.loadedUrl.queryParams() }
        if (queryParams.isNotEmpty()) {
            WebSection("Query params (${queryParams.size})") {
                queryParams.forEach { (key, value) -> InfoRow(key, value) }
            }
        }

        if (session.attributes.isNotEmpty()) {
            WebSection("Attributes") {
                session.attributes.forEach { (key, value) -> InfoRow(key, value) }
            }
        }

        // Shown for debugging, but no Copy button: the token never leaves the screen unmasked.
        WebSection(title = "Auth token") {
            if (session.authToken.isBlank()) {
                BugeyeText("None passed", BugeyeType.supporting, color = WebOnSurfaceMuted)
            } else {
                BugeyeText("Handed to the page by the host app.", BugeyeType.supporting, color = WebOnSurfaceMuted)
                VGap.H8()
                BugeyeText(session.authToken, BugeyeType.mono, overflow = TextOverflow.Visible)
            }
        }

        WebSection("Local storage (${session.localStorage.size})") {
            if (session.localStorage.isEmpty()) {
                BugeyeText("Nothing was injected.", BugeyeType.supporting, color = WebOnSurfaceMuted)
            } else {
                session.localStorage.forEachIndexed { index, entry ->
                    if (index > 0) Divider(modifier = Modifier.padding(vertical = 12.dp))
                    WebStorageEntry(entry) { copy(entry.label, Redactor.maskStorageValue(entry.text, entry.key)) }
                }
            }
        }

        WebSection("Navigation trail (${counted(session.pageLoads, "page load")})") {
            if (session.navigations.isEmpty()) {
                BugeyeText("The page never reported a navigation.", BugeyeType.supporting, color = WebOnSurfaceMuted)
            } else {
                session.navigationsForDisplay().forEach { navigation ->
                    Column(
                        modifier = Modifier.padding(vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BugeyeText(
                                navigation.phase.label,
                                BugeyeType.supportingStrong,
                                color = navigation.phase.color(),
                            )
                            BugeyeText(
                                webTimeFormat.format(Date(navigation.timestampMillis)),
                                BugeyeType.supporting.tnum,
                                color = WebOnSurfaceMuted,
                            )
                        }
                        BugeyeText(navigation.url, BugeyeType.mono, overflow = TextOverflow.Visible)
                    }
                }
            }
        }
    }
}

@Composable
private fun WebStorageEntry(entry: WebSession.StorageWrite, onCopy: () -> Unit) {
    val pretty = remember(entry.value) { entry.text.prettyJsonOrRaw() }
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                BugeyeText(
                    entry.label,
                    BugeyeType.bodyStrong,
                    color = if (entry.op ==
                        StorageOp.CLEAR
                    ) {
                        WebWarning
                    } else {
                        WebOnSurface
                    },
                )
                BugeyeText(
                    webTimeFormat.format(Date(entry.timestampMillis)),
                    BugeyeType.supporting.tnum,
                    color = WebOnSurfaceMuted,
                )
            }
            WebActionButton("Copy", onCopy)
        }
        BugeyeText(highlightJson(pretty), BugeyeType.mono, overflow = TextOverflow.Visible)
    }
}

@Composable
private fun WebSection(title: String, action: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(title = title, trailing = action)
        Card { content() }
    }
}

@Composable
private fun WebActionButton(text: String, onClick: () -> Unit) {
    BugeyeButton(text, onClick, style = ButtonStyle.Ghost, size = ButtonSize.Small)
}

@Composable
private fun WebEmptyState(title: String, detail: String) {
    EmptyState(Symbol.Public, title, detail)
}

/** Pretty-prints JSON values and leaves bare strings like `"1"` untouched. */
private fun String.prettyJsonOrRaw(): String {
    val trimmed = trim()
    return runCatching {
        when {
            trimmed.startsWith("{") -> SpecJson.text(JSONObject(trimmed), 2)
            trimmed.startsWith("[") -> SpecJson.text(JSONArray(trimmed), 2)
            else -> trimmed
        }
    }.getOrDefault(trimmed)
}

/** Splits the raw string, not `Uri`, so a malformed URL still shows what it carries. */
private fun String.queryParams(): List<Pair<String, String>> = substringAfter('?', "")
    .substringBefore('#')
    .split('&')
    .filter { it.isNotBlank() }
    .map { pair ->
        val key = pair.substringBefore('=')
        val value = pair.substringAfter('=', "")
        key to value
    }

private fun WebPhase.color(): Color = when (this) {
    WebPhase.STARTED -> WebAccent
    WebPhase.COMMITTED -> WebAccent
    WebPhase.FINISHED -> WebSuccess
    WebPhase.REDIRECTED -> WebOnSurfaceMuted
    WebPhase.BLOCKED -> WebError
    WebPhase.HISTORY_UPDATED -> WebWarning
    WebPhase.OPENED_EXTERNALLY -> WebWarning
}

private val webTimeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
private val webDateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

private val WebCard: Color get() = BugeyeTheme.colors.surface
private val WebOnSurface: Color get() = BugeyeTheme.colors.textPrimary
private val WebOnSurfaceMuted: Color get() = BugeyeTheme.colors.textSecondary
private val WebAccent: Color get() = BugeyeTheme.colors.accentText
private val WebSuccess: Color get() = BugeyeTheme.colors.successText
private val WebWarning: Color get() = BugeyeTheme.colors.warningText
private val WebError: Color get() = BugeyeTheme.colors.dangerText
