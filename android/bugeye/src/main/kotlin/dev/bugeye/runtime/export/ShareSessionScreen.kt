package dev.bugeye.runtime.export

import android.net.Network
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.bugeye.Bugeye
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.mocking.masked
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeField
import dev.bugeye.runtime.theme.BugeyeSwitch
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.Callout
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.tools.AppData
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ExportJob {
    private val cancelled = AtomicBoolean(false)
    val isCancelled: Boolean get() = cancelled.get()
    fun cancel() = cancelled.set(true)
}

@Composable
internal fun ShareSessionScreen() {
    val context = LocalContext.current
    val hub = BugeyeHub.instance
    if (hub == null) {
        EmptyState(Symbol.Error, "Bugeye not running", "The controller did not register.", tone = ToneKind.Danger)
        return
    }
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    val availability = AppSnapshot.availability
    val hasScreenshot = availability == ScreenshotAvailability.AVAILABLE
    // Off by default: a screenshot can show secrets and is never masked.
    var attachScreenshot by remember { mutableStateOf(false) }
    var includeSecrets by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    // The export in progress. Cancel marks it, so its result is dropped instead of opening a late chooser.
    var job by remember { mutableStateOf<ExportJob?>(null) }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    var waiting by remember { mutableStateOf<File?>(null) }
    val owner = context as? LifecycleOwner
    DisposableEffect(owner) {
        // Back on screen with a file waiting: the notice no longer applies, and Share sends it.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START && waiting != null &&
                errorText == OPEN_TO_FINISH_TEXT
            ) {
                errorText = null
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }
    fun visible() = owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true

    // The screenshot is dropped only once the chooser has really started.
    fun finish(file: File) {
        when (
            val result = finishSharing(visible()) {
                ExportSharing.start(context, file, "application/octet-stream")
            }
        ) {
            FinishResult.Launched -> {
                waiting = null
                AppSnapshot.discard()
            }

            FinishResult.WaitingForScreen -> {
                waiting = file
                errorText = OPEN_TO_FINISH_TEXT
            }

            is FinishResult.Failed -> {
                waiting = null
                errorText = result.text
            }
        }
    }

    fun share() {
        // Share again after waiting: the file is still there unless a sweep took it.
        waiting?.takeIf { it.exists() }?.let {
            errorText = null
            finish(it)
            return
        }
        waiting = null
        working = true
        errorText = null
        val current = ExportJob().also { job = it }
        val snapshot = SessionSnapshot.current(hub)
        val options = SessionExportOptions(notes = note, includeSecrets = includeSecrets)
        val withScreenshot = attachScreenshot && hasScreenshot
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    // The app's own values are read now, off the main thread, each within its 2 s.
                    val appData = AppData.collect(
                        hub.tools.board.value,
                        hub.toolRunner,
                        masked = !options.includeSecrets,
                    )
                    val exporter = SessionExporter(
                        app = SessionManifest.App.current(context),
                        device = SessionManifest.Device.current(),
                        outputDirectory = ExportFiles.directory(context),
                    )
                    exporter.export(
                        snapshot.copy(appData = appData),
                        options.copy(screenshotPng = if (withScreenshot) AppSnapshot.png() else null),
                        isCancelled = { current.isCancelled },
                    )
                }
            }
            val file = result.getOrNull()
            if (current.isCancelled) {
                file?.let { ExportFiles.discard(it, ExportFiles.directory(context)) }
                return@launch
            }
            working = false
            val failure = result.exceptionOrNull()
            when {
                failure is CancellationException -> Unit
                failure != null -> errorText = failure.exportFailureText()
                file != null -> finish(file)
            }
        }
    }

    val colors = BugeyeTheme.colors
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(
            rememberScrollState(),
        ).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Callout(
            symbol = Symbol.IosShare,
            tone = ToneKind.Accent,
            title = "One .bugeye file",
            message = "Network calls, events, crashes, WebView history, launch stats, flags and mock rules. " +
                "Crash messages and stack traces are the app’s own text and are not masked.",
        )

        BugeyeField(
            value = note,
            onValueChange = { note = it },
            label = "Note",
            placeholder = "What were you doing? (optional)",
            singleLine = false,
            minLines = 2,
        )

        ListCard {
            SwitchRow(
                title = "Attach screenshot",
                subtitle = when (availability) {
                    ScreenshotAvailability.AVAILABLE -> "Shows the screen as it was. Not masked."
                    ScreenshotAvailability.BLOCKED_BY_SECURE_WINDOW -> "This screen blocks screenshots."
                    ScreenshotAvailability.NONE -> "None available: taken when the tools open, dropped after an export."
                },
                checked = attachScreenshot && hasScreenshot,
                enabled = hasScreenshot && !working,
                onChange = { attachScreenshot = it },
                divider = true,
            )
            SwitchRow(
                title = "Include secrets",
                subtitle = "Tokens, cookies and passwords stay visible in the file.",
                checked = includeSecrets,
                enabled = !working,
                onChange = { includeSecrets = it },
                divider = false,
            )
        }
        if (includeSecrets) {
            Callout(
                symbol = Symbol.Warning,
                tone = ToneKind.Amber,
                title = "Secrets are NOT hidden",
                message = "Share this file only with people who may see them.",
            )
        }

        errorText?.let {
            Callout(Symbol.Error, ToneKind.Danger, "Couldn't share", it)
        }

        if (working) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(
                    color = colors.accentText,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(24.dp),
                )
                BugeyeText("Preparing…", BugeyeType.body, modifier = Modifier.weight(1f))
                BugeyeButton(
                    "Cancel",
                    onClick = {
                        job?.cancel()
                        working = false
                    },
                    style = ButtonStyle.Ghost,
                    size = ButtonSize.Small,
                )
            }
        } else {
            BugeyeButton(
                label = if (waiting != null) "Share now" else "Share",
                onClick = ::share,
                leading = Symbol.IosShare,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
    divider: Boolean,
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        trailing = { BugeyeSwitch(checked = checked, onCheckedChange = onChange, enabled = enabled) },
        chevron = false,
        divider = divider,
    )
}
