package dev.bugeye.runtime.storage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeConfirmDialog
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.Symbol

@Composable
internal fun WipeDataButton(dialogTitle: String, dialogText: String, onConfirm: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }

    BugeyeButton(
        label = "Clear",
        onClick = { confirming = true },
        style = ButtonStyle.Ghost,
        size = ButtonSize.Small,
        leading = Symbol.Delete,
    )
    if (confirming) WipeDataDialog(dialogTitle, dialogText, onConfirm = onConfirm, onDismiss = { confirming = false })
}

/** The confirmation alone, for screens that open it from a menu. */
@Composable
internal fun WipeDataDialog(title: String, text: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    BugeyeConfirmDialog(
        title = title,
        message = text,
        confirmLabel = "Clear",
        onConfirm = {
            onConfirm()
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}
