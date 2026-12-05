package dev.bugeye.runtime.storage

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.TitleText

/**
 * Discards a store's contents, behind a confirmation.
 *
 * Confirmed rather than immediate because there is no undo: the buffers are the only copy of a
 * session's traffic and events, and a mis-tap while mid-investigation throws away exactly the
 * evidence being chased.
 */
@Composable
internal fun WipeDataButton(
    dialogTitle: String,
    dialogText: String,
    onConfirm: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }

    TextButton(onClick = { confirming = true }) {
        CaptionText(text = "Clear", color = ClearAccent)
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            containerColor = ClearCard,
            title = { TitleText(text = dialogTitle, color = ClearOnSurface) },
            text = { CaptionText(text = dialogText, color = ClearOnSurfaceMuted) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onConfirm()
                        confirming = false
                    }
                ) {
                    CaptionText(text = "Clear", color = ClearDanger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) {
                    CaptionText(text = "Cancel", color = ClearOnSurfaceMuted)
                }
            },
        )
    }
}

private val ClearCard: Color get() = BugeyeTheme.surfaceRaised
private val ClearOnSurface: Color get() = BugeyeTheme.textPrimary
private val ClearOnSurfaceMuted: Color get() = BugeyeTheme.textSecondary
private val ClearAccent: Color get() = BugeyeTheme.accent
private val ClearDanger: Color get() = BugeyeTheme.error