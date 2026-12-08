package dev.bugeye.runtime.network

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.mocking.MockAction
import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.formatDuration
import dev.bugeye.runtime.export.ExportSharing
import dev.bugeye.runtime.json.JsonDocument
import dev.bugeye.runtime.json.guideLevels
import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.Callout
import dev.bugeye.runtime.theme.Card
import dev.bugeye.runtime.theme.Copier
import dev.bugeye.runtime.theme.CopyButton
import dev.bugeye.runtime.theme.Divider
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.FooterBar
import dev.bugeye.runtime.theme.InfoCard
import dev.bugeye.runtime.theme.InfoRow
import dev.bugeye.runtime.theme.MenuItem
import dev.bugeye.runtime.theme.OverflowMenu
import dev.bugeye.runtime.theme.Screen
import dev.bugeye.runtime.theme.SectionHeader
import dev.bugeye.runtime.theme.StatCell
import dev.bugeye.runtime.theme.StatsStrip
import dev.bugeye.runtime.theme.StatusKind
import dev.bugeye.runtime.theme.StatusTile
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.Tabs
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.VGap
import dev.bugeye.runtime.theme.rememberCopier
import dev.bugeye.runtime.theme.rememberReducedMotion
import dev.bugeye.runtime.tools.CallActions
import dev.bugeye.runtime.tools.PrefillRequest
import dev.bugeye.runtime.tools.rememberCallActions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExchangeDetailScreen(
    exchangeId: Long,
    onBack: () -> Unit,
    onMockThisCall: () -> Unit,
    onCallAction: (PrefillRequest) -> Unit = {},
) {
    // Collected because the response body is filled in after the call is first recorded.
    val exchanges by remember { BugeyeHub.instance?.traffic?.exchanges ?: MutableStateFlow(emptyList()) }
        .collectAsState()
    val exchange = exchanges.firstOrNull { it.id == exchangeId }

    if (exchange == null) {
        Screen(title = "Call", onBack = onBack) {
            EmptyState(Symbol.Error, "Call no longer available", "It aged out of the buffer.", tone = ToneKind.Amber)
        }
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val callActions = rememberCallActions(exchange)
    val shareBinary: (String, ByteArray) -> Unit = { label, bytes ->
        scope.launch {
            val name = label.lowercase(Locale.ROOT).replace(' ', '-') + ".bin"
            ExportSharing.share(context, name, bytes, "application/octet-stream", masked = false)?.let {
                Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val copy = rememberCopier()

    var selectedTab by rememberSaveable { mutableIntStateOf(TAB_RESPONSE) }
    val list = rememberLazyListState()
    val requestView = rememberBodyView(exchange.requestBody)
    val responseView = rememberBodyView(exchange.responseBody)

    val shareMenu = listOf(
        MenuItem("Copy cURL", { copy("cURL", exchange.toCurlCommand()) }, Symbol.ContentCopy),
        MenuItem("Copy URL", { copy("URL", Redactor.maskUrl(exchange.url)) }, Symbol.Link),
        MenuItem(
            "Copy response",
            {
                exchange.responseBody.textOrNull()?.let {
                    val shown = JsonDocument.load(it).copyText
                    copy("Response", Redactor.maskBody(shown, exchange.responseHeader("content-type")))
                }
            },
            Symbol.ContentCopy,
            enabled = exchange.responseBody.textOrNull() != null,
        ),
        MenuItem("Share call", { shareText(context, scope, exchange.toCurlCommand()) }, Symbol.IosShare),
        MenuItem("Copy cURL, unmasked", {
            copy("Unmasked cURL", exchange.toCurlCommand(masked = false))
        }, Symbol.ContentCopy),
    )

    Screen(
        title = exchange.path,
        subtitle = "${exchange.method} · ${timeFormat.format(Date(exchange.startedAtMillis))}",
        onBack = onBack,
        actions = {
            OverflowMenu(
                shareMenu,
                symbol = if (copy.copied != null) Symbol.Check else Symbol.IosShare,
                description = "Share",
            )
        },
        // The keyboard is up only for Find, so the footer makes way for the body.
        footer = if (WindowInsets.isImeVisible) {
            null
        } else {
            {
                FooterBar {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        callActions.forEach { action ->
                            BugeyeButton(
                                action.title,
                                onClick = { onCallAction(PrefillRequest(action, CallActions.callInfo(exchange))) },
                                style = ButtonStyle.Outline,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        BugeyeButton("Mock this call", onMockThisCall, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
    ) {
        BoxWithConstraints {
            val levels = guideLevels(maxWidth - 56.dp, BugeyeType.code.fontSize.value)
            val selected = when (selectedTab) {
                TAB_REQUEST -> requestView
                TAB_RESPONSE -> responseView
                else -> null
            }
            FollowCurrentMatch(selected, list, levels, rememberReducedMotion())
            // A new tab starts at its top, under the tabs, rather than wherever the last one was scrolled to.
            LaunchedEffect(selectedTab) {
                if (list.firstVisibleItemIndex > TABS_INDEX) list.scrollToItem(TABS_INDEX)
            }
            SelectionContainer {
                LazyColumn(state = list, contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)) {
                    plainItem("header") { CallHeader(exchange) }
                    plainItem("callouts") { Callouts(exchange) }
                    plainItem("tabs") {
                        Tabs(
                            labels = listOf("Overview", "Request", "Response"),
                            selected = selectedTab,
                            onSelect = { selectedTab = it },
                            modifier = Modifier.padding(top = 16.dp),
                        )
                    }
                    when (selectedTab) {
                        TAB_OVERVIEW -> plainItem("overview") { Overview(exchange, Modifier.padding(top = 16.dp)) }

                        TAB_REQUEST -> {
                            payloadItems(
                                "request",
                                exchange.requestBody,
                                requestView,
                                "Request body",
                                exchange.requestHeader("content-type"),
                                copy,
                                levels,
                                firstIndex = TABS_INDEX + 1,
                                shareBinary,
                            )
                            plainItem("request-headers") {
                                HeadersSection(
                                    "Request headers",
                                    exchange.requestHeaders,
                                    copy,
                                    Modifier.padding(top = 16.dp),
                                )
                            }
                        }

                        else -> {
                            payloadItems(
                                "response",
                                exchange.responseBody,
                                responseView,
                                "Response body",
                                exchange.responseHeader("content-type"),
                                copy,
                                levels,
                                firstIndex = TABS_INDEX + 1,
                                shareBinary,
                            )
                            plainItem("response-headers") {
                                HeadersSection(
                                    "Response headers",
                                    exchange.responseHeaders,
                                    copy,
                                    Modifier.padding(top = 16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Items outside the body keep their old, unselectable text. */
private fun LazyListScope.plainItem(key: String, content: @Composable () -> Unit) {
    item(key = key) {
        DisableSelection { Box(modifier = Modifier.padding(horizontal = 16.dp)) { content() } }
    }
}

@Composable
private fun Callouts(exchange: HttpExchange) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        exchange.mock?.let { mock ->
            val rule = mock.ruleName.ifBlank { "unnamed" }
            Callout(
                symbol = Symbol.Rule,
                tone = ToneKind.Accent,
                title = if (mock.action == MockAction.PASSTHROUGH) "Matched a mock rule" else "Mocked",
                message = when (mock.action) {
                    MockAction.RESPOND -> "Served by mock rule \"$rule\". It never reached the network."
                    MockAction.FAIL -> "Failed by mock rule \"$rule\". It never reached the network."
                    MockAction.PASSTHROUGH -> "Matched mock rule \"$rule\", which let it through to the network."
                },
                modifier = Modifier.padding(top = 16.dp),
            )
        }
        exchange.error?.let {
            Callout(Symbol.Error, ToneKind.Danger, "The call threw", it, modifier = Modifier.padding(top = 16.dp))
        }
        exchange.hopLabel()?.let { label ->
            Callout(
                Symbol.Info,
                ToneKind.Blue,
                label,
                exchange.hopMessage(),
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}

private const val TABS_INDEX = 2

private const val TAB_OVERVIEW = 0
private const val TAB_REQUEST = 1
private const val TAB_RESPONSE = 2

/** Status tile, the status text and host, then Duration, Size and Time; tapping a stat shows its exact value. */
@Composable
private fun CallHeader(exchange: HttpExchange) {
    val colors = BugeyeTheme.colors
    val kind = exchange.tileKind()
    Card(padding = 14.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusTile(
                exchange.statusLabel(),
                kind,
                size = 48.dp,
                inFlight = exchange.state == HttpExchange.State.IN_FLIGHT,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BugeyeText(exchange.statusTitle(), BugeyeType.titleLarge, maxLines = 1)
                BugeyeText(exchange.host, BugeyeType.supporting, color = colors.textSecondary, maxLines = 1)
            }
        }
        VGap.H12()
        val size = exchange.responseSizeBytes()
        StatsStrip(
            cells = listOf(
                StatCell(
                    formatDuration(exchange.durationMillis),
                    "Duration",
                    String.format(Locale.US, "%,d ms", exchange.durationMillis),
                    weight = 1.5f,
                ),
                StatCell(
                    size?.let(::formatSize) ?: "—",
                    "Size",
                    size?.let {
                        String.format(Locale.US, "%,d bytes", it)
                    },
                ),
                StatCell(
                    timeFormat.format(Date(exchange.startedAtMillis)),
                    "Time",
                    isoFormat().format(Date(exchange.startedAtMillis)).let { it.dropLast(2) + ':' + it.takeLast(2) },
                ),
            ),
            onSubtle = true,
        )
    }
}

private fun isoFormat() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)

internal fun formatSize(bytes: Long): String = when {
    bytes < 1_024 -> "$bytes B"
    bytes < 1_048_576 -> String.format(Locale.US, "%.1f KB", bytes / 1_024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
}

private fun HttpExchange.responseSizeBytes(): Long? = when (val b = responseBody) {
    is BodyCapture.Absent -> 0L
    is BodyCapture.Captured -> b.byteCount
    is BodyCapture.Truncated -> b.byteCount
    is BodyCapture.Incomplete -> b.byteCount
    is BodyCapture.Binary -> b.byteCount
    is BodyCapture.TooLarge -> b.byteCount
    else -> null
}

private fun HttpExchange.statusTitle(): String = when {
    reasonPhrase() != null -> reasonPhrase().orEmpty()
    error != null -> "Request failed"
    state == HttpExchange.State.IN_FLIGHT -> "In flight"
    else -> state.label()
}

@Composable
private fun Overview(exchange: HttpExchange, modifier: Modifier = Modifier) {
    InfoCard(modifier) {
        InfoRow("URL", exchange.url, mono = true, copyable = true)
        InfoRow("Method", exchange.method)
        InfoRow("State", exchange.state.label())
        InfoRow(
            "Status",
            listOfNotNull(exchange.responseCode?.toString(), exchange.reasonPhrase()).joinToString(" ").ifBlank {
                "—"
            },
        )
        InfoRow("Duration", "${exchange.durationMillis} ms")
        if (exchange.timeToHeadersMillis != exchange.durationMillis) {
            InfoRow("To headers", "${exchange.timeToHeadersMillis} ms")
        }
        InfoRow("Host", exchange.host, divider = false)
    }
}

@Composable
private fun HeadersSection(
    title: String,
    headers: List<Pair<String, String>>,
    copy: Copier,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(
            title = title,
            trailing = headerCopyAction(headers, title, copy),
        )
        InfoCard {
            if (headers.isEmpty()) {
                BugeyeText(
                    "None",
                    BugeyeType.supporting,
                    color = BugeyeTheme.colors.textSecondary,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                var revealed by rememberSaveable(headers) { mutableStateOf(emptyList<Int>()) }
                headers.forEachIndexed { index, (name, value) ->
                    val sensitive = Redactor.isSensitiveName(name)
                    val hidden = sensitive && index !in revealed
                    Column(
                        modifier = if (sensitive) {
                            Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                revealed =
                                    if (hidden) revealed + index else revealed - index
                            }
                        } else {
                            Modifier
                        },
                    ) {
                        HeaderRow(
                            name,
                            if (hidden) Redactor.MASK + "  Tap to reveal" else value,
                            divider = index < headers.lastIndex,
                        )
                    }
                }
            }
        }
    }
}

/** A name breaks only after a hyphen; one that still doesn't fit the key column goes above its value. */
@Composable
private fun HeaderRow(name: String, value: String, divider: Boolean) {
    val colors = BugeyeTheme.colors
    val measurer = rememberTextMeasurer()
    val style = BugeyeType.supporting
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val keyWidth = with(LocalDensity.current) { 104.dp.roundToPx() }
        val fullWidth = constraints.maxWidth
        val (keyed, full) = remember(name, style, keyWidth, fullWidth) {
            val width = { text: String -> measurer.measure(text, style, softWrap = false).size.width }
            breakAfterHyphens(name, keyWidth, width) to breakAfterHyphens(name, fullWidth, width)
        }
        Column(modifier = Modifier.fillMaxWidth()) {
            if (keyed != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BugeyeText(keyed, style, color = colors.textSecondary, modifier = Modifier.width(104.dp))
                    HeaderValue(value, Modifier.weight(1f))
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    BugeyeText(full ?: name, style, color = colors.textSecondary)
                    HeaderValue(value, Modifier.fillMaxWidth())
                }
            }
            if (divider) Divider()
        }
    }
}

@Composable
private fun HeaderValue(value: String, modifier: Modifier) =
    BugeyeText(value, BugeyeType.mono, modifier = modifier, overflow = TextOverflow.Visible)

/** [name] with a line break after hyphens wherever the next part would pass [maxWidth], or null if a part can't fit. */
internal fun breakAfterHyphens(name: String, maxWidth: Int, width: (String) -> Int): String? {
    val parts = Regex("[^-]*-+|[^-]+$").findAll(name).map { it.value }.toList()
    if (parts.any { width(it) > maxWidth }) return null
    val lines = mutableListOf<String>()
    for (part in parts) {
        val last = lines.lastOrNull()
        if (last != null && width(last + part) <= maxWidth) lines[lines.lastIndex] = last + part else lines += part
    }
    return lines.joinToString("\n")
}

@Composable
internal fun Section(title: String, action: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    VGap.H16()
    SectionHeader(title = title, trailing = action)
    VGap.H8()
    Card { content() }
}

private fun headerCopyAction(
    headers: List<Pair<String, String>>,
    label: String,
    copy: Copier,
): (@Composable () -> Unit)? {
    if (headers.isEmpty()) return null
    return {
        CopyButton(copy.copied == label) { copy(label, Redactor.maskHeaders(headers).asHeaderText()) }
    }
}

private fun List<Pair<String, String>>.asHeaderText(): String = joinToString("\n") { "${it.first}: ${it.second}" }

@Composable
internal fun KeyValue(key: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        BugeyeText(key, BugeyeType.supporting, color = OnSurfaceMutedColor, modifier = Modifier.weight(0.35f))
        BugeyeText(
            value,
            BugeyeType.supporting,
            color = OnSurfaceColor,
            modifier = Modifier.weight(0.65f),
            overflow = TextOverflow.Visible,
        )
    }
}

/** Text over the intent limit goes out as a file, since a big extra overflows the binder. */
private fun shareText(context: Context, scope: CoroutineScope, text: String) {
    if (text.length > SHARE_TEXT_LIMIT) {
        scope.launch {
            ExportSharing.share(context, "call.txt", text.toByteArray(Charsets.UTF_8), "text/plain")?.let {
                Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            }
        }
        return
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    try {
        context.startActivity(Intent.createChooser(intent, "Send cURL"))
    } catch (_: RuntimeException) {
        Toast.makeText(context, "No app can receive the call.", Toast.LENGTH_SHORT).show()
    }
}

private const val SHARE_TEXT_LIMIT = 100_000

/** What made the client follow up, for a hop: a redirect, an auth retry or another retry. */
internal fun HttpExchange.hopLabel(): String? {
    if (!redirectHop) return null
    val code = responseCode ?: return "Retry"
    return when (code) {
        in 300..399 -> "Redirect $code"
        401 -> "Auth retry $code"
        407 -> "Proxy auth $code"
        else -> "Retry $code"
    }
}

private fun HttpExchange.hopMessage(): String = when (responseCode) {
    in 300..399 -> "The response that sent the call on."
    401 -> "The server asked for credentials, and the call was sent again with them."
    407 -> "The proxy asked for credentials, and the call was sent again with them."
    else -> "The client sent the call again after this response."
}

/** The status code, or a marker. Blank in flight, even once headers bring a code, so the code rolls in when it lands. */
internal fun HttpExchange.statusLabel(): String = when {
    state == HttpExchange.State.IN_FLIGHT -> ""
    responseCode != null -> responseCode.toString()
    state == HttpExchange.State.FAILED -> "ERR"
    else -> "—"
}

/** The status tile's fill: neutral while in flight, then the call's colour. */
internal fun HttpExchange.tileKind(): StatusKind = when {
    state == HttpExchange.State.IN_FLIGHT -> StatusKind.Neutral
    isFailure -> StatusKind.Failed
    isMocked -> StatusKind.Mocked
    else -> StatusKind.Neutral
}

internal enum class StatusTone { SUCCESS, NEUTRAL, WARNING, ERROR }

/** 2xx succeeded, 3xx and unfinished calls are neutral, 4xx warns, and 5xx or a transport failure is an error. */
internal fun HttpExchange.statusTone(): StatusTone {
    val code = responseCode
    return when {
        error != null -> StatusTone.ERROR
        code == null -> if (state == HttpExchange.State.FAILED) StatusTone.ERROR else StatusTone.NEUTRAL
        code in 200..299 -> StatusTone.SUCCESS
        code in 400..499 -> StatusTone.WARNING
        code >= 500 -> StatusTone.ERROR
        else -> StatusTone.NEUTRAL
    }
}

/** The one colour mapping for the list row and the detail header. */
internal fun HttpExchange.statusColor(): Color = when (statusTone()) {
    StatusTone.SUCCESS -> SuccessColor
    StatusTone.NEUTRAL -> OnSurfaceMutedColor
    StatusTone.WARNING -> WarningColor
    StatusTone.ERROR -> ErrorColor
}

internal fun HttpExchange.State.label(): String = when (this) {
    HttpExchange.State.IN_FLIGHT -> "In flight"
    HttpExchange.State.COMPLETED -> "Completed"
    HttpExchange.State.FAILED -> "Failed"
}

internal val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
internal val minuteFormat = SimpleDateFormat("HH:mm", Locale.US)

internal val CardColor: Color get() = BugeyeTheme.colors.surface
internal val OnSurfaceColor: Color get() = BugeyeTheme.colors.textPrimary
internal val OnSurfaceMutedColor: Color get() = BugeyeTheme.colors.textSecondary
internal val AccentColor: Color get() = BugeyeTheme.colors.accentText
internal val SuccessColor: Color get() = BugeyeTheme.colors.successText
internal val WarningColor: Color get() = BugeyeTheme.colors.warningText
internal val ErrorColor: Color get() = BugeyeTheme.colors.dangerText
