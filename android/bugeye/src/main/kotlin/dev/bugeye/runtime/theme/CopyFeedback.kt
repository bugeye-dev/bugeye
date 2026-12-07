package dev.bugeye.runtime.theme

import android.widget.Toast
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Remembers what was copied last, so the control that did it can show a check for a moment. */
internal class Copier(
    private val scope: CoroutineScope,
    private val write: (String) -> Unit,
    private val confirm: () -> Unit = {},
    private val holdMillis: Long = BugeyeMotion.COPIED_HOLD_MS,
) {
    /** The key of the copy still showing its check, or null. */
    var copied: String? by mutableStateOf(null)
        private set

    private var reset: Job? = null

    /** Puts [value] on the clipboard and marks [key] as copied until the hold is over. */
    operator fun invoke(key: String, value: String) {
        write(value)
        confirm()
        copied = key
        reset?.cancel()
        reset = scope.launch {
            delay(holdMillis)
            copied = null
        }
    }
}

internal const val CLIPBOARD_CHAR_LIMIT = 100_000

internal const val CLIPBOARD_CUT_NOTE = "Copied the first 100 KB; use Share for the full body"

/** A huge clip can overflow the binder and kill the process, so cut it and keep failures in here. */
internal fun writeClip(text: String, set: (String) -> Unit, note: (String) -> Unit) {
    val cut = text.length > CLIPBOARD_CHAR_LIMIT
    try {
        set(if (cut) text.take(CLIPBOARD_CHAR_LIMIT) else text)
    } catch (_: Exception) {
        return
    }
    if (cut) note(CLIPBOARD_CUT_NOTE)
}

@Composable
internal fun rememberClipWriter(): (String) -> Unit {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    return remember(clipboard, context) {
        { text ->
            writeClip(
                text,
                set = { clipboard.setText(AnnotatedString(it)) },
                note = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() },
            )
        }
    }
}

@Composable
internal fun rememberCopier(): Copier {
    val write = rememberClipWriter()
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    return remember(write, haptic, scope) {
        Copier(
            scope,
            write = write,
            confirm = { haptic.performHapticFeedback(HapticFeedbackType.Confirm) },
        )
    }
}

/** Fade and a small scale in, a quicker fade out; only a fade when motion is reduced. */
internal fun copySwap(reduced: Boolean): ContentTransform {
    val grow = if (reduced) {
        EnterTransition.None
    } else {
        scaleIn(
            initialScale = 0.85f,
            animationSpec = BugeyeMotion.spatialFast(),
        )
    }
    val enter = fadeIn(BugeyeMotion.fadeIn()) + grow
    return enter togetherWith fadeOut(BugeyeMotion.fadeOut())
}

/** The Ghost "Copy" button: a check and "Copied" while [copied]. */
@Composable
internal fun CopyButton(copied: Boolean, modifier: Modifier = Modifier, label: String = "Copy", onCopy: () -> Unit) {
    val reduced = rememberReducedMotion()
    BugeyeButton(
        label = if (copied) "Copied" else label,
        onClick = onCopy,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = ButtonStyle.Ghost,
        size = ButtonSize.Small,
        leading = if (copied) Symbol.Check else null,
        swap = { copySwap(reduced) },
    )
}
