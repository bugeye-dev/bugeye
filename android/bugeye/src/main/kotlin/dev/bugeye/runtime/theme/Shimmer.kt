package dev.bugeye.runtime.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription

/** A soft lighter band sweeping across while [active]; static under reduced motion. Reads [label]. */
internal fun Modifier.shimmer(active: Boolean, label: String = "In flight"): Modifier = if (!active) {
    this
} else {
    composed {
        val reduced = rememberReducedMotion()
        val phase = if (reduced) null else shimmerPhase()
        // White peaks at 70 % on the light tile; the dark tile needs far less to read.
        val band = Color.White.copy(alpha = if (BugeyeTheme.colors.night) DARK_PEAK else LIGHT_PEAK)
        Modifier.clearAndSetSemantics { contentDescription = label }.drawWithContent {
            drawContent()
            if (phase == null) return@drawWithContent
            val width = size.width
            val x = ((phase.value % 1f) * 2f - 0.5f) * width
            drawRect(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, band, Color.Transparent),
                    startX = x - width * 0.5f,
                    endX = x + width * 0.5f,
                ),
                topLeft = Offset.Zero,
            )
        }
    }
}

/** One sweep per cycle (wrapped at 1), starting mid-sweep so a paused clock still shows the band. */
@Composable
private fun shimmerPhase() = rememberInfiniteTransition(label = "shimmer").animateFloat(
    initialValue = 0.45f,
    targetValue = 1.45f,
    animationSpec = infiniteRepeatable(tween(BugeyeMotion.SHIMMER_MS, easing = LinearEasing), RepeatMode.Restart),
    label = "shimmerPhase",
)

private const val LIGHT_PEAK = 0.7f
private const val DARK_PEAK = 0.12f
