package dev.bugeye.runtime.export

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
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
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.theme.BodyText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.SearchBarShape
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap
import dev.bugeye.runtime.theme.searchFieldColors
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Whether the person walked away from an export before it finished. */
internal class ExportJob {
    private val cancelled = AtomicBoolean(false)
    val isCancelled: Boolean get() = cancelled.get()
    fun cancel() = cancelled.set(true)
}

/** "Share session": a note, two switches, and Share. */
@Composable
internal fun ShareSessionScreen() {
    val context = LocalContext.current
    val hub = BugeyeHub.instance
    if (hub == null) {
        CaptionText(text = "Bugeye not running", color = BugeyeTheme.textSecondary, modifier = Modifier.padding(20.dp))
        return
    }
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    // Read on every composition: a capture or an export changes what is available.
    val availability = AppSnapshot.availability
    val hasScreenshot = availability == ScreenshotAvailability.AVAILABLE
    var attachScreenshot by remember { mutableStateOf(true) }
    var includeSecrets by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    // The export in progress. Cancel marks it, so its result is dropped instead of opening a late chooser.
    var job by remember { mutableStateOf<ExportJob?>(null) }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    // A finished export that could not be handed to the chooser because the tools were not visible.
    var waiting by remember { mutableStateOf<File?>(null) }
    val owner = context as? LifecycleOwner
    DisposableEffect(owner) {
        // Back on screen with a file waiting: the notice no longer applies, and Share sends it.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START && waiting != null && errorText == OPEN_TO_FINISH_TEXT) errorText = null
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }
    fun visible() = owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true

    // Hands [file] to the chooser if the tools are visible; otherwise keeps it and says so. The
    // screenshot is dropped only once the chooser has really started.
    fun finish(file: File) {
        when (val result = finishSharing(visible()) { ExportSharing.start(context, file, "application/octet-stream") }) {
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
                    val exporter = SessionExporter(
                        app = SessionManifest.App.current(context),
                        device = SessionManifest.Device.current(),
                        outputDirectory = ExportFiles.directory(context),
                    )
                    exporter.export(
                        snapshot,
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        TitleText(text = "Share session", color = BugeyeTheme.textPrimary)
        VGap.H8()
        CaptionText(
            text = "Bundles network calls, events, crashes, web history, launch timing, flags and mock rules into one .bugeye file.",
            color = BugeyeTheme.textSecondary,
        )
        VGap.H4()
        CaptionText(
            text = "Crash messages and stack traces are the app’s own text and are not masked.",
            color = BugeyeTheme.textSecondary,
        )
        VGap.H16()

        SubtitleText(text = "Note", color = BugeyeTheme.textPrimary)
        VGap.H6()
        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            shape = SearchBarShape,
            colors = searchFieldColors(),
            placeholder = { CaptionText(text = "What were you doing? (optional)", color = BugeyeTheme.textSecondary) },
            modifier = Modifier.fillMaxWidth(),
        )
        VGap.H16()

        SwitchRow(
            title = "Attach screenshot",
            checked = attachScreenshot && hasScreenshot,
            enabled = hasScreenshot && !working,
            onChange = { attachScreenshot = it },
        )
        CaptionText(
            text = when (availability) {
                ScreenshotAvailability.AVAILABLE -> "Shows the screen as it was. Not masked."
                ScreenshotAvailability.BLOCKED_BY_SECURE_WINDOW -> "This screen blocks screenshots."
                ScreenshotAvailability.NONE ->
                    "No screenshot of the app is available: it is taken when the tools open and dropped after an export."
            },
            color = BugeyeTheme.textSecondary,
        )
        VGap.H12()

        SwitchRow(title = "Include secrets", checked = includeSecrets, enabled = !working, onChange = { includeSecrets = it })
        if (includeSecrets) {
            CaptionText(
                text = "Tokens, cookies and passwords are NOT hidden in this file. Share it only with people who may see them.",
                color = BugeyeTheme.warning,
            )
        }
        VGap.H16()

        errorText?.let {
            CaptionText(text = it, color = BugeyeTheme.error)
            VGap.H12()
        }

        if (working) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                CircularProgressIndicator(color = BugeyeTheme.accent, modifier = Modifier.padding(4.dp))
                HGap.W12()
                BodyText(text = "Preparing…", color = BugeyeTheme.textPrimary, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    job?.cancel()
                    working = false
                }) {
                    CaptionText(text = "Cancel", color = BugeyeTheme.accent)
                }
            }
        } else {
            Button(
                onClick = ::share,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = BugeyeTheme.accent, contentColor = BugeyeTheme.onAccent),
                modifier = Modifier.fillMaxWidth(),
            ) {
                SubtitleText(text = if (waiting != null) "Share now" else "Share", color = BugeyeTheme.onAccent)
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SubtitleText(text = title, color = BugeyeTheme.textPrimary, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

