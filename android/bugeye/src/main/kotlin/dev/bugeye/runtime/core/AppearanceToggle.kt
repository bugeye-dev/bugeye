package dev.bugeye.runtime.core

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.bugeye.BugeyeAppearance
import dev.bugeye.runtime.theme.BugeyeRadius
import dev.bugeye.runtime.theme.BugeyeSpace
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.Icon
import dev.bugeye.runtime.theme.LocalThemeFade
import dev.bugeye.runtime.theme.Symbol

/** Sun/moon: a tap switches light and dark, a long press offers Auto, Light and Dark. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AppearanceToggle(modifier: Modifier = Modifier) {
    val colors = BugeyeTheme.colors
    val night = colors.night
    val fade = LocalThemeFade.current
    val haptics = LocalHapticFeedback.current
    var open by remember { mutableStateOf(false) }
    val choose: (BugeyeAppearance) -> Unit = { choice ->
        fade { BugeyeHub.instance?.chooseAppearance(choice) ?: BugeyeTheme.choose(choice) }
    }
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .size(BugeyeSpace.touch)
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = "Choose appearance",
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        open = true
                    },
                    onClick = { choose(if (night) BugeyeAppearance.Light else BugeyeAppearance.Dark) },
                )
                .semantics {
                    contentDescription = if (night) "Switch to light appearance" else "Switch to dark appearance"
                }
                .testTag(TOGGLE_TAG),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (night) Symbol.LightMode else Symbol.DarkMode, colors.textPrimary, size = 24.dp)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.surface,
            shape = RoundedCornerShape(BugeyeRadius.md),
            tonalElevation = 0.dp,
            shadowElevation = 8.dp,
        ) {
            BugeyeAppearance.entries.forEach { option ->
                val current = option == BugeyeTheme.chosen
                DropdownMenuItem(
                    text = { BugeyeText(option.name, BugeyeType.bodyStrong, color = colors.textPrimary, maxLines = 1) },
                    trailingIcon = if (current) {
                        { Icon(Symbol.Check, colors.accentText, size = 18.dp) }
                    } else {
                        null
                    },
                    modifier = Modifier.semantics { selected = current },
                    onClick = {
                        open = false
                        if (!current) choose(option)
                    },
                )
            }
        }
    }
}

internal const val TOGGLE_TAG = "bugeye.appearance"
