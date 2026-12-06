package dev.bugeye.runtime.network

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.bugeye.mocking.MockAction
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.export.ExportSharing
import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.runtime.theme.BodyText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.PillTabRow
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

@Composable
internal fun ExchangeDetailScreen(exchangeId: Long, onMockThisCall: () -> Unit) {
    // Collected because the response body is filled in after the call is first recorded.
    val exchanges by remember { BugeyeHub.instance?.traffic?.exchanges ?: MutableStateFlow(emptyList()) }
        .collectAsState()
    val exchange = exchanges.firstOrNull { it.id == exchangeId }

    if (exchange == null) {
        EmptyState(title = "Call no longer available", detail = "It aged out of the buffer.")
        return
    }

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val shareBinary: (String, ByteArray) -> Unit = { label, bytes ->
        scope.launch {
            val name = label.lowercase(Locale.ROOT).replace(' ', '-') + ".bin"
            ExportSharing.share(context, name, bytes, "application/octet-stream", masked = false)?.let {
                Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val copy: (String, String) -> Unit = { label, value ->
        clipboard.setText(AnnotatedString(value))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    var selectedTab by rememberSaveable { mutableIntStateOf(TAB_REQUEST) }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TitleText(text = exchange.statusLabel(), color = exchange.statusColor())
                HGap.W8()
                TitleText(
                    text = "${exchange.method} ${exchange.path}",
                    color = OnSurfaceColor,
                    modifier = Modifier.weight(1f),
                )
            }
            VGap.H4()
            CaptionText(text = exchange.url, color = OnSurfaceMutedColor)
            VGap.H8()

            CallActionBar(
                actions = listOf(
                    "Copy URL" to { copy("URL", Redactor.maskUrl(exchange.url)) },
                    "Copy cURL" to { copy("cURL", exchange.toCurlCommand()) },
                    "Send cURL" to { shareText(context, exchange.toCurlCommand()) },
                    "Copy unmasked" to { copy("Unmasked cURL", exchange.toCurlCommand(masked = false)) },
                ),
                primaryActions = listOf("Mock this call" to onMockThisCall),
            )

            exchange.mock?.let { mock ->
                VGap.H12()
                val rule = mock.ruleName.ifBlank { "unnamed" }
                CaptionText(
                    text = when (mock.action) {
                        MockAction.RESPOND -> "Served by mock rule \"$rule\" — never reached the network."
                        MockAction.FAIL -> "Failed by mock rule \"$rule\" — never reached the network."
                        MockAction.PASSTHROUGH -> "Matched mock rule \"$rule\", which let it through to the network."
                    },
                    color = WarningColor,
                )
            }
            if (exchange.redirectHop) {
                VGap.H8()
                CaptionText(text = "Redirect hop — the response that sent the call on.", color = OnSurfaceMutedColor)
            }
        }

        PillTabRow(
            tabs = listOf("Request", "Response"),
            selectedIndex = selectedTab,
            onSelect = { selectedTab = it },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            if (selectedTab == TAB_REQUEST) {
                Section("Summary") {
                    KeyValue("State", exchange.state.label())
                    KeyValue("Status", exchange.responseCode?.toString() ?: "—")
                    KeyValue("Message", exchange.responseMessage ?: "—")
                    KeyValue("Duration", "${exchange.durationMillis} ms")
                    if (exchange.timeToHeadersMillis != exchange.durationMillis) {
                        KeyValue("Time to headers", "${exchange.timeToHeadersMillis} ms")
                    }
                    KeyValue("Host", exchange.host)
                    exchange.error?.let { KeyValue("Error", it) }
                }
                Section(
                    "Request headers",
                    action = headerCopyAction(exchange.requestHeaders, "Request headers", copy),
                ) { HeaderList(exchange.requestHeaders) }
                Section("Request body") {
                    PayloadViewer(
                        exchange.requestBody,
                        "Request body",
                        exchange.requestHeader("content-type"),
                        copy,
                        shareBinary,
                    )
                }
            } else {
                Section(
                    "Response headers",
                    action = headerCopyAction(exchange.responseHeaders, "Response headers", copy),
                ) { HeaderList(exchange.responseHeaders) }
                Section("Response body") {
                    PayloadViewer(
                        exchange.responseBody,
                        "Response body",
                        exchange.responseHeader("content-type"),
                        copy,
                        shareBinary,
                    )
                }
            }
            VGap.H24()
        }
    }
}

private const val TAB_REQUEST = 0
private const val TAB_RESPONSE = 1

@Composable
internal fun Section(title: String, action: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    VGap.H16()
    Row(verticalAlignment = Alignment.CenterVertically) {
        SubtitleText(text = title, color = AccentColor, modifier = Modifier.weight(1f))
        action?.invoke()
    }
    VGap.H8()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = CardColor,
    ) {
        Column(modifier = Modifier.padding(12.dp)) { content() }
    }
}

private fun headerCopyAction(
    headers: List<Pair<String, String>>,
    label: String,
    copy: (String, String) -> Unit,
): (@Composable () -> Unit)? {
    if (headers.isEmpty()) return null
    return { ActionButton("Copy") { copy(label, Redactor.maskHeaders(headers).asHeaderText()) } }
}

private fun List<Pair<String, String>>.asHeaderText(): String = joinToString("\n") { "${it.first}: ${it.second}" }

@Composable
private fun HeaderList(headers: List<Pair<String, String>>) {
    if (headers.isEmpty()) {
        CaptionText(text = "None", color = OnSurfaceMutedColor)
        return
    }
    var revealed by rememberSaveable(headers) { mutableStateOf(emptyList<Int>()) }
    headers.forEachIndexed { index, (name, value) ->
        val sensitive = Redactor.isSensitiveName(name)
        val hidden = sensitive && index !in revealed
        val display = buildAnnotatedString {
            withStyle(SpanStyle(color = OnSurfaceMutedColor)) { append("$name: ") }
            append(if (hidden) Redactor.MASK else value)
        }
        Column(
            modifier = if (sensitive) {
                Modifier.fillMaxWidth().clickable { revealed = if (hidden) revealed + index else revealed - index }
            } else {
                Modifier
            },
        ) {
            CaptionText(text = display, color = OnSurfaceColor)
            if (hidden) CaptionText(text = "Tap to reveal", color = OnSurfaceMutedColor)
        }
    }
}

@Composable
internal fun KeyValue(key: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        CaptionText(text = key, color = OnSurfaceMutedColor, modifier = Modifier.weight(0.35f))
        CaptionText(text = value, color = OnSurfaceColor, modifier = Modifier.weight(0.65f))
    }
}

@Composable
private fun CallActionBar(
    actions: List<Pair<String, () -> Unit>>,
    primaryActions: List<Pair<String, () -> Unit>> = emptyList(),
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = ActionGroupColor,
    ) {
        Column(modifier = Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Rows of two with equal widths, so no button is left alone on a line.
            actions.chunked(2).forEach { rowActions ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    rowActions.forEach { (label, onClick) ->
                        ActionChip(text = label, onClick = onClick, modifier = Modifier.weight(1f))
                    }
                }
            }
            primaryActions.forEach { (label, onClick) ->
                ActionChip(
                    text = label,
                    onClick = onClick,
                    contentColor = BugeyeTheme.colors.accentText,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ActionChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = ActionChipColor,
    contentColor: Color = AccentColor,
) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
    ) {
        CaptionText(
            text = text,
            color = contentColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

@Composable
internal fun EmptyState(title: String, detail: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TitleText(text = title, color = OnSurfaceColor)
        VGap.H8()
        BodyText(text = detail, color = OnSurfaceMutedColor)
    }
}

private fun shareText(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, "Send cURL"))
}

/** The status code, or a marker while there is none yet. */
internal fun HttpExchange.statusLabel(): String = responseCode?.toString() ?: when (state) {
    HttpExchange.State.IN_FLIGHT -> "···"
    HttpExchange.State.FAILED -> "ERR"
    HttpExchange.State.COMPLETED -> "—"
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

internal val CardColor: Color get() = BugeyeTheme.colors.surface
private val ActionGroupColor: Color get() = BugeyeTheme.colors.surface
private val ActionChipColor: Color get() = BugeyeTheme.colors.subtle
internal val OnSurfaceColor: Color get() = BugeyeTheme.colors.textPrimary
internal val OnSurfaceMutedColor: Color get() = BugeyeTheme.colors.textSecondary
internal val AccentColor: Color get() = BugeyeTheme.colors.accentText
internal val SuccessColor: Color get() = BugeyeTheme.colors.successText
internal val WarningColor: Color get() = BugeyeTheme.colors.warningText
internal val ErrorColor: Color get() = BugeyeTheme.colors.dangerText
