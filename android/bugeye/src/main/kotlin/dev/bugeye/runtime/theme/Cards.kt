package dev.bugeye.runtime.theme

import android.view.View
import android.widget.Button
import androidx.compose.animation.Animatable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min

private val CardShape = RoundedCornerShape(BugeyeRadius.md)

/** Direction 3's depth: a soft two-layer shadow in light, and a 1 dp border in dark, which has no shadows. */
@Composable
internal fun Modifier.floating(shape: androidx.compose.ui.graphics.Shape = CardShape): Modifier {
    val colors = BugeyeTheme.colors
    if (colors.night) return this.border(1.dp, colors.border, shape)
    return this
        .shadow(
            1.dp,
            shape,
            clip = false,
            ambientColor = colors.shadowInk.copy(alpha = 0.5f),
            spotColor = colors.shadowInk.copy(alpha = 0.5f),
        )
        .shadow(
            6.dp,
            shape,
            clip = false,
            ambientColor = colors.shadowInk.copy(alpha = 0.35f),
            spotColor = colors.shadowInk.copy(alpha = 0.35f),
        )
}

/** Flat surface, 16 dp radius, 1 dp border. Tappable when [onClick] is set. */
@Composable
internal fun Card(
    modifier: Modifier = Modifier,
    padding: Dp = 16.dp,
    brush: Brush? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = BugeyeTheme.colors
    Column(
        modifier = modifier
            .floating()
            .clip(CardShape)
            .then(if (onClick != null) Modifier.pressable(onClick) else Modifier)
            .then(if (brush != null) Modifier.background(brush) else Modifier.background(colors.surface))
            .padding(padding),
        content = content,
    )
}

@Composable
internal fun Divider(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().height(1.dp).background(BugeyeTheme.colors.border))
}

/** A tinted square with a symbol at 55 % of its size. */
@Composable
internal fun IconTile(
    symbol: Symbol,
    tone: ToneKind,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    radius: Dp = BugeyeRadius.sm,
) {
    val t = BugeyeTheme.colors.toneFor(tone)
    Box(
        modifier = modifier.size(size).clip(RoundedCornerShape(radius)).background(t.fill),
        contentAlignment = Alignment.Center,
    ) {
        Icon(symbol, t.ink, size = size * 0.55f)
    }
}

/** A large tool tile: icon tile, an optional pill, the name, and one quiet line. */
@Composable
internal fun Tile(
    symbol: Symbol,
    tone: ToneKind,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    badge: String? = null,
    badgeTone: BadgeTone = BadgeTone.Accent,
    onClick: () -> Unit,
) {
    val colors = BugeyeTheme.colors
    Card(modifier = modifier, padding = 14.dp, onClick = onClick) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            IconTile(symbol, tone)
            Box(modifier = Modifier.weight(1f))
            if (badge != null) CountBadge(badge, tone = badgeTone)
        }
        VGap.H12()
        BugeyeText(title, BugeyeType.bodyStrong, maxLines = 1)
        BugeyeText(subtitle, BugeyeType.supporting, color = colors.textSecondary, maxLines = 2, minLines = 2)
    }
}

/** A small "More tools" square: icon and name. */
@Composable
internal fun ToolSquare(
    symbol: Symbol,
    tone: ToneKind,
    title: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Card(modifier = modifier, padding = 12.dp, onClick = onClick) {
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            IconTile(symbol, tone, size = 32.dp)
            VGap.H8()
            BugeyeText(title, BugeyeType.supportingStrong, maxLines = 2, minLines = 2, textAlign = TextAlign.Center)
        }
    }
}

/** A card with hairline-separated rows. */
@Composable
internal fun ListCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = BugeyeTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .floating()
            .clip(CardShape)
            .background(colors.surface),
        content = content,
    )
}

/** One row of a [ListCard]: leading slot, up to two text lines, a trailing slot. */
@Composable
internal fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    chevron: Boolean = true,
    divider: Boolean = true,
    titleMaxLines: Int = 1,
    subtitleMaxLines: Int = 1,
    onClick: (() -> Unit)? = null,
) {
    val colors = BugeyeTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.pressable(onClick, sink = 0.985f) else Modifier)
                .heightIn(min = 58.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) leading()
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BugeyeText(title, BugeyeType.bodyStrong, maxLines = titleMaxLines)
                if (subtitle != null) {
                    val line: @Composable (String) -> Unit = {
                        BugeyeText(it, BugeyeType.supporting, color = colors.textSecondary, maxLines = subtitleMaxLines)
                    }
                    val settled = rememberSettled(subtitle)
                    if (settled.still(subtitle)) {
                        line(subtitle)
                    } else {
                        val state = remember { MutableTransitionState(settled.first) }
                        state.targetState = subtitle
                        rememberTransition(state, label = "subtitle").AnimatedContent(
                            transitionSpec = {
                                fadeIn(BugeyeMotion.fadeIn()) togetherWith
                                    fadeOut(BugeyeMotion.fadeOut())
                            },
                        ) { line(it) }
                    }
                }
            }
            if (trailing != null) trailing()
            if (chevron && onClick != null) Icon(Symbol.ChevronRight, colors.textTertiary, size = 17.dp)
        }
        if (divider) Divider(modifier = Modifier.padding(start = 12.dp))
    }
}

/** The 40 dp status tile at the start of a call row; red on failure, accent when mocked, a shimmer in flight. */
@Composable
internal fun StatusTile(
    text: String,
    kind: StatusKind,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    inFlight: Boolean = false,
) {
    val colors = BugeyeTheme.colors
    val (target, targetInk) = when (kind) {
        StatusKind.Failed -> colors.dangerSubtle to colors.dangerText
        StatusKind.Mocked -> colors.accentSubtle to colors.accentText
        StatusKind.Neutral -> colors.subtle to colors.textPrimary
    }
    val reduced = rememberReducedMotion()
    val style = (if (size > 40.dp) BugeyeType.titleLarge else BugeyeType.supportingStrong).tnum
    // A finished call never changes, so only a tile that has changed pays for the colour and roll animations.
    val settled = rememberSettled(text to kind)
    val still = settled.still(text to kind)
    val fill = if (still) target else settledColor(settled.first.second, target, colors)
    val ink = if (still) targetInk else settledColor(settled.first.second, targetInk, colors, ink = true)
    Box(
        modifier = modifier.size(size).clip(
            RoundedCornerShape(
                if (size >
                    40.dp
                ) {
                    BugeyeRadius.md
                } else {
                    BugeyeRadius.tile
                },
            ),
        ).background(fill).shimmer(inFlight),
        contentAlignment = Alignment.Center,
    ) {
        if (still) {
            BugeyeText(text, style, color = ink, maxLines = 1, overflow = TextOverflow.Clip)
        } else {
            // The code rolls in when a call finishes; a row scrolling back into view does not replay it.
            val state = remember { MutableTransitionState(settled.first.first) }
            state.targetState = text
            rememberTransition(state, label = "statusText").AnimatedContent(
                transitionSpec = { statusRoll(reduced) },
            ) { shown ->
                BugeyeText(shown, style, color = ink, maxLines = 1, overflow = TextOverflow.Clip)
            }
        }
    }
}

/** Animates from the colour [first] stood for to [target], once the tile has changed. */
@Composable
private fun settledColor(first: StatusKind, target: Color, colors: BugeyeColors, ink: Boolean = false): Color {
    val from = when (first) {
        StatusKind.Failed -> if (ink) colors.dangerText else colors.dangerSubtle
        StatusKind.Mocked -> if (ink) colors.accentText else colors.accentSubtle
        StatusKind.Neutral -> if (ink) colors.textPrimary else colors.subtle
    }
    val color = remember { Animatable(from) }
    LaunchedEffect(target) { color.animateTo(target, BugeyeMotion.effects()) }
    return color.value
}

internal enum class StatusKind { Neutral, Failed, Mocked }

internal class StatCell(val value: String, val label: String, val exact: String? = null, val weight: Float = 1f)

/** Cells split by hairlines; tapping one reveals its exact value underneath. */
@Composable
internal fun StatsStrip(cells: List<StatCell>, modifier: Modifier = Modifier, onSubtle: Boolean = false) {
    val colors = BugeyeTheme.colors
    var shown by remember { mutableStateOf<Int?>(null) }
    val shape = RoundedCornerShape(if (onSubtle) BugeyeRadius.sm else BugeyeRadius.md)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onSubtle) Modifier else Modifier.floating(shape))
            .clip(shape)
            .background(if (onSubtle) colors.subtle else colors.surface),
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            cells.forEachIndexed { i, cell ->
                if (i > 0) {
                    Box(
                        modifier = Modifier.padding(
                            vertical = 12.dp,
                        ).width(1.dp).fillMaxHeight().background(colors.border),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(cell.weight)
                        .then(
                            if (cell.exact !=
                                null
                            ) {
                                Modifier.clickable(role = Role.Button) {
                                    shown = if (shown ==
                                        i
                                    ) {
                                        null
                                    } else {
                                        i
                                    }
                                }
                            } else {
                                Modifier
                            },
                        )
                        .padding(horizontal = 4.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    BugeyeText(cell.value, BugeyeType.titleLarge.tnum, maxLines = 1)
                    BugeyeText(cell.label, BugeyeType.supporting, color = colors.textSecondary, maxLines = 1)
                }
            }
        }
        val current = shown?.let { cells.getOrNull(it) }
        AnimatedVisibility(visible = current?.exact != null, enter = fadeIn(), exit = fadeOut()) {
            Column {
                Divider()
                BugeyeText(
                    "${current?.label.orEmpty()}  ${current?.exact.orEmpty()}",
                    BugeyeType.supportingStrong.tnum,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** Optional eyebrow, title, and a trailing slot or "View all" action. */
@Composable
internal fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            if (eyebrow != null) {
                BugeyeText(eyebrow.uppercase(), BugeyeType.overline, color = BugeyeTheme.colors.accentText)
                VGap.H4()
            }
            BugeyeText(title, BugeyeType.titleLarge, maxLines = 1)
        }
        if (trailing != null) trailing()
    }
}

/** A card of label and value rows, with hairlines between. */
@Composable
internal fun InfoCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = BugeyeTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .floating()
            .clip(CardShape)
            .background(colors.surface)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        content = content,
    )
}

/** Label in a 104 dp column, value beside it. A [copyable] value copies on tap. */
@Composable
internal fun InfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
    copyable: Boolean = false,
    valueColor: Color = BugeyeTheme.colors.textPrimary,
    divider: Boolean = true,
) {
    val colors = BugeyeTheme.colors
    val clipboard = LocalClipboardManager.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (copyable) {
                        Modifier.clickable(role = Role.Button) {
                            clipboard.setText(AnnotatedString(value))
                        }
                    } else {
                        Modifier
                    },
                )
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BugeyeText(label, BugeyeType.supporting, color = colors.textSecondary, modifier = Modifier.width104())
            BugeyeText(
                value,
                if (mono) BugeyeType.mono else BugeyeType.body,
                color = valueColor,
                modifier = Modifier.weight(1f),
                overflow = TextOverflow.Visible,
            )
        }
        if (divider) Divider()
    }
}

private fun Modifier.width104() = this.widthIn(min = 104.dp, max = 104.dp)

/** Mono text on `subtle`, optionally under a title and a Copy button. */
@Composable
internal fun CodeBlock(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    title: String? = null,
    onCopy: (() -> Unit)? = null,
    copied: Boolean = false,
    scrollsSideways: Boolean = false,
) {
    val colors = BugeyeTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        if (title != null || onCopy != null) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BugeyeText(title, BugeyeType.supportingStrong, modifier = Modifier.weight(1f))
                if (onCopy != null) CopyButton(copied, onCopy = onCopy)
            }
            VGap.H8()
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(BugeyeRadius.sm))
                .background(colors.subtle)
                .then(if (scrollsSideways) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                .padding(12.dp),
        ) {
            BugeyeText(text, BugeyeType.mono, color = colors.textPrimary, overflow = TextOverflow.Visible)
        }
    }
}

/** Tinted explanation with an icon square, a title and a message; [footer] holds buttons. */
@Composable
internal fun Callout(
    symbol: Symbol,
    tone: ToneKind,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    footer: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = BugeyeTheme.colors
    val t = colors.toneFor(tone)
    Column(modifier = modifier.fillMaxWidth().clip(CardShape).background(t.fill).padding(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(BugeyeRadius.sm)).background(colors.surface),
                contentAlignment = Alignment.Center,
            ) { Icon(symbol, t.ink, size = 18.dp) }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BugeyeText(title, BugeyeType.supportingStrong)
                BugeyeText(
                    message,
                    BugeyeType.supporting,
                    color = colors.textSecondary,
                    overflow = TextOverflow.Visible,
                )
            }
            if (trailing != null) trailing()
        }
        if (footer != null) {
            VGap.H8()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = footer)
        }
    }
}

/** Home only, info only: monogram tile, app name, version (build) and build type. */
@Composable
internal fun IdentityCard(
    monogram: String,
    name: String,
    version: String,
    buildType: String,
    modifier: Modifier = Modifier,
) {
    val colors = BugeyeTheme.colors
    Card(modifier = modifier, brush = colors.identityGradient) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(BugeyeRadius.md)).background(colors.accent),
                contentAlignment = Alignment.Center,
            ) { BugeyeText(monogram, BugeyeType.sectionTitle, color = colors.onAccent, maxLines = 1) }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BugeyeText(name, BugeyeType.pageTitle, maxLines = 1)
                BugeyeText(version, BugeyeType.supporting.tnum, color = colors.textSecondary, maxLines = 1)
                BugeyeText(buildType, BugeyeType.supporting, color = colors.textSecondary, maxLines = 1)
            }
        }
    }
}

/** Centred icon tile, title, message and one action. */
@Composable
internal fun EmptyState(
    symbol: Symbol,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    tone: ToneKind = ToneKind.Accent,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconTile(symbol, tone, size = 56.dp, radius = BugeyeRadius.md)
        VGap.H20()
        BugeyeText(title, BugeyeType.titleLarge, textAlign = TextAlign.Center)
        VGap.H8()
        BugeyeText(
            message,
            BugeyeType.body,
            color = BugeyeTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 290.dp),
            overflow = TextOverflow.Visible,
        )
        if (action != null) {
            VGap.H24()
            action()
        }
    }
}

/** A numbered step: dot, title, optional hint, then the fields. */
@Composable
internal fun StepCard(
    number: Int,
    title: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = BugeyeTheme.colors
    Card(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(
                    24.dp,
                ).clip(RoundedCornerShape(BugeyeRadius.pill)).background(colors.violet.fill),
                contentAlignment = Alignment.Center,
            ) { BugeyeText(number.toString(), BugeyeType.supportingStrong, color = colors.violet.ink) }
            HGap.W10()
            BugeyeText(title, BugeyeType.bodyStrong)
        }
        if (hint != null) {
            VGap.H2()
            BugeyeText(
                hint,
                BugeyeType.supporting,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 34.dp),
                overflow = TextOverflow.Visible,
            )
        }
        VGap.H12()
        content()
    }
}
