package dev.bugeye.runtime.core

import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import dev.bugeye.runtime.theme.BugeyeMotion
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.floating
import dev.bugeye.runtime.theme.rememberReducedMotion
import dev.bugeye.runtime.theme.tnum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val AppIconSize = 60.dp
private val IconShape = RoundedCornerShape(14.dp)
private const val STACKED_SCALE = 1.5f

/** The launcher icon at header size; [bitmap] is null when the app has none, [masked] when it needs our corners. */
internal class IconArt(val bitmap: ImageBitmap?, val masked: Boolean, val px: Int) {
    companion object {
        fun draw(icon: Drawable?, px: Int): IconArt {
            if (icon == null || px <= 0) return IconArt(null, false, px)
            val bitmap = createBitmap(px, px)
            val canvas = Canvas(bitmap)
            val adaptive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && icon is AdaptiveIconDrawable
            if (adaptive) {
                // Layers are 108 dp with an 18 dp bleed each side, so the visible 72 dp fills the square.
                val bleed = px / 4
                listOfNotNull(icon.background, icon.foreground).forEach {
                    it.setBounds(-bleed, -bleed, px + bleed, px + bleed)
                    it.draw(canvas)
                }
            } else {
                icon.setBounds(0, 0, px, px)
                icon.draw(canvas)
            }
            return IconArt(bitmap.asImageBitmap(), masked = adaptive, px)
        }
    }
}

/** Home's header: the app's icon and name, version and package, then build, device and system. */
@Composable
internal fun AppHeader(identity: AppIdentity, modifier: Modifier = Modifier) {
    val colors = BugeyeTheme.colors
    Column(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(identity)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BugeyeText(identity.name, BugeyeType.pageTitle, maxLines = 2)
                BugeyeText(identity.version, BugeyeType.body.tnum, color = colors.textSecondary, maxLines = 1)
                BugeyeText(
                    identity.packageName,
                    BugeyeType.supporting,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
            }
        }
        FactStrip(listOf("Build" to identity.buildType, "Device" to identity.device, "System" to identity.system))
    }
}

@Composable
private fun AppIcon(identity: AppIdentity) {
    val px = with(LocalDensity.current) { AppIconSize.roundToPx() }
    val art by produceState(identity.iconIfDrawn(px), identity, px) {
        if (value == null) value = withContext(Dispatchers.Default) { identity.icon(px) }
    }
    val reduced = rememberReducedMotion()
    val colors = BugeyeTheme.colors
    Crossfade(
        targetState = art,
        animationSpec = if (reduced) snap() else tween(BugeyeMotion.FAST),
        label = "appIcon",
    ) { shown ->
        val bitmap = shown?.bitmap
        val framed = shown == null || bitmap == null || shown.masked
        Box(
            modifier = Modifier
                .size(AppIconSize)
                .then(if (framed) Modifier.floating(IconShape).clip(IconShape) else Modifier)
                .background(
                    when {
                        shown == null -> colors.subtle
                        bitmap == null -> colors.accent
                        else -> colors.canvas.copy(alpha = 0f)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            when {
                shown == null -> Unit
                bitmap == null -> BugeyeText(identity.monogram, BugeyeType.pageTitle, color = colors.onAccent)
                else -> Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

/** Three short facts side by side, split by hairlines; one per line at large text, so no word breaks. */
@Composable
private fun FactStrip(facts: List<Pair<String, String>>) {
    val colors = BugeyeTheme.colors
    if (LocalDensity.current.fontScale >= STACKED_SCALE) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            facts.forEach { (label, value) ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BugeyeText(label, BugeyeType.body, color = colors.textSecondary, maxLines = 1)
                    BugeyeText(value, BugeyeType.bodyStrong, modifier = Modifier.weight(1f))
                }
            }
        }
        return
    }
    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        facts.forEachIndexed { index, (label, value) ->
            if (index > 0) {
                Box(
                    modifier = Modifier.padding(vertical = 6.dp).width(1.dp).fillMaxHeight().background(colors.border),
                )
            }
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                BugeyeText(label.uppercase(), BugeyeType.overline, color = colors.textSecondary, maxLines = 1)
                BugeyeText(value, BugeyeType.bodyStrong, textAlign = TextAlign.Center, maxLines = 2)
            }
        }
    }
}
