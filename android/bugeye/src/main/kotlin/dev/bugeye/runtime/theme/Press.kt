package dev.bugeye.runtime.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.delay

/**
 * A tappable surface that sinks a little while pressed (snappy, held at least 90 ms), or scales
 * for buttons. Reduced motion keeps the tap and drops the movement.
 */
internal fun Modifier.pressable(
    onClick: () -> Unit,
    role: Role = Role.Button,
    enabled: Boolean = true,
    sink: Float = 0.97f,
    button: Boolean = false,
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduced = rememberReducedMotion()
    val scale = remember { Animatable(1f) }
    LaunchedEffect(pressed, reduced) {
        when {
            reduced -> scale.snapTo(1f)

            pressed && button -> scale.animateTo(0.985f, tween(BugeyeMotion.BUTTON_PRESS, easing = BugeyeMotion.ease))

            pressed -> scale.animateTo(sink, BugeyeMotion.snappy())

            // Never pressed: nothing to settle, and a list that appears starts no animation per row.
            scale.value == 1f && scale.targetValue == 1f -> Unit

            else -> {
                delay(BugeyeMotion.MIN_PRESS_HOLD)
                if (button) {
                    scale.animateTo(1f, tween(BugeyeMotion.BUTTON_PRESS, easing = BugeyeMotion.ease))
                } else {
                    scale.animateTo(1f, BugeyeMotion.snappy())
                }
            }
        }
    }
    this
        .graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        }
        .clickable(
            interactionSource = source,
            indication = LocalIndication.current,
            enabled = enabled,
            role = role,
            onClick = onClick,
        )
}
