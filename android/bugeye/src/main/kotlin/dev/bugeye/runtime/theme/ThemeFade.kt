package dev.bugeye.runtime.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.launch

/** Runs a theme change; inside [ThemeFadeHost] the old colours fade out over the new ones. */
internal val LocalThemeFade = staticCompositionLocalOf<(flip: () -> Unit) -> Unit> { { it() } }

/** Snapshots the frame, flips the theme underneath, then fades the snapshot out. Instant with animations off. */
@Composable
internal fun ThemeFadeHost(content: @Composable () -> Unit) {
    val layer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    val reduced = rememberReducedMotion()
    val alpha = remember { Animatable(1f) }
    var old by remember { mutableStateOf<ImageBitmap?>(null) }
    val fade: (() -> Unit) -> Unit = remember(reduced) {
        { flip ->
            // A layer that has not drawn yet has nothing to fade from.
            if (reduced || layer.size == IntSize.Zero) {
                flip()
            } else {
                scope.launch {
                    old = layer.toImageBitmap()
                    alpha.snapTo(1f)
                    flip()
                    alpha.animateTo(0f, tween(BugeyeMotion.THEME_FADE, easing = BugeyeMotion.ease))
                    old = null
                }
            }
        }
    }
    CompositionLocalProvider(LocalThemeFade provides fade) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier.fillMaxSize().drawWithContent {
                    layer.record { this@drawWithContent.drawContent() }
                    drawLayer(layer)
                },
            ) { content() }
            old?.let { bitmap -> Spacer(Modifier.fillMaxSize().drawBehind { drawImage(bitmap, alpha = alpha.value) }) }
        }
    }
}
