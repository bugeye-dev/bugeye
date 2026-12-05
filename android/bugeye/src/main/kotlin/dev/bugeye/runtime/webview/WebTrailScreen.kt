package dev.bugeye.runtime.webview

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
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
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.network.highlightJson
import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.runtime.storage.WipeDataButton
import dev.bugeye.runtime.theme.BodyText
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.LabelText
import dev.bugeye.runtime.theme.SearchBarShape
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import dev.bugeye.webview.WebVisit

/**
 * The WebView trail: every WebView the host handed a URL to, with the data it injected.
 *
 * Many web screens are a one-way hand-off (a built URL, a cookie and a few `localStorage` keys)
 * and none of it is visible once the page takes over. These two screens are the record of that
 * hand-off.
 */
@Composable
internal fun WebTrailScreen(onSelect: (Long) -> Unit) {
    val store = BugeyeHub.instance?.webTrail
    if (store == null) {
        WebEmptyState("Bugeye not running", "The controller did not register.")
        return
    }

    val sessions by store.sessions.collectAsState()
    var query by remember { mutableStateOf("") }

    val filtered = remember(sessions, query) {
        if (query.isBlank()) {
            sessions
        } else {
            sessions.filter { session ->
                session.title.contains(query, true) ||
                    session.loadedUrl.contains(query, true) ||
                    session.localStorage.any {
                        it.key.contains(query, true) || it.value.contains(query, true)
                    }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        WebSearchField(query) { query = it }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CaptionText(
                text = "${filtered.size} of ${sessions.size} visits · last 20 · persisted",
                color = WebOnSurfaceMuted,
                modifier = Modifier.weight(1f),
            )
            WipeDataButton(
                dialogTitle = "Clear WebView trail?",
                dialogText = "Discards all ${sessions.size} sessions and deletes the file they are " +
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
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(filtered, key = { it.id }) { session ->
                WebSessionRow(session) { onSelect(session.id) }
            }
        }
    }
}

@Composable
private fun WebSessionRow(session: WebVisit, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SubtitleText(
                text = session.title.ifBlank { "(no title)" },
                color = WebOnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            session.attributes.filterValues { it == "true" }.keys.forEach { name ->
                HGap.W8()
                WebBadge(text = name, color = WebWarning)
            }
        }
        VGap.H4()
        CaptionText(
            text = session.loadedUrl,
            color = WebOnSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        VGap.H4()
        CaptionText(
            text = "${webTimeFormat.format(Date(session.timestampMillis))}  ·  " +
                "${session.localStorage.size} storage writes  ·  " +
                "${session.navigations.size} navigations",
            color = WebOnSurfaceMuted,
        )
    }
}

@Composable
internal fun WebVisitDetailScreen(sessionId: Long) {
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
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TitleText(
                text = session.title.ifBlank { "(no title)" },
                color = WebOnSurface,
                modifier = Modifier.weight(1f),
            )
            WebActionButton("Copy JSON") { copy("Session JSON", session.toShareableJson(masked = true)) }
            WebActionButton("Copy unmasked") {
                copy("Unmasked session JSON", session.toShareableJson(masked = false))
            }
        }
        VGap.H4()
        CaptionText(
            text = webDateFormat.format(Date(session.timestampMillis)),
            color = WebOnSurfaceMuted,
        )

        WebSection(
            title = "Loaded URL",
            action = { WebActionButton("Copy") { copy("URL", session.loadedUrl) } },
        ) {
            CaptionText(text = session.loadedUrl, color = WebOnSurface)
            if (session.requestedUrl != session.loadedUrl) {
                VGap.H8()
                CaptionText(text = "Before the host appended its own params:", color = WebOnSurfaceMuted)
                VGap.H4()
                CaptionText(text = session.requestedUrl, color = WebOnSurfaceMuted)
            }
        }

        val queryParams = remember(session.loadedUrl) { session.loadedUrl.queryParams() }
        if (queryParams.isNotEmpty()) {
            WebSection("Query params (${queryParams.size})") {
                queryParams.forEach { (key, value) -> WebKeyValue(key, value) }
            }
        }

        if (session.attributes.isNotEmpty()) {
            WebSection("Attributes") {
                session.attributes.forEach { (key, value) -> WebKeyValue(key, value) }
            }
        }

        WebSection(
            title = "Auth token",
            action = { WebActionButton("Copy") { copy("Auth token", session.authToken) } },
        ) {
            if (session.authToken.isBlank()) {
                CaptionText(text = "None passed", color = WebOnSurfaceMuted)
            } else {
                CaptionText(
                    text = "Handed to the page by the host app.",
                    color = WebOnSurfaceMuted,
                )
                VGap.H8()
                CaptionText(text = session.authToken, color = WebOnSurface)
            }
        }

        WebSection("Local storage (${session.localStorage.size})") {
            if (session.localStorage.isEmpty()) {
                CaptionText(text = "Nothing was injected.", color = WebOnSurfaceMuted)
            } else {
                session.localStorage.forEachIndexed { index, entry ->
                    if (index > 0) VGap.H12()
                    WebStorageEntry(entry) { copy(entry.key, entry.value) }
                }
            }
        }

        WebSection("Navigation trail (${session.navigations.size})") {
            if (session.navigations.isEmpty()) {
                CaptionText(text = "The page never reported a navigation.", color = WebOnSurfaceMuted)
            } else {
                session.navigations.forEach { navigation ->
                    Row(modifier = Modifier.padding(vertical = 3.dp)) {
                        CaptionText(
                            text = navigation.phase.label(),
                            color = navigation.phase.color(),
                            modifier = Modifier.weight(0.28f),
                        )
                        Column(modifier = Modifier.weight(0.72f)) {
                            CaptionText(text = navigation.url, color = WebOnSurface)
                            CaptionText(
                                text = webTimeFormat.format(Date(navigation.timestampMillis)),
                                color = WebOnSurfaceMuted,
                            )
                        }
                    }
                }
            }
        }
        VGap.H24()
    }
}

@Composable
private fun WebStorageEntry(
    entry: WebVisit.LocalStorageEntry,
    onCopy: () -> Unit,
) {
    val pretty = remember(entry.value) { entry.value.prettyJsonOrRaw() }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LabelText(
                text = entry.key,
                color = if (entry.key == WebVisit.CLEAR_KEY) WebWarning else WebAccent,
                modifier = Modifier.weight(1f),
            )
            CaptionText(
                text = webTimeFormat.format(Date(entry.timestampMillis)),
                color = WebOnSurfaceMuted,
            )
            WebActionButton("Copy", onCopy)
        }
        CaptionText(text = highlightJson(pretty), color = WebOnSurface)
    }
}

@Composable
private fun WebSearchField(query: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        shape = SearchBarShape,
        placeholder = { CaptionText(text = "Search url, title or storage", color = WebOnSurfaceMuted) },
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = WebOnSurface,
            unfocusedTextColor = WebOnSurface,
            cursorColor = BugeyeTheme.accent,
            focusedBorderColor = BugeyeTheme.accent,
            unfocusedBorderColor = BugeyeTheme.accent,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun WebSection(
    title: String,
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    VGap.H16()
    Row(verticalAlignment = Alignment.CenterVertically) {
        SubtitleText(text = title, color = WebAccent, modifier = Modifier.weight(1f))
        action?.invoke()
    }
    VGap.H8()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = WebCard,
    ) {
        Column(modifier = Modifier.padding(12.dp)) { content() }
    }
}

@Composable
private fun WebBadge(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(6.dp), color = WebCard) {
        CaptionText(
            text = text,
            color = color,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun WebActionButton(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        CaptionText(text = text, color = WebAccent)
    }
}

@Composable
private fun WebKeyValue(key: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
    ) {
        CaptionText(text = key, color = WebOnSurfaceMuted, modifier = Modifier.weight(0.4f))
        CaptionText(text = value, color = WebOnSurface, modifier = Modifier.weight(0.6f))
    }
}

@Composable
private fun WebEmptyState(title: String, detail: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TitleText(text = title, color = WebOnSurface)
        VGap.H8()
        BodyText(text = detail, color = WebOnSurfaceMuted)
    }
}

/**
 * Pretty-prints a stored value when it is JSON, and returns it untouched when it is not — the
 * injected values are a mix of JSON payloads and bare strings like `"1"` or `"onboard-intro"`.
 */
private fun String.prettyJsonOrRaw(): String {
    val trimmed = trim()
    return runCatching {
        when {
            trimmed.startsWith("{") -> JSONObject(trimmed).toString(2)
            trimmed.startsWith("[") -> JSONArray(trimmed).toString(2)
            else -> trimmed
        }
    }.getOrDefault(trimmed)
}

/** Split on the raw string rather than `Uri`, so a malformed URL still shows what it carries. */
private fun String.queryParams(): List<Pair<String, String>> =
    substringAfter('?', "")
        .substringBefore('#')
        .split('&')
        .filter { it.isNotBlank() }
        .map { pair ->
            val key = pair.substringBefore('=')
            val value = pair.substringAfter('=', "")
            key to value
        }

/**
 * A self-contained JSON dump of one session, for pasting into a bug report / chat. With [masked],
 * the token, payload and sensitive keys and URL parameters are replaced by a mask.
 */
private fun WebVisit.toShareableJson(masked: Boolean): String {
    fun url(value: String) = if (masked) Redactor.maskUrl(value) else value
    return JSONObject().apply {
        put("title", title)
        put("when", webDateFormat.format(Date(timestampMillis)))
        put("requestedUrl", url(requestedUrl))
        put("loadedUrl", url(loadedUrl))
        put(
            "attributes",
            JSONObject(
                if (masked) {
                    attributes.mapValues { (key, value) ->
                        if (Redactor.isSensitiveKey(key)) Redactor.MASK else value
                    }
                } else {
                    attributes
                }
            )
        )
        put("authToken", if (masked && authToken.isNotBlank()) Redactor.MASK else authToken)
        val payload = payload
        put(
            "payload",
            when {
                payload == null -> JSONObject.NULL
                !masked -> payload
                else -> Redactor.maskJsonOrNull(payload) ?: Redactor.MASK
            },
        )
        put(
            "localStorage",
            JSONObject().apply {
                localStorage.forEach { entry ->
                    put(
                        entry.key,
                        when {
                            !masked -> entry.value
                            Redactor.isSensitiveKey(entry.key) -> Redactor.MASK
                            else -> Redactor.maskJson(entry.value)
                        },
                    )
                }
            }
        )
        put(
            "navigations",
            JSONArray().apply {
                navigations.forEach {
                    put("${webTimeFormat.format(Date(it.timestampMillis))} ${it.phase.name} ${url(it.url)}")
                }
            }
        )
    }.toString(2)
}

private fun WebVisit.Phase.label(): String = when (this) {
    WebVisit.Phase.STARTED -> "started"
    WebVisit.Phase.FINISHED -> "finished"
    WebVisit.Phase.REDIRECT -> "redirect"
    WebVisit.Phase.BLOCKED -> "blocked"
    WebVisit.Phase.HISTORY -> "history"
}

private fun WebVisit.Phase.color(): Color = when (this) {
    WebVisit.Phase.STARTED -> WebAccent
    WebVisit.Phase.FINISHED -> WebSuccess
    WebVisit.Phase.REDIRECT -> WebOnSurfaceMuted
    WebVisit.Phase.BLOCKED -> WebError
    WebVisit.Phase.HISTORY -> WebWarning
}

private val webTimeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
private val webDateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

private val WebCard: Color get() = BugeyeTheme.surfaceRaised
private val WebOnSurface: Color get() = BugeyeTheme.textPrimary
private val WebOnSurfaceMuted: Color get() = BugeyeTheme.textSecondary
private val WebAccent: Color get() = BugeyeTheme.accent
private val WebSuccess: Color get() = BugeyeTheme.success
private val WebWarning: Color get() = BugeyeTheme.warning
private val WebError: Color get() = BugeyeTheme.error